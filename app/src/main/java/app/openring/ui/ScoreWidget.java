package app.openring.ui;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.RemoteViews;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Locale;

import app.openring.R;
import app.openring.ble.RingManager;
import app.openring.core.WidgetText;
import app.openring.data.Db;
import app.openring.data.Json;
import app.openring.data.Prefs;

/**
 * The home screen widget: the readiness, sleep and activity dials of Today for the newest day, that day and its sleep, the
 * ring's battery and the last sync. The scores come from {@link DayData}, so they are Today's, also with only a watch or the
 * phone. A tap on a dial opens its tab. It has no lock screen version, since health data would show to anyone.
 */
public final class ScoreWidget extends AppWidgetProvider {
    /** Side of a dial's picture in pixels: sharp on a large widget, small enough for the way to the home screen. */
    private static final int DIAL_PX = 260;
    private static final String[] NAMES = {"Readiness", "Sleep", "Activity"};
    private static final String[] SCORES = {"readiness", "sleep", "activity_score"};
    private static final int[] TABS = {Pages.READINESS, Pages.SLEEP, Pages.ACTIVITY};
    private static final int[] COLORS = {Ui.READY, Ui.SLEEP, Ui.ACTIVE};
    private static final int[] VIEWS = {R.id.widget_readiness, R.id.widget_sleep, R.id.widget_activity};

    @Override
    public void onUpdate(final Context c, AppWidgetManager m, int[] ids) {
        final PendingResult r = goAsync();
        refresh(c, new Runnable() {
            @Override
            public void run() {
                r.finish();
            }
        });
    }

    /** Shows the newest day on every widget placed, in the background; does nothing without one. */
    public static void refresh(Context c) {
        refresh(c, null);
    }

    private static void refresh(Context context, final Runnable done) {
        final Context c = context.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                Values v = null;
                try {
                    if (AppWidgetManager.getInstance(c).getAppWidgetIds(new ComponentName(c, ScoreWidget.class)).length > 0) v = read(c);
                } catch (Throwable e) {
                    // the widget keeps what it shows; the app itself says what is wrong when it is opened
                    failed(c, e);
                }
                final Values values = v;
                // the dials are views, drawn on the main thread
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            if (values != null) AppWidgetManager.getInstance(c).updateAppWidget(new ComponentName(c, ScoreWidget.class), views(c, values));
                        } catch (Throwable e) {
                            failed(c, e);
                        } finally {
                            if (done != null) done.run();
                        }
                    }
                });
            }
        }, "widget").start();
    }

    private static void failed(Context c, Throwable e) {
        RingManager.get(c).log("widget not updated: " + e.getClass().getSimpleName());
    }

    private static final class Values {
        final double[] scores = {Double.NaN, Double.NaN, Double.NaN};
        String top = WidgetText.EMPTY, bottom = "";
    }

    private static Values read(Context c) {
        Values v = new Values();
        String latest = Db.get(c).latestDayWithPhone();
        if (latest == null) return v;
        Prefs p = Prefs.of(c);
        DayData d = DayData.load(c, LocalDate.parse(latest));
        for (int i = 0; i < SCORES.length; i++) v.scores[i] = d.score(SCORES[i]);
        v.top = WidgetText.top(d.date, Json.d(d.night, "asleep_min"), p.demo(), Locale.getDefault());
        if (d.has.ring && !p.demo()) v.bottom = WidgetText.bottom(p.battery(), p.lastSync(), ZoneId.systemDefault(), Locale.getDefault());
        return v;
    }

    private static RemoteViews views(Context c, Values v) {
        RemoteViews r = new RemoteViews(c.getPackageName(), R.layout.widget_scores);
        r.setTextViewText(R.id.widget_top, v.top);
        r.setTextViewText(R.id.widget_bottom, v.bottom);
        r.setViewVisibility(R.id.widget_bottom, v.bottom.isEmpty() ? View.GONE : View.VISIBLE);
        r.setOnClickPendingIntent(R.id.widget_root, open(c, Pages.TODAY));
        for (int i = 0; i < VIEWS.length; i++) {
            r.setImageViewBitmap(VIEWS[i], dial(c, v.scores[i], NAMES[i], COLORS[i]));
            r.setContentDescription(VIEWS[i], WidgetText.spoken(NAMES[i], v.scores[i]));
            r.setOnClickPendingIntent(VIEWS[i], open(c, TABS[i]));
        }
        return r;
    }

    /** Today's own dial as a picture. */
    private static Bitmap dial(Context c, double score, String name, int color) {
        Charts.ScoreRing ring = new Charts.ScoreRing(c, score, name, color, false);
        ring.layout(0, 0, DIAL_PX, DIAL_PX);
        Bitmap b = Bitmap.createBitmap(DIAL_PX, DIAL_PX, Bitmap.Config.ARGB_8888);
        ring.draw(new Canvas(b));
        return b;
    }

    private static PendingIntent open(Context c, int tab) {
        // the tab is the request code too: Android would treat intents that differ only in their extras as one
        return PendingIntent.getActivity(c, tab, new Intent(c, MainActivity.class).putExtra("tab", tab).setAction("widget")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }
}
