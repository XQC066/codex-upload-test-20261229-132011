package local.qingdan;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Log;

import local.qingdan.todo.R;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class DailyDigestScheduler {
    static final String DELIVER = "local.qingdan.todo.DELIVER_DAILY_DIGEST";
    private static final String TAG = "QingdanDailyDigest";
    private static final String CHANNEL = "daily_todo_digest";
    private static final String WHEN = "digest_when";
    private static final String ENABLED = "enabled";
    private static final String TASKS = "tasks";
    private static final String PROCESSED_DAYS = "processed_days";
    private static final String SCHEDULED_AT = "scheduled_at";
    private static final String EXACT = "exact";
    private static final int NOTIFICATION_ID = 103;
    private static final LocalTime MORNING = LocalTime.of(7, 0);

    private DailyDigestScheduler() {}

    static synchronized boolean sync(Context context, String json) {
        try {
            JSONObject value = new JSONObject(json);
            boolean enabled = value.getBoolean(ENABLED);
            String tasks = "[]";
            if (enabled) {
                JSONArray entries = value.getJSONArray(TASKS);
                readTasks(entries);
                tasks = entries.toString();
            }
            SharedPreferences data = data(context);
            if (data.getBoolean(ENABLED, false) != enabled
                || !tasks.equals(data.getString(TASKS, "[]"))) {
                if (!data.edit().putBoolean(ENABLED, enabled).putString(TASKS, tasks).commit()) {
                    return false;
                }
            }
            if (!enabled) return disable(context, data);
            createChannel(context);
            return schedule(context, data, ZonedDateTime.now(), false);
        } catch (JSONException | RuntimeException error) {
            Log.e(TAG, "Could not synchronize the daily digest", error);
            return false;
        }
    }

    static synchronized void restore(Context context) {
        try {
            SharedPreferences data = data(context);
            if (data.getBoolean(ENABLED, false) && !schedule(context, data, ZonedDateTime.now(), true)) {
                Log.w(TAG, "Could not restore the daily digest");
            }
        } catch (RuntimeException error) {
            Log.e(TAG, "Could not restore the daily digest", error);
        }
    }

    static synchronized void deliver(Context context, Intent intent) {
        SharedPreferences data = data(context);
        long when = intent.getLongExtra(WHEN, 0L);
        if (!data.getBoolean(ENABLED, false) || when == 0L
            || when != data.getLong(SCHEDULED_AT, 0L)) return;
        ZonedDateTime now = ZonedDateTime.now();
        if (when > now.toInstant().toEpochMilli()) return;
        LocalDate date = now.toLocalDate();
        try {
            if (!dateOf(when, now.getZone()).equals(date) || !markProcessed(data, date)) return;
            DailyDigestSummary summary = new DailyDigestSummary(date,
                readTasks(new JSONArray(data.getString(TASKS, "[]"))));
            if (!summary.isEmpty() && ReminderNotifications.canNotify(context)) post(context, summary);
        } catch (JSONException | RuntimeException error) {
            Log.e(TAG, "Could not post the daily digest", error);
        } finally {
            schedule(context, data, now, true);
        }
    }

    private static SharedPreferences data(Context context) {
        return context.getSharedPreferences("daily_todo_digest", Context.MODE_PRIVATE);
    }

    private static boolean alreadyProcessed(SharedPreferences data, LocalDate date) {
        return data.getStringSet(PROCESSED_DAYS, Collections.emptySet()).contains(date.toString());
    }

    private static boolean markProcessed(SharedPreferences data, LocalDate date) {
        Set<String> days = new HashSet<>(data.getStringSet(PROCESSED_DAYS, Collections.emptySet()));
        return days.add(date.toString()) && data.edit().putStringSet(PROCESSED_DAYS, days).commit();
    }

    private static LocalDate dateOf(long epochMillis, ZoneId zone) {
        return Instant.ofEpochMilli(epochMillis).atZone(zone).toLocalDate();
    }

    private static boolean schedule(Context context, SharedPreferences data, ZonedDateTime now, boolean force) {
        long previous = data.getLong(SCHEDULED_AT, 0L);
        boolean exact = ReminderScheduler.canScheduleExact(context);
        long nowMillis = now.toInstant().toEpochMilli();
        LocalDate date = now.toLocalDate();
        ZonedDateTime morning = date.atTime(MORNING).atZone(now.getZone());
        long todayAt = morning.toInstant().toEpochMilli();
        boolean processed = alreadyProcessed(data, date);
        if (!force && !processed && todayAt == previous && previous <= nowMillis
            && operation(context, 0, PendingIntent.FLAG_NO_CREATE) != null) {
            // Keep a delayed delivery for today while Android is batching alarms.
            return true;
        }
        if (processed || todayAt <= nowMillis) {
            morning = date.plusDays(1).atTime(MORNING).atZone(now.getZone());
        }
        long next = morning.toInstant().toEpochMilli();
        if (!force && previous == next && data.getBoolean(EXACT, false) == exact
            && operation(context, 0, PendingIntent.FLAG_NO_CREATE) != null) return true;

        PendingIntent delivery = operation(context, next, PendingIntent.FLAG_UPDATE_CURRENT);
        AlarmManager alarms = context.getSystemService(AlarmManager.class);
        try {
            if (exact) {
                try {
                    alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, delivery);
                } catch (SecurityException changedPermission) {
                    exact = false;
                    alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, delivery);
                }
            } else {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, delivery);
            }
            if (data.edit().putLong(SCHEDULED_AT, next).putBoolean(EXACT, exact).commit()) {
                return true;
            }
        } catch (RuntimeException error) {
            Log.e(TAG, "Could not schedule the next daily digest", error);
        }
        alarms.cancel(delivery);
        delivery.cancel();
        return false;
    }

    private static boolean disable(Context context, SharedPreferences data) {
        PendingIntent pending = operation(context, 0L, PendingIntent.FLAG_NO_CREATE);
        if (pending != null) {
            context.getSystemService(AlarmManager.class).cancel(pending);
            pending.cancel();
        }
        ReminderNotifications.manager(context).cancel(NOTIFICATION_ID);
        return !data.contains(SCHEDULED_AT) || data.edit().remove(SCHEDULED_AT).commit();
    }

    private static PendingIntent operation(Context context, long when, int flags) {
        Intent request = new Intent(context, ReminderReceiver.class).setAction(DELIVER).putExtra(WHEN, when);
        return PendingIntent.getBroadcast(context, 0, request, PendingIntent.FLAG_IMMUTABLE | flags);
    }

    private static List<DailyDigestSummary.Task> readTasks(JSONArray values) throws JSONException {
        List<DailyDigestSummary.Task> tasks = new ArrayList<>();
        for (int index = 0; index < values.length(); index++) {
            JSONObject value = values.getJSONObject(index);
            String title = value.getString("title").trim();
            if (title.isEmpty()) continue;
            String kind = value.optString("kind", "ordinary");
            if (!"long".equals(kind) && !"ordinary".equals(kind)) continue;
            tasks.add(new DailyDigestSummary.Task(title, "long".equals(kind),
                date(value.optString("date")), time(value.optString("dueTime")),
                date(value.optString("planDate")), time(value.optString("planTime"))));
        }
        return tasks;
    }

    private static LocalDate date(String value) {
        return value.isEmpty() ? null : LocalDate.parse(value);
    }

    private static LocalTime time(String value) {
        return value.isEmpty() ? null : LocalTime.parse(value);
    }

    private static void createChannel(Context context) {
        NotificationManager manager = ReminderNotifications.manager(context);
        if (manager.getNotificationChannel(CHANNEL) != null) return;
        manager.createNotificationChannel(new NotificationChannel(
            CHANNEL, "每日待办汇总", NotificationManager.IMPORTANCE_DEFAULT));
    }

    private static void post(Context context, DailyDigestSummary summary) {
        createChannel(context);
        Intent today = new Intent(context, MainActivity.class).setAction(Intent.ACTION_VIEW)
            .setData(Uri.parse("qingdan://daily-digest/today"))
            .setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(ReminderBridge.EXTRA_OPEN_TODAY, true);
        PendingIntent open = PendingIntent.getActivity(context, 0, today,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_reminder)
            .setContentTitle("每日待办汇总")
            .setContentText(summary.counts())
            .setStyle(new Notification.BigTextStyle().bigText(summary.detail()))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build();
        ReminderNotifications.manager(context).notify(NOTIFICATION_ID, notification);
    }
}
