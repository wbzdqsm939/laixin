/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.WorkMode
import me.rerere.rikkahub.data.model.Conversation

/**
 * 工作模式的授权弹窗。
 *
 * 之前借用的是「工具调用待批准」那套卡片（标题旁边两个小图标），
 * 那条路会被设置里的「自动批准所有工具」整个跳过——用户根本看不到确认，
 * AI 就自己把工作模式打开了。现在改成独立的弹窗：
 *
 *  - 一旦出现待确认的 request_work_mode，就模态弹出来
 *  - 只有「同意开启 / 拒绝」两个出口，点外面关不掉
 *  - 同意后才真正写入 assistant.workModeEnabled
 */
@Composable
fun WorkModeConsentDialog(
    conversation: Conversation,
    onDecide: (toolCallId: String, approved: Boolean) -> Unit,
) {
    val pending = conversation.currentMessages.takeLast(1).asSequence()
        .flatMap { it.parts.asSequence() }
        .filterIsInstance<UIMessagePart.Tool>()
        .firstOrNull {
            it.toolName == WorkMode.REQUEST_TOOL_NAME &&
                it.approvalState is ToolApprovalState.Pending
        } ?: return

    AlertDialog(
        onDismissRequest = { /* 必须选一个，不允许点外面糊弄过去 */ },
        title = { Text("AI 申请开启工作模式") },
        text = {
            androidx.compose.foundation.layout.Column(
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "开启后，这个助手可以调用这些能力：",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = "· 生成 Word、PPT、Excel、PDF 文件\n" +
                        "· 读写在它工作区里的文件",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "影响：每轮会多带一段工具说明，token 消耗会增加；生成大文件时响应会变慢。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "随时可以在加号菜单里关掉。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onDecide(pending.toolCallId, true) }) {
                Text("同意开启")
            }
        },
        dismissButton = {
            TextButton(onClick = { onDecide(pending.toolCallId, false) }) {
                Text("拒绝")
            }
        },
    )
}
