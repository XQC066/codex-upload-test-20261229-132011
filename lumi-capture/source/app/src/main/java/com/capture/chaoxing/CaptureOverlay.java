package com.capture.chaoxing;

import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

final class CaptureOverlay {
    private final CaptureService service;
    private final WindowManager manager;
    private final SharedPreferences prefs;
    private final int moveThreshold;
    private LinearLayout panel;
    private WindowManager.LayoutParams panelParams;
    private TextView status;
    private TextView detail;
    private TextView start;
    private TextView singleCapture;
    private TextView calibration;
    private TextView stop;
    private FrameLayout picker;
    private PageUi pickerPage;
    private boolean generalPicker;
    private boolean showPanel;
    private boolean hidePanel;

    CaptureOverlay(CaptureService service, SharedPreferences prefs) {
        this.service = service;
        this.prefs = prefs;
        manager = service.getSystemService(WindowManager.class);
        moveThreshold = ViewConfiguration.get(service).getScaledTouchSlop();
    }

    void render(boolean show, boolean hidden, BatchWorkflow batch, boolean showGeneral) {
        showPanel = show;
        hidePanel = hidden;
        if (!show && picker != null) dismissPicker();
        if (!show) {
            if (panel != null) panel.setVisibility(View.GONE);
            return;
        }
        if (panel == null) createPanel();
        panel.setVisibility(hidden || picker != null ? View.INVISIBLE : View.VISIBLE);
        boolean inProgress = batch != null && (batch.isActive() || batch.state() == BatchWorkflow.State.PAUSED);
        singleCapture.setVisibility(showGeneral && !inProgress ? View.VISIBLE : View.GONE);
        if (batch == null) {
            status.setText(R.string.app_name);
            setDetail(null);
            showStart(showGeneral);
            start.setVisibility(View.VISIBLE);
            stop.setVisibility(View.GONE);
            calibration.setVisibility(View.VISIBLE);
            return;
        }

        String progress = "已保存 " + batch.savedCount() + " / " + batch.limit();
        if (batch.forcedSaveCount() > 0) progress += " · 超时 " + batch.forcedSaveCount();
        status.setText(progress);
        if (batch.isActive()) {
            setDetail(switch (batch.state()) {
                case WAITING_LOAD -> batch.isManualCapturePending() ? "正在补拍当前画面" : "等待画面稳定";
                case SAVING -> (batch.lastSaveWasForced() ? "超时，正在保存" : "正在保存")
                        + (batch.savingQuestion() > 0 ? "第 " + batch.savingQuestion() + " 题" : "当前画面");
                case TAPPING -> showGeneral ? "准备点击定位点" : "准备翻到下一题";
                default -> null;
            });
            start.setVisibility(View.GONE);
            calibration.setVisibility(View.GONE);
            stop.setVisibility(View.VISIBLE);
        } else if (batch.state() == BatchWorkflow.State.PAUSED) {
            setDetail(batch.reason());
            start.setText(showGeneral ? "截当前页并继续" : "截当前题并继续");
            start.setOnClickListener(view -> service.resumeBatch());
            start.setVisibility(View.VISIBLE);
            stop.setVisibility(View.VISIBLE);
            calibration.setVisibility(View.VISIBLE);
        } else {
            setDetail(batch.reason());
            showStart(showGeneral);
            start.setVisibility(View.VISIBLE);
            stop.setVisibility(View.GONE);
            calibration.setVisibility(View.VISIBLE);
        }
    }

    private void showStart(boolean general) {
        start.setText(general ? "自动截图" : "开始");
        start.setOnClickListener(general ? view -> service.startGeneralBatch() : view -> service.startBatch());
    }

    void resetPosition() {
        dismissPicker();
        if (panel != null) {
            if (panel.isAttachedToWindow()) manager.removeViewImmediate(panel);
            panel = null;
        }
    }

    void close() {
        resetPosition();
    }

