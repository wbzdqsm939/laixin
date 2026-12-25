/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.ui.pages.setting

import me.rerere.rikkahub.ui.theme.Feature
import me.rerere.rikkahub.ui.theme.FeatureCatalog
import me.rerere.rikkahub.ui.tide.*

import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.size
import me.rerere.hugeicons.stroke.Search01
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.rikkahub.ui.theme.LocalStyleTokens
import me.rerere.rikkahub.ui.theme.UiStyle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.AiMagic
import me.rerere.hugeicons.stroke.Alert01
import me.rerere.hugeicons.stroke.Book01
import me.rerere.hugeicons.stroke.Bookshelf01
import me.rerere.hugeicons.stroke.Brain02
import me.rerere.hugeicons.stroke.Clapping01
import me.rerere.hugeicons.stroke.Clock01
import me.rerere.hugeicons.stroke.Database02
import me.rerere.hugeicons.stroke.Folder01
import me.rerere.hugeicons.stroke.GlobalSearch
import me.rerere.hugeicons.stroke.ImageUpload
import me.rerere.hugeicons.stroke.InLove
import me.rerere.hugeicons.stroke.LookTop
import me.rerere.hugeicons.stroke.McpServer
import me.rerere.hugeicons.stroke.Megaphone01
import me.rerere.hugeicons.stroke.Message01
import me.rerere.hugeicons.stroke.MessageMultiple01
import me.rerere.hugeicons.stroke.Package
import me.rerere.hugeicons.stroke.Pulse01
import me.rerere.hugeicons.stroke.ServerStack01
import me.rerere.hugeicons.stroke.Settings03
import me.rerere.hugeicons.stroke.Share04
import me.rerere.hugeicons.stroke.Shield02
import me.rerere.hugeicons.stroke.SmartPhone01
import me.rerere.hugeicons.stroke.Sun01
import me.rerere.hugeicons.stroke.WavingHand01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.isNotConfigured
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.icons.DiscordIcon
import me.rerere.rikkahub.ui.components.ui.icons.TencentQQIcon
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.Navigator
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.LaixinProject
import me.rerere.rikkahub.utils.joinQQGroup
import me.rerere.rikkahub.utils.openUrl
import me.rerere.rikkahub.utils.plus
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

internal data class SettingsLink(
    val id: String,
    val title: String,
    val icon: ImageVector,
    val target: Screen,
    val keywords: String = "",
)

