package local.qingdan;

import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.SystemClock;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Arrays;

final class DeepSeekAudio {
    private static final int SAMPLE_RATE = 16000;
    private static final int SAMPLE_BYTES = 2;
    private static final int WAV_HEADER_BYTES = 44;
    private static final int MAX_PCM_BYTES = 120 * SAMPLE_RATE * SAMPLE_BYTES;
    private static final int RAW_BUFFER_BYTES = 1024 * 1024;
    private static final long CODEC_WAIT_US = 10000;
    private static final long NO_PROGRESS_LIMIT_MS = 20000;

    interface Checkpoint<E extends Exception> {
        void check() throws E;
    }

    interface SegmentConsumer<E extends Exception> {
        void accept(byte[] wave, int index) throws E;
    }

    private DeepSeekAudio() {}

    static <E extends Exception> void decode(File file, Checkpoint<E> check, SegmentConsumer<E> consumer)
        throws IOException, E {
        check.check();
        MediaExtractor extractor = new MediaExtractor();
        try {
            try {
                extractor.setDataSource(file.getAbsolutePath());
            } catch (IOException | IllegalArgumentException failure) {
                throw new IOException("无法打开这段音频。请重新录音或选择一个可播放的文件。", failure);
            }
            MediaFormat format = selectAudioTrack(extractor);
            SegmentWriter<E> writer = new SegmentWriter<>(check, consumer);
            if ("audio/raw".equals(format.getString(MediaFormat.KEY_MIME))) {
                readRaw(extractor, format, writer);
            } else {
                readCompressed(extractor, format, writer);
            }
            writer.finish();
        } finally {
            extractor.release();
        }
    }

