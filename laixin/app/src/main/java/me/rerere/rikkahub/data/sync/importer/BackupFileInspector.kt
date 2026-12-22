/*
 * 来信
 * 源自 RikkaHub，经橘瓣 OrangeChat 发展而来；保留上游来源与许可证说明
 */

package me.rerere.rikkahub.data.sync.importer

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.rikkahub.data.sync.BackupNames

/** 只读。沿用当前导出器的归档路径，结构相同不能证明来源或数据库版本兼容。 */
object BackupFileInspector {
    private const val SETTINGS = "settings.json"
    private const val DATABASE = "rikka_hub.db"
    private const val WAL = "rikka_hub-wal"
    private const val SHM = "rikka_hub-shm"
    private const val PLUGIN_SETTINGS = "plugin_settings.json"
    private const val PLUGINS = "${BackupNames.PLUGIN_DIR}/"
    private const val LEGACY_PLUGINS = "${BackupNames.LEGACY_PLUGIN_DIR}/"
    private val folders = setOf("upload/", "skills/", "Inkwell/", PLUGINS, "Orangechat/", LEGACY_PLUGINS)
    private const val MAX_ENTRIES = 20_000
    private const val MAX_SETTINGS = 8L * 1024 * 1024
    const val MAX_BYTES = 8L * 1024 * 1024 * 1024
    private val sqliteHeader = "SQLite format 3\u0000".toByteArray()

    fun inspect(
        file: File,
        displayName: String = file.name,
        checkActive: () -> Unit = {},
        validateSettings: (String) -> Boolean = { true },
        validatePluginSettings: (String) -> Boolean = { true },
    ): BackupInspection {
        require(file.isFile && file.length() in 1L..MAX_BYTES)
        val entries = HashMap<String, ZipEntry>()
        var total = 0L
        var count = 0
        var uploads = 0
        var skills = 0
        var plugins = 0
        var issue: BackupIssue? = null
        val comment: String?
        var legacyPlugins = false
        var currentPlugins = false
        ZipFile(file).use { zip ->
            require(zip.size() <= MAX_ENTRIES)
            comment = zip.comment
            val iterator = zip.entries()
            while (iterator.hasMoreElements()) {
                checkActive()
                require(++count <= MAX_ENTRIES)
                val entry = iterator.nextElement()
                val name = entry.name
                require(name.length <= 1024 && entry.size in 0L..(MAX_BYTES - total))
                total += entry.size
                if (unsafe(name) || entries.put(name, entry) != null) {
                    issue = BackupIssue.PATH
                    continue
                }
                if (entry.isDirectory) {
                    if (entry.size != 0L || name !in folders) {
                        issue = issue ?: BackupIssue.UNSUPPORTED
                    }
                    continue
                }
                when {
                    name == SETTINGS || name == PLUGIN_SETTINGS -> {
                        if (entry.size !in 1L..MAX_SETTINGS) issue = issue ?: settingsIssue(name)
                    }
                    name == DATABASE || name == WAL || name == SHM -> Unit
                    name.startsWith("upload/") && '/' !in name.removePrefix("upload/") -> uploads++
                    name.startsWith("skills/") && '/' in name.removePrefix("skills/") -> skills++
                    name.startsWith(PLUGINS) -> {
                        currentPlugins = true
                        plugins++
                    }
                    name.startsWith(LEGACY_PLUGINS) -> {
                        legacyPlugins = true
                        plugins++
                    }
                    else -> issue = issue ?: BackupIssue.UNSUPPORTED
                }
            }
        }
        if (currentPlugins && legacyPlugins) issue = issue ?: BackupIssue.UNSUPPORTED
        val database = DATABASE in entries
        if (SETTINGS !in entries) issue = issue ?: BackupIssue.SETTINGS
        if (!database && (WAL in entries || SHM in entries)) issue = issue ?: BackupIssue.DATABASE
        if (issue == null) {
            issue = checkContents(file, entries, checkActive, validateSettings, validatePluginSettings)
        }
        return BackupInspection(
            fileName = displayName.filterNot { it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }
                .take(160).ifBlank { "—" },
            entryCount = count,
            totalBytes = total,
            hasSettings = SETTINGS in entries,
            hasDatabase = database,
            hasWal = WAL in entries,
            hasShm = SHM in entries,
            hasPluginSettings = PLUGIN_SETTINGS in entries,
            uploadCount = uploads,
            skillCount = skills,
            pluginCount = plugins,
            issue = issue,
            archiveComment = comment,
            legacyPlugins = legacyPlugins,
        )
    }

