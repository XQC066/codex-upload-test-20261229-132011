# 学习通自测回顾页模拟验收

本目录是独立测试工程，在专用 Android 模拟器上提供本地测试页。测试页采用与目标页面相同的包名，可模拟题号、题干、选项和「下一题」，也可隐藏标题和答案区域。

用 JDK 17、Gradle 8.7 和 API 35 构建测试 APK。从主工程目录运行：

```powershell
gradle -p tools/mock-review :app:assembleDebug
```

启动一个全新的安卓模拟器并记录 `adb devices` 显示的序列号。验收脚本需要 Python 3 和 Pillow。从主工程目录运行：

```powershell
python tools/mock-review/run_integration.py --serial emulator-5554 --capture-apk app/build/outputs/apk/debug/app-debug.apk --mock-apk tools/mock-review/app/build/outputs/apk/debug/app-debug.apk
```

脚本安装测试 APK 和截图 APK，在模拟器内启用无障碍服务，然后通过界面启动、停止和恢复任务。测试使用默认的每批 20 张和 15 秒等待上限。脚本用 `MediaStore` 核对文件名、张数及写入顺序，并通过独立的 PNG 色块检查画面题号、圆环、标题、答案区域和悬浮窗，再用日志核对实际点击的题号和次数。脚本收尾会恢复模拟器原有的无障碍设置。

可通过 `--cases` 选择场景。

- `fast` 连续保存 20 张并点击 19 次，`last` 验证最后一题保存后结束。
- `loading-start` 和 `delayed` 验证首题与后续题在圆环持续旋转时等待，圆环消失且画面稳定后保存。`blank` 验证圆环消失后稳定的空白题也可保存。`spinner-timeout` 验证一直转圈时按时保存当前画面并自动翻页。
- `no-answer` 和 `answer-disappears` 验证没有答案区域时也能开始并继续。`title-transient` 验证翻页后标题暂时消失时仍可保存。
- `no-flip`、`jump` 和 `retry` 分别验证重复题号、跳题和稳定的重试提示，均继续保存和点击。重复题号使用批次序号保留两张截图。
- `switch` 在第 499 题仍然转圈时返回系统桌面，重新打开原页面后点「截当前题并继续」。实际 PNG 保留圆环，而且应用在正常等待上限前点击了「下一题」。`stop` 验证手动停止后，即使内容加载也不会额外保存。
- `unknown`、`unknown-once`、`unknown-stable` 和 `unknown-load` 分别验证整批无题号、中途丢失题号、无题号且画面不变、无题号且一直转圈。`ocr-bad` 和 `ocr-unanchored` 验证 OCR 读出错误题号时继续截图，按实际画面核对题目。

可选的 `--cases ocr coordinate` 分别隐藏题号和「下一题」的无障碍节点，验证图片题号识别和手动定位点击。

可选的 `--cases overlay-close` 在批次运行中关闭悬浮窗，核对截图和实际点击停在第 498 题。重启截图应用和无障碍服务后，悬浮窗应保持关闭。回应用点「开启悬浮窗」后，应等到新的「开始」操作才截图，并把第 499、500 题写入一个新批次。

可选的 `--cases generic` 在默认关闭通用截图的全新模拟器上验证跨应用功能。脚本从 Lumi 首页开启「通用截图」，进入系统设置后点一次「截图」，核对 `Pictures/Lumi截图/通用截图/` 内新增一张 PNG。脚本将图片与同一系统设置页面的参考画面对比，并确认截图没有悬浮窗。它还检查 Lumi 首页不显示悬浮窗、等待时不会自动截图，以及从首页关闭和恢复悬浮窗时，系统设置与模拟自测页的悬浮窗同时停用和恢复。收尾时恢复通用截图开关进入测试前的状态。

可选的 `--cases generic-auto` 使用包名为 `com.capture.testreader` 的独立测试阅读器。脚本在 Lumi 首页启用通用截图、设置三张，从阅读器中定位「Next」后启动自动截图。它验证通用批次相册中生成 `0001.png`、`0002.png` 和 `0003.png`，三张图依次显示预期的页面且没有悬浮窗，全程只点击两次「Next」。测试结束后恢复截图张数和通用截图开关。构建阅读器并运行：

```powershell
gradle -p tools/mock-review :reader:assembleDebug
python tools/mock-review/run_integration.py --serial emulator-5554 --capture-apk app/build/outputs/apk/debug/app-debug.apk --mock-apk tools/mock-review/app/build/outputs/apk/debug/app-debug.apk --reader-apk tools/mock-review/reader/build/outputs/apk/debug/reader-debug.apk --cases generic-auto
```

将上述命令的场景改为 `generic-auto-switch` 可验证切回 Lumi 时暂停。测试在阅读器第 2 页持续变化时切走，检查没有新增截图或点击，再返回原窗口点击「截当前页并继续」，核对同一批次累计三张截图和两次翻页。

可以手动打开一个场景，例如 `adb shell am start -n com.chaoxing.mobile/.MockReviewActivity --es scenario blank --ei question 498`。通过 `--es control keep` 可回到当前题并维持加载状态，`--es control restore` 则立即显示已加载内容。
