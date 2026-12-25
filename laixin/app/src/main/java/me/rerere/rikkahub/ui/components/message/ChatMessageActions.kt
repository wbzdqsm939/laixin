/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.ui.components.message

import me.rerere.rikkahub.ui.tide.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.vector.ImageVector
import me.rerere.rikkahub.ui.theme.Feature
import me.rerere.rikkahub.ui.theme.FeatureCatalog
import me.rerere.rikkahub.ui.theme.LocalStyleTokens
import me.rerere.rikkahub.ui.theme.MessageActionLayout
import me.rerere.rikkahub.ui.hooks.ChatInputState

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.datetime.toJavaLocalDateTime
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Copy01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Edit01
import me.rerere.hugeicons.stroke.FavouriteCircle
import me.rerere.hugeicons.stroke.GitFork
import me.rerere.hugeicons.stroke.MoreVertical
import me.rerere.hugeicons.stroke.Refresh03
import me.rerere.hugeicons.stroke.Share04
import me.rerere.hugeicons.stroke.StopCircle
import me.rerere.hugeicons.stroke.TextSelection
import me.rerere.hugeicons.stroke.Translate
import me.rerere.hugeicons.stroke.VolumeHigh
import me.rerere.hugeicons.stroke.WebDesign01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.ui.components.ui.RikkaConfirmDialog
import me.rerere.rikkahub.ui.context.LocalDisplaySettings
import me.rerere.rikkahub.ui.context.LocalTTSState
import me.rerere.rikkahub.utils.copyMessageToClipboard
import me.rerere.rikkahub.utils.extractQuotedContentAsText
import me.rerere.rikkahub.utils.toLocalString
import java.util.Locale

