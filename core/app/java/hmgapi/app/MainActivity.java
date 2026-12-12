package hmgapi.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

/**
 * HMG-API's app: a top bar (what HMG-API is doing on this car: hooks, changes not
 * applied yet, a restart needed; Apply changes, USB updates, Restart) over four
 * tabs: Mods (each mod's state, switch, settings and log), Settings (HMG-API's own,
 * by category), Car Report, Logs.
 */
public class MainActivity extends Activity {
    static final String[] TABS = { "Installed mods", "Catalogue", "Updates", "Settings", "Car Report", "Logs" };
    static final int MODS = 0, CATALOGUE = 1, UPDATES_TAB = 2, SETTINGS = 3, REPORT = 4, LOGS = 5;
    private LinearLayout pills;
    private FrameLayout content;
    private final TextView[] tabs = new TextView[TABS.length];
    private final View[] marks = new View[TABS.length];
    int current;   // the tab shown (ProblemPage redraws only its own)
    private boolean pendingChanges;
    private boolean planning;   // plan() is running: the status pill comes from its answer
    /** the mod settings on screen (Mods tab), saved before Apply or a change of screen */
    SettingsForm form;
    private int statusRun;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BG);

        // top bar
        LinearLayout top = Ui.row(this);
        top.setBackgroundColor(Ui.PANEL);
        top.setPadding(Ui.dp(this, 20), Ui.dp(this, 12), Ui.dp(this, 20), Ui.dp(this, 12));
        ImageView logo = new ImageView(this);
        logo.setImageResource(getApplicationInfo().icon);
        top.addView(logo, new LinearLayout.LayoutParams(Ui.dp(this, 56), Ui.dp(this, 56)));
        LinearLayout title = Ui.column(this);
        title.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 24), 0);
        Ui.text(title, "HMG-API", 26, true, Ui.TEXT).setPadding(0, 0, 0, 0);
        Ui.text(title, subtitle(), 15, false, Ui.GREY).setPadding(0, 0, 0, 0);
        top.addView(title);
        pills = Ui.row(this);
        top.addView(pills, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        LinearLayout actions = Ui.row(this);
        Ui.button(actions, "Apply changes", true, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                saveThen(new Runnable() {
                    @Override
                    public void run() {
                        plan();
                    }
                }, false);
            }
        });
        Ui.button(actions, "Check USB updates", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivityForResult(new Intent(MainActivity.this, UpdatesActivity.class), UPDATES);
            }
        });
        Ui.button(actions, "Restart unit", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Park.confirmRestart(MainActivity.this);
            }
        });
        top.addView(actions);
        root.addView(top);

        // tabs
        LinearLayout tabRow = Ui.row(this);
        tabRow.setPadding(Ui.dp(this, 20), Ui.dp(this, 8), Ui.dp(this, 20), 0);
        for (int i = 0; i < TABS.length; i++) {
            final int n = i;
            LinearLayout t = Ui.column(this);
            tabs[i] = new TextView(this);
            tabs[i].setText(i == UPDATES_TAB ? updatesLabel() : TABS[i]);
            Ui.size(tabs[i], 21);
            tabs[i].setPadding(Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 8));
            t.addView(tabs[i]);
            marks[i] = new View(this);
            marks[i].setBackground(Ui.box(this, Ui.ACCENT, 0, 2));
            int w = (int) tabs[i].getPaint().measureText(TABS[i]) + Ui.dp(this, 8);   // the underline: as wide as its name
            t.addView(marks[i], new LinearLayout.LayoutParams(w, Ui.dp(this, 4)));
            t.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    saveThen(new Runnable() {
                        @Override
                        public void run() {
                            show(n);
                        }
                    });
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = Ui.dp(this, 44);
            tabRow.addView(t, lp);
        }
        root.addView(tabRow);
        View rule = new View(this);
        rule.setBackgroundColor(Ui.LINE);
        root.addView(rule, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1));
        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
        show(getIntent().getIntExtra("tab", 0));
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (form != null) form.flush(null);   // leaving with a text field open: keep what was typed
    }

    /** Saves mod settings still being edited, then runs next; doesn't if they can't be saved (the form says why). */
    void saveThen(Runnable next) {
        saveThen(next, true);
    }

    /** status: refresh the top bar's pills after a save (Apply doesn't: its plan sets them) */
    void saveThen(final Runnable next, final boolean status) {
        if (form == null) {
            next.run();
            return;
        }
        final boolean[] saved = { false };
        saved[0] = form.flush(new Runnable() {
            @Override
            public void run() {
                next.run();
                if (status && saved[0]) refreshStatus();
            }
        });
    }

    void show(int n) {
        current = n;
        form = null;
        for (int i = 0; i < TABS.length; i++) {
            tabs[i].setTextColor(i == n ? Ui.TEXT : Ui.GREY);
            tabs[i].setTypeface(i == n ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            marks[i].setVisibility(i == n ? View.VISIBLE : View.INVISIBLE);
        }
        content.removeAllViews();
        tabs[UPDATES_TAB].setText(updatesLabel());
        View v = n == MODS ? new ModsTab(this).view() : n == CATALOGUE ? new CatalogTab(this).view()
                : n == UPDATES_TAB ? new UpdatesTab(this).view() : n == SETTINGS ? new SettingsTab(this).view()
                : n == REPORT ? new ReportTab(this).view() : new LogsTab(this).view();
        content.addView(v);
    }

    /** "Updates (n)" when the last check found any (public/updates.json, written by the engine) */
    static String updatesLabel() {
        try {
            int n = new org.json.JSONObject(UsbFolders.read(new java.io.File("/data/hmgapi/public/updates.json"))).optInt("count");
            return n > 0 ? "Updates (" + n + ")" : "Updates";
        } catch (Exception e) {
            return "Updates";
        }
    }

    /** "1.0.0 · Kia EV6 (usa 260507)" from the hook runtime's status */
    static String subtitle() {
        try {
            JSONObject s = new JSONObject(HmgApiStatus.json);
            JSONObject map = s.optJSONObject("map");
            return s.optString("hmgapi") + (map != null && map.has("car") ? "  ·  " + map.optString("car") : "");
        } catch (Exception e) {
            return "hooks not running";
        }
    }

    // ---- status: hooks, changes not applied, restart needed

    void refreshStatus() {
        final int run = ++statusRun;   // an older check finishing later doesn't add its pill too
        pills.removeAllViews();
        hooksPill(run);
        afterNemesisPill();
        if (safeMode()) Ui.pill(pills, "Safe mode: mods off", Ui.WARN);
        if (restartNeeded()) Ui.pill(pills, "Restart needed", Ui.WARN);
        if (planning) return;   // back from Updates: plan() asks already (two at once only wait on each other)
        new Ui.Job<Boolean>() {
            @Override
            Boolean work() throws Exception {
                Hmgapid.Result r = Hmgapid.call(600000, "engine", "plan");
                return r.code == 0 && changes(r.output);
            }

            @Override
            void done(Boolean changed, Exception e) {
                if (run != statusRun) return;
                pendingChanges = e == null && Boolean.TRUE.equals(changed);
                if (pendingChanges) Ui.pill(pills, "Changes not applied", Ui.WARN);
            }
        }.start(this);
    }

    private void hooksPill(int run) {
        try {
            JSONObject map = new JSONObject(HmgApiStatus.json).optJSONObject("map");
            if (map == null || !map.optBoolean("on")) Ui.pill(pills, "Hooks off for this car", Ui.WARN);
            else Ui.pill(pills, "Hooks on" + (map.optBoolean("checked_here") || "verified".equals(map.optString("status"))
                    ? " (map checked)" : ""), Ui.ACCENT);
        } catch (Exception e) {
            whyNotRunning(run, Ui.pill(pills, "Hooks not running", Ui.ERROR));
        }
    }

    /** the public state (state.json, written by the engine), or an empty one */
    static JSONObject publicState() {
        try {
            return new JSONObject(SettingsTab.read(new java.io.File("/data/hmgapi/public/state.json")));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    /** safe mode on (hmgapi.engine.Safe): every mod off */
    static boolean safeMode() {
        return publicState().optBoolean("safe");
    }

    /**
     * After NEMESIS was removed, HMG-API checks its own state once at the next start
     * (after-nemesis.sh, /data/hmgapi/public/after-nemesis): a pill with what it found. HMG-API
     * names what NEMESIS left and doesn't touch it. An all-clear, or only what NEMESIS left, can be
     * hidden; HMG-API's own problems stay until a later start finds them gone. The script checks
     * again at each start while anything is off, and rewrites the file (a new "when", so a hidden
     * notice shows again) only when what it found changes.
     */
    static final String AFTER_NEMESIS = "/data/hmgapi/public/after-nemesis";

    private void afterNemesisPill() {
        final java.util.List<String> lines = new java.util.ArrayList<String>();
        java.io.BufferedReader r = null;
        try {
            r = new java.io.BufferedReader(new java.io.InputStreamReader(new java.io.FileInputStream(AFTER_NEMESIS), "UTF-8"));
            for (String l; (l = r.readLine()) != null; ) lines.add(l);
        } catch (Exception e) {
            return;   // no file: NEMESIS never left this unit (or never was on it)
        } finally {
            try {
                if (r != null) r.close();
            } catch (Exception ignored) {
            }
        }
        String when = "", result = "";
        int n = 0;
        final StringBuilder own = new StringBuilder(), left = new StringBuilder(), notes = new StringBuilder();
        for (String l : lines) {
            int sp = l.indexOf(' ');
            String k = sp < 0 ? l : l.substring(0, sp), v = sp < 0 ? "" : l.substring(sp + 1);
            if ("when".equals(k)) when = v;
            else if ("result".equals(k)) result = v;
            else if ("ok".equals(k)) own.append("✓ ").append(v).append('\n');
            else if ("problem".equals(k)) { own.append("✗ ").append(v).append('\n'); n++; }
            else if ("leftover".equals(k)) { left.append("• ").append(v).append('\n'); n++; }
            else if ("note".equals(k)) notes.append("• ").append(v).append('\n');
        }
        final boolean ok = "ok".equals(result);
        final boolean hideable = !"problems".equals(result);   // only what NEMESIS left, or nothing: the owner may hide it
        final String key = when;
        final SharedPreferences prefs = getSharedPreferences("hmgapi", MODE_PRIVATE);
        if (hideable && key.equals(prefs.getString("after_nemesis_hidden", null))) return;
        TextView pill = Ui.pill(pills, ok ? "NEMESIS removed: HMG-API checked"
                : hideable ? "After NEMESIS: " + n + " left by NEMESIS" : "After NEMESIS: " + n + " to look at",
                ok ? Ui.ACCENT : Ui.WARN);
        final String text = "HMG-API checked its own state after NEMESIS was removed (" + when + ").\n\n"
                + "HMG-API:\n" + own
                + (left.length() > 0 ? "\nLeft by NEMESIS (HMG-API doesn't touch these):\n" + left : "")
                + (notes.length() > 0 ? "\nWorth knowing:\n" + notes : "");
        pill.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                AlertDialog.Builder d = new AlertDialog.Builder(MainActivity.this)
                        .setTitle(ok ? "NEMESIS removed" : "After removing NEMESIS").setMessage(text.trim())
                        .setPositiveButton("OK", null);
                if (hideable) {
                    d.setNegativeButton("Hide this", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface x, int which) {
                            prefs.edit().putString("after_nemesis_hidden", key).apply();
                            refreshStatus();
                        }
                    });
                }
                d.show();
            }
        });
    }

    /**
     * Hooks not running: the boot guard says whether it turned them off and why (engine
     * boot-guard). Tapping the pill shows that, with a reset (then a restart) when it tripped.
     */
    private void whyNotRunning(final int run, final TextView pill) {
        new Ui.Job<Hmgapid.Result>() {
            @Override
            Hmgapid.Result work() throws Exception {
                return Hmgapid.call("engine", "boot-guard");
            }

            @Override
            void done(Hmgapid.Result r, Exception e) {
                if (run != statusRun || e != null || r.code != 0) return;
                final String out = r.output.trim();
                final boolean tripped = out.contains("boot guard: tripped");
                TextView p = pill;
                if (tripped) {
                    // in the place of the pill it replaces, ahead of the pills added after it
                    int at = pills.indexOfChild(pill);
                    pills.removeView(pill);
                    p = Ui.pill(pills, "Hooks off: boot guard", Ui.ERROR);
                    if (at >= 0) {
                        pills.removeView(p);
                        pills.addView(p, at);
                    }
                }
                p.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        bootGuard(out, tripped);
                    }
                });
            }
        }.start(this);
    }

    private void bootGuard(String out, boolean tripped) {
        String why = null;
        StringBuilder counts = new StringBuilder();
        for (String l : out.split("\n")) {
            if (l.startsWith("why: ")) why = l.substring(5);
            else if (l.startsWith("starts ") || l.startsWith("hook/disable")) counts.append(l).append('\n');
        }
        AlertDialog.Builder d = new AlertDialog.Builder(this).setTitle(tripped ? "HMG-API's boot guard turned its hooks off" : "Hooks not running");
        if (tripped) {
            d.setMessage((why != null ? why + "\n\n" : "")
                    + "Mods with code don't run until you reset it. Turn off or remove the mod you added or changed last, "
                    + "then reset: hooks are back on after the restart. If Android fails again, the guard turns them off again.\n\n"
                    + counts.toString().trim())
                    .setNegativeButton("Not now", null)
                    .setPositiveButton("Reset and restart", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface di, int which) {
                            resetBootGuard();
                        }
                    });
        } else {
            d.setMessage("The boot guard didn't turn them off.\n\n" + counts.toString().trim()).setPositiveButton("OK", null);
        }
        d.show();
    }

    private void resetBootGuard() {
        new Ui.Job<Hmgapid.Result>() {
            @Override
            Hmgapid.Result work() throws Exception {
                return Hmgapid.call("engine", "boot-guard", "reset");
            }

            @Override
            void done(Hmgapid.Result r, Exception e) {
                if (e == null && r.code == 0) restart();
                else message("Couldn't reset the boot guard", e != null ? Hmgapid.unreachable(e) : r.output.trim());
            }
        }.start(this);
    }

    /** the boot this process runs in (to the 10 s): a restart flag is only for the boot it was set in */
    static long boot() {
        return (System.currentTimeMillis() - SystemClock.elapsedRealtime()) / 10000;
    }

    boolean restartNeeded() {
        // boot.sh rolled a cut-off apply back and waits for the car to be parked to restart, or left it to the owner
        if (new java.io.File("/data/hmgapi/public/restart-needed").isFile()) return true;
        return getSharedPreferences("hmgapi", MODE_PRIVATE).getLong("restart_boot", -1) == boot();
    }

    /** a change that takes effect at the next restart (a mod with code on or off, OTA updates) */
    void needRestart() {
        SharedPreferences p = getSharedPreferences("hmgapi", MODE_PRIVATE);
        p.edit().putLong("restart_boot", boot()).apply();
        refreshStatus();
    }

    // ---- apply (engine plan first, then apply on confirmation)

    static final int UPDATES = 1;

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (request == UPDATES && current == MODS) show(MODS);   // the Mods tab again: new mods, versions, the updates count
        if (request == UPDATES && result == RESULT_OK) plan();   // mods were installed: apply them (plan first)
    }

    void plan() {
        final AlertDialog wait = new AlertDialog.Builder(this).setMessage("Checking what would change…").show();
        planning = true;
        new Ui.Job<Hmgapid.Result>() {
            @Override
            Hmgapid.Result work() throws Exception {
                return Hmgapid.call(600000, "engine", "plan");
            }

            @Override
            void done(Hmgapid.Result r, Exception e) {
                wait.dismiss();
                planning = false;
                statusRun++;   // this answer is newer than any check still running
                boolean changed = e == null && r.code == 0 && changes(r.output);
                if (changed && !pendingChanges) Ui.pill(pills, "Changes not applied", Ui.WARN);
                pendingChanges = changed;
                if (e != null) {
                    message("Couldn't check", e.getMessage());
                    return;
                }
                String shown = readable(r.output);
                if (r.code != 0) {
                    message("Can't apply", shown);
                    return;
                }
                if (!changes(r.output)) {
                    message("Nothing to change", restartNeeded() ? "Everything is applied. Mods with code start or stop at the next restart."
                            : "Everything is applied.");
                    return;
                }
                final boolean files = filesChange(r.output);
                new AlertDialog.Builder(MainActivity.this).setTitle("Apply these changes?")
                        .setMessage(files ? shown + "\n\nThis changes system files, so it only starts with the car in P. " + Park.STAY : shown)
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Apply", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int which) {
                                if (!files) {
                                    apply(false);
                                    return;
                                }
                                Park.then(MainActivity.this, APPLYING, new Park.Go() {
                                    @Override
                                    public void go(boolean unknownOk) {
                                        apply(unknownOk);
                                    }
                                });
                            }
                        }).show();
            }
        }.start(this);
    }

    static final String APPLYING = "Applying changes to system files";

    private void apply(final boolean unknownOk) {
        final AlertDialog wait = new AlertDialog.Builder(this)
                .setMessage("Applying… (rebuilding apps can take a few minutes; leave the head unit on)").setCancelable(false).show();
        new Ui.Job<Hmgapid.Result>() {
            @Override
            Hmgapid.Result work() throws Exception {
                return Hmgapid.call(900000, Park.with(unknownOk, "engine", "apply"));
            }

            @Override
            void done(Hmgapid.Result r, Exception e) {
                wait.dismiss();
                if (e != null) {
                    message("Lost contact while applying", e.getMessage() + ". The apply finishes on its own; open HMG-API again to check.");
                    return;
                }
                // the car left P since the check (or gives no reading): nothing was changed
                if (Park.refused(MainActivity.this, r, APPLYING, new Park.Go() {
                    @Override
                    public void go(boolean ok) {
                        apply(ok);
                    }
                })) return;
                boolean restart = restartNeeded() || r.output.contains("restart the head unit");
                if (r.output.contains("restart the head unit")) needRestart();
                AlertDialog.Builder d = new AlertDialog.Builder(MainActivity.this)
                        .setTitle(r.code == 0 ? (restart ? "Applied: restart to finish" : "Applied") : "Not applied")
                        .setMessage(readable(r.output));
                if (r.code == 0 && restart) {
                    d.setNegativeButton("Later", null).setPositiveButton("Restart now", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface x, int which) {
                            restart();
                        }
                    });
                } else {
                    d.setPositiveButton("OK", null);
                }
                d.show();
                refreshStatus();
                show(current);
            }
        }.start(this);
    }

    void message(String title, String text) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(text).setPositiveButton("OK", null).show();
    }

    /** Does an engine plan change files on /system (only in P: hmgapi.engine.ParkGate)? */
    static boolean filesChange(String out) {
        for (String l : out.split("\n")) {
            if (l.startsWith("change ") || l.startsWith("update ") || l.startsWith("restore ")) return true;
        }
        return false;
    }

    /** Does an engine plan change anything? */
    static boolean changes(String out) {
        for (String l : out.split("\n")) {
            if (l.startsWith("change ") || l.startsWith("update ") || l.startsWith("restore ")) return true;
            if (l.startsWith("setting ")) return true;
        }
        return false;
    }

    /** Engine output for people: no unchanged files, md5s or per-file write lines. */
    static String readable(String out) {
        StringBuilder b = new StringBuilder();
        for (String l : out.split("\n")) {
            if (l.startsWith("same ") || l.startsWith("wrote ") || l.startsWith("ok ")) continue;
            l = l.replaceAll(" -> [0-9a-f]{32}", "").replaceAll("^([a-z]+) +", "$1  ");
            b.append(l).append('\n');
        }
        return b.toString().trim();
    }

    void restart() {
        Park.restart(this);
    }
}
