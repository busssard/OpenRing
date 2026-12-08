package app.openring.ui;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Iterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.openring.core.Texts;
import app.openring.core.analysis.Scores;
import app.openring.core.analysis.ScreenTime;
import app.openring.core.analysis.StageShare;
import app.openring.core.analysis.Stats;
import app.openring.core.analysis.TS;
import app.openring.core.analysis.WakeUps;
import app.openring.data.Json;
import app.openring.data.Prefs;

/** The six main screens, built from a {@link DayData}. */
public final class Pages {
    private Pages() {}

    public interface Nav {
        void go(int tab);

        /** Open Live; {@code spo2} with blood oxygen switched on. Demo mode shows made up readings there (issue #185). */
        void live(boolean spo2);

        void sync();

        /** Show another day (e.g. a night picked from the recent nights strip). */
        void showDay(java.time.LocalDate day);

        /** Load the day again (after a setting on the page changed). */
        void reload();
    }

    // core/Tour.TODAY and SLEEP use these numbers (issue #453, TourTest checks 0 and 1): change them together
    public static final int TODAY = 0, SLEEP = 1, READINESS = 2, ACTIVITY = 3, BODY = 4, SCREEN = 5;

    // ======================================================================== TODAY

    /**
     * Today (owner's wish of 17 November: "The sentence is the main input for the human"): the scores with the battery in one
     * folded line per device, then Your day with its sentence and line, so both are on the first screen with a ring, a watch
     * or only the phone; the rest below, in the order {@code core/TodayCards} gives.
     */
    public static View today(final Context c, DayData d, final Nav nav, String syncLine) {
        LinearLayout root = Ui.vbox(c);
        // without a ring by choice (issue #329) the ring's buttons add one instead
        final boolean noRing = PhoneViews.noRing(c);
        View left = d.has.ring ? leftOutCard(c, d) : null;
        for (String k : app.openring.core.TodayCards.of(d.has, !d.badges.isEmpty(), left != null, d.periodShown, d.handAsk)) {
            int before = root.getChildCount();
            if (app.openring.core.TodayCards.SCORES.equals(k)) {
                root.addView(d.has.ring ? ringScores(c, d, nav, noRing) : DeviceViews.scoresWithout(c, d, nav));
            } else if (app.openring.core.TodayCards.DAY.equals(k)) {
                View day = d.has.ring ? ringDay(c, d, nav, noRing) : dayCard(c, d, d.has.watch && !Double.isNaN(d.score("readiness")), null);
                if (day != null) root.addView(day);
            } else if (app.openring.core.TodayCards.HAND_ASK.equals(k)) {
                // no night for last night after a sync (issue #427): enter it by hand, or Not now for this night
                root.addView(HandViews.askCard(c, d, nav));
            } else if (app.openring.core.TodayCards.LIFE.equals(k)) {
                // life factors (issue #292): one tap chips for the day shown, right after Your day
                root.addView(LifeCard.today(c, d, nav));
            } else if (app.openring.core.TodayCards.DEVICE_NOTE.equals(k)) {
                root.addView(DeviceViews.deviceNote(c, d));
            } else if (app.openring.core.TodayCards.LEFT_OUT.equals(k)) {
                // a time left out because someone else wore the ring (issue #254); a day left out as a whole shows only this
                root.addView(left);
            } else if (app.openring.core.TodayCards.FINISH_WATCH.equals(k)) {
                root.addView(DeviceViews.finishWatch(c));
            } else if (app.openring.core.TodayCards.BADGES.equals(k)) {
                // the badges of the last 7 days (issue #265), only when there is one (no empty card)
                root.addView(BadgeViews.row(c, d, nav));
            } else if (app.openring.core.TodayCards.RING_METRICS.equals(k)) {
                if (!d.emptyAll()) ringMetrics(c, d, root);
            } else if (app.openring.core.TodayCards.LIVE.equals(k)) {
                root.addView(liveCard(c, nav, noRing));
            } else if (app.openring.core.TodayCards.WATCH_DAY.equals(k)) {
                root.addView(DeviceViews.watchDay(c, d));
            } else if (app.openring.core.TodayCards.PHONE_DAY.equals(k)) {
                root.addView(DeviceViews.phoneDay(c, d));
            } else if (app.openring.core.TodayCards.PERIOD.equals(k)) {
                // the period tracker near the bottom (issue #252): a tap opens Body, the buttons log the day shown
                root.addView(PeriodCard.today(c, d, nav));
            }
            // the tiles (owner's wish of 18 November): Today's own keys, so a tile keeps its place whatever its caption says
            if (root.getChildCount() == before + 1) todayTile(root.getChildAt(before), k, d);
            // the parts the short tour points at (issue #453)
            if (root.getChildCount() == before + 1) TourOverlay.mark(root.getChildAt(before), tourKey(k));
        }
        TextView foot = Ui.text(c, syncLine, 12, Ui.TEXT_3, Ui.REGULAR);
        foot.setGravity(Gravity.CENTER);
        foot.setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 16));
        root.addView(foot);
        return root;
    }

    /** The short tour's part for a card of Today (issue #453): the scores and the life factors, null for the others. */
    static String tourKey(String k) {
        return app.openring.core.TodayCards.SCORES.equals(k) ? app.openring.core.Tour.SCORES : app.openring.core.TodayCards.LIFE.equals(k) ? app.openring.core.Tour.LIFE : null;
    }

    /** Names a tile of Today by its {@code core/TodayCards} key, with a title where the card has no caption of its own. */
    static void todayTile(View card, String k, DayData d) {
        String key = app.openring.core.Layout.key(k);
        if (app.openring.core.TodayCards.SCORES.equals(k)) {
            // folded: the four scores as small dials in a row (owner's wish of 21 November); the line when there is none
            Tiles.name(card, key, "Scores", scoresLine(d));
            Tiles.dials(card, todayScores(d), new int[] {Ui.READY, Ui.SLEEP, Ui.ACTIVE, Ui.OXY}, SCORE_NAMES);
            if (Tiles.spec(card).dials != null) Tiles.summary(card, "");
        }
        else if (app.openring.core.TodayCards.DEVICE_NOTE.equals(k)) Tiles.name(card, key, "About these scores", null);
        else if (app.openring.core.TodayCards.FINISH_WATCH.equals(k)) Tiles.name(card, key, "Your watch", app.openring.core.Start.FINISH_TITLE);
        else if (app.openring.core.TodayCards.LIVE.equals(k)) Tiles.name(card, key, "Live heart rate", null);
        else Tiles.spec(card).key = key;
    }

    /** The folded Scores tile's line: "Readiness 94, sleep 89, activity 99, screen 87", the scores there are. */
    static String scoresLine(DayData d) {
        return app.openring.core.Layout.scoresLine(todayScores(d), SCORE_NAMES);
    }

    /** The names of Today's four scores, in the order of {@link #todayScores}. */
    static final String[] SCORE_NAMES = {"Readiness", "Sleep", "Activity", "Screen"};

    /** Today's four scores (readiness, sleep, activity, screen), NaN where one is missing. */
    static double[] todayScores(DayData d) {
        return new double[] {d.score("readiness"), d.score("sleep"), d.score("activity_score"), d.score("screen")};
    }

    /** The ring's four score dials, the battery in one folded line per device under them, and Find my ring as a small button. */
    static View ringScores(final Context c, DayData d, Nav nav, final boolean noRing) {
        LinearLayout rings = Ui.card(c);
        LinearLayout row = Ui.hbox(c);
        row.setGravity(Gravity.CENTER);
        row.addView(ringButton(c, d.score("readiness"), "Readiness", Ui.READY, nav, READINESS), Ui.weight(1));
        row.addView(ringButton(c, d.score("sleep"), "Sleep", Ui.SLEEP, nav, SLEEP), Ui.weight(1));
        row.addView(ringButton(c, d.score("activity_score"), "Activity", Ui.ACTIVE, nav, ACTIVITY), Ui.weight(1));
        double sc = d.score("screen");
        row.addView(ringButton(c, sc, "Screen", Ui.OXY, nav, SCREEN, Double.isNaN(sc) && !screenReady(c) ? "Tap to set up" : null), Ui.weight(1));
        rings.addView(row);
        // the battery of each device right under the scores (owner's wish of 15 November), one line each (17 November)
        View bat = BatteryViews.rows(c, d);
        if (bat != null) rings.addView(bat);
        // issue #74; a small text button, so the day's line stays on the first screen (owner's wish of 17 November)
        TextView find = Ui.textButton(c, noRing ? app.openring.core.KeyState.ADD_RING : "Find my ring", Ui.OXY);
        find.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (noRing) PhoneViews.addRing(c);
                else c.startActivity(new android.content.Intent(c, FinderActivity.class));
            }
        });
        if (bat == null) rings.addView(Ui.gap(c, 6));
        rings.addView(find, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return rings;
    }

    /**
     * Your day with a ring: the day card; a card that says what to do when the day has no data yet; nothing when the whole day is
     * left out (the Left out card says why).
     */
    static View ringDay(final Context c, DayData d, final Nav nav, boolean noRing) {
        if (d.emptyAll() && d.allLeftOut()) return null;
        if (d.emptyAll() && noRing) {
            // without a ring (issue #329): the phone's steps come with its readings, about every hour
            LinearLayout e = Ui.card(c);
            e.addView(Ui.h2(c, "No data for this day yet"));
            e.addView(Ui.gap(c, 6));
            e.addView(Ui.body(c, "Steps from this phone show on Activity after its first reading, screen time on Screen. "
                    + "Sleep and readiness need a ring or a watch."));
            e.addView(Ui.gap(c, 12));
            e.addView(PhoneViews.addRingButton(c, true), Ui.matchWrap());
            return e;
        }
        if (d.emptyAll()) {
            LinearLayout e = Ui.card(c);
            e.addView(Ui.h2(c, "No data for this day yet"));
            e.addView(Ui.gap(c, 6));
            e.addView(Ui.body(c, "Wear your ring and sync. Sleep appears after your first night, readiness after the morning sync, "
                    + "and baselines become personal after about two weeks. If you synced and still see nothing, the data check "
                    + "shows where it stops."));
            e.addView(Ui.gap(c, 12));
            TextView check = Ui.button(c, "Open data check", Ui.TEXT_2, false);
            check.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    c.startActivity(new android.content.Intent(c, LogActivity.class));
                }
            });
            e.addView(check, Ui.matchWrap());
            e.addView(Ui.gap(c, 12));
            TextView b = Ui.button(c, "Sync now", Ui.SLEEP, true);
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    nav.sync();
                }
            });
            e.addView(b, Ui.matchWrap());
            return e;
        }
        // the day's facts and a line that changes every day (owner's wish of 16 November); without a ring (issue #329) the
        // phone's steps, with the note that sleep and readiness need a ring or a watch
        return dayCard(c, d, !noRing, noRing ? "Sleep and readiness need a ring or a watch. Everything is worked out on this phone, nothing left the device."
                : null);
    }

    /** The ring's Key metrics and, when there is one, the symptom radar. */
    static void ringMetrics(Context c, DayData d, LinearLayout root) {
        LinearLayout stats = Ui.card(c);
        stats.addView(Ui.caption(c, "Key metrics"));
        JSONObject n = d.night;
        // the main device's night, else the other one's (issue #251); a watch night is Withings' own
        app.openring.core.withings.WatchDays.Night wn = d.merged == null ? null : d.merged.watchNight;
        stats.addView(Ui.statRow(c,
                wn != null ? Ui.stat(c, "Total sleep", Ui.hm(wn.asleepMin()), "", Ui.SLEEP, d.merged.main == app.openring.core.MainDevice.WATCH
                        ? "Time asleep last night, as your watch counted it" : "Last night from your watch, your ring has none")
                : Ui.stat(c, "Total sleep", n == null ? "--" : Ui.hm(Json.d(n, "asleep_min")), "", Ui.SLEEP,
                        d.handShown ? "Last night, entered by hand" : "Time asleep last night, naps not counted"),
                Ui.stat(c, "Resting HR", Ui.fmt(Json.d(n, "lowest_hr"), 0), "bpm", Ui.HEART, "Lowest heart rate while asleep")));
        stats.addView(Ui.statRow(c,
                Ui.stat(c, "HRV", Ui.fmt(Json.d(n, "avg_hrv"), 0), "ms", Ui.READY, "Average while asleep, higher is calmer"),
                // temp_dev is a difference from the usual skin temperature, not a body temperature (issue #32)
                Ui.stat(c, "Temp vs usual", signed(Json.d(d.day, "temp_dev")), "°C", Ui.TEMP, "Skin temperature compared with your usual")));
        stats.addView(Ui.statRow(c,
                stepsStat(c, d, Ui.ACTIVE, "Estimated from your movement"),
                Ui.stat(c, "Active burn", Ui.fmt(Json.d(d.day, "active_kcal"), 0), "kcal", Ui.ACTIVE, "Calories burned by moving")));
        String fill = stepsLine(d);
        if (fill != null) stats.addView(Ui.text(c, fill, 12, Ui.TEXT_3, Ui.REGULAR));
        root.addView(stats);

        JSONObject radar = d.day == null ? null : d.day.optJSONObject("radar");
        if (radar != null && radar.optBoolean("available")) {
            LinearLayout r = Ui.card(c);
            r.addView(Ui.caption(c, "Symptom radar"));
            r.addView(Ui.gap(c, 4));
            int dec = radar.optInt("decision");
            r.addView(Ui.text(c, radar.optString("status"), 18, dec == 0 ? Ui.GOOD : Ui.WARN, Ui.REGULAR));
            r.addView(Ui.body(c, dec == 0 ? "Your temperature, heart rate, HRV and breathing look like your normal."
                    : "Some of your body signals moved away from your normal. Take it easy and see Body for details."));
            root.addView(r);
        }
    }

    /** Live heart rate: Start, or Add a ring without one. */
    static View liveCard(final Context c, final Nav nav, final boolean noRing) {
        LinearLayout live = Ui.card(c);
        LinearLayout lr = Ui.hbox(c);
        LinearLayout lt = Ui.vbox(c);
        lt.addView(Ui.h2(c, "Live heart rate"));
        lt.addView(Ui.body(c, noRing ? "Needs a ring" : "Measure right now with your ring"));
        lr.addView(lt, Ui.weight(1));
        TextView lb = Ui.button(c, noRing ? app.openring.core.KeyState.ADD_RING : "Start", Ui.HEART, false);
        lb.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (noRing) PhoneViews.addRing(c);
                else nav.live(false);
            }
        });
        lr.addView(lb);
        live.addView(lr);
        return live;
    }

    /**
     * The Steps tile (issue #251): the main device's steps with the other one's in the time the main one was not worn. With
     * only the ring, its own estimate and {@code ringNote}, as before.
     */
    static View stepsStat(Context c, DayData d, int color, String ringNote) {
        app.openring.core.MainDevice.Day m = d.merged;
        String note = m == null ? null : app.openring.core.MainDevice.stepsNote(m);
        if (note == null) return Ui.stat(c, "Steps", Ui.fmt(m == null ? Json.d(d.day, "steps") : m.steps, 0), "est.", color, ringNote);
        return Ui.stat(c, "Steps", Ui.fmt(m.steps, 0), note.startsWith("Counted") ? "" : "est.", color, note);
    }

    /** The line under the steps when part of them came from the other device, else null (issue #251). */
    static String stepsLine(DayData d) {
        return d.merged == null ? null : app.openring.core.MainDevice.stepsLine(d.merged, d.zone, Locale.getDefault());
    }

    static View ringButton(Context c, double v, String label, int color, final Nav nav, final int tab) {
        return ringButton(c, v, label, color, nav, tab, null);
    }

    /** A small score ring that opens its tab; four share a row, so each takes the width it gets (at most 96 dp). */
    static View ringButton(Context c, double v, String label, int color, final Nav nav, final int tab, String note) {
        Charts.ScoreRing r = new Charts.ScoreRing(c, v, label, color, false);
        LinearLayout box = Ui.vbox(c);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.addView(r, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 84)));
        TextView verdict = Ui.text(c, note != null ? note : Double.isNaN(v) ? " " : Scores.verdict((int) v), 12, Ui.TEXT_2, Ui.REGULAR);
        verdict.setGravity(Gravity.CENTER);
        box.addView(verdict);
        box.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                nav.go(tab);
            }
        });
        return box;
    }

    static String headline(DayData d) {
        double r = d.score("readiness");
        if (!Double.isNaN(r)) {
            if (r >= Scores.OPTIMAL) return "You're well recovered. A good day to push a little.";
            if (r >= Scores.GOOD) return "You're in good shape. Keep a steady pace today.";
            return "Your body is asking for rest. Take it easy today.";
        }
        double s = d.score("sleep");
        if (!Double.isNaN(s)) return s >= Scores.OPTIMAL ? "You slept really well." : s >= Scores.GOOD ? "You slept reasonably well." : "Last night's sleep was short or restless.";
        return "Keep wearing your ring to build your picture.";
    }

    /** The tag of the day's line on Today, for the first screen check of the screen test. */
    static final String DAY_LINE_TAG = "day_line";

    /** Whether "Why this line" is open on Today's Your day card; kept while the screen is rebuilt (extra {@code day_line_why}). */
    static final boolean[] dayWhyOpen = {false};

    /**
     * Today's "Your day" card (owner's wish of 16 November, {@code core/DayLine}): the sentence with the day's facts, the line
     * of the day, the readiness sentence ({@code withDigest}) or {@code note}, and "Why this line" with each check of the tree.
     * A tap on the card opens or closes it.
     */
    static View dayCard(Context c, DayData d, boolean withDigest, String note) {
        app.openring.core.DayLine.Result r = dayLine(c, d);
        // out of date: nothing below pretends to know the day
        String more = r.decision.branch == app.openring.core.DayLine.STALE ? null
                : withDigest ? digest(d, true, r.decision.branch == app.openring.core.DayLine.DEBT) : note;
        final LinearLayout card = Ui.card(c);
        card.addView(Ui.caption(c, "Your day"));
        card.addView(Ui.gap(c, 6));
        card.addView(Ui.body(c, r.decision.evidence));
        card.addView(Ui.gap(c, 8));
        TextView line = Ui.text(c, r.line, 20, Ui.TEXT, Ui.LIGHT);
        // the screen test measures where the line ends on the first screen (MainActivity.firstScreen, demo mode only)
        line.setTag(DAY_LINE_TAG);
        card.addView(line);
        if (more != null && !more.isEmpty()) {
            card.addView(Ui.gap(c, 8));
            card.addView(Ui.text(c, more, 13, Ui.TEXT_2, Ui.REGULAR));
        }
        card.addView(Ui.gap(c, 6));
        List<String> why = new java.util.ArrayList<String>();
        why.add("Checked from the top, the first that fits picks the line:");
        why.addAll(r.why());
        why.add(Explain.DAY_LINE);
        final Fold how = Ui.howFold(c, dayWhyOpen, why, "Why this line");
        card.addView(how.view, Ui.matchWrap());
        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                how.toggle();
            }
        });
        return card;
    }

    /**
     * The facts of the day for {@link #dayCard}: the ring's stored day, else the watch's or the phone's days, with the sync age,
     * the screen, a badge of the day and the period phase. The line is noted in the display memory only for today.
     */
    static app.openring.core.DayLine.Result dayLine(Context c, DayData d) {
        app.openring.data.Prefs p = app.openring.data.Prefs.of(c);
        java.time.LocalDate today = java.time.LocalDate.now();
        boolean isToday = d.date.equals(today);
        app.openring.core.DayLine.Facts f;
        if (d.has.ring && (d.day != null || d.night != null)) {
            f = app.openring.data.DayLines.ring(d.date, isToday, d.day, d.night, d.history);
        } else if (d.deviceHistory != null) {
            f = app.openring.core.DayLine.fromDevice(d.deviceHistory, d.date, isToday);
        } else {
            f = new app.openring.core.DayLine.Facts();
            f.date = d.date;
            f.isToday = isToday;
            f.device = d.has.ring ? app.openring.core.DayLine.RING : d.has.watch ? app.openring.core.DayLine.WATCH : app.openring.core.DayLine.PHONE;
            if (d.merged != null) f.steps = d.merged.steps;
        }
        // the app's step goal (the watch's setting, 10,000 unless changed) and the clock for "today after 15:00"
        if (f.device == app.openring.core.DayLine.RING) f.stepGoal = p.watchGoal();
        if (isToday) {
            java.time.LocalTime now = java.time.ZonedDateTime.now(d.zone).toLocalTime();
            f.hourNow = now.getHour() + now.getMinute() / 60.0;
        }
        // the demo never counts as out of date; a ring or a watch without a sync yet says so
        if (!p.demo() && f.device != app.openring.core.DayLine.PHONE) {
            long t = f.device == app.openring.core.DayLine.WATCH ? p.watchLastOk() : p.lastSync();
            f.neverSynced = t == 0;
            f.sinceSyncH = t == 0 ? Double.NaN : Math.max(0, System.currentTimeMillis() / 1000.0 - t) / 3600.0;
        }
        if (d.screen != null) {
            f.bedScreenMin = d.screen.bedMin;
            f.nightScreenMin = d.screen.nightMin;
            if (d.screen.day != null) f.screenMin = d.screen.day.totalMin;
        }
        for (app.openring.core.analysis.Badges.Badge b : d.badges) {
            if (b.date.equals(d.date)) {
                f.badge = app.openring.core.analysis.Badges.NAMES[b.kind];
                break;
            }
        }
        if (d.periodShown && d.periods != null) f.periodPhase = d.periods.phase(d.date);
        String stored = p.dayLineSeen();
        app.openring.core.DayLine.Memory m = app.openring.core.DayLine.Memory.parse(stored);
        // a sync that brought new data gives a new line (owner, 8 December: the watch synced by hand)
        app.openring.core.DayLine.Result r = app.openring.core.DayLine.of(f, m, isToday, Locale.getDefault(),
                p.demo() ? null : app.openring.core.DayLine.stamp(f));
        if (isToday && !m.toString().equals(stored)) p.setDayLineSeen(m.toString());
        return r;
    }

    /**
     * The readiness sentence and the sleep debt under the day's line (no filler when {@code forLine}), without the sleep debt
     * when the line said it ({@code noDebt}).
     */
    static String digest(DayData d, boolean forLine, boolean noDebt) {
        StringBuilder sb = new StringBuilder();
        JSONObject rd = d.scoreObj("readiness");
        if (rd != null) {
            JSONArray cs = rd.optJSONArray("contributors");
            JSONObject worst = null, best = null;
            for (int i = 0; cs != null && i < cs.length(); i++) {
                JSONObject o = cs.optJSONObject(i);
                if (worst == null || o.optDouble("score") < worst.optDouble("score")) worst = o;
                if (best == null || o.optDouble("score") > best.optDouble("score")) best = o;
            }
            // the same ladder as the labels and colours on the Readiness page (issue #200)
            String line = best == null ? "" : Texts.contributorLine(best.optString("label"), worst.optString("label"),
                    worst.optDouble("score"), Locale.getDefault());
            sb.append(line.isEmpty() ? ". " : line + " ");
            if (rd.optBoolean("provisional")) sb.append("Your baselines are still forming, so scores will become more personal over the next two weeks. ");
        }
        JSONObject debt = d.day == null ? null : d.day.optJSONObject("sleep_debt");
        if (noDebt) {
            // the day's sentence above already gives the sleep debt
        } else if (debt != null && debt.optBoolean("valid")) {
            double m = debt.optDouble("debt_min", 0);
            if (m >= 180) sb.append("You carry about ").append(Ui.hm(m)).append(" of sleep debt. ");
        } else if (debt == null && HistoryViews.watch(d)) {
            // only the watch: its sleep debt by the ring's rule, the number of the Sleep tab (owner's report of 14 November)
            double[] w = d.deviceHistory.debt(d.date);
            if (w[1] > 0 && w[0] >= 180) sb.append("You carry about ").append(Ui.hm(w[0])).append(" of sleep debt. ");
        }
        // under the day's line the card has its own sentence, so no filler
        if (sb.length() == 0 && !forLine) sb.append("Synced and analysed on this phone. Nothing left the device.");
        return sb.toString().trim();
    }

    /**
     * The night as a list of moments: bedtime, falling asleep, every wake up of a minute or more (the
     * ones Wake ups counts, issue #70), lowest HR, waking. The rows come from {@link WakeUps#rows}; {@code extra} rows
     * (null for none) are sorted in by time ({@link app.openring.core.analysis.TimelineRow#merge}).
     */
    static LinearLayout timeline(Context c, JSONObject n, java.time.ZoneId z, List<double[]> leftOut,
            List<app.openring.core.analysis.TimelineRow> extra) {
        LinearLayout card = Ui.card(c);
        card.addView(Ui.caption(c, "Night timeline"));
        String note = n.has("stage_detail") ? WakeUps.levelNote(n.optInt("stage_detail")) : null;
        // sleep sounds (issue #380, phase 1c): their rows in yellow
        boolean sounds = app.openring.core.SoundMarks.anyYellow(extra);
        card.addView(Ui.text(c, "Every wake up of a minute or more, as counted in Wake ups." + (note == null ? "" : " " + note)
                + (sounds ? " " + app.openring.core.SoundMarks.TIMELINE_NOTE : ""), 11, Ui.TEXT_3, Ui.REGULAR));
        card.addView(Ui.gap(c, 6));
        int[] st = Json.stages(n);
        double s = Json.d(n, "start"), e = Json.d(n, "end");
        double ep = WakeUps.step(st, s, e);
        // the rows, with left out times next to the night (issue #254), in core so they are tested
        List<app.openring.core.analysis.TimelineRow> rows = app.openring.core.analysis.TimelineRow.merge(
                WakeUps.rows(st, s, e, Json.d(n, "lowest_hr_time"), Json.d(n, "lowest_hr"), leftOut, z, Locale.getDefault()), extra);
        for (app.openring.core.analysis.TimelineRow r : rows) {
            LinearLayout row = Ui.hbox(c);
            row.setPadding(0, Ui.dp(c, 3), 0, Ui.dp(c, 3));
            boolean sound = app.openring.core.analysis.TimelineRow.SOUND.equals(r.kind) || app.openring.core.analysis.TimelineRow.LISTEN.equals(r.kind);
            TextView t = Ui.text(c, r.clock, 14, sound ? Ui.TEMP : Ui.SLEEP, Ui.MEDIUM);
            row.addView(t, new LinearLayout.LayoutParams(Ui.dp(c, 58), -2));
            row.addView(Ui.text(c, r.text, 14, sound ? Ui.TEXT_2 : Ui.TEXT, Ui.REGULAR), Ui.weight(1));
            card.addView(row);
        }
        int brief = WakeUps.shortOnes(st, ep);
        if (brief > 0) {
            card.addView(Ui.gap(c, 4));
            card.addView(Ui.text(c, "Also " + brief + (brief == 1 ? " moment" : " moments")
                    + " awake under a minute, drawn on the chart but not counted as wake ups.", 11, Ui.TEXT_3, Ui.REGULAR));
        }
        return card;
    }

    /**
     * The card "Left out" on Today, Sleep and Activity (issue #254): each time left out on this day, how to bring it back
     * and what leaving out does. Null when nothing of the day is left out.
     */
    static View leftOutCard(Context c, DayData d) {
        List<double[]> l = d.leftOutToday();
        if (l.isEmpty()) return null;
        LinearLayout card = Ui.card(c);
        card.addView(Ui.caption(c, "Left out"));
        for (double[] r : l) {
            card.addView(Ui.gap(c, 4));
            card.addView(Ui.body(c, app.openring.core.analysis.LeftOut.card(r[0], r[1], d.zone)));
        }
        card.addView(Ui.gap(c, 6));
        card.addView(Ui.text(c, Explain.LEFT_OUT, 12, Ui.TEXT_3, Ui.REGULAR));
        return card;
    }

    /** The line under Wake ups; names the level's rule when it folds short wake ups (Calm). */
    static String wakeUpsLine(JSONObject n) {
        return "Awake " + WakeUps.rule(n.optInt("stage_detail", 0)) + ", each one is in the timeline";
    }

    /**
     * Clock time rounded to the nearest minute, as every row of the timeline shows it; every night time on the
     * Sleep page uses it, so the same moment shows the same minute everywhere (issue #138).
     */
    static String minute(double unix, java.time.ZoneId z) {
        return WakeUps.clock(unix, z);
    }

    /**
     * Time in bed as the Sleep page shows it: the minutes between the shown start and end times, so the window, Time in
     * bed and the stage rows agree (issues #111, #138). -1 when unknown.
     */
    static long shownInBed(JSONObject n) {
        double s = Json.d(n, "start"), e = Json.d(n, "end");
        return Double.isNaN(s) || Double.isNaN(e) ? -1 : WakeUps.shownMinutes(s, e);
    }

    /** "+0.3", "-0.2", "0.0" near zero (not "-0.0"), with the phone's decimal sign (issues #32, #163). */
    static String signed(double v) {
        return Texts.signed(v, Locale.getDefault());
    }

    // ======================================================================== SLEEP

    public static View sleep(Context c, DayData d, Nav nav) {
        // no ring and no watch (issue #329): one card instead of empty charts
        if (PhoneViews.needsDevice(c, d)) return DeviceViews.needDevice(c);
        // a night entered by hand: neither device has a night for this day (issue #427)
        if (d.handShown) return HandViews.sleep(c, d, nav);
        // the watch's night: the main device's, or the ring has none for this day (issue #251)
        if (d.merged != null && d.merged.watchNight != null) return watchSleep(c, d, nav, d.merged.watchNight);
        if (!d.has.ring && d.night == null) {
            // only a watch, no night from it (issue #373): what to do, no ring instructions
            LinearLayout root = Ui.vbox(c);
            root.addView(hero(c, Double.NaN, "Sleep", Ui.SLEEP, app.openring.core.Start.NO_WATCH_NIGHT));
            // slept without the watch: enter the night by hand (issue #427)
            View offer = HandViews.offerCard(c, d, nav);
            if (offer != null) root.addView(offer);
            // the watch's nights around this day and its statistics still show (owner's report of 13 November)
            if (!d.watchRecent.isEmpty()) root.addView(recentNights(c, d, d.watchRecent, nav));
            root.addView(SoundViews.card(c, d, nav));
            root.addView(infoCard(c, "About sleep", Explain.SLEEP_WATCH_ONLY));
            HistoryViews.sleep(c, root, d);
            if (HistoryViews.watch(d)) root.addView(furtherAnalysis(c, d));
            return root;
        }
        LinearLayout root = Ui.vbox(c);
        JSONObject n = d.night;
        // each night in the zone it was slept in (issue #22)
        java.time.ZoneId nz = d.zoneOf(n);
        // the time asleep first and big, time in bed in the line under it (issue #409); the same values as Details
        root.addView(n == null ? hero(c, d.score("sleep"), "Sleep", Ui.SLEEP, "No main sleep recorded for this day", d.watchVersion("sleep"))
                : hero(c, d.score("sleep"), "Sleep", Ui.SLEEP, app.openring.core.SleepHero.asleep(Json.d(n, "asleep_min"), Json.stages(n)),
                        app.openring.core.SleepHero.window(Json.d(n, "start"), Json.d(n, "end"), shownInBed(n), nz), d.watchVersion("sleep")));
        if (!d.recent.isEmpty()) root.addView(recentNights(c, d, nav));
        View left = leftOutCard(c, d);
        if (left != null) root.addView(left);
        if (n == null) {
            // slept without the ring and the watch: enter the night by hand (issue #427)
            View offer = HandViews.offerCard(c, d, nav);
            if (offer != null) root.addView(offer);
            root.addView(SoundViews.card(c, d, nav));
            root.addView(infoCard(c, "About sleep", Explain.SLEEP));
            LinearLayout how = Ui.card(c);
            how.addView(Ui.caption(c, "How to see your sleep"));
            how.addView(Ui.gap(c, 4));
            how.addView(Ui.body(c, "Wear the ring overnight (not on the charger) and sync in the morning. You will see your sleep depth "
                    + "through the night, sleep stages, heart rate, HRV, blood oxygen and breathing."));
            root.addView(how);
            addNaps(c, root, d);
            if (d.anyNight) root.addView(furtherAnalysis(c, d));
            return root;
        }
        // a night entered by hand for this day stays stored, the ring's is shown (issue #427)
        View replaced = HandViews.replacedCard(c, d, nav);
        if (replaced != null) root.addView(replaced);
        // what was logged for the day before this night (issue #292): "Before this night: Alcohol, Meditation."
        View life = LifeCard.night(c, d, nav);
        if (life != null) root.addView(life);

        LinearLayout hyp = Ui.card(c);
        hyp.addView(Ui.caption(c, "Sleep depth through the night"));
        hyp.addView(Ui.gap(c, 10));
        double clockAt = Json.d(n, "clock_change_at");
        // logged times of life factors that reach into the night (issue #435): bands, read by touch
        List<app.openring.core.LifeTimes.Band> nightLife = LifeCard.bands(d, Json.d(n, "start"), Json.d(n, "end"), nz);
        hyp.addView(TourOverlay.mark(new Charts.Hypnogram(c, Json.stages(n), Json.d(n, "start"), Json.d(n, "end")).clockChange(clockAt).zone(nz).life(nightLife), app.openring.core.Tour.CHART), Ui.sized(c, -1, 170));
        JSONArray mv = n.optJSONArray("motion_series");
        boolean moves = mv != null && mv.length() > 0;
        if (moves) {
            hyp.addView(Ui.gap(c, 6));
            hyp.addView(Ui.text(c, "Movement", 11, Ui.TEXT_3, Ui.MEDIUM));
            // readable by touch, the readout above its bars (code health of #380)
            hyp.addView(new Charts.Strip(c, Json.series(mv), Json.d(n, "start"), Json.d(n, "end"), Ui.ACTIVE).zone(nz), Ui.sized(c, -1, 48));
            hyp.addView(Ui.text(c, app.openring.core.NightStrip.MOVEMENT_NOTE, 11, Ui.TEXT_3, Ui.REGULAR));
        }
        // sleep sounds of the night on the same axis (issue #380, phase 1c), read by touch, each mark playable
        SoundViews.strip(c, d, hyp, Json.d(n, "start"), Json.d(n, "end"), nz, true);
        hyp.addView(Ui.gap(c, 4));
        hyp.addView(Ui.text(c, moves ? "Touch or slide along the charts to see the time, the stage and the movement."
                : "Touch or slide along the chart to see the time and stage.", 11, Ui.TEXT_3, Ui.REGULAR));
        hyp.addView(Ui.gap(c, 8));
        hyp.addView(Ui.text(c, Explain.STAGES, 12, Ui.TEXT_2, Ui.REGULAR));
        hyp.addView(Ui.gap(c, 10));
        // REM, light and deep as shares of time asleep (adding up to 100), awake of time in bed (issue #32)
        double deepMin = Json.d(n, "deep_min"), lightMin = Json.d(n, "light_min"), remMin = Json.d(n, "rem_min"), awakeMin = Json.d(n, "awake_min");
        double inBedMin = Json.d(n, "in_bed_min");
        int[] share = StageShare.sleepShares(deepMin, lightMin, remMin);
        // time in bed without stage data, so the rows add up to time in bed and a low efficiency is explained (issue #107)
        double[] none = StageShare.noData(Json.stages(n), inBedMin);
        // the minutes shown, rounded together so they add up to Total sleep and Time in bed (issue #111)
        double[] shown = StageShare.shownMinutes(deepMin, lightMin, remMin, awakeMin, none[0], Json.d(n, "asleep_min"), inBedMin,
                shownInBed(n));
        // the row only when the night really has time without stage data (review of #201)
        String noneNote = none[0] > 0 ? StageShare.noDataNote(shown[4], StageShare.shownBefore(none[0], none[1], shown[4]),
                Json.d(n, "asleep_min") > 0) : null;
        hyp.addView(stageRowPct(c, "Awake", shown[3], StageShare.share(awakeMin, inBedMin), Ui.STAGE_AWAKE));
        hyp.addView(stageRowPct(c, "REM", shown[2], share == null ? Double.NaN : share[2], Ui.STAGE_REM));
        hyp.addView(stageRowPct(c, "Light", shown[1], share == null ? Double.NaN : share[1], Ui.STAGE_LIGHT));
        hyp.addView(stageRowPct(c, "Deep", shown[0], share == null ? Double.NaN : share[0], Ui.STAGE_DEEP));
        if (noneNote != null) hyp.addView(stageRowPct(c, "No data", shown[4], StageShare.share(none[0], inBedMin), Ui.TEXT_3));
        hyp.addView(Ui.gap(c, 2));
        hyp.addView(Ui.text(c, "REM, light and deep are shares of your time asleep, so they add up to 100%. "
                + (noneNote == null ? "Awake is a share of your time in bed." : "Awake and No data are shares of your time in bed."),
                11, Ui.TEXT_3, Ui.REGULAR));
        if (noneNote != null) hyp.addView(Ui.text(c, noneNote, 11, Ui.TEXT_3, Ui.REGULAR));
        String src = n.optString("source");
        hyp.addView(Ui.gap(c, 6));
        hyp.addView(Ui.text(c, "ring".equals(src) ? "Stages from your ring's own analysis"
                : "signals".equals(src) ? "Stages estimated on this phone from heart rate, HRV and movement"
                : "Only sleep and wake could be told apart this night", 11, Ui.TEXT_3, Ui.REGULAR));
        if (n.has("stage_detail")) {
            String level = app.openring.core.analysis.StageFilter.NAMES[app.openring.core.analysis.StageFilter.clampLevel(n.optInt("stage_detail"))];
            hyp.addView(Ui.text(c, "Stage detail: " + level + " (Settings, Sleep stage detail)", 11, Ui.TEXT_3, Ui.REGULAR));
        }
        double phone = Json.d(n, "phone_min");
        if (phone >= 1) {
            hyp.addView(Ui.gap(c, 4));
            hyp.addView(Ui.text(c, "Phone in use for " + Ui.fmt(phone, 0) + " min during this night, shown as awake (Settings, Screen time).",
                    12, Ui.OXY, Ui.REGULAR));
        }
        int clockMin = n.optInt("clock_change_min", 0);
        if (!Double.isNaN(clockAt) && clockMin != 0) {
            // daylight saving during the night (issue #22); the clock times were stored in the zone of the analysis
            hyp.addView(Ui.gap(c, 4));
            hyp.addView(Ui.text(c, app.openring.core.analysis.ClockChange.text(clockMin, n.optString("clock_change_from", ""),
                    n.optString("clock_change_to", "")), 12, Ui.ACTIVE, Ui.REGULAR));
        }
        String travel = d.travelLine();
        if (travel != null) {
            // a trip: this night is in another zone than the night before (issue #22)
            hyp.addView(Ui.gap(c, 4));
            hyp.addView(Ui.text(c, travel, 12, Ui.ACTIVE, Ui.REGULAR));
        }
        root.addView(hyp);

        LinearLayout tl = timeline(c, n, nz, d.leftOut, SoundViews.timelineRows(d, nz));
        SoundViews.timelineNote(c, tl, d);
        root.addView(tl);
        // sleep sounds of this night (issue #380): the night's marks with their clips, Listen tonight
        root.addView(SoundViews.card(c, d, nav));
        root.addView(contributors(c, d.scoreObj("sleep"), Ui.SLEEP, "Contributors", null, n));
        root.addView(infoCard(c, "About the sleep score", Explain.SLEEP));

        LinearLayout stats = Ui.card(c);
        stats.addView(Ui.caption(c, "Details"));
        // a short line under every number (issue #47); ranges as in Explain
        // Total sleep first, next to Time in bed (issue #409); the other tiles keep their order, two per row
        stats.addView(Ui.statRow(c, Ui.stat(c, "Total sleep", Ui.hm(Json.d(n, "asleep_min")), "", Ui.SLEEP, TOTAL_SLEEP_NOTE),
                Ui.stat(c, "Time in bed", Ui.hm(shownInBed(n) < 0 ? Double.NaN : shownInBed(n)), "", 0, "From start to end of the sleep window")));
        stats.addView(Ui.statRow(c, Ui.stat(c, "Efficiency", Ui.fmt(nightEfficiency(n), 0), "%", 0, "Share of time in bed asleep, 85% or more is good"),
                Ui.stat(c, "Latency", Ui.fmt(Json.d(n, "latency_min"), 0), "min", 0, "Time to fall asleep, 10 to 20 min is ideal")));
        stats.addView(Ui.statRow(c, Ui.stat(c, "Wake ups", String.valueOf(n.optInt("awakenings")), "", 0, wakeUpsLine(n)),
                Ui.stat(c, "Lowest HR", Ui.fmt(Json.d(n, "lowest_hr"), 0), "bpm", 0, "Lowest heart rate while asleep")));
        stats.addView(Ui.statRow(c, Ui.stat(c, "Average HRV", Ui.fmt(Json.d(n, "avg_hrv"), 0), "ms", 0, "Average while asleep, higher is calmer"),
                Ui.stat(c, "Breathing", Ui.fmt(Json.d(n, "breath"), 1), "/min", 0, "Breaths per minute while asleep")));
        stats.addView(Ui.statRow(c, Ui.stat(c, "Blood oxygen", Ui.fmt(Json.d(n, "spo2"), 0), "%", 0, "Average while asleep"),
                Ui.stat(c, "Cycles", String.valueOf(n.optInt("cycles")), "", 0, "Rounds of light, deep and REM, about 90 min each")));
        // the last tile keeps half the width, as every other tile
        stats.addView(Ui.statRow(c, Ui.stat(c, "Skin temp", Ui.fmt(Json.d(n, "temp"), 2), "°C", 0, "Steady level at night, lower than body temperature"),
                new View(c)));
        root.addView(stats);

        double s = Json.d(n, "start"), e = Json.d(n, "end");
        root.addView(chartCard(c, "Heart rate", new Charts.LineChart(c, Json.series(n.optJSONArray("hr_series")), s, e, Ui.HEART).markMin().unit(" bpm").zone(nz).nearestMinute()
                        .life(nightLife),
                "Lowest " + Ui.fmt(Json.d(n, "lowest_hr"), 0) + " bpm at " + (Double.isNaN(Json.d(n, "lowest_hr_time")) ? "--" : minute(Json.d(n, "lowest_hr_time"), nz)
                        + app.openring.core.analysis.ClockChange.repeatNote(nz, WakeUps.roundMin(Json.d(n, "lowest_hr_time"))))));
        root.addView(chartCard(c, "Heart rate variability", new Charts.LineChart(c, Json.series(n.optJSONArray("hrv_series")), s, e, Ui.READY).unit(" ms").zone(nz).nearestMinute()
                        .life(nightLife),
                "Average " + Ui.fmt(Json.d(n, "avg_hrv"), 0) + " ms, highest " + Ui.fmt(Json.d(n, "max_hrv"), 0) + " ms"));
        JSONArray sp = n.optJSONArray("spo2_series");
        if (sp != null && sp.length() > 0) {
            root.addView(chartCard(c, "Blood oxygen", new Charts.LineChart(c, Json.series(sp), s, e, Ui.OXY).range(85, 100).unit("%").zone(nz).nearestMinute()
                            .life(nightLife),
                    "Average " + Ui.fmt(Json.d(n, "spo2"), 1) + "%"));
        }

        JSONObject debt = d.day == null ? null : d.day.optJSONObject("sleep_debt");
        if (debt != null) {
            LinearLayout dc = Ui.card(c);
            dc.addView(Ui.caption(c, "Sleep debt"));
            dc.addView(Ui.gap(c, 4));
            double m = debt.optDouble("debt_min", 0);
            boolean valid = debt.optBoolean("valid");
            dc.addView(Ui.text(c, !valid ? "Building" : m < 180 ? "None" : m < 360 ? "Low" : m < 540 ? "Moderate" : "High", 20, Ui.TEXT, Ui.LIGHT));
            dc.addView(Ui.body(c, (valid ? Ui.hm(m) + " over the last two weeks. " : "Needs five nights of data. ")
                    + "Your sleep need is " + Ui.fmt(debt.optDouble("need_h", 8), 1) + " h."));
            root.addView(dc);
        }

        LinearLayout week = Ui.card(c);
        week.addView(Ui.caption(c, "Total sleep, last 7 days"));
        week.addView(Ui.gap(c, 8));
        double[] asleep = d.chartSeries("asleep_min", 7);
        for (int i = 0; i < asleep.length; i++) asleep[i] /= 60.0;
        // touch reads each day, so the newer days next to a picked one read too (code review of #455)
        week.addView(new Charts.BarChart(c, asleep, d.weekdayLabels(7), Ui.SLEEP).valueFormat("%.1f h").target(8).highlight(d.pickedIndex(7))
                .tips(HistoryViews.tips(d, asleep, new HistoryViews.Fmt() {
                    @Override
                    public String of(double v) {
                        return Ui.hm(v * 60) + " asleep";
                    }
                })), Ui.sized(c, -1, 130));
        root.addView(week);
        addNaps(c, root, d);
        root.addView(furtherAnalysis(c, d));
        return root;
    }

    /**
     * The Sleep tab with Withings' own night from the watch (issue #251): its times, its stages by touch and their minutes.
     * No sleep score (the score is the ring's analysis); the line says why and, when the ring also has a night, where it is.
     */
    static View watchSleep(Context c, DayData d, Nav nav, app.openring.core.withings.WatchDays.Night wn) {
        LinearLayout root = Ui.vbox(c);
        java.time.ZoneId nz = d.zone;
        // without a ring the score from the watch's night (issue #379); with a ring its version as a line
        boolean scored = d.fromDevice("sleep");
        // the time asleep first and big, time in bed in the line under it (issue #409); the same values as Details
        root.addView(hero(c, scored ? d.score("sleep") : Double.NaN, "Sleep", Ui.SLEEP, app.openring.core.SleepHero.asleep(wn.asleepMin(), wn.stages),
                app.openring.core.SleepHero.window(wn.start, wn.end, wn.inBedMin(), nz), scored ? app.openring.core.DeviceScores.FROM_WATCH : d.watchVersion("sleep")));
        // without a ring the watch's own nights (owner's report of 13 November); with a ring the ring's, as before
        boolean watchOnly = HistoryViews.watch(d);
        if (watchOnly) {
            if (!d.watchRecent.isEmpty()) root.addView(recentNights(c, d, d.watchRecent, nav));
        } else if (!d.recent.isEmpty()) root.addView(recentNights(c, d, nav));
        View left = leftOutCard(c, d);
        if (left != null) root.addView(left);
        // a night entered by hand for this day stays stored, the watch's is shown (issue #427)
        View replaced = HandViews.replacedCard(c, d, nav);
        if (replaced != null) root.addView(replaced);
        View life = LifeCard.night(c, d, nav);
        if (life != null) root.addView(life);
        LinearLayout hyp = Ui.card(c);
        hyp.addView(Ui.caption(c, "Sleep depth through the night"));
        hyp.addView(Ui.gap(c, 10));
        // the watch's heart rate of the night under the stages, on the same time axis (the owner's wish of 11 November)
        app.openring.core.withings.WatchDays.NightHeart hr = d.merged.watchNightHeart;
        boolean withHr = hr != null && !hr.points.isEmpty();
        // a watch that does not tell REM from light sleep shows them as one stage (owner's report of 13 November)
        boolean lightRem = !d.watchRem.tells(wn);
        hyp.addView(TourOverlay.mark(new Charts.Hypnogram(c, wn.stages, wn.start, wn.end), app.openring.core.Tour.CHART).zone(nz).heart(withHr ? hr.points : null).lightRem(lightRem)
                        .life(LifeCard.bands(d, wn.start, wn.end, nz)),
                Ui.sized(c, -1, withHr ? 250 : 170));
        // sleep sounds of the night on the same axis (issue #380, phase 1c); the night timeline below only without a ring
        app.openring.core.DeviceHistory.NightRow row = watchOnly ? d.deviceHistory.night(d.date) : null;
        SoundViews.strip(c, d, hyp, wn.start, wn.end, nz, row != null);
        hyp.addView(Ui.gap(c, 4));
        hyp.addView(Ui.text(c, withHr ? "Touch or slide along the chart to see the time, the stage and the nearest heart rate."
                : "Touch or slide along the chart to see the time and stage.", 11, Ui.TEXT_3, Ui.REGULAR));
        if (withHr) {
            hyp.addView(Ui.statRow(c, Ui.stat(c, "Lowest HR", String.valueOf(hr.lowest), "bpm", Ui.HEART, "At " + minute(hr.lowestAt, nz) + ", the watch's lowest reading"),
                    Ui.stat(c, "Average HR", Ui.fmt(hr.average, 0), "bpm", Ui.HEART, "Of its " + hr.points.size() + " readings this night")));
            hyp.addView(Ui.text(c, Explain.WATCH_NIGHT_HEART, 11, Ui.TEXT_3, Ui.REGULAR));
        }
        hyp.addView(Ui.gap(c, 8));
        // awake and no record are shares of the whole night, the stages of the time asleep, as on the ring's night
        double inBed = wn.inBedMin();
        int[] share = StageShare.sleepShares(wn.deepMin, wn.lightMin, wn.remMin);
        hyp.addView(stageRowPct(c, "Awake", wn.awakeMin, StageShare.share(wn.awakeMin, inBed), Ui.STAGE_AWAKE));
        if (lightRem) {
            // one row: light and REM together, its share the two shares added (so the rows still add up to 100%)
            hyp.addView(stageRowPct(c, "Light and REM", wn.lightMin + wn.remMin, share == null ? Double.NaN : share[1] + share[2], Ui.STAGE_LIGHT));
        } else {
            hyp.addView(stageRowPct(c, "REM", wn.remMin, share == null ? Double.NaN : share[2], Ui.STAGE_REM));
            hyp.addView(stageRowPct(c, "Light", wn.lightMin, share == null ? Double.NaN : share[1], Ui.STAGE_LIGHT));
        }
        hyp.addView(stageRowPct(c, "Deep", wn.deepMin, share == null ? Double.NaN : share[0], Ui.STAGE_DEEP));
        if (wn.otherMin > 0) hyp.addView(stageRowPct(c, "No data", wn.otherMin, StageShare.share(wn.otherMin, inBed), Ui.TEXT_3));
        hyp.addView(Ui.gap(c, 2));
        hyp.addView(Ui.text(c, (lightRem ? "Light and REM, and deep are shares of your time asleep, so they add up to 100%. "
                : "REM, light and deep are shares of your time asleep, so they add up to 100%. ")
                + (wn.otherMin > 0 ? "Awake and No data are shares of the whole night. " + Explain.WATCH_NO_RECORD : "Awake is a share of the whole night."),
                11, Ui.TEXT_3, Ui.REGULAR));
        if (lightRem) hyp.addView(Ui.text(c, Explain.LIGHT_REM, 11, Ui.TEXT_3, Ui.REGULAR));
        hyp.addView(Ui.gap(c, 6));
        String from = app.openring.core.MainDevice.nightLine(d.merged);
        if (from != null) hyp.addView(Ui.text(c, from, 12, Ui.OXY, Ui.REGULAR));
        hyp.addView(Ui.text(c, scored ? Explain.WATCH_NIGHT_SCORE : Explain.MAIN_WATCH_NIGHT, 11, Ui.TEXT_3, Ui.REGULAR));
        String too = app.openring.core.MainDevice.ringTooLine(d.merged, d.score("sleep"));
        if (too != null) {
            hyp.addView(Ui.gap(c, 4));
            hyp.addView(Ui.text(c, too, 12, Ui.TEXT_2, Ui.REGULAR));
        }
        root.addView(hyp);
        // the night's timeline from the watch's stages, as the ring's (each wake up of a minute or more)
        if (row != null) {
            LinearLayout tl = timeline(c, app.openring.data.WatchHistory.nightJson(row), nz, new ArrayList<double[]>(), SoundViews.timelineRows(d, nz));
            SoundViews.timelineNote(c, tl, d);
            root.addView(tl);
        }
        root.addView(SoundViews.card(c, d, nav));
        if (scored) {
            DeviceViews.deviceParts(c, root, d, "sleep", Ui.SLEEP);
            root.addView(infoCard(c, "About the sleep score", Explain.SLEEP_DEVICE));
        }
        // details, sleep debt, the 7 and 30 day charts and what needs a ring, without a ring only
        HistoryViews.sleep(c, root, d);
        addNaps(c, root, d);
        if (d.anyNight || watchOnly) root.addView(furtherAnalysis(c, d));
        return root;
    }

    // ---- recent nights: tap one to open it ----
    static View recentNights(Context c, DayData d, final Nav nav) {
        return recentNights(c, d, d.recent, nav);
    }

    /** The strip of {@code nights} (the ring's, or the watch's without a ring), the shown day's night selected. */
    static View recentNights(Context c, DayData d, List<JSONObject> nights, final Nav nav) {
        LinearLayout card = Ui.card(c);
        card.addView(Ui.caption(c, "Recent nights"));
        card.addView(Ui.gap(c, 2));
        card.addView(Ui.text(c, "Tap a night to open it. Height is time asleep.", 11, Ui.TEXT_3, Ui.REGULAR));
        card.addView(Ui.gap(c, 8));
        double max = 8 * 60;
        for (JSONObject o : nights) max = Math.max(max, Json.d(o, "asleep_min") + Math.max(0, Json.d(o, "awake_min")));
        final android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(c);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout row = Ui.hbox(c);
        int selIndex = -1, upTo = 0;
        String sel = d.date.toString();
        for (int i = 0; i < nights.size(); i++) {
            JSONObject o = nights.get(i);
            final String day = o.optString("day");
            boolean selected = day.equals(sel);
            if (selected) selIndex = i;
            if (day.compareTo(sel) <= 0) upTo = i;
            LinearLayout col = Ui.vbox(c);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            JSONObject sc = o.optJSONObject("score");
            String score = sc != null && sc.has("value") ? String.valueOf(sc.optInt("value")) : "--";
            col.addView(Ui.text(c, score, 12, selected ? Ui.TEXT : Ui.TEXT_2, Ui.MEDIUM));
            // a night by hand has no stages: its time asleep as one block (issue #427)
            boolean hand = app.openring.data.HandNights.isHand(o);
            Charts.NightBar bar = new Charts.NightBar(c, hand ? 0 : Json.d(o, "deep_min"), hand ? Json.d(o, "asleep_min") : Json.d(o, "light_min"),
                    hand ? 0 : Json.d(o, "rem_min"), Json.d(o, "awake_min"), max, selected);
            if (hand) {
                // one neutral block, never a stage colour, and said as by hand
                bar.byHand();
                col.setContentDescription(app.openring.core.HandNight.STRIP + ", " + Ui.hm(Json.d(o, "asleep_min")) + " asleep");
            }
            col.addView(bar,
                    new LinearLayout.LayoutParams(Ui.dp(c, 40), Ui.dp(c, 84)));
            java.time.LocalDate ld = java.time.LocalDate.parse(day);
            col.addView(Ui.text(c, ld.getDayOfWeek().getDisplayName(java.time.format.TextStyle.SHORT, Locale.getDefault()), 11,
                    selected ? Ui.SLEEP : Ui.TEXT_3, Ui.MEDIUM));
            col.addView(Ui.text(c, ld.getDayOfMonth() + "." + ld.getMonthValue() + ".", 10, Ui.TEXT_3, Ui.REGULAR));
            col.setClickable(true);
            col.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    nav.showDay(java.time.LocalDate.parse(day));
                }
            });
            row.addView(col, new LinearLayout.LayoutParams(Ui.dp(c, 44), -2));
        }
        hs.addView(row);
        card.addView(hs);
        // keep the selected night in view (newest at the right); a day without one shows the newest night up to
        // it, as the strip also holds the nights after an older date (issue #98)
        final int target = selIndex < 0 ? upTo : selIndex;
        hs.post(new Runnable() {
            @Override
            public void run() {
                int x = Ui.dp(hs.getContext(), 44) * target - hs.getWidth() / 2 + Ui.dp(hs.getContext(), 22);
                hs.scrollTo(Math.max(0, x), 0);
            }
        });
        return card;
    }

    // ---- further analysis: averages over a period, folded away by default ----
    static boolean analysisOpen;
    static int analysisPeriod = 1; // 0 week, 1 30 days, 2 year, 3 all time

    /** Further analysis' tile key on Sleep (its fold is the tile's, owner's wish of 18 November). */
    static final String ANALYSIS_KEY = "further analysis";

    /**
     * Further analysis: averages over a period, folded by default. Its header is the tile's (ui/Tiles), so it folds, moves and
     * stays open or folded as every other tile; it calculates only while open.
     */
    static View furtherAnalysis(final Context c, final DayData d) {
        final LinearLayout card = Ui.card(c);
        final LinearLayout body = Ui.vbox(c);
        card.addView(body);
        analysisOpen = Tiles.open(c, SLEEP, ANALYSIS_KEY, false);
        Tiles.Spec s = Tiles.spec(card);
        s.key = ANALYSIS_KEY;
        s.title = "Further analysis";
        s.summary = "Your average night and typical values over the last week, 30 days, year or all time";
        s.standardOpen = false;
        s.listener = new Tiles.Listener() {
            @Override
            public void folded(boolean open) {
                analysisOpen = open;
                fillAnalysis(c, d, body);
            }
        };
        fillAnalysis(c, d, body, true);
        // calendar months over the whole history are Trends' (issue #374); the chips here stay rolling windows
        card.addView(TrendsCard.link(c, d));
        return card;
    }

    /**
     * Height in pixels of the last analysis result shown, per screen layout. A freshly built card
     * (another day, a sync) reserves it while it calculates, so the page keeps its length and the kept
     * scroll position still fits (issues #6 and #93). A height from before turning the phone or
     * changing the font size is not used (issue #127).
     */
    static final app.openring.core.KeptHeight lastResultHeight = new app.openring.core.KeptHeight();

    /** The screen layout of {@code c}, the key for {@link #lastResultHeight}. */
    static String layoutKey(Context c) {
        android.content.res.Configuration cfg = c.getResources().getConfiguration();
        return app.openring.core.KeptHeight.layout(cfg.screenWidthDp, cfg.fontScale, cfg.densityDpi);
    }
    /** Tag of the analysis result area until its first result is shown. */
    private static final Object CALCULATING = new Object();

    static void fillAnalysis(final Context c, final DayData d, final LinearLayout body) {
        fillAnalysis(c, d, body, false);
    }

    /**
     * {@code reserve}: the card is rebuilt with the page (another day, a sync), so keep the height of
     * the last result while calculating; the page then keeps its length and its scroll position. Not
     * when the person opens the card with its header, where nothing below would move.
     */
    static void fillAnalysis(final Context c, final DayData d, final LinearLayout body, boolean reserve) {
        body.removeAllViews();
        if (!analysisOpen) return;
        body.addView(Ui.gap(c, 12));
        LinearLayout chips = Ui.hbox(c);
        // "30 days", not "Month": Trends' months are calendar months (issue #374), one word never means two things
        final String[] names = {"Week", "30 days", "Year", "All time"};
        final TextView[] chip = new TextView[names.length];
        final LinearLayout result = Ui.vbox(c);
        for (int i = 0; i < names.length; i++) {
            final int k = i;
            chip[i] = Ui.button(c, names[i], i == analysisPeriod ? Ui.SLEEP : Ui.TEXT_3, false);
            chip[i].setTextSize(13);
            int ph = Ui.dp(c, 6), pv = Ui.dp(c, 7);
            chip[i].setPadding(ph, pv, ph, pv);
            chip[i].setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (k == analysisPeriod) return;
                    analysisPeriod = k;
                    // only the result changes (issue #93): the chips stay, the old result stays faded
                    // in place until the new one is ready, so the page never gets shorter and the
                    // screen does not jump
                    for (int j = 0; j < chip.length; j++) Ui.outline(c, chip[j], j == k ? Ui.SLEEP : Ui.TEXT_3);
                    result.setAlpha(0.4f);
                    // the faded old chart must not answer touch: its values belong to the old period
                    setTouchable(result, false);
                    loadAnalysis(c, d, result);
                }
            });
            LinearLayout.LayoutParams lp = Ui.weight(1);
            lp.setMargins(Ui.dp(c, 2), 0, Ui.dp(c, 2), 0);
            chips.addView(chip[i], lp);
        }
        body.addView(chips);
        result.addView(Ui.gap(c, 10));
        result.addView(Ui.text(c, "Calculating", 13, Ui.TEXT_3, Ui.REGULAR));
        if (reserve) result.setMinimumHeight(lastResultHeight.get(layoutKey(c)));
        result.setTag(CALCULATING);
        result.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int left, int top, int right, int bottom,
                                       int oldLeft, int oldTop, int oldRight, int oldBottom) {
                // remember real results only, not the "Calculating" line or the space kept for it
                if (v.getTag() == null) lastResultHeight.remember(layoutKey(v.getContext()), bottom - top);
            }
        });
        body.addView(result);
        loadAnalysis(c, d, result);
    }

    /** Enables or disables a view and everything inside it (charts ignore touch while disabled). */
    static void setTouchable(View v, boolean on) {
        v.setEnabled(on);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) setTouchable(g.getChildAt(i), on);
        }
    }

    /**
     * The averages are worked out one load at a time (issue #196): a year or all time reads every night of it, and
     * stepping through days used to start one more load each step, all at once.
     */
    private static final java.util.concurrent.Executor ANALYSIS_LOADS = java.util.concurrent.Executors.newSingleThreadExecutor();
    /** Counts the loads asked for; only the newest one is worked out and shown, older ones still waiting are skipped. */
    private static final java.util.concurrent.atomic.AtomicInteger analysisLoad = new java.util.concurrent.atomic.AtomicInteger();

    /** Loads the averages for the selected period in the background and shows them in {@code result}. */
    static void loadAnalysis(final Context c, final DayData d, final LinearLayout result) {
        // the period ends on the shown day, as on dev: these are averages, and a display window never changes a number (review of #455)
        final java.time.LocalDate to = d.date;
        final java.time.LocalDate from = analysisPeriod == 0 ? to.minusDays(6) : analysisPeriod == 1 ? to.minusDays(29)
                : analysisPeriod == 2 ? to.minusDays(364) : java.time.LocalDate.of(2000, 1, 1);
        final int period = analysisPeriod;
        final int load = analysisLoad.incrementAndGet();
        // without a ring the watch's nights (owner's report of 13 November), worked out from its rows
        final boolean watch = HistoryViews.watch(d);
        final app.openring.core.withings.WatchDays.Rem rem = d.watchRem;
        final java.time.LocalDate shown = d.date;
        final java.time.ZoneId shownZone = d.zone;
        final int age = Prefs.of(c).age();
        new android.os.AsyncTask<Void, Void, app.openring.data.SleepHistory>() {
            @Override
            protected app.openring.data.SleepHistory doInBackground(Void... v) {
                // a newer load was asked for while this one waited (another day, tab or period): its card is gone
                if (load != analysisLoad.get()) return null;
                if (watch) {
                    // each night in its day's zone, as its dial and the charts (code review of #389), the shown day in the dial's
                    app.openring.data.Db db = app.openring.data.Db.get(c);
                    final app.openring.core.DeviceHistory.DayZones noted = app.openring.data.WatchHistory.dayZones(db, java.time.ZoneId.systemDefault());
                    app.openring.core.DeviceHistory.DayZones zones = new app.openring.core.DeviceHistory.DayZones() {
                        @Override
                        public java.time.ZoneId of(java.time.LocalDate day) {
                            return day.equals(shown) ? shownZone : noted.of(day);
                        }
                    };
                    return app.openring.data.WatchHistory.load(db, from.toString(), to.toString(), zones, java.time.ZoneId.systemDefault(), age, rem);
                }
                return app.openring.data.SleepHistory.load(app.openring.data.Db.get(c), from.toString(), to.toString(),
                        java.time.ZoneId.systemDefault());
            }

            @Override
            protected void onPostExecute(app.openring.data.SleepHistory h) {
                // a later tap wins; its own result replaces this one
                if (h == null || load != analysisLoad.get() || period != analysisPeriod || !analysisOpen) return;
                // a screen gone with a turn of the phone shows nothing; the new one loads its own
                if (c instanceof android.app.Activity && ((android.app.Activity) c).isDestroyed()) return;
                // the old views go and the new ones come in the same step, before the next layout
                showAnalysis(c, h, result, period, watch, watch && h.lightRem);
                result.setAlpha(1f);
                setTouchable(result, true);
                result.setMinimumHeight(0);
                result.setTag(null);
            }
        }.executeOnExecutor(ANALYSIS_LOADS);
    }

    static String clockOf(double min) {
        if (Double.isNaN(min)) return "--";
        int m = (int) Math.round(min) % 1440;
        return String.format(Locale.getDefault(), "%02d:%02d", m / 60, m % 60);
    }

    static void showAnalysis(Context c, app.openring.data.SleepHistory h, LinearLayout out, int period) {
        showAnalysis(c, h, out, period, false, false);
    }

    /**
     * As above; {@code watch}: the watch's nights without a ring, so no HRV row and a line that says where they come from;
     * {@code lightRem}: a watch that does not tell REM from light sleep, so "Light and REM" is one stage (only watch nights here).
     */
    static void showAnalysis(Context c, app.openring.data.SleepHistory h, LinearLayout out, int period, boolean watch, boolean lightRem) {
        out.removeAllViews();
        out.addView(Ui.gap(c, 10));
        if (h.nights == 0) {
            out.addView(Ui.body(c, "No nights in this period yet."));
            return;
        }
        String span = h.nights == 1 ? "1 night" : h.nights + " nights";
        if (h.firstDay != null && !h.firstDay.equals(h.lastDay)) span += ", " + h.firstDay + " to " + h.lastDay;
        out.addView(Ui.caption(c, "Average night"));
        out.addView(Ui.text(c, span, 12, Ui.TEXT_3, Ui.REGULAR));
        out.addView(Ui.gap(c, 6));
        out.addView(new Charts.Pattern(c, h.pattern).lightRem(lightRem), Ui.sized(c, -1, 210));
        out.addView(Ui.gap(c, 6));
        out.addView(Ui.text(c, "For each time of night, the share of nights spent in each stage. The outline shows how often you "
                + "are in bed at that time, so its rise and fall show your usual bedtime and wake time. Touch the chart to read a time.",
                12, Ui.TEXT_2, Ui.REGULAR));
        out.addView(Ui.gap(c, 12));
        out.addView(Ui.caption(c, "Typical values"));
        // the same shares as on the night: stages of time asleep, awake of time in bed (issue #32)
        int[] share = StageShare.sleepShares(h.deepMin, h.lightMin, h.remMin);
        double deepPct = share == null ? Double.NaN : share[0], lightPct = share == null ? Double.NaN : share[1],
                remPct = share == null ? Double.NaN : share[2];
        // Deep, REM and Light rounded together so they add up to Asleep (issue #111); no time in bed is shown here
        double[] shown = StageShare.shownMinutes(h.deepMin, h.lightMin, h.remMin, h.awakeMin, 0, h.asleepMin, h.inBedMin, -1);
        out.addView(Ui.statRow(c, Ui.stat(c, "Asleep", Ui.hm(h.asleepMin), "", Ui.SLEEP, "Average per night"),
                Ui.stat(c, "Sleep score", Ui.fmt(h.score, 0), "", Ui.SLEEP, "Average per night")));
        out.addView(Ui.statRow(c, Ui.stat(c, "Falls asleep", clockOf(h.bedtimeMin), "", 0, "Usual time you fall asleep"),
                Ui.stat(c, "Wakes up", clockOf(h.wakeMin), "", 0, "Usual time you wake up")));
        if (lightRem) {
            // no REM row and no REM note: the watch cannot tell it from light sleep (owner's report of 13 November)
            double lr = (Double.isNaN(shown[1]) ? 0 : shown[1]) + (Double.isNaN(shown[2]) ? 0 : shown[2]);
            double lrPct = Double.isNaN(lightPct) ? Double.NaN : lightPct + (Double.isNaN(remPct) ? 0 : remPct);
            out.addView(Ui.statRow(c, Ui.stat(c, "Deep", Ui.hm(shown[0]), "", Ui.STAGE_DEEP, StageShare.note(deepPct, "sleep", StageShare.USUAL_DEEP)),
                    Ui.stat(c, "Light and REM", Ui.hm(lr), "", Ui.STAGE_LIGHT, StageShare.note(lrPct, "sleep", null))));
            out.addView(Ui.statRow(c, Ui.stat(c, "Awake in bed", Ui.hm(h.awakeMin), "", Ui.STAGE_AWAKE,
                    StageShare.note(StageShare.share(h.awakeMin, h.inBedMin), "time in bed", null))));
        } else {
            out.addView(Ui.statRow(c, Ui.stat(c, "Deep", Ui.hm(shown[0]), "", Ui.STAGE_DEEP, StageShare.note(deepPct, "sleep", StageShare.USUAL_DEEP)),
                    Ui.stat(c, "REM", Ui.hm(shown[2]), "", Ui.STAGE_REM, StageShare.note(remPct, "sleep", StageShare.USUAL_REM))));
            out.addView(Ui.statRow(c, Ui.stat(c, "Light", Ui.hm(shown[1]), "", Ui.STAGE_LIGHT, StageShare.note(lightPct, "sleep", null)),
                    Ui.stat(c, "Awake in bed", Ui.hm(h.awakeMin), "", Ui.STAGE_AWAKE, StageShare.note(StageShare.share(h.awakeMin, h.inBedMin), "time in bed", null))));
        }
        out.addView(Ui.statRow(c, Ui.stat(c, "Efficiency", Ui.fmt(h.efficiency, 0), "%", 0, "Share of time in bed asleep"),
                Ui.stat(c, "Wake ups", Ui.fmt(h.wakeUps, 1), "per night", 0,
                        WakeUps.averageLine(h.stageDetail))));
        if (watch) {
            out.addView(Ui.statRow(c, Ui.stat(c, "Lowest HR", Ui.fmt(h.lowestHr, 0), "bpm", Ui.HEART, "Average of the watch's lowest reading each night")));
        } else {
            out.addView(Ui.statRow(c, Ui.stat(c, "Lowest HR", Ui.fmt(h.lowestHr, 0), "bpm", Ui.HEART, "Average lowest heart rate"),
                    Ui.stat(c, "Average HRV", Ui.fmt(h.hrv, 0), "ms", Ui.READY, "Average while asleep")));
        }
        if (!Double.isNaN(h.bedtimeSdMin)) {
            out.addView(Ui.gap(c, 6));
            String reg = h.bedtimeSdMin < 30 ? "very regular" : h.bedtimeSdMin < 60 ? "fairly regular" : "irregular";
            out.addView(Ui.text(c, "Falling asleep varies by about " + Math.round(h.bedtimeSdMin) + " min from night to night ("
                    + reg + "). Regular sleep times help sleep quality.", 12, Ui.TEXT_2, Ui.REGULAR));
        }
        if (h.nights < 7) {
            out.addView(Ui.gap(c, 6));
            out.addView(Ui.text(c, "Averages settle after about a week of nights.", 11, Ui.TEXT_3, Ui.REGULAR));
        }
        if (watch) {
            out.addView(Ui.gap(c, 6));
            out.addView(Ui.text(c, Explain.WATCH_ANALYSIS, 11, Ui.TEXT_3, Ui.REGULAR));
            if (lightRem) out.addView(Ui.text(c, Explain.LIGHT_REM, 11, Ui.TEXT_3, Ui.REGULAR));
        }
    }

    static void addNaps(Context c, LinearLayout root, DayData d) {
        if (d.naps.isEmpty()) return;
        LinearLayout nc = Ui.card(c);
        nc.addView(Ui.caption(c, "Naps and other sleep"));
        for (JSONObject o : d.naps) {
            nc.addView(Ui.gap(c, 6));
            java.time.ZoneId oz = d.zoneOf(o);
            nc.addView(Ui.text(c, minute(Json.d(o, "start"), oz) + " to " + minute(Json.d(o, "end"), oz) + "   " + Ui.hm(Json.d(o, "asleep_min")) + " asleep", 15, Ui.TEXT, Ui.REGULAR));
        }
        root.addView(nc);
    }

    static View stageRow(Context c, String name, double min, double total, int color) {
        return stageRowPct(c, name, min, 100 * min / total, color);
    }

    /** A stage row with its percentage worked out by the caller (NaN shows "--"). */
    static View stageRowPct(Context c, String name, double min, double pct, int color) {
        LinearLayout row = Ui.hbox(c);
        row.setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 4));
        View dot = new View(c);
        dot.setBackground(Ui.rounded(color, Ui.dp(c, 5)));
        row.addView(dot, new LinearLayout.LayoutParams(Ui.dp(c, 10), Ui.dp(c, 10)));
        TextView t = Ui.text(c, "  " + name, 14, Ui.TEXT, Ui.REGULAR);
        row.addView(t, Ui.weight(1));
        row.addView(Ui.text(c, Ui.hm(min) + "   ", 14, Ui.TEXT, Ui.REGULAR));
        row.addView(Ui.text(c, Double.isNaN(pct) ? "--" : Ui.fmt(pct, 0) + "%", 13, Ui.TEXT_3, Ui.REGULAR));
        return row;
    }

    // ===================================================================== READINESS

    public static View readiness(Context c, DayData d, Nav nav) {
        // no ring and no watch (issue #329): one card instead of empty charts
        if (PhoneViews.needsDevice(c, d)) return DeviceViews.needDevice(c);
        LinearLayout root = Ui.vbox(c);
        JSONObject sc = d.scoreObj("readiness");
        if (app.openring.core.Start.shows(app.openring.core.Start.READY, app.openring.core.Start.READY_WATCH, d.has)) {
            // only a watch (issue #379): readiness from the watch's signals, what it used and what it left out
            boolean scored = d.fromDevice("readiness");
            String none = d.devices == null || d.devices.readinessNone == null ? app.openring.core.DeviceScores.WATCH_NO_READINESS : d.devices.readinessNone;
            root.addView(hero(c, d.score("readiness"), "Readiness", Ui.READY, scored ? headline(d) : none,
                    scored ? app.openring.core.DeviceScores.FEWER : null));
            View life = LifeCard.morning(c, d, nav);
            if (life != null) root.addView(life);
            if (scored) {
                if (sc.optBoolean("provisional")) {
                    LinearLayout note = Ui.card(c);
                    note.addView(Ui.body(c, app.openring.core.DeviceScores.PROVISIONAL));
                    root.addView(note);
                }
                DeviceViews.deviceParts(c, root, d, "readiness", Ui.READY);
            }
            // last night's heart rate and the 30 and 7 day charts (owner's report of 13 November)
            HistoryViews.ready(c, root, d);
            root.addView(infoCard(c, "What is readiness?", Explain.READINESS_DEVICE));
            root.addView(DeviceViews.needCard(c, null, app.openring.core.DeviceScores.RING_ADDS, false));
            return root;
        }
        root.addView(hero(c, d.score("readiness"), "Readiness", Ui.READY,
                sc == null ? "Readiness appears the morning after a night with the ring on" : headline(d), d.watchVersion("readiness")));
        // what was logged the day before (issue #292): "Logged yesterday: Alcohol." Shown beside the number, never in it
        View life = LifeCard.morning(c, d, nav);
        if (life != null) root.addView(life);
        root.addView(infoCard(c, "What is readiness?", Explain.READINESS));
        if (sc == null) {
            LinearLayout how = Ui.card(c);
            how.addView(Ui.caption(c, "How to get your first score"));
            how.addView(Ui.gap(c, 4));
            how.addView(Ui.body(c, "1. Wear the ring tonight, snug on the finger, not on the charger.\n"
                    + "2. In the morning open the app and sync.\n"
                    + "3. Readiness shows right away, and becomes personal after about two weeks of nights, once your normal "
                    + "resting heart rate, HRV and temperature are known."));
            root.addView(how);
            return root;
        }
        if (sc.optBoolean("provisional")) {
            LinearLayout note = Ui.card(c);
            note.addView(Ui.body(c, "Your baselines are still forming. Readiness compares each night with your personal normal, which takes about two weeks of nights to settle, so early scores move more."));
            root.addView(note);
        }
        if (sc.optBoolean("hand")) {
            // last night was entered by hand (issue #427): its sleep and the activity, no heart rate, HRV or temperature
            LinearLayout note = Ui.card(c);
            note.addView(Ui.body(c, Explain.HAND_READINESS));
            root.addView(note);
        }
        root.addView(signals(c, d));
        if (d.day != null && d.day.optBoolean("prev_day_unworn")) {
            // yesterday had less than an hour of ring data: its activity is left out, not counted as none (issue #240)
            LinearLayout note = Ui.card(c);
            note.addView(Ui.body(c, Explain.READINESS_UNWORN));
            root.addView(note);
        }
        root.addView(contributors(c, sc, Ui.READY, "Contributors", d.day));

        LinearLayout t = Ui.card(c);
        t.addView(Ui.caption(c, "Temperature vs usual"));
        t.addView(Ui.text(c, signed(Json.d(d.day, "temp_dev")) + " \u00b0C", 26, Ui.TEXT, Ui.LIGHT));
        t.addView(Ui.body(c, "Deviation from your usual nightly skin temperature. Within about half a degree is normal."));
        t.addView(Ui.gap(c, 8));
        t.addView(new Charts.LineChart(c, daysSeries(d, "temp_dev", 30), Double.NaN, Double.NaN, Ui.TEMP).daily(d.end(30), 30).pick(d.date).empty("Appears after 3 nights, it compares with your usual").range(-1.5, 1.5).reference(0).noFill().signed().unit(" \u00b0C"), Ui.sized(c, -1, 120));
        root.addView(t);

        root.addView(chartCard(c, "HRV, last 30 days", new Charts.LineChart(c, daysSeries(d, "hrv", 30), Double.NaN, Double.NaN, Ui.READY).daily(d.end(30), 30).pick(d.date).unit(" ms"),
                "Average " + Ui.fmt(Stats.mean(d.series("hrv", 30)), 0) + " ms" + d.upTo(30) + ". Compare with yourself, not with others: HRV differs a lot between people."));
        root.addView(chartCard(c, "Resting heart rate, last 30 days", new Charts.LineChart(c, daysSeries(d, "rhr", 30), Double.NaN, Double.NaN, Ui.HEART).daily(d.end(30), 30).pick(d.date).unit(" bpm"),
                "Average " + Ui.fmt(Stats.mean(d.series("rhr", 30)), 0) + " bpm" + d.upTo(30) + ". A downward trend usually means improving fitness and recovery."));
        LinearLayout week = Ui.card(c);
        week.addView(Ui.caption(c, "Readiness, last 7 days"));
        week.addView(Ui.gap(c, 8));
        double[] ready = d.chartScoreSeries("readiness", 7);
        week.addView(new Charts.BarChart(c, ready, d.weekdayLabels(7), Ui.READY).highlight(d.pickedIndex(7))
                .tips(HistoryViews.tips(d, ready, new HistoryViews.Fmt() {
                    @Override
                    public String of(double v) {
                        return "readiness " + Math.round(v);
                    }
                })), Ui.sized(c, -1, 130));
        root.addView(week);
        return root;
    }

    /** Last night's body signals next to your usual values (two weeks before). */
    static View signals(Context c, DayData d) {
        LinearLayout card = Ui.card(c);
        card.addView(Ui.caption(c, "Last night's body signals"));
        card.addView(Ui.gap(c, 4));
        card.addView(signalRow(c, "Resting heart rate", Json.d(d.day, "rhr"), usual(d, "rhr"), "bpm", 0, true));
        card.addView(signalRow(c, "Heart rate variability", Json.d(d.day, "hrv"), usual(d, "hrv"), "ms", 0, false));
        card.addView(signalRow(c, "Breathing rate", Json.d(d.day, "breath"), usual(d, "breath"), "/min", 1, true));
        card.addView(signalRow(c, "Blood oxygen", Json.d(d.day, "spo2"), usual(d, "spo2"), "%", 0, false));
        double low = Json.d(d.night, "lowest_hr_time"), s0 = Json.d(d.night, "sleep_start"), s1 = Json.d(d.night, "sleep_end");
        if (!Double.isNaN(low)) {
            String when = minute(low, d.zoneOf(d.night));
            String rel = (s1 > s0) ? ((low - s0) / (s1 - s0) <= 0.5 ? ", in the first half of the night (good)" : ", late in the night") : "";
            card.addView(Ui.gap(c, 6));
            card.addView(Ui.body(c, "Lowest heart rate reached at " + when + rel + "."));
        }
        return card;
    }

    /** The mean of the 14 days before the shown day, whatever the charts draw (code review of #455; {@code CoreTest.dayWindow}). */
    static double usual(DayData d, String field) {
        return d.usual(field);
    }

    static View signalRow(Context c, String name, double value, double usual, String unit, int dp, boolean lowerIsBetter) {
        LinearLayout row = Ui.hbox(c);
        row.setPadding(0, Ui.dp(c, 6), 0, Ui.dp(c, 6));
        row.addView(Ui.text(c, name, 14, Ui.TEXT, Ui.REGULAR), Ui.weight(1));
        LinearLayout right = Ui.vbox(c);
        right.setGravity(Gravity.END);
        right.addView(Ui.text(c, Ui.fmt(value, dp) + " " + unit, 15, Double.isNaN(value) ? Ui.TEXT_3 : Ui.TEXT, Ui.MEDIUM));
        String u;
        int col = Ui.TEXT_3;
        if (Double.isNaN(usual) || Double.isNaN(value)) {
            u = "usual value after a few nights";
        } else {
            double diff = value - usual;
            boolean better = lowerIsBetter ? diff < 0 : diff > 0;
            u = "usual " + Ui.fmt(usual, dp) + (Math.abs(diff) < Math.pow(10, -dp) ? "" : (diff > 0 ? ", higher" : ", lower"));
            if (Math.abs(diff) >= Math.max(Math.abs(usual) * 0.05, Math.pow(10, -dp))) col = better ? Ui.GOOD : Ui.WARN;
        }
        right.addView(Ui.text(c, u, 11, col, Ui.REGULAR));
        row.addView(right);
        return row;
    }

    static View infoCard(Context c, String title, String text) {
        LinearLayout card = Ui.card(c);
        card.setBackground(Ui.rounded(Ui.CARD_HI, Ui.dp(c, 18)));
        card.addView(Ui.caption(c, title));
        card.addView(Ui.gap(c, 4));
        card.addView(Ui.body(c, text));
        return card;
    }

    // ====================================================================== ACTIVITY

    public static View activity(Context c, DayData d) {
        LinearLayout root = Ui.vbox(c);
        JSONObject day = d.day;
        double active = Json.d(day, "active_kcal"), target = Json.d(day, "target_kcal");
        // without a ring (issue #379): the score from the watch's or the phone's steps, the steps as evidence, then its parts
        boolean noRing = !d.has.ring;
        boolean scored = d.fromDevice("activity_score");
        app.openring.core.DeviceScores.Result dv = d.devices;
        String sub = !noRing ? (day == null ? "No activity data for this day" : Ui.fmt(active, 0) + " of " + Ui.fmt(target, 0) + " kcal goal")
                : scored ? app.openring.core.DeviceScores.goalLine(dv.steps, dv.goal, Locale.getDefault())
                : dv != null && dv.activityNone != null ? dv.activityNone : app.openring.core.DeviceScores.PHONE_NO_ACTIVITY;
        root.addView(hero(c, d.score("activity_score"), "Activity", Ui.ACTIVE, sub,
                scored ? app.openring.core.DeviceScores.from(dv.device, "activity_score") : d.watchVersion("activity_score")));
        View left = leftOutCard(c, d);
        if (left != null) root.addView(left);
        if (day == null || noRing) {
            // no ring summary: the watch's steps and workouts, when it has any (issue #251)
            app.openring.core.MainDevice.Day m = d.merged;
            if (m != null && !Double.isNaN(m.steps)) {
                LinearLayout sc = Ui.card(c);
                sc.addView(Ui.caption(c, "Steps"));
                sc.addView(Ui.statRow(c, stepsStat(c, d, 0, "Estimated from how much you moved, so \"est.\""), distanceStat(c, d)));
                String fill = stepsLine(d);
                if (fill != null) sc.addView(Ui.text(c, fill, 12, Ui.TEXT_3, Ui.REGULAR));
                if (phoneCounted(d)) sc.addView(Ui.text(c, app.openring.core.PhoneSteps.SPREAD, 12, Ui.TEXT_3, Ui.REGULAR));
                // only the phone: calories from its steps, an estimate (issue #329, phase 2)
                PhoneViews.calories(c, sc, d);
                Tiles.summary(sc, "Steps " + Ui.fmt(m.steps, 0));
                root.addView(sc);
            }
            // the watch's steps per hour, touch readable (owner's report of 11 November)
            View hours = PhoneViews.watchDayCard(c, d);
            if (hours != null) root.addView(hours);
            // steps from this phone (issue #329): the evidence, or the card that asks for Physical activity
            View phone = PhoneViews.activityCard(c, d);
            if (phone != null) root.addView(phone);
            View w = workoutsCard(c, d);
            if (w != null) root.addView(w);
            if (scored) {
                boolean watch = dv.device == app.openring.core.MainDevice.WATCH;
                if (dv.days7 < 7) {
                    LinearLayout note = Ui.card(c);
                    note.addView(Ui.body(c, Explain.activityDaysDevice(dv.days7, watch)));
                    // its text holds the count of days: a name of its own keeps its place and fold from day to day
                    root.addView(Tiles.name(note, ACTIVITY_DAYS_KEY, null, null));
                }
                DeviceViews.deviceParts(c, root, d, "activity_score", Ui.ACTIVE);
                root.addView(infoCard(c, "About the activity score", Explain.ACTIVITY_DEVICE));
            }
            // only the phone: its day totals to hold next to the phone's own health app (issue #329, phase 2)
            View compare = PhoneViews.compareCard(c, d);
            if (compare != null) root.addView(compare);
            // steps, the activity score, calories and workouts over 7 and 30 days (owner's report of 13 November)
            HistoryViews.activity(c, root, d);
            return root;
        }

        LinearLayout goal = Ui.card(c);
        goal.addView(Ui.caption(c, "Goal progress"));
        goal.addView(Ui.gap(c, 8));
        goal.addView(new Ui.Bar(c, target > 0 ? active / target : 0, Ui.ACTIVE), Ui.sized(c, -1, 8));
        goal.addView(Ui.statRow(c, Ui.stat(c, "Active burn", Ui.fmt(active, 0), "kcal", 0, "Calories burned by moving"),
                Ui.stat(c, "Total burn", Ui.fmt(Json.d(day, "total_kcal"), 0), "kcal", 0, Explain.totalBurn(Json.d(day, "total_until"), d.zone))));
        goal.addView(Ui.statRow(c, stepsStat(c, d, 0, "Estimated from how much you moved, so \"est.\""), distanceStat(c, d)));
        String fill = stepsLine(d);
        if (fill != null) {
            goal.addView(Ui.text(c, fill, 12, Ui.TEXT_3, Ui.REGULAR));
            goal.addView(Ui.text(c, Explain.MAIN_FILLED, 12, Ui.TEXT_3, Ui.REGULAR));
        }
        // phone steps in the total are spread evenly over each interval between two readings (issue #329)
        if (phoneCounted(d)) goal.addView(Ui.text(c, app.openring.core.PhoneSteps.SPREAD, 12, Ui.TEXT_3, Ui.REGULAR));
        // folded (owner's wish of 18 November): the day's steps and active burn, as the tiles above show them
        double steps = d.merged == null ? Json.d(day, "steps") : d.merged.steps;
        // a missing value is left out, none at all gives no line (review of #415: never "Steps --")
        Tiles.summary(goal, app.openring.core.Layout.parts(Double.isNaN(steps) ? null : "Steps " + Ui.fmt(steps, 0),
                Double.isNaN(active) ? null : "active burn " + Ui.fmt(active, 0) + " kcal"));
        root.addView(goal);
        // the watch's steps per hour when its steps are the day's (owner's report of 11 November)
        View hours = PhoneViews.watchDayCard(c, d);
        if (hours != null) root.addView(hours);
        // steps from this phone (issue #329): the evidence under the main device's steps, or the card that asks
        View phone = PhoneViews.activityCard(c, d);
        if (phone != null) root.addView(phone);
        // the watch's workouts of the day: only the watch records them (issue #251)
        View workouts = workoutsCard(c, d);
        if (workouts != null) root.addView(workouts);

        LinearLayout intensity = Ui.card(c);
        intensity.addView(Ui.caption(c, "Daily movement"));
        intensity.addView(Ui.gap(c, 6));
        double high = Json.d(day, "high_min"), med = Json.d(day, "medium_min"), low = Json.d(day, "low_min"), inact = Json.d(day, "inactive_min"), rest = Json.d(day, "rest_min");
        double tot = Math.max(1, high + med + low + inact + rest);
        intensity.addView(stageRow(c, "High", high, tot, 0xFFFF8A5B));
        intensity.addView(stageRow(c, "Medium", med, tot, Ui.ACTIVE));
        intensity.addView(stageRow(c, "Low", low, tot, 0xFFFFDDA8));
        intensity.addView(stageRow(c, "Inactive", inact, tot, Ui.TEXT_3));
        intensity.addView(stageRow(c, "Rest", rest, tot, Ui.STAGE_LIGHT));
        double leftS = d.leftOutSeconds();
        // what the percentages are shares of, and the time without the ring (issue #212), from the stored minutes
        double until = Json.d(day, "total_until");
        double notWorn = Texts.notWornSoFar(Json.d(day, "non_wear_min"), until, d.dayStart(), d.dayEnd());
        double onMin = high + med + low + inact + rest;
        if (!Double.isNaN(onMin)) {
            intensity.addView(Ui.gap(c, 4));
            intensity.addView(Ui.text(c, Texts.movementShares(onMin, notWorn,
                    Double.isNaN(until) ? null : app.openring.core.analysis.WakeUps.clock(until, d.zone), leftS >= 60), 12, Ui.TEXT_3, Ui.REGULAR));
            if (!Double.isNaN(notWorn) && Math.round(notWorn) >= 1) intensity.addView(Ui.text(c, Explain.NOT_WORN, 12, Ui.TEXT_3, Ui.REGULAR));
        }
        if (leftS >= 60) {
            intensity.addView(Ui.gap(c, 4));
            intensity.addView(Ui.text(c, app.openring.core.analysis.LeftOut.activityLine(leftS), 12, Ui.TEXT_3, Ui.REGULAR));
        }
        root.addView(intensity);

        JSONArray prof = day.optJSONArray("met_profile");
        if (prof != null) {
            double[] hourly = new double[24];
            String[] labels = new String[24];
            for (int h = 0; h < 24; h++) {
                double s = 0;
                int n = 0;
                for (int q = 0; q < 4; q++) {
                    double v = prof.isNull(h * 4 + q) ? Double.NaN : prof.optDouble(h * 4 + q);
                    if (!Double.isNaN(v)) {
                        s += v;
                        n++;
                    }
                }
                hourly[h] = n == 0 ? Double.NaN : s / n;
                labels[h] = h % 6 == 0 ? String.valueOf(h) : "";
            }
            LinearLayout pc = Ui.card(c);
            pc.addView(Ui.caption(c, "Intensity through the day (MET)"));
            pc.addView(Ui.gap(c, 8));
            int peak = 0;
            for (int h = 0; h < 24; h++) if (!Double.isNaN(hourly[h]) && (Double.isNaN(hourly[peak]) || hourly[h] > hourly[peak])) peak = h;
            // touch reads each hour, and the logged times of life factors show as bands over their hours (issue #435)
            String[] hourTips = new String[24];
            for (int h = 0; h < 24; h++) {
                hourTips[h] = String.format(Locale.getDefault(), "%02d:00 to ", h) + (h == 23 ? "midnight  " : String.format(Locale.getDefault(), "%02d:00  ", h + 1))
                        + (Double.isNaN(hourly[h]) ? "no reading" : String.format(Locale.getDefault(), "%.1f MET", hourly[h]));
            }
            Charts.BarChart met = new Charts.BarChart(c, hourly, labels, Ui.ACTIVE).valueFormat("%.1f").highlight(peak).tips(hourTips);
            LifeCard.onHours(met, d);
            pc.addView(met, Ui.sized(c, -1, 120));
            pc.addView(Ui.gap(c, 6));
            // the bands of Wellness.day (issue #47)
            pc.addView(Ui.text(c, "MET is how hard your body works, 1 is resting. While awake, under 1.5 counts as inactive, 1.5 to 3 low, "
                    + "3 to 6 medium, 6 or more high (the bands of Daily movement); time asleep counts as rest, also when the ring recorded no movement then.", 12, Ui.TEXT_3, Ui.REGULAR));
            // a clock change day: the bars go by clock time, the numbers by real minutes (issue #114), only on a day
            // analysed that way (it has day_min; older days keep 1440 minute numbers until analysed again, review of #202)
            String change = app.openring.core.analysis.ClockChange.activityText(app.openring.core.analysis.ClockChange.onDay(d.zone,
                    d.date.atStartOfDay(d.zone).toEpochSecond(), d.date.plusDays(1).atStartOfDay(d.zone).toEpochSecond()),
                    day == null ? 0 : day.optInt("day_min", 0));
            if (change != null) pc.addView(Ui.text(c, change, 12, Ui.TEXT_3, Ui.REGULAR));
            root.addView(pc);
        }

        JSONObject as = day.optJSONObject("activity_score");
        if (as != null) {
            int worn = day.optInt("activity_days", 7);
            if (worn < 7) {
                LinearLayout note = Ui.card(c);
                note.addView(Ui.body(c, Explain.activityDays(worn)));
                // its text holds the count of days: a name of its own keeps its place and fold from day to day
                root.addView(Tiles.name(note, ACTIVITY_DAYS_KEY, null, null));
            }
            root.addView(contributors(c, as, Ui.ACTIVE, "Contributors"));
            root.addView(infoCard(c, "About the activity score", Explain.ACTIVITY));
        }
        else {
            LinearLayout n = Ui.card(c);
            n.addView(Ui.body(c, "The activity score needs at least an hour of wear time today."));
            root.addView(n);
        }

        LinearLayout week = Ui.card(c);
        week.addView(Ui.caption(c, "Active burn, last 7 days"));
        week.addView(Ui.gap(c, 8));
        double[] burn = d.chartSeries("active_kcal", 7);
        week.addView(new Charts.BarChart(c, burn, d.weekdayLabels(7), Ui.ACTIVE).target(target).highlight(d.pickedIndex(7))
                .tips(HistoryViews.tips(d, burn, new HistoryViews.Fmt() {
                    @Override
                    public String of(double v) {
                        return HistoryViews.whole(v) + " kcal active";
                    }
                })), Ui.sized(c, -1, 130));
        root.addView(week);
        return root;
    }

    /** The Distance tile: the main device's with the other one's filled time (issue #251); the ring's own as before. */
    static View distanceStat(Context c, DayData d) {
        app.openring.core.MainDevice.Day m = d.merged;
        String note = m == null ? null : app.openring.core.MainDevice.stepsNote(m);
        double metres = m == null ? Json.d(d.day, "distance_m") : m.metres;
        // the phone counts no distance: it is worked out from its steps (issue #329)
        boolean phone = m != null && (m.main == app.openring.core.MainDevice.PHONE || m.whole && m.wholeFrom == app.openring.core.MainDevice.PHONE);
        return Ui.stat(c, "Distance", Ui.fmt(metres / 1000.0, 1), "km", 0, note == null || phone ? "Estimated from the steps"
                : note.startsWith("Counted") && !note.contains("phone") ? "The watch's own estimate from your steps" : "Estimated from the steps of both");
    }

    /** Phone steps are part of the day's total: the phone is the main device with steps, or it filled a gap (issue #329). */
    static boolean phoneCounted(DayData d) {
        app.openring.core.MainDevice.Day m = d.merged;
        if (m == null || Double.isNaN(m.steps)) return false;
        return m.phoneSteps() > 0 || (m.base == app.openring.core.MainDevice.PHONE && m.steps > 0);
    }

    /** The watch's workouts of the day as one card, null without any (issue #251). */
    static View workoutsCard(Context c, DayData d) {
        if (d.merged == null || d.merged.workouts.isEmpty()) return null;
        final java.time.ZoneId z = d.zone;
        app.openring.core.withings.WatchDays.Zones zones = new app.openring.core.withings.WatchDays.Zones() {
            @Override
            public java.time.ZoneId at(double unix) {
                return z;
            }
        };
        LinearLayout card = Ui.card(c);
        card.addView(Ui.caption(c, "Workouts from your watch"));
        card.addView(Ui.gap(c, 4));
        for (app.openring.core.withings.Records.Workout w : d.merged.workouts) {
            card.addView(Ui.text(c, app.openring.core.withings.WatchDays.workoutLine(w, zones), 14, Ui.TEXT, Ui.REGULAR));
        }
        card.addView(Ui.gap(c, 4));
        card.addView(Ui.text(c, Explain.WATCH_WORKOUTS, 12, Ui.TEXT_3, Ui.REGULAR));
        return card;
    }

    // ======================================================================== SCREEN

    /** True when screen time can be read: demo mode, or Android 9 or newer with usage access. */
    static boolean screenReady(Context c) {
        return Prefs.of(c).demo() || app.openring.data.ScreenUse.supported() && app.openring.data.ScreenUse.allowed(c);
    }

    /**
     * The Screen tab: a score, the day as a clock dial, the numbers, the last 14 days as rows and the
     * apps, with a list of apps not to count (for example maps while navigating).
     */
    public static View screen(final Context c, DayData d, final Nav nav) {
        LinearLayout root = Ui.vbox(c);
        boolean demo = Prefs.of(c).demo();
        if (!demo && !app.openring.data.ScreenUse.supported()) {
            root.addView(infoCard(c, "Screen time", "Screen time needs Android 9 or newer."));
            return root;
        }
        if (!demo && !app.openring.data.ScreenUse.allowed(c)) {
            LinearLayout card = Ui.card(c);
            card.addView(Ui.h2(c, "See when you use your phone"));
            card.addView(Ui.gap(c, 6));
            card.addView(Ui.body(c, "Open Ring can show how long and when this phone's screen was on, next to your sleep, "
                    + "and give it a score. For this, switch on Open Ring in Android's usage access list (the button takes you there). "
                    + "Like everything else it stays on this phone."));
            card.addView(Ui.gap(c, 12));
            TextView allow = Ui.button(c, "Allow usage access", Ui.OXY, true);
            allow.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    app.openring.data.ScreenUse.openAccessSettings(c);
                }
            });
            card.addView(allow, Ui.matchWrap());
            card.addView(Ui.gap(c, 8));
            card.addView(Ui.text(c, "Android asks for this itself, apps cannot switch it on. You can switch it off there at any time.",
                    12, Ui.TEXT_3, Ui.REGULAR));
            root.addView(card);
            return root;
        }
        final app.openring.data.ScreenDays.Info in = d.screen;
        boolean today = d.date.equals(java.time.LocalDate.now());
        if (in == null || in.day == null) {
            root.addView(infoCard(c, "Screen time", app.openring.core.analysis.ScreenTime.unknownText(in == null ? app.openring.core.analysis.ScreenTime.UNREADABLE : in.coverage, demo)));
            if (in != null) root.addView(screenRows(c, in, nav));
            return root;
        }
        int goal = in.goalMin;
        String sub = span(in.day.totalMin) + (goal > 0 ? " of " + hours(goal) + " goal" : "") + (today ? ", so far today" : "");
        root.addView(hero(c, in.score == null ? Double.NaN : in.score.value, "Screen", Ui.OXY, sub));

        // the day as a clock
        LinearLayout dial = Ui.card(c);
        dial.addView(Ui.caption(c, "When you used the phone"));
        dial.addView(Ui.gap(c, 8));
        final java.util.Map<String, String> names = new java.util.HashMap<String, String>();
        dial.addView(new Charts.ScreenDial(c, in.dial, in.nights, in.sessions, in.dayApps, new Charts.ScreenDial.Names() {
            @Override
            public String of(String pkg) {
                String n = names.get(pkg);
                if (n == null) names.put(pkg, n = app.openring.data.ScreenUse.label(c, pkg));
                return n;
            }
        }, in.from, in.to, System.currentTimeMillis() / 1000.0, span(in.day.totalMin), today ? "today" : "on this day")
                .shownAs(in.shown).zone(in.zone), Ui.sized(c, -1, 300));
        dial.addView(Ui.gap(c, 8));
        int minShow = Prefs.of(c).screenMinShowMin();
        dial.addView(Ui.text(c, "The day as a clock, midnight at the top. Each blue line is 5 minutes of the day with phone use, "
                + "brighter the more of them was used. Purple: your sleep. Touch the clock and slide around it to see the times; "
                + "tap the middle for the total again.", 12, Ui.TEXT_2, Ui.REGULAR));
        String change = app.openring.core.analysis.ClockChange.dialText(app.openring.core.analysis.ClockChange.onDay(in.zone, in.from, in.to));
        if (change != null) {
            // a day the clocks changed (issue #46): the orange arc on the clock is explained here
            dial.addView(Ui.gap(c, 4));
            dial.addView(Ui.text(c, change, 12, Ui.ACTIVE, Ui.REGULAR));
        }
        dial.addView(Ui.gap(c, 10));
        dial.addView(Ui.text(c, "Each use shows as at least", 12, Ui.TEXT_3, Ui.MEDIUM));
        dial.addView(minShowChips(c, minShow, nav));
        dial.addView(Ui.text(c, "Only for the clock and the days below, so short looks do not flicker. The times and the score always count the real minutes.",
                12, Ui.TEXT_3, Ui.REGULAR));
        root.addView(dial);

        // the numbers
        LinearLayout num = Ui.card(c);
        num.addView(Ui.caption(c, "This day"));
        num.addView(Ui.statRow(c, Ui.stat(c, "Uses", String.valueOf(in.day.turnedOn), Texts.word(in.day.turnedOn, "time", "times"), 0),
                Ui.stat(c, "Longest", span(in.day.longestMin), "", 0)));
        num.addView(Ui.statRow(c, Ui.stat(c, "First look", clock(in.firstLook, in.zone), "", 0),
                Ui.stat(c, "Not counted", span(in.excludedMin), "", 0)));
        num.addView(Ui.statRow(c, Ui.stat(c, "Before bed", span(in.bedMin), "", 0),
                Ui.stat(c, "In the night", span(in.nightMin), "", 0)));
        num.addView(Ui.text(c, "Uses: how often you started using the phone (unlocked it, or turned the screen on if it has no lock screen). Longest: the longest use in one go. "
                + "First look: the first time after waking up. Not counted: time in apps you left out (below). "
                + "Before bed: the hour before you fell asleep last night. In the night: between falling asleep and waking up. "
                + "Phone use counts while the phone is unlocked and the screen is on; the lock screen lighting up for a "
                + "message does not count.", 12, Ui.TEXT_3, Ui.REGULAR));
        root.addView(num);

        // what makes the score
        if (in.score != null) {
            LinearLayout sc = Ui.card(c);
            sc.addView(Ui.caption(c, "Contributors"));
            int g = goal > 0 ? goal : app.openring.core.analysis.ScreenScore.DEFAULT_GOAL_MIN;
            sc.addView(Ui.contributor(c, "Screen time", span(in.day.totalMin) + " of " + hours(g), in.score.amount, Ui.OXY,
                    "Half your goal or less is best, the goal itself still good, twice the goal or more lowers this to zero."));
            if (!Double.isNaN(in.score.bedtime)) {
                sc.addView(Ui.contributor(c, "Before bed", span(in.bedMin), in.score.bedtime, Ui.OXY,
                        "Screen light and content in the last hour keep the brain awake. 5 minutes or less is best, 45 or more lowers this to zero."));
                sc.addView(Ui.contributor(c, "In the night", span(in.nightMin), in.score.night, Ui.OXY,
                        "Checking the phone after waking up at night makes it harder to fall asleep again. 1 minute or less is best, 20 or more lowers this to zero."));
            } else {
                // a night is known, but the phone's log was not read for the hour before it or the night itself (issue #131)
                sc.addView(Ui.text(c, Double.isNaN(in.sleepStart) ? "No night known for this day, so only the screen time counts."
                        : "Screen time before bed or in the night was not read, so only the screen time counts.", 12, Ui.TEXT_3, Ui.REGULAR));
            }
            root.addView(sc);
        }
        root.addView(infoCard(c, "About the screen score", Explain.SCREEN));

        root.addView(screenRows(c, in, nav));
        root.addView(screenApps(c, in, nav));
        TextView more = Ui.text(c, "Daily goal and whether phone use at night counts as awake: Settings, Screen time.", 12, Ui.TEXT_3, Ui.REGULAR);
        more.setGravity(Gravity.CENTER);
        more.setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 16));
        root.addView(more);
        return root;
    }

    /** Choice of how long each use shows at least on the clock and the day rows (display only). */
    static View minShowChips(final Context c, int current, final Nav nav) {
        LinearLayout row = Ui.hbox(c);
        row.setPadding(0, Ui.dp(c, 6), 0, Ui.dp(c, 6));
        int[] opts = {0, 5, 10, 15};
        for (final int m : opts) {
            boolean on = m == current;
            TextView chip = Ui.button(c, m == 0 ? "Exact" : m + " min", on ? Ui.OXY : Ui.TEXT_2, on);
            chip.setTextSize(13);
            int ph = Ui.dp(c, 12), pv = Ui.dp(c, 6);
            chip.setPadding(ph, pv, ph, pv);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Prefs.of(c).setScreenMinShowMin(m);
                    nav.reload();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            lp.setMargins(0, 0, Ui.dp(c, 6), 0);
            row.addView(chip, lp);
        }
        return row;
    }

    /** "37 min" under an hour, "1h 5m" above: one way on the whole Screen tab (issue #99). */
    static String span(double min) {
        return Texts.minutes(min);
    }

    /** "07:42" for a moment, "--" when unknown. */
    static String clock(double unix, java.time.ZoneId zone) {
        if (Double.isNaN(unix)) return "--";
        java.time.ZonedDateTime z = java.time.Instant.ofEpochSecond((long) unix).atZone(zone == null ? java.time.ZoneId.systemDefault() : zone);
        return String.format(Locale.getDefault(), "%02d:%02d", z.getHour(), z.getMinute());
    }

    static View screenRows(Context c, app.openring.data.ScreenDays.Info in, final Nav nav) {
        LinearLayout card = Ui.card(c);
        card.addView(Ui.caption(c, "Last " + in.rows.length + " days"));
        card.addView(Ui.gap(c, 8));
        card.addView(new Charts.ScreenRows(c, in.rows, in.date, new Charts.ScreenRows.Pick() {
            @Override
            public void day(java.time.LocalDate day) {
                nav.showDay(day);
            }
        }), Ui.sized(c, -1, Charts.ScreenRows.heightDp(in.rows.length)));
        card.addView(Ui.gap(c, 8));
        card.addView(Ui.text(c, "One row per day, midnight to midnight, newest on top. Blue: phone in use. Purple: sleep. "
                + "Green dot: first look after waking up. Right: the day's screen time, or -- when it is not known "
                + "(the day itself says why). Tap a day to open it.", 12, Ui.TEXT_2, Ui.REGULAR));
        // where the sleep came from when the watch gave a night (owner's report of 14 November); nothing new with only the ring
        if (in.watchNights) card.addView(Ui.text(c, in.ringNights ? Explain.SCREEN_WATCH_SOME : Explain.SCREEN_WATCH_NIGHTS, 12, Ui.TEXT_3, Ui.REGULAR));
        // one key whatever the number of days in the caption, so the tile keeps its place (owner's wish of 18 November)
        Tiles.spec(card).key = "last days";
        return card;
    }

    static View screenApps(final Context c, app.openring.data.ScreenDays.Info in, final Nav nav) {
        LinearLayout card = Ui.card(c);
        card.addView(Ui.caption(c, "Apps on this day"));
        card.addView(Ui.gap(c, 4));
        java.util.Set<String> ex = Prefs.of(c).screenExcluded();
        if (!in.appsKnown) {
            card.addView(Ui.body(c, "Times per app start with version 1.15, from about a week before it was installed."));
        } else if (in.appRows.isEmpty()) {
            card.addView(Ui.body(c, app.openring.core.analysis.ScreenTime.emptyListText(in.apps)));
        } else {
            // whole minutes rounded together, so the rows add up to the total and to Not counted (issue #71)
            for (app.openring.core.analysis.ScreenTime.AppRow r : in.appRows) {
                boolean out = r.excluded;
                String name = r.kind == app.openring.core.analysis.ScreenTime.AppRow.APP ? app.openring.data.ScreenUse.label(c, r.pkg)
                        : r.kind == app.openring.core.analysis.ScreenTime.AppRow.OTHER ? "Other apps (" + r.apps + ")" : "No app in front";
                boolean plain = r.kind == app.openring.core.analysis.ScreenTime.AppRow.APP && !out;
                LinearLayout row = Ui.hbox(c);
                row.setPadding(0, Ui.dp(c, 6), 0, Ui.dp(c, 6));
                row.addView(Ui.text(c, name, 14, out ? Ui.TEXT_3 : plain ? Ui.TEXT : Ui.TEXT_2, Ui.REGULAR), Ui.weight(1));
                row.addView(Ui.text(c, (out ? "not counted, " : "") + (r.shownMin == 0 ? "less than 1 min" : span(r.shownMin)), 14, out ? Ui.TEXT_3 : Ui.TEXT_2, Ui.REGULAR));
                card.addView(row);
            }
        }
        card.addView(Ui.gap(c, 8));
        card.addView(Ui.text(c, "Time each app was in front while you used the phone, rounded so the rows add up to the day's total; "
                + "apps not counted add up to Not counted. Other apps: apps used less than half a minute that day and those "
                + "beyond the eight most used. No app in front: time when Android does not say which app was in front, "
                + "for example some system screens. "
                + "Apps you leave out (for example maps while you navigate) do not count for the total, the clock, the days or the "
                + "score. Phone use at night still counts as awake for your sleep.", 12, Ui.TEXT_2, Ui.REGULAR));
        TextView pick = Ui.smallButton(c, ex.isEmpty() ? "Choose apps not to count" : "Apps not counted: " + ex.size(), Ui.OXY);
        pick.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickExcluded(c, nav);
            }
        });
        LinearLayout.LayoutParams lp = Ui.matchWrap();
        lp.setMargins(0, Ui.dp(c, 10), 0, 0);
        card.addView(pick, lp);
        return card;
    }

    /** A list of the apps seen in the last 10 days (and those already left out) with tick boxes. */
    static void pickExcluded(final Context c, final Nav nav) {
        // one list at a time: a second tap while the first is read opens nothing more
        if (picking) return;
        picking = true;
        final Prefs p = Prefs.of(c);
        final java.util.Set<String> ex = p.screenExcluded();
        // the stored app times and the app names are read in the background, so the tap never holds the screen (issue #223)
        new android.os.AsyncTask<Void, Void, List<List<String>>>() {
            @Override
            protected List<List<String>> doInBackground(Void... v) {
                List<String> pkgs = new ArrayList<String>(), labels = new ArrayList<String>();
                app.openring.data.Db db = app.openring.data.Db.get(c);
                // per day over the days app times are known (fewer than 10 right after installing 1.15)
                double since = db.appsStart();
                double days = since < 0 ? 10 : Math.max(1, Math.min(10, (System.currentTimeMillis() / 1000.0 - since) / 86400));
                for (java.util.Map.Entry<String, Double> e : app.openring.data.ScreenDays.recentApps(db, 10)) {
                    pkgs.add(e.getKey());
                    labels.add(app.openring.data.ScreenUse.label(c, e.getKey()) + "  (" + span(e.getValue() / days) + " a day)");
                }
                for (String x : ex) {
                    if (pkgs.contains(x)) continue;
                    pkgs.add(x);
                    labels.add(app.openring.data.ScreenUse.label(c, x) + "  (not used lately)");
                }
                List<List<String>> r = new ArrayList<List<String>>();
                r.add(pkgs);
                r.add(labels);
                return r;
            }

            @Override
            protected void onPostExecute(List<List<String>> r) {
                picking = false;
                // the screen went away meanwhile (turned, closed): no dialog on a screen that is gone
                if (c instanceof android.app.Activity && (((android.app.Activity) c).isFinishing() || ((android.app.Activity) c).isDestroyed())) return;
                showExcluded(c, nav, p, ex, r.get(0), r.get(1));
            }
        }.executeOnExecutor(android.os.AsyncTask.THREAD_POOL_EXECUTOR);
    }

    /** True while {@link #pickExcluded} reads the apps (main thread only). */
    private static boolean picking;

    /** The tick box list of {@link #pickExcluded}, on the main thread. */
    static void showExcluded(final Context c, final Nav nav, final Prefs p, java.util.Set<String> ex, final List<String> pkgs, List<String> labels) {
        if (pkgs.isEmpty()) {
            android.widget.Toast.makeText(c, "No apps known yet. Use the phone a little and try again.", android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        final boolean[] checked = new boolean[pkgs.size()];
        for (int i = 0; i < checked.length; i++) checked[i] = ex.contains(pkgs.get(i));
        new android.app.AlertDialog.Builder(c)
                .setTitle("Apps not to count")
                .setMultiChoiceItems(labels.toArray(new String[0]), checked, new android.content.DialogInterface.OnMultiChoiceClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dlg, int which, boolean on) {
                        checked[which] = on;
                    }
                })
                .setPositiveButton("Save", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dlg, int w) {
                        List<String> out = new ArrayList<String>();
                        for (int i = 0; i < checked.length; i++) if (checked[i]) out.add(pkgs.get(i));
                        p.setScreenExcluded(out);
                        nav.reload();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    /** "3h", "2h 30m" or "45 min" for a goal in minutes. */
    static String hours(int min) {
        return min >= 60 && min % 60 == 0 ? (min / 60) + "h" : span(min);
    }

    // ========================================================================== BODY

    public static View body(final Context c, DayData d, final Nav nav) {
        LinearLayout root = Ui.vbox(c);
        JSONObject day = d.day;
        // the period tracker first (issue #252), when the profile says female, the Settings switch says so, or in demo mode
        if (d.periodShown) root.addView(PeriodCard.body(c, d, nav));
        // without a ring (issue #373): no ring readings, live buttons or night charts, one card instead; with neither a ring
        // nor a watch no heart rate either
        boolean ring = d.has.ring;
        if (app.openring.core.Start.shows(BODY, app.openring.core.Start.HEART_NEEDS_DEVICE, d.has)) {
            root.addView(DeviceViews.needCard(c, null, app.openring.core.Start.HEART_NEEDS, true));
            root.addView(DeviceViews.needCard(c, app.openring.core.Start.NIGHT_TITLE, app.openring.core.Start.NIGHT_TEXT, false));
            if (d.periodShown && d.periods != null) {
                root.addView(PeriodAnalysis.cycles(c, d));
                if (!d.periods.periods.isEmpty()) root.addView(PeriodAnalysis.accuracy(c, d));
            }
            root.addView(LifeCard.body(c, d));
            return root;
        }
        if (ring) root.addView(rightNow(c, d.now));
        LinearLayout hr = Ui.card(c);
        hr.addView(Ui.caption(c, "Heart rate today"));
        // the day's own hours, midnight to midnight as the analysis counted them (23 or 25 on a clock change, issue #22)
        double ds = d.date.atStartOfDay(d.zone).toEpochSecond(), de = d.date.plusDays(1).atStartOfDay(d.zone).toEpochSecond();
        // the main device's line, with the other one's where it was not worn (issue #251); with only the ring its own
        TS line = d.merged != null ? d.merged.hr : Json.series(day == null ? null : day.optJSONArray("hr_day"));
        // the tiles come from the points the chart draws, also for days analysed before (issue #72)
        app.openring.core.analysis.DayHeart dh = app.openring.core.analysis.DayHeart.of(line, ds, de);
        boolean has = dh.points > 0;
        // in the hour that happens twice when the clocks go back, "(first time)" or "(second time)" (issue #97)
        hr.addView(Ui.statRow(c, Ui.stat(c, "Lowest", Ui.fmt(dh.low, 0), "bpm", 0, has ? "at " + clock(dh.lowAt, d.zone)
                        + app.openring.core.analysis.ClockChange.repeatNote(d.zone, dh.lowAt) : null),
                Ui.stat(c, "Average", Ui.fmt(dh.avg, 0), "bpm", 0, has ? "of all quarter hours" : null),
                Ui.stat(c, "Highest", Ui.fmt(dh.high, 0), "bpm", 0, has ? "at " + clock(dh.highAt, d.zone)
                        + app.openring.core.analysis.ClockChange.repeatNote(d.zone, dh.highAt) : null)));
        if (has) {
            hr.addView(Ui.text(c, "Each point of the line is a quarter hour average, midnight to midnight. Lowest and highest are its lowest and highest points. Touch the line to read any time.",
                    12, Ui.TEXT_3, Ui.REGULAR));
            String twice = app.openring.core.analysis.ClockChange.repeatText(app.openring.core.analysis.ClockChange.onDay(d.zone, ds, de));
            if (twice != null) hr.addView(Ui.text(c, twice, 12, Ui.TEXT_3, Ui.REGULAR));
            double night = Json.d(day, "rhr");
            if (!Double.isNaN(night)) hr.addView(Ui.text(c, "Lowest in last night's sleep: " + Ui.fmt(night, 0) + " bpm (Resting HR on Today, from the ring's own 5 minute night readings, so it can differ by a beat or two from the line).",
                    12, Ui.TEXT_3, Ui.REGULAR));
        }
        // the middle label at noon, also when the day has 23 or 25 hours
        double noon = d.date.atTime(12, 0).atZone(d.zone).toEpochSecond();
        // a time left out because someone else wore the ring: a grey band, readable by touch (issue #254)
        // logged times of life factors (issue #435): a band with its name, read by touch, and under the chart what the line
        // measured during each, next to the day's average (measured values only, never a cause)
        List<app.openring.core.LifeTimes.Band> dayLife = LifeCard.bands(d, ds, de);
        Charts.LineChart dayChart = new Charts.LineChart(c, line, ds, de, Ui.HEART).unit(" bpm").zone(d.zone).midLabel(noon).leftOut(d.leftOutPieces()).life(dayLife);
        dayChart.setContentDescription(dayLife.isEmpty() ? "Heart rate of the day, touch to read it" : "Heart rate of the day with your logged times, touch to read them");
        hr.addView(dayChart, Ui.sized(c, -1, 140));
        View during = LifeCard.during(c, d, line, dayLife, dh.avg);
        if (during != null) hr.addView(during);
        String fromOther = d.merged == null ? null : app.openring.core.MainDevice.heartLine(d.merged, d.zone);
        if (fromOther != null) {
            hr.addView(Ui.gap(c, 4));
            hr.addView(Ui.text(c, fromOther, 12, Ui.OXY, Ui.REGULAR));
            hr.addView(Ui.text(c, Explain.MAIN_FILLED, 12, Ui.TEXT_3, Ui.REGULAR));
        }
        if (!ring) {
            root.addView(hr);
            // resting and day heart rate over 30 days and cardio capacity from the watch (owner's report of 13 November)
            HistoryViews.body(c, root, d, Prefs.of(c).age());
            root.addView(DeviceViews.needCard(c, app.openring.core.Start.NIGHT_TITLE,
                    HistoryViews.watch(d) ? Explain.BODY_NEEDS_RING : app.openring.core.Start.NIGHT_TEXT, false));
            if (d.periodShown && d.periods != null) {
                // without a ring this is the only temperature chart (drip's mouth temperatures), so it stays next to the cycles
                root.addView(PeriodAnalysis.cycles(c, d));
                if (!d.periods.periods.isEmpty()) root.addView(PeriodAnalysis.accuracy(c, d));
                if (!d.periods.periods.isEmpty()) root.addView(PeriodAnalysis.temperature(c, d));
            }
            return root;
        }
        hr.addView(Ui.gap(c, 10));
        TextView live = Ui.button(c, "Measure live heart rate and HRV", Ui.HEART, false);
        live.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                nav.live(false);
            }
        });
        hr.addView(live, Ui.matchWrap());
        hr.addView(Ui.gap(c, 8));
        TextView ox = Ui.button(c, "Measure blood oxygen now", Ui.OXY, false);
        ox.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // the same way as the heart rate button, so demo mode never reaches the ring (issue #185)
                nav.live(true);
            }
        });
        hr.addView(ox, Ui.matchWrap());
        root.addView(hr);

        JSONObject radar = day == null ? null : day.optJSONObject("radar");
        LinearLayout rc = Ui.card(c);
        rc.addView(Ui.caption(c, "Symptom radar"));
        if (radar == null || !radar.optBoolean("available")) {
            rc.addView(Ui.body(c, "Needs seven nights of history. It watches skin temperature, resting heart rate, HRV and breathing for changes from your normal."));
        } else {
            int dec = radar.optInt("decision");
            rc.addView(Ui.text(c, radar.optString("status"), 20, dec == 0 ? Ui.GOOD : Ui.WARN, Ui.LIGHT));
            JSONObject mk = radar.optJSONObject("markers");
            Iterator<String> it = mk == null ? null : mk.keys();
            while (it != null && it.hasNext()) {
                String k = it.next();
                JSONArray a = mk.optJSONArray(k);
                if (a == null || a.length() < 4) continue;
                rc.addView(Ui.gap(c, 8));
                LinearLayout top = Ui.hbox(c);
                top.addView(Ui.text(c, k, 14, Ui.TEXT, Ui.REGULAR), Ui.weight(1));
                boolean flagged = a.optDouble(3) > 0;
                top.addView(Ui.text(c, Texts.radar(k, a.optDouble(0), Json.d(day, "temp_dev"), Locale.getDefault()) + (flagged ? "  unusual" : ""), 13, flagged ? Ui.WARN : Ui.TEXT_2, Ui.REGULAR));
                rc.addView(top);
                rc.addView(new Charts.RangeGauge(c, a.optDouble(0), a.optDouble(1), a.optDouble(2), flagged), Ui.sized(c, -1, 18));
            }
            rc.addView(Ui.gap(c, 6));
            rc.addView(Ui.text(c, "That night's values; skin temperature is the change from your usual. The bar under each is your normal range. "
                    + "A wellness signal compared with your own recent nights, not a diagnosis.", 11, Ui.TEXT_3, Ui.REGULAR));
        }
        root.addView(rc);

        LinearLayout vo = Ui.card(c);
        vo.addView(Ui.caption(c, "Cardio capacity (estimate)"));
        // only the heart rate estimate the text names, and only a value a person can have (issue #116)
        double v = Json.d(day, "vo2max"), shown = app.openring.core.analysis.Wellness.vo2maxShown(v);
        if (!Double.isNaN(shown)) vo.addView(Ui.text(c, Ui.fmt(shown, 0) + " ml/kg/min", 24, Ui.TEXT, Ui.LIGHT));
        vo.addView(Ui.body(c, Explain.vo2max(v, d.night != null)));
        vo.addView(Ui.gap(c, 4));
        vo.addView(Ui.text(c, Explain.VO2MAX, 12, Ui.TEXT_3, Ui.REGULAR));
        root.addView(vo);

        root.addView(infoCard(c, "Night time measurements", Explain.NIGHT_SIGNALS));
        root.addView(chartCard(c, "Resting heart rate, 30 days", new Charts.LineChart(c, daysSeries(d, "rhr", 30), Double.NaN, Double.NaN, Ui.HEART).daily(d.end(30), 30).pick(d.date).unit(" bpm"), null));
        root.addView(chartCard(c, "HRV, 30 days", new Charts.LineChart(c, daysSeries(d, "hrv", 30), Double.NaN, Double.NaN, Ui.READY).daily(d.end(30), 30).pick(d.date).unit(" ms"), null));
        root.addView(chartCard(c, "Breathing rate, 30 days", new Charts.LineChart(c, daysSeries(d, "breath", 30), Double.NaN, Double.NaN, Ui.OXY).daily(d.end(30), 30).pick(d.date).unit("/min"), null));
        root.addView(chartCard(c, "Blood oxygen, 30 days", new Charts.LineChart(c, daysSeries(d, "spo2", 30), Double.NaN, Double.NaN, Ui.OXY).daily(d.end(30), 30).pick(d.date).range(88, 100).unit("%"), null));
        // with the period tracker and a logged period, the one temperature chart carries the cycle (owner's feedback of
        // 11 November: no second temperature chart at the end of Body); without it the chart stays as it was
        if (d.periodShown && d.periods != null && !d.periods.periods.isEmpty()) root.addView(PeriodAnalysis.temperature(c, d));
        else root.addView(chartCard(c, "Temperature deviation, 30 days", new Charts.LineChart(c, daysSeries(d, "temp_dev", 30), Double.NaN, Double.NaN, Ui.TEMP).daily(d.end(30), 30).pick(d.date).empty("Appears after 3 nights, it compares with your usual").range(-1.5, 1.5).reference(0).noFill().signed().unit(" \u00b0C"), null));
        // the period tracker's analysis at the end (issue #252, phase 1a2): the cycles over time
        if (d.periodShown && d.periods != null) {
            root.addView(PeriodAnalysis.cycles(c, d));
            // how close each prediction method was on these cycles (issue #383)
            if (!d.periods.periods.isEmpty()) root.addView(PeriodAnalysis.accuracy(c, d));
        }
        // the life factors logged on Today, as a month (issue #292): the evidence itself
        root.addView(LifeCard.body(c, d));
        // how the nights went after each factor, for you (issue #292, phase 2); only with a ring
        View effects = LifeCard.effects(c, d);
        if (effects != null) root.addView(effects);
        return root;
    }

    // ======================================================================= shared

    /** The newest readings from the last sync, and whether the ring looks worn. */
    static View rightNow(Context c, app.openring.data.RightNow now) {
        LinearLayout card = Ui.card(c);
        card.addView(Ui.caption(c, "Latest readings from the ring"));
        if (now == null) return card;
        String wear = now.worn == 1 ? "On your finger" : now.worn == 0 ? "Not on a finger" : "Unknown, sync to check";
        card.addView(Ui.gap(c, 4));
        card.addView(Ui.text(c, wear, 18, now.worn == 0 ? Ui.WARN : now.worn == 1 ? Ui.GOOD : Ui.TEXT_2, Ui.LIGHT));
        if (now.worn == 0) {
            card.addView(Ui.body(c, String.format(java.util.Locale.getDefault(),
                    "The ring's sensor read %.1f \u00b0C at %s, room temperature. It only measures heart rate, temperature and blood oxygen "
                            + "while worn snugly, not on the charger or a table.", now.skinTemp, Charts.clock(now.skinTempAt))));
        }
        card.addView(Ui.statRow(c,
                Ui.stat(c, "Heart rate", Ui.fmt(now.hr, 0), "bpm", Ui.HEART),
                Ui.stat(c, "Sensor temp", Ui.fmt(now.skinTemp, 1), "\u00b0C", Ui.TEMP),
                Ui.stat(c, "Blood oxygen", Ui.fmt(now.spo2, 0), "%", Ui.OXY)));
        StringBuilder when = new StringBuilder("Heart rate is the newest reading. Sensor temp is the ring's own reading, lower than body "
                + "temperature (room temperature when not worn). Blood oxygen is the share of oxygen in your blood. ");
        if (!Double.isNaN(now.hrAt)) when.append("Heart rate at ").append(Charts.clock(now.hrAt))
                .append(app.openring.core.analysis.ClockChange.repeatNote(java.time.ZoneId.systemDefault(), now.hrAt)).append(". ");
        if (!Double.isNaN(now.skinTempAt)) when.append("Temperature at ").append(Charts.clock(now.skinTempAt))
                .append(app.openring.core.analysis.ClockChange.repeatNote(java.time.ZoneId.systemDefault(), now.skinTempAt)).append(". ");
        if (!Double.isNaN(now.spo2At)) when.append("Blood oxygen at ").append(Charts.clock(now.spo2At))
                .append(app.openring.core.analysis.ClockChange.repeatNote(java.time.ZoneId.systemDefault(), now.spo2At)).append(". ");
        when.append("The ring measures on its own schedule, every few minutes when you are still. Sync to update.");
        card.addView(Ui.text(c, when.toString(), 12, Ui.TEXT_3, Ui.REGULAR));
        return card;
    }

    static TS daysSeries(DayData d, String field, int n) {
        return app.openring.data.DaySeries.of(d.end(n), d.chartSeries(field, n));
    }

    static View hero(Context c, double score, String label, int color, String sub) {
        return hero(c, score, label, color, sub, null);
    }

    /**
     * As above with a small line under it, null for none: where a score without a ring comes from, or the watch's version of a
     * ring's score (issue #379).
     */
    static View hero(Context c, double score, String label, int color, String sub, String note) {
        return hero(c, score, label, color, null, sub, note);
    }

    /** The key of Activity's note on how many days count (its text changes with the count, so it needs a name). */
    static final String ACTIVITY_DAYS_KEY = "activity days";

    /** Under the time asleep (issue #409): what Details says about Total sleep. */
    static final String TOTAL_SLEEP_NOTE = "Time asleep, without the time awake in bed";

    /**
     * As above with a big line under the verdict, null for none: the Sleep page's time asleep, "7h 12m asleep" (issue #409),
     * as big as the tiles on Today and in the score's colour.
     */
    static View hero(Context c, double score, String label, int color, String big, String sub, String note) {
        LinearLayout card = Ui.card(c);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        Charts.ScoreRing ring = new Charts.ScoreRing(c, score, label, color, true);
        card.addView(ring, new LinearLayout.LayoutParams(Ui.dp(c, 190), Ui.dp(c, 190)));
        TextView v = Ui.text(c, Double.isNaN(score) ? "" : Scores.verdict((int) score), 18, Ui.scoreColor(score, color), Ui.MEDIUM);
        v.setGravity(Gravity.CENTER);
        card.addView(v);
        if (big != null) {
            TextView b = Ui.text(c, big, 24, color, Ui.MEDIUM);
            b.setGravity(Gravity.CENTER);
            b.setPadding(Ui.dp(c, 8), Ui.dp(c, 6), Ui.dp(c, 8), 0);
            card.addView(b);
        }
        TextView s = Ui.body(c, sub);
        s.setGravity(Gravity.CENTER);
        s.setPadding(Ui.dp(c, 8), Ui.dp(c, 4), Ui.dp(c, 8), 0);
        card.addView(s);
        if (note != null) {
            TextView n = Ui.text(c, note, 12, Ui.TEXT_3, Ui.REGULAR);
            n.setGravity(Gravity.CENTER);
            n.setPadding(Ui.dp(c, 8), Ui.dp(c, 4), Ui.dp(c, 8), 0);
            card.addView(n);
        }
        // a tile like every other (owner's wish of 18 November): folded it shows a small dial with the score and next to it the
        // word and the big line ("Optimal, 7h 28m asleep", owner's wish of 21 November, #411's time asleep); without a score no
        // dial, the big line, else the line under it
        Tiles.name(card, "score", label + " score", app.openring.core.Layout.dialSummary(score, big, sub));
        return Tiles.dials(card, new double[] {score}, new int[] {color}, new String[] {label});
    }

    static View contributors(Context c, JSONObject score, int color, String title) {
        return contributors(c, score, color, title, null);
    }

    /**
     * The contributor rows. With the day, the temperature row shows the day's stored change exactly as the
     * "Temperature vs usual" card does, with the phone's decimal sign, also for days analysed before the
     * stored detail was built that way (issue #163).
     */
    static View contributors(Context c, JSONObject score, int color, String title, JSONObject day) {
        return contributors(c, score, color, title, day, null);
    }

    /**
     * As above; with the night, the efficiency row shows the night's efficiency worked out from its stored minutes,
     * as Details does, also for nights analysed before issue #107 (the row's score stays the stored one until the
     * night is analysed again).
     */
    static View contributors(Context c, JSONObject score, int color, String title, JSONObject day, JSONObject night) {
        LinearLayout card = Ui.card(c);
        card.addView(Ui.caption(c, title));
        JSONArray cs = score == null ? null : score.optJSONArray("contributors");
        if (cs == null || cs.length() == 0) {
            card.addView(Ui.body(c, "Not enough data yet"));
            return card;
        }
        double dev = Json.d(day, "temp_dev"), eff = nightEfficiency(night);
        // a score from the watch or the phone (issue #379) has texts of its own where the ring's do not fit
        boolean device = score.has("device"), watch = score.optInt("device", -1) == app.openring.core.MainDevice.WATCH;
        for (int i = 0; i < cs.length(); i++) {
            JSONObject o = cs.optJSONObject(i);
            String detail = o.optString("detail");
            if ("temperature".equals(o.optString("key")) && !detail.isEmpty() && !Double.isNaN(dev)) detail = signed(dev) + " \u00b0C";
            if ("efficiency".equals(o.optString("key")) && !detail.isEmpty() && !Double.isNaN(eff)) detail = Math.round(eff) + "%";
            String key = o.optString("key"), why = device ? Explain.ofDevice(key, watch) : null;
            card.addView(Ui.contributor(c, o.optString("label"), detail, o.optDouble("score"), color, why != null ? why : Explain.of(key)));
        }
        // folded (owner's wish of 18 November): the contributor that pulls the score down most, as its row rates it
        JSONObject low = null;
        for (int i = 0; i < cs.length(); i++) {
            JSONObject o = cs.optJSONObject(i);
            if (o != null && !Double.isNaN(o.optDouble("score")) && (low == null || o.optDouble("score") < low.optDouble("score"))) low = o;
        }
        if (low != null) Tiles.summary(card, "Lowest: " + low.optString("label") + ", " + Scores.rating(low.optDouble("score")).toLowerCase(Locale.getDefault()));
        return card;
    }

    /** The night's efficiency from its stored minutes (issue #107, {@link StageShare#efficiency}); NaN without a night. */
    static double nightEfficiency(JSONObject n) {
        if (n == null) return Double.NaN;
        return StageShare.efficiency(Json.d(n, "asleep_min"), Json.d(n, "in_bed_min"), Json.d(n, "efficiency"));
    }

    static View chartCard(Context c, String title, View chart, String foot) {
        LinearLayout card = Ui.card(c);
        card.addView(Ui.caption(c, title));
        card.addView(Ui.gap(c, 8));
        card.addView(chart, Ui.sized(c, -1, 140));
        if (foot != null) {
            card.addView(Ui.gap(c, 6));
            card.addView(Ui.text(c, foot, 12, Ui.TEXT_2, Ui.REGULAR));
        }
        return card;
    }
}
