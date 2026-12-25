package me.rerere.rikkahub.ui.tide

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.shadow.Shadow as PaperShadow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.components.ui.KeepScreenOn
import me.rerere.rikkahub.ui.hooks.ChatInputState
import me.rerere.rikkahub.ui.theme.LocalDarkMode

@Composable
internal fun TideModelPill(name: String, action: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    Box(Modifier.heightIn(min = 44.dp).clip(CircleShape).clickable(role = Role.Button, onClick = action),
        contentAlignment = Alignment.Center) {
        Row(Modifier.heightIn(min = 32.dp).background(accent.copy(alpha = .082f), CircleShape)
            .padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(name.substringAfterLast('/').ifBlank { "模型" }, Modifier.weight(1f, fill = false),
                maxLines = 1, overflow = TextOverflow.Ellipsis, style = lettering(12.5f, 530), color = accent)
            TideIcon(Glyph.Down, 14.dp, accent)
        }
    }
}

@Composable
internal fun TideToolbar(state: ChatInputState, loading: Boolean, recording: Boolean,
                         onPlus: () -> Unit, search: @Composable () -> Unit, thought: @Composable () -> Unit,
                         model: @Composable () -> Unit, onSend: () -> Unit, onLongSend: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val canSend = loading || !state.isEmpty() || state.messageContent.isNotEmpty()
    val narrow = LocalConfiguration.current.screenWidthDp <= 334
    val phone = LocalConfiguration.current.screenWidthDp <= 365
    val hit = if (narrow) 39.dp else if (phone) 42.dp else 44.dp
    CompositionLocalProvider(LocalContentColor provides colors.secondary) {
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            TideButton(Glyph.Plus, "附件和工具", 24.dp, hit = hit, click = onPlus)
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                search()
                thought()
            }
            Box(Modifier.widthIn(max = if (narrow) 70.dp else if (phone) 104.dp else 126.dp)) { model() }
            Spacer(Modifier.width(if (narrow) 5.dp else 10.dp))
            if (!recording) {
                if (loading) KeepScreenOn()
                Box(Modifier.size(42.dp).clip(CircleShape).alpha(if (canSend) 1f else .78f)
                    .background(if (loading) colors.errorContainer else colors.primary)
                    .combinedClickable(enabled = canSend, role = Role.Button,
                        onClick = onSend, onLongClick = if (loading) null else onLongSend),
                    contentAlignment = Alignment.Center) {
                    TideIcon(if (loading) Glyph.Stop else Glyph.Send, 21.dp,
                        if (loading) colors.onErrorContainer else colors.onPrimary,
                        if (loading) "停止回复" else "发送", Modifier.rotate(if (loading) 0f else -4f))
                }
            }
        }
    }
}

@Composable
internal fun TideTool(icon: Glyph, text: String, on: Boolean = false, action: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Column(Modifier.heightIn(min = 69.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = action)
        .padding(horizontal = 2.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterVertically)) {
        Box(Modifier.size(49.dp).background(if (on) c.primary else c.surfaceContainer, RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center) {
            TideIcon(icon, 23.dp, if (on) c.onPrimary else c.primary)
        }
        Text(text, style = lettering(12.5f), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun ToolsGrid(count: Int, tile: @Composable (Int) -> Unit) {
    val cols = if (LocalConfiguration.current.screenWidthDp < 315 || LocalConfiguration.current.fontScale > 1.32f) 3 else 4
    Column(Modifier.fillMaxWidth().padding(vertical = 15.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
        for (start in 0 until count step cols) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(cols) { i ->
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { if (start + i < count) tile(start + i) }
                }
            }
        }
    }
}

@Composable
internal fun tideEdge(focus: Boolean): BorderStroke = BorderStroke(1.dp, when {
    focus -> MaterialTheme.colorScheme.primary.copy(alpha = .55f)
    LocalDarkMode.current -> Color(0x33bcdefb)
    else -> Color(0x2b294954)
})

/** 只在不透明纸面下绘制圆角软阴影。图片、半透明自选色、模糊层靠细边线分隔。 */
@Composable
internal fun tidePaperShadow(shape: Shape, focus: Boolean): Modifier {
    val night = LocalDarkMode.current
    val ink = when {
        focus -> MaterialTheme.colorScheme.primary.copy(alpha = .08f)
        night -> Color(0x40070c14)
        else -> Color(0x101c4c5b)
    }
    return Modifier.dropShadow(shape, PaperShadow(
        radius = if (night) 14.dp else 9.dp, color = ink,
        offset = DpOffset(0.dp, if (focus) 3.dp else 4.dp),
    ))
}
