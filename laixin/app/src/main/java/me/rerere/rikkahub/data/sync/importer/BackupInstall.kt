package me.rerere.rikkahub.data.sync.importer

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE

/**
 * Prepare private files on the same volume. Never replace a live Room or DataStore file.
 * The manifest is built before confirming. On cold start only renames are needed. If the
 * process was interrupted between renames, reverse the recorded moves before opening Room.
 */
internal class BackupInstall(private val root: File, private val data: File) {
    private val pending = File(root, "pending")
    private val sidecars = listOf("databases/rikka_hub-wal", "databases/rikka_hub-shm", "databases/rikka_hub-journal")
    private val database = "databases/rikka_hub"
    private val settings = "files/datastore/settings.preferences_pb"
    private val pluginSettings = "files/datastore/plugin_settings.preferences_pb"

    enum class Result { NONE, APPLIED, REVERTED }

    fun createDraft(): File {
        check(!pending.exists())
        check(root.mkdirs() || root.isDirectory)
        return Files.createTempDirectory(root.toPath(), "draft-").toFile()
    }

    private fun move(from: File, to: File) {
        check(from.isFile && !to.exists())
        val parent = checkNotNull(to.parentFile)
        check(parent.mkdirs() || parent.isDirectory)
        Files.move(from.toPath(), to.toPath(), ATOMIC_MOVE)
    }

    private fun target(path: String): File {
        require(path == database || path in sidecars || path == settings || path == pluginSettings ||
            path.startsWith("files/upload/") || path.startsWith("files/skills/"))
        require(path.none { it.isISOControl() || it == '\\' } &&
            path.split('/').none { it.isBlank() || it == "." || it == ".." })
        val dest = File(data.canonicalFile, path)
        require(dest.canonicalFile == dest)
        return dest
    }

    fun seal(draft: File, paths: List<String>) {
        require(settings in paths && paths.size == paths.distinct().size)
        for (path in paths) {
            require(path !in sidecars && File(draft, "new/$path").isFile)
            val dest = target(path)
            require(!dest.exists() || dest.isFile)
        }
        val plan = if (database in paths) sidecars + paths else paths
        File(draft, "plan").outputStream().use {
            it.write(plan.joinToString("\n").toByteArray())
            it.fd.sync()
        }
    }

    fun confirm(draft: File) {
        require(draft.parentFile == root && draft.name.startsWith("draft-") && File(draft, "plan").isFile)
        check(!pending.exists())
        Files.move(draft.toPath(), pending.toPath(), ATOMIC_MOVE)
    }

    // Call before any services, preferences or databases are started.
    fun applyPending(): Result {
        if (!pending.isDirectory) return Result.NONE
        val plan = File(pending, "plan").readLines()
        val added = File(pending, "additions")
        val started = File(pending, "started")
        val finished = File(pending, "finished")
        if (finished.exists()) return Result.APPLIED
        if (!started.exists()) {
            try {
                val newPaths = plan.filter { it !in sidecars && !target(it).exists() }
                added.writeText(newPaths.joinToString("\n"))
                check(started.createNewFile())
                for (path in plan) {
                    val dest = target(path)
                    if (path !in sidecars) check(File(pending, "new/$path").isFile)
                    if (dest.exists()) move(dest, File(pending, "old/$path"))
                    if (path !in sidecars) move(File(pending, "new/$path"), dest)
                }
                check(finished.createNewFile())
                return Result.APPLIED
            } catch (_: Exception) {
                // Revert in reverse order, including the old WAL and journal.
            }
        }
        if (!started.isFile) return Result.REVERTED
        val additions = added.readLines().toSet()
        for (path in plan.asReversed()) {
            val old = File(pending, "old/$path")
            val next = File(pending, "new/$path")
            val dest = target(path)
            if (path !in sidecars && !next.exists() && dest.isFile && (old.exists() || path in additions)) {
                move(dest, next)
            }
            if (old.isFile) move(old, dest)
        }
        return Result.REVERTED
    }

    fun onStart(clean: (File) -> Unit): Result {
        if (!root.isDirectory) return Result.NONE
        val result = applyPending()
        if (pending.exists()) {
            val done = File(root, "done-${System.nanoTime()}")
            Files.move(pending.toPath(), done.toPath(), ATOMIC_MOVE)
        }
        root.listFiles()?.filter { it.name.startsWith("draft-") || it.name.startsWith("done-") }?.forEach(clean)
        return result
    }
}
