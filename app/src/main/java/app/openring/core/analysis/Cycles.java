package app.openring.core.analysis;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

import app.openring.core.Texts;
import app.openring.core.analysis.cycleforecast.Backtest;
import app.openring.core.analysis.cycleforecast.Forecast;
import app.openring.core.analysis.cycleforecast.Methods;
import app.openring.core.analysis.cycleforecast.OpenRingMethod;

/**
 * The period tracker's estimates from the logged days (issue #252, phase 1a1), the way "Design round: plan" and the
 * Design review on the issue settled them. Pure Java on calendar dates, so it runs in the JVM tests and travel never
 * moves a day. Nothing here is stored: the screens build it from the log each time, and logging starts no analysis.
 *
 * <ul>
 * <li><b>Periods</b>: days logged light, medium or heavy, with gaps of at most {@link #GAP_DAYS} unlogged days. An end
 * mark (Ended) on a day closes the period there: its last day is the last logged day on or before the mark, and the
 * next logged day starts a new one. Without a mark a period is over after {@link #OPEN_DAYS} days without a log.
 * Spotting never starts or extends a period, and a removal mark ("Nothing", flow -1) counts as no entry.</li>
 * <li><b>Cycles</b>: start to next start. A cycle more than {@link #FAR} days from the median of all cycles is left out
 * of the typical length and the spread ("maybe a period was not logged"), unless half of the cycles or more are that far
 * (then none is left out, {@code Methods.leftOut}).</li>
 * <li><b>Typical length</b>: of the last {@link #WINDOW} cycles kept, the median while there are fewer than
 * {@link #TRIM_FROM}, from then on the mean without the shortest and the longest. Spread: their standard deviation.</li>
 * <li><b>Next start</b>: the last start plus the typical length, give or take max(1, round(1.28 × SD)), which holds
 * about 4 in 5 starts. Without a cycle 29 days, with 1 or 2 the own median, both give or take {@link #WIDE}.</li>
 * <li><b>Late</b>: after the range, "later than expected by N days" (N from the expected day). After twice the
 * typical length the estimate waits for the next start.</li>
 * <li><b>Ovulation</b>: the next start minus {@link #LUTEAL} days, give or take max(3, round(1.28 × √(SD² + 2.4²)))
 * (2.4 days: the spread of the luteal phase in Bull et al. 2019; under 3 cycles SD is their 2.6 days). The fertile
 * window is the 5 days before the estimate plus that day. A calendar estimate, never a measurement.</li>
 * <li><b>Measured</b> (phase 2, {@link #measured}): with the temperature rise of each cycle ({@link TempRise}), the
 * person's own time from ovulation to the next period (the middle value of at least {@link TempRise#LUTEAL_FROM} cycles
 * with a rise) replaces the {@link #LUTEAL} days, and once this cycle's rise is found its ovulation day is the estimate
 * (give or take 1 or 2 days) and the next start that day plus the own time (or {@link #LUTEAL}), give or take
 * max(1, round(1.28 × √(spread² + error²))). Without a rise it stays the calendar estimate; {@link #method} says which.</li>
 * <li><b>Prediction method</b> (issue #383, {@link #withMethod}): the typical length and range above are Open Ring's; Settings
 * can pick another method ({@code cycleforecast.Methods}) or "Best for you", the one the backtest on the person's own
 * cycles found closest ({@link Backtest#best}). The method gives the expected length ({@link #step}) and the range; the
 * temperature rise stays a modifier on top ({@link #riseUsed}). {@link #typical}, {@link #length} and {@link #sd} stay
 * Open Ring's description of the cycles (regularity, unusual cycles, when the estimate waits).</li>
 * </ul>
 */
public final class Cycles {
    /** Amounts as stored ({@code data/Periods}): removed by the person, spotting, light, medium, heavy. */
    public static final int REMOVED = -1, SPOTTING = 0, LIGHT = 1, MEDIUM = 2, HEAVY = 3;
    /** Unlogged days a period may have between two logged days. */
    public static final int GAP_DAYS = 2;
    /** Without an end mark, a period is over after this many days without a log. */
    public static final int OPEN_DAYS = 3;
    /** A cycle more than this many days from the median is left out of the estimate. */
    public static final int FAR = 10;
    /** The estimate uses at most this many of the newest cycles. */
    public static final int WINDOW = 12;
    /** From this many cycles on, the typical length is the trimmed mean instead of the median. */
    public static final int TRIM_FROM = 5;
    /** Under this many cycles the range is {@link #WIDE} days. */
    public static final int FEW = 3;
    /** The typical cycle without any cycle of the person's own (Bull et al. 2019: 29.3 days). */
    public static final int DEFAULT_LENGTH = 29;
    /** The range with fewer than {@link #FEW} cycles, in days each way. */
    public static final int WIDE = 5;
    /** 1.28 standard deviations each way hold about 4 in 5 of a normal spread. */
    public static final double Z80 = 1.28;
    /** Ovulation is this many days before the next start (the owner's decision; Bull 2019 measured 12.4 on average). */
    public static final int LUTEAL = 14;
    /** The spread of the luteal phase, and of cycles within one person (Bull et al. 2019), in days. */
    public static final double LUTEAL_SD = 2.4, PERSON_SD = 2.6;
    /** The ovulation range is at least this many days each way. */
    public static final int OVULATION_MIN = 3;
    /** The fertile window: this many days before the ovulation estimate, plus that day. */
    public static final int FERTILE_BEFORE = 5;
    /** A cycle shorter or longer than these is unusual whatever the person's own spread. */
    public static final int SHORT = 21, LONG = 35;
    /**
     * Where the next start and the ovulation estimate come from: the calendar (the typical cycle minus {@link #LUTEAL}), the
     * calendar with the person's own time from ovulation to the period, or this cycle's measured rise (phase 2).
     */
    public static final int CALENDAR = 0, OWN_LUTEAL = 1, MEASURED = 2;

    /** One period: its first and last bleeding day. */
    public static final class Period {
        public final LocalDate start, last;
        /** Closed by an end mark (Ended), not by days without a log. */
        public final boolean marked;

        Period(LocalDate start, LocalDate last, boolean marked) {
            this.start = start;
            this.last = last;
            this.marked = marked;
        }

        /** Days from the first to the last bleeding day, both counted. */
        public int days() {
            return (int) ChronoUnit.DAYS.between(start, last) + 1;
        }

        public boolean holds(LocalDate d) {
            return !d.isBefore(start) && !d.isAfter(last);
        }

        @Override
        public String toString() {
            return start + ".." + last + (marked ? " ended" : "");
        }
    }

    /** One cycle: from a period's start to the next one's. */
    public static final class Cycle {
        public final LocalDate start, next;
        public final int length;
        /** More than {@link #FAR} days from the median (and fewer than half are): not in the estimate. */
        public final boolean leftOut;

        Cycle(LocalDate start, LocalDate next, boolean leftOut) {
            this.start = start;
            this.next = next;
            this.length = (int) ChronoUnit.DAYS.between(start, next);
            this.leftOut = leftOut;
        }

        @Override
        public String toString() {
            return start + " " + length + (leftOut ? " left out" : "");
        }
    }

