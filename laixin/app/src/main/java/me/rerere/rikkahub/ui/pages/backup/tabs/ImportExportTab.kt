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
import me.rerere.rikkahub.data.sync.importer.ChatArchiveSource
import me.rerere.rikkahub.data.sync.importer.OtherAppBackupType
import me.rerere.rikkahub.data.sync.importer.OtherAppChatImporter
import me.rerere.rikkahub.data.sync.importer.ChatImportPlan
import me.rerere.rikkahub.data.sync.importer.ChatImportIssue
import me.rerere.rikkahub.data.sync.importer.checkImport
import me.rerere.rikkahub.data.sync.importer.importIssue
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
import me.rerere.rikkahub.data.sync.BackupNames
import me.rerere.rikkahub.data.sync.importer.OrangeDraft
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
    val orange: Boolean,
    val draft: OrangeDraft?,
)

private data class OtherAppPreview(
    val source: OtherAppBackupType,
    val plan: ChatImportPlan,
    val recipient: String,
    val redirected: Boolean,
    val fileName: String,
)

private fun otherAppType(value: String): OtherAppBackupType? = when (value) {
    "other:operit1" -> OtherAppBackupType.OPERIT1_ROOM
    "other:operit2" -> OtherAppBackupType.OPERIT2_SNAPSHOT
    "other:rikkahub" -> OtherAppBackupType.RIKKAHUB
    "other:kelivo" -> OtherAppBackupType.KELIVO
    "other:deepseek" -> OtherAppBackupType.DEEPSEEK
    else -> null
}

