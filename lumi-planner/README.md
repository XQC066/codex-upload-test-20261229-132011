# Lumi 日程 2.3.1

Lumi 日程是一款 Android 日程与待办应用，支持管理当天待办和长期任务、设置提醒，以及使用 AI 从文字或录音整理日程。2.3.1 版支持通过 DeepSeek 进行录音转写，需要在应用内配置自己的 API Key。

## 安装和使用

1. 在 GitHub 中打开 [Lumi 日程 APK](lumi-planner-2.3.1.apk)，下载到 Android 8.0 或以上的手机并安装。
2. 打开 Lumi 日程，新建待办或长期任务。使用提醒时按手机提示授权。
3. 使用 AI 整理时，在应用设置中配置 API。使用录音功能时按需授权麦克风。

## 从源码构建

源码在 [source](source)。原构建脚本在 Windows 上运行，需要 Python 3、JDK 17、Android SDK Platform 35 和包含 `aapt2.exe`、`zipalign.exe`、`lib/d8.jar`、`lib/apksigner.jar` 的 Android Build Tools。

按脚本的目录约定，把 Build Tools 放在 `lumi-planner/sdk/android-15/`，把 Platform 35 的 `android.jar` 放在 `lumi-planner/sdk/android-35/`。在 `source` 目录运行：

```powershell
python .\build.py 'C:\路径\到\JDK\bin'
```

构建产物在 `source/build/qingdan.apk`。构建脚本首次运行会生成本地签名。自行构建的 APK 若使用不同签名，无法覆盖安装仓库中发布的 APK。

## 许可证

Lumi 日程的原创代码及文档采用 MIT 许可证。详见 [LICENSE](../LICENSE)。第三方组件（包括随 APK 分发的依赖）仍适用各自的许可条款。
