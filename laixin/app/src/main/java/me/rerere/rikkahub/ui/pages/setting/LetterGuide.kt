package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.ui.context.LocalNavController

private val purposes=listOf("陪伴与日常","学习与创作","工作与效率","开发与探索")
private val levels=listOf("刚接触 AI","用过官端","用过第三方客户端","高级用户")
private val lessons=listOf(
    "从邮箱开始" to "来信是聊天客户端。你可以用自己的服务商账号连接模型。先选一个长期能收信的邮箱。还没有邮箱时，在邮箱服务的官网选择注册，设置独立密码，按页面完成验证，补充找回方式，再给自己发一封邮件确认能收信。验证码只填在本人打开的官方网站。",
    "取得 API 密钥" to "在你信任的模型服务商官网进入开发者控制台。注册或登录，核对地区、年龄要求和按量计费说明。聊天会员与 API 额度通常分开计算。先设支出上限，再到 API Keys 创建密钥并妥善保存。不要把密钥放进聊天、截图或群消息。若泄露，立即在服务商后台撤销并重新创建。",
    "连接第一个模型" to "打开下方服务商设置，按服务商文档选择协议，填 API 基础地址和密钥。基础地址通常已经含版本号，避免重复添加完整请求路径。启用服务商，获取模型列表或手动添加准确的模型 ID，类型选择聊天。返回默认模型，选定聊天模型。回到聊天页发送一句简短问候，收到回复后在服务商后台查看用量。",
    "陪伴与日常" to "在聊天页 ＋ → 长久会话开启自动压缩。先到默认模型选好压缩模型。自动压缩保留原窗口和原文，摘要可能遗漏细节。打开回忆时间线，选择日期，勾选一句、一组或整天。仅珍藏不会因为收藏而额外发送，原文仍可能进入普通聊天上下文。供模型参考和关键词召回会把部分旧消息发给聊天模型。分类记忆可随时修改或清空。",
    "学习与创作" to "添加类型为图像的模型，在默认模型和提示词选择生图模型。聊天 ＋ → 聊天生图选择每次确认，再让支持工具的聊天模型画一张图。检查接收方、提示词、张数和可能费用。点下载选择保存位置。若要修改上一张生成图，先开启参考图并确认接口支持编辑。多张时使用上一批第一张。每日上限按请求张数计算，失败也可能占用。",
    "工作与效率" to "从 ＋ 打开工作模式，可要求助手生成文档。看到附件后再打开或保存。定时任务要绑定会话，确认助手和时间，检查通知、电池和精确闹钟。普通对话优先，排队和授权等待计入十分钟上限，安静时段跳过。运行记录中的文字回复只说明收到回复。重试可能再次产生费用。",
    "开发与探索" to "选择支持工具调用的聊天模型。先用只读工具验证一个简单步骤，再配置工作区或自己信任的 MCP 服务。检查每个工具会读取哪些文件、发往哪里。＋ → 工具权限分别设置普通对话和定时任务。开启工作模式仍需单独授权。撤销不会追回已经发送的数据。",
    "费用、压缩与缓存" to "Token 是模型计量文本的单位。同一段文字在不同模型上计数会不同。上下文还包括角色设定、工具、图片与回复预算。正文预算是提前压缩的估算值。摘要调用也可能收费。稳定的前缀有机会命中服务商缓存，切换模型、工具或摘要会改变请求。以服务商账单为准。",
    "连接失败怎么办" to "401 或 403 先核对密钥和模型使用权限。404 核对基础地址、模型 ID 与接口类型。400 检查参数。429 可能是请求过快或额度不足，先看后台再决定是否等待。超时后先查是否扣费。模型列表为空时检查服务商开关和模型类型。图片生成失败时确认接口支持图片生成，Google 此处需要 predict。文件保存失败时检查空间和目标目录。",
    "主动消息与保活" to "先指定助手，选择随机联系、约定或助手回访。排期按手机当地时间执行。安静时段、暂停和每日检查上限会推迟计划，过期一天的约定跳过。未回复达到上限时只保留你手动设置的约定。后台调用模型可能收费，助手决定不发也消耗一次检查。可查最近记录并从后台诊断重排。强行停止应用后需重新打开。",
    "外置记忆与 Ombre Brain" to "每个人自行部署 OB。到 MCP 添加 Streamable HTTP 服务，使用你的 HTTPS 地址加 /mcp，按服务端配置完成授权。在助手的记忆页点外置记忆，用同一根地址添加连接，选对应的 MCP 服务，然后绑定并在该助手的 MCP 页授权。每轮将当前消息前 500 个字符发到 OB 检索，相关文本会给聊天模型。条数设为 0 可关掉自动检索。助手写入另行开启。浏览关系图需单独登录 Dashboard，密码只在点击登录时发送。"
)

