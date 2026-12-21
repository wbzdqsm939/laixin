package me.rerere.rikkahub.data.artifact

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class ProjectChange(
    val id: String,
    val path: String,
    val time: Long,
    val before: String?,
    val after: String,
    val size: Int,
)

/** 只处理 /workspace 下的常规文件。历史不放在向终端绑定的 files 目录内。 */
internal class ProjectHistory(private val root: File, private val history: File) {
    private val index get() = File(history, "index.json")
    private fun snapshot(id: String): File {
        require(UUID.fromString(id).toString() == id)
        return File(history, "$id.bak")
    }

    private fun resolve(path: String): File {
        val parts = path.removePrefix("/workspace/").split('/')
        require(path.startsWith("/workspace/") && parts.none { it.isBlank() || it == "." || it == ".." || '\\' in it || '\u0000' in it }) { "请选择工作区里的普通文件" }
        check(root.isDirectory && !Files.isSymbolicLink(root.toPath())) { "工作区不可用" }
        var file = root
        for (part in parts) {
            file = File(file, part)
            require(!Files.isSymbolicLink(file.toPath())) { "请使用实际路径，不能撤销符号链接" }
        }
        check(file.canonicalFile.toPath().startsWith(root.canonicalFile.toPath()))
        return file
    }

    private fun bytes(file: File): ByteArray? {
        if (Files.notExists(file.toPath(), NOFOLLOW_LINKS)) return null
        require(Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) && file.length() <= LIMIT) { "仅支持不超过 8 MB 的普通文件" }
        val length = file.length().toInt()
        return ByteArray(length).also { data ->
            java.io.DataInputStream(Files.newInputStream(file.toPath(), NOFOLLOW_LINKS)).use { input ->
                input.readFully(data)
                check(input.read() == -1) { "文件正在改变，请稍后再试" }
            }
        }
    }

    private fun entries(): List<ProjectChange> {
        if (!index.exists()) return emptyList()
        check(index.length() <= 1024 * 1024) { "修改记录格式异常" }
        return Json.decodeFromString(index.readText())
    }

    fun readVerified(path: String, digest: String): String = synchronized(lock) {
        val data = checkNotNull(bytes(resolve(path))) { "文件已不存在" }
        check(data.contentDigest() == digest) { "文件已变化，请从工作区打开最新版" }
        data.decodeToString(throwOnInvalidSequence = true)
    }

    fun list(): List<ProjectChange> = synchronized(lock) { entries() }

    private fun save(records: List<ProjectChange>) {
        val data = Json.encodeToString(records).toByteArray()
        check(data.size <= 1024 * 1024) { "记录太大，请先清理" }
        index.commitBytes(data)
        val live = records.map { it.id + ".bak" }.toSet()
        history.listFiles()?.filter { it.name.endsWith(".bak") && it.name !in live }?.forEach { it.delete() }
    }

    fun write(path: String, text: String, overwrite: Boolean, expected: String?): ProjectChange? = synchronized(lock) {
        val file = resolve(path)
        val data = text.encodeToByteArray(throwOnInvalidSequence = true)
        require(data.size <= LIMIT) { "单文件不能超过 8 MB，请拆分后写入" }
        val original = bytes(file)
        require(original == null || overwrite) { "文件已存在，未覆盖" }
        if (expected != null) check(original?.contentEquals(expected.encodeToByteArray()) == true) { "原文件已经改变，请重新读取" }
        if (original?.contentEquals(data) == true) return@synchronized null
        val records = entries()
        val change = ProjectChange(UUID.randomUUID().toString(), path, System.currentTimeMillis(), original?.contentDigest(), data.contentDigest(), data.size)
        if (original != null) snapshot(change.id).commitBytes(original)
        var budget = 32L * 1024 * 1024
        val keep = (listOf(change) + records).take(50).takeWhile { item ->
            budget -= snapshot(item.id).length()
            budget >= 0
        }
        // 先持久化撤销依据，即使进程中途退出，撤销前仍会对比实际内容。
        check(bytes(resolve(path))?.contentDigest() == change.before) { "文件发生变化，未写入" }
        save(keep)
        try {
            check(bytes(resolve(path))?.contentDigest() == change.before) { "文件发生变化，未写入" }
            file.commitBytes(data)
        } catch (e: Exception) {
            save(keep.drop(1))
            throw e
        }
        check(bytes(resolve(path))?.contentDigest() == change.after) { "写入后回读不一致，请先检查文件" }
        change
    }

    fun undo(id: String) = synchronized(lock) {
        val records = entries()
        val change = checkNotNull(records.find { it.id == id }) { "记录已过期" }
        check(records.first { it.path == change.path }.id == id) { "请先撤销此文件较新的修改" }
        val old = if (change.before == null) null else checkNotNull(bytes(snapshot(id))) { "找不到备份" }
        check(old?.contentDigest() == change.before) { "备份校验失败，未改动文件" }
        val file = resolve(change.path)
        check(bytes(file)?.contentDigest() == change.after) { "文件已改变或不存在，未覆盖你的修改" }
        if (old == null) Files.delete(file.toPath()) else file.commitBytes(old)
        check(bytes(resolve(change.path))?.contentDigest() == change.before) { "撤销后校验失败，请核对文件" }
        save(records.filterNot { it.id == id })
    }

    fun clear() = synchronized(lock) {
        check(!history.exists() || history.deleteRecursively()) { "清理记录失败" }
    }

    private companion object {
        val lock = Any()
        const val LIMIT = 8 * 1024 * 1024
    }
}
