package me.rerere.rikkahub.data.ai.transformers

import kotlinx.datetime.LocalDateTime
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import kotlin.uuid.Uuid

class AppendCurrentTimeTransformerTest {
    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val sentAt = LocalDateTime(2026, 11, 29, 14, 45, 52)

    private fun user(text: String, createdAt: LocalDateTime = sentAt) = UIMessage(
        role = MessageRole.USER,
        parts = listOf(UIMessagePart.Text(text)),
        createdAt = createdAt,
    )

    private fun transform(
        messages: List<UIMessage>,
        enabled: Boolean = true,
        iso: Boolean = false,
        sourceIds: Set<Uuid>? = messages.filter { it.role == MessageRole.USER }.map { it.id }.toSet(),
    ) = appendCurrentTimeToUserMessages(messages, enabled, iso, false, sourceIds, zone)

    private fun text(message: UIMessage) = message.parts.filterIsInstance<UIMessagePart.Text>()
        .joinToString("") { it.text }

    @Test
    fun `disabled setting leaves messages unchanged`() {
        val messages = listOf(user("hello"))
        assertEquals(messages, transform(messages, enabled = false))
    }

    @Test
    fun `default format uses the message send time`() {
        val result = transform(listOf(user("hello")))
        assertEquals("hello\n\n<current_time>Sun 2026-11-29 14:45:52</current_time>", text(result[0]))
    }

    @Test
    fun `ISO format includes timezone offset`() {
        val result = transform(listOf(user("hello")), iso = true)
        assertEquals("hello\n\n<current_time>2026-11-29T14:45:52+08:00</current_time>", text(result[0]))
    }

    @Test
    fun `only original user messages are appended`() {
        val original = user("original")
        val injected = user("injected")
        val assistant = UIMessage.assistant("answer")
        val result = transform(listOf(injected, original, assistant), sourceIds = setOf(original.id))
        assertEquals(injected, result[0])
        assertTrue(text(result[1]).contains("<current_time>"))
        assertEquals(assistant, result[2])
    }

    @Test
    fun `non text final part receives a new trailing text part`() {
        val message = user("hello").copy(parts = listOf(UIMessagePart.Text("caption"), UIMessagePart.Image("https://example.com/a.png")))
        val result = transform(listOf(message))[0]
        assertEquals(3, result.parts.size)
        assertEquals(message.parts.take(2), result.parts.take(2))
        assertTrue(result.parts.last() is UIMessagePart.Text)
    }

    @Test
    fun `each message keeps its own timestamp and retries are stable`() {
        val messages = listOf(user("first", sentAt), user("second", LocalDateTime(2026, 11, 29, 15, 0, 1)))
        val firstRun = transform(messages)
        val retry = transform(messages)
        assertEquals(firstRun, retry)
        assertTrue(text(firstRun[0]).contains("14:45:52"))
        assertTrue(text(firstRun[1]).contains("15:00:01"))
    }

    @Test
    fun `missing source ids exclude every message`() {
        val messages = listOf(user("dynamic"))
        assertEquals(messages, transform(messages, sourceIds = null))
    }
}
