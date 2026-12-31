package app.openring.core;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The units on the screens (Settings, Units): kg or lb, cm or feet and inches, °C or °F, km or miles. Everything is stored,
 * calculated, exported and sent to a watch in kg, cm, °C and metres; only what is shown and typed is converted, here.
 *
 * <p>The choice is one for the whole app and is read where a sentence is made, so it is kept here for everyone:
 * {@code data/Prefs} sets it whenever the settings are opened. Without that (the JVM tests) everything is metric.
 */
public final class Units {
    private Units() {}

    public static final int WEIGHT = 0, HEIGHT = 1, TEMPERATURE = 2, DISTANCE = 3;
    /** The rows of Settings, by the constants above, each with its metric and its other unit. */
    public static final String[] NAMES = {"Weight", "Height", "Temperature", "Distance"};
    public static final String[][] CHOICES = {{"kg", "lb"}, {"cm", "ft and in"}, {"°C", "°F"}, {"km", "miles"}};

    public static final double KG_PER_LB = 0.45359237, CM_PER_IN = 2.54, M_PER_MILE = 1609.344, M_PER_FT = 0.3048;

    private static volatile boolean lb, ft, fahrenheit, miles;

    /** The choice by {@link #WEIGHT} to {@link #DISTANCE}, true for the other unit than the metric one. */
    public static void set(boolean[] other) {
        lb = other[WEIGHT];
        ft = other[HEIGHT];
        fahrenheit = other[TEMPERATURE];
        miles = other[DISTANCE];
    }

    public static boolean lb() { return lb; }
    public static boolean ft() { return ft; }
    public static boolean fahrenheit() { return fahrenheit; }
    public static boolean miles() { return miles; }

    /** What people in {@code country} (two letters) are used to: true for the other unit than the metric one. */
    public static boolean usual(int what, String country) {
        switch (what) {
            case DISTANCE: return in(country, "US GB LR MM"); // the watch's setup asked the same before
            case TEMPERATURE: return in(country, "US LR BS BZ KY PW FM MH");
            default: return in(country, "US LR");
        }
    }

    private static boolean in(String country, String list) {
        return country != null && country.length() == 2 && (" " + list + " ").contains(" " + country + " ");
    }

    /** The Settings header: "kg, cm, °C, km". */
    public static String status() {
        return CHOICES[WEIGHT][lb ? 1 : 0] + ", " + CHOICES[HEIGHT][ft ? 1 : 0] + ", " + CHOICES[TEMPERATURE][fahrenheit ? 1 : 0] + ", " + CHOICES[DISTANCE][miles ? 1 : 0];
    }

    // ------------------------------------------------------------------------------------------------ temperature

    /** "°C" or "°F". */
    public static String degree() {
        return CHOICES[TEMPERATURE][fahrenheit ? 1 : 0];
    }

    /** A temperature in °C as shown. */
    public static double temp(double c) {
        return fahrenheit ? c * 1.8 + 32 : c;
    }

    /** A change or a difference in °C as shown: without the 32 a temperature has. */
    public static double change(double c) {
        return fahrenheit ? c * 1.8 : c;
    }

    /** "+0.3 °C" or "+0.5 °F", with the sign rule of {@link Texts#signed(double, Locale)}. */
    public static String signedChange(double c, Locale l) {
        return Texts.signed(change(c), l) + " " + degree();
    }

    private static final Pattern DEGREES = Pattern.compile("(\\d+)(?:([.,])(\\d+))? °C");
    private static final Pattern LENGTH = Pattern.compile("(?<![\\d.,])(\\d+)(?:([.,])(\\d+))? (cm|m)\\b");

    /** A finished sentence with temperatures in °C ("a finger reads 27 °C or more") in the chosen unit, as precise as before. */
    public static String temps(String s) {
        return fahrenheit ? degrees(s, 32) : s;
    }

    /** As {@link #temps}, for a sentence whose temperatures are all differences ("0.5 °C above your usual"). */
    public static String changes(String s) {
        return fahrenheit ? degrees(s, 0) : s;
    }

    private static String degrees(String s, double plus) {
        Matcher m = DEGREES.matcher(s);
        StringBuffer b = new StringBuffer();
        while (m.find()) m.appendReplacement(b, number(m, 1.8, plus, m.group(3) == null ? 0 : m.group(3).length()) + " °F");
        return m.appendTail(b).toString();
    }

