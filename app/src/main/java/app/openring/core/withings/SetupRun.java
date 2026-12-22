package app.openring.core.withings;

import java.util.ArrayList;
import java.util.List;

/**
 * The one watch session of the Watch setup that runs now (Send the setup, Save on the watch or the hands) and who hears
 * it (issue #416). The session outlives the screen that started it, so it reports here, not to a screen: the screen in
 * front attaches in onResume and detaches in onPause. Attaching replays everything the session reported so far, so a
 * screen opened again during the session shows its steps, and the end reaches whichever screen is in front then (an end
 * nobody heard waits for the next screen, once). No closed screen is kept: the session thread only knows this board.
 * Pattern of {@code Pairing.Run} (issue #218), with the steps kept for the replay.
 */
public final class SetupRun {
    /** The sessions. */
    public static final int SETUP = 1, ALARM = 2, HANDS = 3;
    /** What an event says: a session began, one of its steps, its end. */
    public static final int BEGIN = 0, STEP = 1, END = 2;

    /** One report of the session. */
    public static final class Event {
        public final int kind, type, state;
        public final String key, result;

        Event(int kind, int type, String key, int state, String result) {
            this.kind = kind;
            this.type = type;
            this.key = key;
            this.state = state;
            this.result = result;
        }
    }

    /** The screen in front. Called with the board's lock held: post the work to the screen's thread and return. */
    public interface Screen {
        /** {@code replay}: an earlier report, given again because the screen attached now. */
        void event(Event e, boolean replay);
    }

    private boolean running;
    private int kind;
    private final List<Event> log = new ArrayList<Event>();
    private Screen screen;

    /** Starts a session of {@code kind}; false (nothing changes) while one runs. */
    public synchronized boolean start(int kind) {
        if (running) return false;
        running = true;
        this.kind = kind;
        log.clear();
        add(new Event(kind, BEGIN, null, 0, null));
        return true;
    }

    public synchronized boolean running() {
        return running;
    }

    /** One step of the running session ({@link Session.Progress}). */
    public synchronized void step(String key, int state) {
        if (!running) return;
        add(new Event(kind, STEP, key, state, null));
    }

    /** The session ended with {@code result} (null: success). A screen in front hears it now, otherwise the next one. */
    public synchronized void end(String result) {
        if (!running) return;
        running = false;
        add(new Event(kind, END, null, 0, result));
        if (screen != null) log.clear();
    }

    /** The work of a session, run on its own thread; null for success, else the sentence. */
    public interface Work {
        String run();
    }

    /**
     * Runs the started session's work on this thread and always ends it: an unexpected error ends it with {@code failed},
     * so the buttons never stay hidden until the app is closed.
     */
    public void runAndEnd(Work w, String failed) {
        String r = failed;
        try {
            r = w.run();
        } catch (RuntimeException e) {
            r = failed;
        } finally {
            end(r);
        }
    }

    /** The screen in front now; it is told every report of the session so far. */
    public synchronized void attach(Screen s) {
        screen = s;
        if (s == null) return;
        for (Event e : log) s.event(e, true);
        if (!running) log.clear(); // an end is told once
    }

    /** A screen leaves the front; only clears when it is still the one attached. */
    public synchronized void detach(Screen s) {
        if (screen == s) screen = null;
    }

    /** The kind of the session running now or last; 0 before the first. */
    public synchronized int kind() {
        return kind;
    }

    private void add(Event e) {
        log.add(e);
        if (screen != null) screen.event(e, false);
    }
}
