/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */
package me.rerere.rikkahub.ui.pages.setting

import me.rerere.rikkahub.ui.tide.*

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Tick01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.Select
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.hooks.rememberAmoledDarkMode
import me.rerere.rikkahub.ui.hooks.rememberColorMode
import me.rerere.rikkahub.ui.pages.setting.components.PresetThemeButtonGroup
import me.rerere.rikkahub.ui.theme.ColorMode
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.ui.theme.LocalStyleTokens
import me.rerere.rikkahub.ui.theme.UiStyle
import me.rerere.rikkahub.ui.theme.tokens
import me.rerere.rikkahub.ui.theme.framework
import me.rerere.rikkahub.utils.plus
import org.koin.androidx.compose.koinViewModel

@Composable
fun SettingDisplayThemePage(vm: SettingVM = koinViewModel()) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    var amoled by rememberAmoledDarkMode()
    var mode by rememberColorMode()
    val nav = LocalNavController.current
    val style = UiStyle.fromId(settings.uiStyleId)
    val tokens = LocalStyleTokens.current
    if (style.framework.isCoastal) {
        TideAppearance(settings, vm)
        return
    }
    val supportsDynamic = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val modeNames = mapOf(
        ColorMode.SYSTEM to stringResource(R.string.setting_page_color_mode_system),
        ColorMode.LIGHT to stringResource(R.string.setting_page_color_mode_light),
        ColorMode.DARK to stringResource(R.string.setting_page_color_mode_dark),
    )
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("主题与美化") },
                navigationIcon = { BackButton() },
                colors = CustomColors.topBarColors,
            )
        },
        containerColor = CustomColors.topBarColors.containerColor,
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = padding + PaddingValues(horizontal = tokens.pageGutter, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(tokens.sectionGap),
        ) {
            item("style") {
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("界面风格", style = MaterialTheme.typography.titleMedium)
                    UiStyle.entries.forEach { choice ->
                        StyleCard(choice, choice == style) { vm.selectStyle(choice) }
                    }
                    Text(
                        "切换风格不会改变你的配色、壁纸和聊天记录。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item("bubbles") { BubblePicker(settings.displaySetting, vm) }
            item("mode") {
                CardGroup(title = { Text("显示模式") }) {
                    item(
                        headlineContent = { Text(stringResource(R.string.setting_page_color_mode)) },
                        trailingContent = {
                            Select(
                                options = ColorMode.entries,
                                selectedOption = mode,
                                onOptionSelected = { mode = it },
                                optionToString = { modeNames.getValue(it) },
                                modifier = Modifier.fillMaxWidth(0.5f),
                            )
                        },
                    )
                    item(
                        headlineContent = { Text(stringResource(R.string.setting_display_page_amoled_dark_mode_title)) },
                        supportingContent = { Text(stringResource(R.string.setting_display_page_amoled_dark_mode_desc)) },
                        trailingContent = { Switch(checked = amoled, onCheckedChange = { amoled = it }) },
                    )
                }
            }
            item("palette") {
                CardGroup(title = { Text("配色") }) {
                    if (supportsDynamic) {
                        item(
                            headlineContent = { Text(stringResource(R.string.setting_page_dynamic_color)) },
                            supportingContent = { Text("使用系统配色，关闭后恢复手选颜色。") },
                            trailingContent = { Switch(checked = settings.dynamicColor, onCheckedChange = vm::setDynamicColor) },
                        )
                    }
                    item(
                        onClick = { nav.navigate(Screen.SettingTheme) },
                        headlineContent = { Text("自定义配色") },
                        supportingContent = { Text("新建、导入或管理配色方案") },
                    )
                }
                if (!supportsDynamic || !settings.dynamicColor) {
                    PresetThemeButtonGroup(
                        themeId = settings.themeId,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                            .clip(tokens.panelShape).background(MaterialTheme.colorScheme.surface),
                        onChangeTheme = vm::selectPalette,
                    )
                }
            }
        }
    }
}

@Composable
private fun StyleCard(style: UiStyle, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val preview = style.tokens
    val shape = preview.panelShape
    Row(
        modifier = Modifier.fillMaxWidth().clip(shape).background(colors.surface)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) colors.primary else colors.outlineVariant, shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (style.framework.isCoastal) TideMiniature(style) else Column(
            modifier = Modifier.size(64.dp, 72.dp).clip(RoundedCornerShape(10.dp))
                .background(colors.surfaceContainerHigh).padding(7.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(Modifier.fillMaxWidth(0.4f).height(3.dp).background(colors.onSurface, CircleShape))
            Box(Modifier.align(Alignment.End).fillMaxWidth(0.62f).height(10.dp).background(colors.primary, CircleShape))
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                repeat(2) { Box(Modifier.fillMaxWidth(if (it == 0) 0.8f else 0.5f).height(2.dp).background(colors.outline)) }
            }
            Box(Modifier.fillMaxWidth().height(16.dp).background(colors.surface, preview.composerShape).padding(3.dp)) {
                if (preview.layeredInput) Box(Modifier.fillMaxWidth().height(6.dp).background(colors.surfaceContainerHigh, CircleShape))
                Box(Modifier.align(Alignment.BottomEnd).size(5.dp).background(colors.primary, CircleShape))
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(style.label, style = preview.typography.titleMedium)
            Text(style.description, style = preview.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        if (selected) Icon(HugeIcons.Tick01, null, Modifier.size(20.dp), tint = colors.primary)
    }
}
