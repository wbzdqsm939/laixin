package me.rerere.rikkahub.ui.pages.extensions.workspace

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.data.artifact.ProjectChange
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.ui.pages.artifact.workTime
import org.koin.compose.koinInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun ChangeHistoryDialog(id: String, refresh: () -> Unit, close: () -> Unit) {
    val repo: WorkspaceRepository = koinInject()
    val scope = rememberCoroutineScope()
    var records by remember(id) { mutableStateOf<List<ProjectChange>?>(null) }
    var chosen by remember(id) { mutableStateOf<ProjectChange?>(null) }
    var clearing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    suspend fun load() {
        try { records = repo.history(id).listAsync() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { status = "记录读取失败，可清空记录后重试。"; records = emptyList() }
    }
    LaunchedEffect(id) { load() }
    AlertDialog(onDismissRequest = { if (!busy) close() }, title = { Text("文件修改记录") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("只记录助手用写入、编辑工具修改的 /workspace 文件。最多保留 50 条、32 MB 备份。终端命令及系统目录不在此列。", style = MaterialTheme.typography.bodySmall)
            if (status.isNotEmpty()) Text(status, color = MaterialTheme.colorScheme.primary)
            if (records == null || busy) LinearProgressIndicator()
            if (records?.isEmpty() == true) Text("暂无可用记录")
            LazyColumn(Modifier.heightIn(max = 350.dp)) {
                items(records.orEmpty(), key = { it.id }) { change ->
                    ListItem(headlineContent = { Text(change.path) }, supportingContent = {
                        val action = if (change.before == null) "新建" else "修改"
                        Text("$action · ${change.size} 字节\n${workTime(change.time)}")
                    }, trailingContent = {
                        TextButton(enabled = !busy && records?.firstOrNull { it.path == change.path } == change,
                            onClick = { chosen = change }) { Text("撤销") }
                    })
                }
            }
        }
    }, confirmButton = { TextButton(enabled = !busy, onClick = close) { Text("关闭") } },
        dismissButton = { TextButton(enabled = !busy, onClick = { clearing = true }) { Text("清空记录") } })
    val item = chosen
    if (item != null || clearing) {
        fun dismiss() { chosen = null; clearing = false }
        AlertDialog(onDismissRequest = ::dismiss, title = { Text(if (item == null) "清空所有备份？" else "确认撤销？") },
            text = { Text(when {
                item == null -> "不会删除项目文件，清空后无法再撤销这些修改。"
                item.before == null -> "将删除助手新建的 ${item.path}。如果文件已改变，操作会取消。"
                else -> "将恢复 ${item.path} 的上个版本。若文件已改变，不会覆盖。"
            }) }, confirmButton = { TextButton(enabled = !busy, onClick = {
                if (!busy) {
                    busy = true
                    dismiss()
                    scope.launch {
                        try {
                            val history = repo.history(id)
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                if (item == null) history.clear() else history.undo(item.id)
                            }
                            status = if (item == null) "已清空备份" else "已撤销，并核对了文件"
                            refresh()
                            load()
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { status = e.message ?: "操作未完成" }
                        finally { busy = false }
                    }
                }
            }) { Text("确认") } }, dismissButton = { TextButton(onClick = ::dismiss) { Text("取消") } })
    }
}

private suspend fun me.rerere.rikkahub.data.artifact.ProjectHistory.listAsync() =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { list() }
