import app.openring.core.analysis.SoundDetector;
import app.openring.core.analysis.SoundDetector.Clip;
import app.openring.core.analysis.SoundDetector.Gap;
import app.openring.core.analysis.SoundDetector.Mark;

import java.time.LocalDateTime;
import java.util.*;

/**
 * Sleep sounds (issue #380, phase 1a, {@code core/analysis/SoundDetector}) on made up audio, every sound made in code from a
 * seeded random generator (no recording): a quiet room and a steady fan find nothing; 14 known sounds are found within 0.1 s
 * with their kinds; snoring is grouped into one stretch; a cough and a talk like sound of the same length are told apart by
 * their zero crossings; the 60 clip limit keeps the loudest (and a night with a snoring stretch ends with exactly 60); each
 * clip belongs to the mark whose clip() it is; a lower start threshold finds a quieter sound; the 5 s before a sound also at
 * the very start of the night; digital silence gives a gap; the same audio in other piece sizes gives the same result. Run
 * with tests/run_tests.sh.
 */
public class SoundTest {
    static int passed, failed;

    static void check(String name, boolean ok) {
        if (ok) passed++;
        else {
            failed++;
            System.out.println("FAIL " + name);
        }
    }

    static void check(String name, boolean ok, Object info) {
        if (!ok) System.out.println("  info: " + info);
        check(name, ok);
    }

    static void eq(String name, Object got, Object want) {
        boolean ok = Objects.equals(got, want);
        if (!ok) System.out.println("  got <" + got + "> want <" + want + ">");
        check(name, ok);
    }

    static final int R = SoundDetector.RATE;
    static final double T0 = 1_790_000_000;

