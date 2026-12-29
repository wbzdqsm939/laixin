package me.rerere.rikkahub.ui.pages.artifact

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.ByteArrayOutputStream
import kotlin.uuid.Uuid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.rerere.ai.provider.Modality
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.artifact.*
import me.rerere.rikkahub.data.datastore.*
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalSettings
import org.koin.compose.koinInject

@Composable
internal fun WorkStudio(
    html: String,
    title: String = webTitle(html),
    origin: WorkOrigin = LocalWorkOrigin.current,
    work: WorkArtifact? = null,
    number: Int? = null,
    pick: (Int) -> Unit = {},
    close: () -> Unit,
) {
    val repo: WorkArtifactRepository = koinInject()
    val chats: ConversationRepository = koinInject()
    val nav = LocalNavController.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var popup by remember { mutableStateOf("") }
    var source by remember { mutableStateOf(false) }
    var run by remember { mutableIntStateOf(0) }
    val state = remember(html, run) { PreviewState() }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { uri ->
        if (uri != null) scope.workAction(context) {
            withContext(Dispatchers.IO) {
                val bytes = html.toByteArray()
                checkNotNull(context.contentResolver.openOutputStream(uri, "wt")) { "无法打开导出位置" }.use { it.write(bytes) }
                checkNotNull(context.contentResolver.openInputStream(uri)) { "已写入，但无法回读校验" }.use { input ->
                    val chunk = ByteArray(8192)
                    var count = 0
                    while (true) {
                        val n = input.read(chunk)
                        if (n < 0) break
                        check(n > 0 && count + n <= bytes.size && (0 until n).all { chunk[it] == bytes[count + it] }) { "导出文件不一致" }
                        count += n
                    }
                    check(count == bytes.size) { "导出文件不完整" }
                }
            }
            context.notifyWork("已导出并核对文件")
        }
    }
    val original = work?.versions?.firstOrNull { it.origin.conversation != null }?.origin ?: origin
    fun back() {
        if (work != null && number != work.current.number) pick(work.current.number) else close()
    }
    Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val version = if (number == null) "" else "第 $number 版 · "
                        Text("${version}离线预览 · 仅内嵌资源", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { source = !source }) { Text(if (source) "运行" else "源码") }
                    TextButton(onClick = ::back) { Text(if (work != null && number != work.current.number) "返回" else "关闭") }
                }
                HorizontalDivider()
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    // 源码页不运行网页；重新运行更换内部 WebView，而不是替换布局树的宿主。
                    WorkPreview(html, Modifier.fillMaxSize(), state, active = !source)
                    if (source) {
                        val lines = remember(html) { html.chunked(4096) }
                        SelectionContainer {
                            LazyColumn(Modifier.fillMaxSize().padding(12.dp)) {
                                items(lines) { Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                            }
                        }
                    }
                }
                HorizontalDivider()
                if (work != null && number != null && number != work.current.number) {
                    FilledTonalButton(onClick = { popup = "restore" }, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                        Text("恢复第 $number 版，保留当前版本")
                    }
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (work == null) FilledTonalButton(onClick = { popup = "save" }) { Text("保存作品") }
                    TextButton(onClick = { popup = "edit" }) { Text("继续创作") }
                    TextButton(onClick = { popup = "review" }) { Text("让 AI 检查") }
                    if (work != null) TextButton(onClick = { popup = "versions" }) { Text("历史版本") }
                    TextButton(onClick = { popup = "logs" }) { Text("运行记录 · ${state.logs.size}") }
                    TextButton(onClick = { source = false; run++ }) { Text("重新运行") }
                    TextButton(onClick = {
                        val name = title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").take(70).trim().ifBlank { "网页" }
                        runCatching { export.launch("${name.removeSuffix(".html")}.html") }
                            .onFailure { context.notifyWork("系统文件选择器不可用") }
                    }) { Text("导出网页") }
                    if (work != null && original.conversation != null) TextButton(onClick = {
                        scope.workAction(context) {
                            val chat = checkNotNull(chats.windows.page(Uuid.parse(original.conversation), target = original.node)) { "原对话已删除，作品仍可使用" }
                            val node = chat.messageNodes.find { it.id.toString() == original.node }
                            if (node == null) context.notifyWork("原消息不存在，已打开原对话")
                            else if (node.currentMessage.id.toString() != original.message) context.notifyWork("原消息分支已切换，已定位到同一消息组")
                            close()
                            nav.clearAndNavigate(Screen.Chat(chat.id.toString(), nodeId = node?.id?.toString()))
                        }
                    }) { Text("原始对话") }
                }
            }
        }
        when (popup) {
            "save" -> SaveWorkDialog(html, title, origin) { popup = "" }
            "versions" -> if (work != null) VersionPicker(work, null, { popup = ""; pick(it) }, { popup = "" })
            "restore" -> if (work != null && number != null) AlertDialog(onDismissRequest = { popup = "" },
                title = { Text("恢复第 $number 版？") }, text = { Text("历史版本仍在，工作区文件不会改变。") },
                confirmButton = { TextButton(onClick = {
                    popup = ""
                    scope.workAction(context) {
                        val saved = repo.restore(work.id, work.current.number, number)
                        pick(saved.current.number)
                        context.notifyWork("当前为第 ${saved.current.number} 版")
                    }
                }) { Text("恢复") } }, dismissButton = { TextButton(onClick = { popup = "" }) { Text("取消") } })
            "logs" -> AlertDialog(onDismissRequest = { popup = "" }, title = { Text("本次运行记录") }, text = {
                SelectionContainer {
                    Text(state.logs.joinToString("\n\n").ifBlank { "暂未捕获警告或错误，不代表功能已全部通过。" },
                        Modifier.verticalScroll(rememberScrollState()))
                }
            }, confirmButton = { TextButton(onClick = { popup = "" }) { Text("关闭") } })
            "edit", "review" -> WorkRequest(html, state, origin, work, number, popup == "review",
                dismiss = { popup = "" }, done = { popup = ""; close() })
        }
    }
}

