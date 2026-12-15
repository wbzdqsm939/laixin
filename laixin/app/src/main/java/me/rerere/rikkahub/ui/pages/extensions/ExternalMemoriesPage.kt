/* 来信 · OrangeChat / RikkaHub · AGPL v3 */
package me.rerere.rikkahub.ui.pages.extensions

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.ai.mcp.*
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.ExternalMemory
import me.rerere.rikkahub.data.service.ObPolicy
import me.rerere.rikkahub.data.service.OmbreBrainService.Bucket
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.context.LocalNavController
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

@Composable
fun ExternalMemoriesPage(initialMemoryId: String? = null, assistantId: String? = null, vm: ExternalMemoriesVM = koinViewModel()) {
    val nav = LocalNavController.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val raw by vm.state.collectAsStateWithLifecycle()
    val manager = koinInject<McpManager>()
    val connections by manager.syncingStatus.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("ob_atlas", 0) }
    val motion = remember { prefs.getBoolean("motion", true) && android.animation.ValueAnimator.areAnimatorsEnabled() }
    var chosen by rememberSaveable(initialMemoryId) { mutableStateOf(initialMemoryId) }
    val assistant = settings.assistants.find { it.id.toString() == (assistantId ?: settings.assistantId.toString()) }
    val libraries = settings.externalMemories
    val current = libraries.find { it.id.toString() == chosen }
        ?: libraries.find { assistant != null && it.id in assistant.externalMemoryIds }
        ?: if (assistantId == null) libraries.firstOrNull() else null
    val state = raw.takeIf { it.target == current } ?: ObScreen()
    var editor by remember { mutableStateOf<ExternalMemory?>(null) }
    var action by remember(current) { mutableStateOf("") }
    var atlas by remember(current) { mutableStateOf(false) }
    var query by remember(current) { mutableStateOf("") }
    var pinned by remember(current) { mutableStateOf(false) }
    val graph = state.network
    val visible = remember(state.all, state.results, pinned) {
        (state.results ?: state.all).filter { !pinned || it.pinned }
    }
    DisposableEffect(current) { onDispose { vm.close() } }
    Scaffold(topBar = {
        TopAppBar(title = { Text("外置记忆") }, navigationIcon = { BackButton() }, actions = {
            TextButton({ editor = ExternalMemory() }, enabled = !settings.init) { Text("添加连接") }
        })
    }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(16.dp, 6.dp, 16.dp, 40.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (libraries.isNotEmpty()) item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    libraries.forEach { m ->
                        FilterChip(m == current, { if (current != m) { vm.close(); chosen = m.id.toString() } },
                            label = { Text(m.name.take(28)) })
                    }
                }
            }
            if (state.connected && state.all.isNotEmpty()) item {
                Surface(shape = RoundedCornerShape(20.dp), color = Color(0xFF0B0614), modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.clickable { atlas = true }.padding(horizontal = 16.dp, vertical = 15.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("记忆星河", color = Color.White, style = MaterialTheme.typography.titleMedium)
                            Text(
                                "${state.all.count { !it.locked }} 颗记忆 · 点开看每一颗的关联",
                                color = Color.White.copy(alpha = .62f), style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Text("进入", color = Color(0xFFD9C2FF), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            if (state.busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (state.notice.isNotBlank()) item { Text(state.notice, color = MaterialTheme.colorScheme.error) }
            if (current == null) item {
                Text(if (libraries.isEmpty()) "连接自己的 Ombre Brain" else "这个助手还没绑定记忆库", style = MaterialTheme.typography.titleLarge)
                Text("先添加你自己部署的 OB，或在上方选择已有连接。只有主动绑定的助手才能使用它。同一个 OB 实例可能共享全部记忆。")
                TextButton({ nav.navigate(Screen.SettingMcp) }) { Text("配置聊天用的 MCP 服务") }
            }
            if (current != null) {
                val m = current
                val server = settings.mcpServers.singleOrNull { it.id == m.mcpServerId }
                val bound = assistant != null && m.id in assistant.externalMemoryIds
                val search = server?.commonOptions?.tools?.find { it.name == "breath_search" && it.enable }
                val active = settings.assistants.filter { m.id in it.externalMemoryIds }
                val hint = when {
                    !m.enabled -> "已停用聊天访问"
                    server == null -> "仅浏览 · 编辑连接可关联 MCP"
                    !ObPolicy.matches(m.endpoint, server.serverUrl) -> "MCP 地址已变化，请重新核对连接"
                    !bound || assistant == null -> "当前助手未绑定此库"
                    server.id !in assistant.mcpServers -> "还需在助手的 MCP 页勾选同一服务"
                    !server.commonOptions.enable -> "MCP 服务未启用"
                    connections[server.id] != McpStatus.Connected -> "MCP 尚未连接，请检查授权和网络"
                    m.recallCount == 0 -> "已关闭每轮自动召回"
                    search == null -> "请启用 breath_search 并同步工具"
                    search.needsApproval -> "检索需逐次确认，已暂停自动召回"
                    assistant.toolRules["other"] == "off" -> "聊天的其他工具已关闭"
                    else -> "自动召回 · 最多 ${m.recallCount} 条，正文预算 ${m.charBudget} 字符"
                }
                item {
                    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Text(m.name, style = MaterialTheme.typography.titleLarge)
                            Text(m.endpoint, style = MaterialTheme.typography.bodySmall)
                            Text(hint, color = MaterialTheme.colorScheme.primary)
                            if (active.isNotEmpty()) Text("已绑定  " + active.joinToString("、") { it.name.ifBlank { "默认助手" } }, style = MaterialTheme.typography.bodySmall)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (!state.connected) Button({ action = "login" }, enabled = !state.busy && ObPolicy.root(m.endpoint) != null) { Text("登录浏览") }
                                else {
                                    Button({ query = ""; pinned = false; vm.refresh(m) }, enabled = !state.busy) { Text("刷新") }
                                    TextButton({ vm.close(); query = ""; pinned = false }) { Text("断开浏览") }
                                }
                                TextButton({ editor = m }) { Text("编辑") }
                                TextButton({ action = "delete" }) { Text("移除") }
                            }
                            if (assistant != null) {
                                Text(assistant.name.ifBlank { "默认助手" }, style = MaterialTheme.typography.labelLarge)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedButton({ action = "bind" }) { Text(if (bound) "解除绑定" else "绑定给此助手") }
                                    TextButton({ nav.navigate(Screen.AssistantMcp(assistant.id.toString())) }) { Text("助手 MCP 授权") }
                                    TextButton({ nav.navigate(Screen.SettingMcp) }) { Text("MCP 服务设置") }
                                }
                            }
                        }
                    }
                }
                if (state.connected) {
                    item {
                        OutlinedTextField(query, { query = it.take(500) }, Modifier.fillMaxWidth(), singleLine = true,
                            label = { Text("在 OB 搜索") }, trailingIcon = { TextButton({
                                pinned = false; vm.search(m, query)
                            }, enabled = !state.busy && query.isNotBlank()) { Text("检索") } })
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(state.results == null && !pinned, { pinned = false; vm.resetSelection(); query = "" },
                                label = { Text("全部 ${state.all.size}") })
                            FilterChip(pinned, { vm.resetSelection(); query = ""; pinned = true }, label = { Text("置顶") }, enabled = !state.busy)
                        }
                        Text(if (state.results != null) "搜索结果 ${visible.size} · 服务端最多返回 10 条" else "记忆桶 ${visible.size}", style = MaterialTheme.typography.titleMedium)
                    }
                    items(visible, key = { "bucket-${it.id}" }) { b ->
                        OutlinedCard(onClick = { vm.open(m, b.id) }, enabled = !state.busy && !b.locked, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text(b.title, style = MaterialTheme.typography.titleMedium)
                                Text(b.content, maxLines = 4, overflow = TextOverflow.Ellipsis)
                                Text(listOf(b.domain,b.created.take(10), if (b.pinned) "置顶" else "").filter(String::isNotBlank).joinToString(" · "),
                                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
        }
    }
    if (atlas && state.all.isNotEmpty()) Dialog({ atlas = false },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        MemoryUniverse(state.all, graph, motion, { atlas = false })
    }
    if (action == "login" && current != null) {
        var password by remember(current) { mutableStateOf("") }
        AlertDialog({ action = "" }, title = { Text("登录管理面板") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(current.endpoint)
                Text("点击登录才会提交到上方地址。密码不保存，离开页面会清空本次浏览会话。")
                OutlinedTextField(password, { password = it }, label = { Text("Dashboard 密码") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), visualTransformation = PasswordVisualTransformation())
            }
        }, confirmButton = { TextButton({ vm.login(current, password); password = ""; action = "" }, enabled = password.isNotBlank()) { Text("登录") } },
            dismissButton = { TextButton({ action = "" }) { Text("取消") } })
    }
    if ((action == "bind" || action == "delete") && current != null) {
        val delete = action == "delete"
        val bound = assistant != null && current.id in assistant.externalMemoryIds
        val title = if (delete) "移除本机连接" else if (bound) "解除当前助手绑定" else "授权当前助手使用此库"
        AlertDialog({ action = "" }, title = { Text(title) }, text = {
            Text(when {
                delete -> "所有助手将解除与 ${current.name} 的绑定。服务器记忆及独立 MCP 配置保留。"
                bound -> "当前助手将停止通过来信访问此 OB。既有聊天记录保留。"
                else -> "${current.endpoint}\n共享同一实例可能读到其他助手的记忆。自动检索会向 OB 发送本轮文字前 500 个字符，结果提供给聊天模型。该服务的重复绑定会替换。"
            })
        }, confirmButton = { TextButton({
            if (delete) { vm.delete(current); chosen = null } else if (assistant != null) vm.bind(assistant.id, current, !bound)
            action = ""
        }) { Text("确认") } }, dismissButton = { TextButton({ action = "" }) { Text("取消") } })
    }
    editor?.let { old -> ObEditor(old, settings, { editor = null }) { value ->
        vm.close(); vm.save(value); chosen = value.id.toString(); editor = null
    } }
    state.detail?.let { detail -> BucketDetail(detail, vm::dismissDetail) }
}

@Composable
private fun BucketDetail(b: Bucket, close: () -> Unit) {
    AlertDialog(close, title = { Text(b.title, maxLines = 2, overflow = TextOverflow.Ellipsis) }, text = {
        SelectionContainer {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(listOf(b.created, b.domain).filter(String::isNotBlank).joinToString(" · "))
                if (b.tags.isNotEmpty()) Text(b.tags.joinToString("  ") { "#$it" }, color = MaterialTheme.colorScheme.primary)
                if (!b.locked) Text(listOfNotNull(b.importance?.let { "重要度 $it" }, b.valence?.let { "效价 $it" },
                    b.arousal?.let { "唤醒度 $it" }).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                Text(b.content)
                if (b.why.isNotBlank()) Text("记下的缘由\n${b.why}", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }, confirmButton = { TextButton(close) { Text("关闭") } })
}

@Composable
private fun ObEditor(old: ExternalMemory, settings: Settings, close: () -> Unit, save: (ExternalMemory) -> Unit) {
    var m by remember { mutableStateOf(old) }
    var count by remember { mutableStateOf(m.recallCount.coerceIn(0,30).toString()) }
    var budget by remember { mutableStateOf(m.charBudget.toString()) }
    val root = ObPolicy.root(m.endpoint)
    val choices = settings.mcpServers.filter { it is McpServerConfig.StreamableHTTPServer && ObPolicy.matches(m.endpoint, it.serverUrl) }
    val selected = choices.find { it.id == m.mcpServerId }
    val bound = settings.assistants.count { m.id in it.externalMemoryIds }
    val valid = m.name.isNotBlank() && root != null && (m.mcpServerId == null || selected != null) &&
        (count.toIntOrNull() ?: -1) in 0..30 && (budget.toIntOrNull() ?: 0) in 300..6000
    AlertDialog(close, title = { Text("Ombre Brain") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(m.name, { m = m.copy(name = it.take(60)) }, label = { Text("连接名称") }, singleLine = true)
            OutlinedTextField(m.endpoint, { m = m.copy(endpoint = it.trim(), mcpServerId = null) },
                label = { Text("管理根地址") },
                placeholder = { Text("http://1.2.3.4:18001 或 https://memory.example.com") }, singleLine = true)
            Text("填服务根地址，末尾不用带 /mcp，填了也会自动去掉。MCP 服务另在 MCP 设置里加同一地址的 /mcp，用 Streamable HTTP。也可以只登录浏览。",
                style = MaterialTheme.typography.bodySmall)
            if (m.endpoint.trim().startsWith("http://", true) || ObPolicy.plain(m.endpoint))
                Text("明文 HTTP：Dashboard 密码和记忆正文会不加密地经过网络，只在自己信任的线路上用。",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            FilterChip(m.mcpServerId == null, { m = m.copy(mcpServerId = null) }, label = { Text("仅浏览") })
            choices.forEach { server ->
                FilterChip(m.mcpServerId == server.id, { m = m.copy(mcpServerId = server.id) },
                    label = { Text(server.commonOptions.name.ifBlank { "MCP" } + " · ${server.id.toString().take(6)}") })
            }
            if (m.mcpServerId != null && selected == null) Text("服务地址不一致，请重新选择", color = MaterialTheme.colorScheme.error)
            if (selected != null) {
                Text(selected.serverUrl, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(count, { count = it.filter(Char::isDigit).take(2) }, label = { Text("自动召回 0–30 条") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                OutlinedTextField(budget, { budget = it.filter(Char::isDigit).take(4) }, label = { Text("正文预算 300–6000 字符") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                Text("每轮只将用户文字前 500 个字符发到 OB 检索，返回内容发给聊天模型。填 0 关闭自动召回。")
                listOf("启用聊天访问" to m.enabled, "允许助手写入经历" to m.allowWrite, "允许申请修改或归档" to m.allowChanges).forEachIndexed { i, (label,value) ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(label, Modifier.weight(1f)); Switch(value, { on -> m = when (i) {
                            0 -> m.copy(enabled = on)
                            1 -> m.copy(allowWrite = on)
                            else -> m.copy(allowChanges = on)
                        } })
                    }
                }
                Text("助手自行判断是否以第一人称写入。修改或归档需单次确认。关闭聊天访问后仍可登录浏览。", style = MaterialTheme.typography.bodySmall)
            }
            if (bound > 0) Text(if (root != old.endpoint || old.mcpServerId != m.mcpServerId) "目标改变后将解除 $bound 个助手的绑定。" else "设置会影响绑定的 $bound 个助手。")
        }
    }, confirmButton = { TextButton({ save(m.copy(name = m.name.trim(), endpoint = requireNotNull(root),
        recallCount = count.toInt(), charBudget = budget.toInt(), allowWrite = selected != null && m.allowWrite,
        allowChanges = selected != null && m.allowChanges)) }, enabled = valid) { Text("保存") } },
        dismissButton = { TextButton(close) { Text("取消") } })
}
