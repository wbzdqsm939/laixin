package me.rerere.rikkahub.data.sync.importer

import java.io.File
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.uuid.Uuid
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ChatImportPlanTest {
    @get:Rule val temp = TemporaryFolder()
    private val assistant = Uuid.random()
    private val kelivo = OtherAppBackupType.KELIVO
    private val legacy = """{
        "messages":[
            {"id":"a","groupId":"g","role":"assistant","version":2,"content":"一"},
            {"id":"b","groupId":"g","role":"assistant","version":7,"content":"不重复",
              "parts":[{"kind":"reasoning","payload":"想"},{"kind":"text","payload":"二"}]},
            {"id":"q","role":"user","content":"继续🙂"}],
        "toolEvents":{"a":[{"arguments":"private_marker","content":"private_marker"}]},
        "geminiThoughtSigs":{"a":"private_marker"},
        "conversations":[{"id":"c","messageIds":["a","q","b"],"versionSelections":{"g":0}},
                         {"id":"d","messageIds":[]}],"version":1} """

    private fun zip(name: String = "chats.json", raw: String = legacy): File = temp.newFile().also { file ->
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry(name))
            zip.write(raw.encodeToByteArray())
            zip.closeEntry()
        }
    }

    private fun plan(file: File, dir: File, known: Set<String> = emptySet()) = file.inputStream().use { input ->
        ChatArchiveSource.prepareStream(input, kelivo, assistant, dir, known) {}
    }

    @Test fun previewSurvivesDeletedSourceAndRechecksDuplicates() = runBlocking {
        val dir = temp.newFolder()
        val file = zip(raw = "\uFEFF$legacy")
        val ids = OtherAppChatImporter.read(file, kelivo, assistant, dir).conversations.map { it.id.toString() }
        plan(file, dir, setOf(ids.last())).use { plan ->
            assertEquals(ChatCounts(2, 2, 3), plan.total)
            assertEquals(ChatCounts(1, 2, 3), plan.pending)
            assertTrue(file.delete())
            assertTrue(dir.listFiles()!!.isEmpty())
            val headers = mutableListOf<String>()
            val inserted = plan.replay({ headers.add(it.id.toString()); false }) { _, _, _ -> fail() }
            assertEquals(listOf(ids.first()), headers)
            assertEquals(ChatCounts(0, 0, 0), inserted)
        }
    }

    @Test fun sparseVersionsUseLegacyOrdinalAndNeverRetainToolDetails() = runBlocking {
        val dir = temp.newFolder()
        plan(zip(), dir).use { plan ->
            val result = plan.replay({ it.assistantId == assistant }) { _, index, node ->
                assertFalse(node.toString().contains("private_marker"))
                if (index == 0) {
                    assertEquals(0, node.selectIndex)
                    assertEquals(2, node.messages.size)
                    val parts = node.messages.last().parts
                    assertEquals("想", (parts.first() as UIMessagePart.Reasoning).reasoning)
                    assertEquals("二", (parts.last() as UIMessagePart.Text).text)
                    assertEquals(2, parts.size)
                } else assertEquals("继续🙂", (node.currentMessage.parts.single() as UIMessagePart.Text).text)
            }
            assertEquals(plan.pending, result)
        }
    }

    @Test fun dismissIsFinalAndRequiresNoNamedTemporaryFiles() = runBlocking {
        val dir = temp.newFolder()
        val plan = plan(zip(), dir)
        plan.close()
        assertTrue(runCatching { plan.replay({ error("关闭后不能导入") }) { _, _, _ -> fail() } }.isFailure)
        assertTrue(dir.listFiles()!!.isEmpty())
    }

    @Test fun failureDuringReplayPropagatesToTransactionOwner() = runBlocking {
        val interrupted = IllegalStateException("故意中断")
        val dir = temp.newFolder()
        plan(zip(), dir).use { plan ->
            val failure = runCatching { plan.replay({ true }) { _, i, _ -> if (i == 1) throw interrupted } }
            assertSame(interrupted, failure.exceptionOrNull())
        }
        assertTrue(dir.listFiles()!!.isEmpty())
    }

    @Test fun sourceReadChecksCancellationAfterCopy() {
        val dir = temp.newFolder()
        var calls = 0
        val failure = runCatching {
            OtherAppChatImporter.prepare(zip(), kelivo, assistant, dir, emptySet()) {
                if (++calls == 5) throw CancellationException()
            }.close()
        }
        assertTrue(failure.exceptionOrNull() is CancellationException)
        assertTrue(dir.listFiles()!!.isEmpty())
    }

    @Test fun noChatsScopeTakesPrecedenceOverPresenceOfDatabase() {
        val manifest = """{"format":"kelivo-backup","formatVersion":3,"payloadKind":"sqlite",
            "includeChats":true,"scope":{"chats":false,"creations":true},
            "database":{"entry":"database/kelivo.db","schemaVersion":9}}"""
        val problem = runCatching {
            OtherAppChatImporter.validateKelivoSnapshotManifest(JsonInstant.parseToJsonElement(manifest).jsonObject)
        }.exceptionOrNull() as ChatImportFailure
        assertEquals(ChatImportIssue.NO_CHATS, problem.issue)
    }

    @Test fun versionAndMinimumReadableAreNotInterchangeable() {
        val manifest = """{"format":"kelivo-backup","formatVersion":3,"payloadKind":"sqlite","includeChats":true,
            "database":{"entry":"database/kelivo.db","schemaVersion":10,"minimumReadableSchemaVersion":2}}"""
        fun check(value: String) = OtherAppChatImporter.validateKelivoSnapshotManifest(JsonInstant.parseToJsonElement(value).jsonObject)
        check(manifest)
        assertTrue(runCatching { check(manifest.replace(":2}", ":10}")) }.isFailure)
        assertTrue(runCatching { check(manifest.replace("database/kelivo.db", "another.db")) }.isFailure)
        assertTrue(runCatching { check(manifest.replace("\"formatVersion\":3", "\"formatVersion\":4")) }.isFailure)
    }

    @Test fun privateFailuresGiveOnlySafeStageCodes() {
        val dir = temp.newFolder()
        val fail = listOf(
            temp.newFile().apply { writeText("KELIVENCprivate_marker") } to ChatImportIssue.ENCRYPTED,
            temp.newFile().apply { writeText("private_marker") } to ChatImportIssue.ZIP,
            zip("settings.json", "private_marker") to ChatImportIssue.MISSING,
            zip("manifest.json", "private_marker") to ChatImportIssue.MANIFEST,
            zip(raw = "{private_marker") to ChatImportIssue.CONTENT,
        )
        fail.forEach { (file, issue) ->
            val problem = runCatching { plan(file, dir).close() }.exceptionOrNull() as ChatImportFailure
            assertEquals(issue, problem.issue)
            val message = problem.issue.report(kelivo, false, 29)
            assertTrue(message.contains(issue.code) && message.contains("尚未写入"))
            assertFalse(message.contains("private_marker"))
            assertTrue(dir.listFiles()!!.isEmpty())
        }
    }

    @Test fun spaceAndTextBudgetsFailClosed() {
        assertTrue(runCatching { checkImportSpace(CACHE_RESERVE + 1, 2) }.isFailure)
        checkImportSpace(CACHE_RESERVE + 1, 1)
        assertTrue(runCatching { readSqliteTextInChunks(8) { _, _ -> "" } }.isFailure)
        assertTrue(runCatching { readSqliteTextInChunks(17 * MIB) { _, _ -> "" } }.isFailure)
    }

    @Test fun oldFormatSkipsDuplicatedAndMissingReferences() {
        val raw = legacy.replace("\"a\",\"q\",\"b\"", "\"a\",\"a\",\"missing\",\"q\",\"b\"")
        plan(zip(raw = raw), temp.newFolder()).use {
            assertEquals(2, it.skippedMessages)
            assertEquals(3, it.pending.messages)
        }
    }
}
