/*
 * 来信（OrangeChat fork）
 * 节日提醒：仅当今天或明天是节日时，在最后一条用户消息末尾追加「今天是X」/「明天是X」。
 * 与「追加时间」互不影响；同时开启时顺序为正文、追加时间、节日提醒。
 */

package me.rerere.rikkahub.data.ai.transformers

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.utils.LunarCalendar
import me.rerere.rikkahub.utils.LunarDateInfo
import java.time.LocalDate
import java.time.ZoneId

/** 公历节日：固定日期。 */
private val SOLAR_FESTIVALS: Map<Int, String> = mapOf(
    101 to "元旦",
    214 to "情人节",
    308 to "妇女节",
    312 to "植树节",
    401 to "愚人节",
    501 to "劳动节",
    504 to "青年节",
    601 to "儿童节",
    701 to "建党节",
    801 to "建军节",
    910 to "教师节",
    1001 to "国庆节",
    1224 to "平安夜",
    1225 to "圣诞节",
)

/** 农历节日：按月/日匹配。 */
private fun lunarFestival(lunar: LunarDateInfo): String? {
    if (lunar.isLeapMonth) return null
    return when (lunar.month to lunar.day) {
        1 to 1 -> "春节"
        1 to 15 -> "元宵节"
        2 to 2 -> "龙抬头"
        5 to 5 -> "端午节"
        7 to 7 -> "七夕节"
        7 to 15 -> "中元节"
        8 to 15 -> "中秋节"
        9 to 9 -> "重阳节"
        12 to 8 -> "腊八节"
        12 to 23 -> "小年"
        else -> {
            // 除夕：农历十二月的最后一天（可能是廿九或三十）
            if (lunar.month == 12 &&
                lunar.day == LunarCalendar.lunarMonthDays(lunar.year, 12)
            ) "除夕" else null
        }
    }
}

/** 返回某天的节日名，没有节日返回 null。 */
internal fun festivalOf(date: LocalDate): String? {
    val solar = SOLAR_FESTIVALS[date.monthValue * 100 + date.dayOfMonth]
    if (solar != null) return solar
    val lunar = LunarCalendar.solarToLunar(date) ?: return null
    return lunarFestival(lunar)
}

/** 生成「今天是X」/「明天是X」/两者都有的文案；都没有返回 null。 */
internal fun buildFestivalText(today: LocalDate): String? {
    val parts = mutableListOf<String>()
    festivalOf(today)?.let { parts.add("今天是$it") }
    festivalOf(today.plusDays(1))?.let { parts.add("明天是$it") }
    return if (parts.isEmpty()) null else parts.joinToString("，")
}

object HolidayReminderTransformer : InputMessageTransformer {
    override suspend fun transform(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> {
        if (!ctx.assistant.holidayReminder) return messages
        val today = LocalDate.now(ZoneId.systemDefault())
        val text = buildFestivalText(today) ?: return messages
        return appendFestivalToLastUserMessage(
            messages = messages,
            text = text,
            sourceUserMessageIds = ctx.sourceUserMessageIds,
        )
    }
}

/** 只改最后一条真实用户消息的末尾，不动 system prompt、不改已保存的消息。 */
internal fun appendFestivalToLastUserMessage(
    messages: List<UIMessage>,
    text: String,
    sourceUserMessageIds: Set<kotlin.uuid.Uuid>?,
): List<UIMessage> {
    val index = messages.indexOfLast { message ->
        message.role == MessageRole.USER &&
            (sourceUserMessageIds == null || message.id in sourceUserMessageIds)
    }
    if (index < 0) return messages
    val message = messages[index]
    val updatedParts = message.parts.toMutableList()
    val lastPart = updatedParts.lastOrNull()
    if (lastPart is UIMessagePart.Text) {
        updatedParts[updatedParts.lastIndex] = lastPart.copy(text = lastPart.text + "\n\n" + text)
    } else {
        updatedParts.add(UIMessagePart.Text(text))
    }
    val result = messages.toMutableList()
    result[index] = message.copy(parts = updatedParts)
    return result
}
