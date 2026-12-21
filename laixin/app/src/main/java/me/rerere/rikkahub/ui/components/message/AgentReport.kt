package me.rerere.rikkahub.ui.components.message

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.ai.*
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.pages.artifact.*
import org.koin.compose.koinInject

@Composable
internal fun AgentReport(parts: List<UIMessagePart>, workspace: String?, loading: Boolean) {
    val calls = remember(parts) { parts.filterIsInstance<UIMessagePart.Tool>() }
    if (calls.isEmpty()) return
    val statuses = calls.mapNotNull { it.receipt() }
    val files = calls.filter { it.receipt() == "file" && it.output.firstOrNull()?.metadata?.field("workspace") == workspace }
    val failures = statuses.count { it == "failed" }
    val denied = statuses.count { it == "denied" }
    val waiting = statuses.count { it == "pending" }
    val docs = statuses.count { it == "attachment" }
    val archives = calls.filter { it.receipt() == "archive" }
    val nav = LocalNavController.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo: WorkspaceRepository = koinInject()
    val origin = LocalWorkOrigin.current
    var page by remember { mutableStateOf<Pair<String, String>?>(null) }
    if (statuses.isNotEmpty() && (statuses.any { it != "returned" } || calls.size > 1)) {
        val summary = buildList {
            add("工具 ${calls.count { it.isExecuted }}/${calls.size}")
            if (waiting > 0) add("待确认 $waiting")
            if (failures > 0) add("失败 $failures")
            if (denied > 0) add("拒绝或中断 $denied")
            if (files.isNotEmpty()) add("写入时回读 ${files.size} 次")
            if (docs > 0) add("已核对附件 $docs 次")
            if (archives.isNotEmpty()) add("待导出压缩包 ${archives.size}")
            if (statuses.any { it == "command" || it == "unverified" }) add("命令或系统目录产物未核实")
        }
        Text(summary.joinToString(" · "), style = MaterialTheme.typography.labelSmall,
            color = if (failures > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (loading) return
    if (files.isNotEmpty() && workspace != null) {
        TextButton(onClick = { nav.navigate(Screen.WorkspaceDetail(workspace)) }) { Text("查看工作区 · 修改记录与撤销") }
        files.asReversed().distinctBy { (it.inputAsJson() as? JsonObject)?.field("path") }.forEach { tool ->
            val path = (tool.inputAsJson() as? JsonObject)?.field("path") ?: return@forEach
            val digest = tool.output.firstOrNull()?.metadata?.field("checkedDigest") ?: return@forEach
            if (path.substringAfterLast('.').lowercase() in setOf("html", "htm", "svg")) {
                TextButton(onClick = { scope.workAction(context) {
                    val history = repo.history(workspace)
                    val code = withContext(Dispatchers.IO) { history.readVerified(path, digest) }
                    page = path.substringAfterLast('/') to code
                } }) { Text("预览 ${path.substringAfterLast('/')}") }
            }
        }
    }
    page?.let { (name, code) -> WorkStudio(code, name, origin) { page = null } }
    archives.forEach { tool ->
        val pages = remember(tool.output) {
            val text = (tool.output.firstOrNull() as? UIMessagePart.Text)?.text.orEmpty()
            runCatching { checkedArchive(Json.parseToJsonElement(text).jsonObject) }.getOrNull().orEmpty()
                .filterKeys { it.substringAfterLast('.').lowercase() in setOf("html", "htm", "svg") }
        }
        pages.forEach { (name, code) -> HtmlCardBlock(code, origin, name) }
    }
}
