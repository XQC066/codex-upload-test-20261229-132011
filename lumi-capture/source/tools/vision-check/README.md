# 截图样本复测

在项目根目录打开 PowerShell，准备 JDK 17 或更新版本，将 `java` 和 `javac` 加入 PATH。将命令末尾的两个路径替换为原始第 353 题加载中与加载完成的 JPG 文件，保持 1080 × 2376 分辨率。

```powershell
$visionClasses = Join-Path ([System.IO.Path]::GetTempPath()) ('chaoxing-vision-' + [guid]::NewGuid())
javac --release 17 -d $visionClasses `
  tools/vision-check/android/graphics/Bitmap.java `
  tools/vision-check/android/graphics/Rect.java `
  tools/vision-check/com/capture/chaoxing/PageVision.java `
  tools/vision-check/com/capture/chaoxing/Check.java
if ($LASTEXITCODE -ne 0) { throw '无法编译样本测试' }
java '-Djava.awt.headless=true' -cp $visionClasses com.capture.chaoxing.Check '加载中.jpg' '加载完成.jpg'
```

此处保留旧版布局识别测试，便于复现第 353 题的样本判定。

## 画面变化检测

新版 `ScreenStability` 检查题目区域是否仍在变化。以下测试使用合成画面，运行时无需提供图片文件。

```powershell
$stabilityClasses = Join-Path ([System.IO.Path]::GetTempPath()) ('chaoxing-stability-' + [guid]::NewGuid())
javac --release 17 -d $stabilityClasses `
  tools/vision-check/android/graphics/Bitmap.java `
  tools/vision-check/android/graphics/Rect.java `
  app/src/main/java/com/capture/chaoxing/ScreenStability.java `
  tools/vision-check/com/capture/chaoxing/StabilityCheck.java
if ($LASTEXITCODE -ne 0) { throw '无法编译画面变化测试' }
java '-Djava.awt.headless=true' -cp $stabilityClasses com.capture.chaoxing.StabilityCheck
```

通过时输出 29 条 `PASS`，覆盖被忽略的控件区域和轻微像素变化、题目内容及圆环变化、以及静止的加载指示。静止画面符合当前规则，即使画面还留有加载指示。
