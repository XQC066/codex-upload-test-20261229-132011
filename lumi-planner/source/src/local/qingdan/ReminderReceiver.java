package local.qingdan;

import android.app.AlarmManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

public final class ReminderReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (ReminderNotifications.STOP.equals(action)) {
            AlarmRingingService.stopActive();
        } else if (ReminderNotifications.SNOOZE.equals(action)) {
            AlarmRingingService.snoozeActive();
        } else if (ReminderScheduler.DELIVER.equals(action)) {
            deliver(context, intent);
        } else if (DailyDigestScheduler.DELIVER.equals(action)) {
            DailyDigestScheduler.deliver(context, intent);
        } else if (Intent.ACTION_BOOT_COMPLETED.equals(action)
            || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
            || Intent.ACTION_TIME_CHANGED.equals(action)
            || Intent.ACTION_TIMEZONE_CHANGED.equals(action)
            || AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED.equals(action)) {
            ReminderScheduler.restore(context, true);
            DailyDigestScheduler.restore(context);
        }
    }

    private void deliver(Context context, Intent intent) {
        ReminderScheduler.Reminder reminder = ReminderScheduler.takeDue(
            context, intent.getStringExtra(ReminderScheduler.KEY),
            intent.getLongExtra(ReminderScheduler.WHEN, 0L));
        if (reminder == null) return;
        if (!reminder.isAlarm()) {
            ReminderNotifications.post(context, reminder, false);
            return;
        }
        if (!ReminderNotifications.canShowRingingControls(context)) {
            ReminderNotifications.post(context, reminder, true);
            return;
        }
        Intent service = new Intent(context, AlarmRingingService.class)
            .putExtra(ReminderScheduler.KEY, reminder.key())
            .putExtra(ReminderScheduler.WHEN, reminder.at);
        try {
            context.startForegroundService(service);
        } catch (RuntimeException error) {
            Log.w("QingdanReminders", "Foreground ringing is unavailable", error);
            ReminderNotifications.post(context, reminder, true);
        }
    }
}