@Composable
fun ColumnScope.ChatMessageActionButtons(
    message: UIMessage,
    node: MessageNode,
    onUpdate: (MessageNode) -> Unit,
    onRegenerate: () -> Unit,
    onOpenActionSheet: () -> Unit,
    onTranslate: ((UIMessage, Locale) -> Unit)? = null,
    onClearTranslation: (UIMessage) -> Unit = {},
    favorite: Boolean = false,
    toggleFavorite: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    var isPendingDelete by remember { mutableStateOf(false) }
    var showTranslateDialog by remember { mutableStateOf(false) }
    var showRegenerateConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(isPendingDelete) {
        if (isPendingDelete) {
            delay(3000) // 3秒后自动取消
            isPendingDelete = false
        }
    }

    if (LocalStyleTokens.current.framework.messageActions == MessageActionLayout.COMPACT) {
        val c = MaterialTheme.colorScheme
        val mine = message.role == MessageRole.USER
        val small = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 350
        val hit = if (small) 38.dp else 41.dp
        FlowRow(Modifier.fillMaxWidth().padding(top = 4.dp), itemVerticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
            if (!mine) {
                TideButton(Glyph.Copy, "复制", 18.dp, c.onSurfaceVariant, hit = hit) { context.copyMessageToClipboard(message) }
                TideButton(Glyph.Retry, "重新生成", 18.dp, c.onSurfaceVariant, hit = hit, click = onRegenerate)
                if (toggleFavorite != null) TideButton(Glyph.Mark, if (favorite) "取消珍藏" else "珍藏回复",
                    18.dp, c.onSurfaceVariant, favorite, hit, click = toggleFavorite)
            }
            TideButton(Glyph.More, "消息操作", 19.dp, c.onSurfaceVariant, hit = hit, click = onOpenActionSheet)
            if (node.messages.size > 1) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
                    val index = node.selectIndex
                    TideButton(Glyph.Back, "上一版", 15.dp, c.onSurfaceVariant, hit = 32.dp) {
                        if (index > 0) onUpdate(node.copy(selectIndex = index - 1))
                    }
                    Text("${index + 1} / ${node.messages.size}", style = lettering(12f), color = c.secondary)
                    TideButton(Glyph.Next, "下一版", 15.dp, c.onSurfaceVariant, hit = 32.dp) {
                        if (index < node.messages.lastIndex) onUpdate(node.copy(selectIndex = index + 1))
                    }
                }
            }
        }
    } else FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = HugeIcons.Copy01,
            contentDescription = stringResource(R.string.copy),
            modifier = Modifier
                .clip(CircleShape)
                .clickable { context.copyMessageToClipboard(message) }
                .padding(8.dp)
                .size(16.dp)
        )

        Icon(
            imageVector = HugeIcons.Refresh03,
            contentDescription = stringResource(R.string.regenerate),
            modifier = Modifier
                .clip(CircleShape)
                .clickable {
                    if (message.role == MessageRole.USER) {
                        showRegenerateConfirm = true
                    } else {
                        onRegenerate()
                    }
                }
                .padding(8.dp)
                .size(16.dp)
        )

        if (message.role == MessageRole.ASSISTANT) {
            val tts = LocalTTSState.current
            val displaySettings = LocalDisplaySettings.current
            val isSpeaking by tts.isSpeaking.collectAsState()
            val isAvailable by tts.isAvailable.collectAsState()
            Icon(
                imageVector = if (isSpeaking) HugeIcons.StopCircle else HugeIcons.VolumeHigh,
                contentDescription = stringResource(R.string.tts),
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(
                        enabled = isAvailable,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = LocalIndication.current,
                        onClick = {
                            if (!isSpeaking) {
                                val text = message.toText()
                                val textToSpeak = if (displaySettings.ttsOnlyReadQuoted) {
                                    text.extractQuotedContentAsText() ?: text
                                } else {
                                    text
                                }
                                tts.speak(textToSpeak)
                            } else {
                                tts.stop()
                            }
                        }
                    )
                    .padding(8.dp)
                    .size(16.dp),
                tint = if (isAvailable) LocalContentColor.current else LocalContentColor.current.copy(alpha = 0.38f)
            )

            // Translation button
            if (onTranslate != null) {
                Icon(
                    imageVector = HugeIcons.Translate,
                    contentDescription = stringResource(R.string.translate),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = LocalIndication.current,
                            onClick = {
                                showTranslateDialog = true
                            }
                        )
                        .padding(8.dp)
                        .size(16.dp)
                )
            }
        }

        Icon(
            imageVector = HugeIcons.MoreVertical,
            contentDescription = stringResource(R.string.more_options),
            modifier = Modifier
                .clip(CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = LocalIndication.current,
                    onClick = {
                        onOpenActionSheet()
                    }
                )
                .padding(8.dp)
                .size(16.dp)
        )

        ChatMessageBranchSelector(
            node = node,
            onUpdate = onUpdate,
        )
    }

    // Translation dialog
    if (showTranslateDialog && onTranslate != null) {
        LanguageSelectionDialog(
            onLanguageSelected = { language ->
                showTranslateDialog = false
                onTranslate(message, language)
            },
            onClearTranslation = {
                showTranslateDialog = false
                onClearTranslation(message)
            },
            onDismissRequest = {
                showTranslateDialog = false
            },
        )
    }

    // Regenerate confirmation dialog
    RikkaConfirmDialog(
        show = showRegenerateConfirm,
        title = stringResource(R.string.regenerate),
        confirmText = stringResource(R.string.confirm),
        dismissText = stringResource(R.string.cancel),
        onConfirm = {
            showRegenerateConfirm = false
            onRegenerate()
        },
        onDismiss = { showRegenerateConfirm = false },
        text = { Text(stringResource(R.string.regenerate_confirm_message)) }
    )
}

internal val LocalReplyInput = compositionLocalOf<ChatInputState?> { null }

private data class ActionRow(
    val title: String, val icon: ImageVector, val glyph: Glyph, val click: () -> Unit,
)