    public static void main(String[] args) {
        quiet();
        fan();
        known14();
        snoring();
        coughOrTalk();
        clipLimit();
        stretchClips();
        stretchAtLimit();
        clipMarks();
        threshold();
        equalPeaks();
        clipWindows();
        gaps();
        pieces();
        // phase 1b: the microphone test (owner's wish of 21 November), bedtime, retention, texts, WAV, demo tones, the ring
        micThreshold();
        micLevels();
        thresholdFromTest();
        usualTimes();
        keepChoices();
        remindSwitch();
        texts1b();
        wavFile();
        demoTones();
        audioRing();
        // phase 1c: the marks on the night timeline
        timeline1c();
        // phase 2: the nights that count per day, for Trends and the life factors
        nights2();
        // phase 2 in demo mode: the made up nights listened before last night (tutorial run, #533's Demo line)
        demoNights2();
        System.out.println("sound: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    // ------------------------------------------------------------------------------------- made up audio

    /** {@code seconds} of a quiet room: Gaussian noise of standard deviation {@code level} (30 is about -61 dB of full scale). */
    static double[] room(double seconds, double level, Random r) {
        double[] a = new double[(int) Math.round(seconds * R)];
        for (int i = 0; i < a.length; i++) a[i] = r.nextGaussian() * level;
        return a;
    }

    /** An envelope: {@code rise} s up, flat, {@code fall} s down, over {@code length} s. */
    static double env(double t, double length, double rise, double fall) {
        if (t < 0 || t > length) return 0;
        if (t < rise) return t / rise;
        if (t > length - fall) return (length - t) / fall;
        return 1;
    }

    /** Talking like: harmonics of a voice around 150 Hz, syllables at about 4 per second, never silent inside. */
    static void talk(double[] a, double at, double length, double amp, Random r) {
        double f0 = 120 + r.nextDouble() * 60, ph = r.nextDouble() * 6;
        int from = (int) Math.round(at * R), n = (int) Math.round(length * R);
        for (int i = 0; i < n && from + i < a.length; i++) {
            double t = i / (double) R;
            double syl = 0.65 + 0.35 * Math.sin(2 * Math.PI * 4 * t + ph);
            double v = Math.sin(2 * Math.PI * f0 * t) + 0.5 * Math.sin(2 * Math.PI * 2 * f0 * t) + 0.3 * Math.sin(2 * Math.PI * 3 * f0 * t);
            a[from + i] += amp * env(t, length, 0.03, 0.03) * syl * v / 1.8;
        }
    }

    /** Cough like: a burst of broadband noise, at full strength at once, fading, cut off at {@code length}. */
    static void cough(double[] a, double at, double length, double amp, Random r) {
        int from = (int) Math.round(at * R), n = (int) Math.round(length * R);
        for (int i = 0; i < n && from + i < a.length; i++) {
            double t = i / (double) R;
            double e = Math.min(1, t / 0.01) * Math.exp(-t / 0.4) * env(t, length, 0.001, 0.02);
            a[from + i] += amp * e * r.nextGaussian() * 0.6;
        }
    }

    /** A low thud of the same shape as a cough (sharp start, short), but a 200 Hz tone: few zero crossings. */
    static void thud(double[] a, double at, double length, double amp) {
        int from = (int) Math.round(at * R), n = (int) Math.round(length * R);
        for (int i = 0; i < n && from + i < a.length; i++) {
            double t = i / (double) R;
            double e = Math.min(1, t / 0.01) * Math.exp(-t / 0.4) * env(t, length, 0.001, 0.02);
            a[from + i] += amp * e * Math.sin(2 * Math.PI * 200 * t);
        }
    }

    /** A snore: a rumble around 90 Hz with a slow rise and fall. */
    static void snore(double[] a, double at, double length, double amp, Random r) {
        int from = (int) Math.round(at * R), n = (int) Math.round(length * R);
        double f = 80 + r.nextDouble() * 20;
        for (int i = 0; i < n && from + i < a.length; i++) {
            double t = i / (double) R;
            double v = Math.sin(2 * Math.PI * f * t) + 0.4 * Math.sin(2 * Math.PI * 2 * f * t + 1) + 0.05 * r.nextGaussian();
            a[from + i] += amp * env(t, length, 0.25, 0.25) * v / 1.4;
        }
    }

    static short[] pcm(double[] a) {
        short[] s = new short[a.length];
        for (int i = 0; i < a.length; i++) s[i] = (short) Math.max(-32768, Math.min(32767, Math.round(a[i])));
        return s;
    }

    static SoundDetector run(short[] s, int piece) {
        SoundDetector d = new SoundDetector(T0);
        for (int i = 0; i < s.length; i += piece) d.feed(s, i, Math.min(piece, s.length - i));
        d.finish();
        return d;
    }

    static SoundDetector run(double[] a) {
        return run(pcm(a), SoundDetector.FRAME);
    }

    // ------------------------------------------------------------------------------------- tests

    static void quiet() {
        SoundDetector d = run(room(600, 30, new Random(1)));
        check("a quiet room for 10 minutes: no sound, no clip, no gap", d.marks().isEmpty() && d.clips().isEmpty() && d.gaps().isEmpty(), d.marks());
        check("the floor of a quiet room is about -61 dB", Math.abs(d.floor() - -61) < 2, d.floor());
        SoundDetector none = new SoundDetector(T0);
        none.finish();
        check("no audio at all: nothing, and the floor is not known", none.marks().isEmpty() && none.gaps().isEmpty() && Double.isNaN(none.floor()));
    }

    static void fan() {
        Random r = new Random(2);
        double[] a = room(600, 300, r);
        for (int i = 0; i < a.length; i++) a[i] += 400 * Math.sin(2 * Math.PI * 100 * i / (double) R);
        SoundDetector d = run(a);
        check("a steady fan with a hum for 10 minutes: no sound", d.marks().isEmpty() && d.clips().isEmpty(), d.marks());
        // a fan switched on in a quiet room: one sound at the switch, then the floor follows within the minute and nothing more
        double[] b = room(300, 30, new Random(3));
        Random q = new Random(4);
        for (int i = 60 * R; i < b.length; i++) b[i] += q.nextGaussian() * 300;
        SoundDetector e = run(b);
        List<Mark> m = e.marks();
        check("a fan switched on: one long sound from its start, ended once the floor followed it, nothing after", m.size() == 1
                && Math.abs(m.get(0).start - (T0 + 60)) < 0.1 && m.get(0).stop - m.get(0).start > 20 && m.get(0).stop - m.get(0).start < 61, m);
    }

    /** 14 sounds (talking, coughs, thuds) at known times, each more than 7 s from the next, in a quiet room. */
    static void known14() {
        Random r = new Random(5);
        double[] a = room(260, 30, r);
        double[][] truth = new double[14][];
        String[] kinds = new String[14];
        double at = 8.37;
        for (int i = 0; i < 14; i++) {
            int kind = i % 3;
            double len = kind == 0 ? 1.5 + r.nextDouble() * 4 : kind == 1 ? 0.35 + r.nextDouble() * 0.3 : 0.4 + r.nextDouble() * 0.3;
            double amp = 2000 + r.nextDouble() * 6000;
            if (kind == 0) talk(a, at, len, amp, r);
            else if (kind == 1) cough(a, at, len, amp, r);
            else thud(a, at, len, amp);
            truth[i] = new double[] {T0 + at, T0 + at + len};
            kinds[i] = kind == 1 ? SoundDetector.COUGH : SoundDetector.TALK;
            at += len + 8 + r.nextDouble() * 6;
        }
        SoundDetector d = run(a);
        List<Mark> m = d.marks();
        check("14 made up sounds: 14 found, nothing else", m.size() == 14, m);
        int within = 0, kindsRight = 0;
        for (int i = 0; i < Math.min(14, m.size()); i++) {
            if (Math.abs(m.get(i).start - truth[i][0]) <= 0.1 && Math.abs(m.get(i).stop - truth[i][1]) <= 0.1) within++;
            else System.out.println("  sound " + i + " " + m.get(i) + " truth " + truth[i][0] + "-" + truth[i][1]);
            if (m.get(i).kind.equals(kinds[i])) kindsRight++;
        }
        eq("each of the 14 starts and ends within 0.1 s of where it was put", within, 14);
        eq("each of the 14 has its kind (cough like, or talking or other sound)", kindsRight, 14);
        check("no snoring among sounds 8 s or more apart", d.stretches().isEmpty());
        boolean peaks = true;
        for (Mark x : m) peaks &= x.peak < 0 && x.peak > -40 && x.sounds == 1;
        check("each sound's peak is in dB of full scale, louder than the room", peaks, m);
        eq("14 clips, one for each sound", d.clips().size(), 14);
    }

    static void snoring() {
        Random r = new Random(6);
        double[] a = room(200, 30, r);
        talk(a, 10, 2, 4000, r);
        double at = 30;
        double first = T0 + at, last = 0;
        for (int i = 0; i < 12; i++) {
            double len = 1.4 + r.nextDouble() * 0.4;
            snore(a, at, len, 3000 + r.nextDouble() * 800, r);
            last = T0 + at + len;
            at += 3.8 + r.nextDouble() * 0.8;
        }
        talk(a, at + 15, 3, 4000, r);
        SoundDetector d = run(a);
        List<Mark> s = d.stretches();
        check("12 snores about 4 s apart: one snoring stretch of 12 sounds", s.size() == 1 && s.get(0).sounds == 12, d.marks());
        if (s.size() == 1) {
            check("the stretch runs from the first snore to the end of the last (within 0.3 s)", Math.abs(s.get(0).start - first) < 0.3
                    && Math.abs(s.get(0).stop - last) < 0.3, s.get(0));
            check("the stretch's minutes", Math.abs(s.get(0).minutes() - (last - first) / 60) < 0.01, s.get(0).minutes());
            check("the stretch keeps one clip, of its loudest snore", s.get(0).clip() != null && Math.abs(s.get(0).clip().peak - s.get(0).peak) < 1e-9, s.get(0).clip());
        }
        check("talking before and after stays apart: 3 marks, 3 clips", d.marks().size() == 3 && d.clips().size() == 3, d.marks());
        // two sounds in that rhythm are not snoring yet
        double[] b = room(60, 30, new Random(7));
        snore(b, 10, 1.5, 3000, r);
        snore(b, 14, 1.5, 3000, r);
        SoundDetector two = run(b);
        check("two snore like sounds only: two marks of talking or other sound", two.stretches().isEmpty() && two.marks().size() == 2
                && two.marks().get(0).kind.equals(SoundDetector.TALK), two.marks());
        // the rhythm broken: a sound 10 s later, one much louder, one much longer
        double[] c = room(120, 30, new Random(8));
        snore(c, 10, 1.5, 3000, r);
        snore(c, 14, 1.5, 3000, r);
        snore(c, 24, 1.5, 3000, r); // 10 s after the one before
        snore(c, 50, 1.5, 3000, r);
        snore(c, 54, 1.5, 9000, r); // about 9.5 dB louder
        snore(c, 58, 1.5, 3000, r);
        snore(c, 80, 1.5, 3000, r);
        snore(c, 84, 3.4, 3000, r); // more than twice as long
        snore(c, 90, 1.5, 3000, r);
        snore(c, 100, 0.4, 3000, r);
        snore(c, 101.7, 0.4, 3000, r); // 1.7 s after the one before: too fast
        snore(c, 103.4, 0.4, 3000, r);
        SoundDetector broken = run(c);
        check("the rhythm broken by a long pause, a much louder or a much longer sound: no stretch", broken.stretches().isEmpty()
                && broken.marks().size() == 12, broken.marks());
    }

    static void coughOrTalk() {
        Random r = new Random(9);
        double[] a = room(60, 30, r);
        cough(a, 10, 0.5, 6000, r);
        thud(a, 30, 0.5, 6000);
        SoundDetector d = run(a);
        List<Mark> m = d.marks();
        check("the same short, sharp shape: noise like is a cough, a low tone is talking or other sound", m.size() == 2
                && m.get(0).kind.equals(SoundDetector.COUGH) && m.get(1).kind.equals(SoundDetector.TALK), m);
        // noise like but long (2 s): not a cough
        double[] b = room(60, 30, r);
        cough(b, 10, 2.0, 6000, r);
        for (int i = 10 * R; i < 12 * R; i++) b[i] += r.nextGaussian() * 3000;
        SoundDetector e = run(b);
        check("noise like but 2 s long: talking or other sound", e.marks().size() == 1 && e.marks().get(0).kind.equals(SoundDetector.TALK), e.marks());
        // noise like and short, but growing to its loudest late (no sharp start): not a cough
        double[] g = room(60, 30, r);
        for (int i = 0; i < (int) (0.9 * R); i++) g[10 * R + i] += r.nextGaussian() * 6000 * Math.min(1, i / (0.6 * R)) * env(i / (double) R, 0.9, 0.001, 0.02);
        SoundDetector h = run(g);
        check("noise like and short, loudest only after 0.6 s: talking or other sound", h.marks().size() == 1 && h.marks().get(0).kind.equals(SoundDetector.TALK), h.marks());
    }

    static void clipLimit() {
        Random r = new Random(10);
        int n = 80;
        double[] a = room(12 * n + 20, 30, r);
        double[] amps = new double[n];
        List<Integer> order = new ArrayList<Integer>();
        for (int i = 0; i < n; i++) {
            amps[i] = 800 + i * 150; // all different
            order.add(i);
        }
        Collections.shuffle(order, new Random(11));
        double[] starts = new double[n];
        for (int k = 0; k < n; k++) {
            int i = order.get(k);
            starts[i] = 10 + 12 * k;
            talk(a, starts[i], 1.5, amps[i], r);
        }
        short[] s = pcm(a);
        SoundDetector d = new SoundDetector(T0);
        Set<Double> saved = new HashSet<Double>();
        boolean neverBoth = true;
        for (int i = 0; i < s.length; i += 4000) {
            d.feed(s, i, Math.min(4000, s.length - i));
            for (Clip c : d.takeReady()) neverBoth &= saved.add(c.sound);
            for (Clip c : d.takeDropped()) neverBoth &= saved.remove(c.sound);
        }
        d.finish();
        for (Clip c : d.takeReady()) saved.add(c.sound);
        for (Clip c : d.takeDropped()) saved.remove(c.sound);
        Set<Double> loudest = new HashSet<Double>();
        for (int i = n - SoundDetector.MAX_CLIPS; i < n; i++) loudest.add(T0 + starts[i]);
        Set<Double> kept = new HashSet<Double>();
        for (Clip c : d.clips()) kept.add(c.sound);
        check("80 sounds: 80 marks, 60 clips kept", d.marks().size() == n && d.clips().size() == SoundDetector.MAX_CLIPS, d.marks().size() + " " + d.clips().size());
        // the starts are found to the frame, so compare by the nearest put sound
        Set<Double> keptNear = new HashSet<Double>();
        for (double k : kept) for (double l : loudest) if (Math.abs(k - l) < 0.1) keptNear.add(l);
        eq("the 60 kept are the 60 loudest", keptNear.size(), SoundDetector.MAX_CLIPS);
        check("what the caller saved minus what it was told to delete is exactly the kept clips, never saved twice", neverBoth && saved.equals(kept), saved.size());
        int withClip = 0;
        for (Mark m : d.marks()) if (m.clip() != null) withClip++;
        eq("60 marks have a clip, 20 keep only their mark", withClip, SoundDetector.MAX_CLIPS);
    }

    /** A stretch keeps its loudest snore's clip, also when a later one is louder; the clip limit can take it. */
    static void stretchClips() {
        Random r = new Random(17);
        double[] a = room(80, 30, r);
        double amp = 2000;
        for (int i = 0; i < 8; i++) {
            snore(a, 10 + 4 * i, 1.5, amp, r);
            amp *= 1.25; // about 2 dB louder each time
        }
        short[] s = pcm(a);
        SoundDetector d = new SoundDetector(T0);
        Set<Double> saved = new HashSet<Double>();
        int droppedAfterReady = 0;
        for (int i = 0; i < s.length; i += 512) {
            d.feed(s, i, 512);
            for (Clip c : d.takeReady()) saved.add(c.sound);
            for (Clip c : d.takeDropped()) {
                saved.remove(c.sound);
                droppedAfterReady++;
            }
        }
        d.finish();
        for (Clip c : d.takeReady()) saved.add(c.sound);
        for (Clip c : d.takeDropped()) saved.remove(c.sound);
        List<Mark> st = d.stretches();
        check("8 snores, each louder: one stretch whose clip is its last (loudest) snore's", st.size() == 1 && st.get(0).sounds == 8 && st.get(0).clip() != null
                && Math.abs(st.get(0).clip().sound - (T0 + 38)) < 0.1, st);
        check("the louder ones replaced the stretch's clip, the replaced ones handed back for deleting", droppedAfterReady >= 2 && saved.size() == 1
                && d.clips().size() == 1, droppedAfterReady + " " + saved);
        // a quiet stretch after 60 louder sounds: the limit takes its clips, the mark stays without one
        double[] b = room(12 * 60 + 80, 30, r);
        for (int i = 0; i < 60; i++) talk(b, 10 + 12 * i, 1.5, 6000, r);
        for (int i = 0; i < 6; i++) snore(b, 12 * 60 + 20 + 4 * i, 1.5, 800, r);
        SoundDetector e = run(b);
        List<Mark> qs = e.stretches();
        check("a quiet stretch when 60 louder clips are kept: the stretch is marked, without a clip; the 60 stay", qs.size() == 1 && qs.get(0).clip() == null
                && e.clips().size() == 60 && e.marks().size() == 61, qs);
    }

    /**
     * A full night with a snoring stretch ends with exactly 60 clips (code review of ee03389 on #420): the first two snores of
     * a row are not yet a stretch, and their clips must not push out kept clips that the stretch then leaves empty; a louder
     * snore replacing the stretch's clip at exactly 60 gives up the old one, not an unrelated clip.
     */
    static void stretchAtLimit() {
        for (int talks : new int[] {59, 70}) {
            Random r = new Random(30 + talks);
            double[] a = room(12 * talks + 80, 30, r);
            for (int i = 0; i < talks; i++) talk(a, 10 + 12 * i, 1.5, 1500 + 60 * i, r);
            double amp = 3000;
            for (int i = 0; i < 8; i++) {
                snore(a, 12 * talks + 20 + 4 * i, 1.5, amp, r);
                amp *= 1.12; // about 1 dB louder each time, so the stretch's clip moves on
            }
            short[] s = pcm(a);
            SoundDetector d = new SoundDetector(T0);
            Set<Double> saved = new HashSet<Double>();
            boolean neverBoth = true;
            for (int i = 0; i < s.length; i += 512) {
                d.feed(s, i, Math.min(512, s.length - i));
                for (Clip c : d.takeReady()) neverBoth &= saved.add(c.sound);
                for (Clip c : d.takeDropped()) neverBoth &= saved.remove(c.sound);
            }
            d.finish();
            for (Clip c : d.takeReady()) neverBoth &= saved.add(c.sound);
            for (Clip c : d.takeDropped()) neverBoth &= saved.remove(c.sound);
            List<Mark> st = d.stretches();
            check(talks + " talking sounds and a stretch of 8 snores: one stretch, " + (talks + 1) + " marks", st.size() == 1 && st.get(0).sounds == 8
                    && d.marks().size() == talks + 1, d.marks().size() + " " + st);
            eq(talks + " talking sounds and a stretch of 8 snores: exactly 60 clips at the end of the night", d.clips().size(), SoundDetector.MAX_CLIPS);
            check(talks + " talking sounds and a stretch: the stretch keeps its loudest snore's clip", st.size() == 1 && st.get(0).clip() != null
                    && Math.abs(st.get(0).clip().peak - st.get(0).peak) < 1e-9, st);
            Set<Double> kept = new HashSet<Double>();
            for (Clip c : d.clips()) kept.add(c.sound);
            check(talks + " talking sounds and a stretch: saved minus deleted is exactly the kept clips", neverBoth && saved.equals(kept), saved.size() + " " + kept.size());
            int withClip = 0;
            for (Mark m : d.marks()) if (m.clip() != null) withClip++;
            eq(talks + " talking sounds and a stretch: 60 marks have a clip", withClip, SoundDetector.MAX_CLIPS);
        }
        // two loud sounds in the snoring rhythm after 60 quieter ones: the row stays two single sounds, and only then do their
        // clips push out the two quietest
        Random r = new Random(40);
        double[] b = room(12 * 60 + 60, 30, r);
        for (int i = 0; i < 60; i++) talk(b, 10 + 12 * i, 1.5, 1500 + 60 * i, r);
        snore(b, 12 * 60 + 20, 1.5, 9000, r);
        snore(b, 12 * 60 + 24, 1.5, 9000, r);
        SoundDetector e = new SoundDetector(T0);
        short[] s = pcm(b);
        Set<Double> saved = new HashSet<Double>();
        int most = 0;
        for (int i = 0; i < s.length; i += 512) {
            e.feed(s, i, Math.min(512, s.length - i));
            for (Clip c : e.takeReady()) saved.add(c.sound);
            for (Clip c : e.takeDropped()) saved.remove(c.sound);
            most = Math.max(most, e.clips().size());
        }
        e.finish();
        for (Clip c : e.takeReady()) saved.add(c.sound);
        for (Clip c : e.takeDropped()) saved.remove(c.sound);
        List<Mark> m = e.marks();
        boolean twoLoudKept = m.size() == 62 && m.get(60).clip() != null && m.get(61).clip() != null;
        boolean quietestGone = m.size() == 62 && m.get(0).clip() == null && m.get(1).clip() == null;
        check("60 sounds and then two louder ones in the snoring rhythm: 62 marks, 60 clips, the two louder kept, the two quietest given up",
                e.clips().size() == SoundDetector.MAX_CLIPS && twoLoudKept && quietestGone && e.stretches().isEmpty(), e.clips().size() + " " + m.size());
        check("while the row was undecided there were never more than 62 clips, and saved minus deleted is the kept clips", most <= SoundDetector.MAX_CLIPS + 2
                && saved.size() == SoundDetector.MAX_CLIPS, most + " " + saved.size());
    }

    /**
     * Which mark a clip belongs to (code review of ee03389 on #420): the mark whose clip() it is. Clip.sound lies between that
     * mark's start and stop; for a stretch it is the loudest snore's start, not the stretch's. A cough between two snores is
     * its own mark inside the stretch's start and stop, so time alone would not find the mark.
     */
    static void clipMarks() {
        Random r = new Random(41);
        double[] a = room(80, 30, r);
        double amp = 2500;
        for (int i = 0; i < 5; i++) {
            snore(a, 10 + 6 * i, 1.5, amp, r);
            amp *= 1.15; // the loudest is the last
        }
        cough(a, 13, 0.4, 6000, r); // between the snores at 10 and 16
        talk(a, 55, 2, 4000, r);
        SoundDetector d = run(a);
        List<Mark> m = d.marks();
        List<Mark> st = d.stretches();
        check("5 snores with a cough among them: one stretch of 5, the cough and the talking are their own marks", st.size() == 1 && st.get(0).sounds == 5
                && m.size() == 3 && m.get(1).kind.equals(SoundDetector.COUGH) && m.get(2).kind.equals(SoundDetector.TALK), m);
        if (st.size() != 1 || m.size() != 3) return;
        Mark stretch = st.get(0), coughMark = m.get(1);
        check("the cough lies inside the stretch's start and stop", coughMark.start > stretch.start && coughMark.stop < stretch.stop, coughMark + " " + stretch);
        Clip sc = stretch.clip();
        check("the stretch's clip is its loudest (last) snore's: clip.sound is that snore's start, inside the stretch, not its start", sc != null
                && Math.abs(sc.sound - (T0 + 34)) < 0.1 && sc.sound > stretch.start + 1 && sc.sound <= stretch.stop, sc + " " + stretch);
        boolean each = true;
        for (Clip c : d.clips()) {
            int owners = 0;
            for (Mark x : m) if (x.clip() == c) {
                owners++;
                each &= c.sound >= x.start - 1e-9 && c.sound <= x.stop + 1e-9;
            }
            each &= owners == 1;
        }
        check("each kept clip is the clip of exactly one mark, and its sound lies between that mark's start and stop", each && d.clips().size() == 3, d.clips());
        check("the cough's clip is the cough mark's, though the stretch's start and stop also hold its sound", coughMark.clip() != null
                && coughMark.clip().sound == coughMark.start && coughMark.clip() != sc, coughMark.clip());
    }

    /** The start threshold is a constructor parameter (owner's wish on #380): 10 dB by default, lower finds quieter sounds. */
    static void threshold() {
        Random r = new Random(42);
        double[] a = room(60, 30, r);
        // a steady 300 Hz tone about 8 dB above the room: (30² + A²/2) / 30² = 10^0.8 gives A about 98
        for (int i = 30 * R; i < 32 * R; i++) a[i] += 98 * Math.sin(2 * Math.PI * 300 * (i - 30 * R) / (double) R);
        short[] s = pcm(a);
        SoundDetector def = run(s, 512);
        SoundDetector low = new SoundDetector(T0, 6);
        low.feed(s);
        low.finish();
        eq("the default start threshold is 10 dB", def.threshold(), 10.0);
        check("a sound about 8 dB above the room: missed with the default 10 dB", def.marks().isEmpty(), def.marks());
        check("the same sound with a threshold of 6 dB: found, at its start, with a clip", low.marks().size() == 1 && Math.abs(low.marks().get(0).start - (T0 + 30)) < 0.1
                && Math.abs(low.marks().get(0).stop - (T0 + 32)) < 0.1 && low.clips().size() == 1, low.marks());
        SoundDetector ten = new SoundDetector(T0, SoundDetector.ABOVE_DB);
        ten.feed(s);
        ten.finish();
        check("a threshold of 10 given is the same as the default", describe(ten).equals(describe(def)));
        boolean refused = true;
        for (double bad : new double[] {0, -3, Double.NaN, Double.POSITIVE_INFINITY}) {
            try {
                new SoundDetector(T0, bad);
                refused = false;
            } catch (IllegalArgumentException expected) {
                // fine
            }
        }
        check("a threshold of 0, below 0, not a number or infinite is refused", refused);
    }

    /** Clips of exactly the same loudness at the limit: the newest is the one given up. */
    static void equalPeaks() {
        int n = 61, step = 375 * SoundDetector.FRAME; // 12 s, whole frames, so every sound is the same samples
        short[] s = new short[step * (n + 1)];
        for (int i = 0; i < s.length; i++) s[i] = (short) Math.round(30 * Math.sin(2 * Math.PI * i / 128.0));
        for (int k = 0; k < n; k++) {
            int from = step * (k + 1) - 100 * SoundDetector.FRAME;
            for (int i = 0; i < 48 * SoundDetector.FRAME; i++) s[from + i] = (short) Math.round(4000 * Math.sin(2 * Math.PI * i / 64.0));
        }
        SoundDetector d = run(s, 4096);
        Set<Double> peaks = new HashSet<Double>();
        for (Mark m : d.marks()) peaks.add(m.peak);
        double newest = d.marks().get(n - 1).start;
        boolean newestKept = false;
        for (Clip c : d.clips()) newestKept |= c.sound == newest;
        check("61 sounds of exactly the same loudness: 60 clips kept, the newest given up", d.marks().size() == n && peaks.size() == 1
                && d.clips().size() == 60 && !newestKept, peaks + " " + d.marks().size());
    }

    static void clipWindows() {
        Random r = new Random(12);
        double[] a = room(120, 30, r);
        talk(a, 1.0, 2, 4000, r);   // 1 s after the start of the night
        talk(a, 30, 2, 4000, r);
        talk(a, 60, 30, 4000, r);   // longer than a clip
        SoundDetector d = run(a);
        List<Clip> c = d.clips();
        check("three clips", c.size() == 3, c);
        if (c.size() != 3) return;
        check("a sound 1 s into the night: its clip starts at the night's start (the 5 s before, as far as there is audio)",
                c.get(0).start == T0 && Math.abs(c.get(0).stop - (T0 + 3 + 3)) < 0.1, c.get(0));
        check("a sound at 30 s: its clip from 5 s before to 3 s after", Math.abs(c.get(1).start - (T0 + 25)) < 0.1 && Math.abs(c.get(1).stop - (T0 + 35)) < 0.1, c.get(1));
        check("a sound of 30 s: its clip is 20 s from 5 s before it", Math.abs(c.get(2).start - (T0 + 55)) < 0.1 && Math.abs(c.get(2).stop - c.get(2).start - 20) < 1e-6, c.get(2));
        check("the 30 s sound is one mark of 30 s, talking or other sound", Math.abs(d.marks().get(2).stop - d.marks().get(2).start - 30) < 0.1
                && d.marks().get(2).kind.equals(SoundDetector.TALK), d.marks().get(2));
        // a sound going on at the end of the night: it ends there, its clip too
        double[] b = room(40, 30, new Random(13));
        talk(b, 35, 10, 4000, r);
        SoundDetector e = run(b);
        check("a sound cut off by the end of the night: one mark and one clip ending at the last sample", e.marks().size() == 1 && e.clips().size() == 1
                && Math.abs(e.clips().get(0).stop - (T0 + 40)) < 0.04 && Math.abs(e.marks().get(0).stop - (T0 + 40)) < 0.04, e.clips());
        // a clip is ready only once its window has passed: the caller needs only the last 20 s of audio
        short[] s = pcm(room(60, 30, new Random(14)));
        double[] t = new double[s.length];
        for (int i = 0; i < s.length; i++) t[i] = s[i];
        talk(t, 20, 2, 4000, r);
        s = pcm(t);
        SoundDetector f = new SoundDetector(T0);
        double readyAt = -1;
        for (int i = 0; i < s.length; i += 512) {
            f.feed(s, i, 512);
            if (readyAt < 0 && !f.takeReady().isEmpty()) readyAt = (i + 512) / (double) R;
        }
        check("the clip is handed out right after its window (sound end plus 3 s), not before", readyAt >= 25 - 0.05 && readyAt <= 25.2, readyAt);
    }

    static void gaps() {
        Random r = new Random(15);
        double[] a = room(60, 30, r);
        for (int i = 10 * R; i < 13 * R; i++) a[i] = 0;          // 3 s of digital silence
        for (int i = 20 * R + 77; i < 21 * R + 77; i++) a[i] = 0; // 1 s: too short
        for (int i = 50 * R + 5; i < a.length; i++) a[i] = 0;    // to the end
        short[] s = pcm(a);
        // noise rounds to 0 now and then: only stretches set to 0 above are long enough
        SoundDetector d = run(s, 1000);
        List<Gap> g = d.gaps();
        check("two gaps of digital silence (3 s, and the last 10 s), not the 1 s one", g.size() == 2, g);
        if (g.size() == 2) {
            check("the 3 s gap to the sample", Math.abs(g.get(0).start - (T0 + 10)) < 2.0 / R && Math.abs(g.get(0).stop - (T0 + 13)) < 2.0 / R, g.get(0));
            check("the gap at the end lasts to the last sample", Math.abs(g.get(1).start - (T0 + 50 + 5.0 / R)) < 2.0 / R && g.get(1).stop == T0 + 60, g.get(1));
        }
        check("digital silence and the room after it make no sound (the floor leaves silence out)", d.marks().isEmpty(), d.marks());
        // only silence: one gap, no sound
        SoundDetector z = run(new short[R * 30], 512);
        check("30 s of digital silence: one gap of 30 s, no sound, no floor", z.gaps().size() == 1 && z.gaps().get(0).stop - z.gaps().get(0).start == 30
                && z.marks().isEmpty() && Double.isNaN(z.floor()), z.gaps());
        // a talk after the silence is found as usual
        double[] b = room(40, 30, r);
        for (int i = 5 * R; i < 15 * R; i++) b[i] = 0;
        talk(b, 25, 2, 4000, r);
        SoundDetector e = run(b);
        check("after a gap a sound is found as usual", e.marks().size() == 1 && Math.abs(e.marks().get(0).start - (T0 + 25)) < 0.1 && e.gaps().size() == 1, e.marks());
    }

    static void pieces() {
        Random r = new Random(16);
        double[] a = room(120, 30, r);
        talk(a, 10, 2, 4000, r);
        cough(a, 25, 0.5, 6000, r);
        for (int i = 0; i < 5; i++) snore(a, 40 + 4 * i, 1.5, 3000, r);
        for (int i = 70 * R; i < 74 * R; i++) a[i] = 0;
        short[] s = pcm(a);
        String one = describe(run(s, 512)), two = describe(run(s, 333)), three = describe(run(s, s.length));
        check("the same audio in pieces of 512, 333 or all at once: the same marks, clips and gaps", one.equals(two) && one.equals(three), one + "\n" + two);
        check("and the same again (deterministic)", one.equals(describe(run(s, 512))));
        check("the mix: talking, a cough, a stretch of 5 snores, a gap", one.contains("talk ") && one.contains("cough ") && one.contains("snore ") && one.contains(" x5")
                && one.contains("gap "), one);
        SoundDetector d = run(s, 512);
        d.feed(s);
        d.finish();
        check("nothing is taken after finish", describe(d).equals(one));
        SoundDetector t = new SoundDetector(T0);
        t.feed(s);
        List<Mark> first = t.takeMarks();
        t.finish();
        List<Mark> rest = t.takeMarks();
        check("takeMarks hands each mark out once", first.size() + rest.size() == t.marks().size() && t.takeMarks().isEmpty(), first.size() + " " + rest.size());
    }

    // ------------------------------------------------------------------------------------- phase 1b

    /** The start threshold from a test's margin: half, kept between 6 and 15 dB; no sound keeps the default 10 dB. */
    static void micThreshold() {
        eq("a margin of 5 dB gives the lowest threshold, 6 dB", app.openring.core.SleepSounds.threshold(5), 6.0);
        eq("a margin of 12 dB gives 6 dB (half of it)", app.openring.core.SleepSounds.threshold(12), 6.0);
        eq("a margin of 16 dB gives 8 dB", app.openring.core.SleepSounds.threshold(16), 8.0);
        eq("a margin of 30 dB gives the highest threshold, 15 dB", app.openring.core.SleepSounds.threshold(30), 15.0);
        eq("a margin of 40 dB still gives 15 dB", app.openring.core.SleepSounds.threshold(40), 15.0);
        eq("no sound keeps the default 10 dB", app.openring.core.SleepSounds.threshold(Double.NaN), SoundDetector.ABOVE_DB);
        eq("an infinite margin keeps the default", app.openring.core.SleepSounds.threshold(Double.POSITIVE_INFINITY), SoundDetector.ABOVE_DB);
        eq("no sound is its own verdict", app.openring.core.SleepSounds.verdict(Double.NaN), app.openring.core.SleepSounds.NO_SOUND);
        eq("9.9 dB: too far", app.openring.core.SleepSounds.verdict(9.9), app.openring.core.SleepSounds.TOO_FAR);
        eq("a voice not louder than the room: too far", app.openring.core.SleepSounds.verdict(-3), app.openring.core.SleepSounds.TOO_FAR);
        eq("10 dB: works", app.openring.core.SleepSounds.verdict(10), app.openring.core.SleepSounds.WORKS);
        eq("19.9 dB: works", app.openring.core.SleepSounds.verdict(19.9), app.openring.core.SleepSounds.WORKS);
        eq("20 dB: good", app.openring.core.SleepSounds.verdict(20), app.openring.core.SleepSounds.GOOD);
        // review of #450: only a test that worked sets the threshold; too far or no sound keeps the one before
        check("Good and Works set the threshold", app.openring.core.SleepSounds.saves(app.openring.core.SleepSounds.GOOD)
                && app.openring.core.SleepSounds.saves(app.openring.core.SleepSounds.WORKS));
        check("too far (9.9 dB) and no sound keep the threshold before", !app.openring.core.SleepSounds.saves(app.openring.core.SleepSounds.verdict(9.9))
                && !app.openring.core.SleepSounds.saves(app.openring.core.SleepSounds.verdict(Double.NaN)));
        check("a test at 10 dB sets 6 dB, one at 9.9 dB changes nothing", app.openring.core.SleepSounds.saves(app.openring.core.SleepSounds.verdict(10))
                && app.openring.core.SleepSounds.threshold(10) == 6.0);
        eq("the good text (owner's wish)", app.openring.core.SleepSounds.verdictText(app.openring.core.SleepSounds.GOOD), "Good, quiet talking and snoring will be found.");
        eq("the works text", app.openring.core.SleepSounds.verdictText(app.openring.core.SleepSounds.WORKS),
                "Works, but quiet sounds may be missed. Put the phone closer to your head.");
        eq("the too far text", app.openring.core.SleepSounds.verdictText(app.openring.core.SleepSounds.TOO_FAR),
                "Too far or the room is too loud (a fan?). Move the phone closer and test again.");
        eq("the no sound text", app.openring.core.SleepSounds.verdictText(app.openring.core.SleepSounds.NO_SOUND), "The microphone gave no sound. Another app may be using it.");
        check("6 and 15 dB are valid stored thresholds, 5.9 and 15.1 are not", app.openring.core.SleepSounds.validThreshold(6) && app.openring.core.SleepSounds.validThreshold(15)
                && !app.openring.core.SleepSounds.validThreshold(5.9) && !app.openring.core.SleepSounds.validThreshold(15.1) && !app.openring.core.SleepSounds.validThreshold(Double.NaN));
        eq("the margin of a test without room sound is not a number", app.openring.core.SleepSounds.margin(Double.NaN, -40), Double.NaN);
    }

    /** The levels the test measures, in the detector's own units. */
    static void micLevels() {
        short[] zero = new short[SoundDetector.FRAME];
        eq("digital silence is the bottom of the scale", SoundDetector.level(zero, 0, zero.length), SoundDetector.MIN_DB);
        eq("no samples are the bottom of the scale", SoundDetector.level(zero, 0, 0), SoundDetector.MIN_DB);
        short[] full = new short[SoundDetector.FRAME];
        for (int i = 0; i < full.length; i++) full[i] = (short) (i % 2 == 0 ? 32767 : -32767);
        check("a full scale square wave is 0 dB", Math.abs(SoundDetector.level(full, 0, full.length)) < 0.01, SoundDetector.level(full, 0, full.length));
        Random r = new Random(3);
        short[] room = pcm(room(10, 30, r));
        double[] lv = app.openring.core.SleepSounds.frameLevels(room, room.length);
        eq("10 s are 312 whole frames", lv.length, 10 * R / SoundDetector.FRAME);
        double rl = app.openring.core.SleepSounds.roomLevel(lv);
        check("a room of noise at 30 (about -61 dB of full scale) measures about -61 dB", Math.abs(rl - (-61.0)) < 0.5, rl);
        double[] silent = app.openring.core.SleepSounds.frameLevels(new short[10 * R], 10 * R);
        eq("a silent microphone has no room level", app.openring.core.SleepSounds.roomLevel(silent), Double.NaN);
        eq("and no voice level", app.openring.core.SleepSounds.voiceLevel(silent), Double.NaN);
        eq("no frames have no room level", app.openring.core.SleepSounds.roomLevel(new double[0]), Double.NaN);
        // half the frames silent (another app took the microphone half way): left out of the room, as the detector's floor does
        double[] half = new double[40];
        for (int i = 0; i < half.length; i++) half[i] = i < 20 ? SoundDetector.MIN_DB : -50;
        eq("digital silence is left out of the room level", app.openring.core.SleepSounds.roomLevel(half), -50.0);
        // the loudest second: a short loud word in 8 s of quiet counts as the power mean of its second
        double[] voice = new double[250];
        Arrays.fill(voice, -60);
        for (int i = 100; i < 131; i++) voice[i] = -30;
        check("the loudest second of 31 loud frames is their level", Math.abs(app.openring.core.SleepSounds.voiceLevel(voice) - (-30)) < 1e-6,
                app.openring.core.SleepSounds.voiceLevel(voice));
        double[] blip = new double[250];
        Arrays.fill(blip, -60);
        blip[100] = -30;
        double bl = app.openring.core.SleepSounds.voiceLevel(blip);
        check("one loud frame counts as a thirty first of its second (a click is not a voice)", bl < -43 && bl > -46, bl);
        double[] shortTest = {-40, -40, -40};
        check("fewer frames than a second: their power mean", Math.abs(app.openring.core.SleepSounds.voiceLevel(shortTest) - (-40)) < 1e-9);
    }

    /**
     * The owner's case on #380: a made up test with the voice about 16 dB above the room sets the threshold to about 8 dB, which
     * finds a quiet sound about 8 dB above the room that the default 10 dB misses.
     */
    static void thresholdFromTest() {
        Random q = new Random(7);
        double[] room = room(app.openring.core.SleepSounds.ROOM_S, 30, q);
        double[] voice = room(app.openring.core.SleepSounds.VOICE_S, 30, q);
        // the sentence: 3 s of a 180 Hz tone, (30² + 264²/2) / 30² is about 10^1.6, so about 16 dB above the room
        for (int i = 2 * R + 1; i < 5 * R; i++) voice[i] += 264 * Math.sin(2 * Math.PI * 180 * i / (double) R);
        double rl = app.openring.core.SleepSounds.roomLevel(app.openring.core.SleepSounds.frameLevels(pcm(room), room.length));
        double vl = app.openring.core.SleepSounds.voiceLevel(app.openring.core.SleepSounds.frameLevels(pcm(voice), voice.length));
        double margin = app.openring.core.SleepSounds.margin(rl, vl);
        check("the made up test: the voice about 16 dB above the room", Math.abs(margin - 16) < 0.5, margin);
        eq("16 dB: works, quiet sounds may be missed", app.openring.core.SleepSounds.verdict(margin), app.openring.core.SleepSounds.WORKS);
        double th = app.openring.core.SleepSounds.threshold(margin);
        check("the threshold from it is about 8 dB", Math.abs(th - 8) < 0.25, th);
        Random r = new Random(42);
        double[] a = room(60, 30, r);
        // the same quiet sound as threshold(): a steady 300 Hz tone about 8 dB above the room
        for (int i = 30 * R; i < 32 * R; i++) a[i] += 98 * Math.sin(2 * Math.PI * 300 * (i - 30 * R) / (double) R);
        short[] s = pcm(a);
        SoundDetector def = run(s, 640);
        SoundDetector tested = new SoundDetector(T0, th);
        for (int i = 0; i < s.length; i += 640) tested.feed(s, i, Math.min(640, s.length - i));
        tested.finish();
        check("with the default 10 dB the quiet sound is missed", def.marks().isEmpty(), def.marks());
        check("with the threshold from the 16 dB test it is found, at its time, with a clip", tested.marks().size() == 1
                && Math.abs(tested.marks().get(0).start - (T0 + 30)) < 0.1 && tested.clips().size() == 1, tested.marks());
        eq("the detector uses the threshold it was given", tested.threshold(), th);
    }

    static double at(LocalDateTime t) {
        return t.atZone(ZURICH).toEpochSecond();
    }

    static final java.time.ZoneId ZURICH = java.time.ZoneId.of("Europe/Zurich");

    /** Nights at {@code bed} to {@code wake} (clock minutes), one a day from 1 November 2026. */
    static List<double[]> nights(int n, int bedMin, int wakeMin) {
        List<double[]> out = new ArrayList<double[]>();
        for (int i = 0; i < n; i++) {
            java.time.LocalDate day = java.time.LocalDate.of(2026, 11, 1).plusDays(i);
            LocalDateTime b = bedMin >= 18 * 60 ? day.minusDays(1).atTime(bedMin / 60, bedMin % 60) : day.atTime(bedMin / 60, bedMin % 60);
            out.add(new double[] {at(b), at(day.atTime(wakeMin / 60, wakeMin % 60))});
        }
        return out;
    }

    /** The usual bedtime (notification 30 min before it) and wake up (stop an hour after it), from the last 14 nights. */
    static void usualTimes() {
        app.openring.core.SleepSounds.Usual six = app.openring.core.SleepSounds.usual(nights(6, 23 * 60 + 10, 7 * 60 + 5), ZURICH);
        check("6 nights are not enough: the notification at 22:30, the stop at 9:00", !six.known() && six.remindMinute() == 22 * 60 + 30 && six.stopMinute() == 9 * 60, six.nights);
        eq("the line says why", app.openring.core.SleepSounds.remindLine(six), "Next at 22:30 (until 7 nights are recorded)");
        app.openring.core.SleepSounds.Usual seven = app.openring.core.SleepSounds.usual(nights(7, 23 * 60 + 10, 7 * 60 + 5), ZURICH);
        check("7 nights at 23:10 to 07:05: the notification at 22:40, the stop at 08:05", seven.known() && seven.remindMinute() == 22 * 60 + 40 && seven.stopMinute() == 8 * 60 + 5,
                seven.remindMinute() + " " + seven.stopMinute());
        eq("the line names the usual bedtime", app.openring.core.SleepSounds.remindLine(seven), "Next at 22:40 (30 min before your usual bedtime)");
        // the last 14 count: 10 old nights at 21:00 and 14 new ones at 23:10 give 23:10
        List<double[]> mixed = nights(10, 21 * 60, 6 * 60);
        for (double[] n : nights(14, 23 * 60 + 10, 7 * 60 + 5)) mixed.add(new double[] {n[0] + 20 * 86400, n[1] + 20 * 86400});
        app.openring.core.SleepSounds.Usual last = app.openring.core.SleepSounds.usual(mixed, ZURICH);
        check("only the last 14 nights count", last.remindMinute() == 22 * 60 + 40 && last.nights == 14, last.remindMinute() + " " + last.nights);
        // bedtimes around midnight: counted from 18:00, so 00:20 is later than 23:50 (the median is 00:20, the notification 23:50)
        List<double[]> late = new ArrayList<double[]>();
        int[] beds = {23 * 60 + 50, 10, 15, 20, 30, 40, 60};
        for (int i = 0; i < beds.length; i++) {
            java.time.LocalDate day = java.time.LocalDate.of(2026, 11, 1).plusDays(i);
            LocalDateTime b = beds[i] >= 18 * 60 ? day.minusDays(1).atTime(beds[i] / 60, beds[i] % 60) : day.atTime(beds[i] / 60, beds[i] % 60);
            late.add(new double[] {at(b), at(day.atTime(8, 0))});
        }
        app.openring.core.SleepSounds.Usual mid = app.openring.core.SleepSounds.usual(late, ZURICH);
        check("bedtimes around midnight: usual 00:20, the notification at 23:50", Math.abs(mid.bed - 20) < 1e-9 && mid.remindMinute() == 23 * 60 + 50, mid.bed + " " + mid.remindMinute());
        // an early sleeper whose usual bedtime is 20:10: the notification at 19:40
        app.openring.core.SleepSounds.Usual early = app.openring.core.SleepSounds.usual(nights(9, 20 * 60 + 10, 5 * 60), ZURICH);
        check("an early sleeper: the notification at 19:40, the stop at 06:00", early.remindMinute() == 19 * 60 + 40 && early.stopMinute() == 6 * 60, early.remindMinute());
        // the next notification: today when still to come, else tomorrow
        long nine = (long) at(LocalDateTime.of(2026, 11, 22, 21, 0)) * 1000;
        eq("at 21:00 the 22:40 notification is today", app.openring.core.SleepSounds.nextAt(22 * 60 + 40, ZURICH, nine), (long) at(LocalDateTime.of(2026, 11, 22, 22, 40)) * 1000);
        long eleven = (long) at(LocalDateTime.of(2026, 11, 22, 23, 0)) * 1000;
        eq("at 23:00 it is tomorrow", app.openring.core.SleepSounds.nextAt(22 * 60 + 40, ZURICH, eleven), (long) at(LocalDateTime.of(2026, 11, 23, 22, 40)) * 1000);
        long exactly = (long) at(LocalDateTime.of(2026, 11, 22, 22, 40)) * 1000;
        eq("at 22:40 itself the next is tomorrow (never twice)", app.openring.core.SleepSounds.nextAt(22 * 60 + 40, ZURICH, exactly), (long) at(LocalDateTime.of(2026, 11, 23, 22, 40)) * 1000);
        // the stop: the usual wake up plus an hour, or 12 hours, whichever first
        double start = at(LocalDateTime.of(2026, 11, 22, 23, 10));
        app.openring.core.SleepSounds.Stop st = app.openring.core.SleepSounds.stopAt(start, 8 * 60 + 5, ZURICH);
        check("started at 23:10: stops at 08:05, not the limit", st.at == at(LocalDateTime.of(2026, 11, 23, 8, 5)) && !st.limit, st.at);
        app.openring.core.SleepSounds.Stop nap = app.openring.core.SleepSounds.stopAt(at(LocalDateTime.of(2026, 11, 22, 14, 0)), 8 * 60 + 5, ZURICH);
        check("started at 14:00: the 12 hour limit at 02:00 comes first", nap.limit && nap.at == at(LocalDateTime.of(2026, 11, 23, 2, 0)), nap.at);
        app.openring.core.SleepSounds.Stop late2 = app.openring.core.SleepSounds.stopAt(at(LocalDateTime.of(2026, 11, 23, 7, 30)), 8 * 60 + 5, ZURICH);
        check("started at 07:30: not stopped within the first hour (the limit then)", late2.limit && late2.at == at(LocalDateTime.of(2026, 11, 23, 19, 30)), late2.at);
        // the night's day: its start plus 12 hours
        eq("a night from 23:10 on Saturday is Sunday's", app.openring.core.SleepSounds.nightDay(at(LocalDateTime.of(2026, 11, 21, 23, 10)), ZURICH), java.time.LocalDate.of(2026, 11, 22));
        eq("a night from 00:30 on Sunday is Sunday's", app.openring.core.SleepSounds.nightDay(at(LocalDateTime.of(2026, 11, 22, 0, 30)), ZURICH), java.time.LocalDate.of(2026, 11, 22));
        eq("listening from 12:00 belongs to the next day", app.openring.core.SleepSounds.nightDay(at(LocalDateTime.of(2026, 11, 22, 12, 0)), ZURICH), java.time.LocalDate.of(2026, 11, 23));
    }

    /** The retention choices: 7 (the default), 30, until deleted; anything else is not a choice. */
    static void keepChoices() {
        check("7, 30 and until deleted (0) are the choices", app.openring.core.SleepSounds.validKeep(7) && app.openring.core.SleepSounds.validKeep(30)
                && app.openring.core.SleepSounds.validKeep(0) && !app.openring.core.SleepSounds.validKeep(14) && !app.openring.core.SleepSounds.validKeep(-1));
        eq("7 days is the default", app.openring.core.SleepSounds.KEEP_DEFAULT, 7);
        eq("three names for three choices", app.openring.core.SleepSounds.KEEP_NAMES.length, app.openring.core.SleepSounds.KEEP_CHOICES.length);
        eq("the 7 day line", app.openring.core.SleepSounds.keepLine(7), "Clips keep their sound for 7 days, then only the mark stays (unless you keep the clip).");
        eq("the until deleted line", app.openring.core.SleepSounds.keepLine(0), "Clips keep their sound until you delete them.");
        check("Settings opened at sleep sounds opens the Phone block", app.openring.core.SettingsBlocks.of("sounds") == app.openring.core.SettingsBlocks.PHONE
                && app.openring.core.SettingsBlocks.startsOpen(app.openring.core.SettingsBlocks.PHONE, "sounds"));
    }

    /**
     * Issue #481, a source check (ui/ needs Android): Settings' "Remind me at bedtime" refuses in demo mode before it saves
     * anything (the real setting and alarm stay), and rebuilds the card after a change, so its "Next at ..." or "Off" line follows.
     */
    static void remindSwitch() {
        String src;
        try {
            src = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("app/src/main/java/app/openring/ui/SettingsActivity.java")), "UTF-8");
        } catch (java.io.IOException e) {
            check("#481 SettingsActivity.java read", false, e);
            return;
        }
        int sw = src.indexOf("sw.setText(\"Remind me at bedtime\")");
        int from = src.indexOf("public void onCheckedChanged(", sw);
        int to = src.indexOf("LinearLayout.LayoutParams swl", from);
        String l = sw < 0 || from < 0 || to < 0 ? "" : src.substring(from, to);
        int demo = l.indexOf("if (demo) {"), refuse = l.indexOf("say(app.openring.core.SleepSounds.DEMO_NO_RECORD);"), ret = l.indexOf("return;"),
                save = l.indexOf("p.setSoundRemind(on);"), plan = l.indexOf("SoundReminder.planLater("), refill = l.lastIndexOf("fillSoundsCard();");
        check("#481 demo mode refuses before the setting or the alarm is touched", demo >= 0 && demo < refuse && refuse < ret && ret < save && ret < plan, l);
        // the demo branch puts the switch back by refilling the card before it returns (review of 4045d67)
        int back = l.indexOf("fillSoundsCard();");
        check("#481 demo mode refills the card before it returns, so the switch goes back", refuse >= 0 && refuse < back && back < ret, l);
        check("#481 the card is rebuilt after saving, so the bedtime line follows the switch", save >= 0 && save < plan && plan < refill, l);
        check("#481 no setChecked inside the listener (it would call itself again)", !l.isEmpty() && !l.contains("setChecked("), l);
    }

