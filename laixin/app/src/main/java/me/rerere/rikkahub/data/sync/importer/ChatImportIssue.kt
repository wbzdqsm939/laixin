package me.rerere.rikkahub.data.sync.importer

import java.util.concurrent.CancellationException

/** Only fixed text and an opaque code may cross the UI boundary. Never echo parser exceptions. */
internal enum class ChatImportIssue(val code: String, val advice: String) {
    COPY("101", "无法读取文件。请把备份下载到本机，再用系统文件管理器选择原文件。"),
    SPACE("102", "应用可用的临时空间不足。预览需要暂存压缩包、解压出的数据库和待导入的聊天，请清理空间后再试。"),
    ARCHIVE_SIZE("103", "整个备份超过 8 GiB 的读取上限。请在原应用中减少备份范围。"),
    ZIP("201", "无法读取压缩包目录。请确认文件已下载完整，选择原应用导出的完整备份，不要解压或改后缀。"),
    ENCRYPTED("202", "这是加密备份，来信不能直接读取。请在原应用中自行导出含聊天的未加密备份，仅在本机使用。不要发送备份或密码。"),
    EXTRACT("203", "聊天文件解压或完整性校验失败。请重新下载或用原应用重新导出，不要手动拼接分卷。"),
    ENTRY_SIZE("204", "备份中的聊天文件超过安全上限。数据库和日志合计最多 2 GiB，旧版聊天文本最多 512 MiB。请缩小备份范围。"),
    MISSING("301", "没有找到对应的聊天数据库。请确认导入入口选对了，并在原应用备份时勾选聊天记录。"),
    NO_CHATS("302", "这份快照没有包含聊天记录。请在原应用中勾选聊天后重新备份。"),
    MANIFEST("303", "备份清单与支持的格式不符。请检查原应用版本，并使用原始聊天备份。"),
    DATABASE("304", "无法读取聊天数据库或表结构不兼容。请先确认原应用能打开聊天，再重新导出。"),
    CONTENT("305", "无法解析部分聊天记录。为避免漏掉消息，本次已停止。请保留原备份。"),
    RECORD_SIZE("306", "单条记录、分支组或旧版会话过大，无法安全解析。请在原应用中整理超长记录或改用新版数据库备份。"),
    STAGE("401", "无法准备待导入的聊天。请检查应用可用空间，重新选择备份。"),
    ASSISTANT("402", "接收助手已变化或尚未加载。请确认当前助手后重新预览。"),
    WRITE("403", "聊天未能完整写入。请检查存储空间，重新预览后再试。"),
    MEMORY("404", "可用内存不足。请关闭其他应用后再试，或在原应用中缩小备份范围。"),
    ;

    fun report(source: OtherAppBackupType?, writing: Boolean, sdk: Int): String {
        val label = when (source) {
            OtherAppBackupType.RIKKAHUB -> "RikkaHub"
            OtherAppBackupType.DEEPSEEK -> "DeepSeek"
            OtherAppBackupType.KELIVO -> "Kelivo"
            OtherAppBackupType.OPERIT1_ROOM -> "Operit 1"
            OtherAppBackupType.OPERIT2_SNAPSHOT -> "Operit 2"
            null -> "本地备份"
        }
        val phase = if (writing) "确认导入" else "预览"
        val status = if (writing) "请保留原备份，不要卸载原应用。" else "尚未写入来信的聊天或设置。"
        val hint = if (source == OtherAppBackupType.DEEPSEEK && this in setOf(MISSING, MANIFEST)) {
            "请选择 DeepSeek 官方导出的第 3 版 ZIP，根目录须有 manifest.json 和 chat_sessions。"
        } else advice
        return "$hint\n\n$status\n\n诊断编号：$code · $label · $phase · 安卓接口 $sdk\n反馈时只需提供诊断编号、应用版本和系统版本，不要发送备份。"
    }
}

internal class ChatImportFailure(val issue: ChatImportIssue) : Exception(issue.code)

internal fun checkImport(ok: Boolean, problem: ChatImportIssue) {
    if (!ok) throw ChatImportFailure(problem)
}

internal fun Exception.importIssue(fallback: ChatImportIssue): ChatImportIssue {
    if (this is ChatImportFailure) return issue
    if (this is CancellationException) throw this
    // Do not use a raw message in the report; it can contain SQL values, file names or private text.
    return when {
        javaClass.simpleName == "SQLiteFullException" || message?.contains("ENOSPC") == true -> ChatImportIssue.SPACE
        javaClass.simpleName == "SQLiteBlobTooBigException" -> ChatImportIssue.RECORD_SIZE
        this is SecurityException -> ChatImportIssue.COPY
        this is java.util.zip.ZipException -> if (fallback == ChatImportIssue.EXTRACT) fallback else ChatImportIssue.ZIP
        this is kotlinx.serialization.SerializationException -> if (fallback == ChatImportIssue.MANIFEST) fallback else ChatImportIssue.CONTENT
        else -> fallback
    }
}

internal inline fun <T> importStep(issue: ChatImportIssue, block: () -> T): T = try {
    block()
} catch (e: Exception) {
    throw ChatImportFailure(e.importIssue(issue))
}

internal const val MIB = 1024L * 1024
internal const val MAX_CHAT_DATABASE = 2048 * MIB
internal const val CACHE_RESERVE = 32 * MIB

internal fun checkImportSpace(free: Long, required: Long) {
    checkImport(free <= 0 || required <= free - CACHE_RESERVE, ChatImportIssue.SPACE)
}
