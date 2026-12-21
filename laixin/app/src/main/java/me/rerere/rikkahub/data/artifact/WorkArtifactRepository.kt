/* 来信 · 作品库。清单只引用已写入并回读过的版本。 */
package me.rerere.rikkahub.data.artifact

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class WorkOrigin(
    val conversation: String? = null,
    val node: String? = null,
    val message: String? = null,
    val assistant: String? = null,
    val label: String = "",
)

@Serializable
data class WorkVersion(
    val number: Int,
    val time: Long,
    val origin: WorkOrigin,
    val digest: String,
    val bytes: Int,
    val note: String,
)

@Serializable
data class WorkArtifact(
    val id: String,
    val title: String,
    val versions: List<WorkVersion>,
    val favorite: Boolean = false,
) {
    val current get() = versions.last()
    fun matches(query: String, onlyFavorites: Boolean): Boolean {
        if (onlyFavorites && !favorite) return false
        val key = query.trim()
        return title.contains(key, true) || versions.any { it.origin.label.contains(key, true) || it.note.contains(key, true) }
    }
}

internal fun ByteArray.contentDigest(): String = MessageDigest.getInstance("SHA-256").digest(this)
    .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }

internal fun File.commitBytes(bytes: ByteArray) {
    val parent = checkNotNull(parentFile)
    check(parent.isDirectory || parent.mkdirs()) { "无法创建存储目录" }
    val temp = File.createTempFile(".pending-", ".tmp", parent)
    try {
        FileOutputStream(temp).use { it.write(bytes); it.fd.sync() }
        check(temp.readBytes().contentEquals(bytes)) { "写入校验失败" }
        try {
            Files.move(temp.toPath(), toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(temp.toPath(), toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    } finally {
        temp.delete()
    }
}

/** 每份作品有独立清单。单个文件损坏不会把整个库当成空库回写。 */
class WorkArtifactRepository(private val root: File) {
    private val mutex = Mutex()
    private val works = MutableStateFlow<List<WorkArtifact>>(emptyList())
    val artifacts = works.asStateFlow()
    private val errors = MutableStateFlow(0)
    val unreadable = errors.asStateFlow()
    private var loaded = false
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun load() {
        if (loaded) return
        check(root.isDirectory || root.mkdirs()) { "无法打开作品库" }
        val list = checkNotNull(root.listFiles()) { "无法读取作品库" }
        var broken = 0
        val result = list.filter { it.name.endsWith(".json") }.mapNotNull { file ->
            try {
                check(file.length() <= MAX_INDEX)
                val item = json.decodeFromString<WorkArtifact>(file.readText())
                check(item.id == file.nameWithoutExtension && UUID.fromString(item.id).toString() == item.id)
                check(item.versions.isNotEmpty() && item.versions.withIndex().all { (i, v) -> v.number == i + 1 })
                item
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                broken++
                null
            }
        }
        works.value = result.sortedByDescending { it.current.time }
        errors.value = broken
        loaded = true
    }

    private suspend fun <T> locked(block: () -> T): T = withContext(Dispatchers.IO) {
        mutex.withLock { load(); block() }
    }

    suspend fun open() = locked { Unit }
    private fun requireWork(id: String) = checkNotNull(works.value.find { it.id == id }) { "作品已删除或不可用" }
    private fun source(id: String, version: Int) = File(root, "$id.v$version.html")
    private fun readLocked(work: WorkArtifact, number: Int): String {
        val v = checkNotNull(work.versions.find { it.number == number }) { "不存在这个版本" }
        val file = source(work.id, number)
        check(file.isFile && file.length() in 1L..MAX_SOURCE.toLong()) { "版本文件丢失或大小异常" }
        val bytes = file.readBytes()
        check(bytes.size == v.bytes && bytes.contentDigest() == v.digest) { "版本校验未通过，请试试其他版本" }
        return bytes.decodeToString(throwOnInvalidSequence = true)
    }

    suspend fun read(id: String, number: Int) = locked { readLocked(requireWork(id), number) }

    private fun publish(work: WorkArtifact): WorkArtifact {
        val encoded = json.encodeToString(work).toByteArray()
        check(encoded.size <= MAX_INDEX) { "版本太多，请另存一份作品" }
        File(root, "${work.id}.json").commitBytes(encoded)
        works.value = (listOf(work) + works.value.filterNot { it.id == work.id }).sortedByDescending { it.current.time }
        return work
    }

    private fun write(work: WorkArtifact, html: String, origin: WorkOrigin, note: String): WorkArtifact {
        require(html.isNotBlank()) { "不能保存空白作品" }
        val bytes = html.encodeToByteArray(throwOnInvalidSequence = true)
        require(bytes.size <= MAX_SOURCE) { "单个网页不能超过 2 MB" }
        val digest = bytes.contentDigest()
        val old = work.versions.lastOrNull()
        if (old?.digest == digest && runCatching { readLocked(work, old.number) }.getOrNull() == html) return work
        val version = WorkVersion(work.versions.size + 1, System.currentTimeMillis(), origin, digest, bytes.size, note.take(100))
        val file = source(work.id, version.number)
        file.commitBytes(bytes)
        try {
            return publish(work.copy(versions = work.versions + version))
        } catch (e: Exception) {
            file.delete()
            throw e
        }
    }

    private fun clean(title: String) = title.replace(Regex("[\\p{Cntrl}\\s]+"), " ").trim().take(80)
        .trimEnd { it.isHighSurrogate() }.also { require(it.isNotBlank()) { "请填写作品名称" } }

    suspend fun create(title: String, html: String, origin: WorkOrigin) = locked {
        val work = WorkArtifact(UUID.randomUUID().toString(), clean(title), emptyList())
        write(work, html, origin, "初版")
    }

    private fun expected(id: String, version: Int) = requireWork(id).also {
        check(it.current.number == version) { "作品已有新版本，请重新打开后再保存" }
    }

    suspend fun append(id: String, version: Int, html: String, origin: WorkOrigin, note: String) = locked {
        write(expected(id, version), html, origin, note)
    }

    suspend fun restore(id: String, current: Int, number: Int) = locked {
        val work = expected(id, current)
        val html = readLocked(work, number)
        write(work, html, work.versions[number - 1].origin, "恢复自第 $number 版")
    }

    suspend fun rename(id: String, title: String) = locked { publish(requireWork(id).copy(title = clean(title))) }
    suspend fun star(id: String) = locked {
        val work = requireWork(id)
        publish(work.copy(favorite = !work.favorite))
    }

    suspend fun delete(id: String, current: Int) = locked {
        val work = expected(id, current)
        check(File(root, "$id.json").delete()) { "无法删除作品清单" }
        works.value = works.value.filterNot { it.id == id }
        val failed = work.versions.map { source(id, it.number) }.count { it.exists() && !it.delete() }
        check(failed == 0) { "作品已移出，仍有 $failed 个版本文件未清理" }
    }

    companion object {
        const val MAX_SOURCE = 2 * 1024 * 1024
        private const val MAX_INDEX = 8 * 1024 * 1024
    }
}