    /** The day the estimate is made on. */
    public final LocalDate today;
    /** Every logged day with its amount (spotting included, removal marks not), oldest first. */
    public final TreeMap<LocalDate, Integer> flows;
    /** The end marks in force. */
    public final TreeSet<LocalDate> ends;
    /** Every period, oldest first. */
    public final List<Period> periods;
    /** Every cycle, oldest first. */
    public final List<Cycle> cycles;
    /** The cycles the estimate rests on (kept, the newest {@link #WINDOW}), oldest first. */
    public final List<Cycle> used;
    /** The typical cycle length in days, unrounded; {@link #length} rounded. */
    public final double typical;
    public final int length;
    /** The standard deviation of the {@link #used} cycles, NaN with fewer than 2. */
    public final double sd;
    /** The next start's range, in days each way. */
    public final int range;
    /** The expected next start, null without any period. */
    public final LocalDate next;
    /** The calendar's next start and range (the last start plus the typical length), the same as above unless {@link #MEASURED}. */
    public final LocalDate calendarNext;
    public final int calendarRange;
    /** {@link #range} and {@link #calendarRange} before rounding (in days each way), for the cycles further ahead ({@link #ahead}). */
    public final double rangeExact, calendarRangeExact;
    /** {@link #CALENDAR}, {@link #OWN_LUTEAL} or {@link #MEASURED}. */
    public final int method;
    /** The temperature rise of every cycle (phase 2), null when not worked out ({@link #of} alone). */
    public final TempRise.Analysis rise;
    /**
     * Settings' Prediction (issue #383): {@link Methods#BEST} or a method's id; {@link #of} alone is Open Ring, as before.
     * {@link #methodId} is the method in use (for Best for you the one the backtest picked), {@link #forecast} what it expects.
     */
    public final int choice, methodId;
    public final Forecast forecast;
    /** The cycle length the calendar counts with: the method's expected length in whole days ({@link #length} for Open Ring). */
    public final int step;
    /**
     * Whether this cycle's temperature rise and the own time from ovulation to the period change the estimate ({@link #riseAllowed}):
     * not for drip style chosen by hand (start days only, as drip), and not for Best for you when at least {@link RiseBacktest#MIN}
     * cycles show the measured estimate was further off than the calendar ({@link RiseBacktest#helps}), whatever calendar method
     * Best for you picked (design round of issue #383).
     */
    public final boolean riseUsed;
    /** The nights the rise was found in, kept for the backtest's replay; null for {@link #of} alone. */
    final TreeMap<LocalDate, Double> ring, mouth;
    /**
     * The backtests, worked out once when asked ({@link #backtest}, {@link #riseBacktest}), or for Best for you at once; the
     * calendar's is handed on to the Cycles {@link #measured} and {@link #withMethod} make of the same log.
     */
    private Backtest backtest;
    private RiseBacktest riseTest;
    /** Whether the temperature's own backtest decides {@link #riseUsed} (Best for you, temperatures in, not forced on). */
    private final boolean riseAsks;
    /** Temperature: decided by the choice and the backtest, or always on (the replay of {@link RiseBacktest}). */
    static final int TEMP_AUTO = 0, TEMP_ON = 1;
    /** The days from ovulation to the next period the estimate uses: {@link #LUTEAL}, or the own middle value. */
    public final int luteal;
    /** How much the days from ovulation to the next period vary (the own spread, else {@link #LUTEAL_SD}), in days. */
    public final double lutealSpread;
    /** The period running today, else null. */
    public final Period running;
    /** More than twice the typical length since the last start: the estimate waits for the next start. */
    public final boolean waiting;
    /** The calendar ovulation estimate (null without {@link #next}) and its range in days each way. */
    public final LocalDate ovulation;
    public final int ovulationRange;
    /**
     * "My periods have stopped" (phase 1a2): the day the person said so, else null. In force ({@link #stopped}) while no
     * period runs and every bleeding day lies before that day, so a period logged on it or later ends it by itself.
     */
    public final LocalDate stoppedSince;
    public final boolean stopped;

    private Cycles(Map<LocalDate, Integer> logged, Collection<LocalDate> marks, LocalDate today, LocalDate stoppedSince, TempRise.Analysis rise,
            TreeMap<LocalDate, Double> ring, TreeMap<LocalDate, Double> mouth, int choice, int temp, Backtest known, RiseBacktest riseKnown) {
        this.today = today;
        this.ring = ring;
        this.mouth = mouth;
        flows = new TreeMap<LocalDate, Integer>();
        if (logged != null) {
            for (Map.Entry<LocalDate, Integer> e : logged.entrySet()) {
                Integer f = e.getValue();
                if (e.getKey() != null && f != null && f >= SPOTTING && f <= HEAVY) flows.put(e.getKey(), f);
            }
        }
        ends = new TreeSet<LocalDate>();
        if (marks != null) for (LocalDate m : marks) if (m != null) ends.add(m);
        periods = Collections.unmodifiableList(findPeriods(flows, ends));
        List<Cycle> all = new ArrayList<Cycle>();
        int[] lengths = new int[Math.max(0, periods.size() - 1)];
        for (int i = 0; i + 1 < periods.size(); i++) lengths[i] = (int) ChronoUnit.DAYS.between(periods.get(i).start, periods.get(i + 1).start);
        boolean[] far = Methods.leftOut(lengths);
        for (int i = 0; i + 1 < periods.size(); i++) all.add(new Cycle(periods.get(i).start, periods.get(i + 1).start, far[i]));
        cycles = Collections.unmodifiableList(all);
        List<Cycle> kept = new ArrayList<Cycle>();
        for (Cycle c : all) if (!c.leftOut) kept.add(c);
        used = Collections.unmodifiableList(new ArrayList<Cycle>(kept.subList(Math.max(0, kept.size() - WINDOW), kept.size())));
        int[] u = new int[used.size()];
        for (int i = 0; i < u.length; i++) u[i] = used.get(i).length;
        typical = OpenRingMethod.typical(u);
        length = (int) Math.round(typical);
        sd = OpenRingMethod.sd(u);
        // the prediction method (issue #383): Open Ring's own rule gives exactly the numbers above
        this.choice = Methods.valid(choice) ? choice : Methods.OPEN_RING;
        int[] lens = lengths();
        // the same log gives the same backtest: measured() and withMethod() hand on one already worked out
        backtest = known;
        if (this.choice == Methods.BEST && backtest == null) backtest = Backtest.run(lens);
        methodId = this.choice == Methods.BEST ? backtest.best() : this.choice;
        forecast = Methods.get(methodId).predict(lens);
        step = forecast.days();
        calendarRangeExact = forecast.range;
        calendarRange = forecast.shown;
        Period last = periods.isEmpty() ? null : periods.get(periods.size() - 1);
        calendarNext = last == null ? null : last.start.plusDays(step);
        running = last != null && !last.marked && !last.start.isAfter(today) && ChronoUnit.DAYS.between(last.last, today) <= OPEN_DAYS ? last : null;
        waiting = last != null && running == null && ChronoUnit.DAYS.between(last.start, today) > 2L * length;
        double s = forecast.spread;
        this.rise = rise;
        boolean allowed = rise != null && riseAllowed(this.choice, temp);
        // Best for you lets the temperature's own backtest decide: worked out by make() on a first Cycles of the same log, so
        // this one never leaves the constructor half built
        riseAsks = allowed && temp == TEMP_AUTO && this.choice == Methods.BEST;
        riseTest = riseKnown;
        riseUsed = allowed && (riseTest == null || riseTest.helps());
        boolean own = riseUsed && rise.ownLuteal();
        luteal = own ? rise.lutealDays() : LUTEAL;
        double lutealSd = own && !Double.isNaN(rise.lutealSd) ? rise.lutealSd : LUTEAL_SD;
        lutealSpread = lutealSd;
        TempRise.Result now = rise == null ? null : rise.current;
        if (riseUsed && calendarNext != null && now != null && now.found() && now.start.equals(last.start)) {
            // this cycle's rise: its day, and the next start that day plus the time to the period
            method = MEASURED;
            boolean clear = now.confidence == TempRise.CLEAR;
            double err = clear ? TempRise.CLEAR_SD : TempRise.POSSIBLE_SD;
            ovulation = now.ovulation;
            ovulationRange = clear ? TempRise.CLEAR_RANGE : TempRise.POSSIBLE_RANGE;
            next = ovulation.plusDays(luteal);
            rangeExact = Z80 * Math.sqrt(lutealSd * lutealSd + err * err);
            range = Math.max(1, (int) Math.round(rangeExact));
        } else {
            method = own ? OWN_LUTEAL : CALENDAR;
            next = calendarNext;
            range = calendarRange;
            rangeExact = calendarRangeExact;
            ovulation = next == null ? null : next.minusDays(luteal);
            ovulationRange = Math.max(OVULATION_MIN, (int) Math.round(Z80 * Math.sqrt(s * s + lutealSd * lutealSd)));
        }
        this.stoppedSince = stoppedSince;
        stopped = stoppedSince != null && running == null && (last == null || last.last.isBefore(stoppedSince));
    }

    /**
     * The one rule for whether the temperature may change the estimate, from Settings' choice (design round of issue #383): always,
     * unless drip style was chosen by hand (it uses start days only, as drip does); forced on for the replay of
     * {@link RiseBacktest}. Under that, Best for you still lets the temperature's own backtest decide.
     */
    static boolean riseAllowed(int choice, int temp) {
        return choice != Methods.DRIP || temp == TEMP_ON;
    }

