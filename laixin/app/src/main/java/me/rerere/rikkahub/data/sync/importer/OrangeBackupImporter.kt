package me.rerere.rikkahub.data.sync.importer

import android.content.Context
import android.widget.Toast
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.sqlite.db.SupportSQLiteDatabase
import java.io.File
import java.util.zip.ZipFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.migration.SettingsJsonMigrator
import me.rerere.rikkahub.di.buildAppDatabase
import me.rerere.rikkahub.plugin.repository.PluginRepository
import me.rerere.rikkahub.plugin.repository.PluginSettingsExport
import me.rerere.rikkahub.utils.JsonInstant

private fun installer(context: Context) = BackupInstall(File(context.noBackupFilesDir, "import-orange"), context.dataDir)

private fun discardDirectory(dir: File) {
    Dispatchers.IO.dispatch(kotlin.coroutines.EmptyCoroutineContext) { dir.deleteRecursively() }
}

internal fun applyOrangeBackupOnStart(context: Context) {
    val message = when (installer(context).onStart(::discardDirectory)) {
        BackupInstall.Result.NONE -> return
        BackupInstall.Result.APPLIED -> R.string.backup_page_orange_done
        BackupInstall.Result.REVERTED -> R.string.backup_page_orange_failed
    }
    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
}

internal class OrangeDraft(private val install: BackupInstall, private val draft: File, val missing: Int) {
    fun confirm() = install.confirm(draft)
    fun discard() = discardDirectory(draft)
}

/** Write a distinct preferences file using the same key mapping as the regular app. */
internal suspend fun stagePreferences(
    file: File,
    original: DataStore<Preferences>,
    write: suspend (DataStore<Preferences>) -> Unit,
) {
    val job = SupervisorJob()
    try {
        val staged = PreferenceDataStoreFactory.create(scope = CoroutineScope(job + Dispatchers.IO)) { file }
        val current = original.data.first()
        staged.updateData { current }
        write(staged)
    } finally {
        withContext(NonCancellable) { job.cancelAndJoin() }
    }
    check(file.isFile && file.length() > 0)
}

