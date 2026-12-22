/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.ui.pages.backup.tabs

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.dokar.sonner.ToastType
import java.io.File
import java.io.FileInputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.File01
import me.rerere.hugeicons.stroke.FileImport
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.WebDavConfig
import me.rerere.rikkahub.data.datastore.migration.SettingsJsonMigrator
import me.rerere.rikkahub.data.sync.importer.BackupFileInspector
import me.rerere.rikkahub.data.sync.importer.BackupInspection
import me.rerere.rikkahub.data.sync.importer.BackupIssue
import me.rerere.rikkahub.plugin.repository.PluginSettingsExport
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.StickyHeader
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.pages.backup.BackupVM
import me.rerere.rikkahub.utils.JsonInstant

private data class PendingBackup(
    val file: File,
    val inspection: BackupInspection,
    val items: Set<WebDavConfig.BackupItem>,
)

private fun Context.backupName(uri: Uri): String {
    val column = OpenableColumns.DISPLAY_NAME
    val name = runCatching {
        contentResolver.query(uri, arrayOf(column), null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(column)
            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
        }
    }.getOrNull()
    return name?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "—"
}

private suspend fun Context.copyForImport(uri: Uri, file: File, local: Boolean) {
    val free = cacheDir.usableSpace
    val budget = if (free > 0L) free - 32L * 1024 * 1024 else Long.MAX_VALUE
    val limit = if (local) minOf(budget, BackupFileInspector.MAX_BYTES) else budget
    val job = currentCoroutineContext()
    checkNotNull(contentResolver.openInputStream(uri)).use { input ->
        file.outputStream().use { output ->
            val buffer = ByteArray(64 * 1024)
            var bytes = 0L
            while (true) {
                job.ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                bytes += n
                require(bytes <= limit)
                output.write(buffer, 0, n)
            }
        }
    }
}

