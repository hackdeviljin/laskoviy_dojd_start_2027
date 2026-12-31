package ru.rainclock.player;

/** Standalone JDK regression checks for returning to an ongoing film. */
public final class SessionWindowTest {
    private static final long START = 1_798_754_057_000L;
    private static final int LENGTH = 627542;
    private static int checks;

    private static void check(long now, long target, int event, int length, int expected) {
        int actual = SessionWindow.position(now, target, event, length);
        boolean active = SessionWindow.active(now, target, event, length);
        if (actual != expected || active != (expected >= 0))
            throw new AssertionError("event=" + event + ", now=" + now + ", target=" + target
                    + ", length=" + length + ", expected=" + expected + ", got=" + actual
                    + ", active=" + active);
        checks += 2;
    }

    public static void main(String[] args) {
        int[] bias = {-279, 21, -245, -250};
        int[] halfway = {29861, 30011, 29878, 29875};
        int[] offset = {343000, 362000, 365000, 344000};
        for (int i = 0; i < bias.length; i++) {
            check(START - 1, START, i, LENGTH, -1);
            check(START, START, i, LENGTH, 0);
            check(START + 1, START, i, LENGTH, 1);
            check(START + 30000, START, i, LENGTH, halfway[i]);
            check(START + 30000, START, i, halfway[i], -1);
            check(START + 30000, START, i, halfway[i] + 1, halfway[i]);
            check(START + 60000, START, i, LENGTH, 60000 + bias[i]);
            check(START + offset[i], START, i, LENGTH, offset[i] + bias[i]);
            check(START + offset[i] + 1, START, i, LENGTH, offset[i] + bias[i] + 1);
            // End at the corrected position, which may precede or follow START + LENGTH.
            long end = START + LENGTH - bias[i];
            check(end - 1, START, i, LENGTH, LENGTH - 1);
            check(end, START, i, LENGTH, -1);
            check(end + 1, START, i, LENGTH, -1);
            check(START + LENGTH, START, i, LENGTH, bias[i] < 0 ? LENGTH + bias[i] : -1);
            check(START + (1L << 32) + 1000, START, i, LENGTH, -1);
        }
        check(0, 0, 0, LENGTH, -1);
        check(1, 0, 0, LENGTH, -1);
        check(START, START, -1, LENGTH, -1);
        check(START, START, 4, LENGTH, -1);
        check(START, START, 0, 0, -1);
        check(START, START, 0, -1, -1);
        check(Long.MIN_VALUE, Long.MAX_VALUE, 0, LENGTH, -1);
        check(Long.MAX_VALUE, Long.MIN_VALUE, 0, LENGTH, -1);
        check(Long.MAX_VALUE, 1, 1, LENGTH, -1);
        System.out.println("PASS: " + checks + " session checks, all four presets.");
    }
}
