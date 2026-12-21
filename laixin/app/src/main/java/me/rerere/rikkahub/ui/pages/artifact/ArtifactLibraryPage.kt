package me.rerere.rikkahub.ui.pages.artifact

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.MoreVertical
import me.rerere.hugeicons.stroke.Star
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.artifact.*
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.theme.CustomColors
import org.koin.compose.koinInject

internal val LocalWorkOrigin = compositionLocalOf { WorkOrigin() }
internal val LocalWorkTarget = compositionLocalOf<String?> { null }
internal fun workTime(time: Long): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(time))
internal fun Context.notifyWork(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
internal fun CoroutineScope.workAction(context: Context, block: suspend () -> Unit) = launch {
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        context.notifyWork(e.message?.take(140) ?: "操作失败，请检查可用空间后重试")
    }
}

@Composable
fun ArtifactLibraryPage(repository: WorkArtifactRepository = koinInject()) {
    val artifacts by repository.artifacts.collectAsStateWithLifecycle()
    val broken by repository.unreadable.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var favorites by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf<WorkArtifact?>(null) }
    var deleting by remember { mutableStateOf<WorkArtifact?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(repository, failed) {
        if (!failed) try {
            repository.open()
            loaded = true
        } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
    }
    val filtered = remember(artifacts, query, favorites) { artifacts.filter { it.matches(query, favorites) } }
    Scaffold(
        topBar = {
            TopAppBar(title = { Text(stringResource(R.string.artifact_library_title)) }, navigationIcon = { BackButton() },
                colors = CustomColors.topBarColors)
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
            OutlinedTextField(value = query, onValueChange = { query = it.take(100) }, singleLine = true,
                modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge,
                placeholder = { Text("搜索作品名称、来源与版本说明") },
                trailingIcon = { if (query.isNotEmpty()) TextButton(onClick = { query = "" }) { Text("清除") } })
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!favorites, { favorites = false }, label = { Text("全部 · ${artifacts.size}") })
                FilterChip(favorites, { favorites = true }, label = { Text("已收藏 · ${artifacts.count { it.favorite }}") })
            }
            if (broken > 0) Text("有 $broken 份清单无法读取，原文件已保留。", color = MaterialTheme.colorScheme.error)
            when {
                failed -> TextButton(onClick = { failed = false }) { Text("作品库读取失败，点此重试") }
                !loaded -> LinearProgressIndicator(Modifier.fillMaxWidth())
                filtered.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(if (artifacts.isEmpty()) stringResource(R.string.artifact_library_empty) else "没有符合条件的作品",
                            style = MaterialTheme.typography.titleMedium)
                        Text(if (artifacts.isEmpty()) "在聊天里请助手写一份离线网页，展开网页卡片，点「保存作品」。也可以从工作区的网页预览中保存。"
                            else "试试其他关键词，或切换到全部。", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                else -> LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)) {
                    items(filtered, key = { it.id }) { work ->
                        var menu by remember { mutableStateOf(false) }
                        Card(onClick = { selected = work.id }, modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.large) {
                            Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("网页  /  第 ${work.current.number} 版", style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary)
                                    Text(work.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.titleMedium)
                                    Text(work.current.origin.label.ifBlank { "本地作品" }, maxLines = 1,
                                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                    Text(workTime(work.current.time), style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { scope.workAction(context) { repository.star(work.id) } }) {
                                    Icon(HugeIcons.Star, if (work.favorite) "取消收藏" else "收藏",
                                        tint = if (work.favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)
                                }
                                Box {
                                    IconButton(onClick = { menu = true }) { Icon(HugeIcons.MoreVertical, "更多") }
                                    DropdownMenu(menu, { menu = false }) {
                                        DropdownMenuItem(text = { Text("重命名") }, onClick = { menu = false; renaming = work })
                                        DropdownMenuItem(text = { Text("复制为新作品") }, onClick = {
                                            menu = false
                                            scope.workAction(context) {
                                                val code = repository.read(work.id, work.current.number)
                                                repository.create("副本 · ${work.title}", code, work.current.origin)
                                                context.notifyWork("已复制当前版本")
                                            }
                                        })
                                        DropdownMenuItem(text = { Text("删除", color = MaterialTheme.colorScheme.error) },
                                            onClick = { menu = false; deleting = work })
                                    }
                                }
                            }
                        }
                    }
                    item { Text("作品保存在本机，不会随原对话删除。换机前请单独导出。", style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
    }
    artifacts.find { it.id == selected }?.let { work ->
        var number by rememberSaveable(work.id, work.current.number) { mutableIntStateOf(work.current.number) }
        val version = work.versions.find { it.number == number } ?: work.current
        key(work.id, version.number, work.current.number) {
            var page by remember { mutableStateOf<String?>(null) }
            var problem by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(Unit) {
                try { page = repository.read(work.id, version.number) } catch (e: CancellationException) { throw e }
                catch (e: Exception) { problem = e.message ?: "无法打开版本" }
            }
            if (page != null) {
                WorkStudio(page!!, work.title, version.origin, work, version.number, { number = it }, { selected = null })
            } else if (problem != null) {
                VersionPicker(work, problem, { number = it }, { selected = null })
            } else {
                AlertDialog(onDismissRequest = { selected = null }, confirmButton = {}, text = { LinearProgressIndicator() })
            }
        }
    }
    renaming?.let { work ->
        var title by remember(work.id) { mutableStateOf(work.title) }
        AlertDialog(onDismissRequest = { renaming = null }, title = { Text("重命名") }, text = {
            OutlinedTextField(title, { title = it.take(80) }, label = { Text("作品名称") }, singleLine = true)
        }, confirmButton = {
            TextButton(enabled = title.isNotBlank(), onClick = { scope.workAction(context) {
                repository.rename(work.id, title); renaming = null
            } }) { Text("保存") }
        }, dismissButton = { TextButton(onClick = { renaming = null }) { Text("取消") } })
    }
    deleting?.let { work ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text(stringResource(R.string.artifact_delete_title)) },
            text = { Text(stringResource(R.string.artifact_delete_message, work.title)) },
            confirmButton = { TextButton(onClick = {
                deleting = null
                scope.workAction(context) { repository.delete(work.id, work.current.number) }
            }) { Text("删除") } }, dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } })
    }
}

