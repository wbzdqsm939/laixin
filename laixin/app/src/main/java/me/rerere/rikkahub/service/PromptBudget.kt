package me.rerere.rikkahub.service

import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart

internal object PromptBudget {
    // Conservative estimates, not provider guarantees. A per-model user value takes precedence.
    fun capacity(model: String, configured: Int): Int = configured.takeIf { it in 2048..2_000_000 } ?: when (model) {
        "gpt-4o", "gpt-4o-mini", "gpt-4-turbo", "gpt-4.1", "gpt-4.1-mini", "gpt-4.1-nano" -> 128000
        "claude-3-5-sonnet-20241022", "claude-3-7-sonnet-20250219", "claude-sonnet-4-20250514" -> 200000
        "gpt-3.5-turbo", "gpt-3.5-turbo-0125" -> 16384
        "gpt-4" -> 8192
        else -> 32768
    }

    fun input(capacity: Int, reply: Int?, userLimit: Int): Int {

        val reserve = reply?.takeIf { it > 0 } ?: minOf(4096, capacity / 4)
        val left = capacity - reserve - maxOf(128, capacity / 16)
        require(left > 0) { "回复预留超过模型容量，请检查模型容量和最大回复设置" }
        return minOf(left, userLimit.takeIf { it > 0 } ?: left)
    }

    fun protectedLimit(enabled: Boolean, total: Int, maxReply: Int?, reserved: Int, requested: Int): Int? {
        if (!enabled) return null
        return input(total, reserved.takeIf { it > 0 } ?: maxReply, requested)
    }

    fun prepare(messages: List<UIMessage>, tools: List<Tool>, limit: Int?, summaryId: kotlin.uuid.Uuid?,
        inputId: kotlin.uuid.Uuid?, reference: UIMessage?, report: (String) -> Unit = {}): List<UIMessage> {
        if (limit == null) {
            if (reference == null || messages.any { it.id == reference.id }) return messages
            val i = messages.indexOfLast { it.id == inputId }.takeIf { it >= 0 } ?: return messages
            return messages.toMutableList().apply { add(i, reference) }
        }
        val fixed = messages.takeWhile { it.role == MessageRole.SYSTEM }.sumOf(::cost) + tools.sumOf {
            32L + Recall.estimate(it.name) + Recall.estimate(it.description) + Recall.estimate(it.parameters()?.toString().orEmpty()) }
        val now = messages.indexOfLast { it.id == inputId }.let { if (it < 0) 0L else messages.drop(it).sumOf(::cost) }
        val material = (reference?.let(::cost) ?: 0L) + (messages.firstOrNull { it.id == summaryId }?.let(::cost) ?: 0L)
        val history = messages.filterNot { it.role == MessageRole.SYSTEM || it.id == summaryId }.sumOf(::cost) - now
        report("最近一次整理前估算 ${fixed+now+material+history} / $limit · 系统与工具 $fixed · 摘要和引用 $material · 近期历史 $history · 本轮（含注入记忆）$now")
        return fit(messages, tools, limit, summaryId, inputId, reference)
    }

    private fun partCost(p: UIMessagePart): Long = when (p) {
        is UIMessagePart.Text -> Recall.estimate(p.text).toLong()
        is UIMessagePart.Reasoning -> Recall.estimate(p.reasoning).toLong()
        is UIMessagePart.VoiceMessage -> 1024L + Recall.estimate(p.transcript)
        is UIMessagePart.Tool -> 24L + Recall.estimate(p.input) + p.output.sumOf(::partCost)
        is UIMessagePart.Image -> 1536L
        is UIMessagePart.Audio, is UIMessagePart.Video -> 4096L
        else -> 512L
    }

    fun cost(m: UIMessage): Long = 12L + m.parts.sumOf(::partCost)

    /** Keep the system, the latest user input and its continuations intact. Evict only whole earlier turns. */
    fun fit(messages: List<UIMessage>, tools: List<Tool>, limit: Int, summaryId: kotlin.uuid.Uuid? = null,
        inputId: kotlin.uuid.Uuid? = null, reference: UIMessage? = null): List<UIMessage> {
        if (messages.isEmpty()) return messages
        val initial = messages.takeWhile { it.role == MessageRole.SYSTEM }
        val summary = summaryId?.let { id -> messages.firstOrNull { it.id == id } }
        val turns = messages.drop(initial.size).filterNot { it.id == summaryId }
        val last = if (inputId == null) turns.indexOfLast { it.role == MessageRole.USER }.coerceAtLeast(0)
            else turns.indexOfLast { it.id == inputId }.also { check(it >= 0) { "消息处理缺少本轮输入，请检查模板" } }
        val schemas = tools.sumOf { 32L + Recall.estimate(it.name) + Recall.estimate(it.description) +
            Recall.estimate(it.parameters()?.toString().orEmpty()) }
        var left = limit - schemas - initial.sumOf(::cost) - turns.drop(last).sumOf(::cost)
        check(left >= 0) { "系统设置、工具和本轮输入已超过预留后的容量，请精简本次输入或核对模型容量；原文已保存" }
        val keepSummary = summary != null && cost(summary) <= left
        if (keepSummary) left -= cost(checkNotNull(summary))
        val keepReference = reference != null && cost(reference) <= left
        if (keepReference) left -= cost(checkNotNull(reference))
        var begin = last
        for (i in last - 1 downTo 0) {
            left -= cost(turns[i])
            if (left < 0) break
            if (turns[i].role == MessageRole.USER) begin = i
        }
        return buildList {
            addAll(initial)
            if (keepSummary) add(checkNotNull(summary))
            addAll(turns.subList(begin, last))
            if (keepReference) add(checkNotNull(reference))
            addAll(turns.drop(last))
        }
    }
}