@Composable
internal fun settingsSections() = linkedMapOf(
    "外观与聊天" to listOf(
        SettingsLink("settings.display_theme", "主题与美化", HugeIcons.Sun01, Screen.SettingDisplayTheme, "风格 气泡 花信 配色 深浅色 暗黑 夜间 动态 经典 简约 潮汐 海景"),
        SettingsLink("settings.display_message", "消息显示", HugeIcons.Message01, Screen.SettingDisplayMessage, "思考链 推理 语言 英文 字体 气泡 头像"),
        SettingsLink("settings.display", stringResource(R.string.setting_page_display_setting), HugeIcons.Settings03, Screen.SettingDisplay, "背景 插图 透明度 颜色 交互 通知 通用"),
    ),
    "助手与模型" to listOf(
        SettingsLink("settings.assistant", stringResource(R.string.setting_page_assistant), HugeIcons.LookTop, Screen.Assistant, "记忆 角色 智能体"),
        SettingsLink("settings.provider", stringResource(R.string.setting_page_providers), HugeIcons.Brain02, Screen.SettingProvider, "API 密钥 端点 模型渠道"),
        SettingsLink("settings.models", stringResource(R.string.setting_page_default_model), HugeIcons.AiMagic, Screen.SettingModels, "提示词 翻译 压缩 生图"),
        SettingsLink("settings.search", stringResource(R.string.setting_page_search_service), HugeIcons.GlobalSearch, Screen.SettingSearch, "联网"),
        SettingsLink("settings.speech", stringResource(R.string.setting_page_tts_service), HugeIcons.Megaphone01, Screen.SettingSpeech, "朗读 语音 TTS ASR"),
    ),
    "工作与创作" to listOf(
        SettingsLink("settings.workspace_environment", stringResource(R.string.setting_page_workspace_title), HugeIcons.Folder01, Screen.WorkspaceEnvironment, "文件 工作区 终端 环境"),
        SettingsLink("settings.artifact_library", stringResource(R.string.artifact_library_title), HugeIcons.Bookshelf01, Screen.ArtifactLibrary, "作品 网页"),
        SettingsLink("settings.workflows", "工作流", HugeIcons.AiMagic, Screen.Workflows, "触发 自动化"),
        SettingsLink("settings.scheduled_tasks", "定时任务", HugeIcons.Clock01, Screen.ScheduledTasks, "提醒 日程 自动化"),
        SettingsLink("settings.proactive_message", "主动消息", HugeIcons.WavingHand01, Screen.SettingProactiveMessage, "自动化 间隔"),
    ),
    "工具与扩展" to listOf(
        SettingsLink("settings.extensions", stringResource(R.string.setting_page_extensions), HugeIcons.Package, Screen.Extensions, "快捷消息 技能 提示注入"),
        SettingsLink("settings.plugins", "插件管理", HugeIcons.Folder01, Screen.SettingPlugins, "导入 ZIP"),
        SettingsLink("settings.mcp", stringResource(R.string.setting_page_mcp), HugeIcons.McpServer, Screen.SettingMcp, "MCP 服务器"),
        SettingsLink("settings.system_tools", "系统工具", HugeIcons.SmartPhone01, Screen.SettingSystemTools, "位置 日历 闹钟 通知"),
    ),
    "连接与服务" to listOf(
        SettingsLink("settings.weixin_bot", "微信机器人", HugeIcons.MessageMultiple01, Screen.SettingWeixinBot, "微信 Bot"),
        SettingsLink("settings.qq_bot", "QQ 机器人", HugeIcons.Message01, Screen.SettingQqBot, "QQ Bot"),
        SettingsLink("settings.web", stringResource(R.string.setting_page_web_server), HugeIcons.ServerStack01, Screen.SettingWeb, "网页 Web 服务器"),
        SettingsLink("settings.health", "健康数据", HugeIcons.Pulse01, Screen.Health, "Gadgetbridge 手环"),
    ),
    "数据与安全" to listOf(
        SettingsLink("settings.backup", stringResource(R.string.setting_page_data_backup), HugeIcons.Database02, Screen.Backup, "备份 恢复 迁移 导入 导出 橘瓣 Kelivo Operit RikkaHub"),
        SettingsLink("settings.files", stringResource(R.string.setting_page_chat_storage), HugeIcons.ImageUpload, Screen.SettingFiles, "缓存 清理 文件"),
        SettingsLink("settings.security", "安全设置", HugeIcons.Shield02, Screen.SettingSecurity, "权限 工具确认 自动批准 工作流拦截"),
        SettingsLink("settings.security_audit", "安全审计日志", HugeIcons.Alert01, Screen.SecurityAudit, "敏感操作 日志"),
        SettingsLink("settings.log", stringResource(R.string.setting_page_request_logs), HugeIcons.Bookshelf01, Screen.Log, "请求 日志 HTTP"),
    ),
)

