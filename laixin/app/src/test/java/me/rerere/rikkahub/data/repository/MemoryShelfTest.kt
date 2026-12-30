package me.rerere.rikkahub.data.repository

import kotlin.uuid.Uuid
import kotlinx.serialization.json.Json
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.db.entity.MemoryEntity
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.service.RunRules
import org.junit.Assert.*
import org.junit.Test

class MemoryShelfTest {
    private fun item(id: Int, text: String, pinned: Boolean = false, locked: Boolean = false, archived: Boolean = false) =
        ShelfEntry(id, MemoryPage(PageVersion(text, pinned, locked, archived)))
    private val pinned = item(1, "常驻测试", pinned = true)
    private val cake = item(2, "我喜欢芒果千层")
    private val data = listOf(pinned, cake, item(3, "处理超长消息迁移"), item(4, "归档蛋糕", archived = true))
    private fun book(opts: ShelfOptions = ShelfOptions()) = ShelfBook("a", ShelfState(opts), data)

    @Test fun manualPinsOnlyAreValid() {
        assertEquals(listOf(1), book().prompt(emptyList()).map { it.id })
        assertEquals(listOf(1, 2), book().prompt(listOf(pinned, cake, cake, data.last())).map { it.id })
    }
    @Test fun profileFieldsAreOptionalAndNotWritableMemories() {
        val o = ShelfOptions(profile = listOf(ProfileField("语言", "中文"), ProfileField("昵称", "保密", false), ProfileField("别名", "")))
        assertEquals("", o.portrait()); assertEquals("语言：中文", o.copy(showProfile = true).portrait())
        val visible = book(o.copy(showProfile = true, recall = false)).prompt(listOf(cake))
        assertEquals(listOf(0, 1), visible.map { it.id }); assertFalse(visible.first().content.contains("保密"))
    }
    @Test fun aliasesAndContext() {
        assertEquals(2, ShelfRecall.rank(data, "想吃蛋糕了", "", 5).single().id)
        assertEquals(3, ShelfRecall.rank(data, "备份导入", "", 5).single().id)
        assertEquals(2, ShelfRecall.rank(data, "那个呢", "甜点", 5).single().id)
        assertTrue(ShelfRecall.rank(data, "解一道数学题", "甜点", 5).isEmpty())
    }
    @Test fun vectorScoresAndFailureBounds() {
        assertEquals(0.0, ShelfRecall.cosine(listOf(1f), listOf(0f)), 0.0)
        assertEquals(0.0, ShelfRecall.cosine(listOf(1f), listOf(0f, 1f)), 0.0)
        assertEquals(1.0, ShelfRecall.cosine(listOf(1f, 2f), listOf(1f, 2f)), 0.0001)
        assertEquals(2, ShelfRecall.rank(data, "下午茶", "", 1, mapOf(2 to .89, 3 to .54, 4 to 1.0)).single().id)
    }
    @Test fun nothingOnEmptyQuery() { assertTrue(ShelfRecall.rank(data, "  ", "蛋糕", 4).isEmpty()) }
    @Test fun lastUserNotLastAssistant() {
        val pair = ShelfRecall.query(listOf(UIMessage.user("甜点"), UIMessage.assistant("千层"), UIMessage.user("那个呢"), UIMessage.assistant("正文")))
        assertEquals("那个呢", pair.first); assertTrue(pair.second.contains("千层")); assertFalse(pair.second.contains("正文"))
    }
    @Test fun distinctScopesAndOnlyOptInShare() {
        val a = Assistant(id = Uuid.random()); val b = Assistant(id = Uuid.random())
        assertNotEquals(a.memoryScope, b.memoryScope)
        assertNotEquals(a.memoryScope, b.copy(useGlobalMemory = true).memoryScope)
        assertEquals(a.copy(useGlobalMemory = true).memoryScope, b.copy(useGlobalMemory = true).memoryScope)
        assertNotEquals(ShelfCodec.diaryKey(a.memoryScope), ShelfCodec.diaryKey(b.memoryScope))
        assertNotEquals(ShelfCodec.settingsKey(a.memoryScope), ShelfCodec.diaryKey(a.memoryScope))
    }
    @Test fun legacyRowsPreserved() {
        val old = MemoryEntity(4, "test", "之前写的记忆")
        assertTrue(ShelfCodec.entry(old)!!.now.pinned)
        assertNull(ShelfCodec.entry(old.copy(content = "[phase_summary]不能召回")))
        assertNull(ShelfCodec.entry(old.copy(content = "[auto_summary]不能召回")))
        assertFalse(book().canChange(ShelfCodec.entry(old)!!))
    }
    @Test fun protectedEntriesAndDisabledTools() {
        assertFalse(book().canChange(pinned)); assertFalse(book().canChange(data.last()))
        assertFalse(book().canChange(item(3, "手写", locked = true)))
        assertFalse(book(ShelfOptions(write = false)).canChange(cake))
        assertFalse(book(ShelfOptions(revise = false)).canChange(cake))
        assertTrue(book().canChange(cake)); assertTrue(runCatching { book().get(99) }.isFailure)
    }
    @Test fun manualPinEditsPreserveOwnership() {
        var row = item(77, "原文", pinned = true)
        repeat(9) { i ->
            val next = book(ShelfOptions(pin = false)).editContent(row, PageVersion("新版$i", source = "AI · 示例"))
            val previous = row.now
            row = ShelfCodec.entry(MemoryEntity(77, "a", ShelfCodec.encode(row.page.changed(next))))!!
            assertTrue(row.now.pinned); assertEquals("新版$i",row.now.text)
            assertFalse(row.now.source.startsWith("AI")); assertFalse(book().canChange(row))
            assertEquals(previous, row.page.undo().now)
        }
    }
    @Test fun pinDoesNotOverrideLocksOrPermissions() {
        for (pin in listOf(false, true)) {
            for (opts in listOf(ShelfOptions(write=false), ShelfOptions(revise=false))) {
                assertThrows(IllegalArgumentException::class.java) { book(opts).editContent(item(77,"原文",pin),PageVersion("新版")) }
            }
            for (blocked in listOf(item(77,"原文",pin,locked=true),item(77,"原文",pin,archived=true))) {
                assertThrows(IllegalArgumentException::class.java) { book().editContent(blocked,PageVersion("新版")) }
            }
        }
    }
    @Test fun aiPinAndRegularEditStayDistinct() {
        val revision = PageVersion("更新",source="AI · 测试")
        val ai = ShelfEntry(5,MemoryPage(revision.copy(pinned=true)))
        assertEquals(revision.copy(pinned=true),book().editContent(ai,revision))
        assertEquals(revision,book().editContent(cake,revision))
    }
    @Test fun historyRoundTripAndUndo() {
        val next = cake.page.changed(PageVersion("新内容", source = "AI", chat = "chat1"))
        val row = MemoryEntity(2, "a", ShelfCodec.encode(next))
        assertEquals(next, ShelfCodec.entry(row)!!.page); assertEquals(cake.page, next.undo())
        assertEquals(6, (1..12).fold(next) { x, i -> x.changed(PageVersion("$i")) }.history.size)
    }
    @Test fun defaultsAndCustomGuide() {
        val o = ShelfOptions()
        assertFalse(o.diary || o.organize || o.guide || o.showProfile); assertEquals("", o.guidance())
        assertTrue(o.copy(guide = true).guidance().contains("第一人称"))
        val custom = o.copy(guide = true, instructions = "私人引导文案", organize = true)
        assertTrue(DreamFormat.prompt("今天", emptyList(), custom, true, false).contains("私人引导文案"))
        assertFalse(DreamFormat.prompt("今天", emptyList(), custom, false, true).contains("私人引导文案"))
        val encoded = ShelfCodec.json.encodeToString(ShelfOptions.serializer(), custom)
        assertEquals(custom, Json.decodeFromString(ShelfOptions.serializer(), encoded))
    }
    @Test fun fictionNeverWrittenFromDiaryOnly() {
        val raw = """{"diary":"梦见我在月亮上", "memories":[{"text":"梦见我在月亮上"},{"text":"喝茶"}]}"""
        assertTrue(DreamFormat.parse(raw, false, true).memories.isEmpty())
        assertEquals("喝茶", DreamFormat.parse(raw, true, true).memories.single().text)
        assertEquals("", DreamFormat.parse(raw, true, false).diary)
    }
    @Test fun malformedOrOversizedDreamRejected() {
        for (raw in listOf("not a record", "{}", "{\"diary\":\"only\"}", "{\"memories\":[]}", "1".repeat(40001))) {
            assertTrue(runCatching { DreamFormat.parse(raw, true, true) }.isFailure)
        }
    }
    @Test fun autoApprovalMatrix() {
        val flags = listOf(true, false)
        for (force in flags) for (auto in flags) for (requested in flags) {
            assertTrue(RunRules.requiresConfirmation("request_work_mode", requested, force, auto, false))
            assertTrue(RunRules.requiresConfirmation("ask_user", requested, force, auto, false))
            assertEquals((requested || force) && !auto, RunRules.requiresConfirmation("generate_image", requested, force, auto, false))
            assertEquals(requested || force, RunRules.requiresConfirmation("write_files", requested, force, auto, true))
        }
        assertEquals("off", RunRules.policy("off", false, true))
    }
}
