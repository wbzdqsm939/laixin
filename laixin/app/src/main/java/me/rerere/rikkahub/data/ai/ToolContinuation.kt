package me.rerere.rikkahub.data.ai

import kotlinx.serialization.json.Json
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.ToolNaming
import me.rerere.rikkahub.data.service.ObPolicy

private fun UIMessagePart.Tool.isMemoryWrite(): Boolean {
    if (toolName == "memory_tool") {
        val obj = inputAsJson() as? kotlinx.serialization.json.JsonObject ?: return false
        val action = (obj["action"] as? kotlinx.serialization.json.JsonPrimitive)?.content
        return action in setOf("create", "edit", "delete", "pin", "unpin", "archive", "merge")
    }
    return (toolName.startsWith("mcp_") || toolName in ObPolicy.write) && ToolNaming.toDisplayName(toolName) in ObPolicy.write
}

private fun List<UIMessagePart>.visibleText() = filterIsInstance<UIMessagePart.Text>()
    .joinToString("") { it.text }.trim()

private fun UIMessagePart.Tool.sameRequest(other: UIMessagePart.Tool): Boolean {
    if (toolName != other.toolName) return false
    if (input == other.input) return true
    return runCatching {
        Json.parseToJsonElement(input.ifBlank { "{}" }) == Json.parseToJsonElement(other.input.ifBlank { "{}" })
    }.getOrDefault(false)
}

// Only a successful, purely incidental memory write can close an answered step.
// An introductory sentence before the call is not proof that the answer is done.
internal fun UIMessage.finishedAfterMemoryWrite(batch: List<UIMessagePart.Tool>): Boolean {
    if (batch.isEmpty() || !batch.all { it.isMemoryWrite() && it.isExecuted && it.receipt() == "returned" }) return false
    val first = parts.indexOfFirst { it is UIMessagePart.Tool && it.toolCallId == batch.first().toolCallId }
    if (first < 0) return false
    val last = parts.indexOfLast { it is UIMessagePart.Tool }
    if (parts.drop(last + 1).visibleText().let { it.isNotEmpty() && it != "[SKIP]" }) return true
    val start = parts.take(first).indexOfLast { it is UIMessagePart.Tool } + 1
    val answer = parts.subList(start, first).visibleText()
    if (answer.isEmpty() || answer == "[SKIP]") return false
    // Keep preambles and unfinished requests on the ordinary continuation path.
    return answer.length >= 12 && answer.last() in "。！？.!?~～」”" &&
        !Regex("(我先|稍等|等一下|等我|让我|接下来|一会儿|马上|再帮你|先记|之后再|然后|先去|let me|i['’]ll|one moment)", RegexOption.IGNORE_CASE).containsMatchIn(answer)
}

internal enum class StepOutcome { NEW_CONTENT, REPLAY, NEED_FINAL }
internal data class StepMerge(val message: UIMessage?, val outcome: StepOutcome = StepOutcome.NEW_CONTENT)

/** One model request is assembled independently of the accepted assistant turn.
 * In particular, a provider reusing an id must never concatenate arguments into a completed call.
 * Only the newly received step is compared; identical text in different user turns is legitimate.
 */
internal class ToolContinuation private constructor(private val accepted: UIMessage) {
    private val previousTools = accepted.getTools()
    private val byId = previousTools.associateBy { it.toolCallId }
    private val recent = accepted.parts.drop(accepted.parts.indexOfLast { it is UIMessagePart.Tool } + 1).visibleText()
    private val answers = buildList<String> {
        var start = 0
        accepted.parts.forEachIndexed { i, part ->
            if (part is UIMessagePart.Tool) {
                accepted.parts.subList(start, i).visibleText().takeIf { it.isNotEmpty() }?.let { add(it) }
                start = i + 1
            }
        }
        if (recent.isNotEmpty()) add(recent)
    }
    val alreadyAnswered get() = answers.isNotEmpty()

