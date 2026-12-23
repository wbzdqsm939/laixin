<div align="center">
  <h1>来信 · Inkwell</h1>
  <p><strong>写给后来者的礼物 · 原生 Android AI 客户端</strong></p>
  <p>来信继承自橘瓣（OrangeChat），源自 RikkaHub，独立维护。</p>

  <p>
    简体中文 ·
    <a href="README_ZH_TW.md">繁體中文</a> ·
    <a href="README.md">English</a>
  </p>
</div>

---

> 文末的上游功能记录作为历史资料保留。橘瓣与 RikkaHub 的名称用于说明项目来源，当前产品中文名为「来信」，英文名为 Inkwell。

## ✉️ 来信目前已经拥有的主要能力

> 来信继承橘瓣及其上游的基础能力，并在长期陪伴、记忆、工作与创作方向上持续扩展。主动发起语音来电属于橘瓣原有能力，来信继续保留。

### 🧠 长久会话与记忆

- 窗口自动压缩，支持长期保持同一个聊天窗口
- 分段摘要和阶段总结
- 回忆过去的历史聊天
- 在同一窗口回忆过去的时间线
- 珍藏一句、一组或整天对话
- 分类记忆，可查看、修改和管理
- 记忆星河可视化
- 支持连接外置 OB 记忆服务

### 💌 时间与陪伴

- 在聊天末尾追加当前时间
- 可选择追加农历时间
- 在聊天末尾追加节日提醒
- AI 主动发消息优化
- AI 按约定主动回访
- 定时任务
- 安静时段和后台执行设置
- AI 主动发起语音来电（继承自橘瓣）

### 🎙️ 语音与多模态

- 用户发送语音消息
- 语音自动转文字
- 可选识别语气和声音事件
- AI 语音朗读
- AI 调用绘图模型生成图片
- 支持图片和其他附件参与对话

### 📝 工作与创作

- 工作模式
- 生成和处理 Word 文档
- 生成和处理表格
- 生成演示内容
- 将生成文件保存、打开和分享
- 通过 WebView 打开网页和交互式内容
- 支持插件和本地 Web 服务等扩展能力

### ⚙️ 自动化与个性化

- AI 可在对话中创建定时任务
- 任务可绑定当前助手和会话
- 支持任务执行记录与失败反馈
- 新手引导
- 多助手和多模型配置
- 不同助手可分别设置时间、农历和节日提醒
- 支持自定义主题、外观和聊天体验

### 🖥️ 工作区与运行环境

- 为助手绑定独立工作区，管理 Linux 运行环境、工作区文件、Shell 工具和交互式终端
- 检查或安装 Python（含 pip/venv）、Node.js/npm、Git、SSH 等常用工具
- 根据 Linux 环境选择软件源，并管理 apt/apk、pip、npm 镜像与环境变量
- 对工作区中的单页网页提供隔离预览
- 为助手工具直接写入工作区的文件保留有限修改记录，支持在文件未被后续改动时撤销；不覆盖终端命令产生的所有修改

### 🌐 网页创作与作品库

- 在聊天中预览带明确网页标记的 HTML、HTM 与 SVG 作品，支持全屏运行、查看源码、重新运行、查看运行记录和导出
- 网页工作室可将源码放入聊天草稿，继续创作或请求 AI 检查；按模型能力可附上网页截图，检查结果仍受模型和运行环境影响
- 在独立作品库中保存、搜索、收藏和管理作品，追溯来源对话
- 保存网页作品的历史版本，并可恢复旧版而保留后续版本
- 当前网页创作针对单页作品，不等同于运行完整的多文件前端工程

### 🤖 Agent 执行与结果核验

- 展示多步工具执行进度、授权状态与错误反馈
- 相同工具和参数在同一轮连续失败三次时暂停，提示检查状态后再继续；任务中断时可从已保存的对话内容填入接续草稿
- 核对部分实际产物，例如附件可读性、归档内容及工作区文件写入
- 命令退出成功不代表项目已经完成；终端命令和系统目录不在工作区文件撤销范围内

### 独立安装与迁移 · 2.5.8（191）

来信从 2.5.8 起使用独立包名 `io.github.wbzdqsm939.inkwell`。橘瓣和 2.5.7 及更早的来信使用 `me.rerere.orangechat`。独立版会单独安装，首次打开不会自动带入旧数据。两个图标都叫「来信」时，在新版「设置 → 关于」核对包名和版本。

1. **保留旧应用**，从旧应用导出本地 ZIP，确认已选择聊天记录和文件。作品库及工作区文件请另存。备份可能包含私密信息，请妥善保管。
2. 在独立版打开「备份与恢复 → 本地 → 从其他 APP 导入 → 从橘瓣导入」。橘瓣和旧版来信的 ZIP 都走这个入口，无须改名。请只选择可信备份。
3. 核对预览里的聊天库、附件和缺失文件提示。**确认导入会覆盖独立版的设置、备份中包含的聊天库和同名文件，聊天不会合并。** 独立版已有数据时请先备份。没有聊天库时保留现有聊天，助手列表仍随设置更换。
4. 确认后关闭并重新打开独立版，检查聊天、头像、附件和收藏。在核对完成前，保留原应用和 ZIP。旧包没有导出的文件无法补回。