@Composable
internal fun VersionPicker(work: WorkArtifact, error: String?, pick: (Int) -> Unit, close: () -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Text(stringResource(R.string.artifact_versions_title)) }, text = {
        Column {
            Text(error ?: "先查看任意一版，再决定是否恢复。恢复会新增版本，不会覆盖历史。")
            LazyColumn(Modifier.heightIn(max = 340.dp)) {
                items(work.versions.asReversed(), key = { it.number }) { version ->
                    TextButton(onClick = { pick(version.number) }) {
                        Column(Modifier.fillMaxWidth()) {
                            val current = if (version == work.current) "  ·  当前" else ""
                            Text("第 ${version.number} 版$current   ${version.note}")
                            Text("${workTime(version.time)}  ·  ${version.bytes} 字节", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = close) { Text("关闭") } })
}

@Composable
internal fun SaveWorkDialog(html: String, suggestedTitle: String, origin: WorkOrigin, close: () -> Unit) {
    val context = LocalContext.current
    val repo: WorkArtifactRepository = koinInject()
    val works by repo.artifacts.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val suggested = LocalWorkTarget.current
    var title by remember { mutableStateOf(suggestedTitle.take(80)) }
    var target by remember { mutableStateOf<WorkArtifact?>(null) }
    var selecting by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    LaunchedEffect(repo) {
        try {
            repo.open()
            target = repo.artifacts.value.find { it.id == suggested }
            ready = true
        } catch (e: CancellationException) { throw e } catch (_: Exception) {
            context.notifyWork("作品库暂时不可用"); close()
        }
    }
    AlertDialog(onDismissRequest = { if (!busy) close() }, title = { Text(if (selecting) "选择作品" else "保存作品") },
        text = {
            if (selecting) {
                LazyColumn(Modifier.heightIn(max = 350.dp)) {
                    items(works, key = { it.id }) { work ->
                        TextButton(onClick = { target = work; selecting = false }) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(work.title)
                                Text("第 ${work.current.number} 版 · ${workTime(work.current.time)}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            } else Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val work = target
                if (work == null) {
                    OutlinedTextField(title, { title = it.take(80) }, singleLine = true, label = { Text("新作品名称") })
                } else {
                    Text("为「${work.title}」新增第 ${work.current.number + 1} 版，保留旧版。")
                    OutlinedTextField(note, { note = it.take(80) }, label = { Text("修改说明（可选）") })
                    TextButton(onClick = { target = null }) { Text("改为新建作品") }
                }
                if (works.isNotEmpty()) TextButton(onClick = { selecting = true }) { Text("选择已有作品，存为新版") }
                Text("保存独立的本机副本，不改原文件。", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            if (!selecting) TextButton(enabled = ready && !busy && (target != null || title.isNotBlank()), onClick = {
                if (!busy) {
                    busy = true
                    val work = target
                    scope.workAction(context) {
                        try {
                            val saved = if (work == null) repo.create(title, html, origin)
                            else repo.append(work.id, work.current.number, html, origin, note.ifBlank { "继续创作" })
                            context.notifyWork(if (saved == work) "与当前版本一致，未重复保存" else "已保存到「${saved.title}」第 ${saved.current.number} 版")
                            close()
                        } finally { busy = false }
                    }
                }
            }) { Text(if (target == null) "新建并保存" else "保存新版") }
        }, dismissButton = { TextButton(enabled = !busy, onClick = { if (selecting) selecting = false else close() }) {
            Text(if (selecting) "返回" else "取消")
        } })
}