    // A provider may send the whole pre-tool sentence before adding the actual result.
    // Strip only a full, delimited sentence, across arbitrary streaming text fragments.
    // Keep short overlaps ("是" -> "是不是") and genuine corrections intact.
    private fun trimAnswerPrefix(parts: List<UIMessagePart>, text: String): List<UIMessagePart> {
        val prefix = answers.asSequence().filter { prior ->
            prior.length >= 4 && text.length > prior.length && text.startsWith(prior) &&
                (prior.last() in "。？！!?" || text[prior.length] == '\n' || text[prior.length] == '\r')
        }.maxByOrNull { it.length } ?: return parts
        val raw = parts.filterIsInstance<UIMessagePart.Text>().joinToString("") { it.text }
        var skip = raw.length - raw.trimStart().length + prefix.length
        return parts.mapNotNull { part ->
            if (part !is UIMessagePart.Text || skip == 0) part else {
                val count = minOf(skip, part.text.length)
                skip -= count
                if (count == part.text.length) null else part.copy(text = part.text.substring(count))
            }
        }
    }

    fun merge(fresh: UIMessage, complete: Boolean): StepMerge {
        check(fresh.id == accepted.id && fresh.role == MessageRole.ASSISTANT) { "工具续写返回的角色不正确" }
        val text = fresh.parts.visibleText()
        val calls = fresh.getTools()
        val media = fresh.parts.any { it !is UIMessagePart.Text && it !is UIMessagePart.Tool && it !is UIMessagePart.Reasoning }
        // Hold just the ambiguous prefix (including a second reasoning block). Once the
        // reply diverges, publish the whole new step. Never drop a correction or an attachment.
        if (!complete && (calls.isNotEmpty() || (!media && alreadyAnswered &&
                    (text.isEmpty() || answers.any { it.startsWith(text) })))) return StepMerge(null)
        val repeated = text.isNotEmpty() && text in answers
        val replayedIds = mutableSetOf<String>()
        if (complete) {
            check(calls.map { it.toolCallId }.distinct().size == calls.size) { "本次工具调用标识重复，已停止执行" }
            for (call in calls) {
                val old = byId[call.toolCallId]
                if (old != null) {
                    check(old.sameRequest(call)) { "模型复用了已完成的工具标识，已保留原结果并停止此次调用" }
                    replayedIds += call.toolCallId
                } else if (call.isMemoryWrite() && previousTools.any { it.receipt() == "returned" && it.sameRequest(call) }) {
                    replayedIds += call.toolCallId
                }
            }
            // A replayed fetch with a fresh call id should consume the cached result, not loop.
            // Other operations such as polling and reads after writes may legitimately repeat.
            val prior = previousTools.takeLast(calls.size)
            if (calls.isNotEmpty() && prior.size == calls.size &&
                calls.zip(prior).all { (call, old) -> old.receipt() == "returned" && old.sameRequest(call) &&
                    (ToolNaming.toDisplayName(call.toolName) in setOf("web_fetch", "fetch_web") ||
                        (repeated && call.toolName !in setOf("wait", "poll"))) }) {
                replayedIds.addAll(calls.map { it.toolCallId })
            }
        }
        val allReplayed = calls.isNotEmpty() && calls.all { it.toolCallId in replayedIds }
        if (complete && !media && calls.isEmpty() && text.isEmpty() && alreadyAnswered && fresh.parts.isNotEmpty()) {
            return StepMerge(null, StepOutcome.REPLAY)
        }
        if (complete && !media && (calls.isEmpty() || allReplayed) && (repeated || (allReplayed && text.isEmpty()))) {
            return StepMerge(null, if (!alreadyAnswered || (allReplayed && calls.any { !it.isMemoryWrite() }))
                StepOutcome.NEED_FINAL else StepOutcome.REPLAY)
        }
        val novel = fresh.parts.filterNot {
            (it is UIMessagePart.Tool && it.toolCallId in replayedIds) || (it is UIMessagePart.Text && repeated)
        }
        val delta = if (repeated || media) novel else trimAnswerPrefix(novel, text)
        return StepMerge(fresh.copy(parts = accepted.parts + delta))
    }

    companion object {
        fun forMessage(message: UIMessage?): ToolContinuation? = message?.takeIf {
            it.role == MessageRole.ASSISTANT && it.getTools().let { tools -> tools.isNotEmpty() && tools.all { t -> t.isExecuted } }
        }?.let(::ToolContinuation)
    }
}
