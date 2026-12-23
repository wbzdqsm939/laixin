package me.rerere.rikkahub.data.sync.importer

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.uuid.Uuid

class OtherAppChatImporterTest {
    @get:Rule val temp = TemporaryFolder()
    private val assistant = Uuid.parse("0950e2dc-9bd5-4801-afa3-aa887aa36b4e")
    private val fixture = """{"version":1,"conversations":[{"id":"chat","title":"样本","messageIds":["u","a0","a1"],"truncateIndex":0,"versionSelections":{"group":0}}],"messages":[{"id":"u","role":"user","content":"问题","groupId":"u","version":0},{"id":"a0","role":"assistant","content":"旧答案","groupId":"group","version":0},{"id":"a1","role":"assistant","content":"新答案","groupId":"group","version":1,"reasoningText":"思考","translation":"译文"}],"toolEvents":{"a1":[{"name":"sample","arguments":{},"content":"历史结果"}]}}"""

    private fun archive(name: String = "chats.json", body: String = fixture): File {
        val file = temp.newFile()
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry(name))
            zip.write(body.toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("workspace/ignored.txt"))
            zip.write("工作区文件".toByteArray())
            zip.closeEntry()
        }
        return file
    }

    private fun read(file: File) = OtherAppChatImporter.read(file, OtherAppBackupType.KELIVO, assistant, temp.newFolder())

    @Test fun kelivoPreservesBranchesSelectionAndCompleteHistory() {
        val payload = read(archive())
        assertEquals(1, payload.conversations.size)
        assertEquals(2, payload.nodeCount)
        assertEquals(3, payload.messageCount)
        assertEquals(1, payload.alternativeCount)
        assertEquals(0, payload.conversations.single().messageNodes.last().selectIndex)
        assertEquals("译文", payload.conversations.single().messageNodes.last().messages.last().translation)
    }

    @Test fun repeatedReadHasStableConversationNodeAndMessageIds() {
        val file = archive()
        val first = read(file).conversations.single()
        val second = read(file).conversations.single()
        assertEquals(first.id, second.id)
        assertEquals(first.messageNodes.map { it.id }, second.messageNodes.map { it.id })
        assertEquals(first.messageNodes.flatMap { it.messages }.map { it.id }, second.messageNodes.flatMap { it.messages }.map { it.id })
    }

    @Test fun archiveNamesAreNotExtractedIntoTheWorkspace() {
        val file = archive()
        val work = temp.newFolder()
        OtherAppChatImporter.read(file, OtherAppBackupType.KELIVO, assistant, work)
        assertEquals(listOf("kelivo_chats.json"), work.listFiles()!!.map { it.name })
    }

    @Test fun missingChatPayloadIsRejected() {
        assertTrue(runCatching { read(archive("settings.json")) }.isFailure)
    }

    @Test fun unknownRolesAreCountedInsteadOfInvented() {
        val payload = read(archive(body = fixture.replace("\"role\":\"user\"", "\"role\":\"unknown\"")))
        assertEquals(1, payload.skippedMessages)
        assertEquals(2, payload.messageCount)
    }

    @Test fun invalidJsonStopsBeforeImport() {
        assertTrue(runCatching { read(archive(body = "{")) }.isFailure)
    }
}
