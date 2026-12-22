package me.rerere.rikkahub.data.sync.importer

import java.io.File
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackupFileInspectorTest {
    @get:Rule val folder = TemporaryFolder()
    private val settings = "settings.json" to """{
        "assistants":[], "providers":[],
        "assistantId":"ba631d17-151d-466a-b94d-154736da9d6e",
        "chatModelId":"b7055fb4-39f9-4042-a88a-0d80ed76cf08"
    }""".trimIndent()
    private val database = "rikka_hub.db" to "SQLite format 3\u0000".padEnd(512, '\u0000')

    private fun archive(vararg items: Pair<String, String>): File {
        val file = folder.newFile()
        ZipOutputStream(file.outputStream()).use { output ->
            items.forEach { (name, value) ->
                output.putNextEntry(ZipEntry(name))
                output.write(value.toByteArray())
                output.closeEntry()
            }
        }
        return file
    }

    @Test fun countsLocalExportEntriesWithoutChangingTheFile() {
        val items = arrayOf(
            settings, database, "rikka_hub-wal" to "log", "rikka_hub-shm" to "shm",
            "upload/" to "", "upload/来信.png" to "picture", "skills/demo/SKILL.md" to "skill",
            "Orangechat/plugins/demo/main.js" to "plugin",
            "plugin_settings.json" to """{"enabled":{},"configs":{},"folders":[],"assignments":{}}""",
        )
        val original = archive(*items)
        val bytes = original.readBytes()
        val result = BackupFileInspector.inspect(
            original, "旧手机.zip",
            validatePluginSettings = { it.contains("assignments") && it.contains("enabled") },
        )
        assertEquals("旧手机.zip", result.fileName)
        assertEquals(items.size, result.entryCount)
        assertEquals(items.sumOf { it.second.toByteArray().size.toLong() }, result.totalBytes)
        assertTrue(result.canRestoreNative && result.hasSettings && result.hasDatabase)
        assertTrue(result.hasWal && result.hasShm && result.hasPluginSettings)
        assertEquals(1, result.uploadCount)
        assertEquals(1, result.skillCount)
        assertEquals(1, result.pluginCount)
        assertArrayEquals(bytes, original.readBytes())
        assertEquals(1, folder.root.listFiles()!!.size)
    }

    @Test fun settingsOnlyDoesNotPromiseChats() {
        val result = BackupFileInspector.inspect(archive(settings))
        assertTrue(result.canRestoreNative)
        assertFalse(result.hasDatabase)
        assertEquals(0, result.uploadCount)
    }

    @Test fun unknownArchiveCannotRestore() {
        assertFalse(BackupFileInspector.inspect(archive("chat-sessions-list" to "{}")).canRestoreNative)
        assertFalse(BackupFileInspector.inspect(archive(database)).canRestoreNative)
        assertFalse(BackupFileInspector.inspect(archive()).canRestoreNative)
    }

    @Test fun ignoresMisleadingFileNamesAndInvalidSettings() {
        for (bad in listOf("{}", "{", "[]", """{"providers":[],"assistants":[]}""",
            settings.second.replace("\"assistants\":[]", "\"assistants\":{}"),
            settings.second.replace("\"providers\":[]", "\"providers\":[false]"))) {
            val result = BackupFileInspector.inspect(archive("settings.json" to bad), "laixin_backup_20261222.zip")
            assertEquals(BackupIssue.SETTINGS, result.issue)
            assertFalse(result.canRestoreNative)
        }
    }

    @Test fun settingsValidatorCanRefusePreview() {
        val file = archive(settings)
        val result = BackupFileInspector.inspect(file, validateSettings = { raw ->
            assertEquals(settings.second, raw)
            false
        })
        assertEquals(BackupIssue.SETTINGS, result.issue)
        assertFalse(result.canRestoreNative)
        val failure = BackupFileInspector.inspect(file, validateSettings = { throw IllegalArgumentException() })
        assertFalse(failure.canRestoreNative)
    }

    @Test fun invalidPluginSettingsBlockRestoring() {
        for (json in listOf("[]", "{", "{\"enabled\":123}")) {
            val file = archive(settings, "plugin_settings.json" to json)
            val result = BackupFileInspector.inspect(file, validatePluginSettings = { false })
            assertEquals(BackupIssue.PLUGIN_SETTINGS, result.issue)
            assertFalse(result.canRestoreNative)
        }
    }

    @Test fun settingsAndPluginValidatorsReceiveOnlyTheirOwnData() {
        val json = """{"enabled":{},"configs":{},"folders":[],"assignments":{}}"""
        val file = archive(settings, "plugin_settings.json" to json)
        val checked = mutableListOf<String>()
        val result = BackupFileInspector.inspect(
            file,
            validateSettings = { checked.add(it); it == settings.second },
            validatePluginSettings = { checked.add(it); it == json },
        )
        assertEquals(listOf(settings.second, json), checked)
        assertTrue(result.canRestoreNative)
    }

    @Test fun inconsistentArchiveChecksumStopsPreview() {
        val file = archive(settings)
        val bytes = file.readBytes()
        // 单条目测试归档：仅将目录里的校验值改错一个字节，不修改设置内容。
        val directory = (0..bytes.size - 4).first { i ->
            bytes[i].toInt() == 0x50 && bytes[i + 1].toInt() == 0x4b &&
                bytes[i + 2].toInt() == 1 && bytes[i + 3].toInt() == 2
        }
        bytes[directory + 16] = (bytes[directory + 16].toInt() xor 1).toByte()
        file.writeBytes(bytes)
        assertTrue(runCatching { BackupFileInspector.inspect(file) }.isFailure)
    }

    @Test fun databaseMustHaveAValidHeaderAndCannotBeOnlyASidecar() {
        for (item in listOf("rikka_hub.db" to "bad", "rikka_hub.db" to "x".repeat(512),
            "rikka_hub-wal" to "", "rikka_hub-shm" to "")) {
            val result = BackupFileInspector.inspect(archive(settings, item))
            assertEquals(BackupIssue.DATABASE, result.issue)
            assertFalse(result.canRestoreNative)
        }
    }

    @Test fun refusesInvalidPathsWithoutExtractingFiles() {
        for (name in listOf("../other", "/absolute", "upload/../x", "upload/./x", "upload//x",
            "upload/\\x", "C:/upload/x", "skills/a/../b", "Orangechat/plugins/../b")) {
            val result = BackupFileInspector.inspect(archive(settings, name to "ignored"))
            assertEquals(name, BackupIssue.PATH, result.issue)
            assertFalse(result.canRestoreNative)
        }
    }

    @Test fun duplicateFilesAreRejected() {
        val file = archive(settings, "upload/a" to "one", "upload/b" to "two")
        val data = file.readBytes().toString(Charsets.ISO_8859_1)
        file.writeBytes(data.replace("upload/b", "upload/a").toByteArray(Charsets.ISO_8859_1))
        assertFalse(BackupFileInspector.inspect(file).canRestoreNative)
    }

    @Test fun unexpectedPluginDirectoryCannotBeReportedAsRestorable() {
        val result = BackupFileInspector.inspect(archive(settings, "plugins/demo/main.js" to ""))
        assertEquals(BackupIssue.UNSUPPORTED, result.issue)
        assertFalse(result.canRestoreNative)
    }

    @Test fun tooLargeSettingsNeverReachDecoder() {
        val file = archive("settings.json" to " ".repeat(8 * 1024 * 1024 + 1))
        val result = BackupFileInspector.inspect(file, validateSettings = { error("不应进入解码") })
        assertFalse(result.canRestoreNative)
    }

    @Test fun invalidArchiveFailsBeforeRestoring() {
        val file = folder.newFile().apply { writeText("不是压缩包") }
        assertTrue(runCatching { BackupFileInspector.inspect(file) }.isFailure)
    }

    @Test(expected = CancellationException::class)
    fun cancellationIsNotSwallowed() {
        BackupFileInspector.inspect(archive(settings), checkActive = { throw CancellationException() })
    }
}
