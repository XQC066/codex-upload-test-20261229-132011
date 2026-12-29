package local.qingdan;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

final class ReminderScheduler {
    static final String DELIVER = "local.qingdan.todo.DELIVER";
    static final String KEY = "reminder_key";
    static final String WHEN = "reminder_when";
    static final String ALARM = "alarm";
    static final String NOTICE = "notice";
    static final long SNOOZE_MS = 5 * 60 * 1000L;
    private static final String TAG = "QingdanReminders";

    static final class Reminder {
        final String id;
        final String kind;
        final String title;
        final String localAt;
        final long at;
        // Zero marks a delivered reminder. Snooze changes nextAt and keeps at.
        long nextAt;

        Reminder(JSONObject json, boolean persisted, long now) throws JSONException {
            id = json.getString("id");
            kind = json.getString("kind");
            title = json.getString("title");
            localAt = json.optString("localAt", "");
            at = json.getLong("at");
            if (id.isEmpty() || id.length() > 128 || title.isEmpty() || title.length() > 200
                || !(ALARM.equals(kind) || NOTICE.equals(kind))) {
                throw new JSONException("Invalid reminder");
            }
            if (!localAt.isEmpty()) LocalDateTime.parse(localAt);
            nextAt = persisted ? json.getLong("nextAt") : (at > now ? at : 0L);
        }

        String key() {
            return kind + ":" + id;
        }

        boolean isAlarm() {
            return ALARM.equals(kind);
        }

        boolean sameTime(Reminder other) {
            return localAt.isEmpty() ? at == other.at : localAt.equals(other.localAt);
        }

        Reminder inCurrentZone(long now) throws JSONException {
            if (localAt.isEmpty() || nextAt == 0 || nextAt != at) return this;
            long timestamp = LocalDateTime.parse(localAt).atZone(ZoneId.systemDefault())
                .toInstant().toEpochMilli();
            JSONObject json = toJson().put("at", timestamp).put("nextAt", timestamp > now ? timestamp : 0L);
            return new Reminder(json, true, now);
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject().put("id", id).put("kind", kind).put("title", title)
                .put("at", at).put("localAt", localAt).put("nextAt", nextAt);
        }
    }

