package me.rerere.rikkahub.data.ai.transformers

import java.time.LocalDate
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import org.junit.Assert.*
import org.junit.Test

class FestivalHintTest {
    @Test fun systemPromptKeepsUserTimeAndExistingSystemEvenOnContinuation() {
        val user = UIMessage.user("晚安 23:58")
        val prompt = UIMessage.system("角色")
        val input = listOf(prompt, user, UIMessage.assistant("稍等"))
        val text = buildFestivalText(LocalDate.of(2026, 12, 24))!!
        val result = withFestivalSystemHint(input, text, setOf(user.id))
        assertEquals("角色\n\n【系统提示：今天是平安夜，明天是圣诞节】", result.first().toText())
        assertEquals(MessageRole.SYSTEM, result.first().role)
        assertSame(user, result[1])
        assertSame(input.last(), result.last())
        assertEquals("角色", prompt.toText())
        assertSame(result, withFestivalSystemHint(result, text, setOf(user.id)))
    }

    @Test fun skipSyntheticMessagesAndEmptyDays() {
        val input = listOf(UIMessage.user("摘要"))
        assertSame(input, withFestivalSystemHint(input, "今天是元旦", emptySet()))
        assertSame(input, withFestivalSystemHint(input, "", null))
        assertNull(buildFestivalText(LocalDate.of(2026, 12, 10)))
    }

    @Test fun newLeadingSystemForTomorrowOnly() {
        val user = UIMessage.user("你好")
        val result = withFestivalSystemHint(listOf(user), buildFestivalText(LocalDate.of(2026,12,31))!!, null)
        assertEquals(listOf(MessageRole.SYSTEM, MessageRole.USER), result.map { it.role })
        assertEquals("【系统提示：明天是元旦】", result.first().toText())
        assertSame(user, result.last())
    }
}