    /** The texts of the card, the consent and the notifications: plain, no dashes, every number explained. */
    static void texts1b() {
        List<app.openring.core.SleepSounds.Mark> m = new ArrayList<app.openring.core.SleepSounds.Mark>();
        double t = at(LocalDateTime.of(2026, 11, 22, 0, 41));
        m.add(new app.openring.core.SleepSounds.Mark(t, t + 3.2, SoundDetector.TALK, true, false));
        m.add(new app.openring.core.SleepSounds.Mark(t + 5460, t + 5460 + 14 * 60, SoundDetector.SNORE, true, false));
        m.add(new app.openring.core.SleepSounds.Mark(t + 10560, t + 10560.6, SoundDetector.COUGH, true, true));
        m.add(new app.openring.core.SleepSounds.Mark(t + 15720, t + 15724, SoundDetector.TALK, false, false));
        eq("the night's line", app.openring.core.SleepSounds.summary(m), "4 sounds: snoring 14 min, 1 cough like sound, 2 talking or other sounds.");
        eq("a quiet night", app.openring.core.SleepSounds.summary(new ArrayList<app.openring.core.SleepSounds.Mark>()), app.openring.core.SleepSounds.QUIET);
        List<app.openring.core.SleepSounds.Mark> one = new ArrayList<app.openring.core.SleepSounds.Mark>();
        one.add(new app.openring.core.SleepSounds.Mark(t, t + 20, SoundDetector.SNORE, true, false));
        eq("a short snoring stretch", app.openring.core.SleepSounds.summary(one), "1 sound: snoring under 1 min.");
        eq("a talking row", app.openring.core.SleepSounds.row(m.get(0), ZURICH), "00:41 Talking or other sound, 3 s");
        eq("a snoring row", app.openring.core.SleepSounds.row(m.get(1), ZURICH), "02:12 Snoring, 14 min");
        eq("a cough row", app.openring.core.SleepSounds.row(m.get(2), ZURICH), "03:37 Cough like sound, 1 s");
        eq("a row whose sound was deleted", app.openring.core.SleepSounds.row(m.get(3), ZURICH), "05:03 Talking or other sound, 4 s (sound deleted)");
        eq("listening now", app.openring.core.SleepSounds.listeningLine(at(LocalDateTime.of(2026, 11, 21, 23, 12)), 3, ZURICH), "Listening since 23:12, 3 sounds so far.");
        eq("space used", app.openring.core.SleepSounds.spaceLine(12, 640 * 1024), "12 clips, 0.6 MB");
        eq("space used, small", app.openring.core.SleepSounds.spaceLine(1, 40 * 1024), "1 clip, under 0.1 MB");
        eq("space used, none", app.openring.core.SleepSounds.spaceLine(0, 0), "No clips");
        eq("a night Android ended", app.openring.core.SleepSounds.endedLine(app.openring.core.SleepSounds.ENDED_SYSTEM, at(LocalDateTime.of(2026, 11, 22, 3, 40)), ZURICH),
                "Stopped at 03:40: Android ended the listening.");
        check("a night stopped by hand or at its time has no such line", app.openring.core.SleepSounds.endedLine(app.openring.core.SleepSounds.ENDED_HAND, t, ZURICH) == null
                && app.openring.core.SleepSounds.endedLine(app.openring.core.SleepSounds.ENDED_TIME, t, ZURICH) == null
                && app.openring.core.SleepSounds.endedLine(null, t, ZURICH) == null);
        eq("12 minutes of silence", app.openring.core.SleepSounds.gapLine(12 * 60), "Not listening for 12 min: another app used the microphone.");
        check("under a minute of silence is not worth a line", app.openring.core.SleepSounds.gapLine(59) == null && app.openring.core.SleepSounds.gapLine(Double.NaN) == null);
        eq("tested on", app.openring.core.SleepSounds.testedLine((long) at(LocalDateTime.of(2026, 11, 22, 22, 0)), 22.4, 11.2, ZURICH),
                "Microphone tested on 22 Nov: your voice was 22 dB above the room.");
        eq("not tested", app.openring.core.SleepSounds.testedLine(0, Double.NaN, 10, ZURICH), "Microphone not tested yet, so a sound is kept from 10 dB above the room.");
        eq("the margin line", app.openring.core.SleepSounds.marginLine(22.4), "Your voice was 22 dB above the room.");
        eq("the threshold line", app.openring.core.SleepSounds.thresholdLine(11.2), "A sound is kept from 11.2 dB above the room.");
        eq("the no diagnosis sentence (Design review)", app.openring.core.SleepSounds.NO_DIAGNOSIS, "Snoring minutes are not a test for sleep apnea. If breathing pauses worry you, ask a doctor.");
        check("the consent names backups (Design review)", app.openring.core.SleepSounds.CONSENT.contains("Times and kinds of sounds are in backups, the sounds themselves never."));
        check("the consent names the person next to you", app.openring.core.SleepSounds.CONSENT.contains("If someone sleeps next to you, they will be recorded too"));
        eq("the test sentence (owner's wish)", app.openring.core.SleepSounds.TEST_SENTENCE, "I am testing the sleep sounds of Open Ring.");
        eq("the kinds' names", app.openring.core.SleepSounds.kindName(SoundDetector.SNORE) + "|" + app.openring.core.SleepSounds.kindName(SoundDetector.COUGH) + "|"
                + app.openring.core.SleepSounds.kindName(SoundDetector.TALK), "Snoring|Cough like sound|Talking or other sound");
        check("the stored values of why a night stopped", app.openring.core.SleepSounds.ENDED_LIMIT.equals("12 h") && app.openring.core.SleepSounds.ENDED_SYSTEM.equals("system"));
        String[] all = {app.openring.core.SleepSounds.ABOUT, app.openring.core.SleepSounds.NOTHING, app.openring.core.SleepSounds.QUIET, app.openring.core.SleepSounds.COUNTS_NOTE,
            app.openring.core.SleepSounds.BATTERY, app.openring.core.SleepSounds.NO_DIAGNOSIS, app.openring.core.SleepSounds.DEMO_NO_RECORD, app.openring.core.SleepSounds.MIC_OFF,
            app.openring.core.SleepSounds.MIC_SETTINGS, app.openring.core.SleepSounds.MIC_REFUSED, app.openring.core.SleepSounds.NOT_STARTED, app.openring.core.SleepSounds.CONSENT,
            app.openring.core.SleepSounds.NOTE_TEXT, app.openring.core.SleepSounds.REMIND_TEXT, app.openring.core.SleepSounds.DELETE_NIGHT_ASK, app.openring.core.SleepSounds.KEPT_NOTE,
            app.openring.core.SleepSounds.TEST_ROOM, app.openring.core.SleepSounds.TEST_PLAYED, app.openring.core.SleepSounds.TEST_PROCESSED, app.openring.core.SleepSounds.THRESHOLD_NOTE,
            app.openring.core.SleepSounds.MARGIN_NOTE, app.openring.core.SleepSounds.keepLine(7), app.openring.core.SleepSounds.summary(m)};
        boolean plain = true;
        for (String s : all) plain &= !s.contains(" - ") && !s.contains("–") && !s.contains("—");
        check("no dashes as punctuation in the sleep sound texts", plain);
    }