    /**
     * Builds the estimate; for Best for you with temperatures in two steps: a first Cycles without the temperature's backtest,
     * {@link RiseBacktest#run} on it (it replays the log and the nights, which that first one already holds in full), then the
     * Cycles that uses its answer. So {@code this} never leaves a constructor (Experiment view of issue #383).
     */
    private static Cycles make(Map<LocalDate, Integer> logged, Collection<LocalDate> marks, LocalDate today, LocalDate stoppedSince, TempRise.Analysis rise,
            TreeMap<LocalDate, Double> ring, TreeMap<LocalDate, Double> mouth, int choice, int temp, Backtest known) {
        Cycles first = new Cycles(logged, marks, today, stoppedSince, rise, ring, mouth, choice, temp, known, null);
        if (!first.riseAsks) return first;
        RiseBacktest test = RiseBacktest.run(first);
        return new Cycles(first.flows, first.ends, today, stoppedSince, rise, ring, mouth, choice, temp, first.knownBacktest(), test);
    }

    /**
     * The estimate on {@code today} from the logged days ({@code logged}: day to amount, {@link #REMOVED} to
     * {@link #HEAVY}; anything else is no entry) and the end marks.
     */
    public static Cycles of(Map<LocalDate, Integer> logged, Collection<LocalDate> ends, LocalDate today) {
        return make(logged, ends, today, null, null, null, null, Methods.OPEN_RING, TEMP_AUTO, null);
    }

    /** As above, with the day the person said "My periods have stopped" ({@code stoppedSince}, null when not). */
    public static Cycles of(Map<LocalDate, Integer> logged, Collection<LocalDate> ends, LocalDate today, LocalDate stoppedSince) {
        return make(logged, ends, today, stoppedSince, null, null, null, Methods.OPEN_RING, TEMP_AUTO, null);
    }

    /**
     * The same log and nights with Settings' Prediction {@code choice} (issue #383): {@link Methods#BEST} or a method's id;
     * an unknown id (a backup from a newer version) is Open Ring. Display only: the log is the same.
     */
    public Cycles withMethod(int choice) {
        return make(flows, ends, today, stoppedSince, rise, ring, mouth, choice, TEMP_AUTO, knownBacktest());
    }

    /**
     * What the app would have shown on {@code day} with only the log and the nights up to that day, with {@code method}
     * and the temperature on: the replay of {@link RiseBacktest}. Never sees anything after {@code day}.
     */
    static Cycles replay(Cycles full, LocalDate day, int method) {
        TreeMap<LocalDate, Integer> f = new TreeMap<LocalDate, Integer>(full.flows.headMap(day, true));
        TreeSet<LocalDate> e = new TreeSet<LocalDate>(full.ends.headSet(day, true));
        TreeMap<LocalDate, Double> r = full.ring == null ? null : new TreeMap<LocalDate, Double>(full.ring.headMap(day, true));
        TreeMap<LocalDate, Double> m = full.mouth == null ? null : new TreeMap<LocalDate, Double>(full.mouth.headMap(day, true));
        Cycles base = make(f, e, day, null, null, null, null, method, TEMP_ON, null);
        return make(f, e, day, null, TempRise.analyse(base, r, m, true), r, m, method, TEMP_ON, null);
    }

    /** Every cycle's length in days, oldest first (those left out too): what the prediction methods get. */
    public int[] lengths() {
        int[] out = new int[cycles.size()];
        for (int i = 0; i < out.length; i++) out[i] = cycles.get(i).length;
        return out;
    }

    /** How close each method would have been on this log (issue #383), worked out once. */
    public synchronized Backtest backtest() {
        if (backtest == null) backtest = Backtest.run(lengths());
        return backtest;
    }

    /** The backtest if it was worked out already, else null: handed to a Cycles of the same log so it is not run again. */
    private synchronized Backtest knownBacktest() {
        return backtest;
    }

    /**
     * How close the measured estimate would have been, on top of the calendar method in use ({@link #methodId}), worked out
     * once; null without temperatures ({@link #measured} not called).
     */
    public synchronized RiseBacktest riseBacktest() {
        if (rise == null) return null;
        if (riseTest == null) riseTest = RiseBacktest.run(this);
        return riseTest;
    }

    /**
     * The same log with the temperature rise of each cycle (phase 2): the ring's nights ({@code ring}, °C by the day the
     * morning falls on; left out and short nights not in it) and the morning temperatures by mouth ({@code mouth}, those
     * drip left out not in it). Either may be empty or null; with neither it is the calendar estimate.
     */
    public Cycles measured(TreeMap<LocalDate, Double> ring, TreeMap<LocalDate, Double> mouth) {
        return make(flows, ends, today, stoppedSince, TempRise.analyse(this, ring, mouth), ring, mouth, choice, TEMP_AUTO, knownBacktest());
    }

    /** {@code day} (yyyy-mm-dd) as a date, null when it is null or not a date (a setting from an older or damaged file). */
    public static LocalDate day(String day) {
        if (day == null) return null;
        try {
            return LocalDate.parse(day);
        } catch (java.time.format.DateTimeParseException e) {
            return null;
        }
    }

    /** Whether the tracker shows: demo mode always, else the Settings switch (1 on, 0 off), unset (-1) when the profile says female (1). */
    public static boolean shown(int choice, int sex, boolean demo) {
        return demo || choice == 1 || (choice < 0 && sex == 1);
    }

    static List<Period> findPeriods(TreeMap<LocalDate, Integer> flows, TreeSet<LocalDate> ends) {
        List<Period> out = new ArrayList<Period>();
        LocalDate start = null, last = null;
        for (Map.Entry<LocalDate, Integer> e : flows.entrySet()) {
            if (e.getValue() < LIGHT) continue; // spotting never starts or extends a period
            LocalDate d = e.getKey();
            if (last != null && ChronoUnit.DAYS.between(last, d) <= GAP_DAYS + 1 && markIn(ends, last, d) == null) {
                last = d;
                continue;
            }
            if (last != null) out.add(new Period(start, last, markIn(ends, last, d) != null));
            start = last = d;
        }
        if (last != null) out.add(new Period(start, last, ends.ceiling(last) != null));
        return out;
    }

    /** The first end mark on or after {@code from} and before {@code to}, else null. */
    static LocalDate markIn(TreeSet<LocalDate> ends, LocalDate from, LocalDate to) {
        LocalDate m = ends.ceiling(from);
        return m != null && m.isBefore(to) ? m : null;
    }

    // ------------------------------------------------------------------ questions the screens ask

    /** The newest period that started on or before {@code d}, else null. */
    public Period periodBefore(LocalDate d) {
        Period p = null;
        for (Period x : periods) if (!x.start.isAfter(d)) p = x;
        return p;
    }

    /** The period {@code d} lies in (first to last bleeding day, or up to today for the running one), else null. */
    public Period periodOn(LocalDate d) {
        Period p = periodBefore(d);
        if (p == null) return null;
        if (p.holds(d)) return p;
        return p == running && !d.isAfter(today) ? p : null;
    }

    /** The day of the cycle on {@code d} (the start is day 1), 0 before the first period. */
    public int cycleDay(LocalDate d) {
        Period p = periodBefore(d);
        return p == null ? 0 : (int) ChronoUnit.DAYS.between(p.start, d) + 1;
    }

    /** Whether Ended may be logged on {@code d}: a period runs today and {@code d} lies from its start to today. */
    public boolean canEnd(LocalDate d) {
        return running != null && !d.isBefore(running.start) && !d.isAfter(today);
    }

    /**
     * Whether there is an estimate to show: a period was logged, the last start is not more than twice the typical length
     * ago, and the person did not say the periods have stopped.
     */
    public boolean estimates() {
        return next != null && !waiting && !stopped;
    }

    /** Days the period is later than expected (from the expected day), once today is past the range; else 0. */
    public int lateBy() {
        if (!estimates() || running != null || !today.isAfter(next.plusDays(range))) return 0;
        return (int) ChronoUnit.DAYS.between(next, today);
    }

    /** {@code d} lies in the expected next period (its range). */
    public boolean inExpected(LocalDate d) {
        return estimates() && !d.isBefore(next.minusDays(range)) && !d.isAfter(next.plusDays(range));
    }

