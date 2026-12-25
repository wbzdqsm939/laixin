# 来信 · Inkwell 原包发布

只分发已经本地验收的 APK，不运行 Gradle、不签名、不上传签名库。源码推送不会触发发布，不需要把安装包或赞赏图存入 Git。该工具只面向 `wbzdqsm939/laixin`，同时核对仓库 ID、名称、默认分支和清单指定的可见性，不改变仓库设置。公开分发前应另行核实上游许可、对应源码可获取性及个人收款信息展示范围。

## 维护者操作

需要 Python 3.11+、Git、Android SDK Build Tools（`ANDROID_HOME` 或 `ANDROID_SDK_ROOT`）及已登录的 GitHub CLI。发布账号在目标仓库需有 Contents 读写权限。Git 的 SSH 部署密钥不替代发行 API 授权。仅在可信本机登录，不要把验证码、令牌、签名文件放入聊天、脚本、提交或日志。

1. 将签名成品留在 Git 工作树外。在已批准版本的 JSON 清单记录版本号、版本代码、验收源码完整提交、字节数、SHA-256、变更条目与安装说明。请依据独立的验收结果填写，而不是在上传时自动接受新摘要。原图与放大图保持在已忽略的 `laixin/app/src/release/assets/support/` 下。
2. 以公开的 2.5.15 为例，在仓库根目录执行下列命令。前两条只做离线测试和本地核验。最后一条将公开分发含赞赏图的 APK，仅在批准该版本后运行。公开发布必须同时满足清单中 `"visibility": "public"`、命令行 `--public` 及仓库实际公开。旧清单默认 `private`，私有发行不得带 `--public`。

```bash
python3 -B -m unittest discover -s laixin/tools/release -p 'test_*.py'
python3 -B laixin/tools/release/publish.py 2.5.15 /workspace/Inkwell-v2.5.15-arm64.apk --notes
# 仅在确认原包、版本和发布范围后：
python3 -B laixin/tools/release/publish.py 2.5.15 /workspace/Inkwell-v2.5.15-arm64.apk --publish --public --receipt
```

3. 发布时核对目标权限、可见性、主分支历史与标签。匹配的草稿可续用；没有草稿才创建。发布器只添加缺失的原包，先从 GitHub 回读整份附件，比对大小和 SHA-256，再确认草稿与可见性，最后发布并读取发行记录、标签和附件 ID。标签指向清单中的应用源码，不是后来添加工具的提交。不会强推、覆盖、删除附件或修改其他发行版。
4. 网络中断时可重跑相同命令；已完成上传的匹配附件只回读，不重传。若 `starter` 状态、标签冲突、多余附件或摘要不符，停止并人工检查。在发布请求后断网，先核对远端状态，再决定是否重试。发布到私有仓库不等于公众可以下载。
