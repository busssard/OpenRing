import app.openring.core.WidgetText;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Locale;

/** The words of the home screen widget ({@code core/WidgetText}). Run with tests/run_tests.sh. */
public class WidgetTest {
    static int passed, failed;

    static void eq(String name, Object got, Object want) {
        if (got.equals(want)) passed++;
        else {
            failed++;
            System.out.println("FAIL " + name + "\n  got: " + got + " want: " + want);
        }
    }

    public static void main(String[] args) {
        ZoneId z = ZoneId.of("Europe/Zurich");
        long at = LocalDate.parse("2026-12-30").atTime(14, 5).atZone(z).toEpochSecond();
        eq("widget: the day and the sleep", WidgetText.top(LocalDate.parse("2026-12-30"), 432, false, Locale.UK), "Wed 30 Dec, slept 7h 12m");
        eq("widget: no night, demo", WidgetText.top(LocalDate.parse("2026-12-30"), Double.NaN, true, Locale.UK), "Demo data, Wed 30 Dec");
        eq("widget: battery and sync", WidgetText.bottom(64, at, z, Locale.UK), "Ring 64 %, synced Wed 30 Dec 14:05");
        eq("widget: sync alone", WidgetText.bottom(-1, at, z, Locale.UK), "Synced Wed 30 Dec 14:05");
        eq("widget: nothing known", WidgetText.bottom(-1, 0, z, Locale.UK), "");
        eq("widget: spoken", WidgetText.spoken("Sleep", 88.6) + "; " + WidgetText.spoken("Sleep", Double.NaN), "Sleep 89; Sleep, no score");
        System.out.println("widget: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