    /** {@code d} lies in the ovulation range. */
    public boolean inOvulation(LocalDate d) {
        return estimates() && !d.isBefore(ovulation.minusDays(ovulationRange)) && !d.isAfter(ovulation.plusDays(ovulationRange));
    }

    /** {@code d} lies in the fertile window (the 5 days before the ovulation estimate, and that day). */
    public boolean inFertile(LocalDate d) {
        return estimates() && !d.isBefore(ovulation.minusDays(FERTILE_BEFORE)) && !d.isAfter(ovulation);
    }

    // ------------------------------------------------- the cycles ahead (owner's feedback of 11 November)

    /**
     * One expected cycle after today: its period's most likely first day and range, its ovulation's most likely day and
     * range, and the fertile days. {@link #k} 1 is today's estimate itself ({@link #next}, {@link #range}, {@link #ovulation},
     * {@link #ovulationRange}); each later one is one typical cycle further, with a wider range.
     */
    public static final class Ahead {
        /** 1 for the next period, 2 for the one after it, and so on. */
        public final int k;
        public final LocalDate start, ovulation;
        /** In days each way. */
        public final int range, ovulationRange;

        Ahead(int k, LocalDate start, int range, LocalDate ovulation, int ovulationRange) {
            this.k = k;
            this.start = start;
            this.range = range;
            this.ovulation = ovulation;
            this.ovulationRange = ovulationRange;
        }

        public boolean inPeriod(LocalDate d) {
            return Math.abs(ChronoUnit.DAYS.between(start, d)) <= range;
        }

        public boolean inOvulation(LocalDate d) {
            return Math.abs(ChronoUnit.DAYS.between(ovulation, d)) <= ovulationRange;
        }

        public boolean inFertile(LocalDate d) {
            return !d.isBefore(ovulation.minusDays(FERTILE_BEFORE)) && !d.isAfter(ovulation);
        }

        /** How likely {@code d} is as the first day, compared with the most likely day (1 there, less further out, 0 outside the range). */
        public double periodWeight(LocalDate d) {
            return inPeriod(d) ? bell(ChronoUnit.DAYS.between(start, d), range) : 0;
        }

        /** The same for the ovulation day. */
        public double ovulationWeight(LocalDate d) {
            return inOvulation(d) ? bell(ChronoUnit.DAYS.between(ovulation, d), ovulationRange) : 0;
        }

        @Override
        public String toString() {
            return k + ": " + start + " +-" + range + ", ovulation " + ovulation + " +-" + ovulationRange;
        }
    }

    /**
     * A normal spread's height {@code dist} days from its middle, compared with the middle: the range holds about 4 in 5
     * ({@link #Z80} standard deviations each way), so the standard deviation is the range divided by 1.28.
     */
    static double bell(long dist, int range) {
        double sigma = Math.max(1, range) / Z80;
        return Math.exp(-0.5 * (dist / sigma) * (dist / sigma));
    }

    /**
     * The expected cycles from the next one on, as long as their period's range or their ovulation range starts on or
     * before {@code until}; empty without an estimate ({@link #estimates}). Cycle 1 is today's estimate. Cycle k starts
     * k - 1 typical lengths later (counted from today once the next period is due and has not come, so a late period moves
     * every later one), give or take {@code max(range, round(sqrt(r1² + (k - 1) × rc²)))}: r1 the next period's range,
     * rc the calendar's (1.28 × SD, or {@link #WIDE} days under {@link #FEW} cycles). Each cycle's own variation adds up, so
     * on the calendar alone the range grows with the square root of k. Its ovulation is {@link #luteal} days before, give
     * or take {@code max(3, round(sqrt(rk² + (1.28 × luteal spread)²)))}, never less than the next one's.
     */
    public List<Ahead> ahead(LocalDate until) {
        List<Ahead> out = new ArrayList<Ahead>();
        if (!estimates() || until == null) return out;
        out.add(new Ahead(1, next, range, ovulation, ovulationRange));
        LocalDate anchor = next.isBefore(today) ? today : next;
        double lut = Z80 * lutealSpread;
        for (int k = 2; step > 0; k++) {
            LocalDate start = anchor.plusDays((long) (k - 1) * step);
            double rk = Math.sqrt(rangeExact * rangeExact + (k - 1) * calendarRangeExact * calendarRangeExact);
            int r = Math.max(range, (int) Math.round(rk));
            // never narrower than a nearer cycle's (the next one's may rest on another spread)
            int or = Math.max(ovulationRange, Math.max(OVULATION_MIN, (int) Math.round(Math.sqrt(rk * rk + lut * lut))));
            LocalDate ov = start.minusDays(luteal);
            LocalDate first = ov.minusDays(Math.max(or, FERTILE_BEFORE));
            if (start.minusDays(r).isAfter(until) && first.isAfter(until)) break;
            out.add(new Ahead(k, start, r, ov, or));
        }
        return out;
    }

    /** The expected cycles that touch {@code d} (its period range, ovulation range or fertile days), from {@code list}. */
    public static List<Ahead> on(List<Ahead> list, LocalDate d) {
        List<Ahead> out = new ArrayList<Ahead>();
        for (Ahead a : list) if (a.inPeriod(d) || a.inOvulation(d) || a.inFertile(d)) out.add(a);
        return out;
    }

    /** "Thu 3 Dec", with the year when it is not the year of {@link #today}. */
    public String weekday(LocalDate d, Locale loc) {
        return d.format(DateTimeFormatter.ofPattern(d.getYear() == today.getYear() ? "EEE d MMM" : "EEE d MMM yyyy", loc));
    }

    /**
     * The card's big line with the most likely day: "Next period expected on Thu 3 Dec, give or take 3 days", "... any day
     * now, the most likely day was Thu 3 Dec", or the late line; null without an estimate.
     */
    public String dayLine(Locale loc) {
        if (!estimates()) return null;
        if (lateBy() > 0) return nextLine();
        if (next.isBefore(today)) return "Next period expected any day now, the most likely day was " + weekday(next, loc);
        return "Next period expected on " + weekday(next, loc) + ", give or take " + Texts.count(range, "day", "days");
    }

    /** The first and last day of Body's temperature chart with the cycle drawn on it, for the day {@code shown}. */
    public LocalDate[] tempWindow(LocalDate shown) {
        LocalDate s = shown == null || shown.isAfter(today) ? today : shown;
        LocalDate from = tempFrom(), month = s.minusDays(29);
        // a day before the cycles the chart covers: its own 30 days, as the chart without the tracker
        if (s.isBefore(from)) return new LocalDate[] {month, s};
        if (month.isBefore(from)) from = month;
        LocalDate to = today;
        if (estimates() && next.plusDays(range).isAfter(to)) to = next.plusDays(range);
        return new LocalDate[] {from, to};
    }

    /** The places in a cycle that {@link #phase} names, in the order of the cycle. */
    public enum Kind { PERIOD, BEFORE_OVULATION, FERTILE, OVULATION, AFTER_OVULATION, EXPECTED_PERIOD }

    /**
     * Where a day lies in its cycle, as {@link #phaseOf} works it out: the kind, whether the ovulation it is placed by was
     * measured (the temperature rise) or estimated, and the day of the period. Code decides by these fields, never by the
     * words of {@link #text}, so the touch text can change (or be translated, #603) without changing any result.
     */
    public static final class Phase {
        public final Kind kind;
        /** The ovulation comes from the measured rise; false on period days. */
        public final boolean measured;
        /** 1 on a period's first day, 0 outside a period. */
        public final int periodDay;

        Phase(Kind kind, boolean measured, int periodDay) {
            this.kind = kind;
            this.measured = measured;
            this.periodDay = periodDay;
        }

        /** The text names the measured rise: every kind but a period day and the expected period, when measured. */
        public boolean saysMeasured() {
            return measured && kind != Kind.PERIOD && kind != Kind.EXPECTED_PERIOD;
        }

        /** "period day 2", "before ovulation", "fertile days", "ovulation", "after ovulation" (each with "measured" or "estimate"), "expected period". */
        public String text() {
            String how = measured ? " (measured)" : " (estimate)";
            switch (kind) {
                case PERIOD: return "period day " + periodDay;
                case EXPECTED_PERIOD: return "expected period";
                case AFTER_OVULATION: return "after ovulation" + how;
                case OVULATION: return "ovulation" + how;
                case FERTILE: return "fertile days" + how;
                default: return "before ovulation" + how;
            }
        }
    }

