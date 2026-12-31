import app.openring.core.SettingsBlocks;
import app.openring.core.StepCalories;
import app.openring.core.Texts;
import app.openring.core.Units;
import app.openring.core.analysis.FactorEffect;
import app.openring.core.analysis.SearchWalk;
import app.openring.core.analysis.Trends;
import app.openring.core.analysis.WalkText;
import app.openring.core.withings.WatchDays;

import java.util.Locale;

/** Settings, Units ({@code core/Units}): the conversions, typed numbers, and the sentences that use them. Run with tests/run_tests.sh. */
public class UnitsTest {
    static int passed, failed;

    static void eq(String name, Object got, Object want) {
        if (got.equals(want)) passed++;
        else {
            failed++;
            System.out.println("FAIL " + name + "\n  got: " + got + "\n  want: " + want);
        }
    }

    static void use(boolean other) {
        Units.set(new boolean[] {other, other, other, other});
    }

    public static void main(String[] args) {
        Locale l = Locale.US;
        String walk = "Walked 12.3 m (17 steps of 0.72 m).", profile = SettingsBlocks.profileStatus(34, 1, 62, 168);
        eq("metric without a choice", Units.status(), "kg, cm, °C, km");
        eq("metric: nothing changes", Units.temps("27 °C or more") + Units.changes("0.5 °C above") + Units.lengths(walk), "27 °C or more0.5 °C above" + walk);
        eq("metric: 0.3 warmer", Units.signedChange(0.3, l), "+0.3 °C");
        eq("metric: distances", WatchDays.distance(3240) + ", " + WatchDays.distance(850), "3.2 km, 850 m");
        String about = StepCalories.about(64);

        use(true);
        eq("the header", Units.status(), "lb, ft and in, °F, miles");
        eq("a temperature has the 32, a change has not", Units.temp(37) + " " + Units.change(1), "98.60000000000001 1.8");
        eq("a change keeps the sign rule", Units.signedChange(0.3, l) + " " + Units.signedChange(-0.01, l) + " " + Units.signedChange(Double.NaN, l), "+0.5 °F 0.0 °F -- °F");
        eq("a sentence of temperatures", Units.temps("A finger reads 27 °C or more, this one 34,5 °C."), "A finger reads 81 °F or more, this one 94,1 °F.");
        eq("a sentence of changes", Units.changes("at least 0.5 °C above, or 0.25 °C"), "at least 0.9 °F above, or 0.45 °F");
        eq("the body signals", Texts.radar("Skin temperature", -0.2, l), "-0.4 °F");
        eq("Trends", Trends.value(Trends.TEMP, 0.15, l) + " " + Trends.amount(Trends.TEMP, -0.15, l), "+0.27 °F 0.27 °F");
        eq("a life factor: the usual is a temperature, the difference a change", FactorEffect.usual(FactorEffect.TEMP, 35.8, l) + " " + FactorEffect.value(FactorEffect.TEMP, 35.92, l)
                + " " + FactorEffect.amount(FactorEffect.TEMP, 0.1, l), "96.44 °F 96.66 °F 0.18 °F");
        eq("distances", WatchDays.distance(3240) + ", " + WatchDays.distance(161) + ", " + WatchDays.distance(100), "2.0 miles, 0.1 miles, 328 ft");
        eq("the walk", Units.lengths(walk), "Walked 40.4 ft (17 steps of 2.4 ft).");
        eq("the step length", WalkText.stepLine(0.72, false, true, 175), "Steps of 2.4 ft: 0.41 × your height of 5 ft 9 in from the profile.");
        eq("where the ring is", SearchWalk.where(0.8, 2.1), "about 6.9 ft ahead and 2.6 ft to the right of where you started");
        eq("the profile", SettingsBlocks.profileStatus(34, 1, 62, 168), "34 years, female, 137 lb, 5 ft 6 in");
        eq("the walking estimate", StepCalories.about(68, 151, true).startsWith("Estimate: about 0.36 kcal for each lb of body weight and each mile walked")
                && StepCalories.about(68, 151, true).contains("your weight of 151 lb"), true);

        // typed numbers
        eq("typed lb", Units.parseLb("150") + " " + Units.parseLb("") + " " + Units.parseLb("9") + " " + Units.parseLb("99999999999"), "68 72 30 72");
        eq("typed feet and inches", Units.parseHeight("5", "9") + " " + Units.parseHeight("6", "") + " " + Units.parseHeight("", "9") + " " + Units.parseHeight("1", "0"), "175 183 175 100");
        boolean lb = true, stays = true, kg = true;
        for (int x = 67; x <= 551; x++) lb &= Units.shownLb(Units.toKg(x), x) == x;
        for (int k = 30; k <= 250; k++) kg &= Units.toKg(Units.shownLb(k, 0)) == k;
        for (int cm = 100; cm <= 230; cm++) {
            int in = Units.toInches(cm);
            stays &= Units.keepCm(Units.parseHeight(String.valueOf(in / 12), String.valueOf(in % 12)), cm) == cm;
        }
        eq("every typed lb is shown again as typed", lb, true);
        eq("saving without a change keeps the stored kg", kg, true);
        eq("... and the stored cm", stays, true);
        eq("the typed lb count only while they are the stored kg", Units.shownLb(80, 151), 176);

        // each unit alone
        Units.set(new boolean[] {false, false, true, false});
        eq("°F alone", Units.status() + "; " + Units.lengths("2 m, 175 cm"), "kg, cm, °F, km; 2 m, 175 cm");
        Units.set(new boolean[] {false, true, false, false});
        eq("feet for the height alone", Units.lengths("0.72 m and 175 cm"), "0.72 m and 5 ft 9 in");

        eq("the country's units", Units.usual(Units.TEMPERATURE, "US") + " " + Units.usual(Units.WEIGHT, "GB") + " " + Units.usual(Units.DISTANCE, "GB") + " " + Units.usual(Units.HEIGHT, "CH")
                + " " + Units.usual(Units.HEIGHT, "") + " " + Units.usual(Units.HEIGHT, null), "true false true false false false");
        use(false);
        eq("back to metric", StepCalories.about(64).equals(about) && SettingsBlocks.profileStatus(34, 1, 62, 168).equals(profile), true);
        System.out.println("units: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