    /**
     * Phase 1c (design comment of 25 November): the Sounds strip's readout, the marks a touch finds, the marks outside the sleep
     * window, the timeline's rows, the zone of the night and one clock rounded to the nearest minute everywhere.
     */
    static void timeline1c() {
        java.time.ZoneId tokyo = java.time.ZoneId.of("Asia/Tokyo");
        double start = at(LocalDateTime.of(2026, 11, 21, 23, 5)), stop = at(LocalDateTime.of(2026, 11, 22, 6, 55));
        double talk = at(LocalDateTime.of(2026, 11, 22, 0, 41)), snore = at(LocalDateTime.of(2026, 11, 22, 2, 12));
        double cough = at(LocalDateTime.of(2026, 11, 22, 3, 37)), gone = at(LocalDateTime.of(2026, 11, 22, 5, 3));
        double gapAt = at(LocalDateTime.of(2026, 11, 22, 4, 10));
        app.openring.core.SleepSounds.Mark mTalk = new app.openring.core.SleepSounds.Mark(talk, talk + 3.2, SoundDetector.TALK, true, false);
        app.openring.core.SleepSounds.Mark mSnore = new app.openring.core.SleepSounds.Mark(snore, snore + 14 * 60, SoundDetector.SNORE, true, false);
        app.openring.core.SleepSounds.Mark mCough = new app.openring.core.SleepSounds.Mark(cough, cough + 0.6, SoundDetector.COUGH, true, false);
        app.openring.core.SleepSounds.Mark mGone = new app.openring.core.SleepSounds.Mark(gone, gone + 4, SoundDetector.TALK, false, false);
        List<app.openring.core.SleepSounds.Mark> marks = Arrays.asList(mTalk, mSnore, mCough, mGone);
        List<app.openring.core.SoundMarks.Gap> gaps = new ArrayList<app.openring.core.SoundMarks.Gap>();
        gaps.add(new app.openring.core.SoundMarks.Gap(gapAt, gapAt + 12 * 60, app.openring.core.SoundMarks.GAP_SILENCE));
        gaps.add(new app.openring.core.SoundMarks.Gap(gapAt + 3600, gapAt + 3600 + 30, app.openring.core.SoundMarks.GAP_SYSTEM));

        // the readout of each kind
        eq("1c tip: talking", app.openring.core.SoundMarks.markTip(mTalk, ZURICH), "00:41, talking or other sound, 3 s");
        eq("1c tip: snoring as a range", app.openring.core.SoundMarks.markTip(mSnore, ZURICH), "02:12 to 02:26, snoring, 14 min");
        eq("1c tip: cough", app.openring.core.SoundMarks.markTip(mCough, ZURICH), "03:37, cough like sound, 1 s");
        eq("1c tip: sound deleted (Design review)", app.openring.core.SoundMarks.markTip(mGone, ZURICH), "05:03, talking or other sound, 4 s (sound deleted)");
        app.openring.core.SleepSounds.Mark sixS = new app.openring.core.SleepSounds.Mark(at(LocalDateTime.of(2026, 11, 22, 2, 14)), at(LocalDateTime.of(2026, 11, 22, 2, 14)) + 6,
                SoundDetector.TALK, false, false);
        eq("1c tip: the decided text for a gone clip", app.openring.core.SoundMarks.markTip(sixS, ZURICH), "02:14, talking or other sound, 6 s (sound deleted)");
        app.openring.core.SleepSounds.Mark longTalk = new app.openring.core.SleepSounds.Mark(talk, talk + 75, SoundDetector.TALK, true, false);
        eq("1c tip: a minute and more in minutes", app.openring.core.SoundMarks.markTip(longTalk, ZURICH), "00:41, talking or other sound, 1 min");
        app.openring.core.SleepSounds.Mark shortSnore = new app.openring.core.SleepSounds.Mark(snore, snore + 20, SoundDetector.SNORE, true, false);
        eq("1c tip: a short stretch", app.openring.core.SoundMarks.markTip(shortSnore, ZURICH), "02:12, snoring, 20 s");
        eq("1c tip: not listening, silence", app.openring.core.SoundMarks.gapTip(gaps.get(0), ZURICH), "04:10 to 04:22, not listening: another app used the microphone");
        eq("1c tip: not listening, system", app.openring.core.SoundMarks.gapTip(gaps.get(1), ZURICH), "05:10 to 05:11, not listening: the phone lost the audio");
        eq("1c tip: not listening, unknown why", app.openring.core.SoundMarks.gapTip(new app.openring.core.SoundMarks.Gap(gapAt, gapAt + 60, null), ZURICH),
                "04:10 to 04:11, not listening");

        // one clock: rounded to the nearest minute, on the card's row, the readout and the timeline alike
        double odd = at(LocalDateTime.of(2026, 11, 22, 2, 14)) + 31;
        app.openring.core.SleepSounds.Mark mOdd = new app.openring.core.SleepSounds.Mark(odd, odd + 6, SoundDetector.TALK, true, false);
        eq("1c clock: 02:14:31 is 02:15 on the card", app.openring.core.SleepSounds.row(mOdd, ZURICH), "02:15 Talking or other sound, 6 s");
        eq("1c clock: and in the readout", app.openring.core.SoundMarks.markTip(mOdd, ZURICH), "02:15, talking or other sound, 6 s");
        eq("1c clock: and in the timeline", app.openring.core.SoundMarks.rows(Arrays.asList(mOdd), new ArrayList<app.openring.core.SoundMarks.Gap>(), start, stop,
                app.openring.core.SleepSounds.ENDED_TIME, ZURICH).get(1).clock, "02:15");
        eq("1c clock: 02:14:29 stays 02:14", app.openring.core.SleepSounds.clock(odd - 2, ZURICH), "02:14");
        eq("1c clock: the timeline's clock", app.openring.core.SleepSounds.clock(odd, ZURICH), app.openring.core.analysis.WakeUps.clock(odd, ZURICH));
        // the zone of the night: the same moment in Tokyo
        eq("1c zone: the same mark in Tokyo", app.openring.core.SoundMarks.markTip(mTalk, tokyo), "08:41, talking or other sound, 3 s");
        // the hour that happens twice (Zurich, 25 October 2026: 03:00 back to 02:00)
        double firstPass = at(LocalDateTime.of(2026, 10, 25, 2, 20)); // at() takes the earlier offset: the first pass
        app.openring.core.SleepSounds.Mark twice1 = new app.openring.core.SleepSounds.Mark(firstPass, firstPass + 5, SoundDetector.COUGH, true, false);
        app.openring.core.SleepSounds.Mark twice2 = new app.openring.core.SleepSounds.Mark(firstPass + 3600, firstPass + 3605, SoundDetector.COUGH, true, false);
        eq("1c clock change: the first 02:20", app.openring.core.SoundMarks.markTip(twice1, ZURICH), "02:20 (first time), cough like sound, 5 s");
        eq("1c clock change: the second 02:20", app.openring.core.SoundMarks.markTip(twice2, ZURICH), "02:20 (second time), cough like sound, 5 s");

        // which marks a touch finds
        double reach = 120;
        eq("1c pick: on a tick", app.openring.core.SoundMarks.pick(marks, talk + 60, reach).size(), 1);
        eq("1c pick: beyond reach", app.openring.core.SoundMarks.pick(marks, talk + 200, reach).size(), 0);
        eq("1c pick: inside a stretch", app.openring.core.SoundMarks.pick(marks, snore + 300, reach).get(0), mSnore);
        app.openring.core.SleepSounds.Mark inside = new app.openring.core.SleepSounds.Mark(snore + 300, snore + 300.5, SoundDetector.COUGH, true, false);
        List<app.openring.core.SleepSounds.Mark> withInside = new ArrayList<app.openring.core.SleepSounds.Mark>(marks);
        withInside.add(inside);
        List<app.openring.core.SleepSounds.Mark> both = app.openring.core.SoundMarks.pick(withInside, snore + 320, reach);
        check("1c pick: a cough inside a stretch is found first, the stretch too", both.size() == 2 && both.get(0) == inside && both.get(1) == mSnore);
        eq("1c tip: both on their own lines", app.openring.core.SoundMarks.tip(withInside, gaps, start, stop, app.openring.core.SleepSounds.ENDED_TIME, snore + 320, reach, ZURICH),
                "02:17, cough like sound, 1 s\n02:12 to 02:26, snoring, 14 min");
        eq("1c pick: at the end of a stretch plus reach", app.openring.core.SoundMarks.pick(marks, snore + 14 * 60 + reach, reach).size(), 1);
        eq("1c pick: just past it", app.openring.core.SoundMarks.pick(marks, snore + 14 * 60 + reach + 1, reach).size(), 0);
        eq("1c pick: no marks", app.openring.core.SoundMarks.pick(new ArrayList<app.openring.core.SleepSounds.Mark>(), talk, reach).size(), 0);

        // review of #482: the readout names two marks, then how many more the rows under the strip list
        List<app.openring.core.SleepSounds.Mark> crowd = new ArrayList<app.openring.core.SleepSounds.Mark>(withInside);
        app.openring.core.SleepSounds.Mark in2 = new app.openring.core.SleepSounds.Mark(snore + 310, snore + 312, SoundDetector.TALK, true, false);
        app.openring.core.SleepSounds.Mark in3 = new app.openring.core.SleepSounds.Mark(snore + 330, snore + 333, SoundDetector.TALK, true, false);
        crowd.add(in2);
        crowd.add(in3);
        eq("1c tip: four marks read, all four picked for the rows", app.openring.core.SoundMarks.pick(crowd, snore + 320, reach).size(), 4);
        eq("1c tip: two named, then the rest counted", app.openring.core.SoundMarks.tip(crowd, gaps, start, stop, app.openring.core.SleepSounds.ENDED_TIME, snore + 320, reach, ZURICH),
                "02:17, cough like sound, 1 s\n02:17, talking or other sound, 2 s\nand 2 more, listed under the strip");
        crowd.remove(in3);
        eq("1c tip: three marks, one more", app.openring.core.SoundMarks.tip(crowd, gaps, start, stop, app.openring.core.SleepSounds.ENDED_TIME, snore + 320, reach, ZURICH).split("\n")[2],
                "and 1 more, listed under the strip");
        eq("1c tip: never more than three lines of marks", app.openring.core.SoundMarks.tip(crowd, gaps, start, stop, app.openring.core.SleepSounds.ENDED_TIME, snore + 320, reach, ZURICH).split("\n").length,
                app.openring.core.SoundMarks.TIP_MARKS + 1);

        // review of #482: a touch at the window's edge reads only marks the strip draws
        double win0 = snore + 30, win1 = snore + 3600;
        List<app.openring.core.SleepSounds.Mark> before = new ArrayList<app.openring.core.SleepSounds.Mark>();
        app.openring.core.SleepSounds.Mark justBefore = new app.openring.core.SleepSounds.Mark(snore - 100, snore - 99, SoundDetector.COUGH, true, false);
        before.add(justBefore);
        before.add(mSnore);
        eq("1c drawn: a mark ending before the window is not drawn", app.openring.core.SoundMarks.drawn(before, win0, win1).size(), 1);
        eq("1c drawn: a stretch reaching into the window is", app.openring.core.SoundMarks.drawn(before, win0, win1).get(0), mSnore);
        eq("1c pick: without the window the mark outside is within reach", app.openring.core.SoundMarks.pick(before, win0, reach).size(), 1);
        eq("1c pick: in the window only the stretch", app.openring.core.SoundMarks.pick(before, win0, reach, win0, win1).get(0), mSnore);
        List<app.openring.core.SleepSounds.Mark> onlyOut = Arrays.asList(justBefore);
        eq("1c pick: a mark outside the window, nothing read", app.openring.core.SoundMarks.pick(onlyOut, snore - 60, reach, snore, win1).size(), 0);
        eq("1c tip: the window's edge tells listening, not the mark outside",
                app.openring.core.SoundMarks.tip(onlyOut, new ArrayList<app.openring.core.SoundMarks.Gap>(), start, stop, app.openring.core.SleepSounds.ENDED_TIME, snore, reach, ZURICH, snore, win1),
                "02:12, listening, no sound kept");
        app.openring.core.SleepSounds.Mark justAfter = new app.openring.core.SleepSounds.Mark(win1 + 30, win1 + 31, SoundDetector.COUGH, true, false);
        eq("1c pick: nor after the window", app.openring.core.SoundMarks.pick(Arrays.asList(justAfter), win1, reach, win0, win1).size(), 0);
        eq("1c drawn: a mark at the window's very end is drawn", app.openring.core.SoundMarks.drawn(Arrays.asList(
                new app.openring.core.SleepSounds.Mark(win1, win1 + 1, SoundDetector.COUGH, true, false)), win0, win1).size(), 1);

        // review of #482 and of e1b6be6: the timeline's note whenever it has yellow rows, sounds or listening rows
        check("1c timeline note: no rows, no note", !app.openring.core.SoundMarks.anyYellow(null));
        check("1c timeline note: empty rows, no note", !app.openring.core.SoundMarks.anyYellow(new ArrayList<app.openring.core.analysis.TimelineRow>()));
        check("1c timeline note: only the listening rows, the note", app.openring.core.SoundMarks.anyYellow(app.openring.core.SoundMarks.rows(
                new ArrayList<app.openring.core.SleepSounds.Mark>(), gaps, start, stop, app.openring.core.SleepSounds.ENDED_TIME, ZURICH)));
        check("1c timeline note: a sound kept, the note", app.openring.core.SoundMarks.anyYellow(app.openring.core.SoundMarks.rows(
                marks, gaps, start, stop, app.openring.core.SleepSounds.ENDED_TIME, ZURICH)));
        eq("1c timeline note: names sounds and the times listened", app.openring.core.SoundMarks.TIMELINE_NOTE,
                "Sounds and the times the phone listened are in yellow; play the sounds on the strip or the Sleep sounds card.");

        // the readout where there is no mark
        String ended = app.openring.core.SleepSounds.ENDED_TIME;
        eq("1c tip: in a gap", app.openring.core.SoundMarks.tip(marks, gaps, start, stop, ended, gapAt + 300, reach, ZURICH),
                "04:10 to 04:22, not listening: another app used the microphone");
        eq("1c tip: before listening", app.openring.core.SoundMarks.tip(marks, gaps, start, stop, ended, start - 600, reach, ZURICH), "Not listening yet, started at 23:05");
        eq("1c tip: after it", app.openring.core.SoundMarks.tip(marks, gaps, start, stop, ended, stop + 600, reach, ZURICH), "Listening stopped at 06:55");
        eq("1c tip: after Android ended it", app.openring.core.SoundMarks.tip(marks, gaps, start, stop, app.openring.core.SleepSounds.ENDED_SYSTEM, stop + 600, reach, ZURICH),
                "Listening stopped at 06:55: Android ended it");
        eq("1c tip: listening, nothing kept", app.openring.core.SoundMarks.tip(marks, gaps, start, stop, ended, at(LocalDateTime.of(2026, 11, 22, 3, 0)), reach, ZURICH),
                "03:00, listening, no sound kept");
        eq("1c tip: still listening, no stop yet", app.openring.core.SoundMarks.tip(marks, gaps, start, Double.NaN, null, stop + 600, reach, ZURICH),
                "07:05, listening, no sound kept");

        // the listening line: start to stop without the gaps, inside the axis
        List<double[]> spans = app.openring.core.SoundMarks.listening(start, stop, gaps, start - 3600, stop + 3600);
        check("1c listening: three spans around two gaps", spans.size() == 3 && spans.get(0)[0] == start && spans.get(0)[1] == gapAt
                && spans.get(1)[0] == gapAt + 720 && spans.get(1)[1] == gapAt + 3600 && spans.get(2)[0] == gapAt + 3630 && spans.get(2)[1] == stop);
        List<double[]> inAxis = app.openring.core.SoundMarks.listening(start, stop, gaps, gapAt + 60, gapAt + 1000);
        check("1c listening: clipped to the axis, starting in a gap", inAxis.size() == 1 && inAxis.get(0)[0] == gapAt + 720 && inAxis.get(0)[1] == gapAt + 1000);
        List<double[]> open = app.openring.core.SoundMarks.listening(start, Double.NaN, new ArrayList<app.openring.core.SoundMarks.Gap>(), start, start + 100);
        check("1c listening: a night still listening reaches the axis' end", open.size() == 1 && open.get(0)[1] == start + 100);
        check("1c listening: never there", app.openring.core.SoundMarks.listening(start, stop, gaps, stop + 10, stop + 100).isEmpty());
        List<app.openring.core.SoundMarks.Gap> overlap = Arrays.asList(new app.openring.core.SoundMarks.Gap(start + 50, start + 80, null),
                new app.openring.core.SoundMarks.Gap(start + 10, start + 60, null));
        List<double[]> ov = app.openring.core.SoundMarks.listening(start, start + 100, overlap, start, start + 100);
        check("1c listening: overlapping gaps out of order", ov.size() == 2 && ov.get(0)[1] == start + 10 && ov.get(1)[0] == start + 80);

        // marks outside the sleep window
        double s = at(LocalDateTime.of(2026, 11, 22, 1, 0)), e = at(LocalDateTime.of(2026, 11, 22, 5, 0));
        eq("1c outside: before", app.openring.core.SoundMarks.before(marks, s), 1);
        eq("1c outside: after", app.openring.core.SoundMarks.after(marks, e), 1);
        eq("1c outside: a stretch that reaches into the window is drawn", app.openring.core.SoundMarks.before(marks, snore + 60), 1);
        eq("1c outside: both", app.openring.core.SoundMarks.outsideLine(2, 1, true), "2 sounds before the sleep window and 1 after it are in the night timeline.");
        eq("1c outside: one before", app.openring.core.SoundMarks.outsideLine(1, 0, true), "1 sound before the sleep window is in the night timeline.");
        eq("1c outside: after only", app.openring.core.SoundMarks.outsideLine(0, 3, true), "3 sounds after the sleep window are in the night timeline.");
        check("1c outside: none, no line", app.openring.core.SoundMarks.outsideLine(0, 0, true) == null);
        // review of e1b6be6: the watch's night with a ring also paired has no night timeline, so the card is named
        eq("1c outside: no timeline, the card", app.openring.core.SoundMarks.outsideLine(2, 1, false), "2 sounds before the sleep window and 1 after it are on the Sleep sounds card.");
        eq("1c outside: no timeline, one", app.openring.core.SoundMarks.outsideLine(0, 1, false), "1 sound after the sleep window is on the Sleep sounds card.");
        check("1c outside: no timeline, none, no line", app.openring.core.SoundMarks.outsideLine(0, 0, false) == null);

        // the timeline's rows
        List<app.openring.core.analysis.TimelineRow> rows = app.openring.core.SoundMarks.rows(marks, gaps, start, stop, ended, ZURICH);
        StringBuilder got = new StringBuilder();
        for (app.openring.core.analysis.TimelineRow r : app.openring.core.analysis.TimelineRow.merge(new ArrayList<app.openring.core.analysis.TimelineRow>(), rows)) {
            got.append(r.clock).append(' ').append(r.text).append(' ').append(r.kind).append('\n');
        }
        eq("1c rows: sorted by time", got.toString(),
                "23:05 Started listening for sleep sounds listen\n"
                + "00:41 Talking or other sound, 3 s sound\n"
                + "02:12 Snoring, 14 min sound\n"
                + "03:37 Cough like sound, 1 s sound\n"
                + "04:10 Not listening for 12 min: another app used the microphone listen\n"
                + "05:03 Talking or other sound, 4 s (sound deleted) sound\n"
                + "06:55 Stopped listening listen\n");
        List<app.openring.core.analysis.TimelineRow> sys = app.openring.core.SoundMarks.rows(marks, gaps, start, stop, app.openring.core.SleepSounds.ENDED_SYSTEM, ZURICH);
        eq("1c rows: Android ended it", sys.get(sys.size() - 1).text, "Stopped listening: Android ended it");
        List<app.openring.core.analysis.TimelineRow> running = app.openring.core.SoundMarks.rows(marks, gaps, start, Double.NaN, null, ZURICH);
        check("1c rows: a night still listening has no stop row", !running.get(running.size() - 1).text.startsWith("Stopped"));
        List<app.openring.core.SoundMarks.Gap> lostGap = Arrays.asList(new app.openring.core.SoundMarks.Gap(gapAt, gapAt + 90, app.openring.core.SoundMarks.GAP_SYSTEM));
        eq("1c rows: a gap of the system", app.openring.core.SoundMarks.rows(new ArrayList<app.openring.core.SleepSounds.Mark>(), lostGap, start, stop, ended, ZURICH).get(1).text,
                "Not listening for 2 min: the phone lost the audio");
        eq("1c rows: the 30 s gap has no row (6 rows plus start and stop)", rows.size(), 7);
        eq("1c rows: the short gap is counted", app.openring.core.SoundMarks.shortGaps(gaps), 1);
        eq("1c rows: the short gaps line", app.openring.core.SoundMarks.shortGapsLine(1), "Also 1 short time not listening (under a minute), shaded on the Sounds strip.");
        eq("1c rows: three", app.openring.core.SoundMarks.shortGapsLine(3), "Also 3 short times not listening (under a minute), shaded on the Sounds strip.");
        check("1c rows: none, no line", app.openring.core.SoundMarks.shortGapsLine(0) == null);
        eq("1c rows: a gap of exactly a minute has a row", app.openring.core.SoundMarks.shortGaps(Arrays.asList(new app.openring.core.SoundMarks.Gap(0, 60, null))), 0);
        eq("1c rows: in Tokyo", app.openring.core.SoundMarks.rows(marks, gaps, start, stop, ended, tokyo).get(1).clock, "08:41");
        check("1c: the gap values are the stored ones", app.openring.core.SoundMarks.GAP_SILENCE.equals("silence") && app.openring.core.SoundMarks.GAP_SYSTEM.equals("system"));

        String[] all = {app.openring.core.SoundMarks.STRIP_NOTE, app.openring.core.SoundMarks.TIMELINE_NOTE, app.openring.core.SoundMarks.STARTED,
            app.openring.core.SoundMarks.outsideLine(2, 1, true), app.openring.core.SoundMarks.outsideLine(2, 1, false), app.openring.core.SoundMarks.shortGapsLine(3), got.toString(), app.openring.core.SoundMarks.moreLine(2),
            app.openring.core.SoundMarks.tip(marks, gaps, start, stop, ended, gapAt + 300, reach, ZURICH),
            app.openring.core.SoundMarks.tip(marks, gaps, start, stop, app.openring.core.SleepSounds.ENDED_SYSTEM, stop + 600, reach, ZURICH)};
        boolean plain = true;
        for (String x : all) plain &= !x.contains(" - ") && !x.contains("–") && !x.contains("—");
        check("1c: no dashes as punctuation", plain);
    }

