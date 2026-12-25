/* 来信：节日仅进入系统提示，逐条时间仍由独立的转换器处理。 */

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
        return withFestivalSystemHint(messages, text, ctx.sourceUserMessageIds)
    }
}

// Keep this in the leading system turn: some providers only read the first system message.
internal fun withFestivalSystemHint(
    messages: List<UIMessage>,
    text: String,
    sourceUserMessageIds: Set<kotlin.uuid.Uuid>?,
): List<UIMessage> {
    if (text.isBlank() || messages.none {
            it.role == MessageRole.USER && (sourceUserMessageIds == null || it.id in sourceUserMessageIds)
        }) return messages
    val hint = "【系统提示：$text】"
    val first = messages.first()
    if (first.role != MessageRole.SYSTEM) return listOf(UIMessage.system(hint)) + messages
    val tail = first.parts.lastOrNull() as? UIMessagePart.Text
    if (tail?.text?.trimEnd()?.endsWith(hint) == true) return messages
    val parts = if (tail == null) first.parts + UIMessagePart.Text(hint)
    else first.parts.dropLast(1) + tail.copy(text = tail.text + "\n\n" + hint)
    return listOf(first.copy(parts = parts)) + messages.drop(1)
}
