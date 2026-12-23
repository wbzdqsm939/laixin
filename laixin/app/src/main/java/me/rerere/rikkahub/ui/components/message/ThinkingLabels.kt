/* 来信 Inkwell · GNU AGPL v3 */
package me.rerere.rikkahub.ui.components.message

/** 只控制客户端标签。绝不猜测、翻译或补写服务商未返回的内容。 */
internal fun thinkingLabel(english: Boolean, elapsedMillis: Long?, running: Boolean): String {
    if (running) return if (english) "Thinking…" else "正在思考…"
    if (elapsedMillis == null || elapsedMillis < 0L) return if (english) "Thinking" else "思考过程"
    if (elapsedMillis < 1000L) return if (english) "Thought for less than a second" else "已深度思考（不到 1 秒）"
    val seconds = elapsedMillis / 1000L
    return when {
        !english -> "已深度思考（用时 $seconds 秒）"
        seconds == 1L -> "Thought for 1 second"
        else -> "Thought for $seconds seconds"
    }
}

internal fun thinkingToggleLabel(english: Boolean, expanded: Boolean, hidden: Int): String = when {
    expanded -> if (english) "Collapse" else "收起"
    !english -> "再显示 $hidden 步"
    hidden == 1 -> "Show 1 more step"
    else -> "Show $hidden more steps"
}