    // 与原恢复器一样按流读取，核对目录、长度和校验值。只保留设置和数据库文件头，不解压到磁盘。
    private fun checkContents(
        file: File,
        entries: Map<String, ZipEntry>,
        checkActive: () -> Unit,
        validateSettings: (String) -> Boolean,
        validatePluginSettings: (String) -> Boolean,
    ): BackupIssue? {
        val seen = HashSet<String>()
        val buffer = ByteArray(64 * 1024)
        ZipInputStream(file.inputStream().buffered()).use { stream ->
            while (true) {
                checkActive()
                val entry = stream.nextEntry ?: break
                val expected = entries[entry.name] ?: return BackupIssue.PATH
                if (!seen.add(entry.name)) return BackupIssue.PATH
                val keep = when (entry.name) {
                    SETTINGS, PLUGIN_SETTINGS -> expected.size.toInt()
                    DATABASE -> sqliteHeader.size
                    else -> 0
                }
                val head = ByteArrayOutputStream(minOf(keep, buffer.size))
                val crc = CRC32()
                var size = 0L
                while (true) {
                    checkActive()
                    val n = stream.read(buffer)
                    if (n < 0) break
                    size += n
                    require(size <= expected.size)
                    crc.update(buffer, 0, n)
                    if (head.size() < keep) head.write(buffer, 0, minOf(n, keep - head.size()))
                }
                stream.closeEntry()
                require(size == expected.size && crc.value == expected.crc)
                when (entry.name) {
                    DATABASE -> if (size < 512 || !head.toByteArray().contentEquals(sqliteHeader)) {
                        return BackupIssue.DATABASE
                    }
                    SETTINGS, PLUGIN_SETTINGS -> {
                        val raw = head.toString("UTF-8")
                        val valid = try {
                            val root = Json.parseToJsonElement(raw) as? JsonObject ?: return settingsIssue(entry.name)
                            if (entry.name == PLUGIN_SETTINGS) validatePluginSettings(raw)
                            else looksLikeSettings(root) && validateSettings(raw)
                        } catch (_: IllegalArgumentException) {
                            false
                        }
                        if (!valid) return settingsIssue(entry.name)
                    }
                }
            }
        }
        return if (seen.size == entries.size) null else BackupIssue.PATH
    }

    private fun settingsIssue(name: String): BackupIssue =
        if (name == PLUGIN_SETTINGS) BackupIssue.PLUGIN_SETTINGS else BackupIssue.SETTINGS

    private fun looksLikeSettings(root: JsonObject): Boolean {
        // 当前导出器使用 encodeDefaults；只重名的 settings.json 或任意两组空数组不能授权恢复。
        for (key in listOf("assistants", "providers")) {
            val items = root[key] as? JsonArray ?: return false
            if (items.any { it !is JsonObject }) return false
        }
        return listOf("assistantId", "chatModelId").all { key ->
            val id = root[key] as? JsonPrimitive
            id != null && id.isString && id.content.isNotBlank()
        }
    }

    private fun unsafe(name: String): Boolean {
        if ('\\' in name || ':' in name || name.any { it.isISOControl() }) return true
        return name.removeSuffix("/").split('/').any { it.isBlank() || it == "." || it == ".." }
    }
}

enum class BackupIssue { PATH, SETTINGS, DATABASE, PLUGIN_SETTINGS, UNSUPPORTED }

data class BackupInspection(
    val fileName: String,
    val entryCount: Int,
    val totalBytes: Long,
    val hasSettings: Boolean,
    val hasDatabase: Boolean,
    val hasWal: Boolean,
    val hasShm: Boolean,
    val hasPluginSettings: Boolean,
    val uploadCount: Int,
    val skillCount: Int,
    val pluginCount: Int,
    val issue: BackupIssue?,
    private val archiveComment: String? = null,
    private val legacyPlugins: Boolean = false,
) {
    // 没有独立包标记的历史 ZIP 也必须经过副本校验和路径转换，文件改名不影响判断。
    fun requiresMigration(packageName: String): Boolean =
        legacyPlugins || archiveComment != BackupNames.archiveComment(packageName)

    val canRestoreNative: Boolean get() = issue == null && hasSettings
}
