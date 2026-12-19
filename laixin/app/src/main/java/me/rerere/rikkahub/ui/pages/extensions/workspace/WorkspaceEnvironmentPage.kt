/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.ui.pages.extensions.workspace

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Edit02
import me.rerere.hugeicons.stroke.Folder01
import me.rerere.hugeicons.stroke.MoreVertical
import me.rerere.hugeicons.stroke.Refresh
import me.rerere.hugeicons.stroke.Settings03
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.WorkspaceEnvironmentVariable
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.FormItem
import me.rerere.rikkahub.ui.components.ui.RikkaConfirmDialog
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.plus
import me.rerere.workspace.WorkspaceShellStatus
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf
import org.koin.compose.koinInject

@Composable
fun WorkspaceEnvironmentPage() {
    val nav = LocalNavController.current
    val environmentVm: WorkspaceEnvironmentVM = koinViewModel()
    val environment by environmentVm.state.collectAsState()
    val workspaceVm = koinViewModel<WorkspaceVM>()
    val workspaces by workspaceVm.workspaces.collectAsState()
    val settingsStore: SettingsStore = koinInject()
    val settings by settingsStore.settingsFlow.collectAsState()

    var showCreate by rememberSaveable { mutableStateOf(false) }
    var showVariableEditor by remember { mutableStateOf(false) }
    var editingVariable by remember { mutableStateOf<WorkspaceEnvironmentVariable?>(null) }
    var variableOldName by remember { mutableStateOf<String?>(null) }
    var variableName by remember { mutableStateOf("") }
    var variableValue by remember { mutableStateOf("") }
    var variableNote by remember { mutableStateOf("") }
    var revealValues by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(workspaces, settings.workspaceEnvironmentSettings.selectedWorkspaceId) {
        val selectedId = settings.workspaceEnvironmentSettings.selectedWorkspaceId
        val selected = workspaces.firstOrNull { it.id == selectedId } ?: workspaces.firstOrNull()
        environmentVm.refreshWorkspace(selected?.id)
    }

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(R.string.setting_page_workspace_title)) },
                navigationIcon = { BackButton() },
                colors = CustomColors.topBarColors,
            )
        },
        containerColor = CustomColors.topBarColors.containerColor,
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = padding + PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Card(colors = CustomColors.cardColorsOnSurfaceContainer) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(stringResource(R.string.workspace_environment_title), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.workspace_environment_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (workspaces.isEmpty()) {
                            TextButton(onClick = { showCreate = true }) { Text(stringResource(R.string.workspace_page_create)) }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                var expanded by remember { mutableStateOf(false) }
                                Text(environment.workspaceName ?: stringResource(R.string.workspace_page_title), modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                                TextButton(onClick = { expanded = true }) { Text(stringResource(R.string.workspace_environment_switch)) }
                                androidx.compose.material3.DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                                    workspaces.forEach { workspace ->
                                        DropdownMenuItem(text = { Text(workspace.name) }, onClick = { expanded = false; environmentVm.selectWorkspace(workspace.id) })
                                    }
                                }
                            }
                            Text(
                                text = stringResource(workspaceStatusLabel(environment.shellStatus)),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            if (workspaces.isNotEmpty()) {
                item {
                    Card(colors = CustomColors.cardColorsOnSurfaceContainer) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(stringResource(R.string.workspace_environment_linux), style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(R.string.workspace_environment_linux_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            when (environment.shellStatus) {
                                WorkspaceShellStatus.READY -> {
                                    Text(stringResource(R.string.workspace_status_ready), color = MaterialTheme.colorScheme.primary)
                                    TextButton(onClick = { nav.navigate(me.rerere.rikkahub.Screen.WorkspaceDetail(environment.workspaceId!!)) }) {
                                        Text(stringResource(R.string.workspace_environment_manage_rootfs))
                                    }
                                }
                                WorkspaceShellStatus.INSTALLING -> {
                                    LinearProgressIndicator(Modifier.fillMaxWidth())
                                    TextButton(onClick = { nav.navigate(me.rerere.rikkahub.Screen.WorkspaceDetail(environment.workspaceId!!)) }) { Text(stringResource(R.string.workspace_environment_view_install)) }
                                }
                                else -> TextButton(onClick = { nav.navigate(me.rerere.rikkahub.Screen.WorkspaceDetail(environment.workspaceId!!)) }) {
                                    Text(stringResource(R.string.workspace_detail_install_rootfs))
                                }
                            }
                            TextButton(onClick = { nav.navigate(me.rerere.rikkahub.Screen.Workspaces) }) { Text(stringResource(R.string.workspace_environment_manage_workspaces)) }
                        }
                    }
                }

                item {
                    Card(colors = CustomColors.cardColorsOnSurfaceContainer) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.workspace_environment_dependencies), modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                                IconButton(onClick = { environmentVm.refreshDependencies() }, enabled = !environment.checking && environment.installingId == null && environment.shellStatus == WorkspaceShellStatus.READY) {
                                    Icon(HugeIcons.Refresh, contentDescription = stringResource(R.string.workspace_environment_refresh))
                                }
                            }
                            Text(stringResource(R.string.workspace_environment_dependencies_intro), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            environmentVm.dependencies.forEachIndexed { index, dependency ->
                                if (index > 0) HorizontalDivider()
                                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(dependency.title, style = MaterialTheme.typography.titleSmall)
                                        Text(dependency.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        val installed = environment.dependencyStatuses[dependency.id]
                                        Text(
                                            text = when {
                                                environment.installingId == dependency.id -> stringResource(R.string.workspace_environment_installing)
                                                environment.checking -> stringResource(R.string.workspace_environment_checking)
                                                installed == true -> stringResource(R.string.workspace_environment_installed)
                                                installed == false -> stringResource(R.string.workspace_environment_not_installed)
                                                else -> stringResource(R.string.workspace_environment_status_unknown)
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (installed == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    if (environment.installingId == dependency.id) {
                                        TextButton(onClick = { environmentVm.cancel() }) { Text(stringResource(R.string.cancel)) }
                                    } else if (environment.dependencyStatuses[dependency.id] != true) {
                                        TextButton(
                                            enabled = environment.shellStatus == WorkspaceShellStatus.READY && environment.installingId == null,
                                            onClick = { environmentVm.installDependency(dependency.id) },
                                        ) { Text(stringResource(R.string.workspace_environment_install)) }
                                    }
                                }
                            }
                            if (environment.detectingMirrors || environment.installingId != null || environment.checking) LinearProgressIndicator(Modifier.fillMaxWidth())
                            if (environment.progress.isNotBlank()) Text(environment.progress, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            environment.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                            Text(stringResource(R.string.workspace_environment_package_safety), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }

                item {
                    Card(colors = CustomColors.cardColorsOnSurfaceContainer) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(stringResource(R.string.workspace_environment_sources), style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(R.string.workspace_environment_sources_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            MirrorChoiceRow(stringResource(R.string.workspace_environment_apt), settings.workspaceEnvironmentSettings.aptMirrorId, environmentVm, "apt")
                            MirrorChoiceRow(stringResource(R.string.workspace_environment_apk), settings.workspaceEnvironmentSettings.apkMirrorId, environmentVm, "apk")
                            MirrorChoiceRow(stringResource(R.string.workspace_environment_pip), settings.workspaceEnvironmentSettings.pipMirrorId, environmentVm, "pip")
                            MirrorChoiceRow(stringResource(R.string.workspace_environment_npm), settings.workspaceEnvironmentSettings.npmMirrorId, environmentVm, "npm")
                        }
                    }
                }

                item {
                    Card(colors = CustomColors.cardColorsOnSurfaceContainer) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.workspace_environment_variables), modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                                TextButton(onClick = { revealValues = !revealValues }) { Text(if (revealValues) stringResource(R.string.workspace_environment_hide) else stringResource(R.string.workspace_environment_reveal)) }
                            }
                            Text(stringResource(R.string.workspace_environment_variables_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.workspace_environment_redact), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                Switch(checked = settings.workspaceEnvironmentSettings.redactEnvironmentValues, onCheckedChange = environmentVm::setRedactEnvironmentValues)
                            }
                            settings.workspaceEnvironmentSettings.environmentVariables.forEach { variable ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                                        Text(variable.name, style = MaterialTheme.typography.titleSmall)
                                        Text(if (revealValues) variable.value else "••••••••", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        if (variable.note.isNotBlank()) Text(variable.note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    IconButton(onClick = {
                                        editingVariable = variable
                                        variableOldName = variable.name
                                        variableName = variable.name
                                        variableValue = variable.value
                                        variableNote = variable.note
                                        showVariableEditor = true
                                    }) { Icon(HugeIcons.Edit02, contentDescription = stringResource(R.string.workspace_environment_edit)) }
                                    IconButton(onClick = { environmentVm.deleteVariable(variable.name) }) { Icon(HugeIcons.Delete01, contentDescription = stringResource(R.string.delete), tint = MaterialTheme.colorScheme.error) }
                                }
                                HorizontalDivider()
                            }
                            TextButton(onClick = {
                                editingVariable = null
                                variableOldName = null
                                variableName = ""
                                variableValue = ""
                                variableNote = ""
                                showVariableEditor = true
                            }) { Icon(HugeIcons.Add01, null); Text(stringResource(R.string.workspace_environment_add_variable)) }
                        }
                    }
                }
            }

            item {
                Card(colors = CustomColors.cardColorsOnSurfaceContainer) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.workspace_environment_security_title), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.workspace_environment_security_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = { nav.navigate(me.rerere.rikkahub.Screen.SettingSecurity) }) { Text(stringResource(R.string.workspace_environment_security_settings)) }
                    }
                }
            }
        }
    }

    if (showCreate) {
        CreateWorkspaceDialog(
            onDismiss = { showCreate = false },
            onConfirm = { name -> workspaceVm.createWorkspace(name) { result -> showCreate = false; result.onSuccess { environmentVm.selectWorkspace(it.id) } } },
        )
    }

    if (showVariableEditor) {
        AlertDialog(
            onDismissRequest = { showVariableEditor = false },
            title = { Text(if (editingVariable == null) stringResource(R.string.workspace_environment_add_variable) else stringResource(R.string.workspace_environment_edit_variable)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(value = variableName, onValueChange = { variableName = it }, label = { Text(stringResource(R.string.workspace_environment_variable_name)) }, singleLine = true)
                    OutlinedTextField(value = variableValue, onValueChange = { variableValue = it }, label = { Text(stringResource(R.string.workspace_environment_variable_value)) }, singleLine = true)
                    OutlinedTextField(value = variableNote, onValueChange = { variableNote = it }, label = { Text(stringResource(R.string.workspace_environment_variable_note)) }, singleLine = true)
                }
            },
            confirmButton = { TextButton(onClick = {
                runCatching { environmentVm.saveVariable(WorkspaceEnvironmentVariable(variableName, variableValue, variableNote), variableOldName) }
                    .onSuccess { showVariableEditor = false }
                    .onFailure { /* Invalid input remains in the editor for correction. */ }
            }) { Text(stringResource(R.string.workspace_environment_save_button)) } },
            dismissButton = { TextButton(onClick = { showVariableEditor = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun MirrorChoiceRow(label: String, current: String, vm: WorkspaceEnvironmentVM, category: String) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val sources = when (category) {
                "npm" -> listOf("official", "npmmirror")
                "apk" -> listOf("official", "tuna", "ustc", "aliyun", "huawei", "tencent")
                else -> listOf("official", "tuna", "ustc", "aliyun", "huawei", "tencent")
            }
            sources.forEach { source ->
                FilterChip(selected = current == source, onClick = { vm.setMirror(category, source) }, label = { Text(source) })
            }
        }
    }
}

@Composable
private fun CreateWorkspaceDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.workspace_page_add_title)) },
        text = { OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(stringResource(R.string.workspace_page_name_label)) }, singleLine = true) },
        confirmButton = { TextButton(onClick = { onConfirm(name) }, enabled = name.isNotBlank()) { Text(stringResource(R.string.workspace_page_create)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