    private static MediaFormat selectAudioTrack(MediaExtractor extractor) throws IOException {
        for (int track = 0; track < extractor.getTrackCount(); track++) {
            MediaFormat format = extractor.getTrackFormat(track);
            String mime = format.getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith("audio/")) {
                extractor.selectTrack(track);
                return format;
            }
        }
        throw new IOException("这段文件里没有可读取的音轨。");
    }

    private static <E extends Exception> void readRaw(MediaExtractor extractor, MediaFormat format,
        SegmentWriter<E> writer) throws IOException, E {
        writer.setFormat(format);
        ByteBuffer input = ByteBuffer.allocateDirect(RAW_BUFFER_BYTES);
        while (true) {
            writer.check.check();
            input.clear();
            int bytes = extractor.readSampleData(input, 0);
            if (bytes < 0) return;
            if (bytes > input.capacity()) throw new IOException("音频的数据块过大，无法读取。");
            input.position(0);
            input.limit(bytes);
            writer.write(input);
            writer.deliver();
            if (!extractor.advance()) return;
        }
    }

    private static <E extends Exception> void readCompressed(MediaExtractor extractor, MediaFormat format,
        SegmentWriter<E> writer) throws IOException, E {
        MediaCodec codec;
        try {
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME));
        } catch (IOException | IllegalArgumentException failure) {
            throw new IOException("手机无法解码该音频格式。请尝试可播放的 M4A、MP3 或 WAV 文件。", failure);
        }
        try {
            codec.configure(format, null, null, 0);
            codec.start();
            pumpCodec(extractor, format, codec, writer);
        } catch (IllegalStateException | IllegalArgumentException failure) {
            throw new IOException("读取音频时解码中断，请尝试重新录音或选择其他音频。", failure);
        } finally {
            codec.release();
        }
    }

    private static <E extends Exception> void pumpCodec(MediaExtractor extractor, MediaFormat sourceFormat,
        MediaCodec codec, SegmentWriter<E> writer) throws IOException, E {
        boolean inputEnded = false;
        long lastInputTime = 0;
        long lastProgress = SystemClock.elapsedRealtime();
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (true) {
            writer.check.check();
            if (!inputEnded) {
                int index = codec.dequeueInputBuffer(CODEC_WAIT_US);
                if (index >= 0) {
                    ByteBuffer input = codec.getInputBuffer(index);
                    if (input == null) throw new IOException("无法读取音频解码缓冲区。");
                    input.clear();
                    int bytes = extractor.readSampleData(input, 0);
                    if (bytes < 0) {
                        codec.queueInputBuffer(index, 0, 0, lastInputTime, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        inputEnded = true;
                    } else {
                        lastInputTime = Math.max(0, extractor.getSampleTime());
                        codec.queueInputBuffer(index, 0, bytes, lastInputTime, 0);
                        extractor.advance();
                    }
                    lastProgress = SystemClock.elapsedRealtime();
                }
            }

            int index = codec.dequeueOutputBuffer(info, CODEC_WAIT_US);
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                writer.setFormat(codec.getOutputFormat());
                lastProgress = SystemClock.elapsedRealtime();
            } else if (index >= 0) {
                try {
                    if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        if (!writer.hasFormat()) {
                            MediaFormat outputFormat = codec.getOutputFormat(index);
                            writer.setFormat(outputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                                ? outputFormat : sourceFormat);
                        }
                        ByteBuffer output = codec.getOutputBuffer(index);
                        if (output == null) throw new IOException("无法读取解码后的音频。");
                        output.clear();
                        output.position(info.offset);
                        output.limit(info.offset + info.size);
                        writer.write(output);
                    }
                } finally {
                    codec.releaseOutputBuffer(index, false);
                }
                writer.deliver();
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return;
                lastProgress = SystemClock.elapsedRealtime();
            } else if (SystemClock.elapsedRealtime() - lastProgress > NO_PROGRESS_LIMIT_MS) {
                throw new IOException("手机解码音频超时。请换一个音频文件重试。");
            }
        }
    }

    private static final class SegmentWriter<E extends Exception> {
        private final Checkpoint<E> check;
        private final SegmentConsumer<E> consumer;
        private final ArrayDeque<byte[]> ready = new ArrayDeque<>();
        private byte[] wave;
        private int length;
        private int segmentIndex;
        private int rate;
        private int channels;
        private int encoding;
        private int frameBytes;
        private ByteBuffer partial;
        private int weight;
        private long weightedSample;

        SegmentWriter(Checkpoint<E> check, SegmentConsumer<E> consumer) {
            this.check = check;
            this.consumer = consumer;
        }

        boolean hasFormat() {
            return rate != 0;
        }

        void setFormat(MediaFormat format) throws IOException {
            int nextRate = format.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                ? format.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 0;
            int nextChannels = format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                ? format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 0;
            int nextEncoding = format.containsKey(MediaFormat.KEY_PCM_ENCODING)
                ? format.getInteger(MediaFormat.KEY_PCM_ENCODING) : AudioFormat.ENCODING_PCM_16BIT;
            if (nextRate < 8000 || nextRate > 384000 || nextChannels < 1 || nextChannels > 32) {
                throw new IOException("这段音频的采样率或声道数无法读取。");
            }
            if (rate == nextRate && channels == nextChannels && encoding == nextEncoding) return;
            int width = bytesPerSample(nextEncoding);
            finishFormat();
            rate = nextRate;
            channels = nextChannels;
            encoding = nextEncoding;
            frameBytes = channels * width;
            partial = ByteBuffer.allocate(frameBytes).order(ByteOrder.nativeOrder());
        }

        void write(ByteBuffer pcm) {
            pcm.order(ByteOrder.nativeOrder());
            if (partial.position() != 0) {
                transferPartial(pcm);
                if (partial.position() == frameBytes) {
                    partial.flip();
                    writeFrame(partial);
                    partial.clear();
                }
            }
            while (pcm.remaining() >= frameBytes) writeFrame(pcm);
            transferPartial(pcm);
        }

        private void transferPartial(ByteBuffer pcm) {
            while (pcm.hasRemaining() && partial.hasRemaining()) partial.put(pcm.get());
        }

        private void writeFrame(ByteBuffer pcm) {
            int sum = 0;
            for (int channel = 0; channel < channels; channel++) sum += readSample(pcm, encoding);
            int sample = sum / channels;
            // Average the portion of each source sample covered by the output sample.
            // Keeping its accumulated weight across decoder buffers avoids timing drift.
            int remaining = SAMPLE_RATE;
            while (remaining > 0) {
                int used = Math.min(remaining, rate - weight);
                weightedSample += (long) sample * used;
                weight += used;
                remaining -= used;
                if (weight == rate) writeWeightedSample();
            }
        }

        private void writeWeightedSample() {
            int sample = (int) (weightedSample / weight);
            weight = 0;
            weightedSample = 0;
            if (wave == null) wave = new byte[WAV_HEADER_BYTES + MAX_PCM_BYTES];
            wave[WAV_HEADER_BYTES + length++] = (byte) sample;
            wave[WAV_HEADER_BYTES + length++] = (byte) (sample >> 8);
            if (length == MAX_PCM_BYTES) queueWave();
        }

        private void finishFormat() throws IOException {
            if (partial != null && partial.position() > 0) {
                throw new IOException("音频数据没有完整结束，请检查原文件是否可播放。");
            }
            if (weight > 0) writeWeightedSample();
        }

        private void queueWave() {
            ByteBuffer header = ByteBuffer.wrap(wave).order(ByteOrder.LITTLE_ENDIAN);
            header.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + length);
            header.put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16);
            header.putShort((short) 1).putShort((short) 1);
            header.putInt(SAMPLE_RATE).putInt(SAMPLE_RATE * SAMPLE_BYTES);
            header.putShort((short) SAMPLE_BYTES).putShort((short) (8 * SAMPLE_BYTES));
            header.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(length);
            ready.addLast(length == MAX_PCM_BYTES ? wave : Arrays.copyOf(wave, WAV_HEADER_BYTES + length));
            wave = null;
            length = 0;
        }

        void deliver() throws E {
            while (!ready.isEmpty()) {
                check.check();
                consumer.accept(ready.removeFirst(), ++segmentIndex);
            }
        }

        void finish() throws IOException, E {
            finishFormat();
            if (length > 0) queueWave();
            deliver();
            if (segmentIndex == 0) throw new IOException("音频为空，无法生成可转录的录音。");
        }
    }

    private static int bytesPerSample(int encoding) throws IOException {
        switch (encoding) {
            case AudioFormat.ENCODING_PCM_8BIT: return 1;
            case AudioFormat.ENCODING_PCM_16BIT: return 2;
            case AudioFormat.ENCODING_PCM_24BIT_PACKED: return 3;
            case AudioFormat.ENCODING_PCM_32BIT:
            case AudioFormat.ENCODING_PCM_FLOAT: return 4;
            default: throw new IOException("音频的采样格式暂不支持，请尝试标准 WAV、M4A 或 MP3 文件。");
        }
    }

    private static int readSample(ByteBuffer pcm, int encoding) {
        switch (encoding) {
            case AudioFormat.ENCODING_PCM_8BIT:
                return ((pcm.get() & 255) - 128) << 8;
            case AudioFormat.ENCODING_PCM_16BIT:
                return pcm.getShort();
            case AudioFormat.ENCODING_PCM_24BIT_PACKED:
                pcm.get();
                return pcm.getShort();
            case AudioFormat.ENCODING_PCM_32BIT:
                return pcm.getInt() >> 16;
            default:
                return Math.max(-32768, Math.min(32767, Math.round(pcm.getFloat() * 32768)));
        }
    }
}
