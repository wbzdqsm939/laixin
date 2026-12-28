package me.rerere.rikkahub.data.ai

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.ai.ui.MessageChunk
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessageChoice
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.handleMessageChunk
import org.junit.Assert.*
import org.junit.Test

class ToolContinuationTest {
    private val intro = "我去查一查开放时间。"
    private val memory = "mcp_0123abcd_hold"
    private fun call(name: String = "web_fetch", id: String = "step1", args: String = "{}") =
        UIMessagePart.Tool(id, name, args)
    private fun done(name: String = "web_fetch", id: String = "step1", args: String = "{}", status: String = "returned") =
        call(name, id, args).copy(output = listOf(UIMessagePart.Text("09:30")),
            metadata = JsonObject(mapOf(CHECK_KEY to JsonPrimitive(status))))
    private fun step(text: String = intro, tool: UIMessagePart.Tool = done()) = UIMessage.assistant(text).let {
        it.copy(parts = it.parts + tool)
    }
    private fun UIMessage.cont() = ToolContinuation.forMessage(this)!!
    private fun UIMessage.fresh(vararg parts: UIMessagePart) = copy(parts = parts.toList())
    private fun text(s: String) = UIMessagePart.Text(s)
    private fun UIMessage.words() = parts.filterIsInstance<UIMessagePart.Text>().joinToString("") { it.text }

    @Test fun memoryWriteCanEndButLookupsAndPreamblesMustContinue() {
        val saved = done(memory)
        val answer = "你上次提到的那家书店在海滨路口。"
        assertTrue(step(answer, saved).finishedAfterMemoryWrite(listOf(saved)))
        assertFalse(step("等一下，我先把这件事情记下来。", saved).finishedAfterMemoryWrite(listOf(saved)))
        assertFalse(step("", saved).finishedAfterMemoryWrite(listOf(saved)))
        assertFalse(step(answer).finishedAfterMemoryWrite(listOf(done())))
        assertFalse(step(answer, saved).finishedAfterMemoryWrite(listOf(saved, done())))
        val failure = done(memory, status = "failed")
        assertFalse(step(answer, failure).finishedAfterMemoryWrite(listOf(failure)))
    }
    @Test fun noGuardForNewTurnOrPendingCall() {
        assertNull(ToolContinuation.forMessage(UIMessage.user(intro)))
        assertNull(ToolContinuation.forMessage(step(tool = call())))
        assertNull(ToolContinuation.forMessage(UIMessage.assistant(intro)))
    }
    @Test fun exactReplayAndItsReasoningAreNeverPublished() {
        val old = step()
        val cont = old.cont()
        val thought = UIMessagePart.Reasoning(reasoning = "再次思考")
        for (length in 0..intro.length) {
            val delta = old.fresh(thought, text(intro.take(length)))
            assertNull(cont.merge(delta, false).message)
        }
        val result = cont.merge(old.fresh(thought, text(intro)), true)
        assertEquals(StepOutcome.REPLAY, result.outcome)
        assertNull(result.message)
    }
    @Test fun streamingEchoFollowedByAnswerKeepsJustNewInformation() {
        val old = step()
        val cont = old.cont()
        var buffer = listOf(old.copy(parts = emptyList()))
        val suffix = "\n实际开门时间是九点半。"
        for (chunk in listOf("我去", "查一查开放时间。", "\n实际开门时间是", "九点半。")) {
            val choice = UIMessageChoice(0, UIMessage.assistant(chunk), null, null)
            buffer = buffer.handleMessageChunk(MessageChunk("id", "fake", listOf(choice)))
            cont.merge(buffer.last(), false).message?.let { assertFalse(it.words().contains(intro + intro)) }
        }
        val result = cont.merge(buffer.last(), true).message!!
        assertEquals(intro + suffix, result.words())
        assertEquals(old.id, result.id)
        assertSame(old.getTools().single(), result.getTools().single())
    }
    @Test fun separateTextPartsAndNonStreamingResults() {
        val old = step()
        val result = old.cont().merge(old.fresh(text("我去查"), text("一查开放时间。"), text("查到了。")), true)
        assertEquals(intro + "查到了。", result.message!!.words())
    }
    @Test fun shortOverlapAndCorrectionsAreNotCutOff() {
        for ((a,b) in listOf("是" to "是不是上午？", "今天开门" to "今天开门时间有变。", intro to "我去查一查营业地点。")) {
            val old = step(a)
            assertEquals(a+b,old.cont().merge(old.fresh(text(b)), true).message!!.words())
        }
    }
    @Test fun replayWithReorderedArgumentsConsumesResultOnlyOnce() {
        val old = step("", done(args = "{\"a\":1,\"b\":2}"))
        for (id in listOf("step1", "step2")) {
            val result = old.cont().merge(old.fresh(call(id = id, args = "{\"b\":2, \"a\":1}")), true)
            assertNull(result.message)
            assertEquals(StepOutcome.NEED_FINAL, result.outcome)
        }
    }
    @Test fun conflictingIdentifierCannotOverwriteCompletedCall() {
        val old = step()
        assertTrue(runCatching { old.cont().merge(old.fresh(call(args = "{\"page\":2}")), true) }.isFailure)
        assertEquals("{}",old.getTools().single().input)
    }
    @Test fun duplicateMemoryWriteAndDifferentReadInOneBatch() {
        val old = step(tool = done(memory))
        val result = old.cont().merge(old.fresh(text(intro), call(memory, "again"), call(id = "new")), true)
        assertEquals(StepOutcome.NEW_CONTENT,result.outcome)
        val merged = result.message!!
        assertEquals(listOf("step1", "new"), merged.getTools().map { it.toolCallId })
        assertEquals(intro, merged.words())
    }
    @Test fun legitimateSecondFetchAndRepeatedPollingAreAllowed() {
        for ((name,args) in listOf("web_fetch" to "{\"page\":2}", "poll" to "{}")) {
            val old = step(tool = done(name))
            val newCall = call(name,"new",args)
            val result = old.cont().merge(old.fresh(newCall), true)
            assertEquals(newCall, result.message!!.getTools().last())
        }
    }
    @Test fun unsuccessfulReadMayBeRetried() {
        val old = step(tool = done(status="failed"))
        val result = old.cont().merge(old.fresh(call(id="retry")),true)
        assertEquals("retry",result.message!!.getTools().last().toolCallId)
    }
    @Test fun noEchoAcrossDifferentUserTurns() {
        val old = step("")
        assertEquals(intro, old.cont().merge(old.fresh(text(intro)),true).message!!.words())
    }

    @Test fun localMemoryWritesDoNotRepeatButSearchContinues() {
        val answer = "已经确定了这次开源发布的详细计划。"
        for (action in listOf("pin", "merge", "create", "search")) {
            val call = done("memory_tool", args = """{"action":"$action"}""")
            assertEquals(action != "search", step(answer, call).finishedAfterMemoryWrite(listOf(call)))
        }
    }
}
