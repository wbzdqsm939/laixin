/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */
package me.rerere.rikkahub.ui.components.message

import me.rerere.rikkahub.ui.theme.LocalStyleTokens
import me.rerere.rikkahub.ui.tide.*

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import me.rerere.ai.ui.UIMessagePart
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantAffectScope
import me.rerere.rikkahub.data.model.replaceRegexes
import me.rerere.rikkahub.ui.components.richtext.MarkdownBlock
import me.rerere.rikkahub.ui.components.ui.toComposeColor
import me.rerere.rikkahub.ui.context.LocalDisplaySettings
import me.rerere.rikkahub.ui.modifier.shimmer

/** 只渲染已有的可见推理片段。流式预览可收起，不因新分片到来而重新打开。 */
@Composable
internal fun ReasoningBlock(
    reasoning: UIMessagePart.Reasoning,
    assistant: Assistant?,
    generating: Boolean,
    modifier: Modifier = Modifier,
) {
    val tide = LocalStyleTokens.current.framework.readingLayout
    if (tide && !LocalTideThoughts.current) return
    val prefs = LocalDisplaySettings.current
    val running = generating && reasoning.finishedAt == null
    val millis = reasoning.finishedAt?.let { (it - reasoning.createdAt).inWholeMilliseconds }
    val english = prefs.englishThinkingLabels
    val label = thinkingLabel(english, millis, running)
    var expanded by rememberSaveable(reasoning.createdAt) { mutableStateOf(running && prefs.showThinkingContent) }
    var wasRunning by rememberSaveable(reasoning.createdAt) { mutableStateOf(running) }
    LaunchedEffect(running) {
        if (wasRunning && !running && prefs.autoCloseThinking) expanded = false
        wasRunning = running
    }
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, label = "思考展开")
    val scroll = rememberScrollState()
    LaunchedEffect(scroll.maxValue, running, expanded) {
        if (running && expanded && !scroll.isScrollInProgress) scroll.scrollTo(scroll.maxValue)
    }
    val background = prefs.thinkingBubbleColor?.toComposeColor()
    val container = if (background == null) modifier else modifier
        .background(background.copy(alpha = (1f - prefs.thinkingChainTransparency / 100f).coerceIn(0f, 1f)), MaterialTheme.shapes.medium)
        .padding(horizontal = 12.dp)
    Column(container.fillMaxWidth()) {
        val stateText = if (expanded) {
            if (english) "Expanded" else "已展开"
        } else if (english) "Collapsed" else "已收起"
        Row(
            modifier = Modifier.fillMaxWidth().semantics { stateDescription = stateText }
                .clickable(role = Role.Button) { expanded = !expanded }.heightIn(min = if (tide) 40.dp else 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (tide) 9.dp else 4.dp),
        ) {
            if (tide) androidx.compose.foundation.layout.Box(Modifier.padding(start = 2.dp).size(6.dp)
                .background(color.copy(alpha = .8f), androidx.compose.foundation.shape.CircleShape))
            Text(
                text = label, style = if (tide) lettering(13f) else MaterialTheme.typography.bodyMedium, color = color,
                modifier = Modifier.weight(1f, fill = false).shimmer(isLoading = running),
            )
            if (tide) TideIcon(Glyph.Down, 15.dp, color, modifier = Modifier.rotate(rotation))
            else Icon(HugeIcons.ArrowDown01, null, Modifier.size(17.dp).rotate(rotation), tint = color)
        }
        AnimatedVisibility(visible = expanded) {
            val style = MaterialTheme.typography.bodyMedium
            val ratio = prefs.thinkingFontSizeRatio
            SelectionContainer(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).drawBehind {
                    val x = 6.dp.toPx()
                    if (tide) drawLine(color.copy(alpha = .4f), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                    else drawCircle(color, 2.5.dp.toPx(), Offset(x, 10.dp.toPx()))
                    if (!tide && size.height > 20.dp.toPx()) {
                        drawLine(color.copy(alpha = 0.40f), Offset(x, 19.dp.toPx()), Offset(x, size.height), 1.dp.toPx())
                    }
                }.padding(start = 18.dp)
                    .then(if (running) Modifier.heightIn(max = 148.dp).verticalScroll(scroll) else Modifier),
            ) {
                MarkdownBlock(
                    content = reasoning.reasoning.replaceRegexes(
                        assistant = assistant, scope = AssistantAffectScope.ASSISTANT, visual = true,
                    ),
                    style = style.copy(color = color, fontSize = style.fontSize * ratio, lineHeight = style.lineHeight * ratio),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
