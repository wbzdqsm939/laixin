package me.rerere.rikkahub.data.sync.importer

import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile
import kotlin.uuid.Uuid

internal object ChatArchiveSource {
    // Keep in sync with AppDatabase.version; do not run the Room downgrade path on a foreign store.
    const val LOCAL_SCHEMA = 29

    fun newerForeignStore(file: File): Boolean = ZipFile(file).use { zip ->
        if (zip.comment.orEmpty().startsWith("Inkwell/")) return false
        val entry = zip.getEntry("rikka_hub.db") ?: return false
        if (entry.size < 512) return false
        val header = ByteArray(64)
        DataInputStream(zip.getInputStream(entry)).use { it.readFully(header) }
        header.copyOf(16).contentEquals("SQLite format 3\u0000".toByteArray()) &&
            ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN).getInt(60) > LOCAL_SCHEMA
    }

    fun prepareStream(
        input: InputStream, type: OtherAppBackupType, assistant: Uuid, dir: File,
        existing: Set<String>, checkActive: () -> Unit,
    ): ChatImportPlan {
        val free = dir.usableSpace
        val budget = if (free <= 0) BackupFileInspector.MAX_BYTES else free - CACHE_RESERVE
        return withCopy(input, dir, budget, checkActive) { file ->
            OtherAppChatImporter.prepare(file, type, assistant, dir, existing, checkActive)
        }
    }

    /** File providers may return a pipe, a slice or a stream with no stat size. Keep the bounded
     * copy inside private cache only for the duration of the read. Never keep it until confirmation. */
    fun readStream(
        input: InputStream, type: OtherAppBackupType, assistant: Uuid, dir: File,
        limit: Long, checkActive: () -> Unit,
    ): OtherAppChatPayload = withCopy(input, dir, limit, checkActive) { file ->
        OtherAppChatImporter.read(file, type, assistant, dir)
    }

    private fun <T> withCopy(
        input: InputStream, dir: File, limit: Long, checkActive: () -> Unit, parse: (File) -> T,
    ): T {
        val file = File.createTempFile("stream-", ".zip", dir)
        try {
            file.outputStream().use { output ->
                val buffer = ByteArray(65536)
                var copied = 0L
                while (true) {
                    checkActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    copied += count
                    checkImport(count > 0, ChatImportIssue.COPY)
                    checkImport(copied <= BackupFileInspector.MAX_BYTES, ChatImportIssue.ARCHIVE_SIZE)
                    checkImport(copied <= limit, ChatImportIssue.SPACE)
                    output.write(buffer, 0, count)
                }
            }
            checkActive()
            return parse(file)
        } finally {
            file.delete()
        }
    }
}
