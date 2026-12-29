package local.qingdan;

import android.app.Service;
import android.content.Intent;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;
import android.widget.Toast;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.StringJoiner;

public final class AlarmRingingService extends Service {
    private static final long MAX_RING_MS = 5 * 60 * 1000L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static AlarmRingingService instance;
    private static Runnable screenListener;
    private static volatile boolean ringing;

    private final Map<String, ReminderScheduler.Reminder> alarms = new LinkedHashMap<>();
    private final Runnable timeout = this::finishRinging;
    private MediaPlayer player;
    private AudioFocusRequest focus;
    private Vibrator vibrating;

    static boolean isRinging() {
        return ringing;
    }

    static void setScreenListener(Runnable listener) {
        screenListener = listener;
    }

    static String currentTitles() {
        return instance == null ? "" : instance.titles();
    }

    static String currentTaskId() {
        if (instance == null || instance.alarms.size() != 1) return null;
        return instance.alarms.values().iterator().next().id;
    }

    static void stopActive() {
        if (instance != null) instance.finishRinging();
    }

    static void snoozeActive() {
        if (instance == null) return;
        if (!ReminderScheduler.snooze(instance, instance.alarms.values())) {
            Toast.makeText(instance, "无法设置稍后提醒", Toast.LENGTH_SHORT).show();
            return;
        }
        instance.finishRinging();
    }

    static void refreshRunningAlarms() {
        if (!ringing) return;
        MAIN.post(() -> {
            if (instance != null) instance.refresh();
        });
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            finishRinging();
            return START_NOT_STICKY;
        }
        ReminderScheduler.Reminder reminder = ReminderScheduler.currentAlarm(this,
            intent.getStringExtra(ReminderScheduler.KEY), intent.getLongExtra(ReminderScheduler.WHEN, 0L));
        if (reminder == null) {
            if (alarms.isEmpty()) {
                try {
                    startForeground(ReminderNotifications.RINGING_ID,
                        ReminderNotifications.ringing(this, "待办闹钟", false));
                } catch (RuntimeException error) {
                    Log.w("QingdanReminders", "Could not start foreground", error);
                }
                finishRinging();
            }
            return START_NOT_STICKY;
        }

        boolean first = alarms.isEmpty();
        alarms.put(reminder.key(), reminder);
        try {
            startForeground(ReminderNotifications.RINGING_ID,
                ReminderNotifications.ringing(this, titles(), first));
        } catch (RuntimeException error) {
            Log.e("QingdanReminders", "Could not show the ringing notification", error);
            ReminderNotifications.post(this, reminder, true);
            finishRinging();
            return START_NOT_STICKY;
        }
        if (first) {
            instance = this;
            ringing = true;
            playAlarm();
            MAIN.postDelayed(timeout, MAX_RING_MS);
        }
        screenChanged();
        return START_NOT_STICKY;
    }

    private void refresh() {
        alarms.replaceAll((key, alarm) -> ReminderScheduler.currentAlarm(this, key, alarm.at));
        alarms.values().removeIf(value -> value == null);
        if (alarms.isEmpty()) {
            finishRinging();
            return;
        }
        ReminderNotifications.manager(this).notify(ReminderNotifications.RINGING_ID,
            ReminderNotifications.ringing(this, titles(), false));
        screenChanged();
    }

    private String titles() {
        StringJoiner result = new StringJoiner("\n");
        int visible = 0;
        for (ReminderScheduler.Reminder alarm : alarms.values()) {
            if (visible == 5) break;
            result.add(alarm.title);
            visible++;
        }
        if (alarms.size() > visible) result.add("另有 " + (alarms.size() - visible) + " 项");
        return result.toString();
    }

    private void playAlarm() {
        AudioManager audio = getSystemService(AudioManager.class);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(ReminderNotifications.ALARM_AUDIO)
            .setOnAudioFocusChangeListener(change -> {})
            .build();
        audio.requestAudioFocus(focus);
        int[] types = {RingtoneManager.TYPE_ALARM, RingtoneManager.TYPE_NOTIFICATION};
        for (int type : types) {
            if (RingtoneManager.getActualDefaultRingtoneUri(this, type) == null) continue;
            Uri sound = RingtoneManager.getDefaultUri(type);
            MediaPlayer candidate = new MediaPlayer();
            try {
                candidate.setAudioAttributes(ReminderNotifications.ALARM_AUDIO);
                candidate.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
                candidate.setDataSource(this, sound);
                candidate.setLooping(true);
                candidate.prepare();
                candidate.start();
                player = candidate;
                return;
            } catch (IOException | RuntimeException error) {
                candidate.release();
                Log.w("QingdanReminders", "Could not play the selected ringtone", error);
            }
        }
        Vibrator vibrator = getSystemService(Vibrator.class);
        if (vibrator.hasVibrator()) {
            long[] intervals = new long[2 * (int) (MAX_RING_MS / 1200)];
            for (int index = 0; index < intervals.length; index += 2) {
                intervals[index] = 700;
                intervals[index + 1] = 500;
            }
            intervals[0] = 0;
            vibrating = vibrator;
            vibrating.vibrate(VibrationEffect.createWaveform(intervals, -1),
                ReminderNotifications.ALARM_AUDIO);
        }
    }

    private void finishRinging() {
        clearRinging();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void clearRinging() {
        MAIN.removeCallbacks(timeout);
        alarms.clear();
        if (player != null) {
            player.release();
            player = null;
        }
        if (focus != null) {
            getSystemService(AudioManager.class).abandonAudioFocusRequest(focus);
            focus = null;
        }
        if (vibrating != null) {
            vibrating.cancel();
            vibrating = null;
        }
        if (instance == this) {
            instance = null;
            ringing = false;
            screenChanged();
        }
    }

    private static void screenChanged() {
        if (screenListener != null) screenListener.run();
    }

    @Override
    public void onDestroy() {
        clearRinging();
        super.onDestroy();
    }
}
