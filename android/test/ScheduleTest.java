package ru.rainclock.player;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

/** Standalone JDK 8+ test. No Android device, network or change to the system clock. */
public final class ScheduleTest {
    private static final String[] START = {"23:54:17", "23:53:58", "23:53:55", "23:54:16"};
    private static final String[] MARK = {"05:43", "06:02", "06:05", "05:44"};
    private static final int[] SECONDS = {343, 362, 365, 344};
    private static final int[] CUE = {342721, 362021, 364755, 343750};
    private static final String[] PRECISE = {"05:42,721", "06:02,021", "06:04,755", "05:43,750"};
    private static final DateTimeFormatter HMS = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT);
    private static int checks;

    private static void equal(Object expected, Object actual, String context) {
        checks++;
        if (!expected.equals(actual)) {
            throw new AssertionError(context + ": expected " + expected + ", got " + actual);
        }
    }

    private static void checkYear(ZoneId zone, int year) {
        TimeZone tz = TimeZone.getTimeZone(zone);
        LocalDate day = LocalDate.of(year, 12, 31);
        long midnight = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        long summer = LocalDate.of(year, 7, 1).atStartOfDay(zone).toInstant().toEpochMilli();
        long next = day.plusYears(1).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        String context = zone + " / " + year;
        equal("23:59:59", Schedule.clock(midnight - 1, tz), context);
        equal("00:00:00", Schedule.clock(midnight, tz), context);
        for (int i = 0; i < START.length; i++) {
            String id = context + " / " + START[i];
            long start = midnight - SECONDS[i] * 1000L;
            equal(start, Schedule.target(summer, tz, i), id + " from July");
            equal(start, Schedule.target(start - 1, tz, i), id + " 1 ms early");
            equal(start, Schedule.target(start, tz, i), id + " exactly");
            equal(start, Schedule.target(start + 1, tz, i), id + " 1 ms late");
            equal(start, Schedule.target(midnight, tz, i), id + " midnight");
            equal(start, Schedule.target(midnight + 899_999L, tz, i), id + " 00:14:59.999");
            equal(next - SECONDS[i] * 1000L, Schedule.target(midnight + 900_000L, tz, i),
                    id + " 00:15:00");
            String previous = day.atTime(23, 59, 59).minusSeconds(SECONDS[i]).format(HMS);
            equal(previous, Schedule.clock(start - 1, tz), id + " preceding frame");
            equal(START[i], Schedule.clock(start, tz), id);
            equal(START[i], Schedule.clock(start + 999, tz), id);
            equal("00:00:01", Schedule.countdown(Schedule.target(start - 1, tz, i) - (start - 1)), id);
            equal("00:00:00", Schedule.countdown(Schedule.target(start, tz, i) - start), id);
            equal("00:00:00", Schedule.countdown(Schedule.target(start + 1, tz, i) - (start + 1)), id);
            long actualStart = Schedule.target(midnight, tz, i);
            long event = actualStart + Schedule.OFFSETS[i];
            equal(midnight, event, id + " wall clock event");
            equal("00:" + MARK[i], Schedule.countdown(event - start), id + " until midnight");
            equal("00:00:01", Schedule.countdown(event - (midnight - 1)), id);
            equal("00:00:00", Schedule.countdown(event - midnight), id);
            equal("00:00:00", Schedule.countdown(event - (midnight + 1)), id);
            equal((long) CUE[i], Schedule.mediaAt(midnight - actualStart, i), id + " cue");
            equal(midnight, actualStart + Schedule.elapsedAt(CUE[i], i), id + " inverse");
        }
    }

    private static void checkTiming(int index) {
        long offset = 1000L * SECONDS[index];
        long bias = CUE[index] - offset;
        String context = START[index];
        equal(0L, Schedule.mediaAt(0, index), context);
        equal(0L, Schedule.elapsedAt(0, index), context);
        equal(context, Schedule.testClock(-offset), context);
        equal(60_000L + bias, Schedule.mediaAt(60_000L, index), context);
        // A slightly changed playback speed may duplicate or skip a millisecond
        // during the first minute. The inverse must stay within one millisecond.
        long previous = 0;
        for (long t = 0; t <= 61_000; t++) {
            long media = Schedule.mediaAt(t, index);
            long inverse = Schedule.elapsedAt(t, index);
            long expectedScaled = t * 60_000 + bias * Math.min(t, 60_000);
            if (media < previous || media - previous > 2
                    || Math.abs(media * 60_000 - expectedScaled) > 30_000
                    || Math.abs(Schedule.elapsedAt(media, index) - t) > 1
                    || Math.abs(Schedule.mediaAt(inverse, index) - t) > 1) {
                throw new AssertionError(context + " correction failed at " + t + " ms");
            }
            checks++;
            previous = media;
        }
        for (long delta : new long[]{-10_000, -1000, -1, 0, 1, 1000, 5000, 60_000}) {
            equal(CUE[index] + delta, Schedule.mediaAt(offset + delta, index), context);
            equal(offset + delta, Schedule.elapsedAt(CUE[index] + delta, index), context);
        }
    }

    public static void main(String[] args) {
        equal(START.length, Schedule.EVENTS.length, "presets");
        equal(START.length, Schedule.STARTS.length, "starts");
        equal(START.length, Schedule.CUES.length, "cues");
        equal(START.length, Schedule.OFFSETS.length, "offsets");
        for (int i = 0; i < START.length; i++) {
            equal(START[i], Schedule.STARTS[i], "start label");
            equal(SECONDS[i] * 1000, Schedule.OFFSETS[i], "seconds until midnight");
            equal(MARK[i], Schedule.position(Schedule.OFFSETS[i]), "nominal interval");
            equal(CUE[i], Schedule.CUES[i], "film timestamp");
            equal(PRECISE[i], Schedule.precise(Schedule.CUES[i]), "precise marker");
            checkTiming(i);
        }
        equal("23:54:16", Schedule.testClock(-343001), "1 ms before default start");
        equal("23:59:58", Schedule.testClock(-1001), "before midnight");
        equal("23:59:59", Schedule.testClock(-1000), "1 second to midnight");
        equal("23:59:59", Schedule.testClock(-1), "1 ms to midnight");
        equal("00:00:00", Schedule.testClock(0), "midnight");
        equal("00:00:00", Schedule.testClock(999), "midnight + 999 ms");
        equal("00:00:01", Schedule.testClock(1000), "after midnight");
        equal("00:00,000", Schedule.precise(-1), "clamped");
        equal("00:00,001", Schedule.precise(1), "1 ms");
        equal("00:00,010", Schedule.precise(10), "10 ms");
        equal("00:00,100", Schedule.precise(100), "100 ms");
        equal("00:59,999", Schedule.precise(59999), "before minute");
        equal("01:00,000", Schedule.precise(60000), "minute");
        equal("00:00:00", Schedule.countdown(-1), "late");
        equal("00:00:01", Schedule.countdown(1000), "1 second");
        equal("00:00:02", Schedule.countdown(1001), "round up");
        equal("00:01:00", Schedule.countdown(59_001), "minute");
        equal("01:00:00", Schedule.countdown(3_599_001), "hour");
        equal("1 д. 00:00:00", Schedule.countdown(86_399_999), "day");
        equal("366 д. 00:00:01", Schedule.countdown(366L * 86_400_000 + 1), "leap year");
        long utc = LocalDate.of(2026, 12, 31).atStartOfDay(ZoneId.of("UTC")).toInstant().toEpochMilli();
        equal("UTC+3", Schedule.offset(utc, TimeZone.getTimeZone("Europe/Moscow")), "Moscow");
        equal("UTC−3:30", Schedule.offset(utc, TimeZone.getTimeZone("America/St_Johns")), "Newfoundland");
        equal("UTC+5:45", Schedule.offset(utc, TimeZone.getTimeZone("Asia/Kathmandu")), "Nepal");
        equal("UTC+13:45", Schedule.offset(utc, TimeZone.getTimeZone("Pacific/Chatham")), "Chatham");
        Set<String> zones = ZoneId.getAvailableZoneIds();
        for (String id : zones) {
            for (int year = 2025; year <= 2028; year++) checkYear(ZoneId.of(id), year);
        }
        System.out.println("PASS: " + checks + " checks, " + zones.size()
                + " zones, 2025-2028, all four presets.");
    }
}