    /**
     * Where {@code d} lies in its cycle, for touching the temperature chart: "period day 2", "before ovulation", "fertile
     * days", "ovulation", "after ovulation" (each with "measured" or "estimate"), "expected period"; null before the first period.
     */
    public String phase(LocalDate d) {
        Phase p = phaseOf(d);
        return p == null ? null : p.text();
    }

    /** The place of {@code d} in its cycle that {@link #phase} puts in words; null before the first period or when it is not known. */
    public Phase phaseOf(LocalDate d) {
        Period before = periodBefore(d);
        if (before == null) return null;
        Period p = periodOn(d);
        if (p != null) return new Phase(Kind.PERIOD, false, (int) (ChronoUnit.DAYS.between(p.start, d) + 1));
        // the ovulation of d's cycle: its measured rise, else the next start minus the luteal days
        LocalDate ov = null;
        boolean measured = false;
        TempRise.Result r = rise == null ? null : rise.at(d);
        if (r != null && r.found() && r.start.equals(before.start)) {
            ov = r.ovulation;
            measured = true;
        } else {
            int i = periods.indexOf(before);
            if (i + 1 < periods.size()) ov = periods.get(i + 1).start.minusDays(luteal);
            else if (estimates()) {
                ov = ovulation;
                measured = method == MEASURED;
            }
        }
        if (ov == null) return null;
        if (d.isAfter(ov)) return new Phase(inExpected(d) ? Kind.EXPECTED_PERIOD : Kind.AFTER_OVULATION, measured, 0);
        if (d.equals(ov)) return new Phase(Kind.OVULATION, measured, 0);
        if (!d.isBefore(ov.minusDays(FERTILE_BEFORE))) return new Phase(Kind.FERTILE, measured, 0);
        return new Phase(Kind.BEFORE_OVULATION, measured, 0);
    }

    /** A cycle under 21 or over 35 days, or (from 3 cycles) more than 2 standard deviations from the typical length. */
    public boolean unusual(Cycle c) {
        if (c.length < SHORT || c.length > LONG || c.leftOut) return true;
        return used.size() >= FEW && sd > 0 && Math.abs(c.length - typical) > 2 * sd;
    }

    /** How many of the newest 3 cycles were unusual. */
    public int unusualLately() {
        int n = 0;
        for (int i = Math.max(0, cycles.size() - 3); i < cycles.size(); i++) if (unusual(cycles.get(i))) n++;
        return n;
    }

    // ------------------------------------------------------------------------------- texts

    /** The name of an amount: "Heavy", "Medium", "Light", "Spotting", or "No entry". */
    public static String amount(Integer flow) {
        if (flow == null) return "No entry";
        switch (flow) {
            case HEAVY: return "Heavy";
            case MEDIUM: return "Medium";
            case LIGHT: return "Light";
            case SPOTTING: return "Spotting";
            default: return "No entry";
        }
    }

    /** "8 Nov", with the year when it is not the year of {@link #today}. */
    public String date(LocalDate d, Locale loc) {
        return d.format(DateTimeFormatter.ofPattern(d.getYear() == today.getYear() ? "d MMM" : "d MMM yyyy", loc));
    }

    /** "6 to 12 Nov", "29 Oct to 4 Nov". */
    public String span(LocalDate a, LocalDate b, Locale loc) {
        if (a.getYear() == b.getYear() && a.getMonth() == b.getMonth()) {
            return a.getDayOfMonth() + " to " + date(b, loc);
        }
        return date(a, loc) + " to " + date(b, loc);
    }

    /** The card's big line: "Day 3 of your period", "Cycle day 18", "No period logged since 3 Mar", "No period logged yet". */
    public String status(Locale loc) {
        if (periods.isEmpty()) return "No period logged yet";
        if (running != null) return "Day " + (ChronoUnit.DAYS.between(running.start, today) + 1) + " of your period";
        Period last = periods.get(periods.size() - 1);
        if (waiting || stopped) return "No period logged since " + date(last.start, loc);
        if (last.start.isAfter(today)) return "Next period logged for " + date(last.start, loc);
        return "Cycle day " + cycleDay(today);
    }

    /** The line under the status. */
    public String statusNote(Locale loc) {
        if (periods.isEmpty()) return "Tap Heavy, Medium or Light on the first day of your period. The app then estimates when the next one starts.";
        if (running != null) return "Tap the amount for each day, or Ended when it is over.";
        Period last = periods.get(periods.size() - 1);
        if (stopped) return STOPPED_NOTE;
        if (waiting) return "The estimate starts again with the next period you log.";
        if (last.start.isAfter(today)) return "";
        return "Days since your last period started on " + date(last.start, loc) + ", that day counted as 1.";
    }

    /** "Next period in about 9 days", or the late line; null without an estimate. */
    public String nextLine() {
        if (!estimates()) return null;
        int late = lateBy();
        if (late > 0) return "Your period is " + Texts.count(late, "day", "days") + " later than expected. Cycles vary, this happens.";
        long in = ChronoUnit.DAYS.between(today, next);
        if (in > 1) return "Next period in about " + in + " days";
        if (in == 1) return "Next period expected tomorrow";
        if (in == 0) return "Next period expected today";
        return "Next period expected any day now";
    }

    /** "Expected 6 to 12 Nov." with how sure it is and where it comes from; null without an estimate. */
    public String expectedLine(Locale loc) {
        if (!estimates()) return null;
        long in = ChronoUnit.DAYS.between(today, next);
        String soon = lateBy() > 0 || in < 0 ? "" : in == 0 ? "Today. " : in == 1 ? "Tomorrow. " : "In about " + in + " days. ";
        String when = soon + "Range " + span(next.minusDays(range), next.plusDays(range), loc) + ", the expected day in its middle is the most likely. ";
        if (method == MEASURED) {
            return when + "From the ovulation your temperature shows plus " + lutealWords() + ". The calendar alone says "
                    + span(calendarNext.minusDays(calendarRange), calendarNext.plusDays(calendarRange), loc) + ".";
        }
        if (used.size() < FEW && cycles.size() >= FEW) {
            // cycles were logged, but far ones are left out (code review of dev dadbb71: not "until you have logged 3")
            if (methodId != Methods.OPEN_RING && !forecast.fallback) return when + coverage();
            // only 3 cycles with 1 left out get here: fewer than half are ever left out (Methods.leftOut)
            return when + "Only " + used.size() + " of your " + cycles.size() + " cycles count (the other lies far from the rest, maybe a period was not logged), "
                    + "so the range is wider.";
        }
        if (used.isEmpty()) return when + "Until you have logged " + FEW + " cycles, this uses a typical cycle of " + DEFAULT_LENGTH + " days and a wider range.";
        if (used.size() < FEW) return when + "Until you have logged " + FEW + " cycles, this uses your own " + Texts.count(used.size(), "cycle", "cycles")
                + " and a wider range.";
        return when + coverage();
    }

    /**
     * What the range holds (code review of dev dadbb71): drip style's is drip's fixed 1 or 2 days, not a share of periods; the
     * others aim at about 4 in 5. With {@link Backtest#SHOWN_FROM} past periods checked, how often the start really fell in it.
     */
    String coverage() {
        String s = methodId == Methods.DRIP && !forecast.fallback
                ? "drip style shows " + Texts.count(calendarRange, "day", "days") + " each side of the most likely day, its fixed rule, not a share of periods."
                : "About 4 in 5 periods start within such a range.";
        Backtest.Score sc = cycles.size() > Backtest.FROM ? backtest().of(methodId) : null;
        if (sc != null && sc.n >= Backtest.SHOWN_FROM) s += " On " + sc.n + " of your past periods the start fell in it " + (sc.hits == 1 ? "once." : sc.hits + " times.");
        return s;
    }

