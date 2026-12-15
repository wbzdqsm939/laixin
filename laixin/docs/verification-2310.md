# 来信 2.3.10（178）聊天生图测试版

设置 → 默认模型和提示词 → 生图模型。与图片生成页共享 imageGenerationModelId。点击配置服务商可添加图像类型的模型。OpenAI 兼容接口需要 /images/generations 返回 b64_json，Google 走 predict。筛选依赖配置，不能证明远端可用。

聊天 → ＋ → 聊天生图。每个助手单独授权，首次建议每次确认。聊天模型需支持工具调用。自主调用可能收费，尚无每日限制。长久会话入口已拆出。

Kotlin 编译超时，输出 3917 个类及模块元数据。组装跳过 app 和 ai 的 Kotlin 编译，复用产物，assembleRelease 成功。非完整干净构建。包名 me.rerere.orangechat，签名与 2.3.9 一致。APK 解压校验通过，DEX 对比未缺失旧顶层应用类。10 项 ImageFailure 与 9 项 Recall 本地检查通过。

待验收包括真机覆盖、空配置跳转与返回、审批期间更换服务商、实际计费接口、下载与分享、缓存回归。未实现临时链接下载、聊天改图或配额。后续按 laixin-roadmap.md 继续。

APK SHA-256 `355325d5774d7f9d35b8b889215698e99b02165bf5fe404b1de449c70b783448`。