    /** The number {@code m} found, times and plus, with its own decimal sign and that many decimals. */
    private static String number(Matcher m, double times, double plus, int decimals) {
        double v = Double.parseDouble(m.group(1) + (m.group(3) == null ? "" : "." + m.group(3)));
        String n = String.format(Locale.ROOT, "%." + decimals + "f", v * times + plus);
        return m.group(2) == null ? n : n.replace(".", m.group(2));
    }

    // ------------------------------------------------------------------------------------------------ distance and lengths

    /** "km" or "miles". */
    public static String far() {
        return CHOICES[DISTANCE][miles ? 1 : 0];
    }

    /** Metres as km or miles. */
    public static double far(double metres) {
        return metres / (miles ? M_PER_MILE : 1000);
    }

    /** "3.2 km" or "850 m"; "2.0 miles" or, under a tenth of a mile, "300 ft". */
    public static String distance(int metres) {
        if (miles) return metres >= M_PER_MILE / 10 ? String.format(Locale.US, "%.1f miles", far(metres)) : Math.round(metres / M_PER_FT) + " ft";
        return metres >= 1000 ? String.format(Locale.US, "%.1f km", metres / 1000.0) : metres + " m";
    }

    /** "m" or "ft": heights climbed and the short ways of Find my ring go with the distance. */
    public static String near() {
        return miles ? "ft" : "m";
    }

    /** Metres as m or feet. */
    public static double near(double metres) {
        return miles ? metres / M_PER_FT : metres;
    }

    /** A finished sentence with lengths in m ("walked 12.3 m") or a height in cm in the chosen units, as precise as before. */
    public static String lengths(String s) {
        if (!miles && !ft) return s;
        Matcher m = LENGTH.matcher(s);
        StringBuffer b = new StringBuffer();
        while (m.find()) {
            boolean cm = m.group(4).equals("cm");
            if (cm ? !ft : !miles) m.appendReplacement(b, Matcher.quoteReplacement(m.group()));
            else if (cm) m.appendReplacement(b, height(Integer.parseInt(m.group(1))));
            else m.appendReplacement(b, number(m, 1 / M_PER_FT, 0, Math.min(1, m.group(3) == null ? 0 : m.group(3).length())) + " ft");
        }
        return m.appendTail(b).toString();
    }

    // ------------------------------------------------------------------------------------------------ the profile

    /** kg as whole lb. */
    public static int toLb(double kg) {
        return (int) Math.round(kg / KG_PER_LB);
    }

    /** lb as the whole kg that are stored. */
    public static int toKg(int lb) {
        return (int) Math.round(lb * KG_PER_LB);
    }

    /** cm as whole inches (69 is 5 feet 9). */
    public static int toInches(int cm) {
        return (int) Math.round(cm / CM_PER_IN);
    }

    public static int toCm(int feet, int inches) {
        return (int) Math.round((feet * 12 + inches) * CM_PER_IN);
    }

    /** "62 kg" or "137 lb". {@code typedLb} is the weight as it was typed, 0 when it was typed in kg. */
    public static String weight(int kg, int typedLb) {
        return lb ? shownLb(kg, typedLb) + " lb" : kg + " kg";
    }

    /** The lb that were typed while they still are the stored kg: 151 lb is stored as 68 kg, which alone would read 150. */
    public static int shownLb(int kg, int typedLb) {
        return typedLb > 0 && toKg(typedLb) == kg ? typedLb : toLb(kg);
    }

    /** "168 cm" or "5 ft 6 in". */
    public static String height(int cm) {
        return ft ? toInches(cm) / 12 + " ft " + toInches(cm) % 12 + " in" : cm + " cm";
    }

    /** Typed lb as kg in the limits, the usual weight when it is no whole number. */
    public static int parseLb(String text) {
        Integer v = whole(text);
        return v == null ? InputLimit.WEIGHT_KG.def : InputLimit.WEIGHT_KG.clamp(toKg(v));
    }

    /** Typed feet and inches as cm in the limits; empty inches are none, and without whole feet it is the usual height. */
    public static int parseHeight(String feet, String inches) {
        Integer f = whole(feet), i = inches.trim().isEmpty() ? Integer.valueOf(0) : whole(inches);
        return f == null || i == null ? InputLimit.HEIGHT_CM.def : InputLimit.HEIGHT_CM.clamp(toCm(f, i));
    }

    /** The stored height while the typed one reads the same in feet and inches (176 cm is not saved as 175 again and again). */
    public static int keepCm(int typed, int stored) {
        return toInches(typed) == toInches(stored) ? stored : typed;
    }

    private static Integer whole(String s) {
        try {
            return Math.max(0, Math.min(9999, Integer.parseInt(s.trim())));
        } catch (NumberFormatException x) {
            return null;
        }
    }
}
