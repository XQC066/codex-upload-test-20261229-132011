package local.qingdan;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.widget.Toast;
import local.qingdan.todo.R;

import org.json.JSONException;
import org.json.JSONObject;

public final class ReminderBridge {
    public static final String EXTRA_TASK_ID = "qingdan.task_id";
    public static final String EXTRA_OPEN_TODAY = "qingdan.open_today";
    private final Activity activity;

    public ReminderBridge(Activity activity) {
        this.activity = activity;
    }

    @JavascriptInterface
    public String sync(String entriesJson) {
        return statusJson(ReminderScheduler.sync(activity.getApplicationContext(), entriesJson));
    }

    @JavascriptInterface
    public String syncDailyDigest(String entriesJson) {
        return statusJson(DailyDigestScheduler.sync(activity.getApplicationContext(), entriesJson));
    }

    @JavascriptInterface
    public String status() {
        return statusJson(true);
    }

    @JavascriptInterface
    public void requestNotifications() {
        activity.runOnUiThread(() -> {
            if (Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                activity.requestPermissions(new String[] { Manifest.permission.POST_NOTIFICATIONS }, 620);
            } else {
                openNotificationSettings();
            }
        });
    }

    @JavascriptInterface
    public void openNotificationSettings() {
        open(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, activity.getPackageName()));
    }

    @JavascriptInterface
    public void openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT >= 31) {
            open(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri()));
        }
    }

    @JavascriptInterface
    public void openFullScreenSettings() {
        if (Build.VERSION.SDK_INT >= 34) {
            open(new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, packageUri()));
        }
    }

    private Uri packageUri() {
        return Uri.parse("package:" + activity.getPackageName());
    }

    private void open(Intent intent) {
        activity.runOnUiThread(() -> {
            try {
                activity.startActivity(intent);
            } catch (ActivityNotFoundException | SecurityException error) {
                String message = activity.getString(R.string.manage_reminder_permissions,
                    activity.getString(R.string.app_name));
                Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private String statusJson(boolean success) {
        try {
            return new JSONObject()
                .put("exact", ReminderScheduler.canScheduleExact(activity))
                .put("notifications", ReminderNotifications.canNotify(activity))
                .put("fullScreen", ReminderNotifications.canFullScreen(activity))
                .put("ringing", AlarmRingingService.isRinging())
                .put("success", success)
                .toString();
        } catch (JSONException error) {
            return "{\"success\":false}";
        }
    }
}
