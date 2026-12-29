package local.qingdan;

import android.Manifest;
import android.app.Activity;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.OpenableColumns;
import android.util.AtomicFile;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class AudioCapture {
    private static final int PICK_AUDIO = 4910;
    private static final int RECORD_AUDIO = 4911;
    private static final int MAX_RECORDING_MS = 15 * 60 * 1000;
    private static final long MAX_AUDIO_BYTES = 20L * 1024L * 1024L;
    private static final String MIC_FILE_NAME = "手机录音.m4a";

    private static final Object DISK_LOCK = new Object();
    private static final Map<File, Integer> LEASES = new HashMap<>();

    private final Activity activity;
    private final ContentResolver resolver;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService importer = Executors.newSingleThreadExecutor();
    private final File directory;
    private final AtomicFile metadata;
    private final Runnable limitRecording = () -> finishRecording(true);

    private volatile String state;
    private volatile String error = "";
    private volatile long recordingStarted;
    private volatile boolean destroyed;
    private boolean started;
    private boolean waitingForPermission;
    private MediaRecorder recorder;
    private File currentRecording;
    private String recordedAt;

    public AudioCapture(Activity activity, WebView webView) {
        this.activity = activity;
        resolver = activity.getContentResolver();
        directory = new File(activity.getFilesDir(), "lumi-audio");
        metadata = new AtomicFile(new File(directory, "selected.json"));
        refreshIdle("");
    }

    public void onStart() {
        started = true;
    }

    public void onStop() {
        started = false;
        stopOrCancelRecording();
    }

    public void destroy() {
        onStop();
        destroyed = true;
        importer.shutdownNow();
    }

    @JavascriptInterface
    public String status() {
        synchronized (DISK_LOCK) {
            Staged staged = readStaged();
            String current = state;
            long duration = 0;
            String name = "";
            if ("recording".equals(current)) {
                name = MIC_FILE_NAME;
                duration = Math.min(MAX_RECORDING_MS, SystemClock.elapsedRealtime() - recordingStarted);
            } else if (staged != null && !"starting".equals(current)) {
                name = staged.fileName;
                duration = staged.durationMs;
            }
            JSONObject result = new JSONObject();
            try {
                result.put("state", current);
                result.put("name", name);
                result.put("durationMs", Math.max(0, duration));
                result.put("error", error);
            } catch (JSONException impossible) {
                throw new IllegalStateException(impossible);
            }
            return result.toString();
        }
    }

    @JavascriptInterface
    public void startRecording() {
        main.post(() -> {
            if (!started || destroyed || !isIdle() || waitingForPermission) return;
            setState("starting", "");
            if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED) {
                beginRecording();
                return;
            }
            waitingForPermission = true;
            try {
                activity.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, RECORD_AUDIO);
            } catch (RuntimeException failure) {
                waitingForPermission = false;
                refreshIdle("无法申请麦克风权限。请在系统设置中检查待办清单的权限。");
            }
        });
    }

    @JavascriptInterface
    public void stopRecording() {
        main.post(this::stopOrCancelRecording);
    }

    @JavascriptInterface
    public void pickAudio() {
        main.post(() -> {
            if (!started || destroyed || !isIdle()) return;
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.setType("audio/*");
            setState("importing", "");
            try {
                activity.startActivityForResult(intent, PICK_AUDIO);
            } catch (RuntimeException failure) {
                refreshIdle("打不开系统音频文件选择器。");
            }
        });
    }

    @JavascriptInterface
    public void discardAudio() {
        main.post(() -> {
            if (destroyed || !isIdle()) return;
            synchronized (DISK_LOCK) {
                try {
                    writeStaged(null);
                    if (readStaged() != null) throw new IOException("Clip metadata not cleared");
                } catch (IOException failure) {
                    refreshIdle("无法移除本机音频。请重试。");
                    return;
                }
                refreshIdle("");
            }
        });
    }

    boolean onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        if (requestCode != RECORD_AUDIO) return false;
        waitingForPermission = false;
        if (!started || destroyed || !"starting".equals(state)) return true;
        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            beginRecording();
        } else {
            refreshIdle("麦克风权限未开启。你可以在系统设置中允许录音，也可以导入音频文件。");
        }
        return true;
    }

    boolean onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != PICK_AUDIO) return false;
        if (destroyed) return true;
        Uri uri = data == null ? null : data.getData();
        if (resultCode != Activity.RESULT_OK || uri == null) {
            refreshIdle("");
            return true;
        }
        if (!ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) {
            refreshIdle("请选择系统文件选择器中的音频文件。");
            return true;
        }
        setState("importing", "");
        importer.execute(() -> importAudio(uri));
        return true;
    }

    Clip snapshot() {
        synchronized (DISK_LOCK) {
            if (destroyed || !"ready".equals(state)) return null;
            Staged staged = readStaged();
            if (staged == null) return null;
            retain(staged.file);
            return new Clip(this, staged);
        }
    }

    private void beginRecording() {
        File temporary = null;
        MediaRecorder audio = null;
        try {
            temporary = newClipFile();
            audio = Build.VERSION.SDK_INT >= 31 ? new MediaRecorder(activity) : new MediaRecorder();
            audio.setAudioSource(MediaRecorder.AudioSource.MIC);
            audio.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            audio.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            audio.setAudioChannels(1);
            audio.setAudioSamplingRate(44100);
            audio.setAudioEncodingBitRate(64000);
            audio.setMaxDuration(MAX_RECORDING_MS);
            audio.setMaxFileSize(MAX_AUDIO_BYTES);
            audio.setOutputFile(temporary.getAbsolutePath());
            audio.setOnErrorListener((source, what, extra) -> {
                if (recorder == source) finishRecording(false);
            });
            audio.setOnInfoListener((source, what, extra) -> {
                if (recorder == source && (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED
                    || what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED)) {
                    finishRecording(true);
                }
            });
            audio.prepare();
            String start = ZonedDateTime.now().format(DateTimeFormatter.ISO_ZONED_DATE_TIME);
            audio.start();
            recordedAt = start;
            recorder = audio;
            currentRecording = temporary;
            recordingStarted = SystemClock.elapsedRealtime();
            setState("recording", "");
            main.postDelayed(limitRecording, MAX_RECORDING_MS);
        } catch (IOException | RuntimeException failure) {
            if (audio != null) releaseRecorder(audio);
            if (temporary != null) releaseFile(temporary);
            refreshIdle("无法开始录音。请检查麦克风权限、设备是否允许录音和存储空间。");
        }
    }

    private void stopOrCancelRecording() {
        if (recorder != null) finishRecording(false);
        else if ("starting".equals(state)) refreshIdle("");
    }

    private void finishRecording(boolean reachedLimit) {
        if (recorder == null) return;
        MediaRecorder audio = recorder;
        File file = currentRecording;
        recorder = null;
        currentRecording = null;
        main.removeCallbacks(limitRecording);
        try {
            audio.stop();
        } catch (RuntimeException ignored) {
            // Device or duration limits can stop the recorder before this callback.
        } finally {
            releaseRecorder(audio);
        }
        String message = "";
        try {
            AudioMetadata details = inspectAudio(file);
            publish(new Staged(file, MIC_FILE_NAME, "audio/mp4", recordedAt, details.durationMs));
        } catch (AudioFailure failure) {
            message = "录音未能保存。请至少录制一秒后重试。";
        } catch (IOException failure) {
            message = "无法保存录音。请检查手机存储空间。";
        } finally {
            releaseFile(file);
        }
        if (reachedLimit && message.isEmpty()) message = "已达到录音时长或大小上限，录音已保存。";
        refreshIdle(message);
    }

    private static void releaseRecorder(MediaRecorder audio) {
        try {
            audio.release();
        } catch (RuntimeException ignored) {
            // The recorder may already have been released by the media server.
        }
    }

    private void importAudio(Uri uri) {
        File temporary = null;
        String message = "";
        try {
            String name = displayName(uri);
            String declaredType = resolver.getType(uri);
            temporary = newClipFile();
            copyAudio(uri, temporary);
            AudioMetadata details = inspectAudio(temporary);
            String mime = normalizeMime(declaredType, name, details.trackType);
            Staged staged = new Staged(temporary, name, mime, "", details.durationMs);
            synchronized (DISK_LOCK) {
                if (!destroyed) publish(staged);
            }
        } catch (AudioFailure failure) {
            message = failure.getMessage();
        } catch (IOException | RuntimeException failure) {
            message = "无法读取该音频文件。请重新选择本机音频。";
        } finally {
            if (temporary != null) releaseFile(temporary);
        }
        String result = message;
        main.post(() -> {
            if (!destroyed) refreshIdle(result);
        });
    }

    private String displayName(Uri uri) throws AudioFailure {
        String name = "导入的音频";
        try (Cursor row = resolver.query(uri,
            new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
            if (row != null && row.moveToFirst()) {
                int sizeIndex = row.getColumnIndex(OpenableColumns.SIZE);
                if (sizeIndex >= 0 && !row.isNull(sizeIndex) && row.getLong(sizeIndex) > MAX_AUDIO_BYTES) {
                    throw new AudioFailure("音频文件超过 20 MiB。请选择较小的文件。");
                }
                int nameIndex = row.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (nameIndex >= 0 && !row.isNull(nameIndex)) {
                    name = row.getString(nameIndex).replaceAll("[\\\\/\\p{Cntrl}]", "_").trim();
                }
            }
        } catch (RuntimeException ignored) {
            // Some document providers can't report file metadata.
        }
        if (name.isEmpty()) return "导入的音频";
        return name.length() > 180 ? name.substring(0, 160) + "…" + name.substring(name.length() - 12) : name;
    }

    private void copyAudio(Uri uri, File to) throws IOException, AudioFailure {
        try (InputStream input = resolver.openInputStream(uri);
            FileOutputStream output = new FileOutputStream(to)) {
            if (input == null) throw new IOException("No stream");
            byte[] buffer = new byte[32 * 1024];
            long total = 0;
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (destroyed || Thread.currentThread().isInterrupted()) throw new IOException("Cancelled");
                total += count;
                if (total > MAX_AUDIO_BYTES) throw new AudioFailure("音频文件超过 20 MiB。请选择较小的文件。");
                output.write(buffer, 0, count);
            }
            output.getFD().sync();
        }
    }

    private static AudioMetadata inspectAudio(File file) throws AudioFailure {
        if (file.length() <= 0 || file.length() > MAX_AUDIO_BYTES) {
            throw new AudioFailure("音频文件为空或超过 20 MiB。");
        }
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(file.getAbsolutePath());
            for (int index = 0; index < extractor.getTrackCount(); index++) {
                MediaFormat track = extractor.getTrackFormat(index);
                String type = track.getString(MediaFormat.KEY_MIME);
                if (type == null || !type.startsWith("audio/")) continue;
                long duration = track.containsKey(MediaFormat.KEY_DURATION)
                    ? track.getLong(MediaFormat.KEY_DURATION) / 1000L : 0;
                extractor.selectTrack(index);
                // AAC encoder priming can place the first valid sample before time zero.
                if (extractor.getSampleTrackIndex() >= 0) return new AudioMetadata(type, duration);
            }
        } catch (IOException | RuntimeException ignored) {
            // The next error message describes incompatible or damaged audio.
        } finally {
            extractor.release();
        }
        throw new AudioFailure("无法识别音频内容。请选用可播放的 WAV、M4A 或 MP3 文件。");
    }

    private static String normalizeMime(String declared, String name, String trackType) {
        int extensionStart = name.lastIndexOf('.');
        String extension = extensionStart < 0 ? "" : name.substring(extensionStart + 1).toLowerCase(Locale.ROOT);
        switch (extension) {
            case "m4a": case "mp4": return "audio/mp4";
            case "mp3": return "audio/mpeg";
            case "wav": return "audio/wav";
            case "ogg": case "oga": case "opus": return "audio/ogg";
            case "aac": return "audio/aac";
            case "flac": return "audio/flac";
            case "amr": return "audio/amr";
            case "3gp": return "audio/3gpp";
            case "webm": return "audio/webm";
            default:
                if (declared != null && declared.matches("audio/[a-zA-Z0-9.+-]+")) return declared;
                return trackType;
        }
    }

    private boolean isIdle() {
        return "empty".equals(state) || "ready".equals(state);
    }

    private void setState(String next, String message) {
        synchronized (DISK_LOCK) {
            state = next;
            error = message;
        }
    }

    private void refreshIdle(String message) {
        synchronized (DISK_LOCK) {
            Staged staged = readStaged();
            cleanup(staged);
            setState(staged == null ? "empty" : "ready", message);
        }
    }

    private File newClipFile() throws IOException {
        synchronized (DISK_LOCK) {
            if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("No audio directory");
            File file = new File(directory, "clip-" + UUID.randomUUID() + ".audio");
            if (!file.createNewFile()) throw new IOException("File already exists");
            retain(file);
            return file;
        }
    }

    private static void retain(File file) {
        LEASES.put(file, LEASES.getOrDefault(file, 0) + 1);
    }

    private void releaseFile(File file) {
        synchronized (DISK_LOCK) {
            Integer count = LEASES.get(file);
            if (count == null) return;
            if (count > 1) {
                LEASES.put(file, count - 1);
            } else {
                LEASES.remove(file);
                Staged staged = readStaged();
                if (staged == null || !staged.file.equals(file)) file.delete();
            }
        }
    }

    private Staged readStaged() {
        try {
            JSONObject item = new JSONObject(new String(metadata.readFully(), StandardCharsets.UTF_8));
            String path = item.optString("path");
            if (!path.matches("clip-[a-f0-9-]{36}\\.audio")) return null;
            File file = new File(directory, path);
            if (!file.isFile() || file.length() <= 0 || file.length() > MAX_AUDIO_BYTES) return null;
            return new Staged(file, item.getString("name"), item.getString("mime"),
                item.optString("recordedAt"), item.optLong("durationMs"));
        } catch (IOException | JSONException failure) {
            return null;
        }
    }

    private void publish(Staged clip) throws IOException {
        synchronized (DISK_LOCK) {
            writeStaged(clip);
            Staged saved = readStaged();
            if (saved == null || !saved.file.equals(clip.file)) throw new IOException("Clip metadata not committed");
            cleanup(saved);
        }
    }

    private void writeStaged(Staged clip) throws IOException {
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("No audio directory");
        JSONObject item = new JSONObject();
        try {
            if (clip != null) {
                item.put("path", clip.file.getName());
                item.put("name", clip.fileName);
                item.put("mime", clip.mimeType);
                item.put("recordedAt", clip.recordedAt);
                item.put("durationMs", clip.durationMs);
            }
        } catch (JSONException impossible) {
            throw new IOException(impossible);
        }
        FileOutputStream output = metadata.startWrite();
        try {
            output.write(item.toString().getBytes(StandardCharsets.UTF_8));
            metadata.finishWrite(output);
        } catch (IOException failure) {
            metadata.failWrite(output);
            throw failure;
        }
    }

    private void cleanup(Staged staged) {
        File[] clips = directory.listFiles((dir, name) -> name.startsWith("clip-") && name.endsWith(".audio"));
        if (clips == null) return;
        for (File file : clips) {
            if ((staged == null || !staged.file.equals(file)) && !LEASES.containsKey(file)) file.delete();
        }
    }

    private static final class AudioMetadata {
        final String trackType;
        final long durationMs;

        AudioMetadata(String trackType, long durationMs) {
            this.trackType = trackType;
            this.durationMs = durationMs;
        }
    }

    private static final class AudioFailure extends Exception {
        AudioFailure(String message) {
            super(message);
        }
    }

    private static final class Staged {
        final File file;
        final String fileName;
        final String mimeType;
        final String recordedAt;
        final long durationMs;

        Staged(File file, String fileName, String mimeType, String recordedAt, long durationMs) {
            this.file = file;
            this.fileName = fileName;
            this.mimeType = mimeType;
            this.recordedAt = recordedAt;
            this.durationMs = durationMs;
        }
    }

    static final class Clip implements AutoCloseable {
        final File file;
        final String fileName;
        final String mimeType;
        final String recordedAt;
        final long durationMs;
        private final AudioCapture owner;
        private boolean closed;

        private Clip(AudioCapture owner, Staged staged) {
            this.owner = owner;
            file = staged.file;
            fileName = staged.fileName;
            mimeType = staged.mimeType;
            recordedAt = staged.recordedAt;
            durationMs = staged.durationMs;
        }

        @Override
        public synchronized void close() {
            if (closed) return;
            closed = true;
            owner.releaseFile(file);
        }
    }
}
