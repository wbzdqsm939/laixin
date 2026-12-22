package me.rerere.rikkahub.data.sync

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Keep existing cloud collections and object keys readable when the product name changes. */
object BackupNames {
    const val PLUGIN_DIR = "Inkwell/plugins"
    const val LEGACY_PLUGIN_DIR = "Orangechat/plugins"

    // 2.5.7 也曾使用 Inkwell 文件名。此标记仅用于选择迁移流程，不能证明备份来源。
    fun archiveComment(packageName: String) = "Inkwell/1 $packageName"

    private val formatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.ROOT)
    private const val PREFIX = "Inkwell_backup_"
    private val prefixes = listOf(PREFIX, "backup_", "rikkahub_backup_", "laixin_backup_", "orangechat_backup_")

    fun newName(now: LocalDateTime = LocalDateTime.now()): String = "$PREFIX${formatter.format(now)}.zip"

    fun isBackup(name: String): Boolean = name.endsWith(".zip", ignoreCase = true) &&
        name.none { it == '/' || it == '\\' || it.isISOControl() } &&
        prefixes.any { name.startsWith(it, ignoreCase = true) && name.length > it.length + 4 }
}
