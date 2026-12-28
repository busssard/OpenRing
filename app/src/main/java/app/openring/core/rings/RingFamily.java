package app.openring.core.rings;

import java.text.Normalizer;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Which protocol family a device belongs to, from what the Device check sees: its advertised name, its service UUIDs
 * (advertised, or listed once connected) and the maker name it reads (issue #418, phase 1). It only <b>names</b> a family
 * for the screen and the report: nothing ever picks, pairs or syncs a device because of it (a QRing ring has no lock, so a
 * neighbour's ring looks the same as one's own; phase 2 pairs only by the address chosen in setup).
 *
 * <p>The facts come from the Driver hunt on issue #418 and are written down in docs/ARCHITECTURE.md ("Other rings"), with
 * their sources. Only names and UUIDs are used here, in our own words; no code or table was copied.
 *
 * <p>Its Withings words are the one name rule for "is this a Withings watch", used by the check's list
 * ({@code WatchCheck.likelyWatch}) and by Watch setup ({@code WatchCheck.setupName}); another family's service wins over
 * those words (review of #430). The Oura ring is a family too, so the check names the person's own ring and leaves it alone.
 */
public enum RingFamily {
    WITHINGS("Withings", "a Withings watch"),
    /** The ring Open Ring already reads (review of #430): the check names it and leaves it alone. */
    OURA("Oura", "an Oura ring"),
    QRING("QRing family (Colmi, Yawell, KSIX)", "a ring of the QRing family (Colmi, Yawell, KSIX)"),
    RINGCONN("RingConn", "a RingConn ring"),
    ULTRAHUMAN("Ultrahuman", "an Ultrahuman ring"),
    SAMSUNG("Samsung Galaxy Ring", "a Samsung Galaxy Ring"),
    ZEPP("Zepp (Amazfit)", "an Amazfit ring (Zepp)"),
    LEFUN("Lefun family", "a ring of the Lefun family"),
    VIATOM("Viatom (Wellue O2Ring)", "a Viatom or Wellue ring (O2Ring)"),
    /** A Garmin watch (issue #570, phase 1): named only, nothing is read from it yet; its line points to issue 570. */
    GARMIN("Garmin", "a Garmin watch"),
    UNKNOWN("not known", null);

    /** The family as the report names it ("Looks like: ..."). */
    public final String title;
    /** "a ring of the QRing family (Colmi, Yawell, KSIX)": the words after "This looks like"; null for {@link #UNKNOWN}. */
    public final String what;

    RingFamily(String title, String what) {
        this.title = title;
        this.what = what;
    }

    /** The issue where reports of other rings are collected. */
    public static final int ISSUE = 418;

    /** The issue where reports of Garmin watches are collected (the design round of the Garmin driver). */
    public static final int GARMIN_ISSUE = 570;

    /** Words in a name that mean a Withings watch (anywhere in the name, any case). */
    static final String[] WITHINGS_WORDS = {"withings", "steel", "activit", "scanwatch", "hwa0"};

    // service UUIDs (lower case) and their parts, from the Driver hunt
    /** QRing's main service (a Nordic UART style service with its own base). */
    public static final String QRING_SERVICE = "6e40fff0-b5a3-f393-e0a9-e50e24dcca9e";
    /** QRing's second service, for the large transfers (sleep, blood oxygen). */
    public static final String QRING_BIG = "de5bf728-d711-4e47-af26-65e3012a5dc7";
    public static final String RINGCONN_SERVICE = "8327ad99-2d87-4a22-a8ce-6dd7971c0437";
    /** Ultrahuman's two services; only their first 8 digits are published, so those are matched. */
    static final String[] ULTRAHUMAN_PREFIX = {"86f65000-", "86f61000-"};
    public static final String SAMSUNG_SERVICE = "00001b1b-0000-1000-8000-00805f9b34fb";
    public static final String LEFUN_SERVICE = "000018d0-0000-1000-8000-00805f9b34fb";
    public static final String VIATOM_SERVICE = "14839ac4-7d7e-415c-9a42-167340cf2339";
    /**
     * The service of the newer Garmin watches, on which the Multi Link multiplexer runs (docs/PROTOCOLS.md 6.4). The older
     * generation uses other characteristics whose UUIDs our sources do not name, so it is found by its name words only
     * (assumed: the same model names advertise on both generations).
     */
    public static final String GARMIN_SERVICE = "6a4e2800-667b-11e3-949a-0800200c9a66";
    /**
     * Garmin's model lines whose names are not ordinary words: one of them alone names a Garmin (whole word, or with digits
     * after it: "Forerunner 265", "fenix7x"; any case, accents ignored). Assumed from Garmin's model names: no advertisement
     * of a real watch was seen yet.
     */
    static final String[] GARMIN_WORDS = {"garmin", "forerunner", "fenix", "vivoactive", "vivosmart", "vivomove", "vivofit", "quatix", "tactix"};
    /**
     * Garmin's model lines whose names are ordinary words or names ("Galaxy S7 edge", "Lily's iPhone", "Instinct"): they
     * name a Garmin only with a second sign, Garmin's company id in the maker data of the scan (review of #659). Garmin's
     * service or "Garmin" as the maker read from Device Information name it on their own.
     */
    static final String[] GARMIN_MODEL_WORDS = {"edge", "lily", "approach", "descent", "instinct", "venu", "epix", "enduro", "marq"};
    /** Garmin's Bluetooth company id in maker data (Garmin International in the Bluetooth SIG list; assumed, not seen on a watch yet). */
    public static final int GARMIN_COMPANY_ID = 0x0087;
    /** The maker name RingConn rings give. */
    static final String RINGCONN_MAKER = "jz_tech";

    /**
     * Colmi's names: R, two digits and an underscore ("R02_341C"). The weakest sign of all: other devices (some tags) are
     * named this way too, so it only names the family when no service or maker said otherwise.
     */
    private static final Pattern QRING_NAME = Pattern.compile("^R\\d\\d_.*");

    /** True when the name means a Withings watch: one of the words anywhere in it, in any case. */
    public static boolean withingsName(String name) {
        if (name == null) return false;
        String n = name.toLowerCase(Locale.ROOT);
        for (String w : WITHINGS_WORDS) if (n.contains(w)) return true;
        return false;
    }

    /** True for a UUID with "WITH" in ASCII where the public notes put it (5749-5448). */
    public static boolean withingsService(String uuid) {
        return uuid != null && uuid.toLowerCase(Locale.ROOT).contains("-5749-5448-");
    }

    /** The Oura ring's service, {@code core/Protocol.SERVICE}. */
    public static final String OURA_SERVICE = app.openring.core.Protocol.SERVICE.toString().toLowerCase(Locale.ROOT);

    /** True when the name means an Oura ring: "oura" anywhere, in any case (the name rule of {@code ble/RingScanner.isOura}). */
    public static boolean ouraName(String name) {
        return name != null && name.toLowerCase(Locale.ROOT).contains("oura");
    }

    /** The family a service UUID belongs to, or null for a service no family claims. */
    public static RingFamily byService(String uuid) {
        if (uuid == null) return null;
        String s = uuid.toLowerCase(Locale.ROOT);
        if (withingsService(s)) return WITHINGS;
        if (s.equals(OURA_SERVICE)) return OURA;
        if (s.equals(QRING_SERVICE) || s.equals(QRING_BIG)) return QRING;
        if (s.equals(RINGCONN_SERVICE)) return RINGCONN;
        for (String p : ULTRAHUMAN_PREFIX) if (s.startsWith(p)) return ULTRAHUMAN;
        if (s.equals(SAMSUNG_SERVICE)) return SAMSUNG;
        if (s.equals(LEFUN_SERVICE)) return LEFUN;
        if (s.equals(VIATOM_SERVICE)) return VIATOM;
        if (s.equals(GARMIN_SERVICE)) return GARMIN;
        return null;
    }

    /**
     * The family of a device. A service is the strongest sign, so the services come first (the Withings service before
     * the others), then the maker name, then the names: Withings' words, Oura, then the other families (review of #430:
     * a "Steel R02" with the QRing service is a QRing ring, not a watch), and last a distinctive Garmin word or "Garmin"
     * as the maker (issue #570; its service counts with the other services). {@code services} and {@code maker} may be null.
     */
    public static RingFamily of(String name, List<String> services, String maker) {
        return of(name, services, maker, false);
    }

    /**
     * {@link #of(String, List, String)} with one more sign: {@code garminCompany} is true when the scan's maker data carries
     * {@link #GARMIN_COMPANY_ID}; with it, a Garmin model word that is also an ordinary word names a Garmin too.
     */
    public static RingFamily of(String name, List<String> services, String maker, boolean garminCompany) {
        for (String s : nz(services)) if (withingsService(s)) return WITHINGS;
        for (String s : nz(services)) {
            RingFamily f = byService(s);
            if (f != null) return f;
        }
        if (maker != null && maker.toLowerCase(Locale.ROOT).contains(RINGCONN_MAKER)) return RINGCONN;
        if (withingsName(name)) return WITHINGS;
        if (ouraName(name)) return OURA;
        String n = name == null ? "" : name.trim();
        String low = n.toLowerCase(Locale.ROOT);
        if (QRING_NAME.matcher(n).matches()) return QRING;
        if (n.startsWith("UH_") || low.contains("ultrahuman")) return ULTRAHUMAN;
        if (low.contains("ringconn")) return RINGCONN;
        if (low.contains("galaxy ring")) return SAMSUNG;
        if (low.contains("helio")) return ZEPP;
        if (low.contains("o2ring")) return VIATOM;
        // last, so every family found before still wins where it did (issue #570)
        if (garminName(name) || maker != null && maker.toLowerCase(Locale.ROOT).contains("garmin")) return GARMIN;
        if (garminCompany && garminModel(name)) return GARMIN; // an ordinary word needs Garmin's company id too (review of #659)
        return UNKNOWN;
    }

    /**
     * True when the name means a Garmin watch on its own: a word of the name is one of {@link #GARMIN_WORDS}, alone or
     * followed by digits ("fenix7"), in any case and with accents ignored. Checked after every other family's name rule,
     * so those still win where they did. A word that only starts like one ("Forerunners") is not a Garmin.
     */
    public static boolean garminName(String name) {
        return hasWord(name, GARMIN_WORDS);
    }

    /** True when the name holds one of the ordinary word model names ({@link #GARMIN_MODEL_WORDS}), by the same word rule. */
    public static boolean garminModel(String name) {
        return hasWord(name, GARMIN_MODEL_WORDS);
    }

    private static boolean hasWord(String name, String[] words) {
        if (name == null) return false;
        String n = Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
        for (String word : n.split("[^a-z0-9]+")) {
            for (String w : words) {
                if (!word.startsWith(w)) continue;
                String rest = word.substring(w.length());
                if (rest.isEmpty() || rest.matches("\\d+[a-z]{0,2}")) return true;
            }
        }
        return false;
    }

    /**
     * True for every family except Withings, Oura and unknown: the rings (and the Garmin watch, issue #570) Open Ring
     * cannot read yet. Their reports hold names and layout only, never a message.
     */
    public boolean otherRing() {
        switch (this) {
            case WITHINGS:
            case OURA:
            case UNKNOWN:
                return false;
            case GARMIN: // a watch, but checked like a ring: looked at, never listened to (issue #570, phase 1)
            default:
                return true;
        }
    }

    /** The issue a report of this family goes to: 570 for a Garmin watch, 418 for every other device. */
    public int issue() {
        return this == GARMIN ? GARMIN_ISSUE : ISSUE;
    }

    /** The Oura ring's line: Open Ring reads it already. */
    public static final String OURA_LINE = "This is an Oura ring. Open Ring already reads it, there is nothing to send.";

    /**
     * The one line the Device check shows for a device of this family once it was checked: what it looks like and what
     * to do with the report. Null for Withings, which has its own lines (the watch check of issue #251).
     */
    public String line() {
        switch (this) {
            case WITHINGS:
                return null;
            case OURA:
                return OURA_LINE;
            case UNKNOWN:
                return "Open Ring does not know this device. If it is a ring or watch, copy the report and add it to issue " + ISSUE
                        + " on GitHub, so we can learn how it talks.";
            case ZEPP:
                return "This looks like " + what + ". Open Ring cannot read it: its key comes only from Zepp's servers, and Open Ring "
                        + "never goes online. The report still helps, add it to issue " + ISSUE + " on GitHub.";
            case GARMIN:
                return "This looks like " + what + ". Open Ring cannot read it yet. Copy the report and add it to issue " + GARMIN_ISSUE
                        + " on GitHub.";
            default:
                return "This looks like " + what + ". Open Ring cannot read it yet. Copy the report and add it to issue " + ISSUE
                        + " on GitHub, so we can build it.";
        }
    }

    /** "Looks like a ring of the QRing family (Colmi, Yawell, KSIX)", the short line under a row of the scan list; null for unknown. */
    public String rowLine() {
        return what == null ? null : "Looks like " + what;
    }

    private static List<String> nz(List<String> l) {
        return l == null ? Collections.<String>emptyList() : l;
    }
}
