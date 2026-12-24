package me.rerere.rikkahub.ui.tide

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.datetime.toJavaLocalDateTime
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.ai.transformers.festivalOf
import me.rerere.rikkahub.data.datastore.*
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.hooks.ChatInputState
import me.rerere.rikkahub.ui.pages.setting.SettingVM
import org.koin.androidx.compose.koinViewModel
import kotlin.math.sin

internal val LocalTideInput = compositionLocalOf<ChatInputState?> { null }
internal val LocalTideThoughts = compositionLocalOf { true }
internal val LocalTideUser = compositionLocalOf { false }
internal val LocalTideStats = compositionLocalOf { false }

@Composable
internal fun TideChatBar(settings: Settings, conversation: Conversation, wide: Boolean, overview: Boolean,
                         drawer: () -> Unit, rename: () -> Unit, call: () -> Unit, options: () -> Unit, fresh: () -> Unit) {
    val nav = LocalNavController.current
    val colors = MaterialTheme.colorScheme
    val small = LocalConfiguration.current.screenWidthDp <= 365
    val short = LocalConfiguration.current.screenHeightDp <= 690
    val model = settings.getCurrentChatModel()
    val assistant = settings.getCurrentAssistant()
    val provider = model?.findProvider(settings.providers, checkOverwrite = false)
    val subtitle = listOfNotNull(assistant.name.ifBlank { "来信" }, model?.displayName?.substringAfterLast('/'), provider?.name)
        .joinToString(" · ")
    var sheet by remember { mutableStateOf(false) }
    var messages by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().background(colors.background).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().heightIn(min = if (short) 58.dp else 65.dp)
            .padding(horizontal = if (small) 6.dp else 9.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!wide) TideButton(Glyph.Menu, "打开会话列表", 23.dp, click = drawer)
            Column(Modifier.weight(1f).clickable(enabled = conversation.messageNodes.isNotEmpty(), onClick = rename)
                .padding(start = 4.dp, end = 5.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(conversation.title.ifBlank { "新聊天" }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = lettering(if (small) 15.5f else 16f, 570, tracking = .28f))
                Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant,
                    style = lettering(11.5f))
            }
            TideButton(Glyph.Wave, "语音通话", 20.dp, click = call)
            if (overview) TideButton(Glyph.Close, "关闭对话概览", click = options)
            else TideButton(Glyph.More, "对话选项") { sheet = true }
            TideButton(Glyph.Pen, "新对话", 21.dp, click = fresh)
        }
        HorizontalDivider(thickness = .7.dp)
    }
    if (sheet) TideSheet("对话选项", { sheet = false }) {
        if (conversation.messageNodes.isNotEmpty()) TideRow(Glyph.Pen, "编辑对话标题") { sheet = false; rename() }
        TideRow(Glyph.Search, "对话概览与搜索") { sheet = false; options() }
        TideRow(Glyph.Theme, "主题与美化", "潮汐") { sheet = false; nav.navigate(Screen.SettingDisplayTheme) }
        TideRow(Glyph.Text, "消息显示") { sheet = false; messages = true }
        TideRow(Glyph.Mark, "珍藏") { sheet = false; nav.navigate(Screen.Favorite) }
        TideRow(Glyph.Settings, "设置") { sheet = false; nav.navigate(Screen.Setting) }
        TideRow(Glyph.Home, "回到新对话") { sheet = false; fresh() }
    }
    if (messages) TideMessageControls(settings, koinViewModel<SettingVM>()) { messages = false }
}

@Composable
internal fun TideDateLine(msg: UIMessage) {
    val date = msg.createdAt.toJavaLocalDateTime().toLocalDate()
    val caption = remember(date) { shortDate(date) + "  ·  " + (festivalOf(date) ?: dayOfWeekLabel(date)) }
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(bottom = 19.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp, Alignment.CenterHorizontally)) {
        Box(Modifier.size(23.dp, 1.dp).background(c.outlineVariant))
        Text(caption, Modifier.weight(1f, fill = false), style = lettering(12f, tracking = .55f), color = c.onSurfaceVariant)
        Box(Modifier.size(23.dp, 1.dp).background(c.outlineVariant))
    }
}

@Composable
internal fun TideThinkingDots() {
    val clock = rememberInfiniteTransition(label = "等待回复")
    val phase = clock.animateFloat(0f, 1f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "波纹")
    Row(Modifier.height(34.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(3) { i ->
            Box(Modifier.size(6.dp).graphicsLayer {
                val t = sin((phase.value - i * .11f) * 6.28318f) / 2f + .5f
                translationY = (-4).dp.toPx() * t
                alpha = 1f - t * .76f
            }.background(MaterialTheme.colorScheme.onSurfaceVariant, CircleShape))
        }
    }
}

@Composable
internal fun TideQuote(content: @Composable () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    val base = LocalTextStyle.current
    ProvideTextStyle(base.copy(color = accent, fontSize = base.fontSize * 1.11f,
        fontFamily = tideSerif, lineHeight = base.lineHeight * 1.09f)) {
        Column(Modifier.padding(vertical = 5.dp).drawBehind {
            drawRect(accent.copy(alpha = .55f), size = size.copy(width = 2.dp.toPx()))
        }.padding(start = 16.dp)) { content() }
    }
}