    /**
     * "Ovulation likely around 1 Nov (give or take 4 days). ...", or once this cycle's rise is found "Ovulation likely on 1 Nov,
     * measured by your ring's temperature: next period expected 14 to 16 Nov."; null without an estimate.
     */
    public String ovulationLine(Locale loc) {
        if (!estimates()) return null;
        if (method == MEASURED) {
            TempRise.Result r = rise.current;
            return (r.confidence == TempRise.CLEAR ? "Ovulation likely on " + date(ovulation, loc) + ", measured by "
                    : "Ovulation possibly on " + date(ovulation, loc) + ", from a weaker rise in ") + TempRise.sourceWords(r.source)
                    + ": next period expected " + span(next.minusDays(range), next.plusDays(range), loc) + ".";
        }
        String why = method == OWN_LUTEAL ? "your own " + luteal + " days from ovulation to the period in " + rise.lutealN + " cycles with a temperature rise"
                : "about " + LUTEAL + " days before the next expected period";
        return "Ovulation expected on " + weekday(ovulation, loc) + ", give or take " + Texts.count(ovulationRange, "day", "days") + ". A calendar estimate from "
                + why + ", not a measurement." + riseYet();
    }

    /** Why this cycle has no measured day yet, for the calendar estimate's line. */
    private String riseYet() {
        TempRise.Result r = rise == null ? null : rise.current;
        if (r == null) return "";
        if (!riseUsed) return " " + riseOff();
        if (Math.max(r.ring.nights, r.mouth.nights) == 0) return " No temperatures in this cycle to measure it.";
        return " No lasting temperature rise in this cycle yet.";
    }

    /**
     * Why the temperature does not change the estimate (issue #383): drip style chosen by hand uses start days only, or on the
     * person's own cycles the measured estimate was further off than the calendar.
     */
    public String riseOff() {
        if (!riseAllowed(choice, TEMP_AUTO)) return "drip style chosen by hand uses start days only, not your temperature.";
        RiseBacktest t = riseTest;
        if (t == null) return "Your temperature is not used for this estimate.";
        return "Your temperature is not used: on " + Texts.count(t.n(), "past cycle", "past cycles") + " the estimate from it was further off than the calendar.";
    }

    /** "13 days, your own time from ovulation to the period (4 cycles)", or the usual 14 days. */
    String lutealWords() {
        if (method != CALENDAR && rise != null && rise.ownLuteal()) {
            return "your own " + luteal + " days to the period (from " + rise.lutealN + " cycles with a temperature rise)";
        }
        return "about " + LUTEAL + " days, the usual time from ovulation to the period, until " + TempRise.LUTEAL_FROM
                + " cycles with a rise give your own";
    }

    /**
     * "Likely fertile days: 27 Oct to 1 Nov, from the calendar only.", or once measured that they were (the rise shows only
     * after ovulation); null without an estimate.
     */
    public String fertileLine(Locale loc) {
        if (!estimates()) return null;
        if (method == MEASURED) {
            return "Likely fertile days were " + span(ovulation.minusDays(FERTILE_BEFORE), ovulation, loc)
                    + ". The rise shows only after ovulation, so it cannot tell them ahead.";
        }
        return "Likely fertile days: " + span(ovulation.minusDays(FERTILE_BEFORE), ovulation, loc) + ", from the calendar only.";
    }

    /** "Your cycles vary by about 3 days.", from 3 cycles; else null. */
    public String regularityLine() {
        if (used.size() < FEW) return null;
        long v = Math.round(sd);
        return v < 1 ? "Your cycles vary by less than a day." : "Your cycles vary by about " + Texts.count(v, "day", "days") + ".";
    }

    /** About the newest finished cycle when it was unusual or left out, else null. */
    public String unusualLine(Locale loc) {
        if (cycles.isEmpty()) return null;
        Cycle c = cycles.get(cycles.size() - 1);
        if (c.leftOut) return "The cycle from " + date(c.start, loc) + " was " + c.length + " days. It is left out of the estimate, maybe a period was not logged.";
        if (!unusual(c)) return null;
        String s = "Your last cycle was " + c.length + " days, " + (c.length > typical ? "longer" : "shorter") + " than your usual " + length + ". One unusual cycle is common.";
        if (unusualLately() >= 2) s += " This has happened twice lately. You could mention it to a doctor.";
        return s;
    }

    /** Always shown with the estimates. */
    public static final String NOT_ADVICE = "These are estimates from the periods you logged and get better with each cycle. "
            + "They are not birth control and not a medical diagnosis.";

    /**
     * What touching a day in the calendar reads: the date and amount, the day of the cycle, and why it lies in a band.
     * One line each.
     */
    public String describe(LocalDate d, Locale loc) {
        StringBuilder sb = new StringBuilder();
        sb.append(d.format(DateTimeFormatter.ofPattern("EEE d MMM yyyy", loc))).append(": ").append(amount(flows.get(d)));
        if (ends.contains(d)) sb.append(", marked as the end of a period");
        Period p = periodOn(d);
        int cd = cycleDay(d);
        List<Ahead> ahead = ahead(d);
        LocalDate from = expectedStartBefore(ahead, d);
        if (p != null) sb.append("\nDay ").append(ChronoUnit.DAYS.between(p.start, d) + 1).append(" of the period from ").append(date(p.start, loc));
        else if (from != null) sb.append("\nCycle day ").append(ChronoUnit.DAYS.between(from, d) + 1).append(" if the period starts on ").append(weekday(from, loc));
        else if (cd > 0) sb.append("\nCycle day ").append(cd);
        if (inExpected(d)) {
            sb.append("\nIn the expected next period (").append(span(next.minusDays(range), next.plusDays(range), loc)).append("): ");
            if (method == MEASURED) sb.append("the measured ovulation plus ").append(luteal).append(" days");
            else if (methodId != Methods.OPEN_RING) sb.append("your last start plus ").append(step).append(" days (").append(Methods.name(methodId)).append(')');
            else sb.append("your last start plus ").append(used.isEmpty() ? "a typical cycle of " + length + " days" : "your typical cycle of " + length + " days");
            sb.append(", give or take ").append(Texts.count(range, "day", "days")).append('.');
        }
        if (inOvulation(d)) {
            sb.append("\nIn the likely ovulation range (").append(span(ovulation.minusDays(ovulationRange), ovulation.plusDays(ovulationRange), loc)).append("): ");
            if (method == MEASURED) sb.append("the day before the temperature rose");
            else sb.append("about ").append(luteal).append(" days before the expected period");
            sb.append(", give or take ").append(Texts.count(ovulationRange, "day", "days")).append('.');
        }
        if (inFertile(d)) {
            sb.append("\nIn the likely fertile days (").append(span(ovulation.minusDays(FERTILE_BEFORE), ovulation, loc))
                    .append("): the ").append(FERTILE_BEFORE).append(" days before the ovulation estimate and that day.");
        }
        if (estimates() && d.equals(next)) sb.append("\nThe most likely first day of the next period.");
        if (estimates() && d.equals(ovulation)) sb.append(method == MEASURED ? "\nThe measured ovulation day." : "\nThe most likely ovulation day.");
        // the cycles after the next one (owner's feedback of 11 November)
        for (Ahead a : on(ahead, d)) {
            if (a.k == 1) continue;
            String which = " (" + (a.k - 1) + (a.k == 2 ? " cycle" : " cycles") + " after the next)";
            if (a.inPeriod(d)) {
                sb.append(d.equals(a.start) ? "\nThe most likely first day of a period" + which + ", give or take "
                        : "\nIn the period expected around " + weekday(a.start, loc) + which + ", give or take ").append(Texts.count(a.range, "day", "days")).append('.');
            }
            if (a.inOvulation(d)) {
                sb.append(d.equals(a.ovulation) ? "\nThe most likely ovulation day" + which + ", give or take "
                        : "\nIn the ovulation range around " + weekday(a.ovulation, loc) + which + ", give or take ").append(Texts.count(a.ovulationRange, "day", "days")).append('.');
            }
            if (a.inFertile(d)) sb.append("\nIn the likely fertile days before it.");
        }
        return sb.toString();
    }

    /**
     * For a day after today: the newest expected start on or before it that is not before today ({@code list} from
     * {@link #ahead}), else null. Its cycle day counts from there, not from the last logged start (code review of dev
     * dadbb71: two cycles ahead read "Cycle day 85").
     */
    LocalDate expectedStartBefore(List<Ahead> list, LocalDate d) {
        if (!d.isAfter(today)) return null;
        LocalDate from = null;
        for (Ahead a : list) if (!a.start.isAfter(d) && !a.start.isBefore(today)) from = a.start;
        return from;
    }