    private void createPanel() {
        panel = new LinearLayout(service);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(10), dp(5), dp(10), dp(7));
        panel.setBackground(MainActivity.shape(Color.rgb(20, 35, 56), dp(19)));
        panel.setElevation(dp(6));
        panel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        LinearLayout heading = new LinearLayout(service);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout portrait = new FrameLayout(service);
        portrait.setBackground(MainActivity.shape(Color.rgb(230, 214, 249), dp(18)));
        portrait.setClipToOutline(true);
        portrait.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        ImageView image = new ImageView(service);
        image.setImageResource(R.drawable.lumi_camera);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        portrait.addView(image, new FrameLayout.LayoutParams(dp(46), dp(46), Gravity.CENTER));
        heading.addView(portrait, new LinearLayout.LayoutParams(dp(36), dp(36)));
        status = text("", 14);
        status.setMinHeight(dp(27));
        status.setMaxWidth(dp(174));
        status.setGravity(Gravity.CENTER_VERTICAL);
        status.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(-2, -2);
        statusParams.leftMargin = dp(8);
        heading.addView(status, statusParams);
        heading.setOnTouchListener(new View.OnTouchListener() {
            private float downX;
            private float downY;
            private int initialX;
            private int initialY;
            private boolean dragging;

            @Override public boolean onTouch(View view, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN -> {
                        downX = event.getRawX();
                        downY = event.getRawY();
                        initialX = panelParams.x;
                        initialY = panelParams.y;
                        dragging = false;
                    }
                    case MotionEvent.ACTION_MOVE -> {
                        int dx = Math.round(event.getRawX() - downX);
                        int dy = Math.round(event.getRawY() - downY);
                        if (dragging || Math.abs(dx) > moveThreshold || Math.abs(dy) > moveThreshold) {
                            dragging = true;
                            Rect display = manager.getCurrentWindowMetrics().getBounds();
                            panelParams.x = clamp(initialX + dx, 0, display.width() - panel.getWidth());
                            panelParams.y = clamp(initialY + dy, dp(35), display.height() - panel.getHeight() - dp(28));
                            manager.updateViewLayout(panel, panelParams);
                        }
                    }
                    case MotionEvent.ACTION_UP -> {
                        if (!dragging) view.performClick();
                    }
                    default -> { }
                }
                return true;
            }
        });
        panel.addView(heading);
        detail = text("", 13);
        detail.setMaxWidth(dp(210));
        detail.setTextColor(Color.rgb(223, 234, 249));
        panel.addView(detail);
        LinearLayout row = new LinearLayout(service);
        row.setGravity(Gravity.CENTER_VERTICAL);
        panel.addView(row);
        start = action("开始", Color.rgb(47, 98, 198));
        singleCapture = action("截图", Color.rgb(112, 72, 169));
        stop = action("停止", Color.rgb(133, 55, 64));
        calibration = action("定位", Color.rgb(52, 68, 90));
        TextView close = action("关闭", Color.rgb(73, 80, 96));
        addAction(row, start, 0);
        addAction(row, singleCapture, dp(4));
        addAction(row, calibration, dp(4));
        addAction(row, stop, dp(4));
        addAction(row, close, dp(4));
        stop.setOnClickListener(view -> service.stopBatch());
        calibration.setOnClickListener(view -> service.chooseTapPoint());
        close.setOnClickListener(view -> service.disableOverlay());
        singleCapture.setOnClickListener(view -> service.captureCurrentScreen());
        panelParams = window(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT);
        Rect screen = manager.getCurrentWindowMetrics().getBounds();
        panelParams.x = dp(10);
        panelParams.y = Math.max(dp(40), Math.round(screen.height() * 0.23f));
        manager.addView(panel, panelParams);
    }

    private void setDetail(String value) {
        detail.setText(value == null ? "" : value);
        detail.setVisibility(value == null ? View.GONE : View.VISIBLE);
    }

    void syncPicker(PageUi page) {
        if (picker == null || page == null || page.windowId < 0) return;
        if (!pickerMatches(page)) dismissPicker();
    }

    private boolean pickerMatches(PageUi page) {
        return generalPicker ? page.matchesAppWindow(pickerPage) : page.matches(pickerPage);
    }

    void pickTapPoint(PageUi windowPage, boolean general) {
        if (picker != null) return;
        Rect page = windowPage.bounds;
        pickerPage = windowPage;
        generalPicker = general;
        if (panel != null) panel.setVisibility(View.INVISIBLE);
        picker = new FrameLayout(service);
        picker.setBackgroundColor(Color.argb(51, 14, 29, 50));
        String packageName = general ? windowPage.packageName : null;
        Point existing = tapPoint(page, packageName);
        Point point = existing != null ? existing : new Point(page.left + Math.round(page.width() * 0.68f),
                page.top + Math.round(page.height() * (general ? 0.55f : 0.93f)));
        int top = general ? page.top + 1 : page.top + Math.round(page.height() * 0.74f);
        int bottom = page.bottom - (general ? 1 : dp(12));
        View crosshair = new View(service) {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final int[] origin = new int[2];

            @Override protected void onDraw(Canvas canvas) {
                getLocationOnScreen(origin);
                float x = point.x - origin[0];
                float y = point.y - origin[1];
                paint.setStyle(Paint.Style.STROKE);
                for (int border = 0; border < 2; border++) {
                    paint.setColor(border == 0 ? Color.rgb(20, 35, 56) : Color.WHITE);
                    paint.setStrokeWidth(dp(border == 0 ? 5 : 2));
                    canvas.drawCircle(x, y, dp(15), paint);
                    canvas.drawLine(x - dp(23), y, x + dp(23), y, paint);
                    canvas.drawLine(x, y - dp(23), x, y + dp(23), paint);
                }
            }

            @Override public boolean onTouchEvent(MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN
                        || event.getActionMasked() == MotionEvent.ACTION_MOVE
                        || event.getActionMasked() == MotionEvent.ACTION_UP) {
                    point.x = clamp(Math.round(event.getRawX()), page.left + 1, page.right - 1);
                    point.y = clamp(Math.round(event.getRawY()), top, bottom);
                    invalidate();
                }
                if (event.getActionMasked() == MotionEvent.ACTION_UP) performClick();
                return true;
            }

            @Override public boolean performClick() {
                super.performClick();
                return true;
            }
        };
        picker.addView(crosshair, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout controls = new LinearLayout(service);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setPadding(dp(14), dp(10), dp(14), dp(10));
        controls.setBackground(MainActivity.shape(Color.rgb(20, 35, 56), dp(14)));
        TextView hint = text(general ? "点选或拖动准星，设置自动点击位置"
                : "把准星移到学习通「下一题」按钮上", 15);
        controls.addView(hint);
        LinearLayout actions = new LinearLayout(service);
        controls.addView(actions);
        TextView confirm = action("保存位置", Color.rgb(47, 98, 198));
        TextView cancel = action("取消", Color.rgb(52, 68, 90));
        addAction(actions, confirm, 0);
        addAction(actions, cancel, dp(6));
        cancel.setOnClickListener(view -> dismissPicker());
        confirm.setOnClickListener(view -> {
            if (!pickerMatches(PageUi.read(service))) {
                dismissPicker();
                Toast.makeText(service, "窗口已变化，请重新定位", Toast.LENGTH_SHORT).show();
                return;
            }
            String prefix = tapKeyPrefix(packageName);
            prefs.edit().putFloat(prefix + "tapX", (point.x - page.left) / (float) page.width())
                    .putFloat(prefix + "tapY", (point.y - page.top) / (float) page.height())
                    .putInt(prefix + "tapWidth", page.width()).putInt(prefix + "tapHeight", page.height()).apply();
            dismissPicker();
        });
        FrameLayout.LayoutParams position = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        position.topMargin = dp(60);
        picker.addView(controls, position);
        manager.addView(picker, window(-1, -1));
    }

    Point tapPoint(Rect page) {
        return tapPoint(page, null);
    }

    Point tapPoint(Rect page, String packageName) {
        String prefix = tapKeyPrefix(packageName);
        if (prefs.getInt(prefix + "tapWidth", 0) != page.width()
                || prefs.getInt(prefix + "tapHeight", 0) != page.height()) return null;
        float x = prefs.getFloat(prefix + "tapX", -1);
        float y = prefs.getFloat(prefix + "tapY", -1);
        if (x <= 0 || x >= 1 || y <= 0 || y >= 1 || (packageName == null && y < 0.73f)) return null;
        return new Point(page.left + Math.round(x * page.width()), page.top + Math.round(y * page.height()));
    }

    private static String tapKeyPrefix(String packageName) {
        return packageName == null ? "" : "general." + packageName + ".";
    }

    private void dismissPicker() {
        if (picker == null) return;
        if (picker.isAttachedToWindow()) manager.removeViewImmediate(picker);
        picker = null;
        pickerPage = null;
        if (panel != null) panel.setVisibility(showPanel ? (hidePanel ? View.INVISIBLE : View.VISIBLE) : View.GONE);
    }

    private WindowManager.LayoutParams window(int width, int height) {
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(width, height,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        return params;
    }

    private TextView action(String label, int background) {
        TextView item = text(label, 13);
        item.setGravity(Gravity.CENTER);
        item.setPadding(dp(8), 0, dp(8), 0);
        item.setMinHeight(dp(38));
        item.setBackground(MainActivity.shape(background, dp(10)));
        item.setFocusable(true);
        return item;
    }

    private void addAction(LinearLayout row, TextView item, int left) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        params.leftMargin = left;
        params.topMargin = dp(3);
        row.addView(item, params);
    }

    private TextView text(String label, int size) {
        TextView item = new TextView(service);
        item.setText(label);
        item.setTextSize(size);
        item.setTextColor(Color.WHITE);
        return item;
    }

    private int dp(float size) {
        return Math.round(size * service.getResources().getDisplayMetrics().density);
    }

    private static int clamp(int value, int low, int high) {
        return Math.max(low, Math.min(value, high));
    }
}
