package me.rerere.rikkahub.data.ai

import java.io.File
import java.net.URI
import kotlinx.serialization.json.*
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.service.RunRules

internal const val CHECK_KEY = "laixinReceipt"
internal const val PAUSE_KEY = "laixinPause"

internal fun JsonObject.field(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull

internal fun toolFailure(result: JsonObject): Boolean =
    result.field("success") == "false" || result.field("timedOut") == "true" ||
        result.field("isError") == "true" || result.field("status") in setOf("failed", "error", "cancelled") ||
        (result["error"]?.let { it !is JsonNull && it.toString() !in listOf("false", "\"\"") } == true) ||
        (result.field("exitCode")?.toIntOrNull() ?: 0) != 0

internal fun validEntry(name: String) = name.isNotBlank() && !name.startsWith('/') &&
    name.none { it == '\\' || it == ':' || it.isISOControl() } && name.split('/').none { it.isBlank() || it == "." || it == ".." }

internal fun checkedArchive(result: JsonObject): Map<String, String>? {
    if (result.field("success") != "true" || toolFailure(result)) return null
    val entries = result["files_content"] as? JsonObject ?: return null
    if (entries.isEmpty() || entries.size != result.field("total_files")?.toIntOrNull()) return null
    if (entries.any { (name, value) -> !validEntry(name) || value !is JsonPrimitive || !value.isString }) return null
    return entries.mapValues { it.value.jsonPrimitive.content }
}

/** 仅对工具实际返回的本地附件、归档内容和回读凭据做判断，不把模型文字当作成功凭据。 */
internal fun UIMessagePart.Tool.checked(outputParts: List<UIMessagePart>): UIMessagePart.Tool {
    val text = outputParts.filterIsInstance<UIMessagePart.Text>().firstOrNull()
    val result = text?.text?.takeIf { it.trimStart().startsWith('{') }?.let {
        runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull()
    }
    var receipt = "returned"
    var reason: String? = null
    when {
        outputParts.isEmpty() -> reason = "工具没有返回结果，操作状态未知"
        result != null && toolFailure(result) -> reason = when {
            result.field("timedOut") == "true" -> "操作超时，可能已部分执行"
            result.field("exitCode") != null -> "命令退出码 ${result.field("exitCode")}"
            else -> "工具报告失败"
        }
        toolName in RunRules.docs || toolName == "generate_image" -> {
            val docs = outputParts.filterIsInstance<UIMessagePart.Document>()
            val expected = result?.field("size_bytes")?.toLongOrNull()
            if (docs.isEmpty() || !docs.all { doc ->
                runCatching {
                    val file = File(URI(doc.url))
                    file.isFile && file.length() > 0L && (expected == null || file.length() == expected) &&
                        file.inputStream().use { it.read() >= 0 }
                }.getOrDefault(false)
            }) reason = "没有取得可读的本地附件" else receipt = "attachment"
        }
        toolName == "write_files" -> {
            if (result?.let(::checkedArchive) == null) reason = "压缩包内容缺失或文件数量不一致" else receipt = "archive"
        }
        toolName in setOf("workspace_write_file", "workspace_edit_file") -> {
            val path = result?.field("path")
            if (path == null) reason = "未取得写入结果"
            else if (path.startsWith("/workspace/")) {
                if (text?.metadata?.field("checkedDigest") == null) reason = "缺少文件回读凭据" else receipt = "file"
            } else receipt = "unverified"
        }
        toolName == "workspace_shell" -> receipt = "command"
    }
    val failed = reason != null
    val parts = if (!failed) outputParts else {
        val advice = "先核对实际状态再调整方案；不要原样重复调用，不要重试付费、被拒绝或可能产生副作用的操作。"
        val error = UIMessagePart.Text(buildJsonObject {
            put("success", false); put("error", reason); put("recovery", advice)
        }.toString())
        when {
            result != null && toolFailure(result) && text != null -> outputParts.map { part ->
                if (part !== text) part else text.copy(text = JsonObject(result + mapOf(
                    "success" to JsonPrimitive(false), "recovery" to JsonPrimitive(advice),
                    "error" to (result["error"] ?: JsonPrimitive(reason))
                )).toString())
            }
            toolName == "generate_image" && !text?.text.isNullOrBlank() -> listOf(text!!, error)
            else -> listOf(error)
        }
    }
    return copy(output = parts, metadata = JsonObject(metadata.orEmpty() + (CHECK_KEY to JsonPrimitive(if (failed) "failed" else receipt))))
}

internal fun UIMessagePart.Tool.receipt(): String? = when {
    isPending -> "pending"
    approvalState is ToolApprovalState.Denied -> "denied"
    else -> metadata?.field(CHECK_KEY)
}

internal class FailureGuard {
    private var previous: String? = null
    private var failures = 0
    fun observe(name: String, input: String, failed: Boolean): Boolean {
        val key = if (failed) "$name\u0000$input" else null
        failures = if (!failed) 0 else if (key == previous) failures + 1 else 1
        previous = key
        return failures >= 3
    }
}
