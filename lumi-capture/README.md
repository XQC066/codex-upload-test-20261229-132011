# Lumi 自动截图 1.0.7

这款 Android 应用最初用于给学习通已完成的自测回顾页批量截图。它也支持普通单张截图，以及定位翻页按钮后连续截图。截图和题号识别在手机上运行。

## 安装和使用

1. 下载 [Lumi 自动截图 APK](lumi-capture-1.0.7.apk)，安装到 Android 11 或以上的手机。
2. 打开应用，设置批次张数和等待时间，按应用提示启用对应的无障碍服务。
3. 进入学习通已完成自测的回顾页，在悬浮窗点「开始」。照片保存在相册的 `Pictures/学习通自测/` 下。
4. 在其他应用使用时，先在 Lumi 首页开启「通用截图」，再从悬浮窗选择单张截图或定位后启动批量截图。

详细操作、暂停后的处理方法和历史测试记录见 [安装和使用说明](source/安装和使用.md)。

## 从源码构建

源码及 Gradle Wrapper 位于 [source](source)。准备 JDK 17、Android SDK Platform 35 和 Build Tools 34.0.0，在 `source` 目录运行：

```powershell
.\gradlew.bat :app:assembleDebug
```

构建结果位于 `source/app/build/outputs/apk/debug/app-debug.apk`。macOS 或 Linux 下使用 `sh ./gradlew :app:assembleDebug`。

## 许可证

Lumi 自动截图的原创代码及文档采用 MIT 许可证。详见 [LICENSE](../LICENSE)。第三方组件（包括随 APK 分发的依赖）仍适用各自的许可条款。
