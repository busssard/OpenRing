package app.openring.ui;

import android.app.Activity;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import app.openring.core.HealthExport;

/**
 * What Open Ring does with Health Connect, in plain words. Android opens it from its own permission pages (their link to the
 * app's privacy policy) and gives no health permission to an app without such a page.
 */
public final class HealthInfoActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.vbox(this);
        int p = Ui.dp(this, 20);
        root.setPadding(p, p, p, p);
        root.addView(Ui.h1(this, "Open Ring and " + HealthExport.TITLE));
        for (String s : new String[] {HealthExport.WHAT, HealthExport.PRIVACY, HealthExport.STEPS_NOTE, HealthExport.NOT_WRITTEN,
            "You can stop it and remove what was written at any time: Settings, " + HealthExport.TITLE + "."}) {
            root.addView(Ui.gap(this, 12));
            root.addView(Ui.body(this, s));
        }
        ScrollView s = new ScrollView(this);
        s.setBackgroundColor(Ui.BG);
        s.addView(root);
        setContentView(s);
    }
}
