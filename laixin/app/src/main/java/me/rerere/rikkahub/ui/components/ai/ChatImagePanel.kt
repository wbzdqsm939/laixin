package me.rerere.rikkahub.ui.components.ai

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.datastore.findProvider
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Image02
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.ai.tools.imageLabel
import me.rerere.rikkahub.data.ai.tools.imageProblem
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalSettings

@Composable
internal fun ChatImagePanel(assistant: Assistant, update: (Assistant) -> Unit, dismiss: () -> Unit) {
    val settings = LocalSettings.current
    val nav = LocalNavController.current
    val issue = settings.imageProblem()
    val choices = listOf("off" to "关闭", "ask" to "每次确认", "auto" to "自主调用")
    val status = choices.firstOrNull { it.first == assistant.chatImageMode }?.second ?: "关闭"
    var open by remember(assistant.id) { mutableStateOf(false) }
    val configure = {
        open = false
        dismiss()
        nav.navigate(Screen.SettingModels)
        Unit
    }
    ListItem(
        headlineContent = { Text("聊天生图") },
        leadingContent = { Icon(HugeIcons.Image02, null) },
        supportingContent = { Text(issue ?: settings.imageLabel(), maxLines = 2) },
        trailingContent = {
            if (issue != null) TextButton(onClick = configure) { Text("去设置") }
            else Text(status, color = MaterialTheme.colorScheme.primary)
        },
        modifier = Modifier.clickable { open = true }
    )
    if (!open) return
    var mode by remember(assistant.chatImageMode) { mutableStateOf(assistant.chatImageMode) }
    var ratio by remember {mutableStateOf(assistant.imageRatio)}
    var quality by remember {mutableStateOf(assistant.imageQuality)}
    var count by remember {mutableIntStateOf(assistant.imageCount)}
    var limit by remember {mutableIntStateOf(assistant.imageLimit)}
    var edit by remember {mutableStateOf(assistant.imageEdit)}
    val canEdit=settings.findModelById(settings.imageGenerationModelId)?.findProvider(settings.providers) is me.rerere.ai.provider.ProviderSetting.OpenAI
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("聊天生图") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(issue ?: settings.imageLabel(), style = MaterialTheme.typography.titleSmall)
                TextButton(onClick = configure) { Text("默认模型和提示词 → 生图模型") }
                Text("当前助手需要支持工具调用。它会根据对话写提示词，交给生图服务商生成图片。服务商可能单独收费。")
                HorizontalDivider()
                ImageOptions("画幅",ratio,mapOf("auto" to "自动","square" to "方形","portrait" to "竖图","landscape" to "横图")){ratio=it}
                if(canEdit) {
                    ImageOptions("质量 · 需接口支持",quality,mapOf("auto" to "默认","low" to "低","medium" to "中","high" to "高")){quality=it}
                    Row(verticalAlignment=Alignment.CenterVertically){Checkbox(edit,{edit=it});Text("允许参考上一张生成图，需逐次确认。接口须支持图片编辑。")}
                }
                ImageOptions("每次请求张数",count.toString(),(1..4).associate { "$it" to "$it" }){count=it.toInt()}
                ImageOptions("此助手每日上限 · 按请求张数计，含失败",limit.toString(),mapOf("0" to "不限","1" to "1","3" to "3","5" to "5","10" to "10","20" to "20")){limit=it.toInt()}
                if(limit in 1 until count) Text("每日上限小于单次张数，将无法出图。",color=MaterialTheme.colorScheme.error)
                Text("此助手的调用权限", style = MaterialTheme.typography.labelLarge)
                Column(Modifier.selectableGroup()) {
                    choices.forEach { (key, label) ->
                        val enabled = issue == null || key == "off"
                        Row(Modifier.fillMaxWidth().selectable(mode == key, enabled = enabled, role = Role.RadioButton, onClick = { mode = key }).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = mode == key, onClick = null, enabled = enabled)
                            Spacer(Modifier.width(12.dp))
                            Text(label)
                        }
                    }
                }
                if (mode == "auto") Text(if (settings.forceConfirmToolCalls) "全局强制确认已开启，仍需批准。" else "助手可自行发起付费请求。", color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(enabled = issue == null || mode == "off", onClick = {
            update(assistant.copy(chatImageMode=mode,imageRatio=ratio,imageQuality=quality,imageCount=count,imageLimit=limit,imageEdit=edit && canEdit))
            open = false
        }) { Text("保存") } },
        dismissButton = { TextButton(onClick = { open = false }) { Text("取消") } }
    )
}

@Composable private fun ImageOptions(label:String,value:String,values:Map<String,String>,onPick:(String)->Unit) {
    Text(label,style=MaterialTheme.typography.labelLarge)
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        values.forEach { (code,title) -> FilterChip(value==code,{onPick(code)},{Text(title)}) }
    }
}
