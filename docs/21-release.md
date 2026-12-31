# Android 构建和发布

日常开发在 `dev` 上提交并推送。普通分支推送只在 `main` 上触发构建。准备发布时把已验证的提交合入 `main` 并推送，再按下方步骤发布版本。若 `dev` 已有面向 `main` 的拉取请求，更新该请求也会触发检查。

[Android 工作流](../.github/workflows/android.yml) 在推送到 `main`、向 `main` 提交 PR 或手动运行时，使用 JDK 21 和 Android SDK 37.0。它运行文档与发布脚本检查、单元测试和 Lint，编译设备测试并构建 Release APK。测试报告保留 7 天。设备交互测试需另行在模拟器执行。原版 APK 和 DEX 索引只保留在本地，CI 使用 `scripts/check.py --source-only`。

## 发布一个版本

本仓库为私有分发。为延续测试设备的覆盖安装能力，Release 构建关闭调试开关，在维护者机器上沿用原有 Android 调试证书签名。请妥善保存原密钥，避免在另一台电脑重新生成。若要面向公众分发，应另行规划正式签名和现有用户迁移。

1. 在 `app/build.gradle` 递增 `versionCode`，更新 `versionName`，同步 README 和 `releases/v版本号.md`。
2. 将改动提交并推送到 `origin/main`，确认工作区干净。使用安装了 Build Tools 37.0.0、已配置 JDK 21 和 GitHub CLI 的原签名电脑。
3. 执行下方命令。脚本构建本地 APK 并校验签名，上传为 Release 草稿，将文件的 SHA-256 写入附注标签后推送。只有签名后的 APK 会上传到草稿。

```sh
python3 scripts/release.py publish
```

也可以不用本机 GitHub CLI。先执行 `python3 scripts/release.py prepare`，在 GitHub 新建 Release 草稿。标签填写脚本输出的 `vX.Y.Z`，目标选择 `main`，标题为 ShareRR 和版本号，正文使用对应发布说明。仅上传 `build/publication/ShareRR-X.Y.Z.apk` 并保存草稿，再执行 `python3 scripts/release.py tag`。本地依赖已缓存时，构建命令可加 `--offline`。

## 发布前的检查

推送 `vX.Y.Z` 后，Actions 会重新执行构建和测试。在独立的发布任务中，脚本检查标签、草稿附件、SHA-256、应用 ID、版本名、版本号、调试标记、签名证书和 APK 对齐。校验通过后，上传同名 `.sha256` 文件并发布草稿。云端编译的未签名 APK 仅用于验证构建和版本。发布附件来自本机，不需要向 GitHub 配置 Android 私钥。

已正式发布的版本不会覆盖。网络故障后可在 Actions 重跑原任务。若标签已推送而草稿缺少附件，补齐原始文件后再重跑。若源代码或安装包发生变化，递增版本再发布。下载 APK 与校验文件到同一目录后，可执行以下命令核验。

```sh
shasum -a 256 -c ShareRR-0.8.15.apk.sha256
```