    /** The WAV file the encoder falls back to: a 44 byte header and the samples, little endian. */
    static void wavFile() {
        short[] s = {0, 1, -1, 32767, -32768};
        byte[] w = app.openring.core.SleepSounds.wav(s, 1, 4, 16000);
        eq("44 bytes of header and 2 per sample", w.length, 44 + 8);
        eq("RIFF and WAVE", new String(w, 0, 4) + new String(w, 8, 4) + new String(w, 12, 4) + new String(w, 36, 4), "RIFFWAVEfmt data");
        eq("the RIFF size", (w[4] & 0xff) | (w[5] & 0xff) << 8, 36 + 8);
        eq("16 kHz", (w[24] & 0xff) | (w[25] & 0xff) << 8 | (w[26] & 0xff) << 16, 16000);
        eq("one channel, 16 bit", "" + w[22] + w[34], "116");
        eq("the first sample (1), little endian", "" + w[44] + w[45], "10");
        eq("the last sample (-32768)", "" + (w[50] & 0xff) + " " + (w[51] & 0xff), "0 128");
    }

    /** The demo's clips are tones made in code: deterministic, of their length, never clipped, each found by the detector. */
    static void demoTones() {
        for (String kind : new String[] {SoundDetector.TALK, SoundDetector.SNORE, SoundDetector.COUGH}) {
            short[] a = app.openring.core.SleepSounds.demoTone(kind, 8), b = app.openring.core.SleepSounds.demoTone(kind, 8);
            eq("demo " + kind + ": 8 s at 16 kHz", a.length, 8 * R);
            check("demo " + kind + ": the same every time", Arrays.equals(a, b));
            int max = 0;
            for (short v : a) max = Math.max(max, Math.abs((int) v));
            check("demo " + kind + ": loud enough and never clipped", max > 3000 && max < 32767, max);
            SoundDetector d = new SoundDetector(T0);
            d.feed(a);
            d.finish();
            check("demo " + kind + ": the detector hears it", !d.marks().isEmpty(), d.marks());
        }
    }