private fun formatBackupSize(bytes: Long): String {
    return when {
        bytes >= 1024L * 1024L -> String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1024.0 / 1024.0)
        bytes >= 1024L -> String.format(java.util.Locale.ROOT, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}

@Composable
fun ImportExportTab(
    vm: BackupVM,
    onShowRestartDialog: () -> Unit
) {
    val toaster = LocalToaster.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var isExporting by remember { mutableStateOf(false) }
    var isRestoring by remember { mutableStateOf(false) }

    // 导入类型：local 为本地备份，chatbox 为 Chatbox 导入，cherry 为 Cherry Studio 导入
    var importType by rememberSaveable { mutableStateOf("local") }
    var pending by remember { mutableStateOf<PendingBackup?>(null) }
    var previewing by remember { mutableStateOf(false) }
    val busy = isExporting || isRestoring || pending != null

    fun discardPreview() {
        pending?.file?.delete()
        pending = null
    }

    DisposableEffect(Unit) {
        onDispose { discardPreview() }
    }

    fun restored() {
        toaster.show(context.getString(R.string.backup_page_restore_success), type = ToastType.Success)
        onShowRestartDialog()
    }

    fun failed(preview: Boolean) {
        val message = if (preview) {
            context.getString(R.string.backup_page_inspect_failed)
        } else {
            context.getString(R.string.backup_page_restore_failed, context.getString(R.string.backup_page_unknown_error))
        }
        toaster.show(message, type = ToastType.Error)
    }

    fun confirmRestore() {
        val selected = pending ?: return
        if (!selected.inspection.canRestoreNative || isRestoring || isExporting) return
        if (selected.items != vm.settings.value.webDavConfig.items.toSet() || !selected.file.isFile) {
            discardPreview()
            failed(true)
            return
        }
        pending = null
        isRestoring = true
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                vm.restoreFromLocalFile(selected.file)
                restored()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed(false)
            } finally {
                selected.file.delete()
                isRestoring = false
            }
        }
    }

    // 创建文件保存的launcher
    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        uri?.let { targetUri ->
            scope.launch {
                isExporting = true
                runCatching {
                    // 导出文件
                    val exportFile = vm.exportToFile()

                    // 复制到用户选择的位置
                    context.contentResolver.openOutputStream(targetUri)?.use { outputStream ->
                        FileInputStream(exportFile).use { inputStream ->
                            inputStream.copyTo(outputStream)
                        }
                    }

                    // 清理临时文件
                    exportFile.delete()

                    toaster.show(
                        context.getString(R.string.backup_page_backup_success),
                        type = ToastType.Success
                    )
                }.onFailure { e ->
                    e.printStackTrace()
                    toaster.show(
                        context.getString(R.string.backup_page_restore_failed, e.message ?: ""),
                        type = ToastType.Error
                    )
                }
                isExporting = false
            }
        }
    }

    val openDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val type = importType
        if (uri != null && !busy) {
            scope.launch {
                val local = type == "local"
                isRestoring = true
                previewing = local
                var temporary: File? = null
                try {
                    val inspection = withContext(Dispatchers.IO) {
                        val suffix = if (type == "chatbox") ".json" else ".zip"
                        val file = File.createTempFile("backup_import_", suffix, context.cacheDir)
                        temporary = file
                        context.copyForImport(uri, file, local)
                        if (!local) return@withContext null
                        val job = currentCoroutineContext()
                        BackupFileInspector.inspect(
                            file = file,
                            displayName = context.backupName(uri),
                            checkActive = { job.ensureActive() },
                            validateSettings = { raw ->
                                // 复用原恢复器的解码方式，只在内存检查，不写入设置或数据库。
                                JsonInstant.decodeFromString<Settings>(SettingsJsonMigrator.migrate(raw))
                                true
                            },
                            validatePluginSettings = { raw ->
                                JsonInstant.decodeFromString<PluginSettingsExport>(raw)
                                true
                            },
                        )
                    }
                    val file = checkNotNull(temporary)
                    if (local) {
                        pending = PendingBackup(file, checkNotNull(inspection), vm.settings.value.webDavConfig.items.toSet())
                        temporary = null // 所有权转到预览，关闭或确认后删除。
                    } else {
                        when (type) {
                            "chatbox" -> vm.restoreFromChatBox(file)
                            "cherry" -> vm.restoreFromCherryStudio(file)
                            else -> error("未知导入类型")
                        }
                        restored()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failed(local)
                } finally {
                    temporary?.delete()
                    previewing = false
                    isRestoring = false
                }
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding = PaddingValues(16.dp)
    ) {
        stickyHeader {
            StickyHeader {
                Text(stringResource(R.string.backup_page_local_backup_export))
            }
        }

        item {
            CardGroup {
                item(
                    onClick = if (!busy) {
                        {
                            val timestamp = LocalDateTime.now()
                                .format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
                            createDocumentLauncher.launch("laixin_backup_$timestamp.zip")
                        }
                    } else null,
                    headlineContent = { Text(stringResource(R.string.backup_page_local_backup_export)) },
                    supportingContent = {
                        Text(
                            if (isExporting) {
                                stringResource(R.string.backup_page_exporting)
                            } else {
                                stringResource(R.string.backup_page_export_desc)
                            }
                        )
                    },
                    leadingContent = {
                        if (isExporting) {
                            CircularWavyProgressIndicator(modifier = Modifier.size(24.dp))
                        } else {
                            Icon(HugeIcons.File01, null)
                        }
                    },
                )

                item(
                    onClick = if (!busy) {
                        {
                            importType = "local"
                            openDocumentLauncher.launch(arrayOf("application/zip"))
                        }
                    } else null,
                    headlineContent = { Text(stringResource(R.string.backup_page_local_backup_import)) },
                    supportingContent = {
                        Text(
                            if (previewing) {
                                stringResource(R.string.backup_page_inspecting)
                            } else if (isRestoring && importType == "local") {
                                stringResource(R.string.backup_page_importing)
                            } else {
                                stringResource(R.string.backup_page_import_desc)
                            }
                        )
                    },
                    leadingContent = {
                        if (isRestoring && importType == "local") {
                            CircularWavyProgressIndicator(modifier = Modifier.size(24.dp))
                        } else {
                            Icon(HugeIcons.FileImport, null)
                        }
                    },
                )
            }
        }

        stickyHeader {
            StickyHeader {
                Text(stringResource(R.string.backup_page_import_from_other_app))
            }
        }

        item {
            CardGroup {
                item(
                    onClick = if (!busy) {
                        {
                            importType = "chatbox"
                            openDocumentLauncher.launch(arrayOf("application/json"))
                        }
                    } else null,
                    headlineContent = { Text(stringResource(R.string.backup_page_import_from_chatbox)) },
                    supportingContent = { Text(stringResource(R.string.backup_page_import_chatbox_desc)) },
                    leadingContent = {
                        if (isRestoring && importType == "chatbox") {
                            CircularWavyProgressIndicator(modifier = Modifier.size(24.dp))
                        } else {
                            Icon(HugeIcons.FileImport, null)
                        }
                    },
                )

                item(
                    onClick = if (!busy) {
                        {
                            importType = "cherry"
                            openDocumentLauncher.launch(arrayOf("application/zip"))
                        }
                    } else null,
                    headlineContent = { Text(stringResource(R.string.backup_page_import_from_cherry_studio)) },
                    supportingContent = { Text(stringResource(R.string.backup_page_import_cherry_studio_desc)) },
                    leadingContent = {
                        if (isRestoring && importType == "cherry") {
                            CircularWavyProgressIndicator(modifier = Modifier.size(24.dp))
                        } else {
                            Icon(HugeIcons.FileImport, null)
                        }
                    },
                )
            }
        }
    }

    pending?.let { selected ->
        val inspection = selected.inspection
        val sourceLabel = if (inspection.canRestoreNative) {
            stringResource(R.string.backup_page_inspect_source_native)
        } else {
            stringResource(R.string.backup_page_inspect_source_unknown)
        }
        val components = mutableListOf<String>()
        if (inspection.hasSettings) components += stringResource(R.string.backup_page_inspect_component_settings)
        if (inspection.hasDatabase) components += stringResource(R.string.backup_page_inspect_component_database)
        if (inspection.hasWal) components += stringResource(R.string.backup_page_inspect_component_wal)
        if (inspection.hasShm) components += stringResource(R.string.backup_page_inspect_component_shm)
        if (inspection.uploadCount > 0) {
            components += stringResource(R.string.backup_page_inspect_component_uploads, inspection.uploadCount)
        }
        if (inspection.skillCount > 0) {
            components += stringResource(R.string.backup_page_inspect_component_skills, inspection.skillCount)
        }
        if (inspection.pluginCount > 0) {
            components += stringResource(R.string.backup_page_inspect_component_plugins, inspection.pluginCount)
        }
        if (inspection.hasPluginSettings) components += stringResource(R.string.backup_page_inspect_plugin_settings)
        if (components.isEmpty()) {
            components += stringResource(R.string.backup_page_inspect_component_none)
        }

        AlertDialog(
            onDismissRequest = { discardPreview() },
            title = { Text(stringResource(R.string.backup_page_inspect_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        stringResource(
                            R.string.backup_page_inspect_summary,
                            inspection.fileName,
                            sourceLabel,
                            inspection.entryCount,
                            formatBackupSize(inspection.totalBytes),
                            components.joinToString("、"),
                        )
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    val issue = inspection.issue
                    if (issue != null) {
                        Text(stringResource(when (issue) {
                            BackupIssue.PATH -> R.string.backup_page_inspect_bad_path
                            BackupIssue.SETTINGS -> R.string.backup_page_inspect_bad_settings
                            BackupIssue.PLUGIN_SETTINGS -> R.string.backup_page_inspect_bad_plugin_settings
                            BackupIssue.DATABASE -> R.string.backup_page_inspect_bad_database
                            BackupIssue.UNSUPPORTED -> R.string.backup_page_inspect_unsupported
                        }))
                    } else {
                        val targets = mutableListOf(stringResource(R.string.backup_page_inspect_component_settings))
                        if (!inspection.hasDatabase) {
                            Text(stringResource(R.string.backup_page_inspect_no_chats))
                        } else if (WebDavConfig.BackupItem.DATABASE in selected.items) {
                            targets += stringResource(R.string.backup_page_inspect_component_database)
                        } else {
                            Text(stringResource(R.string.backup_page_inspect_skip_chats))
                        }
                        if (inspection.hasPluginSettings) {
                            targets += stringResource(R.string.backup_page_inspect_plugin_settings)
                        }
                        if (inspection.uploadCount + inspection.skillCount + inspection.pluginCount > 0) {
                            if (WebDavConfig.BackupItem.FILES in selected.items) {
                                targets += stringResource(R.string.backup_page_inspect_files)
                            } else {
                                Text(stringResource(R.string.backup_page_inspect_skip_files))
                            }
                        }
                        Text(stringResource(R.string.backup_page_inspect_overwrite, targets.joinToString("、")))
                    }
                }
            },
            confirmButton = {
                if (inspection.canRestoreNative) {
                    Button(onClick = { confirmRestore() }) {
                        Text(stringResource(R.string.backup_page_inspect_continue))
                    }
                } else {
                    TextButton(onClick = { discardPreview() }) {
                        Text(stringResource(R.string.backup_page_inspect_close))
                    }
                }
            },
            dismissButton = if (inspection.canRestoreNative) {
                {
                    TextButton(onClick = { discardPreview() }) {
                        Text(stringResource(R.string.backup_page_inspect_cancel))
                    }
                }
            } else {
                null
            },
        )
    }
}