    private ReminderScheduler() {}

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("scheduled_reminders", Context.MODE_PRIVATE);
    }

    private static Map<String, Reminder> parse(JSONArray array, boolean persisted, long now)
        throws JSONException {
        Map<String, Reminder> mapped = new LinkedHashMap<>();
        for (int index = 0; index < array.length(); index++) {
            Reminder reminder = new Reminder(array.getJSONObject(index), persisted, now);
            if (mapped.put(reminder.key(), reminder) != null) throw new JSONException("Duplicate reminder");
        }
        return mapped;
    }

    private static Map<String, Reminder> load(Context context, long now) throws JSONException {
        return parse(new JSONArray(preferences(context).getString("entries", "[]")), true, now);
    }

    private static boolean save(Context context, Collection<Reminder> entries, boolean exact)
        throws JSONException {
        JSONArray values = new JSONArray();
        for (Reminder reminder : entries) values.put(reminder.toJson());
        return preferences(context).edit().putString("entries", values.toString())
            .putBoolean("exact", exact).commit();
    }

    static boolean canScheduleExact(Context context) {
        return Build.VERSION.SDK_INT < 31
            || context.getSystemService(AlarmManager.class).canScheduleExactAlarms();
    }

    static synchronized boolean sync(Context context, String input) {
        long now = System.currentTimeMillis();
        try {
            Map<String, Reminder> next = parse(new JSONArray(input), false, now);
            Map<String, Reminder> previous = load(context, now);
            boolean exact = canScheduleExact(context);
            boolean permissionChanged = preferences(context).getBoolean("exact", exact) != exact;
            for (Reminder reminder : next.values()) {
                Reminder old = previous.get(reminder.key());
                if (old == null || !reminder.sameTime(old)) continue;
                if (old.at == reminder.at || old.nextAt != old.at) reminder.nextAt = old.nextAt;
            }
            if (!save(context, next.values(), exact)) return false;
            boolean refreshRinging = false;
            for (Reminder old : previous.values()) {
                Reminder replacement = next.get(old.key());
                if (replacement == null || !replacement.sameTime(old)) {
                    cancel(context, old.key());
                    refreshRinging = refreshRinging || old.isAlarm();
                } else if (old.isAlarm() && !old.title.equals(replacement.title)) {
                    refreshRinging = true;
                }
            }
            if (refreshRinging) AlarmRingingService.refreshRunningAlarms();
            boolean success = true;
            for (Reminder reminder : next.values()) {
                if (reminder.nextAt <= now) continue;
                Reminder old = previous.get(reminder.key());
                if (permissionChanged || old == null || old.nextAt != reminder.nextAt
                    || alarmIntent(context, reminder.key(), reminder.nextAt, PendingIntent.FLAG_NO_CREATE) == null) {
                    success = schedule(context, reminder, exact) && success;
                }
            }
            return success;
        } catch (JSONException | RuntimeException error) {
            Log.e(TAG, "Could not reconcile reminders", error);
            return false;
        }
    }

    static synchronized void restore(Context context, boolean refreshWallTime) {
        long now = System.currentTimeMillis();
        try {
            Map<String, Reminder> reminders = load(context, now);
            boolean exact = canScheduleExact(context);
            for (Map.Entry<String, Reminder> item : reminders.entrySet()) {
                Reminder reminder = refreshWallTime ? item.getValue().inCurrentZone(now) : item.getValue();
                if (reminder.nextAt > 0 && reminder.nextAt <= now) {
                    alarmCancel(context, reminder.key());
                    reminder.nextAt = 0;
                }
                item.setValue(reminder);
            }
            if (!save(context, reminders.values(), exact)) return;
            for (Reminder reminder : reminders.values()) {
                if (reminder.nextAt > now) schedule(context, reminder, exact);
            }
        } catch (JSONException | RuntimeException error) {
            Log.e(TAG, "Could not restore scheduled reminders", error);
        }
    }

    static synchronized Reminder takeDue(Context context, String key, long expected) {
        long now = System.currentTimeMillis();
        try {
            Map<String, Reminder> reminders = load(context, now);
            Reminder reminder = reminders.get(key);
            if (reminder == null || reminder.nextAt <= 0 || reminder.nextAt != expected
                || reminder.nextAt > now) return null;
            reminder.nextAt = 0;
            return save(context, reminders.values(), canScheduleExact(context)) ? reminder : null;
        } catch (JSONException | RuntimeException error) {
            Log.e(TAG, "Could not dispatch a reminder", error);
            return null;
        }
    }

    static synchronized Reminder currentAlarm(Context context, String key, long at) {
        try {
            Reminder reminder = load(context, System.currentTimeMillis()).get(key);
            return reminder != null && reminder.at == at && reminder.isAlarm() && reminder.nextAt == 0
                ? reminder : null;
        } catch (JSONException | RuntimeException error) {
            Log.e(TAG, "Could not read an alarm", error);
            return null;
        }
    }

    static synchronized boolean snooze(Context context, Collection<Reminder> ringing) {
        long now = System.currentTimeMillis();
        try {
            Map<String, Reminder> reminders = load(context, now);
            Map<String, Reminder> rescheduled = new LinkedHashMap<>();
            boolean exact = canScheduleExact(context);
            for (Reminder active : ringing) {
                Reminder saved = reminders.get(active.key());
                if (saved == null || saved.at != active.at || saved.nextAt != 0) continue;
                saved.nextAt = now + SNOOZE_MS;
                rescheduled.put(saved.key(), saved);
            }
            boolean success = false;
            try {
                for (Reminder reminder : rescheduled.values()) {
                    if (!schedule(context, reminder, exact)) return false;
                }
                success = save(context, reminders.values(), exact);
                return success;
            } finally {
                if (!success) {
                    for (Reminder reminder : rescheduled.values()) alarmCancel(context, reminder.key());
                }
            }
        } catch (JSONException | RuntimeException error) {
            Log.e(TAG, "Could not snooze alarms", error);
            return false;
        }
    }

    private static boolean schedule(Context context, Reminder reminder, boolean exact) {
        AlarmManager manager = context.getSystemService(AlarmManager.class);
        PendingIntent operation = alarmIntent(context, reminder.key(), reminder.nextAt,
            PendingIntent.FLAG_UPDATE_CURRENT);
        if (exact) {
            try {
                if (reminder.isAlarm()) {
                    manager.setAlarmClock(new AlarmManager.AlarmClockInfo(reminder.nextAt,
                        ReminderNotifications.openTask(context, reminder.id)), operation);
                } else {
                    manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder.nextAt, operation);
                }
                return true;
            } catch (SecurityException permissionChanged) {
                Log.w(TAG, "Exact scheduling unavailable; will use approximate scheduling", permissionChanged);
            }
        }
        try {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder.nextAt, operation);
            return true;
        } catch (RuntimeException error) {
            operation.cancel();
            Log.e(TAG, "Could not schedule a reminder", error);
            return false;
        }
    }

    private static PendingIntent alarmIntent(Context context, String key, long time, int flags) {
        Intent intent = new Intent(context, ReminderReceiver.class).setAction(DELIVER)
            .setData(new Uri.Builder().scheme("qingdan").authority("reminder").appendPath(key).build())
            .putExtra(KEY, key).putExtra(WHEN, time);
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE | flags);
    }

    private static void alarmCancel(Context context, String key) {
        PendingIntent operation = alarmIntent(context, key, 0, PendingIntent.FLAG_NO_CREATE);
        if (operation == null) return;
        context.getSystemService(AlarmManager.class).cancel(operation);
        operation.cancel();
    }

    private static void cancel(Context context, String key) {
        alarmCancel(context, key);
        ReminderNotifications.cancel(context, key);
    }
}
