package ru.rainclock.player;

/** Resume a scheduled screening at its current media time, including the cue correction. */
final class SessionWindow {
    private SessionWindow() {}

    static boolean active(long now, long target, int event, int length) {
        return position(now, target, event, length) >= 0;
    }

    static int position(long now, long target, int event, int length) {
        if (target == 0 || now < target || length <= 0 ||
                event < 0 || event >= Schedule.EVENTS.length) return -1;
        long elapsed = now - target;
        if (elapsed < 0) return -1; // Overflow across opposite ends of the long range.
        long media = Schedule.mediaAt(elapsed, event);
        return media >= 0 && media < length ? (int)media : -1;
    }
}
