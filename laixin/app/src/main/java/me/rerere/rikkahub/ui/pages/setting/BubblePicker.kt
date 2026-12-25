package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.data.datastore.DisplaySetting
import me.rerere.rikkahub.ui.components.message.BubbleSurface
import me.rerere.rikkahub.ui.components.ui.ColorPickerDialog
import me.rerere.rikkahub.ui.components.ui.toComposeColor
import me.rerere.rikkahub.ui.theme.BubbleLibrary
import me.rerere.rikkahub.ui.theme.LocalStyleTokens

@Composable
internal fun BubblePicker(display: DisplaySetting, vm: SettingVM) {
    val layout = LocalStyleTokens.current.framework
    val fixed = BubbleLibrary.entries.firstOrNull { it.id == display.bubbleStyleId }
    var open by remember { mutableStateOf(false) }
    var tint by remember { mutableStateOf<Int?>(null) }
    val colors = MaterialTheme.colorScheme
    Surface(onClick = { open = true }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        shape = MaterialTheme.shapes.large, color = colors.surfaceContainer) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("聊天气泡", style = MaterialTheme.typography.titleMedium)
                Text(fixed?.let { "固定 · ${it.title}" } ?: "跟随界面风格", color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall)
            }
            Text("挑选 ›", color = colors.primary)
        }
    }
    if (!open) return
    ModalBottomSheet(onDismissRequest = { open = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)
            .padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("聊天气泡", style = MaterialTheme.typography.titleLarge)
            Text("选择后立即保存。固定款式不会随界面切换，原有图片、颜色和圆角继续生效。",
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            Column(Modifier.fillMaxWidth().background(colors.background, MaterialTheme.shapes.large).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.align(Alignment.End)) {
                    BubbleSurface(user = true, display = display) { Text("今天的信，收到了吗？") }
                }
                if (display.showAssistantBubble) BubbleSurface(user = false, display = display) { Text("收到了，正要给你回信。") }
                else Text("收到了，正要给你回信。")
            }
            Column(Modifier.selectableGroup()) {
                (listOf(null) + BubbleLibrary.entries).forEach { spec ->
                    val selected = fixed == spec
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, role = Role.RadioButton) {
                        vm.updateDisplay { it.copy(bubbleStyleId = spec?.id) }
                    }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected, onClick = null)
                        Text(spec?.title ?: "跟随界面风格", Modifier.padding(start = 12.dp))
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("显示助手气泡", Modifier.weight(1f))
                Switch(display.showAssistantBubble, onCheckedChange = { enabled ->
                    vm.updateDisplay { it.copy(showAssistantBubble = enabled) }
                })
            }
            val spec = fixed ?: layout.userBubble
            spec.tintSlots.forEachIndexed { i, label ->
                val slot = "${spec.id}.$i"
                val base = if (i == 0) colors.primary else colors.tertiary
                val color = display.bubbleTints[slot]?.toComposeColor() ?: base
                TextButton(onClick = { tint = i }, modifier = Modifier.fillMaxWidth()) {
                    Box(Modifier.size(22.dp).background(color, CircleShape))
                    Text("调整$label", Modifier.padding(start = 10.dp))
                }
                if (tint == i) ColorPickerDialog(display.bubbleTints[slot], base, onConfirm = { value ->
                    vm.updateDisplay { old -> old.copy(bubbleTints = if (value == null) old.bubbleTints - slot
                        else old.bubbleTints + (slot to value)) }
                }, onDismiss = { tint = null })
            }
            Button(onClick = { open = false }, modifier = Modifier.fillMaxWidth()) { Text("完成") }
        }
    }
}
