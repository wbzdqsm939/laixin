package me.rerere.rikkahub.ui.tide

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 输入为去掉系统栏后的可用 dp；空间不足时允许欢迎区滚动，不压扁输入框。 */
internal data class TideMetrics(val width: Float, val height: Float) {
    val narrow = width <= 365
    val short = height < 690
    val gutter = when { width <= 334 -> 15; narrow -> 18; else -> 22 }
    val dock = when { width <= 334 -> 9; narrow -> 12; else -> 14 }
    val seaHeight = when {
        height <= 612 -> 278f
        short -> (height - 304).coerceIn(278f, (width * 1.15f).coerceIn(278f, 396f))
        else -> (height - 335).coerceIn(298f, (width * 1.22f).coerceIn(298f, 535f))
    }
    val heading = when {
        height <= 612 -> (width * .074f).coerceIn(23f, 27f)
        width <= 334 -> 26f
        else -> (width * .086f).coerceIn(26f, 36f)
    }
    val recentHeight = if (short) 60f else (height * .0895f).coerceIn(65f, 82f)
}

internal fun greeting(hour: Int, night: Boolean): String = when {
    night || hour < 5 || hour >= 18 -> "晚上好"
    hour < 11 -> "早上好"
    hour < 14 -> "中午好"
    else -> "下午好"
}
internal fun shortDate(date: LocalDate) = date.format(DateTimeFormatter.ofPattern("M 月 d 日", Locale.CHINA))
internal fun dayOfWeekLabel(date: LocalDate) = "星期" + "一二三四五六日"[date.dayOfWeek.value - 1]
internal fun previewLine(text: String): String {
    if (text.contains("[主动消息上下文]")) return ""
    val line = text.take(512).replace(Regex("\\s+"), " ").trim()
    if (line == "[SKIP]") return ""
    return line.take(128).dropLastWhile { it.isHighSurrogate() }
}
