package me.rerere.rikkahub.data.sync.importer

import java.io.File
import java.nio.ByteBuffer
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.uuid.Uuid
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ChatArchiveSourceTest {
    @get:Rule val temp = TemporaryFolder()
    private val assistant = Uuid.random()
    private fun header(version: Int, comment: String = ""): File {
        val f = temp.newFile()
        ZipOutputStream(f.outputStream()).use { zip ->
            zip.setComment(comment)
            zip.putNextEntry(ZipEntry("rikka_hub.db"))
            val header = ByteBuffer.allocate(512).put("SQLite format 3\u0000".toByteArray())
            header.putInt(60, version)
            zip.write(header.array())
        }
        return f
    }

    @Test fun onlyNewerForeignSchemasRedirect() {
        assertTrue(ChatArchiveSource.newerForeignStore(header(35)))
        assertFalse(ChatArchiveSource.newerForeignStore(header(23)))
        assertFalse(ChatArchiveSource.newerForeignStore(header(29)))
        assertFalse(ChatArchiveSource.newerForeignStore(header(35, "Inkwell/1 own")))
    }

    @Test fun cleanupOnCancelledStream() {
        val work = temp.newFolder()
        val result = runCatching {
            ChatArchiveSource.readStream(ByteArray(32).inputStream(), OtherAppBackupType.RIKKAHUB,
                assistant, work, 128) { throw java.util.concurrent.CancellationException() }
        }
        assertTrue(result.exceptionOrNull() is java.util.concurrent.CancellationException)
        assertTrue(work.listFiles()!!.isEmpty())
    }

    @Test fun privateCopyRespectsFreeSpace() {
        val dir = temp.newFolder()
        assertTrue(runCatching {
            ChatArchiveSource.readStream(ByteArray(42).inputStream(), OtherAppBackupType.RIKKAHUB,
                assistant, dir, 41) {}
        }.isFailure)
        assertTrue(dir.listFiles()!!.isEmpty())
    }

    @Test fun partialDuplicatesAreNotReintroducedAfterPreview() {
        val chats = List(2) { me.rerere.rikkahub.data.model.Conversation(assistantId = assistant, messageNodes = emptyList()) }
        val source = OtherAppChatPayload(OtherAppBackupType.RIKKAHUB, chats)
        val plan = source.newOnly(setOf(chats.first().id.toString()))
        assertEquals(1, plan.skippedExistingConversations)
        assertEquals(chats.last(), plan.conversations.single())
        assertEquals(plan, plan.newOnly(emptySet()))
        assertEquals(2, source.conversations.size)
    }
}
