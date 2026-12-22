package me.rerere.rikkahub.data.sync.importer

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import me.rerere.rikkahub.data.sync.BackupNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class IndependentBackupTest {
    @get:Rule val folder = TemporaryFolder()
    private val current = "io.github.wbzdqsm939.inkwell"
    private val legacy = "me.rerere.orangechat"
    private val name = "Inkwell_backup_20261222_191300.zip"

    private fun archive(source: String?, vararg files: String): File {
        val file = folder.newFile()
        val settings = """{"assistants":[],"providers":[],"assistantId":"a","chatModelId":"b"}"""
        ZipOutputStream(file.outputStream()).use { zip ->
            if (source != null) zip.setComment(BackupNames.archiveComment(source))
            zip.putNextEntry(ZipEntry("settings.json"))
            zip.write(settings.toByteArray())
            zip.closeEntry()
            for (path in files) {
                zip.putNextEntry(ZipEntry(path))
                if (!path.endsWith('/')) zip.write(1)
                zip.closeEntry()
            }
        }
        return file
    }

    @Test fun identicalNamesStillRouteOldExportsThroughMigration() {
        val old = BackupFileInspector.inspect(archive(null, "upload/avatar.png"), name)
        val new = BackupFileInspector.inspect(archive(current, "upload/avatar.png"), name)
        assertTrue(old.canRestoreNative && new.canRestoreNative)
        assertTrue(old.requiresMigration(current))
        assertFalse(new.requiresMigration(current))
    }

    @Test fun routingDoesNotDependOnRenamingOrBrand() {
        val old = archive(legacy)
        val new = archive(current)
        for (label in listOf(name, "rikkahub_backup_1.zip", "renamed.zip")) {
            assertTrue(BackupFileInspector.inspect(old, label).requiresMigration(current))
            assertFalse(BackupFileInspector.inspect(new, label).requiresMigration(current))
        }
    }

    @Test fun independentAndLegacyPluginsCannotBeConfused() {
        assertEquals("Inkwell/plugins", BackupNames.PLUGIN_DIR)
        val native = BackupFileInspector.inspect(
            archive(current, "Inkwell/", "Inkwell/plugins/", "Inkwell/plugins/demo/main.js")
        )
        assertTrue(native.canRestoreNative)
        assertEquals(1, native.pluginCount)
        assertFalse(native.requiresMigration(current))
        val old = BackupFileInspector.inspect(archive(current, "Orangechat/plugins/demo/main.js"))
        assertTrue(old.canRestoreNative && old.requiresMigration(current))
        val mixed = BackupFileInspector.inspect(
            archive(current, "Orangechat/plugins/demo/main.js", "Inkwell/plugins/demo/main.js")
        )
        assertEquals(BackupIssue.UNSUPPORTED, mixed.issue)
        assertFalse(mixed.canRestoreNative)
    }

    @Test fun commentCannotAuthorizeInvalidContents() {
        for (path in listOf("Inkwell/plugins/../file", "Orangechat/plugins/../file", "other/app.dat")) {
            val result = BackupFileInspector.inspect(archive(current, path), name)
            assertFalse(result.canRestoreNative)
        }
    }

    @Test fun newInstallResolvesOnlyArchivedAttachmentsAndPreservesText() {
        val dir = "/data/user/11/$current/files"
        val oldFile = "file:///data/user/0/$legacy/files/upload/photo.jpg"
        val oldProvider = "content://$legacy.fileprovider/upload/upload/photo.jpg"
        val links = BackupFileLinks(dir, current, setOf("upload/photo.jpg"))
        val raw = """{"text":"$oldFile","avatar":{"url":"$oldFile"},"uri":"$oldProvider"}"""
        val expected = """{"text":"$oldFile","avatar":{"url":"file://$dir/upload/photo.jpg"},"uri":"content://$current.fileprovider/upload/upload/photo.jpg"}"""
        assertEquals(expected, links.json(raw))
        assertEquals(expected, links.json(expected))
        val missing = oldFile.replace("photo.jpg", "missing.png")
        assertEquals(missing, links.rewrite(missing))
        assertEquals(1, links.missing)
    }
}
