package me.rerere.rikkahub.ui.components.ai

import me.rerere.rikkahub.ui.tide.*

import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.service.LongChat

@Composable
internal fun LongChatPanel(c:Conversation,a:Assistant,update:(Assistant)->Unit,dismiss:()->Unit, tile: Boolean = false) {
    var show by remember(c.id){mutableStateOf(false)}
    if (tile) TideTool(Glyph.Time, "长久会话") { show = true }
    else ListItem(headlineContent={Text("长久会话")},supportingContent={Text("${c.totalNodes} 条消息 · 时间线、珍藏与记忆")},modifier=Modifier.clickable {show=true})
    if(!show) return
    val context=LocalContext.current
    val id=c.id.toString()
    val prefs=remember(id){LongChat.prefs(context,id)}
    val repo = org.koin.compose.koinInject<me.rerere.rikkahub.data.repository.ConversationRepository>()
    val modelId = a.chatModelId ?: me.rerere.rikkahub.ui.context.LocalSettings.current.chatModelId
    val capKey = "capacity_$modelId"
    var capacity by remember(capKey) { mutableStateOf(prefs.getInt(capKey, 0).takeIf { it > 0 }?.toString().orEmpty()) }
    val granted = prefs.getString("grantedTo", a.id.toString()) == a.id.toString()
    var semantic by remember { mutableStateOf(granted && prefs.getBoolean("semantic", false)) }
    val scope = rememberCoroutineScope()
    var enabled by remember {mutableStateOf(a.autoCompressEnabled)}
    var recall by remember {mutableStateOf(granted && prefs.getBoolean("recall",false))}
    var pins by remember {mutableStateOf(granted && prefs.getBoolean("pins",false))}
    var budget by remember {mutableStateOf(prefs.getInt("budget",0)>0)}
    var tokens by remember {mutableIntStateOf(prefs.getInt("tokens",0))}
    val notes=remember {mutableStateMapOf<String,String>().apply { for(key in listOf("notes")+LongChat.categories) put(key,prefs.getString(if(key=="notes") key else "note_$key","").orEmpty()) }}
    var tab by remember {mutableIntStateOf(0)}
    var history by remember {mutableStateOf(listOf<Pair<Int,String>>())}
    var days by remember { mutableStateOf(emptyMap<String,Int>()) }
    var day by remember {mutableStateOf("")}
    var selected by remember {mutableStateOf(emptySet<String>())}
    var saved by remember {mutableStateOf(prefs.getStringSet("treasures",emptySet()).orEmpty().toSet())}
    var shared by remember {mutableStateOf(if (granted) prefs.getStringSet("shared",emptySet()).orEmpty().toSet() else emptySet())}
    var busy by remember {mutableStateOf(true)}
    var starts by remember(tab, day) { mutableStateOf(listOf(0)) }
    var hits by remember { mutableStateOf(listOf<me.rerere.rikkahub.data.repository.PreviewHit>()) }
    var error by remember { mutableStateOf("") }
    LaunchedEffect(id, c.window?.version, tab, starts, day, saved) {
        busy = true
        error = ""
        hits = emptyList()
        try {
            when (tab) {
                1 -> history = withContext(Dispatchers.IO) { LongChat.history(context, id, c.window?.epoch.orEmpty(), c.totalNodes) }
                3 -> days = repo.reader.dates(c)
                2, 5 -> hits = repo.reader.list(c, starts.last(), day = day.takeIf { tab == 5 }, saved = saved.takeIf { tab == 2 })
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = "本地记录读取失败，请稍后重试" }
        finally { busy = false }
    }
    fun persist(){prefs.edit().putStringSet("treasures",saved.toSet()).putStringSet("shared",shared.toSet()).apply()}
    fun save(){
        val edit=prefs.edit().putBoolean("recall",recall).putBoolean("pins",pins).putInt("budget",if(budget)40000 else 0).putInt("tokens",tokens)
        notes.forEach { (key,text)->edit.putString(if(key=="notes") key else "note_$key",text) }
        edit.putBoolean("semantic", semantic && recall)
        edit.putString("grantedTo", a.id.toString()).putStringSet("shared", shared.toSet())
        if (capacity.isBlank()) edit.remove(capKey) else capacity.toIntOrNull()?.takeIf { it in 2048..2000000 }?.let { edit.putInt(capKey, it) }
        edit.apply()
        if(enabled!=a.autoCompressEnabled) update(a.copy(autoCompressEnabled=enabled))
    }
    fun jump(i:Int, node: String? = null){
        if(i !in 0 until c.totalNodes) return
        if (granted) save()
        LongChat.jump.tryEmit(id to (node ?: "#$i"))
        show=false
        dismiss()
    }
    val names=listOf("长久会话","分段摘要","珍藏此刻","回忆时间线","分类记忆",day)
    AlertDialog(onDismissRequest={show=false},title={Text(names[tab])},text={
        when(tab){
            0 -> Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text("${c.totalNodes} 条消息 · ${saved.size} 条手动珍藏")
                if (!granted) Text("助手已更换。请先核对分类记忆，再保存并重新授权旧原文。")
                Text(prefs.getString("status", null) ?: "摘要只用于衔接上下文，不会替换原文。", style=MaterialTheme.typography.bodySmall)
                OutlinedTextField(capacity, { capacity = it.filter(Char::isDigit).take(7) },
                    label = { Text("当前模型总容量 · 留空自动") }, singleLine = true,
                    isError = capacity.isNotBlank() && (capacity.toIntOrNull() ?: 0) !in 2048..2000000)
                Text("按本会话和模型保存。未知模型按 32768 估算，先预留回复空间；如服务商另有限制请手动填写。", style = MaterialTheme.typography.bodySmall)
                Text("请求输入预算 · 估算")
                FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) { for(n in listOf(0,8000,16000,32000,64000)) FilterChip(tokens==n,{tokens=n},{Text(if(n==0) "自动" else "${n/1000}K")}) }
                for(pair in listOf(3,2,1,4).chunked(2)) Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    for(i in pair) FilledTonalButton({tab=i},Modifier.weight(1f),shape=MaterialTheme.shapes.small,contentPadding=PaddingValues(6.dp)){Text(names[i])}
                }
                Option("此助手自动压缩",enabled){enabled=it}
                Text("自动压缩会在正常回复后按需整理一段，使用摘要模型并可能收费。关闭后不再自动调用。", style=MaterialTheme.typography.bodySmall)
                if (enabled) {
                    Option("按话题、关键词与日期找回本窗旧原文",recall){recall=it}
                    if (recall) {
                        Option("用记忆库的嵌入模型重排候选", semantic) { semantic = it }
                        Text("须同时启用记忆库召回、配置嵌入模型。开启会发送问题和最多 12 段原文片段给该服务，可能收费；失败只用本地检索。", style=MaterialTheme.typography.bodySmall)
                    }
                    Option("带上旧版收藏原文",pins){pins=it}
                    Option("超过 4 万字符提前压缩",budget){budget=it}
                    Text("授权珍藏和旧版收藏合计最多 3 条；话题召回最多 3 条。仅限本会话当前分支。",style=MaterialTheme.typography.bodySmall)
                }
            }
            4 -> Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text("仅本会话。开启自动压缩后每轮随请求发送给聊天模型。清空并保存即可删除。")
                for(key in listOf("notes")+LongChat.categories) OutlinedTextField(notes[key].orEmpty(),{notes[key]=it.take(if(key=="notes")1200 else 250)},label={Text(if(key=="notes")"自由记录" else key)},maxLines=5)
            }
            1 -> LazyColumn {if(history.isEmpty()) item {Text(if(busy)"正在读取…" else "成功压缩后会显示分段摘要。")};items(history.size){i->Text(history[i].second,Modifier.clickable {jump(history[i].first)}.padding(8.dp));HorizontalDivider()}}
            3 -> {val dates=days.keys.toList(); LazyColumn {if(dates.isEmpty())item{Text(error.ifBlank {if(busy)"正在读取…" else "暂无记录"})};items(dates.size){i->val d=dates[i];TextButton({day=d;selected=emptySet();tab=5}){Text("$d · ${days[d]} 条")}}}}
            else -> {
                val rows=hits.take(80)
                Column {
                    Text("点原文回到聊天。勾选后可成组珍藏，修改即时保存。",style=MaterialTheme.typography.bodySmall)
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        if(tab==5) TextButton({scope.launch {
                            val target = day
                            runCatching { repo.reader.dayKeys(c,target) }.onSuccess { if(day==target && tab==5) selected=it }
                                .onFailure { error="选取失败，请重试" }
                        }}) { Text("选中整天") }
                        if(starts.size>1) TextButton({starts=starts.dropLast(1)}) { Text("上一页") }
                        if(hits.size>80) TextButton({starts=starts+hits[80].at}) { Text("下一页") }
                    }
                    if(selected.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState())) {
                        TextButton({saved=saved+selected;shared=shared-selected;persist();selected=emptySet()}){Text("仅珍藏 ${selected.size} 条")}
                        TextButton({saved=saved+selected;shared=shared+selected;persist();selected=emptySet()}){Text("珍藏并供模型参考")}
                        TextButton({saved=saved-selected;shared=shared-selected;persist();selected=emptySet()}){Text("移除珍藏")}
                    }
                    LazyColumn(Modifier.weight(1f,false)) {
                        if(rows.isEmpty()) item {Text(error.ifBlank {if(busy) "正在读取…" else "暂无记录"})}
                        items(rows.size){n->
                            val m=rows[n];val i=m.at;val key=m.message
                            Row {
                                Checkbox(key in selected,{selected=if(it)selected+key else selected-key})
                                Column(Modifier.weight(1f).clickable {jump(i, m.id.toString())}.padding(vertical=8.dp)) {
                                    Text(m.date.replace('T',' ')+when{key in shared->" · 可参考";key in saved->" · 珍藏";m.favorite->" · 原收藏";else->""},style=MaterialTheme.typography.labelSmall)
                                    Text(m.text.ifBlank {"查看附件或工具结果"},maxLines=4)
                                }
                            };HorizontalDivider()
                        }
                    }
                }
            }
        }
    },confirmButton={Button({if(tab==0){save();show=false}else{selected=emptySet();tab=if(tab==5)3 else 0}}, enabled = tab != 0 || capacity.isBlank() || (capacity.toIntOrNull() ?: 0) in 2048..2000000){Text(if(tab==0)"保存" else "返回")}},dismissButton={if(tab==0)TextButton({show=false}){Text("取消")}})
}

@Composable private fun Option(title:String, selected:Boolean, set:(Boolean)->Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
            value = selected, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = set,
        ),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f))
        Switch(checked = selected, onCheckedChange = null)
    }
}
