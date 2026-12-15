# 来信 2.4.3（182）语音候选包

APK SHA-256 `407ede7c16edfb5c0685d01420080308101f8921323b0f56d79d592f70b9b620`。包名与 2.4.2 一致，签名已比对。应用 Kotlin 独立编译成功，核对主源码没有遗漏。Gradle 组装跳过已完成的 app Kotlin 编译与 lint，首次超时后续跑成功。已检查 DEX 中存在 Timeline 和新设置文案，缺省不捆绑权重，旧意图开关已移除。

## 使用与范围

设置 → 语音消息与语气识别，开启附上语气与声音事件、按时间描述声音变化。基础转写继续使用 SenseVoice Small INT8。增强包由 CED Tiny、标签表和 Silero VAD 构成，共 6,791,946 字节。三个文件独立校验。仅在下载增强包后使用增强模型。VAD 缺失时按停顿与时长分段。只处理新语音，保留【语音】前缀。附加信息会随文字发给聊天模型，录音在本机处理。

SenseVoice 的情绪、声音事件和时间戳按片段处理。普通说话体现在正文，未知事件用不确定描述，不猜具体动机。增强模型采用 2.5 秒窗口、1.5 秒步长，输出选定常见事件，时间标记是窗口估计，不能确定声源归属。详细模式最多附 20 条变化。音高来自短时自相关，亮度用高频变化近似，软硬结合相对音量与亮度判断，粗糙感依据周期性下降估计，受语音内容、环境与麦克风影响。音色描述未经真人人群标定。细节模式关闭时只处理基础语气，完全关闭附加描述时仅发文字。静音、过短片段不发。

## 验证记录

用 Linux ARM64 的 sherpa-onnx 1.12.20 JNI 运行本轮 Kotlin 产物。CheckVoice.kt 基础 5 条、增强 8 条，两组存在重复。实测输出随包附带。中文和笑声拼接的 combo.wav 保留两段中文，增强模式将中间一段标为类别不确定。独立笑声样本既有正确识别也有与咳嗽混淆。60 秒重复拼接样本里「开放」有时转为「开饭」。转写仍可能遗漏语气词。基础模式有两段没有具体事件名。14 项语音与前缀检查、4 项声学和标签映射检查、46 项既有逻辑检查通过。未接入 Android 真机，未验证设备内耗时、录音与增强下载链路。没有用用户录音。呼吸声和沙哑感等没有单项真人准确率结论。

## 来源

- https://github.com/FunAudioLLM/SenseVoice
- https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17
- https://huggingface.co/k2-fsa/sherpa-onnx-ced-tiny-audio-tagging-2024-04-19
- https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx
- https://huggingface.co/spaces/FunAudioLLM/SenseVoice/tree/main/example
- https://huggingface.co/k2-fsa/sherpa-onnx-zipformer-small-audio-tagging-2024-04-15/tree/main/test_wavs
