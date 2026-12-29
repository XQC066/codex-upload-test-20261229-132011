package com.capture.chaoxing;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

public final class MainActivity extends Activity {
    static final String PREFS = "capture_preferences";
    static final String COUNT = "count";
    static final String TIMEOUT = "timeout";
    static final String OVERLAY_ENABLED = "overlay_enabled";
    static final String GENERAL_CAPTURE_ENABLED = "general_capture_enabled";
    static final int DEFAULT_COUNT = 20;
    static final int DEFAULT_TIMEOUT = 15;

    private static final int INK = Color.rgb(40, 26, 62);
    private static final int SECONDARY = Color.rgb(92, 76, 115);
    private static final int PURPLE = Color.rgb(99, 58, 180);
    private static final int PAPER = Color.rgb(247, 243, 255);
    private static final int BORDER = Color.rgb(231, 221, 248);
    private static final int PALE_PURPLE = Color.rgb(239, 231, 255);
    private EditText countInput;
    private EditText timeoutInput;
    private TextView serviceStatus;
    private Button serviceButton;
    private SharedPreferences prefs;
    private TextView overlayStatus;
    private Button overlayButton;
    private Switch generalCapture;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(PAPER);
        scroll.setClipToPadding(false);
        if (android.os.Build.VERSION.SDK_INT >= 35) {
            scroll.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets system = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout());
                view.setPadding(system.left, system.top, system.right, system.bottom);
                return insets;
            });
        }
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setPadding(dp(18), dp(18), dp(18), dp(24));
        scroll.addView(screen);

        addHero(screen);

        LinearLayout floatingWindow = card();
        add(screen, floatingWindow, 14);
        overlayStatus = text("", 19, INK);
        overlayStatus.setTypeface(null, Typeface.BOLD);
        floatingWindow.addView(overlayStatus);
        overlayButton = button("开启悬浮窗", true);
        add(floatingWindow, overlayButton, 10);
        overlayButton.setOnClickListener(view -> {
            boolean enabled = !prefs.getBoolean(OVERLAY_ENABLED, true);
            prefs.edit().putBoolean(OVERLAY_ENABLED, enabled).apply();
            updateOverlayControls();
            Toast.makeText(this, enabled ? "已开启，可切回要截图的应用" : "悬浮窗已关闭",
                    Toast.LENGTH_SHORT).show();
        });

        generalCapture = new Switch(this);
        generalCapture.setText("通用截图");
        generalCapture.setTextColor(INK);
        generalCapture.setTextSize(16);
        generalCapture.setMinHeight(dp(48));
        add(floatingWindow, generalCapture, 12);
        add(floatingWindow, text("在其他应用可以单次截图，也可以定位点击位置后自动截图。", 14, SECONDARY), 2);
        generalCapture.setOnCheckedChangeListener((view, checked) ->
                prefs.edit().putBoolean(GENERAL_CAPTURE_ENABLED, checked).apply());

        LinearLayout settings = card();
        add(screen, settings, 12);
        TextView settingsTitle = text("批量截图设置", 19, INK);
        settingsTitle.setTypeface(null, Typeface.BOLD);
        settings.addView(settingsTitle);

        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.HORIZONTAL);
        fields.setBaselineAligned(false);
        add(settings, fields, 10);
        countInput = field(fields, "每批截图（张）", prefs.getInt(COUNT, DEFAULT_COUNT), 0);
        timeoutInput = field(fields, "最长等待（秒）", prefs.getInt(TIMEOUT, DEFAULT_TIMEOUT), 8);
        add(settings, text("通用和学习通批量截图共用。到达最长等待时间也会保存。", 14, SECONDARY), 9);
        Button save = button("保存设置", false);
        add(settings, save, 12);
        save.setOnClickListener(view -> {
            if (persistSettings()) Toast.makeText(this, "设置已保存", Toast.LENGTH_SHORT).show();
        });

        LinearLayout access = card();
        add(screen, access, 12);
        serviceStatus = text("", 19, INK);
        serviceStatus.setTypeface(null, Typeface.BOLD);
        access.addView(serviceStatus);
        add(access, text("无障碍服务用于截图和自动点击。图片仅存手机相册。", 15, SECONDARY), 6);
        serviceButton = button("打开无障碍设置", true);
        add(access, serviceButton, 12);
        serviceButton.setOnClickListener(view -> {
            if (persistSettings()) startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        });

        setContentView(scroll);
    }

    private void addHero(LinearLayout screen) {
        LinearLayout hero = new LinearLayout(this);
        hero.setGravity(Gravity.CENTER_VERTICAL);
        hero.setPadding(dp(18), dp(6), dp(4), dp(7));
        GradientDrawable backdrop = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{Color.rgb(255, 250, 255), Color.rgb(222, 203, 251)});
        backdrop.setCornerRadius(dp(24));
        backdrop.setStroke(dp(1), BORDER);
        hero.setBackground(backdrop);

        LinearLayout heading = new LinearLayout(this);
        heading.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(getString(R.string.app_name), 25, INK);
        title.setTypeface(null, Typeface.BOLD);
        heading.addView(title);
        add(heading, text("通用截图 · 自测批量", 14, SECONDARY), 6);
        hero.addView(heading, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageView portrait = new ImageView(this);
        portrait.setImageResource(R.drawable.lumi_camera);
        portrait.setScaleType(ImageView.ScaleType.FIT_CENTER);
        portrait.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        hero.addView(portrait, new LinearLayout.LayoutParams(dp(112), dp(112)));
        add(screen, hero, 0);
    }

    @Override
    protected void onResume() {
        super.onResume();
        String enabled = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        ComponentName service = new ComponentName(this, CaptureService.class);
        boolean active = false;
        if (enabled != null) {
            for (String value : enabled.split(":")) {
                if (service.equals(ComponentName.unflattenFromString(value))) {
                    active = true;
                    break;
                }
            }
        }
        serviceStatus.setText(active ? "截图服务已开启" : "截图服务尚未开启");
        serviceButton.setText(active ? "管理无障碍服务" : "打开无障碍设置");
        generalCapture.setChecked(prefs.getBoolean(GENERAL_CAPTURE_ENABLED, false));
        updateOverlayControls();
    }

    private void updateOverlayControls() {
        boolean enabled = prefs.getBoolean(OVERLAY_ENABLED, true);
        overlayStatus.setText(enabled ? "悬浮窗已开启" : "悬浮窗已关闭");
        overlayButton.setText(enabled ? "关闭悬浮窗" : "开启悬浮窗");
    }

    private boolean persistSettings() {
        Integer count = readNumber(countInput, 1, 5000);
        Integer timeout = readNumber(timeoutInput, 2, 180);
        if (count == null || timeout == null) return false;
        prefs.edit().putInt(COUNT, count).putInt(TIMEOUT, timeout).apply();
        return true;
    }

    private Integer readNumber(EditText input, int min, int max) {
        try {
            int value = Integer.parseInt(input.getText().toString().trim());
            if (value >= min && value <= max) return value;
        } catch (NumberFormatException ignored) {
            // Treat blank and out-of-range input alike.
        }
        input.setError("请输入 " + min + " 到 " + max + " 之间的整数");
        return null;
    }

    private EditText field(LinearLayout fields, String label, int value, int inset) {
        LinearLayout field = new LinearLayout(this);
        field.setOrientation(LinearLayout.VERTICAL);
        field.setPadding(dp(10), dp(8), dp(10), dp(4));
        field.setBackground(shape(PAPER, dp(13)));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        params.setMarginStart(dp(inset));
        fields.addView(field, params);

        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setTextColor(INK);
        input.setTextSize(22);
        input.setTypeface(null, Typeface.BOLD);
        input.setId(View.generateViewId());
        input.setText(String.valueOf(value));
        input.setSelectAllOnFocus(true);
        TextView caption = text(label, 14, SECONDARY);
        caption.setLabelFor(input.getId());
        add(field, caption, 0);
        add(field, input, 2);
        return input;
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(15), dp(16), dp(14));
        GradientDrawable background = shape(Color.WHITE, dp(18));
        background.setStroke(dp(1), BORDER);
        card.setBackground(background);
        return card;
    }

    private Button button(String label, boolean primary) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(15);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(48));
        button.setStateListAnimator(null);
        button.setTextColor(primary ? Color.WHITE : PURPLE);
        GradientDrawable fill = shape(primary ? PURPLE : PALE_PURPLE, dp(12));
        int ripple = primary ? Color.argb(55, 255, 255, 255) : Color.argb(32, 99, 58, 180);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), fill, null));
        return button;
    }

    private TextView text(String label, int size, int color) {
        TextView view = new TextView(this);
        view.setText(label);
        view.setTextColor(color);
        view.setTextSize(size);
        view.setLineSpacing(dp(2), 1f);
        return view;
    }

    private void add(LinearLayout parent, View child, int marginTop) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(marginTop);
        parent.addView(child, params);
    }

    static GradientDrawable shape(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(radius);
        return shape;
    }

    private int dp(float size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }
}
