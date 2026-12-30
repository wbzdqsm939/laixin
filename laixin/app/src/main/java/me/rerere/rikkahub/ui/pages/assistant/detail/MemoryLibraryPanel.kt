package me.rerere.rikkahub.ui.pages.assistant.detail

import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.*
import org.koin.compose.koinInject
import java.text.DateFormat
import java.util.Date

private val profileLabels = listOf("称呼", "语言", "生日", "性别", "身份", "兴趣爱好", "生活习惯", "长期目标", "沟通偏好", "自定义")
private fun date(at: Long): String = if (at == 0L) "" else DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(at))

@Composable
private fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Option(label: String, value: Boolean, note: String = "", change: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (note.isNotBlank()) Hint(note)
        }
        Switch(checked = value, onCheckedChange = change)
    }
}

@Composable
private fun Section(label: String, content: @Composable ColumnScope.() -> Unit) {
    var open by remember { mutableStateOf(false) }
    OutlinedCard(Modifier.fillMaxWidth()) {
        TextButton({ open = !open }, Modifier.fillMaxWidth()) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Text(if (open) "收起" else "展开")
        }
        if (open) Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
private fun ModelChoice(title: String, selected: String, options: List<Pair<String, String>>, choose: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) {
            Text("$title · " + (options.firstOrNull { it.first == selected }?.second ?: "模型已不可用，请重选"))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.heightIn(max = 350.dp)) {
            options.forEach { (value, name) ->
                DropdownMenuItem(text = { Text(name) }, onClick = { open = false; choose(value) })
            }
        }
    }
}