    /**
     * The demo's earlier nights listened ({@code SleepSounds.demoNight}, shown since #533): about five nights in six, around the
     * ring's sleep, marks inside the sleep and apart, more snoring after Alcohol, coughs while ill, the same for the same date, and
     * the shorter clip tones the demo writes for the last week are still heard by the detector.
     */
    static void demoNights2() {
        java.time.ZoneId z = java.time.ZoneId.of("Europe/Zurich");
        java.time.LocalDate today = java.time.LocalDate.of(2026, 12, 20);
        int listened = 0, quiet = 0, usual = 0, alc = 0;
        double usualSum = 0, alcSum = 0, usualMax = 0, alcMin = 1e9;
        boolean around = true, inside = true, apart = true, kinds = true, ended = true, peaks = true, coughsOnlyWhenRare = true;
        int days = 364;
        for (int back = 1; back <= days; back++) {
            java.time.LocalDate m = today.minusDays(back);
            if (!app.openring.core.SleepSounds.demoListened(m)) continue;
            listened++;
            double a = m.minusDays(1).atTime(23, 10).atZone(z).toEpochSecond(), b = m.atTime(6, 50).atZone(z).toEpochSecond();
            boolean alcohol = back % 7 == 2;
            app.openring.core.SleepSounds.DemoNight n = app.openring.core.SleepSounds.demoNight(m, a, b, alcohol, false);
            around &= n.start <= a - 600 && n.start >= a - 1800 && n.stop >= b + 300 && n.stop <= b + 1200;
            ended &= app.openring.core.SleepSounds.ENDED_TIME.equals(n.ended) || app.openring.core.SleepSounds.ENDED_HAND.equals(n.ended);
            double prev = a;
            int coughs = 0;
            for (app.openring.core.SleepSounds.DemoMark k : n.marks) {
                inside &= k.start >= a && k.stop <= b - 20 * 60 && k.stop > k.start;
                apart &= k.start >= prev;
                prev = k.stop;
                kinds &= SoundDetector.SNORE.equals(k.kind) || SoundDetector.TALK.equals(k.kind) || SoundDetector.COUGH.equals(k.kind);
                peaks &= k.peak <= -20 && k.peak >= -40;
                if (SoundDetector.COUGH.equals(k.kind)) coughs++;
            }
            coughsOnlyWhenRare &= coughs <= 1;
            double s = n.snoreMin();
            if (alcohol) {
                alc++;
                alcSum += s;
                alcMin = Math.min(alcMin, s);
            } else {
                usual++;
                usualSum += s;
                usualMax = Math.max(usualMax, s);
                if (s == 0) quiet++;
            }
        }
        check("demo nights: under two months back, so the demo shown as only a watch keeps its line for under two months",
                app.openring.core.SleepSounds.DEMO_LISTEN_DAYS < 59 && app.openring.core.SleepSounds.DEMO_LISTEN_DAYS >= 28);
        check("demo nights: about five in six listened (" + listened + " of " + days + ")", listened > days * 0.75 && listened < days * 0.92, listened);
        check("demo nights: listening starts 10 to 30 min before the sleep and stops 5 to 20 min after it", around);
        check("demo nights: stopped by hand or at the set time", ended);
        check("demo nights: every mark inside the sleep, ending 20 min before waking at the latest", inside);
        check("demo nights: the marks oldest first and apart", apart);
        check("demo nights: snoring, talking or a cough like sound, each at a believable level", kinds && peaks);
        check("demo nights: a cough like sound at most once when not ill", coughsOnlyWhenRare);
        check("demo nights: no snoring on about one usual night in three (" + quiet + " of " + usual + ")", quiet > usual * 0.2 && quiet < usual * 0.47, quiet);
        check("demo nights: a usual night snores at most 9 min", usualMax < app.openring.core.SleepSounds.DEMO_SNORE_MAX + 1, usualMax);
        check("demo nights: after Alcohol at least 9 min", alc > 10 && alcMin >= app.openring.core.SleepSounds.DEMO_ALCOHOL_MIN, alcMin);
        double diff = alcSum / alc - usualSum / usual;
        check("demo nights: after Alcohol 9 to 15 min more on average (" + Math.round(diff * 10) / 10.0 + ")", diff >= 9 && diff <= 15, diff);
        // illness: 3 to 6 cough like sounds
        int fewCoughs = 99, manyCoughs = 0;
        for (int back = 1; back <= 40; back++) {
            java.time.LocalDate m = today.minusDays(back);
            double a = m.minusDays(1).atTime(23, 10).atZone(z).toEpochSecond(), b = m.atTime(6, 50).atZone(z).toEpochSecond();
            int c = 0;
            for (app.openring.core.SleepSounds.DemoMark k : app.openring.core.SleepSounds.demoNight(m, a, b, false, true).marks) if (SoundDetector.COUGH.equals(k.kind)) c++;
            fewCoughs = Math.min(fewCoughs, c);
            manyCoughs = Math.max(manyCoughs, c);
        }
        check("demo nights: 3 to 6 cough like sounds a night while ill", fewCoughs >= 3 && manyCoughs <= 6, fewCoughs + " " + manyCoughs);
        // the same date gives the same night; another date another
        java.time.LocalDate m = today.minusDays(9);
        double a = m.minusDays(1).atTime(23, 0).atZone(z).toEpochSecond(), b = m.atTime(7, 0).atZone(z).toEpochSecond();
        app.openring.core.SleepSounds.DemoNight x = app.openring.core.SleepSounds.demoNight(m, a, b, true, false), y = app.openring.core.SleepSounds.demoNight(m, a, b, true, false);
        boolean same = x.start == y.start && x.stop == y.stop && x.floor == y.floor && x.marks.size() == y.marks.size();
        for (int i = 0; same && i < x.marks.size(); i++) same = x.marks.get(i).start == y.marks.get(i).start && x.marks.get(i).stop == y.marks.get(i).stop;
        check("demo nights: the same date gives the same night", same);
        check("demo nights: the same date listens the same", app.openring.core.SleepSounds.demoListened(m) == app.openring.core.SleepSounds.demoListened(m));
        check("demo nights: a sleep under 3 hours gets no night", app.openring.core.SleepSounds.demoNight(m, a, a + 3 * 3600 - 1, false, false) == null
                && app.openring.core.SleepSounds.demoNight(m, a, Double.NaN, false, false) == null);
        check("demo nights: the floor near -62 dB", x.floor < -55 && x.floor > -69, x.floor);
        // the shorter tones of the last week's clips (7 s snoring, 2 s cough, 4 s talking) are still heard
        String[] k = {SoundDetector.SNORE, SoundDetector.COUGH, SoundDetector.TALK};
        double[] secs = {7, 2, 4};
        for (int i = 0; i < k.length; i++) {
            SoundDetector d = new SoundDetector(T0);
            d.feed(app.openring.core.SleepSounds.demoTone(k[i], secs[i]));
            d.finish();
            check("demo nights: the " + secs[i] + " s " + k[i] + " clip is heard", !d.marks().isEmpty(), d.marks());
        }
    }

