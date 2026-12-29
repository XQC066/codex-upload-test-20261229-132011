package local.qingdan;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;

import local.qingdan.todo.R;

final class ReminderNotifications {
    private static final String NOTICE_CHANNEL = "task_notices";
    private static final String ALARM_CHANNEL = "task_ringing";
    private static final String FALLBACK_CHANNEL = "task_alarm_notice";
    private static final int INDIVIDUAL_ID = 101;
    static final int RINGING_ID = 102;
    static final String STOP = "local.qingdan.todo.STOP_RINGING";
    static final String SNOOZE = "local.qingdan.todo.SNOOZE_RINGING";
    static final AudioAttributes ALARM_AUDIO = new AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build();

    private ReminderNotifications() {}

    static NotificationManager manager(Context context) {
        return context.getSystemService(NotificationManager.class);
    }

    static boolean canNotify(Context context) {
        return manager(context).areNotificationsEnabled();
    }

    static boolean canFullScreen(Context context) {
        return Build.VERSION.SDK_INT < 34 || manager(context).canUseFullScreenIntent();
    }

    private static void createChannels(Context context) {
        NotificationManager manager = manager(context);
        if (manager.getNotificationChannel(NOTICE_CHANNEL) == null) {
            NotificationChannel ordinary = new NotificationChannel(
                NOTICE_CHANNEL, "待办通知", NotificationManager.IMPORTANCE_HIGH);
            ordinary.enableVibration(true);
            manager.createNotificationChannel(ordinary);
        }
        if (manager.getNotificationChannel(ALARM_CHANNEL) == null) {
            NotificationChannel alarm = new NotificationChannel(
                ALARM_CHANNEL, "持续响铃", NotificationManager.IMPORTANCE_HIGH);
            alarm.setSound(null, null);
            manager.createNotificationChannel(alarm);
        }
        if (manager.getNotificationChannel(FALLBACK_CHANNEL) == null) {
            NotificationChannel fallback = new NotificationChannel(
                FALLBACK_CHANNEL, "闹钟备用提醒", NotificationManager.IMPORTANCE_HIGH);
            fallback.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM), ALARM_AUDIO);
            fallback.enableVibration(true);
            manager.createNotificationChannel(fallback);
        }
    }

    static boolean canShowRingingControls(Context context) {
        if (!canNotify(context)) return false;
        createChannels(context);
        return manager(context).getNotificationChannel(ALARM_CHANNEL).getImportance()
            != NotificationManager.IMPORTANCE_NONE;
    }

    static PendingIntent openTask(Context context, String taskId) {
        Intent intent = new Intent(context, MainActivity.class).setAction(Intent.ACTION_VIEW)
            .setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (taskId != null) {
            intent.setData(new Uri.Builder().scheme("qingdan").authority("task").appendPath(taskId).build())
                .putExtra(ReminderBridge.EXTRA_TASK_ID, taskId);
        }
        return PendingIntent.getActivity(context, 0, intent,
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static void post(Context context, ReminderScheduler.Reminder reminder, boolean fallback) {
        if (!canNotify(context)) return;
        createChannels(context);
        Notification notification = new Notification.Builder(context,
            fallback ? FALLBACK_CHANNEL : NOTICE_CHANNEL)
            .setSmallIcon(R.drawable.ic_reminder)
            .setContentTitle(fallback ? "待办闹钟" : "待办提醒")
            .setContentText(reminder.title)
            .setStyle(new Notification.BigTextStyle().bigText(reminder.title))
            .setCategory(fallback ? Notification.CATEGORY_ALARM : Notification.CATEGORY_REMINDER)
            .setContentIntent(openTask(context, reminder.id))
            .setAutoCancel(true)
            .build();
        manager(context).notify(reminder.key(), INDIVIDUAL_ID, notification);
    }

    static void cancel(Context context, String key) {
        manager(context).cancel(key, INDIVIDUAL_ID);
    }

    static Notification ringing(Context context, String titles, boolean showFullScreen) {
        createChannels(context);
        Intent alarmScreen = new Intent(context, AlarmScreenActivity.class)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent screen = PendingIntent.getActivity(context, 0, alarmScreen,
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder builder = new Notification.Builder(context, ALARM_CHANNEL)
            .setSmallIcon(R.drawable.ic_reminder)
            .setContentTitle("待办闹钟")
            .setContentText(titles)
            .setStyle(new Notification.BigTextStyle().bigText(titles))
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(screen)
            .addAction(action(context, STOP, "停止"))
            .addAction(action(context, SNOOZE, "稍后 5 分钟"));
        if (Build.VERSION.SDK_INT >= 31) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        }
        if (showFullScreen && canFullScreen(context)) builder.setFullScreenIntent(screen, true);
        return builder.build();
    }

    private static Notification.Action action(Context context, String action, String label) {
        Intent intent = new Intent(context, ReminderReceiver.class).setAction(action);
        PendingIntent pending = PendingIntent.getBroadcast(context, 0, intent,
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Action.Builder(null, label, pending).build();
    }
}
