package me.rerere.rikkahub.data.sync.importer

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import me.rerere.rikkahub.utils.JsonInstant
import kotlinx.serialization.json.jsonObject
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

    @Test fun kelivoSnapshotManifestAcceptsCurrentV3AndLegacyV2() {
        val v3 = JsonInstant.parseToJsonElement(
            """{"format":"kelivo-backup","formatVersion":3,"payloadKind":"sqlite","includeChats":true,"database":{"entry":"database/kelivo.db","schemaVersion":9}}""",
        ).jsonObject
        OtherAppChatImporter.validateKelivoSnapshotManifest(v3)
        OtherAppChatImporter.validateKelivoSnapshotManifest(JsonInstant.parseToJsonElement(
            """{"format":"kelivo-backup","formatVersion":2,"payloadKind":"sqlite","includeChats":true}""",
        ).jsonObject)
        assertTrue(runCatching { OtherAppChatImporter.validateKelivoSnapshotManifest(v3.toMutableMap().let {
            kotlinx.serialization.json.JsonObject(it + ("includeChats" to kotlinx.serialization.json.JsonPrimitive(false)))
        }) }.isFailure)
        assertTrue(runCatching { OtherAppChatImporter.validateKelivoSnapshotManifest(
            JsonInstant.parseToJsonElement("""{"format":"kelivo-backup","formatVersion":4,"payloadKind":"sqlite"}""").jsonObject,
        ) }.isFailure)
    }

    @Test fun sqliteTextIsReadInBoundedUnicodeCodepointChunks() {
        val text = "呀🙂中".repeat(90_000)
        val points = text.codePoints().toArray()
        var requests = 0
        val decoded = readSqliteTextInChunks(points.size.toLong(), 2048) { offset, size ->
            requests++
            val start = (offset - 1).toInt()
            String(points, start, minOf(size, points.size - start))
        }
        assertEquals(text, decoded)
        assertTrue(requests > 100)
        assertTrue(runCatching { readSqliteTextInChunks(2) { _, _ -> "one" } }.isFailure)
    }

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
        assertTrue(work.listFiles()!!.isEmpty())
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
    @Test fun failedReadCleansStagingWithoutTouchingExistingFiles() {
        val work = temp.newFolder()
        File(work, "keep").writeText("safe")
        val result = runCatching { OtherAppChatImporter.read(archive("database/kelivo.db", "bad"), OtherAppBackupType.KELIVO, assistant, work) }
        assertTrue(result.isFailure)
        assertEquals(listOf("keep"), work.listFiles()!!.map { it.name })
    }

    // Reproduce the ZIP64 end records used by Kelivo without bundling a private snapshot.
    private fun zip64(directoryDisk: Int = 0, totalDisks: Int = 1): File {
        val file = archive()
        val bytes = file.readBytes()
        val offset = bytes.size - 22
        val old = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val end = java.nio.ByteBuffer.allocate(98).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        end.putInt(0x06064b50).putLong(44L).putShort(45).putShort(45).putInt(0).putInt(directoryDisk)
        end.putLong(2L).putLong(2L).putLong(old.getInt(offset + 12).toLong()).putLong(old.getInt(offset + 16).toLong())
        end.putInt(0x07064b50).putInt(0).putLong(offset.toLong()).putInt(totalDisks)
        end.putInt(0x06054b50).putShort(0).putShort(-1).putShort(-1).putShort(-1).putInt(-1).putInt(-1).putShort(0)
        file.writeBytes(bytes.copyOf(offset) + end.array())
        return file
    }

    @Test fun zip64PlaceholderIsNotASplitArchive() {
        assertEquals(3, read(zip64()).messageCount)
    }

    @Test fun zip64MustBeSingleVolumeInBothRecords() {
        assertTrue(runCatching { read(zip64(directoryDisk = 1)) }.isFailure)
        assertTrue(runCatching { read(zip64(totalDisks = 2)) }.isFailure)
    }
}