private fun otherAppLabel(type: OtherAppBackupType): Int = when (type) {
    OtherAppBackupType.OPERIT1_ROOM -> R.string.backup_page_import_operit1
    OtherAppBackupType.OPERIT2_SNAPSHOT -> R.string.backup_page_import_operit2
    OtherAppBackupType.RIKKAHUB -> R.string.backup_page_import_rikkahub
    OtherAppBackupType.KELIVO -> R.string.backup_page_import_kelivo
    OtherAppBackupType.DEEPSEEK -> R.string.backup_page_import_deepseek
}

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
                if (local) checkImport(bytes <= BackupFileInspector.MAX_BYTES, ChatImportIssue.ARCHIVE_SIZE)
                checkImport(bytes <= limit, ChatImportIssue.SPACE)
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

    // 文件选择器返回后保留用户选择的来源，不依赖文件名判断客户端。
    var importType by rememberSaveable { mutableStateOf("local") }
    var pending by remember { mutableStateOf<PendingBackup?>(null) }
    var otherPreview by remember { mutableStateOf<OtherAppPreview?>(null) }
    var previewing by remember { mutableStateOf(false) }
    var diagnosis by remember { mutableStateOf<String?>(null) }
    val busy = isExporting || isRestoring || pending != null || otherPreview != null || vm.orangeReady || diagnosis != null

    fun explain(issue: ChatImportIssue, type: OtherAppBackupType?, writing: Boolean = false) {
        diagnosis = issue.report(type, writing, android.os.Build.VERSION.SDK_INT)
    }

    fun discardPreview() {
        pending?.draft?.discard()
        pending?.file?.delete()
        pending = null
        otherPreview?.plan?.close()
        otherPreview = null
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

    fun confirmOtherAppImport() {
        val selected = otherPreview ?: return
        if (isRestoring || isExporting || selected.plan.pending.chats == 0) return
        otherPreview = null
        isRestoring = true
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val result = vm.importOtherAppChats(selected.plan)
                val name = context.getString(otherAppLabel(selected.source))
                toaster.show(
                    context.getString(
                        R.string.backup_page_other_app_import_done,
                        name,
                        result.chats,
                        result.messages,
                        selected.plan.total.chats - result.chats,
                    ),
                    type = ToastType.Success,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                explain(e.importIssue(ChatImportIssue.WRITE), selected.source, writing = true)
            } catch (_: OutOfMemoryError) {
                explain(ChatImportIssue.MEMORY, selected.source, writing = true)
            } finally {
                selected.plan.close()
                isRestoring = false
            }
        }
    }

    fun confirmRestore() {
        val selected = pending ?: return
        if (!selected.inspection.canRestoreNative || isRestoring || isExporting) return
        if (selected.orange) {
            val draft = selected.draft ?: return
            try {
                draft.confirm()
                vm.orangeReady = true
                pending = null
                selected.file.delete()
            } catch (_: Exception) {
                discardPreview()
                failed(false)
            }
            return
        }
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
                try {
                    withContext(Dispatchers.IO) {
                        val exportFile = vm.exportToFile()
                        try {
                            checkNotNull(context.contentResolver.openOutputStream(targetUri, "wt")).use { output ->
                                FileInputStream(exportFile).use { it.copyTo(output) }
                            }
                            vm.recordBackupTime()
                        } finally {
                            exportFile.delete()
                        }
                    }
                    toaster.show(context.getString(R.string.backup_page_backup_success), type = ToastType.Success)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    toaster.show(context.getString(R.string.backup_page_export_error), type = ToastType.Error)
                } finally {
                    isExporting = false
                }
            }
        }
    }

    suspend fun previewChats(uri: Uri, type: OtherAppBackupType, copy: File? = null): OtherAppPreview {
        val settings = vm.settings.value
        checkImport(!settings.init && settings.assistants.any { it.id == settings.assistantId }, ChatImportIssue.ASSISTANT)
        val recipient = settings.assistants.first { it.id == settings.assistantId }
        val directory = java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "other-").toFile()
        var owned: ChatImportPlan? = null
        try {
            val job = currentCoroutineContext()
            val existing = vm.existingChatIds()
            val plan = if (copy != null) {
                OtherAppChatImporter.prepare(copy, type, recipient.id, directory, existing) { job.ensureActive() }
                    .also { owned = it }
            } else {
                checkNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                    ChatArchiveSource.prepareStream(input, type, recipient.id, directory, existing) { job.ensureActive() }
                        .also { owned = it }
                }
            }
            job.ensureActive()
            return OtherAppPreview(
                type, plan, recipient.name.ifBlank { "当前助手" }, copy != null,
                context.backupName(uri).filterNot { it.isISOControl() }.take(160),
            ).also { owned = null }
        } finally {
            owned?.close()
            directory.deleteRecursively()
        }
    }

    val openDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val type = importType
        if (uri != null && !busy) {
            scope.launch {
                val local = type == "local" || type == "orange"
                val otherType = otherAppType(type)
                isRestoring = true
                previewing = local || otherType != null
                var temporary: File? = null
                // Own the descriptor outside withContext, including prompt cancellation on return.
                var prepared: OtherAppPreview? = null
                var detected = otherType
                var stage = ChatImportIssue.COPY
                var draft: OrangeDraft? = null
                try {
                    if (otherType != null) {
                        withContext(Dispatchers.IO) { prepared = previewChats(uri, otherType) }
                        otherPreview = checkNotNull(prepared)
                        prepared = null
                        return@launch
                    }
                    val inspection = withContext(Dispatchers.IO) {
                        val suffix = if (type == "chatbox") ".json" else ".zip"
                        val file = File.createTempFile("backup_import_", suffix, context.cacheDir)
                        temporary = file
                        context.copyForImport(uri, file, local)
                        if (!local) return@withContext null
                        val job = currentCoroutineContext()
                        stage = ChatImportIssue.ZIP
                        if (ChatArchiveSource.newerForeignStore(file)) {
                            // Never pass a newer unmarked store to the full Orange/Room restore path.
                            detected = OtherAppBackupType.RIKKAHUB
                            prepared = previewChats(uri, OtherAppBackupType.RIKKAHUB, file)
                            return@withContext null
                        }
                        stage = ChatImportIssue.DATABASE
                        val report = BackupFileInspector.inspect(
                            file = file,
                            displayName = context.backupName(uri),
                            checkActive = { job.ensureActive() },
                            validateSettings = { raw ->
                                // 复用原恢复器的解码方式，只在内存检查，不写入设置或数据库。
                                JsonInstant.decodeFromString<Settings>(SettingsJsonMigrator.migrate(raw))
                                    .searchServices.isNotEmpty()
                            },
                            validatePluginSettings = { raw ->
                                JsonInstant.decodeFromString<PluginSettingsExport>(raw)
                                true
                            },
                        )
                        val migrate = type == "orange" || report.requiresMigration(context.packageName)
                        if (migrate && report.canRestoreNative) {
                            draft = vm.prepareOrange(context.applicationContext, file, report)
                        }
                        report
                    }
                    if (prepared != null) {
                        otherPreview = prepared
                        prepared = null
                        return@launch
                    }
                    val file = checkNotNull(temporary)
                    if (local) {
                        val orange = type == "orange" || draft != null
                        val items = if (orange) WebDavConfig.BackupItem.entries.toSet()
                        else vm.settings.value.webDavConfig.items.toSet()
                        pending = PendingBackup(file, checkNotNull(inspection), items, orange, draft)
                        draft = null
                        if (orange) file.delete()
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
                } catch (e: Exception) {
                    when {
                        detected != null -> explain(e.importIssue(stage), detected)
                        type == "orange" && temporary != null ->
                            toaster.show(context.getString(R.string.backup_page_orange_db_error), type = ToastType.Error)
                        local -> explain(e.importIssue(stage), null)
                        else -> failed(false)
                    }
                } catch (e: OutOfMemoryError) {
                    if (!local && detected == null) throw e
                    explain(ChatImportIssue.MEMORY, detected)
                } finally {
                    prepared?.plan?.close()
                    draft?.discard()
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
                            createDocumentLauncher.launch(BackupNames.newName())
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
                            openDocumentLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
                        }
                    } else null,
                    headlineContent = { Text(stringResource(R.string.backup_page_local_backup_import)) },
                    supportingContent = {
                        Text(
                            if (previewing && importType == "local") {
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
                            importType = "orange"
                            openDocumentLauncher.launch(
                                arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")
                            )
                        }
                    } else null,
                    headlineContent = { Text(stringResource(R.string.backup_page_import_from_orange)) },
                    supportingContent = {
                        Text(stringResource(
                            if (previewing && importType == "orange") R.string.backup_page_inspecting
                            else R.string.backup_page_orange_desc
                        ))
                    },
                    leadingContent = {
                        if (isRestoring && importType == "orange") {
                            CircularWavyProgressIndicator(modifier = Modifier.size(24.dp))
                        } else {
                            Icon(HugeIcons.FileImport, null)
                        }
                    },
                )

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

                listOf(
                    "other:operit1" to R.string.backup_page_import_operit1,
                    "other:operit2" to R.string.backup_page_import_operit2,
                    "other:rikkahub" to R.string.backup_page_import_rikkahub,
                    "other:kelivo" to R.string.backup_page_import_kelivo,
                    "other:deepseek" to R.string.backup_page_import_deepseek,
                ).forEach { (source, title) ->
                    item(
                        onClick = if (!busy) {
                            {
                                importType = source
                                openDocumentLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
                            }
                        } else null,
                        headlineContent = { Text(stringResource(title)) },
                        supportingContent = {
                            Text(stringResource(
                                if (previewing && importType == source) R.string.backup_page_inspecting
                                else R.string.backup_page_other_app_import_desc
                            ))
                        },
                        leadingContent = {
                            if (isRestoring && importType == source) {
                                CircularWavyProgressIndicator(modifier = Modifier.size(24.dp))
                            } else {
                                Icon(HugeIcons.FileImport, null)
                            }
                        },
                    )
                }
            }
        }
    }

    diagnosis?.let { message ->
        AlertDialog(
            onDismissRequest = { diagnosis = null },
            title = { Text("备份导入未完成") },
            text = { Text(message, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = {
                TextButton(onClick = { diagnosis = null }) { Text(stringResource(R.string.backup_page_inspect_close)) }
            },
        )
    }

    otherPreview?.let { selected ->
        val payload = selected.plan
        val plan = payload.pending
        val existing = payload.total.chats - plan.chats
        AlertDialog(
            onDismissRequest = { discardPreview() },
            title = { Text(stringResource(otherAppLabel(selected.source))) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.backup_page_other_app_preview_summary, selected.fileName))
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(stringResource(R.string.backup_page_other_app_preview_counts, payload.total.chats, payload.total.nodes, payload.total.messages))
                    if (selected.redirected) {
                        Text("备份数据库版本高于来信，不能整库恢复。已切换到仅导入聊天的预览，尚未写入。")
                    }
                    Text("接收助手：${selected.recipient}")
                    Text("可新增 ${plan.chats} 个会话（${plan.messages} 条消息），已有 $existing 个会话。")
                    if (existing > 0) {
                        Text("已存在的会话按原会话标识跳过，不合并后续消息，也不会移动到其他助手。")
                    }
                    if (plan.chats == 0) {
                        Text(if (payload.total.chats == 0) "备份中没有会话。" else "没有可新增的会话，无需重复导入。")
                    }
                    if (selected.source == OtherAppBackupType.DEEPSEEK) {
                        Text("DeepSeek 第 3 版 · 只迁移当前分支，保留正文、思考和时间；附件及工具共 ${payload.placeholderParts} 个片段仅作文字占位。不导入账号、密钥或其它分支。")
                    }
                    payload.rikkaSchema?.let { version ->
                        Text("源数据库版本：$version。备份中的 ${payload.placeholderParts} 个媒体、工具或不支持的片段以文字占位，不迁移工具参数、结果、设置和密钥。")
                    }
                    payload.kelivoFormat?.let { format ->
                        Text("备份格式：第 $format 版。${payload.placeholderParts} 个片段以文字占位。")
                        Text(stringResource(R.string.backup_kelivo_snapshot_note))
                    }
                    if (selected.source == OtherAppBackupType.KELIVO && payload.kelivoFormat == null) {
                        Text("旧版聊天备份。历史工具调用仅以文字占位，不导入工具参数、结果或密钥配置。")
                    }
                    if (plan.alternatives > 0) {
                        Text(stringResource(R.string.backup_page_other_app_preview_alternatives, plan.alternatives))
                    }
                    if (payload.skippedMessages > 0) {
                        Text(stringResource(R.string.backup_page_other_app_preview_skipped, payload.skippedMessages))
                    }
                    Text(stringResource(R.string.backup_page_other_app_preview_warning))
                }
            },
            confirmButton = {
                if (plan.chats > 0) Button(onClick = { confirmOtherAppImport() }) {
                    Text(stringResource(R.string.backup_page_other_app_import_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { discardPreview() }) {
                    Text(stringResource(if (plan.chats == 0) R.string.backup_page_inspect_close
                        else R.string.backup_page_inspect_cancel))
                }
            },
        )
    }

    pending?.let { selected ->
        val inspection = selected.inspection
        val sourceLabel = if (selected.orange && inspection.canRestoreNative) {
            stringResource(R.string.backup_page_orange_format)
        } else if (inspection.canRestoreNative) {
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
            title = {
                Text(stringResource(if (selected.orange) R.string.backup_page_import_from_orange
                else R.string.backup_page_inspect_title))
            },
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
                        if (selected.orange) {
                            Text(stringResource(if (inspection.hasDatabase) R.string.backup_page_orange_warning
                            else R.string.backup_page_orange_settings_only))
                            if (inspection.pluginCount > 0 || inspection.hasPluginSettings) {
                                Text(stringResource(R.string.backup_page_orange_plugins))
                            }
                            Text(stringResource(R.string.backup_page_orange_protection))
                            val missing = selected.draft?.missing ?: 0
                            if (missing > 0) Text(stringResource(R.string.backup_page_orange_missing, missing))
                            Spacer(modifier = Modifier.height(12.dp))
                        }
                        if (!inspection.hasDatabase && !selected.orange) {
                            Text(stringResource(R.string.backup_page_inspect_no_chats))
                        } else if (inspection.hasDatabase && WebDavConfig.BackupItem.DATABASE in selected.items) {
                            targets += stringResource(R.string.backup_page_inspect_component_database)
                        } else if (inspection.hasDatabase) {
                            Text(stringResource(R.string.backup_page_inspect_skip_chats))
                        }
                        if (inspection.hasPluginSettings) {
                            targets += stringResource(R.string.backup_page_inspect_plugin_settings)
                        }
                        if (inspection.uploadCount + inspection.skillCount > 0 || (!selected.orange && inspection.pluginCount > 0)) {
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
                        Text(stringResource(if (selected.orange) R.string.backup_page_orange_confirm
                        else R.string.backup_page_inspect_continue))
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
