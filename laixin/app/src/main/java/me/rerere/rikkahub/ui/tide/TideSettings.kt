package me.rerere.rikkahub.ui.tide

import android.os.Build
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.hooks.*
import me.rerere.rikkahub.ui.pages.artifact.WorkPreview
import me.rerere.rikkahub.ui.pages.setting.SettingVM
import me.rerere.rikkahub.ui.pages.setting.components.PresetThemeButtonGroup
import me.rerere.rikkahub.ui.theme.*
import kotlin.math.roundToInt

/** 原型隔离在无原生桥、不能联网的作品预览中，不接收任何会话、设置或凭据。 */
@Composable
internal fun TidePreview(close: () -> Unit) {
    val ctx = LocalContext.current
    val html by produceState<String?>(null) {
        value = withContext(Dispatchers.IO) {
            runCatching { ctx.assets.open("tide/preview.html").bufferedReader().use { it.readText() } }.getOrDefault("")
        }
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("潮汐 · 离线示例", Modifier.weight(1f), style = lettering(13f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("退出预览", Modifier.clickable(onClick = close).padding(9.dp), style = lettering(14f, 550),
                        color = MaterialTheme.colorScheme.primary)
                }
                val source = html
                when {
                    source == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    source.isBlank() -> Text("无法读取样稿，请返回后重试。")
                    else -> WorkPreview(source, Modifier.fillMaxWidth().weight(1f))
                }
            }
        }
    }
}