@Composable
private fun LibrarySettings(book: ShelfBook, settings: Settings, update: ((ShelfOptions) -> ShelfOptions) -> Unit) {
    val o = book.options
    var editing by remember { mutableStateOf<Int?>(null) }
    Section("用户画像 · " + if (o.showProfile) "${o.profile.count { it.enabled }} 项启用" else "未启用") {
        Option("每轮附上画像", o.showProfile, "全部可选。只发送已勾选且非空的栏目，清空画像不影响常驻记忆。") {
            value -> update { it.copy(showProfile = value) }
        }
        o.profile.forEachIndexed { index, field ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(field.enabled, { value -> update { prefs -> prefs.copy(profile = prefs.profile.mapIndexed { i, p ->
                    if (i == index) p.copy(enabled = value) else p
                }) } })
                TextButton(onClick = { editing = index }, Modifier.weight(1f)) { Text("${field.name}：${field.text.take(72)}") }
                if (index > 0) TextButton(onClick = { update { prefs -> prefs.copy(profile = prefs.profile.toMutableList().apply {
                    add(index - 1, removeAt(index))
                }) } }) { Text("上移") }
            }
        }
        TextButton(onClick = { editing = -1 }, enabled = o.profile.size < 40) { Text("＋ 选择或添加栏目") }
    }
    editing?.let { index ->
        val original = o.profile.getOrNull(index)
        var name by remember(index) { mutableStateOf(original?.name.orEmpty()) }
        var value by remember(index) { mutableStateOf(original?.text.orEmpty()) }
        AlertDialog(onDismissRequest = { editing = null }, title = { Text("画像栏目") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    profileLabels.forEach { item -> TextButton({ name = if (item == "自定义") "" else item }) { Text(item) } }
                }
                OutlinedTextField(name, { name = it.take(48) }, label = { Text("栏目名称") }, singleLine = true)
                OutlinedTextField(value, { value = it.take(1200) }, label = { Text("想让助手了解的内容") }, minLines = 3)
                if (original != null) TextButton(onClick = {
                    update { prefs -> prefs.copy(profile = prefs.profile.filterIndexed { i, _ -> i != index }) }; editing = null
                }) { Text("删除栏目") }
            }
        }, confirmButton = { TextButton(onClick = {
            val field = ProfileField(name.trim(), value.trim(), original?.enabled ?: true)
            update { prefs -> prefs.copy(profile = prefs.profile.toMutableList().apply {
                if (index == -1) add(field) else set(index, field)
            }) }; editing = null
        }, enabled = name.isNotBlank()) { Text("保存") } }, dismissButton = { TextButton({ editing = null }) { Text("取消") } })
    }
    fun models(type: ModelType) = settings.providers.filter { it.enabled && (type != ModelType.EMBEDDING || it is ProviderSetting.OpenAI) }
        .flatMap { p -> p.models.filter { it.type == type }.map { m -> m.id.toString() to "${p.name} / ${m.displayName.ifBlank { m.modelId }}" } }
    Section("自动召回与 AI 权限") {
        Option("自动检索普通记忆", o.recall, "结合本轮输入与近期上下文，本地匹配关键词和近义词。无匹配时不附加。") { v -> update { it.copy(recall = v) } }
        if (o.recall) {
            var requested by remember(o.count) { mutableFloatStateOf(o.count.toFloat()) }
            Text("每轮最多 ${requested.toInt()} 条")
            Slider(requested, { requested = it }, valueRange = 1f..12f, steps = 10,
                onValueChangeFinished = { update { it.copy(count = requested.toInt().coerceIn(1, 12)) } })
            Hint("可选语义检索：选择后会将问题、近期上下文和普通记忆分批发至所选嵌入模型，可能计费。超时回退本地。需先在服务商添加 OpenAI 兼容的嵌入模型。")
            ModelChoice("召回", o.embedding, listOf("" to "仅本地") + models(ModelType.EMBEDDING)) { id -> update { it.copy(embedding = id) } }
        }
        Option("允许 AI 主动记忆", o.write, "通过聊天工具写入。手动锁定的条目、画像始终受保护。") { v -> update { it.copy(write = v) } }
        if (o.write) {
            Option("允许 AI 自选常驻", o.pin) { v -> update { it.copy(pin = v) } }
            Option("允许 AI 修改、合并与归档", o.revise, "常驻不等于锁定。AI 可更新未锁定的常驻内容，但不能取消或归档你手动设置的常驻。要防止改写，请锁定该条。") { v -> update { it.copy(revise = v) } }
        }
        Option("记忆写入引导", o.guide, "默认引导 AI 用第一人称「我」记录经历，如实写下对话中表达过的感受和心情变化。仅在写入和自动整理记忆时生效，不改变聊天人设。") { v -> update { it.copy(guide = v) } }
        if (o.guide) {
            var text by remember(o.instructions) { mutableStateOf(o.instructions) }
            OutlinedTextField(text, { text = it.take(2000) }, Modifier.fillMaxWidth(), label = { Text("引导提示词") }, minLines = 4, maxLines = 10)
            Row {
                TextButton(onClick = { update { it.copy(instructions = text.trim()) } }, enabled = text.isNotBlank() && text != o.instructions) { Text("保存引导") }
                TextButton(onClick = { text = DEFAULT_MEMORY_GUIDE; update { it.copy(instructions = DEFAULT_MEMORY_GUIDE) } }) { Text("恢复默认") }
            }
        }
    }
    Section("自动做梦与梦境日记") {
        Hint("独立授权。开启任一项后会将新对话摘录及最多 24 条未锁定的普通记忆发送给下方模型，可能产生费用。应用运行中、回复结束空闲 60 秒后处理，连续聊天会顺延。")
        ModelChoice("使用模型", o.model, listOf("" to "跟随发起聊天的助手") + models(ModelType.CHAT)) { id -> update { it.copy(model = id) } }
        Option("自动做梦", o.organize, "整理最近对话，提取、关联、合并普通记忆；不动画像、常驻和锁定项。") { v -> update { it.copy(organize = v) } }
        if (o.organize) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(3, 6, 12).forEach { n ->
                    FilterChip(selected = o.interval == n, onClick = { update { it.copy(interval = n) } }, label = { Text("每 $n 轮") })
                }
            }
            Hint("已累计 ${book.state.turns} 轮 · 允许修改时可更新和合并，否则只新增。")
        }
        Option("梦境日记", o.diary, "有新对话时，每库每天最多一篇。AI 虚构创作，独立保存，永不作为事实召回。") { v -> update { it.copy(diary = v) } }
        if (book.state.status.isNotBlank()) Hint("${date(book.state.updated)} ${book.state.status}")
    }
}

