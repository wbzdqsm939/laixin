package me.rerere.rikkahub.ui.components.message

import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import java.util.Locale

class ThinkingPresentationTest {
    @Test fun chineseLabelsIgnoreAnEnglishDeviceLocale() {
        val old = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            assertEquals("正在思考…", thinkingLabel(false, null, true))
            assertEquals("已深度思考（用时 1 秒）", thinkingLabel(false, 1700, false))
            assertEquals("收起", thinkingToggleLabel(false, true, 2))
            assertEquals("再显示 3 步", thinkingToggleLabel(false, false, 3))
        } finally {
            Locale.setDefault(old)
        }
    }

    @Test fun englishIsOptInAndUsesSingularAndPlural() {
        assertEquals("Thinking…", thinkingLabel(true, null, true))
        assertEquals("Thought for 1 second", thinkingLabel(true, 1000, false))
        assertEquals("Thought for 2 seconds", thinkingLabel(true, 2100, false))
        assertEquals("Show 1 more step", thinkingToggleLabel(true, false, 1))
    }

    @Test fun invalidDurationOrInterruptedStreamDoesNotRunForever() {
        assertEquals("思考过程", thinkingLabel(false, null, false))
        assertEquals("思考过程", thinkingLabel(false, -400, false))
        assertEquals("已深度思考（不到 1 秒）", thinkingLabel(false, 800, false))
    }

    @Test fun toolsStayInOrderAndAreNotHiddenInsideReasoning() {
        val first = UIMessagePart.Reasoning("公开片段甲")
        val tool1 = UIMessagePart.Tool("1", "sample", "{}")
        val tool2 = UIMessagePart.Tool("2", "sample", "{}")
        val last = UIMessagePart.Reasoning("公开片段乙")
        val text = UIMessagePart.Text("正文")
        val blocks = listOf(first, tool1, tool2, last, text).groupMessageParts()
        assertEquals(4, blocks.size)
        fun steps(i: Int) = (blocks[i] as MessagePartBlock.ThinkingBlock).steps
        assertSame(first, (steps(0).single() as ThinkingStep.ReasoningStep).reasoning)
        assertEquals(listOf(tool1, tool2), steps(1).map { (it as ThinkingStep.ToolStep).tool })
        assertSame(last, (steps(2).single() as ThinkingStep.ReasoningStep).reasoning)
        assertEquals(MessagePartBlock.ContentBlock(text, 4), blocks[3])
    }

    @Test fun plainTextDoesNotInventAReasoningStep() {
        val text = UIMessagePart.Text("只有正文")
        assertEquals(listOf(MessagePartBlock.ContentBlock(text, 0)), listOf(text).groupMessageParts())
    }

    @Test fun voiceBubbleIsOutsideToolCardAndPendingStaysInteractive() {
        val voice = UIMessagePart.Tool("speech", "text_to_speech", """{"text":"不在标题展示"}""")
        val sent = voice.copy(output = listOf(UIMessagePart.Text("""{"success":true}""")))
        val pending = voice.copy(approvalState = me.rerere.ai.ui.ToolApprovalState.Pending)
        val blocks = listOf(pending, sent, voice).groupMessageParts()
        assertEquals(3, blocks.size)
        assertEquals(MessagePartBlock.ContentBlock(sent, 1), blocks[1])
        assertEquals("不在标题展示", sent.voiceText())
        assertEquals(null, pending.voiceText())
        assertEquals(null, sent.copy(approvalState = me.rerere.ai.ui.ToolApprovalState.Denied("否")).voiceText())
    }
}