独立版使用 `Inkwell/plugins/`，不会自动搬入旧插件程序。迁入的插件配置、网页服务、自动工作流、主动消息、微信与 QQ 机器人和 MCP 连接默认关闭，请核对后再启用。MCP 的授权回调随包名变化，使用 OAuth 的服务需要重新授权。

本地、WebDAV 和 S3 的新文件均以 `Inkwell_backup_` 开头，云端沿用已有目录。跨包名迁移请使用本地 ZIP。已核对新旧签名包的安装标识，模拟迁移通过，真机双安装和各版橘瓣迁移仍待验证。RikkaHub、Kelivo 和 Operit 的聊天导入范围见下文，跨客户端整包迁移继续规划。

### 跨客户端聊天导入 · 2.5.9（192）

在「备份与恢复 → 本地 → 从其他 APP 导入」新增四个独立入口。

| 入口 | 已适配的文件结构 |
| --- | --- |
| Operit 1 | `room_db_manual_backup_*.zip`，内含 `app_database` 与可选数据库日志 |
| Operit 2 | `operit-*.opsnapshot.zip`，内含独立的 `operit2.sqlite` 与 `message_parts` |
| RikkaHub | `rikkahub_backup_*.zip`，读取会话、消息节点与分支 |
| Kelivo | `kelivo*.zip`，读取 `chats.json`，保留消息版本、思考内容、翻译与历史工具文字记录 |

- 文件名可以改变，最终按所选入口和文件内容校验。Operit 1 与 Operit 2 分开解析。
- 确认前展示会话、消息和分支数量。确认后一次性新增到导入时当前助手，已有会话及设置保留，重复的来源会话跳过。再次导入较新的同一会话时，也不会自动合并新增消息，请优先使用最新备份。
- 本批支持聊天迁移。图片、音视频、聊天附件、头像、助手配置、记忆、密钥、插件、系统设置和工作区文件均不迁移。原备份保留，历史工具记录作为文字阅读。
- 支持可随机读取的本地 ZIP 与 ZIP64，只解压聊天数据，不复制整份工作区。单个聊天数据条目上限 512 MiB，最多 50,000 个归档条目。云盘提供的流式文件需先下载到本地。
- Operit 2 提供的真实样本只有一个空会话，其含消息的兼容性还需更多真实样本与真机检验。未知结构会报错，不能据此承诺所有历史版本。

---

## 🧭 后续发展方向

来信已经具备基础工具调用、多步骤执行、授权工作区和单页网页作品的能力。实际执行效果仍受模型、服务商接口、工具授权、设备与客户端链路影响。后续继续推进多文件项目运行、跨会话长任务管理、更多类型的作品预览与更完整的故障恢复，不把已存在的能力误写成尚未开始的目标。

可从[开发路线图](docs/laixin-roadmap.md)了解已实现范围、限制与后续计划。

---

## 继承自橘瓣的功能记录

> 以下为上游旧版的历史功能记录，未逐项核实来信当前版本是否仍提供对应功能，不作为现版本的功能清单或承诺。

### 🎨 个性化定制
- **头像框** — 为 AI 助手头像添加装饰边框，打造独特视觉风格
- **气泡透明度** — 自由调节聊天气泡透明度，营造沉浸式对话体验
- **思维链样式** — 自定义思维链（Chain of Thought）的显示样式
- **输入框换背景** — 自定义聊天输入框背景，告别单调默认样式
- **字体包导入** — 导入自定义字体包，让对话界面更具个性

### 📍 位置与生活
- **获取定位** — AI 可获取用户当前位置信息，提供基于位置的服务
- **附近搜索** — 基于高德地图 API，搜索附近的兴趣点（餐饮、商店等）
- **App 使用情况与轨迹** — AI 可读取应用使用统计和活动轨迹，了解你的数字生活习惯

### 📸 硬件交互
- **拍照** — AI 可调用设备摄像头拍照，实现视觉交互

### ⌚ 健康数据
- **Gadgetbridge 同步** — 从 Gadgetbridge 读取智能手环/手表的健康数据（步数、心率、睡眠等），让 AI 了解你的身体状况

### ☁️ 数据同步
- **Supabase 同步** — 基础数据通过 Supabase 云端同步，多设备无缝切换

### 🔍 搜索增强
- **Custom JS 搜索** — 通过 QuickJS 引擎支持自定义 JavaScript 脚本编写搜索服务，灵活扩展搜索能力

---

## ✨ 继承自 RikkaHub 的功能

> 以下为上游文档的历史能力记录，现版本的能力和限制以本文前面的“来信目前已经拥有的主要能力”为准。

### 🎨 精致体验
- **Material You 设计** — 动态取色，跟随系统主题
- **暗色模式** — 护眼夜间体验
- **预测性返回** — Android 14+ 原生返回动画

### 🔄 多供应商支持
- 兼容 OpenAI / Google / Anthropic 等主流 API
- 自定义 API 地址、模型、请求头与请求体
- 二维码快速导入/导出供应商配置

