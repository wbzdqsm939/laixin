package me.rerere.rikkahub.ui.tide

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.*
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.favorite.NodeFavoriteAdapter
import me.rerere.rikkahub.data.model.*
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.FavoriteRepository
import me.rerere.rikkahub.ui.components.ai.AssistantPicker
import me.rerere.rikkahub.ui.components.ui.*
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.hooks.readBooleanPreference
import me.rerere.rikkahub.ui.pages.chat.ChatVM
import me.rerere.rikkahub.utils.navigateToChatPage
import org.koin.compose.koinInject
import kotlinx.coroutines.flow.first
import kotlin.uuid.Uuid

@Composable
private fun Tab(text: String, selected: Boolean, long: (() -> Unit)? = null, open: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Box(Modifier.heightIn(min = 44.dp).widthIn(max = 130.dp).combinedClickable(onClick = open, onLongClick = long),
        contentAlignment = Alignment.Center) {
        Text(text, Modifier.padding(horizontal = 9.dp, vertical = 7.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (selected) c.primary else c.onSurfaceVariant, style = lettering(14f, if (selected) 570 else 400))
        if (selected) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 3.dp).size(17.dp, 2.dp).background(c.primary, CircleShape))
    }
}

@Composable
private fun SearchResults(q: String, owner: Uuid, folder: String?, open: (TideEntry) -> Unit) {
    val db = koinInject<AppDatabase>()
    val rows by produceState<List<TideEntry>?>(null, q, owner, folder) {
        value = null
        delay(240)
        value = try { tideSearch(db, owner, folder, q) }
        catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
    }
    LazyColumn(Modifier.fillMaxSize()) {
        if (rows == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (rows?.isEmpty() == true) item { Text("没有找到相关会话", Modifier.padding(20.dp)) }
        items(rows.orEmpty(), key = { it.chat.id.toString() }) { row ->
            TideHistoryRow(row.chat, row.text, Modifier.clickable { open(row) }, drawer = true)
        }
    }
}

@Composable
private fun DrawerMarks(query: String, close: () -> Unit) {
    val repo = koinInject<FavoriteRepository>()
    val nav = LocalNavController.current
    val data by remember(repo) { repo.listByType(FavoriteType.NODE) }.collectAsStateWithLifecycle(emptyList())
    val marks = remember(data, query) {
        data.mapNotNull { entity ->
            val ref = NodeFavoriteAdapter.decodeRef(entity) ?: return@mapNotNull null
            val meta = NodeFavoriteAdapter.decodeMeta(entity) ?: return@mapNotNull null
            if (!"${meta.title} ${meta.previewText}".contains(query.trim(), true)) return@mapNotNull null
            ref to meta
        }
    }
    LazyColumn(Modifier.fillMaxSize()) {
        if (marks.isEmpty()) item { Text("点回复下方的书签，珍藏喜欢的话。", Modifier.padding(14.dp), style = lettering(14f)) }
        items(marks, key = { "${it.first.conversationId}:${it.first.nodeId}" }) { (ref, meta) ->
            Column(Modifier.fillMaxWidth().clickable {
                close(); navigateToChatPage(nav, ref.conversationId, nodeId = ref.nodeId)
            }.padding(horizontal = 5.dp, vertical = 15.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(meta.previewText.orEmpty().ifBlank { "查看原消息" }, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    style = lettering(14f, height = 24.5f))
                Text(meta.title ?: "新聊天", maxLines = 1, style = lettering(12f), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun Foot(icon: Glyph, text: String, click: () -> Unit) {
    Column(Modifier.widthIn(min = 47.dp).heightIn(min = 54.dp).clickable(onClick = click),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
        TideIcon(icon, 20.dp)
        Text(text, style = lettering(11f))
    }
}

@Composable
internal fun TideDrawer(settings: Settings, vm: ChatVM, current: Conversation, folders: List<Folder>,
                        selected: Uuid?, all: Boolean, choose: (Uuid?, Boolean) -> Unit,
                        newFolder: () -> Unit, rename: (Folder) -> Unit, remove: (Folder) -> Unit,
                        editName: () -> Unit, close: () -> Unit, wide: Boolean, updates: Boolean,
                        list: @Composable ColumnScope.() -> Unit) {
    val nav = LocalNavController.current
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val repo = koinInject<ConversationRepository>()
    val c = MaterialTheme.colorScheme
    val display = settings.displaySetting
    val name = display.userNickname.ifBlank { "我" }
    var marks by remember(settings.assistantId) { mutableStateOf(false) }
    var query by remember(settings.assistantId) { mutableStateOf("") }
    var extra by remember { mutableStateOf(false) }
    var folder by remember { mutableStateOf<Folder?>(null) }
    fun go(screen: Screen) { extra = false; close(); nav.navigate(screen) }
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 13.dp, top = 15.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("来信", style = lettering(24f, 600, 33f, tideSerif, 1.5f))
            Text("Inkwell", Modifier.padding(start = 9.dp).weight(1f), style = lettering(20f, 470, 29f, tideItalic), color = c.primary, maxLines = 1)
            if (!wide) TideButton(Glyph.Close, "关闭会话列表", click = close)
        }
        TideSearch(query, "搜索会话和消息", Modifier.padding(horizontal = 17.dp)) { query = it }
        Row(Modifier.fillMaxWidth().heightIn(min = 55.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 9.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Tab("全部", !marks && all) { marks = false; choose(null, true) }
            folders.forEach { f ->
                Tab(f.name, !marks && !all && selected == f.id, { folder = f }) { marks = false; choose(f.id, false) }
            }
            Tab("珍藏", marks) { marks = true }
            Tab("未归类", !marks && !all && selected == null) { marks = false; choose(null, false) }
            TideButton(Glyph.Plus, "新建文件夹", 18.dp, click = newFolder)
        }
        Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 15.dp)) {
            when {
                marks -> DrawerMarks(query, close)
                query.isNotBlank() -> SearchResults(query, settings.assistantId, if (all) null else selected?.toString().orEmpty()) {
                    close(); navigateToChatPage(nav, it.chat.id, nodeId = it.node)
                }
                else -> list()
            }
        }
        if (!WindowInsets.isImeVisible) {
            if (updates) UpdateCard(vm)
            BackupReminderCard(settings = settings, onClick = { go(Screen.Backup) })
            Row(Modifier.fillMaxWidth().padding(horizontal = 17.dp, vertical = 9.dp).heightIn(min = 46.dp)
                .clip(RoundedCornerShape(15.dp)).background(c.secondaryContainer).clickable { close(); navigateToChatPage(nav) },
                horizontalArrangement = Arrangement.spacedBy(9.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                TideIcon(Glyph.Pen, 18.dp, c.primary)
                Text("新对话", style = lettering(14f, 520), color = c.primary)
            }
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().heightIn(min = 75.dp).padding(start = 17.dp, end = 9.dp),
                verticalAlignment = Alignment.CenterVertically) {
                UIAvatar(name, display.userAvatar, modifier = Modifier.size(34.dp), onUpdate = {
                    vm.updateSettings(settings.copy(displaySetting = display.copy(userAvatar = it)))
                })
                Text(name, Modifier.weight(1f).clickable(onClick = editName).padding(horizontal = 8.dp, vertical = 10.dp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = lettering(15.5f, 560))
                Foot(Glyph.More, "更多") { extra = true }
                Foot(Glyph.Theme, "美化") { go(Screen.SettingDisplayTheme) }
                Foot(Glyph.Settings, "设置") { go(Screen.Setting) }
            }
        }
    }
    folder?.let { target ->
        TideSheet(target.name, { folder = null }) {
            TideRow(Glyph.Pen, "重命名文件夹") { folder = null; rename(target) }
            TideRow(Glyph.Close, "删除文件夹") { folder = null; remove(target) }
        }
    }
    if (extra) TideSheet("更多", { extra = false }) {
        AssistantPicker(settings = settings, onUpdateSettings = { next ->
            vm.updateSettings(next)
            scope.launch {
                val id = if (ctx.readBooleanPreference("create_new_conversation_on_start", true)) Uuid.random()
                    else repo.getConversationsOfAssistant(next.assistantId).first().firstOrNull()?.id ?: Uuid.random()
                extra = false; close(); navigateToChatPage(nav, id)
            }
        }, modifier = Modifier.fillMaxWidth(), onClickSetting = { go(Screen.AssistantDetail(settings.assistantId.toString())) })
        TideRow(Glyph.User, "助手") { go(Screen.Assistant) }
        TideRow(Glyph.Search, "搜索所有消息") { go(Screen.MessageSearch) }
        TideRow(Glyph.Time, "聊天历史") { go(Screen.History) }
        TideRow(Glyph.Mark, "全部收藏") { go(Screen.Favorite) }
        TideRow(Glyph.Book, "作品库") { go(Screen.ArtifactLibrary) }
        TideRow(Glyph.Text, "翻译") { go(Screen.Translator) }
        TideRow(Glyph.Image, "图片生成") { go(Screen.ImageGen) }
        TideRow(Glyph.Heart, "健康数据") { go(Screen.Health) }
        TideRow(Glyph.Dots, "小程序") { go(Screen.MiniAppManager) }
        TideRow(Glyph.Waves, "统计数据") { go(Screen.Stats) }
    }
}
