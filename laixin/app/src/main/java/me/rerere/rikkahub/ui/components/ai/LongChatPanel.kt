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
    else ListItem(headlineContent={Text("长久会话")},supportingContent={Text("${c.messageNodes.size} 条消息 · 时间线、珍藏与记忆")},modifier=Modifier.clickable {show=true})
    if(!show) return
    val context=LocalContext.current
    val id=c.id.toString()
    val prefs=remember(id){LongChat.prefs(context,id)}
    var enabled by remember {mutableStateOf(a.autoCompressEnabled)}
    var recall by remember {mutableStateOf(prefs.getBoolean("recall",false))}
    var pins by remember {mutableStateOf(prefs.getBoolean("pins",false))}
    var budget by remember {mutableStateOf(prefs.getInt("budget",0)>0)}
    var tokens by remember {mutableIntStateOf(prefs.getInt("tokens",0))}
    val notes=remember {mutableStateMapOf<String,String>().apply { for(key in listOf("notes")+LongChat.categories) put(key,prefs.getString(if(key=="notes") key else "note_$key","").orEmpty()) }}
    var tab by remember {mutableIntStateOf(0)}
    var history by remember {mutableStateOf(listOf<Pair<Int,String>>())}
    var days by remember {mutableStateOf(emptyMap<String,List<Int>>())}
    var day by remember {mutableStateOf("")}
    var selected by remember {mutableStateOf(emptySet<String>())}
    var saved by remember {mutableStateOf(prefs.getStringSet("treasures",emptySet()).orEmpty().toSet())}
    var shared by remember {mutableStateOf(prefs.getStringSet("shared",emptySet()).orEmpty().toSet())}
    var busy by remember {mutableStateOf(true)}
    val ms=remember(c.messageNodes){c.currentMessages}
    LaunchedEffect(id,ms) {
        busy=true
        val pair=withContext(Dispatchers.IO){
            val visible=ms.indices.filter { i -> ms[i].toText().let { it.trim()!="[SKIP]" && !it.contains("[主动消息上下文]") } }
            visible.groupBy {ms[it].createdAt.toString().take(10)}.toSortedMap(reverseOrder()) to LongChat.lock(id).let { lock ->
                lock.lock()
                try { LongChat.history(context,id,ms) } finally {lock.unlock()}
            }
        }
        days=pair.first
        history=pair.second
        busy=false
    }
    val treasures=remember(days,saved,c.messageNodes){ days.values.flatten().filter { i -> c.messageNodes[i].isFavorite || ms[i].id.toString() in saved } }
    fun persist(){prefs.edit().putStringSet("treasures",saved.toSet()).putStringSet("shared",shared.toSet()).apply()}
    fun save(){
        val edit=prefs.edit().putBoolean("recall",recall).putBoolean("pins",pins).putInt("budget",if(budget)40000 else 0).putInt("tokens",tokens)
        notes.forEach { (key,text)->edit.putString(if(key=="notes") key else "note_$key",text) }
        edit.apply()
        if(enabled!=a.autoCompressEnabled) update(a.copy(autoCompressEnabled=enabled))
    }
    fun jump(i:Int){
        if(i !in ms.indices) return
        save()
        LongChat.jump.tryEmit(id to ms[i].id.toString())
        show=false
        dismiss()
    }
    val names=listOf("长久会话","分段摘要","珍藏此刻","回忆时间线","分类记忆",day)
    AlertDialog(onDismissRequest={show=false},title={Text(names[tab])},text={
        when(tab){
            0 -> Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text(if(busy) "正在整理本地记录…" else "聊过 ${days.size} 天 · ${ms.size} 条消息\n${history.size} 段摘要 · ${treasures.size} 条珍藏 · ${notes.values.count { it.isNotBlank() }} 类记忆")
                for(pair in listOf(3,2,1,4).chunked(2)) Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    for(i in pair) FilledTonalButton({tab=i},Modifier.weight(1f),shape=MaterialTheme.shapes.small,contentPadding=PaddingValues(6.dp)){Text(names[i])}
                }
                Option("此助手自动压缩",enabled){enabled=it}
                Text("保留聊天原文。压缩会调用压缩模型。下列选项只在本会话开启自动压缩时生效。",style=MaterialTheme.typography.bodySmall)
                if(enabled){
                    Option("按关键词召回旧对话",recall){recall=it}
                    Option("带上旧版收藏原文",pins){pins=it}
                    Option("超过 4 万字符提前压缩",budget){budget=it}
                    Text("正文用量上限（估算，不含图片和工具）")
                    FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {for(n in listOf(0,8000,16000,32000,64000)) FilterChip(tokens==n,{tokens=n},{Text(if(n==0) "按条数" else "${n/1000}K")})}
                    Text("已压缩的授权珍藏与旧版收藏合计最多取 3 条。关键词召回独立读取原对话。",style=MaterialTheme.typography.bodySmall)
                }
            }
            4 -> Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text("仅本会话。开启自动压缩后每轮随请求发送给聊天模型。清空并保存即可删除。")
                for(key in listOf("notes")+LongChat.categories) OutlinedTextField(notes[key].orEmpty(),{notes[key]=it.take(if(key=="notes")1200 else 250)},label={Text(if(key=="notes")"自由记录" else key)},maxLines=5)
            }
            1 -> LazyColumn {if(history.isEmpty()) item {Text(if(busy)"正在读取…" else "成功压缩后会显示分段摘要。")};items(history.size){i->Text(history[i].second,Modifier.clickable {jump(history[i].first)}.padding(8.dp));HorizontalDivider()}}
            3 -> {val dates=days.keys.toList(); LazyColumn {if(dates.isEmpty())item{Text(if(busy)"正在读取…" else "暂无记录")};items(dates.size){i->val d=dates[i];TextButton({day=d;selected=emptySet();tab=5}){Text("$d · ${days[d]?.size} 条")}}}}
            else -> {
                val rows=if(tab==2) treasures else days[day].orEmpty()
                Column {
                    Text("点原文回到聊天。勾选后可成组珍藏，修改即时保存。",style=MaterialTheme.typography.bodySmall)
                    if(tab==5) TextButton({selected=rows.map {ms[it].id.toString()}.toSet()}){Text("选中整天")}
                    if(selected.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState())) {
                        TextButton({saved=saved+selected;shared=shared-selected;persist();selected=emptySet()}){Text("仅珍藏 ${selected.size} 条")}
                        TextButton({saved=saved+selected;shared=shared+selected;persist();selected=emptySet()}){Text("珍藏并供模型参考")}
                        TextButton({saved=saved-selected;shared=shared-selected;persist();selected=emptySet()}){Text("移除珍藏")}
                    }
                    LazyColumn(Modifier.weight(1f,false)) {
                        if(rows.isEmpty()) item { Text("从回忆时间线选择原文即可珍藏。") }
                        items(rows.size){n->
                            val i=rows[n];val m=ms[i];val key=m.id.toString()
                            Row {
                                Checkbox(key in selected,{selected=if(it)selected+key else selected-key})
                                Column(Modifier.weight(1f).clickable {jump(i)}.padding(vertical=8.dp)) {
                                    Text(m.createdAt.toString().take(16).replace('T',' ')+when{key in shared->" · 可参考";key in saved->" · 珍藏";c.messageNodes[i].isFavorite->" · 原收藏";else->""},style=MaterialTheme.typography.labelSmall)
                                    Text(m.toText().ifBlank {"查看附件或工具结果"},maxLines=4)
                                }
                            };HorizontalDivider()
                        }
                    }
                }
            }
        }
    },confirmButton={Button({if(tab==0){save();show=false}else{selected=emptySet();tab=if(tab==5)3 else 0}}){Text(if(tab==0)"保存" else "返回")}},dismissButton={if(tab==0)TextButton({show=false}){Text("取消")}})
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
