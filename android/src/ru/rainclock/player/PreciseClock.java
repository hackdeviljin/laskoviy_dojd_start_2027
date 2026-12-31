package ru.rainclock.player;

import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.ArrayList;

/** Call refresh and close on the UI thread. Only the worker touches the network. */
final class PreciseClock {
    private static final long NTP_EPOCH = 2_208_988_800L;
    private static final long TIMEOUT_MS = 6_000;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ArrayList<Runnable> callbacks = new ArrayList<>();
    private volatile Sample anchor;
    private volatile Thread worker;
    private boolean closed;
    private volatile long nextPoll;

    private static final class Sample {
        final long epochAtBoot, takenAt, delay;

        Sample(long epochAtBoot, long takenAt, long delay) {
            this.epochAtBoot = epochAtBoot;
            this.takenAt = takenAt;
            this.delay = delay;
        }
    }

    long now() {
        Sample value = anchor;
        return value == null ? System.currentTimeMillis()
                : value.epochAtBoot + SystemClock.elapsedRealtime();
    }

    String source() { return synced() ? "Сетевое время" : "Время телефона"; }
    boolean synced() { return anchor != null; }
    boolean refreshing() { return worker != null; }

    void refresh(Runnable onComplete) {
        if (closed) return;
        if (onComplete != null) callbacks.add(onComplete);
        if (worker != null) return;
        long start = SystemClock.elapsedRealtime();
        Thread task = new Thread(() -> {
            Sample result = readClock(start);
            Thread self = Thread.currentThread();
            ui.post(() -> finish(self, result));
        }, "RainClock-time");
        worker = task;
        // DNS resolution can outlast the socket timeout. Ignore any late result.
        ui.postDelayed(() -> finish(task, null), TIMEOUT_MS);
        task.start();
    }

    private void finish(Thread task, Sample result) {
        if (worker != task) return;
        stopWorker();
        // Keep a recent good reading through a temporary loss of connectivity.
        if (result != null || (anchor != null &&
                SystemClock.elapsedRealtime() - anchor.takenAt > 3_600_000)) {
            anchor = result;
        }
        ArrayList<Runnable> ready = new ArrayList<>(callbacks);
        callbacks.clear();
        for (Runnable callback : ready) if (!closed) callback.run();
    }

    private void stopWorker() {
        if (worker != null) worker.interrupt();
        worker = null;
        ui.removeCallbacksAndMessages(null);
    }

    void close() {
        closed = true;
        stopWorker();
        callbacks.clear();
    }

    // Keep java.time references out of the class loaded on API 23–25.
    private static final class Api33 {
        static Sample read() {
            long before = SystemClock.elapsedRealtime();
            long time = SystemClock.currentNetworkTimeClock().millis();
            long after = SystemClock.elapsedRealtime();
            return new Sample(time - (before + after) / 2, after, after - before);
        }
    }

    private Sample readClock(long start) {
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                Sample network = Api33.read();
                if (network.delay < 100) return network;
            } catch (RuntimeException unavailable) {
                // Android has no recent network time fix yet.
            }
        }
        if (start < nextPoll) return null;
        nextPoll = start + 30_000;
        ArrayList<Sample> samples = new ArrayList<>(3);
        try {
            InetAddress[] addresses = InetAddress.getAllByName("time.google.com");
            SecureRandom random = new SecureRandom();
            // A short NTPv4 initial burst, two seconds between transmissions.
            for (int i = 0; i < 3; i++) {
                long sent = SystemClock.elapsedRealtime();
                if (worker != Thread.currentThread() || sent - start > TIMEOUT_MS - 800) break;
                try {
                    Sample candidate = query(addresses[i % addresses.length], random);
                    if (candidate != null) samples.add(candidate);
                } catch (IOException ignored) {
                    // A different address may still be reachable.
                }
                if (sent + 2000 - start > TIMEOUT_MS - 800) break;
                if (i < 2) Thread.sleep(Math.max(0, sent + 2000 - SystemClock.elapsedRealtime()));
            }
        } catch (IOException | InterruptedException | RuntimeException unavailable) {
            // DNS failure, network restrictions or cancellation.
        }
        return choose(samples, System.currentTimeMillis() - SystemClock.elapsedRealtime());
    }

    private static Sample choose(ArrayList<Sample> samples, long local) {
        // A single reply may correct a small error. For large changes, require agreement.
        Sample best = null;
        for (Sample sample : samples) {
            boolean confirmed = samples.size() == 1 && Math.abs(sample.epochAtBoot - local) < 60_000;
            for (Sample other : samples) {
                if (sample != other && Math.abs(sample.epochAtBoot - other.epochAtBoot)
                        <= 10 + (sample.delay + other.delay) / 2) confirmed = true;
            }
            if (confirmed && (best == null || sample.delay < best.delay)) best = sample;
        }
        return best;
    }

    private static Sample query(InetAddress address, SecureRandom random) throws IOException {
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.connect(address, 123);
            socket.setSoTimeout(800);
            ByteBuffer request = ByteBuffer.allocate(48);
            request.put(0, (byte) 0x23); // NTP version 4, client
            // Opaque transmit cookie echoed in the reply. Never send the phone's clock.
            long cookie = random.nextLong() | 1L;
            request.putLong(40, cookie);
            DatagramPacket outgoing = new DatagramPacket(request.array(), 48, address, 123);
            DatagramPacket incoming = new DatagramPacket(new byte[512], 512);
            long sent = SystemClock.elapsedRealtime();
            socket.send(outgoing);
            socket.receive(incoming);
            long received = SystemClock.elapsedRealtime();
            if (incoming.getLength() < 48) return null;
            return decode(ByteBuffer.wrap(incoming.getData()), cookie, sent, received);
        }
    }

    private static Sample decode(ByteBuffer reply, long cookie, long sent, long received) {
        int flags = reply.get(0) & 255;
        int stratum = reply.get(1) & 255;
        if ((flags >>> 6) == 3 || (flags & 63) != 0x24 || stratum < 1 || stratum > 15
                || reply.getLong(24) != cookie || reply.getLong(32) == 0
                || reply.getLong(40) == 0) return null;
        long t2 = timestamp(reply.getLong(32));
        long t3 = timestamp(reply.getLong(40));
        long delay = received - sent - (t3 - t2);
        // Allow one millisecond of timestamp rounding. Reject slow or impossible paths.
        if (t3 < t2 || delay < -1 || delay > 350 || received - sent > 800) return null;
        // SNTP midpoint calculation with monotonic client timestamps.
        return new Sample((t2 - sent + t3 - received + 1) / 2, received, delay);
    }

    private static long timestamp(long bits) {
        long seconds = (bits >>> 32) - NTP_EPOCH;
        if (seconds < 0) seconds += 1L << 32; // 2036 NTP era rollover
        long fraction = bits & 0xFFFFFFFFL;
        return seconds * 1000 + ((fraction * 1000 + 0x80000000L) >>> 32);
    }
}
