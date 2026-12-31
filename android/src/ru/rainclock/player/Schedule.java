package ru.rainclock.player;

import java.util.Calendar;
import java.util.TimeZone;
import java.util.Locale;

final class Schedule {
    static final int[] OFFSETS = {343000, 362000, 365000, 344000};
    static final int[] CUES = {342721, 362021, 364755, 343750};
    static final String[] EVENTS = {"Первый удар часов", "«Дамы и господа…»", "«С Новым…»", "00:00 в кадре"};
    static final String[] STARTS = {"23:54:17", "23:53:58", "23:53:55", "23:54:16"};

    // Keep the advertised whole-second starts. Distribute the measured cue
    // correction over the first minute, well before the midnight sequence.
    static long mediaAt(long elapsed,int index) {
        return elapsed+Math.round((CUES[index]-OFFSETS[index])*
                Math.min(1.0,Math.max(0.0,elapsed/60000.0)));
    }

    static long elapsedAt(long media,int index) {
        long bias=CUES[index]-OFFSETS[index];
        return media>=60000+bias ? media-bias : Math.round(media*60000.0/(60000+bias));
    }

    static String precise(int ms) {
        int fraction=Math.max(0,ms)%1000;
        return position(ms)+","+(fraction<100?"0":"")+two(fraction);
    }

    static String testClock(long relative) {
        long seconds=((relative+86400000L)/1000)%86400;
        return two(seconds/3600)+":"+two(seconds/60%60)+":"+two(seconds%60);
    }

    static long target(long now, TimeZone zone, int event) {
        Calendar local = Calendar.getInstance(zone, Locale.ROOT);
        local.setTimeInMillis(now);
        int year = local.get(Calendar.YEAR);
        // Keep the just-started session available for a late return after midnight.
        if (local.get(Calendar.MONTH) == Calendar.JANUARY &&
            local.get(Calendar.DAY_OF_MONTH) == 1 && local.get(Calendar.HOUR_OF_DAY) == 0 &&
            local.get(Calendar.MINUTE) < 15) year--;
        local.clear();
        local.set(year, Calendar.DECEMBER, 31, 23, 54, 17);
        return local.getTimeInMillis() - (OFFSETS[event] - OFFSETS[0]);
    }

    static String two(long n) { return n < 10 ? "0" + n : Long.toString(n); }

    static String clock(long now, TimeZone zone) {
        long seconds = (now + zone.getOffset(now)) / 1000 % 86400;
        return two(seconds / 3600) + ":" + two(seconds / 60 % 60) + ":" + two(seconds % 60);
    }

    static String offset(long now, TimeZone zone) {
        int minutes = zone.getOffset(now) / 60000;
        int n = Math.abs(minutes);
        return "UTC" + (minutes < 0 ? "−" : "+") + (n / 60) + (n % 60 == 0 ? "" : ":" + two(n % 60));
    }

    static String countdown(long remaining) {
        long n = (Math.max(0, remaining) + 999) / 1000;
        String days = n < 86400 ? "" : (n / 86400) + " д. ";
        return days + two(n / 3600 % 24) + ":" + two(n / 60 % 60) + ":" + two(n % 60);
    }

    static String position(int ms) {
        int s = Math.max(0, ms) / 1000;
        return two(s / 60) + ":" + two(s % 60);
    }
}
