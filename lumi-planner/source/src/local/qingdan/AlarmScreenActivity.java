package local.qingdan;

import android.app.Activity;
import android.app.PendingIntent;
import android.graphics.Color;
import android.graphics.Insets;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import local.qingdan.todo.R;

public final class AlarmScreenActivity extends Activity {
    private static final int PAPER = Color.rgb(247, 244, 251);
    private static final int INK = Color.rgb(39, 28, 55);
    private static final int ACCENT = Color.rgb(92, 62, 145);
    private TextView taskTitles;

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }

        ScrollView root = new ScrollView(this);
        root.setFillViewport(true);
        root.setBackgroundColor(PAPER);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER);
        content.setPadding(dp(28), dp(24), dp(28), dp(24));
        root.addView(content, new ScrollView.LayoutParams(-1, -1));

        TextView heading = new TextView(this);
        heading.setText("待办闹钟");
        heading.setTextSize(28);
        heading.setTextColor(ACCENT);
        heading.setGravity(Gravity.CENTER);
        content.addView(heading, new LinearLayout.LayoutParams(-1, -2));
        taskTitles = new TextView(this);
        taskTitles.setTextSize(21);
        taskTitles.setTextColor(INK);
        taskTitles.setGravity(Gravity.CENTER);
        taskTitles.setPadding(0, dp(12), 0, dp(24));
        content.addView(taskTitles, new LinearLayout.LayoutParams(-1, -2));
        addButton(content, "停止响铃", AlarmRingingService::stopActive);
        addButton(content, "稍后 5 分钟", AlarmRingingService::snoozeActive);
        addButton(content, getString(R.string.open_app, getString(R.string.app_name)), () -> {
            try {
                ReminderNotifications.openTask(this, AlarmRingingService.currentTaskId()).send();
            } catch (PendingIntent.CanceledException ignored) {
                finish();
            }
        });
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                return WindowInsets.CONSUMED;
            });
            root.requestApplyInsets();
        }
    }

    private void addButton(LinearLayout parent, String label, Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setMinHeight(dp(52));
        button.setOnClickListener(view -> action.run());
        parent.addView(button, new LinearLayout.LayoutParams(-1, -2));
    }

    private int dp(int size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }

    private void updateScreen() {
        if (AlarmRingingService.isRinging()) taskTitles.setText(AlarmRingingService.currentTitles());
        else finish();
    }

    @Override
    public void onResume() {
        super.onResume();
        AlarmRingingService.setScreenListener(this::updateScreen);
        updateScreen();
    }

    @Override
    public void onPause() {
        AlarmRingingService.setScreenListener(null);
        super.onPause();
    }
}
