package com.capture.chaoxing;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.ContentValues;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.graphics.Point;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Toast;

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import java.io.IOException;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class CaptureService extends AccessibilityService {
    private static final long FRAME_INTERVAL = 670L;
    private static final long HIDE_DELAY = 105L;
    private static final long OCR_WAIT = 500L;
    private static final long STABLE_DURATION_MS = 1_200L;
    private static final long GENERAL_CAPTURE_TIMEOUT = 10_000L;
    private static final String GENERAL_ALBUM = "Pictures/Lumi截图/通用截图/";
    private static final String LEARNING_ALBUM = "Pictures/学习通自测/";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;
    private CaptureOverlay overlay;
    private TextRecognizer recognizer;
    private BatchWorkflow batch;
    private boolean generalBatch;
    private PageUi lastPage;
    private PageUi sessionPage;
    private PageUi generalPage;
    private String album;
    private long token;
    private long lastCaptureRequest = -FRAME_INTERVAL;
    private boolean busy;
    private boolean hiddenForCapture;
    private boolean destroyed;
    private ScreenStability.Snapshot stableReference;
    private long stableSince;
    private boolean serviceWasConnected;
    private boolean ocrInProgress;
    private int previousOcrQuestion;
    private int previousOcrTotal;
    private int lastNamedQuestion;

    private final Runnable refresh = this::refreshPage;
    private final Runnable nextFrame = this::requestFrame;
    private final Runnable generalWatchdog = () -> finishGeneralCapture("截图超时，请重试");
    private final SharedPreferences.OnSharedPreferenceChangeListener overlayPreferenceListener = (settings, key) -> {
        if (destroyed) return;
        if (MainActivity.OVERLAY_ENABLED.equals(key) && !overlayEnabled()) {
            if (batch != null) batch.stop();
            batch = null;
            generalBatch = false;
            cancelPipeline();
            overlay.close();
        } else if (MainActivity.OVERLAY_ENABLED.equals(key) || MainActivity.GENERAL_CAPTURE_ENABLED.equals(key)) {
            if (!generalCaptureEnabled()) {
                if (generalBatch) {
                    batch.stop();
                    batch = null;
                    generalBatch = false;
                    cancelPipeline();
                } else if (generalPage != null) {
                    cancelPipeline();
                }
            }
            refreshPage();
        }
    };
    private final Runnable watchdog = new Runnable() {
        @Override public void run() {
            if (batch == null || !batch.isActive()) return;
            batch.tick(now());
            if (!batch.isActive()) {
                cancelPipeline();
                render();
            } else {
                handler.postDelayed(this, 220);
            }
        }
    };

    @Override protected void onServiceConnected() {
        if (serviceWasConnected) return;
        serviceWasConnected = true;
        prefs = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE);
        overlay = new CaptureOverlay(this, prefs);
        prefs.registerOnSharedPreferenceChangeListener(overlayPreferenceListener);
        recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
        refreshPage();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (overlay == null || destroyed || !overlayEnabled()) return;
        String pkg = event.getPackageName() == null ? "" : event.getPackageName().toString();
        if (pkg.equals(getPackageName())) {
            if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                    && MainActivity.class.getName().equals(String.valueOf(event.getClassName()))) {
                lastPage = null;
                if (active()) pause(batchWindowChangedMessage());
                else render();
            }
            return;
        }
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || event.getEventType() == AccessibilityEvent.TYPE_WINDOWS_CHANGED
                || (PageUi.TARGET.equals(pkg) && event.getEventType() == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)) {
            if (!handler.hasCallbacks(refresh)) handler.postDelayed(refresh, 100);
        }
    }

    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        if (active()) pause("屏幕方向或布局发生变化，请返回原布局后继续");
        if (generalPage != null) finishGeneralCapture("屏幕布局发生变化，请重试");
        if (overlay != null) overlay.resetPosition();
        refreshPage();
    }

    @Override public void onInterrupt() {
        if (active()) pause("无障碍服务暂时中断");
        if (generalPage != null) finishGeneralCapture("无障碍服务暂时中断，请重试");
    }

    @Override public void onDestroy() {
        destroyed = true;
        cancelPipeline();
        handler.removeCallbacks(refresh);
        if (prefs != null) prefs.unregisterOnSharedPreferenceChangeListener(overlayPreferenceListener);
        if (overlay != null) overlay.close();
        if (recognizer != null) recognizer.close();
        io.shutdown();
        super.onDestroy();
    }

    void startBatch() {
        if (!overlayEnabled() || !canStartNewBatch()) return;
        PageUi page = PageUi.read(this);
        lastPage = page;
        if (!page.canStart() && !(page.target && overlay.tapPoint(page.bounds) != null)) {
            Toast.makeText(this, "请打开学习通已完成的自测回顾页", Toast.LENGTH_SHORT).show();
            render();
            return;
        }
        startBatch(page, false);
    }

    void startGeneralBatch() {
        if (!generalCaptureEnabled() || !canStartNewBatch()) return;
        PageUi page = PageUi.read(this);
        lastPage = page;
        if (!canCaptureGenerally(page)) {
            render();
            return;
        }
        if (overlay.tapPoint(page.bounds, page.packageName) == null) {
            Toast.makeText(this, "先点「定位」，设置当前应用中要点击的位置", Toast.LENGTH_SHORT).show();
            return;
        }
        startBatch(page, true);
    }

    private boolean canStartNewBatch() {
        if (generalPage != null || active()) return false;
        if (batch != null && batch.state() == BatchWorkflow.State.PAUSED) {
            Toast.makeText(this, "请继续或停止已暂停的批次，再开始新的批次", Toast.LENGTH_SHORT).show();
            return false;
        }
        return true;
    }

    private void startBatch(PageUi page, boolean general) {
        cancelPipeline();
        int count = prefs.getInt(MainActivity.COUNT, MainActivity.DEFAULT_COUNT);
        int timeout = prefs.getInt(MainActivity.TIMEOUT, MainActivity.DEFAULT_TIMEOUT);
        batch = new BatchWorkflow(count, timeout * 1000L, now());
        generalBatch = general;
        album = (general ? GENERAL_ALBUM : LEARNING_ALBUM) + "批次-"
                + new SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.ROOT).format(new Date()) + "/";
        sessionPage = page;
        lastNamedQuestion = 0;
        resetStability();
        beginPolling();
    }

    void resumeBatch() {
        resumeBatch(true);
    }

    private void resumeBatch(boolean retryIfUnavailable) {
        if (!overlayEnabled() || generalPage != null || batch == null || batch.state() != BatchWorkflow.State.PAUSED) return;
        PageUi page = PageUi.read(this);
        lastPage = page;
        if (page.windowId < 0 && retryIfUnavailable) {
            handler.postDelayed(() -> resumeBatch(false), 200);
            return;
        }
        boolean canResume = generalBatch ? generalCaptureEnabled() && matchesBatchWindow(page)
                : page.matches(sessionPage) || page.canStart();
        if (!canResume) {
            Toast.makeText(this, generalBatch ? "请回到启动批次时的原应用窗口"
                    : "请回到学习通自测回顾页后继续", Toast.LENGTH_SHORT).show();
            render();
            return;
        }
        if (generalBatch && overlay.tapPoint(page.bounds, page.packageName) == null) {
            Toast.makeText(this, "请先为当前应用重新定位", Toast.LENGTH_SHORT).show();
            return;
        }
        if (batch.resume(now())) {
            cancelPipeline();
            sessionPage = page;
            resetStability();
            beginPolling();
        }
    }

    void stopBatch() {
        if (batch == null) return;
        batch.stop();
        cancelPipeline();
        render();
    }

    void chooseTapPoint() {
        if (!overlayEnabled() || active() || generalPage != null) return;
        PageUi page = PageUi.read(this);
        if (canCaptureGenerally(page)) {
            overlay.pickTapPoint(page, true);
        } else if (page.target && !page.bounds.isEmpty()) {
            overlay.pickTapPoint(page, false);
        }
    }

    void disableOverlay() {
        prefs.edit().putBoolean(MainActivity.OVERLAY_ENABLED, false).apply();
    }

    void captureCurrentScreen() {
        if (!generalCaptureEnabled() || active() || busy) return;
        lastPage = PageUi.read(this);
        if (!canCaptureGenerally(lastPage)) {
            render();
            return;
        }
        generalPage = lastPage;
        busy = true;
        hiddenForCapture = true;
        render();
        long request = ++token;
        handler.postDelayed(generalWatchdog, GENERAL_CAPTURE_TIMEOUT);
        scheduleGeneralCapture(request);
    }

    private void scheduleGeneralCapture(long request) {
        long delay = Math.max(HIDE_DELAY, FRAME_INTERVAL - (now() - lastCaptureRequest));
        handler.postDelayed(() -> requestGeneralCapture(request), delay);
    }

    private void requestGeneralCapture(long request) {
        if (!isCurrentGeneral(request)) return;
        lastPage = PageUi.read(this);
        if (!isGeneralWindow(lastPage)) {
            finishGeneralCapture("当前应用或窗口已变化，请重试");
            return;
        }
        lastCaptureRequest = now();
        boolean windowCapture = Build.VERSION.SDK_INT >= 34;
        TakeScreenshotCallback callback = new TakeScreenshotCallback() {
            @Override public void onSuccess(ScreenshotResult result) {
                handleGeneralScreenshot(result, request, windowCapture);
            }

            @Override public void onFailure(int errorCode) {
                generalCaptureFailed(request, errorCode);
            }
        };
        try {
            if (windowCapture) {
                takeScreenshotOfWindow(lastPage.windowId, getMainExecutor(), callback);
            } else {
                takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), callback);
            }
        } catch (RuntimeException failure) {
            generalCaptureFailed(request, -1);
        }
    }

    private void handleGeneralScreenshot(ScreenshotResult result, long request, boolean windowCapture) {
        try (HardwareBuffer buffer = result.getHardwareBuffer()) {
            if (!isCurrentGeneral(request)) return;
            lastPage = PageUi.read(this);
            if (!isGeneralWindow(lastPage)) {
                finishGeneralCapture("当前应用或窗口已变化，请重试");
                return;
            }
            Bitmap image = copyScreenshot(result, buffer);
            if (image == null) {
                generalCaptureFailed(request, -1);
                return;
            }
            Rect bounds = windowCapture ? null : new Rect(lastPage.bounds);
            String fileName = "截图-" + new SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.ROOT)
                    .format(new Date()) + ".png";
            hiddenForCapture = false;
            render();
            writeImage(image, bounds, fileName, GENERAL_ALBUM, pending -> commitGeneralImage(pending, request));
        } catch (RuntimeException failure) {
            generalCaptureFailed(request, -1);
        }
    }

    private void generalCaptureFailed(long request, int code) {
        if (!isCurrentGeneral(request)) return;
        if (code == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
            scheduleGeneralCapture(request);
            return;
        }
        finishGeneralCapture(code == ERROR_TAKE_SCREENSHOT_SECURE_WINDOW
                ? "该页面启用了系统截图保护" : "系统截图失败（" + code + "）");
    }

    private boolean isGeneralWindow(PageUi page) {
        return page.matchesAppWindow(generalPage);
    }

    private boolean isCurrentGeneral(long request) {
        return !destroyed && token == request && generalPage != null && generalCaptureEnabled();
    }

    private void finishGeneralCapture(String message) {
        if (generalPage == null) return;
        cancelPipeline();
        refreshPage();
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private void commitGeneralImage(Uri pending, long request) {
        if (!isCurrentGeneral(request)) {
            removePending(pending);
            return;
        }
        finishGeneralCapture(pending != null && publishImage(pending)
                ? "截图已保存到相册" : "截图保存失败，请检查手机存储空间");
    }

    private boolean overlayEnabled() {
        return prefs.getBoolean(MainActivity.OVERLAY_ENABLED, true);
    }

    private boolean generalCaptureEnabled() {
        return overlayEnabled() && prefs.getBoolean(MainActivity.GENERAL_CAPTURE_ENABLED, false);
    }

    private boolean active() {
        return batch != null && batch.isActive();
    }

    private void beginPolling() {
        render();
        handler.removeCallbacks(watchdog);
        handler.post(watchdog);
        scheduleFrame();
    }

    private void refreshPage() {
        if (destroyed || overlay == null || !overlayEnabled()) return;
        lastPage = PageUi.read(this);
        if (active() && lastPage.windowId >= 0 && !matchesBatchWindow(lastPage)) {
            pause(batchWindowChangedMessage());
            return;
        }
        if (generalPage != null && hiddenForCapture && lastPage.windowId >= 0 && !isGeneralWindow(lastPage)) {
            finishGeneralCapture("当前应用或窗口已变化，请重试");
            return;
        }
        render();
    }

    private void render() {
        if (overlay == null || destroyed) return;
        boolean showBatch = overlayEnabled() && isBatchPage(lastPage);
        boolean showGeneral = !showBatch && canCaptureGenerally(lastPage);
        boolean showBatchState = (showBatch && !generalBatch) || (showGeneral && isGeneralBatchWindow(lastPage));
        overlay.syncPicker(lastPage);
        overlay.render(showBatch || showGeneral, hiddenForCapture, showBatchState ? batch : null, showGeneral);
    }

    private boolean isBatchPage(PageUi page) {
        boolean sessionRunning = active() || (batch != null && batch.state() == BatchWorkflow.State.PAUSED);
        return page != null && page.target && (!sessionRunning || !isGeneralBatchWindow(page)) && (page.canStart()
                || (sessionRunning && !generalBatch
                && (!generalCaptureEnabled() || page.matches(sessionPage))));
    }

    private boolean isGeneralBatchWindow(PageUi page) {
        return generalBatch && page != null && page.matchesAppWindow(sessionPage);
    }

    private boolean matchesBatchWindow(PageUi page) {
        return generalBatch ? isGeneralBatchWindow(page) : page.matches(sessionPage);
    }

    private String batchWindowChangedMessage() {
        return generalBatch ? "已离开批次启动时的应用窗口或屏幕布局已变化" : "已离开自测窗口或屏幕布局已变化";
    }

    private boolean canCaptureGenerally(PageUi page) {
        return generalCaptureEnabled() && page != null && page.appWindow && !page.bounds.isEmpty()
                && !getPackageName().equals(page.packageName) && !isBatchPage(page);
    }

    private void pause(String reason) {
        if (!active()) return;
        batch.pause(reason);
        cancelPipeline();
        render();
    }

    private void cancelPipeline() {
        token++;
        generalPage = null;
        busy = false;
        hiddenForCapture = false;
        handler.removeCallbacks(nextFrame);
        handler.removeCallbacks(watchdog);
        handler.removeCallbacks(generalWatchdog);
    }

    private void scheduleFrame() {
        if (!active() || busy) return;
        handler.removeCallbacks(nextFrame);
        long delay = Math.max(0, FRAME_INTERVAL - (now() - lastCaptureRequest) - HIDE_DELAY);
        handler.postDelayed(nextFrame, delay);
    }

    private void requestFrame() {
        if (!active() || busy) return;
        if (batch.state() != BatchWorkflow.State.WAITING_LOAD) return;
        lastPage = PageUi.read(this);
        if (!allowFrame(lastPage)) return;
        busy = true;
        hiddenForCapture = true;
        render();
        final long request = token;
        handler.postDelayed(() -> {
            if (!isCurrent(request)) return;
            PageUi current = PageUi.read(this);
            lastPage = current;
            if (!allowFrame(current)) return;
            long frameRequestedAt = now();
            lastCaptureRequest = frameRequestedAt;
            boolean windowCapture = generalBatch && Build.VERSION.SDK_INT >= 34;
            TakeScreenshotCallback callback = new TakeScreenshotCallback() {
                @Override public void onSuccess(ScreenshotResult result) {
                    handleScreenshot(result, current, request, frameRequestedAt, windowCapture);
                }

                @Override public void onFailure(int errorCode) {
                    captureFailed(request, errorCode);
                }
            };
            try {
                if (windowCapture) {
                    takeScreenshotOfWindow(current.windowId, getMainExecutor(), callback);
                } else {
                    takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), callback);
                }
            } catch (RuntimeException failure) {
                captureFailed(request, -1);
            }
        }, HIDE_DELAY);
    }

    private boolean allowFrame(PageUi page) {
        if (matchesBatchWindow(page)) return true;
        if (page.windowId < 0) {
            finishObservation();
        } else {
            pause(batchWindowChangedMessage());
        }
        return false;
    }

    private void captureFailed(long request, int code) {
        if (!isCurrent(request)) return;
        hiddenForCapture = false;
        busy = false;
        if (code == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
            render();
            scheduleFrame();
            return;
        }
        pause(code == ERROR_TAKE_SCREENSHOT_SECURE_WINDOW
                ? "该页面启用了系统截图保护" : "系统截图失败（" + code + "）");
    }

    private void handleScreenshot(ScreenshotResult result, PageUi before, long request, long frameRequestedAt,
                                  boolean windowCapture) {
        try (HardwareBuffer buffer = result.getHardwareBuffer()) {
            if (!isCurrent(request)) return;
            hiddenForCapture = false;
            PageUi after = PageUi.read(this);
            lastPage = after;
            render();
            if (!allowFrame(after)) return;
            Bitmap image = copyScreenshot(result, buffer);
            if (image == null) {
                captureFailed(request, -1);
                return;
            }
            if (generalBatch) {
                Rect pixels = windowCapture ? new Rect(0, 0, image.getWidth(), image.getHeight()) : after.bounds;
                observeBatchFrame(image, pixels, 0, 0, 0, request, frameRequestedAt);
            } else if (before.question != 0 && after.question != 0) {
                boolean consistent = before.question == after.question && before.total == after.total;
                processFrame(image, after, consistent ? after.question : 0, consistent ? after.total : 0,
                        consistent, request, frameRequestedAt);
            } else if (batch.isManualCapturePending()) {
                processFrame(image, after, 0, 0, false, request, frameRequestedAt);
            } else {
                readCounter(image, after, request, frameRequestedAt);
            }
        } catch (RuntimeException failure) {
            captureFailed(request, -1);
        }
    }

    private static Bitmap copyScreenshot(ScreenshotResult result, HardwareBuffer buffer) {
        Bitmap wrapped = Bitmap.wrapHardwareBuffer(buffer, result.getColorSpace());
        if (wrapped == null) return null;
        try {
            return wrapped.copy(Bitmap.Config.ARGB_8888, false);
        } finally {
            wrapped.recycle();
        }
    }

    private void readCounter(Bitmap image, PageUi page, long request, long frameRequestedAt) {
        Rect header = new Rect(page.bounds.left + Math.round(page.bounds.width() * 0.12f),
                page.bounds.top + Math.round(page.bounds.height() * 0.06f),
                page.bounds.left + Math.round(page.bounds.width() * 0.66f),
                page.bounds.top + Math.round(page.bounds.height() * 0.18f));
        if (ocrInProgress || !header.intersect(0, 0, image.getWidth(), image.getHeight())) {
            processFrame(image, page, 0, 0, false, request, frameRequestedAt);
            return;
        }
        Bitmap crop = Bitmap.createBitmap(image, header.left, header.top, header.width(), header.height());
        Runnable fallback = () -> processFrame(image, page, 0, 0, false, request, frameRequestedAt);
        ocrInProgress = true;
        handler.postDelayed(fallback, OCR_WAIT);
        try {
            recognizer.process(InputImage.fromBitmap(crop, 0)).addOnCompleteListener(getMainExecutor(), task -> {
                crop.recycle();
                ocrInProgress = false;
                if (!handler.hasCallbacks(fallback)) return;
                handler.removeCallbacks(fallback);
                int[] found = null;
                if (isCurrent(request) && task.isSuccessful()) {
                    for (String line : task.getResult().getText().split("\\R")) {
                        int[] counter = PageUi.counter(line);
                        if (counter == null) continue;
                        if (found != null && (found[0] != counter[0] || found[1] != counter[1])) {
                            found = null;
                            break;
                        }
                        found = counter;
                    }
                }
                int number = found == null ? 0 : found[0];
                int total = found == null ? 0 : found[1];
                boolean repeated = number == previousOcrQuestion && total == previousOcrTotal;
                if (isCurrent(request)) {
                    previousOcrQuestion = number;
                    previousOcrTotal = total;
                }
                int trustedNumber = repeated && number > lastNamedQuestion ? number : 0;
                processFrame(image, page, trustedNumber, trustedNumber == 0 ? 0 : total,
                        false, request, frameRequestedAt);
            });
        } catch (RuntimeException failure) {
            crop.recycle();
            ocrInProgress = false;
            handler.removeCallbacks(fallback);
            fallback.run();
        }
    }

    private void processFrame(Bitmap image, PageUi page, int question, int total, boolean nativeCounter, long request,
                              long frameRequestedAt) {
        if (!isCurrent(request)) {
            image.recycle();
            return;
        }
        PageUi current = PageUi.read(this);
        lastPage = current;
        if (!allowFrame(current)) {
            image.recycle();
            return;
        }
        if (current.question != 0 && question != 0
                && (current.question != question || current.total != total)) {
            question = 0;
            total = 0;
            nativeCounter = false;
        }
        int verifiedTotal = nativeCounter && current.nextButton == null ? total : 0;
        observeBatchFrame(image, page.bounds, question, total, verifiedTotal, request, frameRequestedAt);
    }

    private void observeBatchFrame(Bitmap image, Rect bounds, int question, int total, int verifiedTotal,
                                   long request, long frameRequestedAt) {
        boolean stable = !batch.isManualCapturePending()
                && screenIsStable(image, bounds, frameRequestedAt);
        BatchWorkflow.Action action = batch.observe(question, verifiedTotal, true, stable, frameRequestedAt);
        if (action == BatchWorkflow.Action.SAVE) {
            int confirmedQuestion = batch.savingQuestion();
            int namedQuestion = confirmedQuestion > lastNamedQuestion ? confirmedQuestion : 0;
            String fileName = generalBatch
                    ? String.format(Locale.ROOT, "%04d.png", batch.savingIndex())
                    : namedQuestion == 0
                    ? String.format(Locale.ROOT, "批次第%04d张.png", batch.savingIndex())
                    : String.format(Locale.ROOT, "%0" + Math.max(3, String.valueOf(total).length())
                            + "d.png", namedQuestion);
            saveImage(image, new Rect(bounds), fileName, namedQuestion, request);
        } else {
            image.recycle();
            finishObservation();
        }
    }

    private boolean screenIsStable(Bitmap image, Rect bounds, long capturedAt) {
        ScreenStability.Snapshot snapshot;
        try {
            snapshot = ScreenStability.inspect(image, bounds);
        } catch (RuntimeException failure) {
            snapshot = null;
        }
        if (snapshot == null || !snapshot.similarTo(stableReference)) {
            stableReference = snapshot;
            stableSince = capturedAt;
            return false;
        }
        return capturedAt - stableSince >= STABLE_DURATION_MS;
    }

    private void finishObservation() {
        busy = false;
        hiddenForCapture = false;
        if (!active()) cancelPipeline();
        render();
        scheduleFrame();
    }

    private void resetStability() {
        stableReference = null;
        stableSince = 0;
        previousOcrQuestion = 0;
        previousOcrTotal = 0;
    }

    private void saveImage(Bitmap image, Rect bounds, String fileName, int namedQuestion, long request) {
        render();
        writeImage(image, bounds, fileName, album, pending -> commitImage(pending, namedQuestion, request));
    }

    /** Writes an unpublished PNG and gives ownership of the pending row to the caller on the main thread. */
    private void writeImage(Bitmap image, Rect bounds, String fileName, String path, Consumer<Uri> onWritten) {
        io.execute(() -> {
            Uri pending = null;
            Bitmap output = image;
            try {
                if (bounds != null) {
                    if (!bounds.intersect(0, 0, image.getWidth(), image.getHeight())) {
                        throw new IOException("截取范围为空");
                    }
                    output = Bitmap.createBitmap(image, bounds.left, bounds.top, bounds.width(), bounds.height());
                }
                ContentValues item = new ContentValues();
                item.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
                item.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
                item.put(MediaStore.Images.Media.RELATIVE_PATH, path);
                item.put(MediaStore.Images.Media.IS_PENDING, 1);
                pending = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, item);
                if (pending == null) throw new IOException("创建相册记录失败");
                try (OutputStream stream = getContentResolver().openOutputStream(pending, "w")) {
                    if (stream == null || !output.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                        throw new IOException("写入 PNG 失败");
                    }
                    stream.flush();
                }
                Uri saved = pending;
                handler.post(() -> onWritten.accept(saved));
            } catch (IOException | RuntimeException failure) {
                removePending(pending);
                handler.post(() -> onWritten.accept(null));
            } finally {
                if (output != image) output.recycle();
                image.recycle();
            }
        });
    }

    private void commitImage(Uri uri, int namedQuestion, long request) {
        if (!isCurrent(request) || batch.state() != BatchWorkflow.State.SAVING) {
            removePending(uri);
            return;
        }
        if (generalBatch) {
            lastPage = PageUi.read(this);
            if (!matchesBatchWindow(lastPage)) {
                removePending(uri);
                pause(batchWindowChangedMessage());
                return;
            }
        }
        batch.tick(now());
        if (!batch.isActive()) {
            removePending(uri);
            finishObservation();
            return;
        }
        if (uri == null || !publishImage(uri)) {
            pause("截图保存失败，请检查手机存储空间");
            return;
        }
        if (namedQuestion > 0) lastNamedQuestion = namedQuestion;
        resetStability();
        BatchWorkflow.Action action = batch.saved(now());
        busy = false;
        if (action != BatchWorkflow.Action.TAP_NEXT) {
            cancelPipeline();
            render();
            return;
        }
        tapNext();
    }

    private boolean publishImage(Uri uri) {
        try {
            ContentValues published = new ContentValues();
            published.put(MediaStore.Images.Media.IS_PENDING, 0);
            if (getContentResolver().update(uri, published, null, null) == 1) return true;
        } catch (RuntimeException ignored) {
            // Unpublished images are cleaned up below.
        }
        removePending(uri);
        return false;
    }

    private void removePending(Uri uri) {
        if (uri == null) return;
        try {
            getContentResolver().delete(uri, null, null);
        } catch (RuntimeException ignored) {
            // MediaStore removes expired pending rows automatically.
        }
    }

    private void tapNext() {
        busy = true;
        hiddenForCapture = true;
        render();
        long request = token;
        handler.postDelayed(() -> dispatchNext(request), HIDE_DELAY);
    }

    private void dispatchNext(long request) {
        if (!isCurrent(request) || batch.state() != BatchWorkflow.State.TAPPING) return;
        batch.tick(now());
        if (!batch.isActive()) {
            finishObservation();
            return;
        }
        PageUi current = PageUi.read(this);
        lastPage = current;
        if (current.windowId < 0) {
            handler.postDelayed(() -> dispatchNext(request), 150);
            return;
        }
        if (!matchesBatchWindow(current)) {
            pause(batchWindowChangedMessage());
            return;
        }
        Rect currentButton = current.nextButton;
        if (!generalBatch && currentButton == null && current.nextDisabled) {
            batch.finishWithoutNext();
            finishObservation();
            return;
        }
        Point tap;
        if (generalBatch) {
            tap = overlay.tapPoint(current.bounds, current.packageName);
        } else if (currentButton == null) {
            tap = overlay.tapPoint(current.bounds);
        } else {
            tap = new Point(currentButton.centerX(), currentButton.centerY());
        }
        if (tap == null) {
            pause(generalBatch ? "当前应用的点击位置已失效，请重新定位后继续"
                    : "找不到「下一题」。可点「定位」设置按钮位置，再补拍并继续");
            return;
        }
        Path path = new Path();
        path.moveTo(tap.x, tap.y);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 65)).build();
        try {
            boolean dispatched = dispatchGesture(gesture, new GestureResultCallback() {
                @Override public void onCompleted(GestureDescription gestureDescription) {
                    completeTap(request, true);
                }

                @Override public void onCancelled(GestureDescription gestureDescription) {
                    completeTap(request, false);
                }
            }, handler);
            if (!dispatched) completeTap(request, false);
        } catch (RuntimeException failure) {
            completeTap(request, false);
        }
    }

    private void completeTap(long request, boolean succeeded) {
        if (!isCurrent(request) || batch.state() != BatchWorkflow.State.TAPPING) return;
        batch.tapDispatched(succeeded, now());
        hiddenForCapture = false;
        finishObservation();
    }

    private boolean isCurrent(long request) {
        return !destroyed && token == request && overlayEnabled() && active()
                && (!generalBatch || generalCaptureEnabled());
    }

    private static long now() {
        return SystemClock.elapsedRealtime();
    }
}