    /** The last seconds of audio: older samples are gone, a copy gives what is still held. */
    static void audioRing() {
        app.openring.core.analysis.AudioRing r = new app.openring.core.analysis.AudioRing(10);
        short[] s = new short[25];
        for (int i = 0; i < s.length; i++) s[i] = (short) i;
        r.add(s, 0, 7);
        r.add(s, 7, 18);
        eq("25 samples added", r.total(), 25L);
        eq("it holds 10", r.capacity(), 10);
        eq("the oldest held is 15", r.oldest(), 15L);
        eq("a copy from 12 to 20 gives 15 to 19", Arrays.toString(r.copy(12, 20)), "[15, 16, 17, 18, 19]");
        eq("a copy past the newest stops at it", Arrays.toString(r.copy(22, 30)), "[22, 23, 24]");
        eq("a copy of what is gone is empty", r.copy(0, 10).length, 0);
        r.clear();
        eq("cleared: nothing held", r.total() + " " + r.copy(0, 5).length, "0 0");
        boolean refused = false;
        try {
            new app.openring.core.analysis.AudioRing(0);
        } catch (IllegalArgumentException e) {
            refused = true;
        }
        check("a ring of no samples is refused", refused);
    }

    static String describe(SoundDetector d) {
        StringBuilder b = new StringBuilder();
        for (Mark m : d.marks()) b.append(m).append(" | ").append(m.clip()).append('\n');
        for (Gap g : d.gaps()) b.append(g).append('\n');
        return b.toString();
    }

    // ------------------------------------------------------------------------------------- phase 2: the nights that count

    static app.openring.core.SoundNights.Night night(java.time.LocalDateTime start, double hours, String ended, java.time.ZoneId z) {
        double s = start.atZone(z).toEpochSecond();
        return new app.openring.core.SoundNights.Night(s, s + hours * 3600, ended, z);
    }