internal class OrangeBackupImporter(
    private val context: Context,
    private val settings: SettingsStore,
    private val plugins: PluginRepository,
) {
    suspend fun prepare(file: File, report: BackupInspection): OrangeDraft {
        require(report.canRestoreNative)
        val install = installer(context)
        val draft = install.createDraft()
        try {
            val free = draft.usableSpace
            require(free == 0L || free > report.totalBytes + 32L * 1024 * 1024)
            val job = currentCoroutineContext()
            val files = File(draft, "new")
            val paths = mutableListOf<String>()
            val links: BackupFileLinks
            ZipFile(file).use { zip ->
                val entries = zip.entries().asSequence().filterNot { it.isDirectory }.toList()
                val names = entries.map { it.name }.toSet()
                links = BackupFileLinks(context.filesDir.absolutePath, context.packageName, names)
                for (entry in entries) {
                    job.ensureActive()
                    val path = when {
                        entry.name == "rikka_hub.db" -> "databases/rikka_hub"
                        entry.name == "rikka_hub-wal" -> "databases/rikka_hub-wal"
                        entry.name.startsWith("upload/") || entry.name.startsWith("skills/") -> "files/${entry.name}"
                        // Shared-memory indexes are regenerated. Never install foreign plugin code.
                        else -> continue
                    }
                    val dest = File(files, path)
                    require(dest.canonicalFile.toPath().startsWith(files.canonicalFile.toPath()))
                    dest.parentFile?.mkdirs()
                    require(dest.createNewFile())
                    zip.getInputStream(entry).use { input ->
                        dest.outputStream().use { output ->
                            val buffer = ByteArray(65536)
                            var size = 0L
                            while (true) {
                                job.ensureActive()
                                val n = input.read(buffer)
                                if (n < 0) break
                                size += n
                                require(size <= entry.size)
                                output.write(buffer, 0, n)
                            }
                            require(size == entry.size)
                        }
                    }
                    if (entry.name != "rikka_hub-wal") paths.add(path)
                }
                val current = settings.settingsFlow.value
                require(!current.init)
                val raw = zip.getInputStream(checkNotNull(zip.getEntry("settings.json"))).bufferedReader().use { it.readText() }
                val source = JsonInstant.decodeFromString<Settings>(links.json(SettingsJsonMigrator.migrate(raw)))
                val safe = source.copy(
                    disclaimerAccepted = current.disclaimerAccepted,
                    disclaimerAcceptedAt = current.disclaimerAcceptedAt,
                    webServerEnabled = false,
                    systemToolsSetting = current.systemToolsSetting,
                    autoApproveAllTools = current.autoApproveAllTools,
                    forceConfirmToolCalls = current.forceConfirmToolCalls,
                    workflowHeadlessBlockSensitive = current.workflowHeadlessBlockSensitive,
                    workspaceEnvironmentSettings = current.workspaceEnvironmentSettings,
                    proactiveMessageSetting = source.proactiveMessageSetting.copy(enabled = false),
                    wechatBotSetting = source.wechatBotSetting.copy(enabled = false),
                    qqBotSetting = source.qqBotSetting.copy(enabled = false),
                    // 旧客户端的授权回调绑定原包名，不能在独立版沿用旧注册和授权状态。
                    mcpServers = source.mcpServers.map { server ->
                        val options = server.commonOptions
                        server.clone(commonOptions = options.copy(
                            enable = false,
                            oauth = options.oauth?.let { me.rerere.rikkahub.data.ai.mcp.McpOAuthState(
                                enabled = it.enabled, scope = it.scope,
                            ) },
                        ))
                    },
                )
                val settingsPath = "files/datastore/settings.preferences_pb"
                settings.stageSettings(safe, File(files, settingsPath))
                paths.add(settingsPath)
                zip.getEntry("plugin_settings.json")?.let { entry ->
                    val pluginJson = zip.getInputStream(entry).bufferedReader().use { it.readText() }
                    val config = JsonInstant.decodeFromString<PluginSettingsExport>(pluginJson)
                    val path = "files/datastore/plugin_settings.preferences_pb"
                    plugins.stagePluginSettings(config, File(files, path))
                    paths.add(path)
                }
            }
            if (report.hasDatabase) {
                val db = File(files, "databases/rikka_hub")
                validateAndRelink(db, links) { job.ensureActive() }
            }
            job.ensureActive()
            install.seal(draft, paths)
            return OrangeDraft(install, draft, links.missing)
        } catch (error: Throwable) {
            discardDirectory(draft)
            throw error
        }
    }

    private fun validateAndRelink(file: File, links: BackupFileLinks, checkActive: () -> Unit) {
        // The Room builder runs the production migration chain on a private copy (including WAL).
        require(context.getDatabasePath(file.absolutePath).canonicalFile == file.canonicalFile)
        val room = buildAppDatabase(context, file.absolutePath, importing = true)
        try {
            val db = room.openHelper.writableDatabase
            require(File(checkNotNull(db.path)).canonicalFile == file.canonicalFile)
            db.query("PRAGMA quick_check(1)").use { require(it.moveToFirst() && it.getString(0) == "ok") }
            db.beginTransaction()
            try {
                db.execSQL("UPDATE workflows SET enabled = 0 WHERE enabled != 0")
                db.execSQL("UPDATE workspaces SET tool_approvals = '{}' WHERE tool_approvals != '{}'")
                rewriteColumn(db, "message_node", "messages", checkActive) { links.json(it) }
                rewriteColumn(db, "ConversationEntity", "nodes", checkActive) { links.json(it) }
                rewriteColumn(db, "GenMediaEntity", "path", checkActive) { links.rewrite(it) }
                rewriteColumn(db, "GenMediaEntity", "source_paths", checkActive) { links.json(it, pathArray = true) }
                for (name in listOf("snapshot_json", "ref_json", "meta_json")) {
                    rewriteColumn(db, "favorites", name, checkActive) { links.json(it) }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            db.query("PRAGMA wal_checkpoint(TRUNCATE)").use { require(it.moveToFirst() && it.getInt(0) == 0) }
        } finally {
            room.close()
        }
        require(file.isFile && File(file.path + "-wal").length() == 0L)
    }

    // All identifiers are constants above. Restrict reads to rows with a possible legacy URI.
    private fun rewriteColumn(
        db: SupportSQLiteDatabase,
        table: String,
        column: String,
        checkActive: () -> Unit,
        transform: (String) -> String,
    ) {
        var after = Long.MIN_VALUE
        while (true) {
            checkActive()
            val sql = "SELECT rowid, `$column` FROM `$table` WHERE rowid > ? AND " +
                "instr(`$column`, 'me.rerere.orangechat') > 0 ORDER BY rowid LIMIT 16"
            val changed = mutableListOf<Pair<Long, String>>()
            db.query(sql, arrayOf(after)).use { rows ->
                if (!rows.moveToFirst()) return
                do {
                    checkActive()
                    after = rows.getLong(0)
                    val before = rows.getString(1)
                    val next = transform(before)
                    if (next != before) changed += after to next
                } while (rows.moveToNext())
            }
            for ((row, next) in changed) {
                db.execSQL("UPDATE `$table` SET `$column` = ? WHERE rowid = ?", arrayOf<Any>(next, row))
            }
        }
    }
}
