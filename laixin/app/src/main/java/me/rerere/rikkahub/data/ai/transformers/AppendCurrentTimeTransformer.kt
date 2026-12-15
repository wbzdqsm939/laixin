/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.data.ai.transformers

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.utils.LunarCalendar
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.uuid.Uuid

/** 将真实用户消息自己的发送时刻追加到请求末尾，不改动保存的消息。 */
object AppendCurrentTimeTransformer : InputMessageTransformer {
    override suspend fun transform(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> = appendCurrentTimeToUserMessages(
        messages = messages,
        enabled = ctx.assistant.appendCurrentTimeToUserMessage,
        useIso8601 = ctx.assistant.useIso8601TimeFormat,
        useLunar = ctx.assistant.useLunarTimeFormat,
        sourceUserMessageIds = ctx.sourceUserMessageIds,
    )
}

private val defaultTimeFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("EEE yyyy-MM-dd HH:mm:ss", Locale.US)

private val iso8601TimeFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx", Locale.US)

internal fun appendCurrentTimeToUserMessages(
    messages: List<UIMessage>,
    enabled: Boolean,
    useIso8601: Boolean,
    useLunar: Boolean = false,
    sourceUserMessageIds: Set<Uuid>?,
    zoneId: ZoneId = ZoneId.systemDefault(),
): List<UIMessage> {
    if (!enabled || sourceUserMessageIds == null) return messages
    return messages.map { message ->
        if (message.role != MessageRole.USER || message.id !in sourceUserMessageIds) {
            return@map message
        }
        val createdAt = message.createdAt
        val messageZoneDateTime = java.time.LocalDateTime.of(
            createdAt.year,
            createdAt.monthNumber,
            createdAt.dayOfMonth,
            createdAt.hour,
            createdAt.minute,
            createdAt.second,
            createdAt.nanosecond,
        ).atZone(zoneId)
        // 公历时间照常显示；开启农历开关时只是在公历后面追加农历，不替换公历。
        val baseTime = when {
            useIso8601 -> iso8601TimeFormatter.format(messageZoneDateTime)
            else -> defaultTimeFormatter.format(messageZoneDateTime)
        }
        val formattedTime = if (useLunar) {
            val lunarText = LunarCalendar.formatLunarChinese(messageZoneDateTime.toLocalDate())
            if (lunarText != null) baseTime + " " + lunarText else baseTime
        } else {
            baseTime
        }
        val timeTag = "<current_time>$formattedTime</current_time>"
        val updatedParts = message.parts.toMutableList()
        val lastPart = updatedParts.lastOrNull()
        if (lastPart is UIMessagePart.Text) {
            updatedParts[updatedParts.lastIndex] = lastPart.copy(text = lastPart.text + "\n\n" + timeTag)
        } else {
            updatedParts.add(UIMessagePart.Text(timeTag))
        }
        message.copy(parts = updatedParts)
    }
}