        // ------------------------------------------------------- "Your cycles" (phase 1a2): the analysis over time

    /** Average, spread (sample standard deviation), shortest and longest of some whole numbers of days or points. */
    public static final class Summary {
        public final int n;
        /** NaN without values; {@link #sd} NaN with fewer than 2. */
        public final double mean, sd;
        /** 0 without values. */
        public final int min, max;

        Summary(int[] v) {
            n = v.length;
            double s = 0;
            int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
            for (int x : v) {
                s += x;
                lo = Math.min(lo, x);
                hi = Math.max(hi, x);
            }
            mean = n == 0 ? Double.NaN : s / n;
            sd = Methods.sd(v);
            min = n == 0 ? 0 : lo;
            max = n == 0 ? 0 : hi;
        }
    }

    /** The logged days of one period by amount, and its score: light 1, medium 2, heavy 3 per day (spotting 0). */
    public static final class Amount {
        public final int light, medium, heavy, spotting, score;

        Amount(int light, int medium, int heavy, int spotting) {
            this.light = light;
            this.medium = medium;
            this.heavy = heavy;
            this.spotting = spotting;
            score = light * LIGHT + medium * MEDIUM + heavy * HEAVY;
        }
    }

    /** The periods that are over: every period except the one running now and one logged for a later day. */
    public List<Period> finished() {
        List<Period> out = new ArrayList<Period>();
        for (Period p : periods) if (p != running && !p.start.isAfter(today)) out.add(p);
        return out;
    }

    /** The cycles kept (not left out), oldest first: every one of them, not only the newest the estimate uses. */
    public List<Cycle> kept() {
        List<Cycle> out = new ArrayList<Cycle>();
        for (Cycle c : cycles) if (!c.leftOut) out.add(c);
        return out;
    }

    /** How many cycles are left out (more than {@link #FAR} days from the middle value). */
    public int leftOutCount() {
        return cycles.size() - kept().size();
    }

    /** Cycle length over every kept cycle. */
    public Summary cycleSummary() {
        List<Cycle> k = kept();
        int[] v = new int[k.size()];
        for (int i = 0; i < v.length; i++) v[i] = k.get(i).length;
        return new Summary(v);
    }

    /** Period length (first to last bleeding day, both counted) over the periods that are over. */
    public Summary periodSummary() {
        List<Period> f = finished();
        int[] v = new int[f.size()];
        for (int i = 0; i < v.length; i++) v[i] = f.get(i).days();
        return new Summary(v);
    }

    /** The amount score over the periods that are over. */
    public Summary amountSummary() {
        List<Period> f = finished();
        int[] v = new int[f.size()];
        for (int i = 0; i < v.length; i++) v[i] = amountOf(f.get(i)).score;
        return new Summary(v);
    }

    /** The logged days of {@code p} by amount (days without a log in between count nothing). */
    public Amount amountOf(Period p) {
        int l = 0, m = 0, h = 0, s = 0;
        for (Map.Entry<LocalDate, Integer> e : flows.subMap(p.start, true, p.last, true).entrySet()) {
            int f = e.getValue();
            if (f == HEAVY) h++;
            else if (f == MEDIUM) m++;
            else if (f == LIGHT) l++;
            else s++;
        }
        return new Amount(l, m, h, s);
    }

    /** Days from today to the expected start (0 today, below 0 once it passed), null without an estimate. */
    public Integer daysToNext() {
        return estimates() ? (int) ChronoUnit.DAYS.between(today, next) : null;
    }

    /** What touching a cycle's dot reads: "Cycle from 3 Oct: 29 days", with "left out" or "unusual" when so. */
    public String cycleTip(Cycle c, Locale loc) {
        String s = "Cycle from " + date(c.start, loc) + ": " + Texts.count(c.length, "day", "days");
        if (c.leftOut) return s + ", left out";
        return unusual(c) ? s + ", unusual" : s;
    }

    /** What touching a period's dot reads: "Period from 3 Oct: 5 days". */
    public String periodTip(Period p, Locale loc) {
        return "Period from " + date(p.start, loc) + ": " + Texts.count(p.days(), "day", "days");
    }

    /** What touching a period's amount reads: "3 Oct: score 11 (2 heavy, 2 medium, 1 light)". */
    public String amountTip(Period p, Locale loc) {
        Amount a = amountOf(p);
        StringBuilder sb = new StringBuilder(date(p.start, loc)).append(": score ").append(a.score).append(" (");
        boolean first = true;
        int[] n = {a.heavy, a.medium, a.light};
        String[] w = {"heavy", "medium", "light"};
        for (int i = 0; i < 3; i++) {
            if (n[i] == 0) continue;
            if (!first) sb.append(", ");
            sb.append(n[i]).append(' ').append(w[i]);
            first = false;
        }
        if (first) sb.append("nothing logged");
        return sb.append(')').toString();
    }

    /** One line of the list under the cycle chart: "3 Oct to 1 Nov: 29 days", with why it is marked. */
    public String cycleRow(Cycle c, Locale loc) {
        String s = span(c.start, c.next.minusDays(1), loc) + ": " + Texts.count(c.length, "day", "days");
        if (c.leftOut) return s + ", left out of the estimate, maybe a period was not logged";
        return unusual(c) ? s + ", unusual for you" : s;
    }

    /** The night temperature line goes back at most this many days. */
    public static final int TEMP_DAYS = 100;

    /**
     * The first day of the night temperature line: the start of the period before the last one (a whole cycle and the
     * one running now), else the last start, at most {@link #TEMP_DAYS} days back; without any period the last 30 days.
     */
    public LocalDate tempFrom() {
        LocalDate from = periods.isEmpty() ? today.minusDays(29) : periods.get(Math.max(0, periods.size() - 2)).start;
        LocalDate limit = today.minusDays(TEMP_DAYS - 1);
        return from.isBefore(limit) ? limit : from.isAfter(today) ? today : from;
    }

    /**
     * What touching a day of the night temperature line reads: "Tue 28 Oct: +0.2 °C, cycle day 14", with the period or
     * the estimate's band the day lies in. {@code dev} is the night's difference from the usual, NaN without a night.
     */
    public String tempTip(LocalDate d, double dev, Locale loc) {
        StringBuilder sb = new StringBuilder(d.format(DateTimeFormatter.ofPattern("EEE d MMM", loc))).append(": ");
        sb.append(!Double.isNaN(dev) ? Texts.signed(dev, loc) + " °C" : d.isAfter(today) ? "still to come" : "no night");
        appendPlace(sb, d);
        appendRise(sb, d, loc);
        return sb.toString();
    }

    /**
     * The same with the morning temperature by mouth imported from drip (phase 1b) next to the ring's, on two lines:
     * "Tue 28 Oct, cycle day 14" and "Ring +0.2 °C, mouth 36.62 °C at 07:10". {@code mouth} NaN without one; {@code time}
     * null without a time; {@code excluded} when drip left the reading out.
     */
    public String tempTip(LocalDate d, double dev, double mouth, String time, boolean excluded, Locale loc) {
        StringBuilder sb = new StringBuilder(d.format(DateTimeFormatter.ofPattern("EEE d MMM", loc)));
        appendPlace(sb, d);
        if (d.isAfter(today) && Double.isNaN(dev) && Double.isNaN(mouth)) return sb.append("\nStill to come").toString();
        sb.append('\n').append(Double.isNaN(dev) ? "No ring night" : "Ring " + Texts.signed(dev, loc) + " °C").append(", ");
        if (Double.isNaN(mouth)) sb.append("no mouth reading");
        else {
            sb.append("mouth ").append(String.format(loc, "%.2f", mouth)).append(" °C");
            if (time != null) sb.append(" at ").append(time);
            if (excluded) sb.append(", left out in drip");
        }
        appendRise(sb, d, loc);
        return sb.toString();
    }