### 🖼️ 多模态输入
- 图片识别与理解
- 文档解析（PDF、DOCX、PPTX）
- OCR 图片文字提取

### 🛠️ 扩展能力
- **MCP 协议支持** — 连接外部工具与服务
- **搜索集成** — Exa / Tavily / 智谱 / LinkUp / Brave / Perplexity 等
- **Prompt 变量** — 模型名称、时间等动态注入
- **消息分支** — 对话分叉，探索不同回复方向
- **智能体定制** — 独立系统提示词、参数与对话隔离
- **类 ChatGPT 记忆** — 跨对话上下文记忆
- **AI 翻译** — 一键翻译消息内容
- **会话独立系统提示词** — 每个会话可单独定义系统提示词
- **Chatbox 聊天记录导入** — 从 Chatbox 导入历史对话

### 📝 富文本渲染
- Markdown 完整支持
- 代码语法高亮
- LaTeX 数学公式
- Mermaid 流程图
- 表格渲染

### 🖥️ 多端访问
- Android 原生客户端
- 内置 Web 服务，支持浏览器访问

### 💌 角色导入
- Silly Tavern 角色卡导入

---

## 🚀 下载安装

| 渠道 | 链接 |
|------|------|
| 下载安装 | 暂未公开发行，请勿将上游安装包当作来信更新。 |
| 源码 | [来信工程目录](./)（当前为私有仓库） |

---

## 🏗️ 项目架构

```
laixin/
├── app/          # 主应用模块（UI、ViewModel、核心逻辑）
├── ai/           # AI SDK 抽象层（OpenAI / Google / Anthropic）
├── common/       # 通用工具与扩展
├── document/     # 文档解析（PDF / DOCX / PPTX）
├── highlight/    # 代码语法高亮
├── search/       # 搜索功能 SDK（Exa / Tavily / 智谱 / Custom JS）
├── speech/       # 语音识别
├── tts/          # 文本转语音
├── web/          # 内嵌 Web 服务器（Ktor）
├── web-ui/       # Web 前端（React）
└── locale-tui/   # 国际化工具
```

---

## 🛠️ 开发构建

### 环境要求

- [Android Studio](https://developer.android.com/studio)
- JDK 17+
- Android SDK（compileSdk 37, minSdk 26）

### 构建命令

```bash
./gradlew assembleDebug                # 构建 Debug APK
./gradlew assembleRelease              # 构建 Release APK
./gradlew test                         # 运行单元测试
./gradlew connectedDebugAndroidTest    # 运行仪器测试
./gradlew lint                         # Android Lint 检查
```

> [!TIP]
> 构建应用需要在 `app/` 目录下放置 `google-services.json`（Firebase 配置文件）。

### 技术栈

| 技术 | 用途 |
|------|------|
| [Kotlin](https://kotlinlang.org/) | 开发语言 |
| [Jetpack Compose](https://developer.android.com/jetpack/compose) | UI 框架 |
| [Material You](https://m3.material.io/) | 设计系统 |
| [Koin](https://insert-koin.io/) | 依赖注入 |
| [Room](https://developer.android.com/training/data-storage/room) | 本地数据库 |
| [DataStore](https://developer.android.com/topic/libraries/architecture/datastore) | 偏好存储 |
| [OkHttp](https://square.github.io/okhttp/) | HTTP 客户端 |
| [Ktor](https://ktor.io/) | 内嵌 Web 服务器 |
| [Coil](https://coil-kt.github.io/coil/) | 图片加载 |
| [kotlinx.serialization](https://github.com/Kotlin/kotlinx.serialization) | JSON 序列化 |
| [Navigation Compose](https://developer.android.com/develop/ui/compose/navigation) | 页面导航 |
| [Lucide Icons](https://composeicons.com/icon-libraries/lucide) | 图标库 |
| [QuickJS](https://github.com/nicholasgasior/quickjs-java) | 自定义 JS 搜索引擎 |
| [Supabase](https://supabase.com/) | 云端数据同步 |
| [高德地图 SDK](https://lbs.amap.com/) | 定位与附近搜索 |

---

## 🤝 贡献指南

欢迎提交 Pull Request！

> [!IMPORTANT]
> 以下 PR 将被拒绝：
> 1. 翻译相关变更（新增语言或更新翻译会增加后续维护负担）
> 2. 新增功能（本项目有自己的设计理念，不随意接受功能 PR）
> 3. AI 生成的大规模重构与变更

---

## 📄 许可证

本项目是 [RikkaHub](https://github.com/rikkahub/rikkahub) 的派生作品，遵循与上游一致的 **用户分段双重许可 (Segmented Dual Licensing)** 模式：

- **非商业 / 个人 / 教育 / 研究**，或 **用户总数不超过 10 人** 的组织 —— 遵循 [GNU AGPL v3](https://www.gnu.org/licenses/agpl-3.0.html)（含源代码公开义务）；
- 商业用途、用户超过 10 人，或希望免除 AGPL v3 义务 —— 需购买商业许可证（联系原作者 `re_dev@qq.com`）。

详见 [LICENSE](LICENSE)。
