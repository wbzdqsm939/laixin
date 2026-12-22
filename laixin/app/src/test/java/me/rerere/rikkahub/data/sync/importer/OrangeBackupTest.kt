package me.rerere.rikkahub.data.sync.importer

import java.io.File
import java.time.LocalDateTime
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.rikkahub.data.sync.BackupNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OrangeBackupTest {
    @get:Rule val temp = TemporaryFolder()
    private val old = "me.rerere.orangechat"
    private val target = "test.inkwell.independent"
    private val dir = "/data/user/12/$target/files"
    private val links = BackupFileLinks(dir, target, setOf("upload/头像.png", "upload/hello +.pdf", "skills/a/doc.txt"))
    private val database = "databases/rikka_hub"
    private val settings = "files/datastore/settings.preferences_pb"
    private val upload = "files/upload/头像.png"
    private val data get() = File(temp.root, "data")
    private val root get() = File(temp.root, "private")
    private val install get() = BackupInstall(root, data)

    @Test fun namesAndRemoteDiscovery() {
        val name = BackupNames.newName(LocalDateTime.of(2026, 12, 22, 1, 2, 3))
        assertEquals("Inkwell_backup_20261222_010203.zip", name)
        for (valid in listOf(name, "backup_a.zip", "rikkahub_backup_1.zip", "laixin_backup_2.zip", "OrangeChat_backup_a.ZIP")) {
            assertTrue(BackupNames.isBackup(valid))
        }
        for (invalid in listOf("backup_../file.zip", "backup_a\\b.zip", "other.zip", "backup_a.zip.new", "backup_.zip")) {
            assertFalse(BackupNames.isBackup(invalid))
        }
    }

    @Test fun acceptsRenamedOldZipWithWalShmPluginsAndThreeUploads() {
        val zip = temp.newFile("changed.zip")
        val config = """{"assistants":[],"providers":[],"assistantId":"x","chatModelId":"y"}"""
        val files = mapOf(
            "settings.json" to config, "rikka_hub.db" to "SQLite format 3\u0000".padEnd(512, '\u0000'),
            "rikka_hub-wal" to "log", "rikka_hub-shm" to "index", "plugin_settings.json" to "{}",
            "upload/a" to "one", "upload/b" to "two", "upload/c" to "three",
        )
        ZipOutputStream(zip.outputStream()).use { out ->
            files.forEach { (name, body) ->
                out.putNextEntry(ZipEntry(name))
                out.write(body.toByteArray())
                out.closeEntry()
            }
        }
        val info = BackupFileInspector.inspect(zip)
        assertTrue(info.canRestoreNative && info.hasWal && info.hasShm && info.hasDatabase && info.hasPluginSettings)
        assertEquals(3, info.uploadCount)
        assertEquals(8, info.entryCount)
    }

    @Test fun avatarAndAttachmentFollowNewAppAndAndroidUser() {
        val before = "file:///data/user/0/$old/files/upload/%E5%A4%B4%E5%83%8F.png"
        val after = "file://$dir/upload/%E5%A4%B4%E5%83%8F.png"
        val raw = """{"userAvatar":{"url":"$before"},"assistants":[{"avatar":{"url":"$before"}}]}"""
        val result = Json.parseToJsonElement(links.json(raw)).jsonObject
        assertEquals(after, result.getValue("userAvatar").jsonObject.getValue("url").jsonPrimitive.content)
        val assistant = result.getValue("assistants").jsonArray.first().jsonObject
        assertEquals(after, assistant.getValue("avatar").jsonObject.getValue("url").jsonPrimitive.content)
        assertEquals("file://$dir/upload/hello%20+.pdf", links.rewrite("file:///data/data/$old/files/upload/hello%20+.pdf"))
        assertEquals("$dir/skills/a/doc.txt", links.rewrite("/data/user/22/$old/files/skills/a/doc.txt"))
        assertEquals(0, links.missing)
    }

    @Test fun onlyMediaLocationsInBranchAndFavoritesChange() {
        val url = "file:///data/user/10/$old/files/upload/头像.png"
        val raw = """[{"parts":[{"type":"text","text":"$url"},{"type":"image","url":"$url"}]}]"""
        val result = Json.parseToJsonElement(links.json(raw)).jsonArray.first().jsonObject.getValue("parts").jsonArray
        assertEquals(url, result[0].jsonObject.getValue("text").jsonPrimitive.content)
        assertEquals("file://$dir/upload/头像.png", result[1].jsonObject.getValue("url").jsonPrimitive.content)
        assertEquals("[\"file://$dir/upload/头像.png\"]", links.json("[\"$url\"]", pathArray = true))
        val prompt = """{ "systemPrompt":"$url", "text":"$url" }"""
        assertEquals(prompt, links.json(prompt))
    }

    @Test fun doesNotInventMissingFilesOrTouchOtherApps() {
        val untracked = "/data/data/$old/files/upload/none.png"
        assertEquals(untracked, links.rewrite(untracked))
        assertEquals(1, links.missing)
        for (unchanged in listOf("https://test.local/$old", "content://another.app/upload/头像.png",
            "/data/data/$old/files/datastore/settings.preferences_pb", "/data/user/0/app.other/files/upload/头像.png")) {
            assertEquals(unchanged, links.rewrite(unchanged))
        }
        assertEquals(1, links.missing)
        val uri = "content://$old.fileprovider/upload/upload/头像.png"
        assertEquals(uri.replace(old, target), links.rewrite(uri))
    }

    private fun write(root: File, path: String, value: String) = File(root, path).apply {
        parentFile!!.mkdirs()
        writeText(value)
    }

    private fun draft(vararg paths: String): File {
        val stage = install.createDraft()
        paths.forEach { write(stage, "new/$it", "imported") }
        install.seal(stage, paths.toList())
        return stage
    }

    private fun restart() = install.onStart { it.deleteRecursively() }

    @Test fun cancelledDraftNeverChangesAnyData() {
        val live = write(data, settings, "original")
        val draft = draft(settings, database, upload)
        assertEquals(BackupInstall.Result.NONE, restart())
        assertFalse(draft.exists())
        assertEquals("original", live.readText())
        assertFalse(File(data, database).exists())
        assertFalse(File(data, upload).exists())
    }

    @Test fun confirmDefersUntilRestartAndDoesNotReuseOldJournal() {
        val live = write(data, database, "original")
        val sidecars = listOf("-wal", "-shm", "-journal").map { write(data, database + it, "old") }
        val unrelated = write(data, "files/upload/other", "unchanged")
        install.confirm(draft(settings, database, upload))
        assertEquals("original", live.readText())
        assertEquals(BackupInstall.Result.APPLIED, restart())
        assertEquals("imported", live.readText())
        assertTrue(sidecars.none { it.exists() })
        assertEquals("imported", File(data, upload).readText())
        assertEquals("unchanged", unrelated.readText())
        assertEquals(BackupInstall.Result.NONE, restart())
    }

    @Test fun settingsOnlyKeepsCurrentDatabaseAndWal() {
        val live = write(data, database, "original")
        val wal = write(data, "$database-wal", "original-wal")
        install.confirm(draft(settings))
        assertEquals(BackupInstall.Result.APPLIED, restart())
        assertEquals("original", live.readText())
        assertEquals("original-wal", wal.readText())
    }

    @Test fun failedInstallRestoresOldDataAndRemovesNewFiles() {
        val live = write(data, database, "original")
        val wal = write(data, "$database-wal", "original-wal")
        val prefs = write(data, settings, "original-prefs")
        install.confirm(draft(database, upload, settings))
        assertTrue(File(root, "pending/new/$settings").delete())
        assertEquals(BackupInstall.Result.REVERTED, restart())
        assertEquals("original", live.readText())
        assertEquals("original-wal", wal.readText())
        assertEquals("original-prefs", prefs.readText())
        assertFalse(File(data, upload).exists())
    }

    @Test fun interruptedInstallRevertsBeforeNextOpen() {
        install.confirm(draft(settings, database, upload))
        val pending = File(root, "pending")
        write(pending, "started", "")
        write(pending, "additions", upload)
        write(pending, "old/$settings", "previous")
        val db = write(data, database, "unchanged")
        for (name in listOf(settings, upload)) {
            val dest = File(data, name)
            dest.parentFile!!.mkdirs()
            assertTrue(File(pending, "new/$name").renameTo(dest))
        }
        assertEquals(BackupInstall.Result.REVERTED, restart())
        assertEquals("previous", File(data, settings).readText())
        assertEquals("unchanged", db.readText())
        assertFalse(File(data, upload).exists())
    }

    @Test fun cannotInstallOutsideTheAllowlistOrStageASecondImport() {
        for (name in listOf("files/other", "files/upload/../db", "databases/rikka_hub-wal")) {
            assertTrue(runCatching { draft(settings, name) }.isFailure)
        }
        install.confirm(draft(settings))
        assertTrue(runCatching { install.createDraft() }.isFailure)
    }
}