    /** A night the rise found in its cycle (baseline, high, the ovulation day), on a line for each signal (phase 2). */
    private void appendRise(StringBuilder sb, LocalDate d, Locale loc) {
        TempRise.Result r = rise == null ? null : rise.at(d);
        if (r == null) return;
        String a = TempRise.nightNote(r.ring, d, "Ring", loc), b = TempRise.nightNote(r.mouth, d, "Mouth", loc);
        if (a != null && b != null && d.equals(r.ring.ovulation) && d.equals(r.mouth.ovulation)) b = null;
        if (a != null) sb.append('\n').append(a);
        if (b != null) sb.append('\n').append(b);
        if (r.ring.odd.contains(d) || r.mouth.odd.contains(d)) sb.append("\nLeft out of the rise: far from the nights around it");
    }

    /**
     * ", period day 2" or ", cycle day 14" on the first line, then the phase on a line of its own ("Fertile days (estimate),
     * ovulation range"), so the touch text stays narrow enough for the chart.
     */
    private void appendPlace(StringBuilder sb, LocalDate d) {
        Period p = periodOn(d);
        int cd = cycleDay(d);
        if (p != null) {
            sb.append(", period day ").append(ChronoUnit.DAYS.between(p.start, d) + 1);
            return;
        }
        if (cd > 0) sb.append(", cycle day ").append(cd);
        Phase ph = phaseOf(d);
        StringBuilder line = new StringBuilder(ph == null ? "" : ph.text());
        // the estimate's band, unless the phase already names it or comes from the measured rise
        boolean named = ph != null && (ph.kind == Kind.OVULATION || ph.kind == Kind.EXPECTED_PERIOD || ph.saysMeasured());
        if (!named && inOvulation(d)) line.append(line.length() > 0 ? ", " : "").append("ovulation range");
        else if (!named && inExpected(d)) line.append(line.length() > 0 ? ", " : "").append("expected period");
        if (line.length() > 0) sb.append('\n').append(Character.toUpperCase(line.charAt(0))).append(line.substring(1));
    }

    // --------------------------------------------- "My periods have stopped" (phase 1a2, the owner's wish of 30 Oct)

    /** The gentle question is asked from this age on, never below. */
    public static final int ASK_AGE = 40;
    /** It needs at least this many days without a logged bleeding day, and "Not yet" waits this long before asking again. */
    public static final int ASK_DAYS = 60;
    /** A year without a period: how menopause is usually defined. */
    public static final int YEAR_DAYS = 365;

    /** Days since the last logged bleeding day, -1 without any. */
    public int daysWithout() {
        if (periods.isEmpty()) return -1;
        return (int) ChronoUnit.DAYS.between(periods.get(periods.size() - 1).last, today);
    }

    /**
     * Whether the card asks "Have your periods stopped?": the profile age is {@link #ASK_AGE} or more, the person has not
     * said so yet, no period for more than twice the typical cycle ({@link #waiting}) and at least {@link #ASK_DAYS} days
     * since the last bleeding day, and "Not yet" ({@code notYet}, null when never answered) was at least
     * {@link #ASK_DAYS} days ago.
     */
    public boolean askStopped(int age, LocalDate notYet) {
        if (age < ASK_AGE || stoppedSince != null || !waiting || daysWithout() < ASK_DAYS) return false;
        return notYet == null || ChronoUnit.DAYS.between(notYet, today) >= ASK_DAYS;
    }

    /** "No period for 74 days. Have your periods stopped?" */
    public String askLine() {
        return "No period for " + Texts.count(Math.max(0, daysWithout()), "day", "days") + ". Have your periods stopped?";
    }

    /** What the question's two answers do, under it. */
    public static final String ASK_NOTE = "Yes: no more estimates, late lines or reminders, your past cycles stay. "
            + "Not yet: the app asks again in " + ASK_DAYS + " days.";

    /** Under the status while the person said the periods have stopped. */
    public static final String STOPPED_NOTE = "You said your periods have stopped, so there is no estimate and no reminder. "
            + "Your past cycles stay below. Logging a period day turns this off by itself.";

    /** After a year without a period while it is said to have stopped, plainly; else null. */
    public String yearLine(Locale loc) {
        if (!stopped || daysWithout() < YEAR_DAYS) return null;
        return "A year without a period now (the last one ended " + date(periods.get(periods.size() - 1).last, loc)
                + "). Twelve months without a period is how menopause is usually defined.";
    }

    // -------------------------------------------------------------------------------- demo

    /** The demo's nights after ovulation are this much warmer (°C), as in many people (issue #252, phase 1a2). */
    public static final double DEMO_RISE = 0.3;
    /** Today's day of the cycle in the demo: 4 nights after the made up ovulation, so the rise rule (3 high nights) holds. */
    public static final int DEMO_DAY = 20;

    /**
     * The demo's warmer nights (each by the day its morning falls on): after the calendar ovulation of each made up cycle
     * (its next start minus {@link #LUTEAL}) up to the night before that start, and in the cycle running today after the
     * estimate's ovulation day. Only the demo's made up log, never a real one.
     */
    public static TreeSet<LocalDate> demoWarmNights(LocalDate today) {
        Cycles c = of(demo(today), null, today);
        List<LocalDate> starts = new ArrayList<LocalDate>();
        for (Period p : c.periods) starts.add(p.start);
        if (c.next != null) starts.add(c.next);
        TreeSet<LocalDate> out = new TreeSet<LocalDate>();
        for (int i = 1; i < starts.size(); i++) {
            LocalDate s = starts.get(i);
            for (LocalDate d = s.minusDays(LUTEAL - 1); d.isBefore(s) && !d.isAfter(today); d = d.plusDays(1)) out.add(d);
        }
        return out;
    }

    /**
     * The cycles before {@link #demo}'s, oldest first (issue #383): about 2 1/3 years more, so demo mode has 3 years to compare the
     * prediction methods on. Mostly 27 to 33 days, slowly a little shorter, one 23 day cycle and one of 57 days (a period
     * that was not logged).
     */
    static final int[] DEMO_OLDER = {31, 29, 32, 30, 28, 31, 30, 33, 29, 57, 30, 28, 31, 29, 27, 30, 32, 29, 28, 30, 23, 29, 31, 28, 30, 29, 27, 30, 29};

    /**
     * Demo mode's whole log (issue #383): {@link #DEMO_OLDER} before {@link #demo}, about 3 years and 37 cycles, periods of
     * 4 to 6 days (the oldest 5 days, heavy on its second day, as the made up drip file expects). The newest 9 periods are
     * {@link #demo}'s, day for day. Day to amount; only made up, never a real log.
     */
    public static TreeMap<LocalDate, Integer> demoHistory(LocalDate today) {
        TreeMap<LocalDate, Integer> out = demo(today);
        LocalDate start = out.firstKey();
        for (int i = DEMO_OLDER.length - 1; i >= 0; i--) {
            start = start.minusDays(DEMO_OLDER[i]);
            int days = i == 0 ? 5 : 4 + (i * 7) % 3;
            for (int k = 0; k < days; k++) {
                int f = k == 0 ? (i % 3 == 0 ? MEDIUM : HEAVY) : k == 1 ? HEAVY : k < days - 2 ? MEDIUM : LIGHT;
                out.put(start.plusDays(k), f);
            }
        }
        return out;
    }

    /**
     * The demo's made up log (issue #252): 8 cycles of 27 to 31 days before the newest period, periods of 4 to 6 days
     * (heavy first, then lighter), one spotting day between two periods, and today on cycle day {@link #DEMO_DAY}, so the
     * running cycle already shows its temperature rise (phase 2). Day to amount.
     */
    public static TreeMap<LocalDate, Integer> demo(LocalDate today) {
        int[] cycle = {29, 27, 31, 28, 30, 28, 29, 31};
        int[] days = {5, 4, 6, 5, 4, 5, 6, 5, 5};
        TreeMap<LocalDate, Integer> out = new TreeMap<LocalDate, Integer>();
        LocalDate start = today.minusDays(DEMO_DAY - 1);
        for (int c : cycle) start = start.minusDays(c);
        for (int i = 0; i <= cycle.length; i++) {
            for (int k = 0; k < days[i]; k++) {
                int f = k == 0 ? (i % 3 == 0 ? MEDIUM : HEAVY) : k == 1 ? HEAVY : k < days[i] - 2 ? MEDIUM : LIGHT;
                out.put(start.plusDays(k), f);
            }
            if (i == 4) out.put(start.plusDays(14), SPOTTING);
            if (i < cycle.length) start = start.plusDays(cycle[i]);
        }
        return out;
    }
}