    static app.openring.core.SleepSounds.Mark mark(double start, double seconds, String kind, boolean sound) {
        return new app.openring.core.SleepSounds.Mark(start, start + seconds, kind, sound, false);
    }

    /**
     * Phase 2 (issue #380): only nights that stopped and listened for an hour count; a day without one is not in the map (a gap,
     * never 0); gaps are taken off the time listened; a deleted sound still counts; a snoring stretch counts once with its exact
     * minutes; two nights of one day add up; the day is the start plus 12 hours in the night's own zone.
     */
    static void nights2() {
        java.time.ZoneId zh = java.time.ZoneId.of("Europe/Zurich"), tk = java.time.ZoneId.of("Asia/Tokyo");
        java.time.LocalDateTime eve = java.time.LocalDateTime.of(2026, 11, 2, 23, 0);
        app.openring.core.SoundNights.Night full = night(eve, 8, app.openring.core.SleepSounds.ENDED_TIME, zh);
        full.marks.add(mark(full.start + 3600, 3.2, SoundDetector.TALK, true));
        full.marks.add(mark(full.start + 7200, 14 * 60 + 30, SoundDetector.SNORE, true));
        full.marks.add(mark(full.start + 9000, 0.6, SoundDetector.COUGH, false));
        full.marks.add(mark(full.start + 12000, 4, SoundDetector.TALK, false));
        full.gaps.add(new app.openring.core.SoundMarks.Gap(full.start + 4 * 3600, full.start + 4 * 3600 + 12 * 60, app.openring.core.SoundMarks.GAP_SILENCE));
        full.gaps.add(new app.openring.core.SoundMarks.Gap(full.start + 5 * 3600, full.start + 5 * 3600 + 30, app.openring.core.SoundMarks.GAP_SYSTEM));
        eq("phase 2: listened is start to stop without both kinds of gaps", app.openring.core.SoundNights.listened(full), 8 * 3600.0 - 12 * 60 - 30);
        check("phase 2: a whole night counts", app.openring.core.SoundNights.counts(full));
        java.util.List<app.openring.core.SoundNights.Night> l = new ArrayList<app.openring.core.SoundNights.Night>();
        l.add(full);
        java.util.TreeMap<java.time.LocalDate, app.openring.core.SoundNights.Total> d = app.openring.core.SoundNights.perDay(l);
        app.openring.core.SoundNights.Total t = d.get(java.time.LocalDate.of(2026, 11, 3));
        check("phase 2: the night of 2 Nov 23:00 is the 3rd's (start plus 12 hours)", d.size() == 1 && t != null, d.keySet());
        eq("phase 2: 4 sounds, deleted sounds counted (their marks stay)", t.sounds, 4);
        eq("phase 2: one snoring stretch, its exact minutes (not rounded)", t.snoreMin, 14.5);
        check("phase 2: the kinds counted", t.snores == 1 && t.coughs == 1 && t.talks == 2 && t.nights == 1, t.snores + " " + t.coughs + " " + t.talks);
        eq("phase 2: minutes listened", t.listenedMin, (8 * 3600.0 - 12 * 60 - 30) / 60);
        // the hour minimum at its edge, a running night, an unknown stop
        app.openring.core.SoundNights.Night hour = night(eve.plusDays(1), 1, app.openring.core.SleepSounds.ENDED_HAND, zh);
        app.openring.core.SoundNights.Night less = night(eve.plusDays(2), 59.0 / 60, app.openring.core.SleepSounds.ENDED_HAND, zh);
        app.openring.core.SoundNights.Night gapped = night(eve.plusDays(3), 1, app.openring.core.SleepSounds.ENDED_SYSTEM, zh);
        gapped.gaps.add(new app.openring.core.SoundMarks.Gap(gapped.start + 600, gapped.start + 601, app.openring.core.SoundMarks.GAP_SYSTEM));
        app.openring.core.SoundNights.Night running = night(eve.plusDays(4), 8, null, zh);
        running.marks.add(mark(running.start + 60, 3, SoundDetector.TALK, true));
        app.openring.core.SoundNights.Night unknown = new app.openring.core.SoundNights.Night(eve.plusDays(5).atZone(zh).toEpochSecond(), Double.NaN,
                app.openring.core.SleepSounds.ENDED_SYSTEM, zh);
        check("phase 2: exactly an hour counts", app.openring.core.SoundNights.counts(hour));
        check("phase 2: 59 minutes do not (a night stopped early is no quiet night)", !app.openring.core.SoundNights.counts(less));
        check("phase 2: an hour with a second not listening does not", !app.openring.core.SoundNights.counts(gapped), app.openring.core.SoundNights.listened(gapped));
        check("phase 2: a night still running (ended null) does not count yet", !app.openring.core.SoundNights.counts(running));
        check("phase 2: a night whose stop is unknown listened 0 s", app.openring.core.SoundNights.listened(unknown) == 0 && !app.openring.core.SoundNights.counts(unknown));
        l.add(hour);
        l.add(less);
        l.add(gapped);
        l.add(running);
        l.add(unknown);
        d = app.openring.core.SoundNights.perDay(l);
        app.openring.core.SoundNights.Total quiet = d.get(java.time.LocalDate.of(2026, 11, 4));
        check("phase 2: only the counted nights' days are there, the others are gaps (no 0)", d.size() == 2 && d.containsKey(java.time.LocalDate.of(2026, 11, 3))
                && quiet != null && !d.containsKey(java.time.LocalDate.of(2026, 11, 5)) && !d.containsKey(java.time.LocalDate.of(2026, 11, 7)), d.keySet());
        check("phase 2: a counted night without a sound is 0 sounds and 0 minutes of snoring", quiet.sounds == 0 && quiet.snoreMin == 0 && quiet.listenedMin == 60,
                quiet.sounds + " " + quiet.snoreMin + " " + quiet.listenedMin);
        // two nights of one day add up (stopped by hand and started again)
        app.openring.core.SoundNights.Night a = night(eve.plusDays(10), 3, app.openring.core.SleepSounds.ENDED_HAND, zh), b2 = night(eve.plusDays(10).plusHours(4), 3, app.openring.core.SleepSounds.ENDED_TIME, zh);
        a.marks.add(mark(a.start + 100, 600, SoundDetector.SNORE, true));
        b2.marks.add(mark(b2.start + 100, 300, SoundDetector.SNORE, true));
        java.util.List<app.openring.core.SoundNights.Night> two = new ArrayList<app.openring.core.SoundNights.Night>(java.util.Arrays.asList(a, b2));
        app.openring.core.SoundNights.Total sum = app.openring.core.SoundNights.perDay(two).get(java.time.LocalDate.of(2026, 11, 13));
        check("phase 2: two nights of one day add up", sum != null && sum.nights == 2 && sum.sounds == 2 && sum.snoreMin == 15 && sum.listenedMin == 360,
                sum == null ? null : sum.nights + " " + sum.snoreMin + " " + sum.listenedMin);
        // the day in the night's own zone: 13:00 in Zurich is 21:00 in Tokyo, the next morning's there
        double at = java.time.LocalDateTime.of(2026, 11, 20, 13, 0).atZone(zh).toEpochSecond();
        app.openring.core.SoundNights.Night inZurich = new app.openring.core.SoundNights.Night(at, at + 8 * 3600, app.openring.core.SleepSounds.ENDED_TIME, zh);
        app.openring.core.SoundNights.Night inTokyo = new app.openring.core.SoundNights.Night(at, at + 8 * 3600, app.openring.core.SleepSounds.ENDED_TIME, tk);
        eq("phase 2: started 13:00 in Zurich, that day's", app.openring.core.SoundNights.perDay(java.util.Collections.singletonList(inZurich)).firstKey(),
                java.time.LocalDate.of(2026, 11, 21));
        eq("phase 2: the same time in Tokyo (21:00), the next morning's", app.openring.core.SoundNights.perDay(java.util.Collections.singletonList(inTokyo)).firstKey(),
                java.time.LocalDate.of(2026, 11, 21));
        double noon = java.time.LocalDateTime.of(2026, 11, 20, 11, 0).atZone(zh).toEpochSecond();
        app.openring.core.SoundNights.Night z11 = new app.openring.core.SoundNights.Night(noon, noon + 2 * 3600, app.openring.core.SleepSounds.ENDED_TIME, zh);
        app.openring.core.SoundNights.Night t19 = new app.openring.core.SoundNights.Night(noon, noon + 2 * 3600, app.openring.core.SleepSounds.ENDED_TIME, tk);
        eq("phase 2: 11:00 in Zurich is that day's", app.openring.core.SoundNights.perDay(java.util.Collections.singletonList(z11)).firstKey(), java.time.LocalDate.of(2026, 11, 20));
        eq("phase 2: the same moment, 19:00 in Tokyo, is the next day's", app.openring.core.SoundNights.perDay(java.util.Collections.singletonList(t19)).firstKey(),
                java.time.LocalDate.of(2026, 11, 21));
        // marks and gaps belong to a night as the screens read it: up to a minute after its stop, never into the next night
        app.openring.core.SoundNights.Night n1 = night(eve, 2, app.openring.core.SleepSounds.ENDED_HAND, zh), n2 = night(eve.plusMinutes(150), 2, app.openring.core.SleepSounds.ENDED_HAND, zh);
        java.util.List<app.openring.core.SleepSounds.Mark> ms = new ArrayList<app.openring.core.SleepSounds.Mark>();
        ms.add(mark(n1.start - 10, 2, SoundDetector.TALK, true));
        ms.add(mark(n1.start + 5, 2, SoundDetector.TALK, true));
        ms.add(mark(n1.stop + 59, 2, SoundDetector.COUGH, true));
        ms.add(mark(n1.stop + 61, 2, SoundDetector.TALK, true));
        ms.add(mark(n2.start, 2, SoundDetector.TALK, true));
        ms.add(mark(n2.stop + 30, 2, SoundDetector.TALK, true));
        java.util.List<app.openring.core.SoundMarks.Gap> gs = new ArrayList<app.openring.core.SoundMarks.Gap>();
        gs.add(new app.openring.core.SoundMarks.Gap(n1.start + 100, n1.start + 200, app.openring.core.SoundMarks.GAP_SILENCE));
        gs.add(new app.openring.core.SoundMarks.Gap(n2.start + 100, n2.start + 400, app.openring.core.SoundMarks.GAP_SYSTEM));
        java.util.List<app.openring.core.SoundNights.Night> both = new ArrayList<app.openring.core.SoundNights.Night>(java.util.Arrays.asList(n1, n2));
        app.openring.core.SoundNights.assign(both, ms, gs);
        check("phase 2: each night gets its marks (to a minute after its stop) and gaps, none before its start or of another night",
                n1.marks.size() == 2 && n1.marks.get(1).kind.equals(SoundDetector.COUGH) && n2.marks.size() == 2 && n1.gaps.size() == 1 && n2.gaps.size() == 1,
                n1.marks.size() + " " + n2.marks.size() + " " + n1.gaps.size() + " " + n2.gaps.size());
        eq("phase 2: a night's end is cut at the next one's start", app.openring.core.SoundNights.end(n1, n1.stop + 30), n1.stop + 30);
        eq("phase 2: a night without a stop reads 13 hours", app.openring.core.SoundNights.end(unknown, Double.POSITIVE_INFINITY), unknown.start + 13 * 3600);
        // code health: data/Sounds' night end (the screens and Delete this night) is now this rule; bit for bit what its own copy gave
        java.util.Random rnd = new java.util.Random(380);
        int same = 0;
        for (int i = 0; i < 20000; i++) {
            double st = 1.7e9 + rnd.nextInt(100000000) + (rnd.nextBoolean() ? 0.5 : 0);
            double sp = rnd.nextInt(4) == 0 ? Double.NaN : st + rnd.nextInt(14 * 3600);
            boolean hasNext = rnd.nextInt(3) != 0;
            double nx = st + 1 + rnd.nextInt(15 * 3600);
            double old = Double.isNaN(sp) ? st + 13 * 3600 : sp + 60;
            if (hasNext) old = Math.min(old, nx);
            double got = app.openring.core.SoundNights.end(st, sp, hasNext ? nx : Double.POSITIVE_INFINITY);
            double viaNight = app.openring.core.SoundNights.end(new app.openring.core.SoundNights.Night(st, sp, null, zh), hasNext ? nx : Double.POSITIVE_INFINITY);
            if (Double.doubleToLongBits(got) == Double.doubleToLongBits(old) && Double.doubleToLongBits(viaNight) == Double.doubleToLongBits(old)) same++;
        }
        eq("code health: one night end rule gives what data/Sounds' copy gave on 20000 made up nights", same, 20000);
        eq("code health: the rule's two lengths", app.openring.core.SoundNights.AFTER_STOP_S + " " + app.openring.core.SoundNights.NO_STOP_S, "60 46800");
        try {
            String sounds = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("app/src/main/java/app/openring/data/Sounds.java")), "UTF-8");
            check("code health: data/Sounds reads and deletes a night with core's rule, no copy of its numbers",
                    sounds.contains("app.openring.core.SoundNights.end(start, stop, next)") && !sounds.contains("13 * 3600") && !sounds.contains("stop + 60"));
        } catch (java.io.IOException e) {
            check("code health: data/Sounds.java readable", false, e);
        }
        eq("phase 2: snoring minutes per day for the life factors", app.openring.core.SoundNights.snoring(app.openring.core.SoundNights.perDay(two)).get(java.time.LocalDate.of(2026, 11, 13)), 15.0);
        check("phase 2: no nights, no days", app.openring.core.SoundNights.perDay(null).isEmpty() && app.openring.core.SoundNights.snoring(null).isEmpty());
    }
}
