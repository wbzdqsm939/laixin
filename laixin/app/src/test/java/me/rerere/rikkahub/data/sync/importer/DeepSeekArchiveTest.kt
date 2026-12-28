package me.rerere.rikkahub.data.sync.importer

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.uuid.Uuid
import kotlinx.coroutines.runBlocking
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DeepSeekArchiveTest {
    @get:Rule val temp = TemporaryFolder()
    private val a = Uuid.random()
    private val type = OtherAppBackupType.DEEPSEEK
    private val session = """{"id":"s","title":"演示信箱","current_message_id":3,"pinned":true,
        "inserted_at":"2026-11-14T05:55:54Z","messages":[
        {"id":1,"parent_id":null,"role":"USER","fragments":[{"type":"REQUEST","content":"测试🙂"},
        {"type":"FILE","files":[{"file_name":"C#练习.pdf","export_path":"../else"}]}]},
        {"id":2,"parent_id":1,"role":"ASSISTANT","fragments":[{"type":"RESPONSE","content":"旧分支"}]},
        {"id":3,"parent_id":1,"role":"ASSISTANT","fragments":[{"type":"THINK","content":"分析","elapsed_secs":1.5},
        {"type":"TOOL_SEARCH","queries":["不可导入"],"results":[{"title":"资料","url":"https://example.org/"}]},
        {"type":"RESPONSE","content":"新分支"}]}]}"""
    private fun zip(raw: String = session, version: Int = 3, name: String = "chat_sessions/a.json"): File = temp.newFile().also { f ->
        ZipOutputStream(f.outputStream()).use { stream ->
            fun put(path: String, body: String) {
                stream.putNextEntry(ZipEntry(path)); stream.write(body.toByteArray()); stream.closeEntry()
            }
            put("manifest.json", """{"export_format_version":$version}""")
            put(name, raw); put("settings.json", "私人配置"); put("chat_sessions/s_files/pic.jpg", "二进制占位")
        }
    }
    private fun read(f: File) = OtherAppChatImporter.read(f, type, a, temp.newFolder())
    @Test fun readsSelectedBranchOnly() {
        val payload = read(zip()); val chat = payload.conversations.single()
        assertEquals(a, chat.assistantId); assertEquals(2, chat.messageNodes.size); assertEquals(1, payload.skippedMessages)
        assertTrue(chat.isPinned); assertEquals("演示信箱", chat.title); assertEquals(2, payload.placeholderParts)
        assertTrue(chat.currentMessages.first().toText().contains("C#练习.pdf"))
        assertTrue(chat.currentMessages.last().toText().endsWith("新分支"))
        assertFalse(chat.toString().contains("不可导入")); assertFalse(chat.toString().contains("旧分支"))
        assertTrue(chat.currentMessages.last().getTools().isEmpty()); assertEquals(1, chat.currentMessages.last().annotations.size)
        assertTrue(chat.currentMessages.last().parts.first() is UIMessagePart.Reasoning)
    }
    @Test fun diskPreviewAndDuplicates() = runBlocking {
        val file = zip(); val initial = read(file).conversations.single()
        val work = temp.newFolder()
        OtherAppChatImporter.prepare(file, type, a, work, emptySet()) {}.use { plan ->
            assertEquals(1, plan.pending.chats); assertEquals(2, plan.pending.messages)
            val ids = mutableListOf<Uuid>()
            plan.replay({ true }) { _, _, node -> ids += node.id }
            assertEquals(initial.messageNodes.map { it.id }, ids)
        }
        OtherAppChatImporter.prepare(file, type, a, work, setOf(initial.id.toString())) {}.use {
            assertEquals(0, it.pending.chats); assertEquals(1, it.total.chats)
        }
        assertTrue(work.listFiles()!!.isEmpty())
    }
    @Test fun missingParentOrCycleRejected() {
        listOf(3, 77).forEach { parent -> assertTrue(runCatching {
            read(zip(session.replace("\"id\":3,\"parent_id\":1", "\"id\":3,\"parent_id\":$parent")))
        }.isFailure) }
    }
    @Test fun foreignVersionsAndNestedEntriesRejected() {
        assertTrue(runCatching { read(zip(version = 4)) }.isFailure)
        assertTrue(runCatching { read(zip(name = "chat_sessions/../private.json")) }.isFailure)
        assertFalse(DeepSeekArchive.sessionName("chat_sessions/a\\b.json"))
    }
    @Test fun twoMegabytesStayIntact() {
        val long = "🙂".repeat(524288)
        val result = read(zip(session.replace("新分支", long))).conversations.single()
        assertEquals(long, (result.currentMessages.last().parts.last() as UIMessagePart.Text).text)
    }

    @Test fun nonAsciiSessionFileAndHashAreNotMimeOrFilePaths() {
        assertEquals(2, read(zip(name = "chat_sessions/邮件#一.json")).messageCount)
    }
}
