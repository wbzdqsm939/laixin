package me.rerere.rikkahub.data.repository

import java.time.LocalDate
import kotlin.uuid.Uuid
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.model.StoredWindow
import me.rerere.rikkahub.data.model.toMessageNode
import me.rerere.rikkahub.service.PromptBudget
import me.rerere.rikkahub.service.applyReply
import me.rerere.rikkahub.service.Recall
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.*
import org.junit.Test

class LongWindowTest {
    private fun page(start: Int = 99997, total: Int = 100000): Conversation {
        val h = Conversation(assistantId = Uuid.random(), messageNodes = emptyList())
        val nodes = List(3) { UIMessage.user("#${start + it}").toMessageNode() }
        return h.copy(messageNodes = nodes, window = StoredWindow(h.id, start, total, "rev", "epoch", nodes, h))
    }

    @Test fun appendToTailIsOneChange() {
        val p = page()
        val q = p.copy(messageNodes = p.messageNodes + UIMessage.user("继续").toMessageNode())
        assertEquals(100001, q.totalNodes)
        assertEquals(listOf(3), p.window!!.plan(q).changed)
        assertTrue(q.atEnd)
        assertEquals(100000, p.totalNodes)
    }

    @Test fun refuseImplicitTruncationAndWrongOwner() {
        val p = page()
        val w = p.window!!
        for (bad in listOf(p.copy(messageNodes = p.messageNodes.take(1)), p.copy(id = Uuid.random()),
            p.copy(window = null), p.copy(messageNodes = p.messageNodes.reversed()),
            p.copy(messageNodes = p.messageNodes + p.messageNodes.first()))) {
            assertThrows(IllegalArgumentException::class.java) { w.plan(bad) }
        }
    }

    @Test fun noAppendToMiddleEvenWhenNodeIsValid() {
        val p = page(100)
        assertFalse(p.atEnd)
        assertThrows(IllegalArgumentException::class.java) {
            p.window!!.plan(p.copy(messageNodes = p.messageNodes + UIMessage.user("x").toMessageNode()))
        }
    }

    @Test fun deletionRequiresExactIdentity() {
        val p = page(127)
        val q = p.copy(messageNodes = p.messageNodes.filterIndexed { i, _ -> i != 1 })
        assertEquals(99999, q.totalNodes)
        val delta = p.window!!.plan(q, p.messageNodes[1].id)
        assertTrue(delta.changed.isEmpty())
        assertEquals(1, delta.removed)
        assertThrows(IllegalArgumentException::class.java) { p.window!!.plan(q, p.messageNodes[0].id) }
        assertThrows(IllegalArgumentException::class.java) { p.window!!.plan(q, Uuid.random()) }
    }

    @Test fun branchAndStreamingNeverReplaceUnrelatedMessages() {
        val p = page()
        val old = p.currentMessages[1]
        val msg = UIMessage.user("branch")
        val edited = p.updateCurrentMessages(listOf(p.currentMessages[0], msg))
        val end = edited.updateCurrentMessages(listOf(p.currentMessages[0], msg.copy(parts = listOf(UIMessagePart.Text("done")))))
        assertEquals(2, end.messageNodes[1].messages.size)
        assertEquals(old, end.messageNodes[1].messages.first())
        assertSame(p.messageNodes[2], end.messageNodes[2])
        assertEquals(listOf(1), p.window!!.plan(end).changed)
        assertEquals("done", end.currentMessages[1].toText())
    }

    @Test fun favoritesDoNotRewriteMessageJson() {
        val p = page()
        val q = p.copy(messageNodes = p.messageNodes.map { it.copy(isFavorite = true) })
        assertTrue(p.window!!.plan(q).changed.isEmpty())
    }

    @Test fun readCredentialNeverSerialized() {
        val encoded = JsonInstant.encodeToString(Conversation.serializer(), page())
        assertFalse(encoded.contains("\"window\""))
        assertNull(JsonInstant.decodeFromString(Conversation.serializer(), encoded).window)
    }

    @Test fun keptTurnsAreCompleteAndCurrentInputIsUnchanged() {
        val system = UIMessage.system("人设和常驻记忆")
        val a = UIMessage.user("旧".repeat(1000))
        val b = UIMessage.user("回答").copy(role = MessageRole.ASSISTANT)
        val c = UIMessage.user("正在问")
        val sum = UIMessage.user("旧摘要")
        val data = listOf(system, sum, a, b, c)
        assertEquals(listOf(system, sum, c), PromptBudget.fit(data, emptyList(), 180, sum.id))
        assertEquals(data, PromptBudget.fit(data, emptyList(), 4000, sum.id))
        assertEquals(5, data.size)
        assertThrows(IllegalStateException::class.java) { PromptBudget.fit(data, emptyList(), 1, sum.id) }
    }

    @Test fun reserveAndConfiguredCaps() {
        assertEquals(16384, PromptBudget.capacity("alias", 16384))
        assertEquals(32768, PromptBudget.capacity("alias", 0))
        assertEquals(8000, PromptBudget.input(32768, 4096, 8000))
        assertTrue(PromptBudget.input(16000, 4096, 0) < 16000 - 4096)
        assertThrows(IllegalArgumentException::class.java) { PromptBudget.input(2048, 4096, 0) }
    }