@Composable
fun ChatMessageActionsSheet(
    message: UIMessage,
    model: Model?,
    onDelete: () -> Unit,
    onEdit: () -> Unit,
    onShare: () -> Unit,
    onFork: () -> Unit,
    onSelectAndCopy: () -> Unit,
    isFavorite: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
    onWebViewPreview: () -> Unit,
    onTranslate: ((UIMessage, Locale) -> Unit)? = null,
    onClearTranslation: (UIMessage) -> Unit = {},
    onRegenerate: (() -> Unit)? = null,
    onDismissRequest: () -> Unit
) {
    val layout = LocalStyleTokens.current.framework
    val compact = layout.messageActions == MessageActionLayout.COMPACT
    val ctx = LocalContext.current
    val input = LocalReplyInput.current
    val display = LocalDisplaySettings.current
    val tts = LocalTTSState.current
    val speaking by tts.isSpeaking.collectAsState()
    val available by tts.isAvailable.collectAsState()
    var language by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val text = remember(message) { message.parts.filterIsInstance<UIMessagePart.Text>().joinToString("\n") { it.text }.trim() }
    fun finish(block: () -> Unit) { onDismissRequest(); block() }
    fun insert(quote: Boolean) {
        if (input == null || input.isEditing()) return
        if (quote) input.quotation = text.take(320).dropLastWhile { it.isHighSurrogate() }
        else input.appendText((if (input.isEmpty()) "" else "\n") + text)
        onDismissRequest()
    }
    val entries = mutableListOf<Feature<ActionRow>>()
    fun action(id: String, label: String, icon: ImageVector, glyph: Glyph, enabled: Boolean = true, click: () -> Unit) {
        entries += Feature(id, ActionRow(label, icon, glyph, click), enabled)
    }
    val canInsert = text.isNotBlank() && input != null && !input.isEditing()
    action("select", if (compact) "选取文字" else stringResource(R.string.select_and_copy),
        HugeIcons.TextSelection, Glyph.Copy) { finish(onSelectAndCopy) }
    action("web", if (compact) "网页预览" else stringResource(R.string.render_with_webview),
        HugeIcons.WebDesign01, Glyph.File, text.isNotBlank()) { finish(onWebViewPreview) }
    action("quote", "引用回复", HugeIcons.TextSelection, Glyph.Bubble, canInsert) { insert(true) }
    action("draft", "填入草稿", HugeIcons.Edit01, Glyph.Pen, canInsert) { insert(false) }
    action("edit", stringResource(R.string.edit), HugeIcons.Edit01, Glyph.Pen) { finish(onEdit) }
    action("share", stringResource(R.string.share), HugeIcons.Share04, Glyph.Send) { finish(onShare) }
    action("fork", stringResource(R.string.create_fork), HugeIcons.GitFork, Glyph.Dots) { finish(onFork) }
    if (onToggleFavorite != null) {
        val title = if (compact) (if (isFavorite) "取消珍藏" else "珍藏")
            else stringResource(if (isFavorite) R.string.chat_message_remove_favorite else R.string.chat_message_add_favorite)
        action("favorite", title, HugeIcons.FavouriteCircle, Glyph.Mark) { finish(onToggleFavorite) }
    }
    // These live on the standard action bar; the compact layout moves them into the sheet.
    if (compact && message.role == MessageRole.ASSISTANT) {
        action("speak", if (speaking) "停止朗读" else "朗读", HugeIcons.VolumeHigh, Glyph.Wave) {
            if (!available) android.widget.Toast.makeText(ctx, "请先配置朗读服务", 0).show()
            else finish {
                if (speaking) tts.stop() else {
                    val all = message.toText()
                    tts.speak(if (display.ttsOnlyReadQuoted) all.extractQuotedContentAsText() ?: all else all)
                }
            }
        }
        action("translate", stringResource(R.string.translate), HugeIcons.Translate, Glyph.Globe,
            onTranslate != null) { language = true }
    } else if (compact && onRegenerate != null) {
        action("retry", stringResource(R.string.regenerate), HugeIcons.Refresh03, Glyph.Retry) { confirm = true }
    }
    action("delete", stringResource(R.string.delete), HugeIcons.Delete01, Glyph.Close) { finish(onDelete) }
    val rows = FeatureCatalog(entries).arrange(layout.actionOrder).ordered
    val time = message.createdAt.toJavaLocalDateTime().toLocalString()
    if (compact) {
        TideSheet("消息操作", onDismissRequest) {
            rows.forEach { (_, row) -> TideRow(row.glyph, row.title, action = row.click) }
            Text(time + (model?.let { " · ${it.displayName}" } ?: ""),
                style = lettering(12f), color = MaterialTheme.colorScheme.onSurfaceVariant)
            androidx.compose.runtime.CompositionLocalProvider(LocalTideStats provides true) { ChatMessageNerdLine(message) }
        }
    } else ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            rows.forEach { (id, row) ->
                Card(onClick = row.click, shape = MaterialTheme.shapes.medium,
                    colors = if (id == "delete") CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                        else CardDefaults.cardColors()) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                        Icon(row.icon, null, Modifier.padding(4.dp))
                        Text(row.title, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
            ProvideTextStyle(MaterialTheme.typography.labelSmall) {
                Text(time)
                if (model != null) Text(model.displayName)
            }
        }
    }
    if (language && onTranslate != null) LanguageSelectionDialog(
        onLanguageSelected = { locale -> finish { onTranslate(message, locale) } },
        onClearTranslation = { finish { onClearTranslation(message) } }, onDismissRequest = { language = false },
    )
    RikkaConfirmDialog(show = confirm, title = stringResource(R.string.regenerate),
        confirmText = stringResource(R.string.confirm), dismissText = stringResource(R.string.cancel),
        onConfirm = { finish { onRegenerate?.invoke() } }, onDismiss = { confirm = false },
        text = { Text(stringResource(R.string.regenerate_confirm_message)) })
}