@Composable
internal fun TidePageTop(title: String) {
    val nav = LocalNavController.current
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).statusBarsPadding()
        .heightIn(min = 62.dp).padding(start = 8.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        TideButton(Glyph.Back, "返回", 23.dp, click = nav::popBackStack)
        Text(title, Modifier.weight(1f).padding(start = 4.dp), style = lettering(21f, 580, tracking = .6f))
        Text("完成", Modifier.clickable(role = Role.Button, onClick = nav::finishAppearance).padding(8.dp),
            style = lettering(14f, 540), color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
internal fun TideMiniature(choice: UiStyle) {
    val c = MaterialTheme.colorScheme
    val sea = choice.framework.hasIllustratedHome
    Box(Modifier.size(61.dp, 68.dp).clip(RoundedCornerShape(10.dp))
        .background(if (sea) c.surfaceContainer else c.surfaceContainerHighest)) {
        if (sea) {
            val night = LocalDarkMode.current
            Image(painterResource(if (night) R.drawable.tide_evening else R.drawable.tide_morning), null,
                Modifier.fillMaxWidth().height(47.dp), contentScale = ContentScale.FillBounds)
            Image(painterResource(R.drawable.tide_boat), null, Modifier.offset(16.dp, 24.dp).size(8.dp, 11.dp))
            Box(Modifier.offset(17.dp, 13.dp).size(27.dp, 4.dp).background(if (night) Color.White else Color(0xff1c414b), CircleShape))
        } else {
            Box(Modifier.offset(7.dp, 7.dp).size(19.dp, 3.dp).background(c.onSurface, CircleShape))
            Box(Modifier.offset(24.dp, 17.dp).size(30.dp, 9.dp).background(c.primary, CircleShape))
            Box(Modifier.offset(7.dp, 33.dp).size(36.dp, 2.dp).background(c.onSurfaceVariant))
            Box(Modifier.offset(7.dp, 38.dp).size(25.dp, 2.dp).background(c.onSurfaceVariant))
        }
        Box(Modifier.align(Alignment.BottomCenter).padding(if (sea) 5.dp else 7.dp).fillMaxWidth().height(15.dp)
            .background(c.surface, CircleShape).padding(3.dp)) {
            if (choice == UiStyle.CLASSIC) Box(Modifier.fillMaxWidth().height(4.dp).background(c.surfaceContainerHighest, CircleShape))
            Box(Modifier.align(Alignment.BottomEnd).size(5.dp).background(c.primary, CircleShape))
        }
    }
}

@Composable
private fun TideStyleCard(choice: UiStyle, selected: Boolean, select: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(if (choice == UiStyle.CLASSIC) 24.dp else 19.dp)
    val border = if (selected) c.primary else c.onSurface.copy(alpha = .17f)
    Row(Modifier.fillMaxWidth().heightIn(min = 96.dp).clip(shape)
        .background(if (selected) c.primary.copy(alpha = .04f) else Color.Transparent)
        .border(if (selected) 1.5.dp else 1.dp, border, shape)
        .selectable(selected, role = Role.RadioButton, onClick = select).padding(13.dp),
        horizontalArrangement = Arrangement.spacedBy(13.dp), verticalAlignment = Alignment.CenterVertically) {
        TideMiniature(choice)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(choice.label, style = lettering(16f, 580, tracking = .6f))
            Text(choice.description, style = lettering(12.6f, height = 20.2f), color = c.secondary)
        }
        if (selected) TideIcon(Glyph.Check, 20.dp, c.primary)
    }
}

@Composable
private fun Section(title: String) {
    Text(title, Modifier.padding(top = 20.dp, bottom = 9.dp), style = lettering(13f, 520, tracking = .8f),
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun TideSegments(labels: List<String>, selected: Int, icons: List<Glyph> = emptyList(), onSelect: (Int) -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().background(c.surfaceContainerHigh, RoundedCornerShape(15.dp)).padding(4.dp)
        .selectableGroup(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        labels.forEachIndexed { i, text ->
            val on = i == selected
            val fg = if (on) c.primary else c.onSurfaceVariant
            Row(Modifier.weight(1f).heightIn(min = 39.dp).clip(RoundedCornerShape(12.dp))
                .background(if (on) c.surface else Color.Transparent)
                .selectable(on, role = Role.RadioButton) { onSelect(i) }, verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally)) {
                icons.getOrNull(i)?.let { TideIcon(it, 16.dp, fg) }
                Text(text, style = lettering(13.5f, if (on) 540 else 400), color = fg)
            }
        }
    }
}

@Composable
internal fun TideHomeOptions() {
    var sea by rememberSharedPreferenceBoolean(SEA_VISIBLE, true)
    var recent by rememberSharedPreferenceBoolean(SEA_RECENT, true)
    TideRow(Glyph.Waves, "新对话海景", detail = "只在空白对话展示，不替换聊天壁纸。", toggle = sea) { sea = !sea }
    TideRow(Glyph.Time, "显示最近会话", detail = "在新对话下方显示当前助手的两条会话摘要。", toggle = recent) { recent = !recent }
}

@Composable
internal fun TideAppearance(settings: Settings, vm: SettingVM) {
    val nav = LocalNavController.current
    var mode by rememberColorMode()
    var amoled by rememberAmoledDarkMode()
    val modes = listOf(ColorMode.LIGHT, ColorMode.DARK, ColorMode.SYSTEM)
    val colors = MaterialTheme.colorScheme
    var preview by remember { mutableStateOf(false) }
    var messages by remember { mutableStateOf(false) }
    val supportsDynamic = Build.VERSION.SDK_INT >= 31
    val chosen = when {
        supportsDynamic && settings.dynamicColor -> -1
        settings.themeId == NEUTRAL_PALETTE -> 0
        else -> tidePalettes.indexOfFirst { it.id == settings.themeId }
    }
    val width = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
    Scaffold(topBar = { TidePageTop("主题与美化") }, containerColor = colors.background) { inset ->
        Column(Modifier.fillMaxSize().padding(inset).verticalScroll(rememberScrollState())
            .padding(horizontal = if (width < 366) 16.dp else 19.dp).padding(bottom = 21.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("界面风格", Modifier.weight(1f), style = lettering(16f, 580, tracking = .45f))
                Text("预览", Modifier.clickable(role = Role.Button) { preview = true }.padding(9.dp),
                    style = lettering(12.5f), color = colors.primary)
            }
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                UiStyle.entries.forEach { choice ->
                    TideStyleCard(choice, settings.uiStyleId == choice.id) { vm.selectStyle(choice) }
                }
            }
            Text("切换风格不会改变你的配色、壁纸和聊天记录。", Modifier.padding(top = 12.dp),
                style = lettering(12.4f), color = colors.onSurfaceVariant)
            me.rerere.rikkahub.ui.pages.setting.BubblePicker(settings.displaySetting, vm)
            Section("显示模式")
            TideSegments(listOf("浅色", "深色", "跟随系统"), modes.indexOf(mode), listOf(Glyph.Sun, Glyph.Moon, Glyph.Phone)) {
                mode = modes[it]
            }
            Section("配色")
            Row(Modifier.fillMaxWidth().selectableGroup().horizontalScroll(rememberScrollState()).padding(2.dp),
                horizontalArrangement = Arrangement.spacedBy(if (width <= 320) 7.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
                swatchColors.forEachIndexed { i, color ->
                    val on = chosen == i
                    Box(Modifier.size(40.dp).clip(CircleShape).semantics { contentDescription = swatchNames[i] }
                        .selectable(on, role = Role.RadioButton) { vm.selectPalette(tidePalettes[i].id) }
                        .border(1.5.dp, if (on) color else Color.Transparent, CircleShape).padding(3.dp)
                        .background(color, CircleShape), contentAlignment = Alignment.Center) {
                        if (on) TideIcon(Glyph.Check, 19.dp, Color.White)
                    }
                }
                Text(swatchNames.getOrNull(chosen) ?: if (settings.dynamicColor) "动态取色" else "其他配色",
                    color = colors.onSurfaceVariant, style = lettering(12.5f))
            }
            Spacer(Modifier.height(17.dp))
            TideHomeOptions()
            TideRow(Glyph.Text, "消息显示", "${(16 * settings.displaySetting.fontSizeRatio).roundToInt()} sp") { messages = true }
            TideRow(Glyph.Settings, "通知与 TTS", "消息通知、语音朗读") { nav.navigate(Screen.SettingDisplayNotification) }
            Section("更多选项")
            TideRow(Glyph.Moon, "AMOLED 暗色模式", toggle = amoled) { amoled = !amoled }
            if (supportsDynamic) TideRow(Glyph.Theme, "动态取色", toggle = settings.dynamicColor) { vm.setDynamicColor(!settings.dynamicColor) }
            TideRow(Glyph.Dots, "自定义配色") { nav.navigate(Screen.SettingTheme) }
            if (settings.dynamicColor.not() || !supportsDynamic) PresetThemeButtonGroup(settings.themeId, Modifier.fillMaxWidth(), vm::selectPalette)
            TideRow(Glyph.Horizon, "体验完整样稿", detail = "示例会话不会写入聊天记录。") { preview = true }
        }
    }
    if (preview) TidePreview { preview = false }
    if (messages) TideMessageControls(settings, vm) { messages = false }
}

@Composable
internal fun TideMessageControls(settings: Settings, vm: SettingVM, close: () -> Unit) {
    val nav = LocalNavController.current
    val display = settings.displaySetting
    var thoughts by rememberSharedPreferenceBoolean(SEA_THOUGHTS, true)
    var user by rememberSharedPreferenceBoolean(SEA_USER, false)
    var stats by rememberSharedPreferenceBoolean(SEA_STATS, false)
    val sizes = listOf(15,16,18,20)
    TideSheet("消息显示", close) {
        Text("退潮后，小路才从海里露出来。", Modifier.fillMaxWidth().padding(vertical = 14.dp)
            .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(16.dp)).padding(16.dp),
            style = lettering(16f * display.fontSizeRatio, height = 30f * display.fontSizeRatio))
        TideSegments(listOf("小", "标准", "大", "特大"), sizes.indexOf((16 * display.fontSizeRatio).roundToInt())) { i ->
            vm.updateDisplay { it.copy(fontSizeRatio = sizes[i] / 16f) }
        }
        Spacer(Modifier.height(10.dp))
        TideRow(Glyph.User, "助手头像", toggle = display.showModelIcon) { vm.updateDisplay { it.copy(showModelIcon = !it.showModelIcon) } }
        TideRow(Glyph.Thought, "显示思考栏", toggle = thoughts) { thoughts = !thoughts }
        TideRow(Glyph.User, "潮汐中显示我的头像", toggle = user) { user = !user }
        TideRow(Glyph.Flash, "潮汐中显示用量", toggle = stats) { stats = !stats }
        TideRow(Glyph.Settings, "完整消息设置") { close(); nav.navigate(Screen.SettingDisplayMessage) }
        Button(close, Modifier.fillMaxWidth().heightIn(min = 49.dp), shape = RoundedCornerShape(16.dp)) { Text("完成") }
    }
}