    @Test fun timeAndTopicCues() {
        val day = LocalDate.of(2026, 1, 1)
        assertEquals("2025-12-31", HistoryTerms.date("昨天", day))
        assertEquals("2025-12", HistoryTerms.date("去年十二月", day))
        assertEquals("2024-07-15", HistoryTerms.date("2024-07-15", day))
        assertTrue("蛋糕" in HistoryTerms.keys("甜点", ""))
        assertTrue("inkwell" in HistoryTerms.keys("Inkwell", ""))
    }

    @Test fun hugeRowsKeepAnAnchorAndNoGaps() {
        val sizes = listOf(3L, 9L, 30L, 1L, 1L)
        assertEquals(2..2, pageSlice(sizes, 2, 8))
        assertEquals(3..4, pageSlice(sizes, 4, 8))
        assertEquals(0..1, pageSlice(sizes, 0, 12))
        for (i in sizes.indices) {
            val span = pageSlice(sizes, i, 13)
            assertTrue(i in span)
            assertTrue(span.count() == 1 || span.sumOf { sizes[it] } <= 13)
        }
    }

    @Test fun outputTransformsCannotRewriteInputRows() {
        val p = page()
        val answer = UIMessage.user("draft").copy(role = MessageRole.ASSISTANT)
        val wrong = p.currentMessages.first().copy(parts = listOf(UIMessagePart.Text("mutated")))
        val draft = p.applyReply(p.currentMessages, listOf(wrong) + p.currentMessages.drop(1) + answer, false)
        assertEquals(p.messageNodes, draft.messageNodes.dropLast(1))
        val final = answer.copy(parts = listOf(UIMessagePart.Text("completed")))
        val done = draft.applyReply(p.currentMessages, p.currentMessages + final, false)
        assertEquals(draft.messageNodes.last().id, done.messageNodes.last().id)
        assertEquals(final, done.currentMessages.last())
        assertThrows(IllegalStateException::class.java) {
            done.applyReply(p.currentMessages, p.currentMessages + final.copy(id = Uuid.random()), false)
        }
    }

    @Test fun regeneratingHistoryOnlyAddsOneBranch() {
        val p = page(180)
        val old = UIMessage.user("old").copy(role = MessageRole.ASSISTANT)
        val c = p.copy(messageNodes = listOf(p.messageNodes[0], old.toMessageNode(), p.messageNodes[2]))
        val prompt = c.currentMessages.take(1)
        val reply = old.copy(id = Uuid.random())
        val q = c.applyReply(prompt, prompt + reply, true)
        val done = q.applyReply(prompt, prompt + reply.copy(parts = listOf(UIMessagePart.Text("ok"))), true)
        assertEquals(old, done.messageNodes[1].messages.first())
        assertEquals(2, done.messageNodes[1].messages.size)
        assertSame(c.messageNodes.last(), done.messageNodes.last())
        assertEquals(c.totalNodes, done.totalNodes)
    }

    @Test fun injectionCannotDisplaceActualQuestion() {
        val q = UIMessage.user("真实问题".repeat(60))
        val synthetic = UIMessage.user("末尾提示")
        val request = listOf(UIMessage.system("系统"), q, synthetic)
        assertThrows(IllegalStateException::class.java) {
            PromptBudget.fit(request, emptyList(), 100, inputId = q.id)
        }
        assertEquals(request, PromptBudget.fit(request, emptyList(), 400, inputId = q.id,
            reference = UIMessage.user("旧记录".repeat(200))))
    }

    @Test fun failedSummaryDoesNotProduceReplacement() {
        assertNull(Recall.summary("  ", "last"))
        assertNull(Recall.summary("last<<<SEGMENT>>>bad", "last"))
        assertEquals("ok" to "segment", Recall.summary("ok<<<SEGMENT>>>segment", "last"))
    }

    @Test fun disabledBypassesAndPreservesReference() {
        val limit=PromptBudget.protectedLimit(false,2048,100000,99999,1)
        assertNull(limit)
        for(n in listOf(80000,100000,150000,200000)) {
            val big=UIMessage.user("字".repeat(n));val ref=UIMessage.user("授权资料")
            val q=UIMessage.user("本轮");val tail=q.copy(role=MessageRole.ASSISTANT,id=Uuid.random())
            assertEquals(listOf(big,ref,q,tail),PromptBudget.prepare(listOf(big,q,tail),emptyList(),limit,null,q.id,ref))
            assertEquals(listOf(ref,big),PromptBudget.prepare(listOf(big),emptyList(),limit,null,big.id,ref))
            assertThrows(IllegalStateException::class.java){PromptBudget.prepare(listOf(big),emptyList(),8000,null,big.id,null)}
        }
    }
    @Test fun protectedBudgets() {
        assertEquals(115904,PromptBudget.protectedLimit(true,128000,null,0,0))
        assertEquals(150000,PromptBudget.protectedLimit(true,200000,null,5000,150000))
        assertEquals(1870000,PromptBudget.protectedLimit(true,2000000,null,5000,2000000))
    }
}
