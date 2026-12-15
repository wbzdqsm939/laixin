# 来信 2.4.1（180）语音候选包

设置顶部的「语音消息与语气识别」提供下载、暂停、续传、清理与语气开关。模型文件和词表共 239,549,735 字节，存放在 noBackupFilesDir，换机后需重新下载。先访问 hf-mirror.com，再回退 huggingface.co，均按 SHA-256 校验。服务端不支持续传时会重新下载。下载期间建议保持来信运行。

用输入栏加号左侧按钮切换到按住说话。录音最长 60 秒，上滑取消，过短及静音不发。录音为 16 kHz 单声道 PCM WAV，每分钟约 1.92 MB。正文通过本地 SenseVoice 转写后提交。语气默认附在正文末尾，未知标签省略，关闭只影响新录音。识别可能出错。已有语音通话及其通知唤起的 ASR 仍沿用原服务设置。AI 朗读仍由 TTS 服务合成，气泡沿用工具所在位置。合成前显示估计时长，缺少时长的音频附件首次点击后获取时长。没有文字的普通音频附件未做反向转写。

## 验证范围

AI 模块 Gradle 编译成功。应用用 Gradle 的 Kotlin 参数加本轮文件和 sherpa jar 独立编译，退出码 0。组装排除已独立完成的 app Kotlin 任务和 lint，assembleRelease 成功，未做 clean 构建。APK 包名 me.rerere.orangechat，签名与 2.4.0 一致，解压完整，DEX 和 arm64 推理库已核对，未包含模型与词表。SHA-256 为 ecacf5350680ff20d3d1d14cc7ba7a933588ee82dd76fed4fc52411347c35872。

Linux ARM64 使用 sherpa-onnx 1.12.20 和相同模型运行 5.592 秒中文样本，识别到中文和 NEUTRAL 标签。镜像对分段请求返回 206。TestVoice 8 项断言及 WAV 格式检查通过。TestVoice 仅在 JVM 上隔离测试转换器，未调用服务商。另通过 46 项既有逻辑检查。无可用 Android 真机或模拟器。未验证设备上的麦克风、触摸取消、模型下载与加载、内存、两侧播放、主题像素效果、覆盖升级和完整联网请求。

## 运行库来源

- https://github.com/FunAudioLLM/SenseVoice
- https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17
- https://github.com/k2-fsa/sherpa-onnx/releases/download/v1.12.20/sherpa-onnx-1.12.20.aar 中的 classes.jar 和两份 arm64-v8a 动态库。许可证随变更包提供。