@Composable
internal fun LetterGuide(first:Boolean=false) {
    val c=LocalContext.current
    val nav=LocalNavController.current
    val p=remember { c.getSharedPreferences("letterGuide",0) }
    var open by remember {mutableStateOf(first && !p.getBoolean("seen",false))}
    var setup by remember {mutableStateOf(first)}
    var goals by remember {mutableStateOf(p.getStringSet("goals",emptySet()).orEmpty().toSet())}
    var level by remember {mutableIntStateOf(p.getInt("level",0))}
    var query by remember {mutableStateOf("")}
    fun close(){open=false;p.edit().putBoolean("seen",true).apply()}
    if(!first) OutlinedCard(onClick={open=true;setup=false},modifier=Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)){Text("来信指南",style=MaterialTheme.typography.titleMedium);Text("离线教程 · 重新选择用途与熟悉程度 · 常见问题")}
    }
    if(!open) return
    AlertDialog(onDismissRequest={close()},title={Text(if(setup)"想怎样使用来信？" else "来信指南 · 离线")},text={
        key(setup) { Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            if(setup){
                Text("可多选。选择只影响教程推荐，不会授予工具权限。")
                for(label in purposes) Row(Modifier.fillMaxWidth().clickable {goals=if(label in goals) goals-label else goals+label},verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){Checkbox(label in goals,null);Text(label)}
                TextButton({goals=if(goals.size==4) emptySet() else purposes.toSet()}){Text(if(goals.size==4)"清空" else "全选")}
                Text("你对 AI 有多熟悉？",style=MaterialTheme.typography.titleSmall)
                levels.forEachIndexed { index,label->Row(Modifier.fillMaxWidth().clickable {level=index},verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){RadioButton(level==index,null);Text(label)}}
            } else {
                Text("${levels.getOrNull(level).orEmpty()} · ${goals.joinToString().ifBlank {"全部内容"}}",style=MaterialTheme.typography.labelMedium)
                TextButton({setup=true}){Text("更改偏好")}
                OutlinedTextField(query,{query=it},label={Text("搜索教程或错误代码")},singleLine=true)
                val sections=lessons.withIndex().sortedBy { (i,item)->when { i<3 && i>=level -> -3;item.first in goals -> -2;level==3 && i==7 -> -1;else->0} }.filter { (_,item)->(item.first+item.second).contains(query.trim(),true) }
                if(sections.isEmpty()) Text("没有匹配内容，试试模型、授权或 429。")
                sections.forEachIndexed { pos,entry->key(entry.index,query){
                    val (title,body)=entry.value
                    var expand by remember {mutableStateOf(pos==0)}
                    TextButton({expand=!expand}){Text((if(expand)"−  " else "+  ")+title)}
                    if(expand) {
                        Text(body,style=MaterialTheme.typography.bodyMedium)
                        if(entry.index in listOf(1,2,4,8)) TextButton({close();nav.navigate(Screen.SettingProvider)}){Text("配置服务商")}
                        if(entry.index in listOf(2,3,4,7,8)) TextButton({close();nav.navigate(Screen.SettingModels)}){Text("默认模型和提示词")}
                        if(entry.index==9) TextButton({close();nav.navigate(Screen.SettingProactiveMessage)}){Text("主动消息")}
                        if(entry.index==10) TextButton({close();nav.navigate(Screen.ExternalMemories())}){Text("外置记忆")}
                        if(entry.index==5) TextButton({close();nav.navigate(Screen.ScheduledTasks)}){Text("定时任务")}
                    }
                    HorizontalDivider()
                }}
            }
        }}
    },confirmButton={TextButton({if(setup){p.edit().putBoolean("seen",true).putStringSet("goals",goals).putInt("level",level).apply();query="";setup=false}else close()}){Text(if(setup)"保存并阅读" else "关闭")}},dismissButton={if(setup) TextButton({close()}){Text("跳过")}})
}
