package ru.rainclock.player;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.os.StatFs;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Two encoder threads feed one MP4. Only a successfully finalised file reaches the gallery. */
final class RecordingMux {
    private static final String TAG = "RainClock-MP4";
    private static final String ALBUM = "Ласковый дождь 2027";
    private static final String MIME = "video/mp4";
    private static final long RESERVE = 32L * 1024 * 1024;
    private static final int MAX_PENDING = 8 * 1024 * 1024;
    private final Context context;
    private final ContentResolver resolver;
    private final String fileName;
    private final File volume = Environment.getExternalStorageDirectory();
    private final int[] tracks = {-1, -1};
    private final long[] lastUs = {-1L, -1L};
    private final ArrayDeque<Pending> waiting = new ArrayDeque<>();
    private int waitingBytes;
    private MediaMuxer muxer;
    private ParcelFileDescriptor fd;
    private Uri row;
    private File temporary, destination;
    private boolean started, published;
    private long nextSpaceCheck;
    private volatile boolean lowSpace;
    private volatile Throwable failure;

    RecordingMux(Context context) throws Exception {
        this.context = context.getApplicationContext();
        resolver = this.context.getContentResolver();
        fileName = ALBUM + " " + new SimpleDateFormat("yyyy-MM-dd HH-mm-ss.SSS", Locale.ROOT)
                .format(new Date()) + ".mp4";
        if (!Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState())) {
            throw new IOException("Хранилище телефона недоступно");
        }
        if (freeBytes() < RESERVE + 16L * 1024 * 1024) {
            throw new IOException("Для начала записи нужно 48 МБ свободного места");
        }
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Video.Media.DISPLAY_NAME, fileName);
                values.put(MediaStore.Video.Media.MIME_TYPE, MIME);
                values.put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/" + ALBUM);
                values.put(MediaStore.Video.Media.IS_PENDING, 1);
                row = resolver.insert(MediaStore.Video.Media.getContentUri(
                        MediaStore.VOLUME_EXTERNAL_PRIMARY), values);
                if (row == null) throw new IOException("Не удалось создать видео в галерее");
                fd = resolver.openFileDescriptor(row, "rw");
                if (fd == null) throw new IOException("Не удалось открыть файл записи");
                muxer = new MediaMuxer(fd.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            } else {
                File dir = new File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_MOVIES), ALBUM);
                if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
                    throw new IOException("Не удалось создать папку для записи");
                }
                destination = new File(dir, fileName);
                temporary = File.createTempFile(".recording-", ".tmp", dir);
                muxer = new MediaMuxer(temporary.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            }
        } finally {
            if (muxer == null) discard();
        }
    }

    private long freeBytes() {
        return new StatFs(volume.getAbsolutePath()).getAvailableBytes();
    }

    String name() { return fileName; }
    Throwable error() { return failure; }
    boolean lowSpace() { return lowSpace; }

    synchronized void fail(Throwable error) {
        if (failure == null) failure = error;
    }

    synchronized void format(boolean isAudio, MediaFormat format) {
        if (muxer == null || failure != null) return;
        try {
            int stream = isAudio ? 1 : 0;
            if (tracks[stream] != -1) throw new IOException("Формат записи изменился");
            tracks[stream] = muxer.addTrack(format);
            if (tracks[0] == -1 || tracks[1] == -1) return;
            muxer.start();
            started = true;
            while (!waiting.isEmpty()) {
                Pending item = waiting.removeFirst();
                write(item.stream, item.data, item.info);
            }
            waitingBytes = 0;
        } catch (Exception e) {
            fail(e);
        }
    }

    synchronized void sample(boolean isAudio, ByteBuffer buffer, MediaCodec.BufferInfo info) {
        if (muxer == null || failure != null || info.size <= 0 ||
                (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) return;
        // A negative AAC priming packet precedes the shared start of the two tracks.
        if (isAudio && info.presentationTimeUs < -1000L) return;
        int stream = isAudio ? 1 : 0;
        try {
            if (started) {
                write(stream, buffer, info);
            } else {
                // A codec may emit samples before the other even announces its format.
                // Keep copies only during startup; never retain a codec-owned buffer.
                if (info.size > MAX_PENDING - waitingBytes || waiting.size() >= 256) {
                    throw new IOException("Не удалось запустить обе дорожки записи");
                }
                waiting.addLast(new Pending(stream, buffer, info));
                waitingBytes += info.size;
            }
        } catch (Exception e) {
            fail(e);
        }
    }

    private void write(int stream, ByteBuffer buffer, MediaCodec.BufferInfo info) {
        long pts = Math.max(lastUs[stream] + 1, info.presentationTimeUs);
        if (pts != info.presentationTimeUs) {
            MediaCodec.BufferInfo adjusted = new MediaCodec.BufferInfo();
            adjusted.set(info.offset, info.size, pts, info.flags);
            info = adjusted;
        }
        muxer.writeSampleData(tracks[stream], buffer, info);
        lastUs[stream] = pts;
        long now = SystemClock.elapsedRealtime();
        if (!lowSpace && now >= nextSpaceCheck) {
            nextSpaceCheck = now + 2000L;
            // Keep space for the codecs to drain and the MP4 index to be written.
            lowSpace = freeBytes() < RESERVE;
        }
    }

    /** Called on a worker after both encoders have drained. */
    synchronized Uri finish() throws Exception {
        try {
            if (failure instanceof Exception) throw (Exception) failure;
            if (failure != null) throw new IOException("Ошибка записи", failure);
            if (muxer == null || !started || lastUs[0] < 0 || lastUs[1] < 0) {
                throw new IOException("Слишком короткая запись");
            }
            muxer.stop();
            muxer.release();
            muxer = null;
            if (Build.VERSION.SDK_INT >= 29) {
                fd.close();
                fd = null;
                ContentValues values = new ContentValues();
                values.put(MediaStore.Video.Media.IS_PENDING, 0);
                if (resolver.update(row, values, null, null) != 1) {
                    throw new IOException("Не удалось сохранить видео в галерее");
                }
                published = true;
                return row;
            }
            if (destination.exists() || !temporary.renameTo(destination)) {
                throw new IOException("Не удалось сохранить файл записи");
            }
            temporary = null;
            published = true;
            return scanLegacy();
        } finally {
            if (!published) discard();
        }
    }

    private Uri scanLegacy() {
        CountDownLatch scanned = new CountDownLatch(1);
        AtomicReference<Uri> uri = new AtomicReference<>();
        try {
            MediaScannerConnection.scanFile(context, new String[]{destination.getAbsolutePath()},
                    new String[]{MIME}, (path, result) -> {
                        uri.set(result);
                        scanned.countDown();
                    });
            scanned.await(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            Log.w(TAG, "Gallery scan unavailable", e);
        }
        Uri result = uri.get();
        return result != null ? result : Uri.fromFile(destination);
    }

    synchronized void discard() {
        if (published) return;
        waiting.clear();
        if (muxer != null) {
            try { muxer.release(); } catch (RuntimeException e) { Log.w(TAG, "Release failed", e); }
            muxer = null;
        }
        if (fd != null) {
            try { fd.close(); } catch (IOException e) { Log.w(TAG, "Close failed", e); }
            fd = null;
        }
        if (row != null) {
            try {
                resolver.delete(row, null, null);
                row = null;
            } catch (RuntimeException e) {
                Log.w(TAG, "Could not remove pending recording", e);
            }
        }
        if (temporary != null) {
            try {
                if (temporary.delete() || !temporary.exists()) temporary = null;
            } catch (SecurityException e) {
                Log.w(TAG, "Could not remove temporary recording", e);
            }
        }
    }

    private static final class Pending {
        final int stream;
        final ByteBuffer data;
        final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();

        Pending(int stream, ByteBuffer buffer, MediaCodec.BufferInfo source) {
            this.stream = stream;
            ByteBuffer part = buffer.duplicate();
            // Use the Buffer signatures available on API 23, before covariant returns.
            ((Buffer) part).limit(source.offset + source.size);
            ((Buffer) part).position(source.offset);
            data = ByteBuffer.allocateDirect(source.size);
            data.put(part);
            ((Buffer) data).flip();
            info.set(0, source.size, source.presentationTimeUs, source.flags);
        }
    }
}