@Composable
private fun WorkRequest(
    html: String, state: PreviewState, origin: WorkOrigin, work: WorkArtifact?, number: Int?, review: Boolean,
    dismiss: () -> Unit, done: () -> Unit,
) {
    val chats: ConversationRepository = koinInject()
    val context = LocalContext.current
    val service: me.rerere.rikkahub.service.ChatService = koinInject()
    val settings = LocalSettings.current
    val scope = rememberCoroutineScope()
    val nav = LocalNavController.current
    var fresh by remember { mutableStateOf(origin.conversation == null) }
    var request by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val assistant = if (fresh) settings.getCurrentAssistant() else settings.assistants.find { it.id.toString() == origin.assistant }
    val model = assistant?.let { settings.findModelById(it.chatModelId ?: settings.chatModelId) }
    val provider = model?.findProvider(settings.providers)
    val supportsImage = model?.inputModalities?.contains(Modality.IMAGE) == true
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    val report = remember(review) {
        if (!review) "" else state.logs.joinToString("\n").ifBlank { "当前未捕获报错，仍需检查。" }.take(1800)
    }
    LaunchedEffect(review) {
        if (review && state.ready) photo = runCatching { state.capture() }.getOrNull()
    }
    AlertDialog(onDismissRequest = { if (!busy) dismiss() },
        title = { Text(if (review) "检查这份作品" else "继续创作") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (origin.conversation != null) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(!fresh, { fresh = false }, label = { Text("来源对话") })
                    FilterChip(fresh, { fresh = true }, label = { Text("新对话") })
                }
                Text(if (assistant == null || provider == null || model == null) "助手或模型不可用，请换用新对话或先配置模型。"
                    else "${assistant.name.ifBlank { "助手" }} · ${provider.name} / ${model.displayName.ifBlank { model.modelId }}",
                    style = MaterialTheme.typography.labelMedium)
                OutlinedTextField(request, { request = it.take(2000) }, modifier = Modifier.fillMaxWidth(), minLines = 2,
                    label = { Text(if (review) "重点检查什么？（可选）" else "想怎么改？") })
                if (review) {
                    Text(report, style = MaterialTheme.typography.bodySmall)
                    val bitmap = photo
                    if (supportsImage && bitmap != null) {
                        Image(bitmap.asImageBitmap(), "即将附加的网页截图", Modifier.fillMaxWidth().height(164.dp))
                        TextButton(onClick = { photo = null }) { Text("移除截图") }
                    } else Text(if (!supportsImage) "模型未标记图片输入能力，只附源码和运行记录。"
                        else "不附截图。需要截图时请在页面加载完成后从预览重新进入。")
                }
                Text("完整源码（${html.length} 字符）${if (review) "和以上检查资料" else ""}将放入聊天草稿。请先核对私密内容和接收方，点击发送后才会请求模型，可能计费。",
                    style = MaterialTheme.typography.bodySmall)
                Text("收到新网页后点「保存作品」，选择原作品即可保留两版。", style = MaterialTheme.typography.bodySmall)
            }
        }, confirmButton = {
            TextButton(enabled = !busy && assistant != null && provider != null && (review || request.isNotBlank()), onClick = {
                if (!busy) {
                    busy = true
                    val useNew = fresh
                    val picture = photo.takeIf { supportsImage }
                    scope.workAction(context) {
                        try {
                            val destination = if (useNew) Uuid.random() else {
                                val chat = checkNotNull(chats.tail(Uuid.parse(checkNotNull(origin.conversation)))) {
                                    "来源对话已删除，请选择新对话"
                                }
                                check(chat.assistantId.toString() == origin.assistant) { "来源助手已改变，请选择新对话" }
                                check(chat.currentMessages.lastOrNull()?.getTools()?.none { it.isPending } != false) { "请先处理待授权的工具，或选择新对话" }
                                check(!service.hasLiveJob(chat.id)) { "来源对话还在生成，请稍后再试或选择新对话" }
                                chat.id
                            }
                            val image = picture?.let { bitmap -> withContext(Dispatchers.Default) {
                                ByteArrayOutputStream().use {
                                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) { "截图处理失败，请移除截图" }
                                    it.toByteArray()
                                }
                            } }
                            val draft = WorkDraft(destination.toString(), work?.id, number, html, request, report, image,
                                checkNotNull(assistant).id.toString(), checkNotNull(model).id.toString())
                            val ticket = WorkDrafts.put(draft)
                            done()
                            nav.clearAndNavigate(Screen.Chat(destination.toString(), workTicket = ticket))
                        } finally { busy = false }
                    }
                }
            }) { Text("放入聊天草稿") }
        }, dismissButton = { TextButton(enabled = !busy, onClick = dismiss) { Text("取消") } })
}
