package me.rerere.rikkahub.ui.components.ai

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.data.model.Assistant

@Composable
internal fun PermissionPanel(a:Assistant,update:(Assistant)->Unit) {
    var open by remember(a.id){mutableStateOf(false)}
    ListItem(headlineContent={Text("工具权限")},supportingContent={Text("${a.name} · 普通聊天与定时任务")},modifier=Modifier.clickable {open=true})
    if(!open) return
    var rules by remember {mutableStateOf(a.toolRules)}
    var task by remember {mutableStateOf(false)}
    AlertDialog(onDismissRequest={open=false}, title={Text("工具权限")}, text={
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Row { listOf("普通聊天","定时任务").forEachIndexed { i,label -> FilterChip(task==(i==1),{task=i==1},{Text(label)}) } }
            Text("仅控制当前助手的对话工具。允许仍受工具自身授权限制。其他工具包括插件、记忆与系统操作，可能读写或外发数据。",style=MaterialTheme.typography.bodySmall)
            val groups=mapOf("docs" to "工作模式与办公文档", "files" to "文件生成与打包", "other" to "其他工具") + if(task) mapOf("image" to "聊天生图 · 可能收费") else emptyMap()
            groups.forEach { (key,label) ->
                val id=if(task) "task_$key" else key
                val mode=rules[id] ?: if(task) "ask" else "auto"
                Text(label,Modifier.padding(top=12.dp),style=MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    mapOf("off" to "禁止","ask" to "每次问","auto" to "允许").forEach { (code,title) ->
                        FilterChip(mode==code,{rules=rules+(id to code)},{Text(title)})
                    }
                }
            }
            if(!task) Text("普通聊天的图片权限在「聊天生图」中设置。")
        }
    },confirmButton={TextButton({update(a.copy(toolRules=rules));open=false}){Text("保存")}},dismissButton={TextButton({open=false}){Text("取消")}})
}
