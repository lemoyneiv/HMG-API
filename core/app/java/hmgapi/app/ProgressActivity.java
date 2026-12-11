package hmgapi.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.util.HashMap;
import java.util.Map;

/**
 * The progress screen of an HMG-API install, update or uninstall, on every route (the USB
 * stick, the app's Updates, adb). install.sh and uninstall.sh write /data/hmgapi/public/progress
 * at each step (lib.sh, progress_begin) and start this screen with the car in P; the app's
 * Updates opens it too. It only reads that file: leaving the screen never stops the installer.
 *
 * File: key=value lines. op install|update|uninstall, version, step, steps, text, state
 * running|done|failed, result, restart no|owner|auto, source usb|app|adb, pid, shown.
 */
public class ProgressActivity extends Activity {
    static final String FILE = "/data/hmgapi/public/progress";
    /** extra: only a file written at or after this time (ms) counts; an older one is the last run's */
    static final String SINCE = "since";

    private final Handler tick = new Handler();
    private TextView title, stepLine, stepText, note, result;
    private ProgressBar bar;
    private LinearLayout buttons;
    private long since;
    private int gone;   // polls in a row that found the installer's pid gone
    private String shownEnd = "";

    /** open the screen for a run that's about to start (the app's own update) */
    static void openFor(Activity a) {
        a.startActivity(new Intent(a, ProgressActivity.class).putExtra(SINCE, System.currentTimeMillis() - 2000));
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        since = getIntent().getLongExtra(SINCE, 0);
        LinearLayout page = Ui.page(this);
        Ui.text(page, "HMG-API", 18, false, Ui.GREY);
        title = Ui.text(page, "", 34, true, Ui.TEXT);
        Ui.gap(page, 16);
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        Drawable back = Ui.box(this, Ui.PANEL2, 0, 8);
        Drawable front = new ClipDrawable(Ui.box(this, Ui.ACCENT, 0, 8), Gravity.LEFT, ClipDrawable.HORIZONTAL);
        LayerDrawable layers = new LayerDrawable(new Drawable[] {back, front});
        layers.setId(0, android.R.id.background);
        layers.setId(1, android.R.id.progress);
        bar.setProgressDrawable(layers);
        page.addView(bar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 14)));
        Ui.gap(page, 12);
        stepLine = Ui.text(page, "", 20, false, Ui.GREY);
        stepText = Ui.text(page, "", 26, false, Ui.TEXT);
        Ui.gap(page, 16);
        result = Ui.text(page, "", 24, true, Ui.TEXT);
        note = Ui.text(page, "", 22, false, Ui.WARN);
        Ui.gap(page, 12);
        buttons = Ui.row(this);
        page.addView(buttons);
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        since = i.getLongExtra(SINCE, 0);
        shownEnd = "";
    }

    @Override
    protected void onResume() {
        super.onResume();
        tick.post(poll);
    }

    @Override
    protected void onPause() {
        super.onPause();
        tick.removeCallbacks(poll);
    }

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            show(read());
            tick.postDelayed(this, 500);
        }
    };

    /** the file's lines, or null when there's none (or only an older run's) */
    private Map<String, String> read() {
        File f = new File(FILE);
        if (!f.isFile() || (since > 0 && f.lastModified() < since)) return null;
        Map<String, String> m = new HashMap<String, String>();
        BufferedReader r = null;
        try {
            r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            for (String l; (l = r.readLine()) != null; ) {
                int e = l.indexOf('=');
                if (e > 0) m.put(l.substring(0, e), l.substring(e + 1));
            }
        } catch (Exception e) {
            return null;
        } finally {
            try {
                if (r != null) r.close();
            } catch (Exception ignored) {
            }
        }
        return m;
    }

    private static int num(Map<String, String> m, String k) {
        try {
            return Integer.parseInt(m.get(k));
        } catch (Exception e) {
            return 0;
        }
    }

    private static String get(Map<String, String> m, String k) {
        String v = m.get(k);
        return v == null ? "" : v;
    }

    private void show(Map<String, String> m) {
        if (m == null) {
            title.setText(since > 0 ? "Starting…" : "Nothing is being installed");
            bar.setVisibility(since > 0 ? View.VISIBLE : View.GONE);
            bar.setMax(1);
            bar.setProgress(0);
            stepLine.setText("");
            stepText.setText("");
            result.setText("");
            note.setText("");
            if (since == 0) end("none", "no");
            return;
        }
        String op = get(m, "op"), v = get(m, "version"), state = get(m, "state"), source = get(m, "source");
        String customTitle = get(m, "title");
        String noun = "update".equals(op) ? "update" : "uninstall".equals(op) ? "uninstall" : "install";
        String name = v.isEmpty() ? "HMG-API" : "HMG-API " + v;
        int step = num(m, "step"), steps = Math.max(1, num(m, "steps"));
        bar.setVisibility(View.VISIBLE);
        bar.setMax(steps);
        bar.setProgress(Math.min(step, steps));
        if ("running".equals(state)) {
            int pid = num(m, "pid");
            gone = pid > 0 && !new File("/proc/" + pid).exists() ? gone + 1 : 0;
        }
        if ("running".equals(state) && gone < 3) {
            title.setText(!customTitle.isEmpty() ? customTitle
                    : "update".equals(op) ? "Updating HMG-API" + (v.isEmpty() ? "" : " to " + v)
                    : "uninstall".equals(op) ? "Uninstalling HMG-API" : "Installing " + name);
            stepLine.setText(step > 0 ? "Step " + step + " of " + steps : "");
            stepText.setText(get(m, "text"));
            result.setText("");
            note.setTextColor(Ui.WARN);
            note.setText("Keep the car in P and switched on" + ("usb".equals(source) ? ", and leave the USB stick in." : ".")
                    + "\nYou can leave this screen: the " + noun + " goes on.");
            end("running", "no");
        } else if ("running".equals(state)) {
            title.setText("The " + noun + " stopped before it finished");
            stepLine.setText("At step " + step + " of " + steps);
            stepText.setText(get(m, "text"));
            result.setTextColor(Ui.WARN);
            result.setText("The head unit may have restarted or lost power while it ran.");
            note.setTextColor(Ui.GREY);
            note.setText("Open HMG-API to see its status, and run the " + noun
                    + ("usb".equals(source) ? " again from the USB stick." : " again."));
            end("stopped", "no");
        } else if ("done".equals(state)) {
            title.setText(!customTitle.isEmpty() ? customTitle
                    : "uninstall".equals(op) ? "HMG-API uninstalled" : "update".equals(op) ? name + " updated" : name + " installed");
            stepLine.setText("");
            stepText.setText("");
            result.setTextColor(Ui.GREEN);
            result.setText(get(m, "result"));
            String restart = get(m, "restart");
            note.setTextColor(Ui.TEXT);
            note.setText("auto".equals(restart) ? "The head unit restarts by itself in a few seconds. Take the USB stick out once it has."
                    : "owner".equals(restart) ? "Restart the head unit to finish." : "");
            end("done", restart);
        } else {
            title.setText(!customTitle.isEmpty() ? customTitle
                    : "HMG-API wasn't " + ("update".equals(op) ? "updated" : "uninstall".equals(op) ? "uninstalled" : "installed"));
            stepLine.setText(step > 0 ? "At step " + step + " of " + steps : "");
            stepText.setText(get(m, "text"));
            result.setTextColor(Ui.ERROR);
            result.setText(get(m, "result"));
            note.setTextColor(Ui.GREY);
            note.setText("usb".equals(source) ? "The full log is HMGAPI/install.log on the USB stick."
                    : "The full log is in HMG-API's Logs (install.log).");
            end("failed", "no");
        }
    }

    /** the buttons for a state, made once per state */
    private void end(String state, String restart) {
        String key = state + "/" + restart;
        if (key.equals(shownEnd)) return;
        shownEnd = key;
        buttons.removeAllViews();
        if ("running".equals(state)) {
            Ui.button(buttons, "Leave this screen", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    finish();
                }
            });
            return;
        }
        if ("owner".equals(restart)) {
            Ui.button(buttons, "Restart now", true, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    restart();
                }
            });
        }
        if ("failed".equals(state) || "stopped".equals(state)) {
            Ui.button(buttons, "Open HMG-API", true, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    startActivity(new Intent(ProgressActivity.this, MainActivity.class));
                    finish();
                }
            });
        }
        if (!"auto".equals(restart)) {
            Ui.button(buttons, "owner".equals(restart) ? "Later" : "Close", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    finish();
                }
            });
        }
    }

    private void restart() {
        note.setText("Restarting…");
        new Ui.Job<Hmgapid.Result>() {
            @Override
            Hmgapid.Result work() throws Exception {
                return Hmgapid.call("reboot");
            }

            @Override
            void done(Hmgapid.Result r, Exception e) {
                if (e != null || r.code != 0) {
                    note.setText("Couldn't restart: " + (e != null ? e.getMessage() : r.output.trim())
                            + ". Restart the head unit yourself.");
                }
            }
        }.start(this);
    }
}