@Composable
internal fun MemoryLibraryPanel(assistant: Assistant, settings: Settings, repo: MemoryRepository = koinInject()) {
    val scope = assistant.memoryScope
    val owner = rememberCoroutineScope()
    val context = LocalContext.current
    fun apply(block: suspend () -> Unit) {
        owner.launch {
            try { block() } catch (e: CancellationException) { throw e }
            catch (_: Exception) { Toast.makeText(context, "未能保存，请刷新记忆库后重试", Toast.LENGTH_SHORT).show() }
        }
    }
    val stream = remember(scope) { repo.watch(scope) }
    val current by stream.collectAsStateWithLifecycle(initialValue = null)
    val book = current ?: return
    val diary by remember(scope) { repo.diaries(scope) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val pins = book.active.filter { it.now.pinned }
    val regular = book.active.filterNot { it.now.pinned }
    val archive = book.entries.filter { it.now.archived }
    Text(if (assistant.useGlobalMemory) "共享记忆库" else "${assistant.name.ifBlank { "当前助手" }} · 私人记忆库", style = MaterialTheme.typography.titleMedium)
    Hint(if (assistant.enableMemory) "常驻 ${pins.size} 条 · 每轮约 ${pins.sumOf { it.now.text.length } + book.options.portrait().length} 字（含画像）。固定过多会增加上下文消耗。" else "本库已停用，仍可整理内容和设置。")
    LibrarySettings(book, settings) { change -> apply { repo.configure(scope, change) } }
    var tab by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var edit by remember { mutableStateOf<ShelfEntry?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<ShelfEntry?>(null) }
    var limit by remember(tab, query) { mutableIntStateOf(24) }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("常驻 ${pins.size}", "普通 ${regular.size}", "归档 ${archive.size}", "梦境 ${diary.size}").forEachIndexed { i, title ->
            FilterChip(tab == i, onClick = { tab = i; query = "" }, label = { Text(title) })
        }
    }
    if (tab == 3) Hint("梦境日记 · AI 虚构作品，不属于事实记忆。关闭生成后已有作品仍可查看。")
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(query, { query = it }, Modifier.weight(1f), singleLine = true, label = { Text(if (tab == 3) "搜索日记" else "搜索当前分组") })
        if (tab < 2) TextButton({ adding = true }) { Text("＋ 添加") }
    }
    val filtered = listOf(pins, regular, archive, diary)[tab].filter { it.now.text.contains(query.trim(), true) }
    if (filtered.isEmpty()) Hint(when (tab) {
        0 -> "尚无匹配的常驻记忆。可在普通记忆中点「设为常驻」。"
        3 -> "暂时没有匹配的梦境。"
        else -> "没有匹配的记忆。"
    })
    val target = if (tab == 3) ShelfCodec.diaryKey(scope) else scope
    filtered.take(limit).forEach { entry -> key(entry.id) {
        val page = entry.now
        var details by remember { mutableStateOf(false) }
        fun act(action: String) = apply { repo.manual(target, entry, action) }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Hint("#${entry.id}  ${page.source}  ${date(page.at)}" + if (page.locked) " · 已锁定" else "")
                SelectionContainer { Text(if (details || page.text.length < 320) page.text else page.text.take(320) + "…") }
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    if (tab < 2) {
                        TextButton({ act("pin") }) { Text(if (page.pinned) "取消常驻" else "设为常驻") }
                        TextButton({ act("lock") }) { Text(if (page.locked) "解锁" else "锁定") }
                        TextButton({ edit = entry }) { Text("编辑") }
                    }
                    if (tab != 3) TextButton({ act("archive") }) { Text(if (page.archived) "恢复" else "归档") }
                    TextButton({ details = !details }) { Text(if (details) "收起" else "详情") }
                    if (tab >= 2) TextButton({ deleting = entry }) { Text("删除") }
                }
                if (details) {
                    if (page.chat.isNotBlank()) Hint("来源会话：${page.chat}")
                    if (page.author.isNotBlank()) Hint("记录助手：${page.author}")
                    if (entry.page.history.isNotEmpty()) {
                        TextButton({ act("undo") }) { Text("撤销上一次变化") }
                        entry.page.history.forEach { old -> Hint("${date(old.at)} ${old.source}\n${old.text}") }
                    }
                }
            }
        }
    } }
    if (filtered.size > limit) TextButton({ limit += 24 }) { Text("再显示 24 条") }
    if (adding || edit != null) {
        val original = edit
        var text by remember(original) { mutableStateOf(original?.now?.text.orEmpty()) }
        fun close() { adding = false; edit = null }
        AlertDialog(onDismissRequest = ::close, title = { Text(if (original != null) "编辑记忆" else if (tab == 0) "添加常驻记忆" else "添加普通记忆") },
            text = { OutlinedTextField(text, { text = it }, minLines = 4, maxLines = 12, label = { Text("记忆内容 · ${text.length}/12000") }) },
            confirmButton = { TextButton(onClick = {
                val pin = tab == 0
                apply { repo.manual(scope, original, if (original == null && pin) "createPin" else if (original == null) "create" else "edit", text) }
                close()
            }, enabled = text.isNotBlank() && text.length <= 12000) { Text("保存") } },
            dismissButton = { TextButton(::close) { Text("取消") } })
    }
    deleting?.let { item ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("永久删除？") }, text = { Text("内容与修改历史将一起删除，无法撤销。") },
            confirmButton = { TextButton({ apply { repo.manual(target, item, "delete") }; deleting = null }) { Text("删除") } },
            dismissButton = { TextButton({ deleting = null }) { Text("取消") } })
    }
}