@Composable
fun SettingPage(vm: SettingVM = koinViewModel()) {
    val navController = LocalNavController.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val filesManager: FilesManager = koinInject()

    // 仅在用户主动点按时展示。不根据启动次数弹窗。
    val assets = LocalContext.current.assets
    val hasSupportImage = remember(assets) { hasWeChatCard(assets) }
    val tokens = LocalStyleTokens.current
    var query by rememberSaveable { mutableStateOf("") }
    val term = query.trim()
    val catalog = settingsSections()
    val linksById = FeatureCatalog(catalog.values.flatten().map { Feature(it.id, it) })
    fun open(id: String) { linksById[id]?.let { navController.navigate(it.target) } }
    val sections = catalog.mapValues { (group, links) ->
        links.filter { "$group ${it.title} ${it.keywords}".contains(term, ignoreCase = true) }
    }.filterValues { it.isNotEmpty() }
    val showGuide = "来信指南 帮助 教程 新手 常见问题".contains(term, true)
    val showVoice = "语音消息与语气识别 离线转写 SenseVoice".contains(term, true)
    val support = stringResource(R.string.setting_page_donate)
    val showAbout = "关于与支持 分享 文档 QQ Discord".contains(term, true) ||
        (hasSupportImage && "$support 赞赏作者 微信赞赏码 赞助 支持作者 WeChat".contains(term, true))

    Scaffold(
        topBar = {
            if (tokens.framework.settings == me.rerere.rikkahub.ui.theme.SettingsLayout.ROWS) TidePageTop("设置") else TopAppBar(
                title = { Text(text = stringResource(R.string.settings)) },
                navigationIcon = { BackButton() },
                colors = CustomColors.topBarColors,
            )
        },
        containerColor = CustomColors.topBarColors.containerColor,
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = innerPadding + PaddingValues(horizontal = tokens.pageGutter, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(tokens.sectionGap),
        ) {
            item("search") {
                if (tokens.framework.settings == me.rerere.rikkahub.ui.theme.SettingsLayout.ROWS) TideSearch(query, "搜索设置") { query = it }
                else TextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    placeholder = { Text("搜索设置") },
                    leadingIcon = { Icon(HugeIcons.Search01, null, Modifier.size(20.dp)) },
                    trailingIcon = {
                        if (query.isNotEmpty()) IconButton(onClick = { query = "" }) {
                            Icon(HugeIcons.Cancel01, "清空搜索")
                        }
                    },
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                )
            }
            if (term.isEmpty() && settings.isNotConfigured()) {
                item("providerWarning") { ProviderConfigWarningCard(navController) }
            }
            if (sections.isEmpty() && !showVoice && !showGuide && !showAbout) {
                item("empty") { Text("没有找到相关设置，试试更短的关键词。", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            sections.forEach { (group, links) ->
                item(key = group) {
                    if (tokens.framework.settings == me.rerere.rikkahub.ui.theme.SettingsLayout.ROWS) Column {
                        if (group != sections.keys.first()) androidx.compose.material3.HorizontalDivider()
                        Text(group, Modifier.padding(top = 14.dp, bottom = 4.dp), style = lettering(13f, 520, tracking = .8f),
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        links.forEach { link ->
                            val icon = when (link.target) {
                                Screen.SettingDisplayTheme -> Glyph.Theme
                                Screen.SettingDisplayMessage -> Glyph.Bubble
                                Screen.SettingDisplay -> Glyph.Phone
                                Screen.Assistant -> Glyph.User
                                Screen.SettingProvider -> Glyph.Dots
                                Screen.SettingModels -> Glyph.Star
                                Screen.WorkspaceEnvironment -> Glyph.File
                                Screen.ArtifactLibrary -> Glyph.Book
                                Screen.ScheduledTasks -> Glyph.Time
                                Screen.Backup -> Glyph.Ink
                                else -> null
                            }
                            val detail = if (link.target == Screen.SettingFiles) {
                                val storage by produceState(-1 to 0L) { value = filesManager.countChatFiles() }
                                if (storage.first < 0) stringResource(R.string.calculating) else stringResource(
                                    R.string.setting_page_chat_storage_desc, storage.first, storage.second / 1048576.0)
                            } else ""
                            TideRow(icon, link.title, when (link.target) {
                                Screen.SettingDisplayTheme -> UiStyle.fromId(settings.uiStyleId).label
                                Screen.Assistant -> settings.assistants.firstOrNull { it.id == settings.assistantId }?.name.orEmpty()
                                else -> ""
                            }, detail = detail, leading = { Icon(link.icon, null, Modifier.size(21.dp), tint = MaterialTheme.colorScheme.primary) }) {
                                open(link.id)
                            }
                        }
                    } else CardGroup(title = { Text(group) }) {
                        links.forEach { link ->
                            item(
                                onClick = { open(link.id) },
                                leadingContent = { Icon(link.icon, null, Modifier.size(21.dp)) },
                                headlineContent = { Text(link.title) },
                                supportingContent = if (link.target == Screen.SettingFiles) {
                                    {
                                        val storage by produceState(-1 to 0L) { value = filesManager.countChatFiles() }
                                        Text(if (storage.first < 0) stringResource(R.string.calculating) else stringResource(
                                            R.string.setting_page_chat_storage_desc, storage.first, storage.second / 1048576.0,
                                        ))
                                    }
                                } else null,
                                trailingContent = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (link.target == Screen.SettingDisplayTheme) {
                                            Text(UiStyle.fromId(settings.uiStyleId).label, style = MaterialTheme.typography.bodySmall)
                                        }
                                        Icon(HugeIcons.ArrowRight01, null, Modifier.size(17.dp))
                                    }
                                },
                            )
                        }
                    }
                }
                if (group == "助手与模型" && showVoice) {
                    item("voiceSettings") { me.rerere.rikkahub.voice.VoiceSettings() }
                }
            }
            if ("助手与模型" !in sections && showVoice) {
                item("voiceSettings") { me.rerere.rikkahub.voice.VoiceSettings() }
            }
            if (showGuide) item("letterGuide") { LetterGuide() }
            if (showAbout) item("aboutSettings") {
                val context = LocalContext.current
                val shareText = stringResource(R.string.setting_page_share_text) +
                    if (LaixinProject.PUBLIC) "\n\n${LaixinProject.HOME}" else ""
                val share = stringResource(R.string.setting_page_share)
                val noShareApp = stringResource(R.string.setting_page_no_share_app)
                CardGroup(title = { Text("关于与支持") }) {
                    item(
                        onClick = { navController.navigate(Screen.SettingAbout) },
                        leadingContent = { Icon(HugeIcons.Clapping01, null) },
                        supportingContent = { Text(stringResource(R.string.setting_page_about_desc)) },
                        trailingContent = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                IconButton(onClick = {
                                    context.joinQQGroup("Qsm0whzbPsm1UyNpR683ulLyMZ2Pqrw0")
                                }) {
                                    Icon(
                                        imageVector = TencentQQIcon,
                                        contentDescription = "QQ",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(onClick = {
                                    context.openUrl("https://discord.gg/9weBqxe5c4")
                                }) {
                                    Icon(
                                        imageVector = DiscordIcon,
                                        contentDescription = "Discord",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        },
                        headlineContent = { Text(stringResource(R.string.setting_page_about)) },
                    )
                    if (LaixinProject.PUBLIC) {
                        item(
                            onClick = { context.openUrl(LaixinProject.DOCS) },
                            leadingContent = { Icon(HugeIcons.Book01, null) },
                            supportingContent = { Text(stringResource(R.string.setting_page_documentation_desc)) },
                            headlineContent = { Text(stringResource(R.string.setting_page_documentation)) },
                        )
                    }
                    if (hasSupportImage) item(
                        onClick = { navController.navigate(Screen.SettingDonate) },
                        leadingContent = { Icon(HugeIcons.InLove, null) },
                        supportingContent = { Text(stringResource(R.string.setting_page_donate_desc)) },
                        headlineContent = { Text(stringResource(R.string.setting_page_donate)) },
                    )
                    item(
                        onClick = {
                            val intent = Intent(Intent.ACTION_SEND)
                            intent.type = "text/plain"
                            intent.putExtra(Intent.EXTRA_TEXT, shareText)
                            try {
                                context.startActivity(Intent.createChooser(intent, share))
                            } catch (e: ActivityNotFoundException) {
                                Toast.makeText(context, noShareApp, Toast.LENGTH_SHORT).show()
                            }
                        },
                        leadingContent = { Icon(HugeIcons.Share04, null) },
                        supportingContent = { Text(stringResource(R.string.setting_page_share_desc)) },
                        headlineContent = { Text(stringResource(R.string.setting_page_share)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ProviderConfigWarningCard(navController: Navigator) {
    Card(
        modifier = Modifier.padding(2.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            horizontalAlignment = Alignment.End
        ) {
            ListItem(
                headlineContent = {
                    Text(stringResource(R.string.setting_page_config_api_title))
                },
                supportingContent = {
                    Text(stringResource(R.string.setting_page_config_api_desc))
                },
                leadingContent = {
                    Icon(HugeIcons.Alert01, null)
                },
                colors = ListItemDefaults.colors(
                    containerColor = Color.Transparent
                )
            )

            TextButton(
                onClick = {
                    navController.navigate(Screen.SettingProvider)
                }
            ) {
                Text(stringResource(R.string.setting_page_config))
            }
        }
    }
}
