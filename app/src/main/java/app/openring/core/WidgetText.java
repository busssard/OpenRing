package app.openring.core;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * The words of the home screen widget ({@code ui/ScoreWidget}). Days and times are written out ("Wed 30 Dec 14:05"),
 * never "today" or "2 hours ago": the widget stays as it is until new data comes, and such words would turn wrong meanwhile.
 */
public final class WidgetText {
    private WidgetText() {}

    public static final String EMPTY = "No data yet. Tap to open Open Ring.";

    private static String day(LocalDate d, Locale l) {
        return d.format(DateTimeFormatter.ofPattern("EEE d MMM", l));
    }

    /** "Wed 30 Dec, slept 7h 12m", or only the day without a night; in demo mode "Demo data" in front. */
    public static String top(LocalDate day, double asleepMin, boolean demo, Locale l) {
        return (demo ? "Demo data, " : "") + day(day, l) + (Double.isNaN(asleepMin) ? "" : ", slept " + Texts.hm(asleepMin));
    }

    /** "Ring 64 %, synced Wed 30 Dec 14:05"; empty when neither is known. The day is always there: the time alone reads as today's. */
    public static String bottom(int battery, long lastSync, ZoneId zone, Locale l) {
        StringBuilder s = new StringBuilder();
        if (battery >= 0 && battery <= 100) s.append("Ring ").append(battery).append(" %");
        if (lastSync > 0) {
            Instant at = Instant.ofEpochSecond(lastSync);
            LocalDate d = at.atZone(zone).toLocalDate();
            s.append(s.length() > 0 ? ", synced " : "Synced ").append(day(d, l)).append(' ')
                    .append(at.atZone(zone).format(DateTimeFormatter.ofPattern("HH:mm", l)));
        }
        return s.toString();
    }

    /** What a screen reader says for a dial: "Sleep 89" or "Sleep, no score". */
    public static String spoken(String name, double score) {
        return Double.isNaN(score) || score < 0 ? name + ", no score" : name + " " + Math.round(score);
    }
}
