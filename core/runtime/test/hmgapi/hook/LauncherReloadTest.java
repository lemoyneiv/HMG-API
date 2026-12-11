package hmgapi.hook;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Off-car tests for LauncherReloadState:
 * - tracks only the Launcher home activity class (never other activities in the process);
 * - diffs public/state.json so toggling a mod with a tile schedules one reload while
 *   non-tile mods and setting changes schedule none;
 * - never calls Activity.recreate() while Launcher is stopped in the background (Android
 *   4.4 relaunches stopped activities with notResumed=false) or while Launcher is already
 *   started on screen; instead, coalesces requests and recreates once on the Launcher's
 *   next onActivityStarted transition, keeping subsequent toggles working reliably.
 */
public final class LauncherReloadTest {
    private static final String LAUNCHER = "com.android.launcher3.Launcher";
    private static final String OTHER = "com.android.launcher3.SettingsActivity";

    static int fail;

    static void check(String what, boolean ok) {
        System.out.println((ok ? "ok    " : "FAIL  ") + what);
        if (!ok) fail = 1;
    }

    static final class FakeActivity {
        final String label;
        boolean alive = true;

        FakeActivity(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    static final class Harness implements LauncherReloadState.Out {
        final List<Runnable> mainQueue = new ArrayList<Runnable>();
        final List<String> recreated = new ArrayList<String>();
        int notified;
        int mainPosts;

        @Override
        public boolean isAlive(Object activity) {
            return activity instanceof FakeActivity && ((FakeActivity) activity).alive;
        }

        @Override
        public void notifyMenuChanged() {
            notified++;
        }

        @Override
        public void postMain(Runnable r) {
            mainPosts++;
            mainQueue.add(r);
        }

        @Override
        public void recreate(Object activity) {
            recreated.add(String.valueOf(activity));
        }

        void drainMain() {
            while (!mainQueue.isEmpty()) {
                Runnable r = mainQueue.remove(0);
                r.run();
            }
        }
    }

    private static Map<String, Object> modsMap(Object... pairs) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) {
            String id = (String) pairs[i];
            Boolean on = (Boolean) pairs[i + 1];
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("enabled", on);
            m.put("version", "1.0.0");
            out.put(id, m);
        }
        return out;
    }

    public static void main(String[] args) {
        Set<String> classes = new HashSet<String>(Arrays.asList(LAUNCHER));
        Set<String> tileMods = new HashSet<String>(Arrays.asList("tile-a", "tile-b"));

        // 1. Before any Launcher activity exists, request() notifies all_menu but returns false
        Harness h = new Harness();
        LauncherReloadState st = new LauncherReloadState(classes, Collections.<String, Boolean>emptyMap(), h);
        check("request before Launcher created returns false and notifies menu",
                !st.request() && h.notified == 1 && h.recreated.isEmpty());

        // 2. Non-Launcher activities in com.android.launcher3 are ignored completely
        FakeActivity other = new FakeActivity("settings");
        st.onActivityCreated(other, OTHER);
        st.onActivityStarted(other, OTHER);
        st.onActivityResumed(other, OTHER);
        check("other activity in launcher process is not tracked", !st.request() && h.recreated.isEmpty());

        // 3. Stopped Launcher in background (Android 4.4 safety): toggling a tile mod NEVER calls
        //    recreate() while stopped; it recreates once on the next onActivityStarted, and a
        //    second toggle after leaving Home again also reloads cleanly!
        h = new Harness();
        st = new LauncherReloadState(classes, null, h);
        st.seedModState(tileMods, modsMap("tile-a", Boolean.TRUE, "tile-b", Boolean.FALSE, "plain", Boolean.TRUE));
        FakeActivity home1 = new FakeActivity("home-1");
        st.onActivityCreated(home1, LAUNCHER);
        st.onActivityStarted(home1, LAUNCHER);
        st.onActivityResumed(home1, LAUNCHER);
        // Owner opens HMG-API app -> Launcher stops
        st.onActivityPaused(home1, LAUNCHER);
        st.onActivityStopped(home1, LAUNCHER);

        // Non-tile mod toggled -> no reload
        check("toggling a mod without a tile requests no reload",
                !st.onLiveMods(tileMods, modsMap("tile-a", Boolean.TRUE, "tile-b", Boolean.FALSE, "plain", Boolean.FALSE))
                        && h.notified == 0 && h.mainPosts == 0);

        // Tile mod toggled twice while stopped in background -> coalesced, NO background recreate()!
        check("toggling tile-b on while stopped schedules pending reload",
                st.onLiveMods(tileMods, modsMap("tile-a", Boolean.TRUE, "tile-b", Boolean.TRUE, "plain", Boolean.FALSE)));
        check("toggling tile-a off while still stopped coalesces into same pending reload",
                st.onLiveMods(tileMods, modsMap("tile-a", Boolean.FALSE, "tile-b", Boolean.TRUE, "plain", Boolean.FALSE)));
        h.drainMain();
        check("no recreate() runs while Launcher is stopped in background",
                h.recreated.isEmpty() && h.mainPosts == 0 && h.notified == 2);

        // Owner returns to Home -> onActivityStarted fires and schedules one recreate()
        st.onActivityStarted(home1, LAUNCHER);
        st.onActivityResumed(home1, LAUNCHER);
        check("next onActivityStarted posts exactly one main-thread recreate", h.mainPosts == 1);
        h.drainMain();
        check("home-1 recreated once on return to Home", Arrays.asList("home-1").equals(h.recreated));

        // Simulate Android destroying home-1 and starting recreated home-2: must NOT loop!
        st.onActivityPaused(home1, LAUNCHER);
        st.onActivityStopped(home1, LAUNCHER);
        home1.alive = false;
        st.onActivityDestroyed(home1, LAUNCHER);
        FakeActivity home2 = new FakeActivity("home-2");
        st.onActivityCreated(home2, LAUNCHER);
        st.onActivityStarted(home2, LAUNCHER);
        st.onActivityResumed(home2, LAUNCHER);
        h.drainMain();
        check("recreated home-2 does not trigger a second recreate loop",
                Arrays.asList("home-1").equals(h.recreated) && h.mainPosts == 1);

        // Owner leaves Home again, toggles tile-a back on, and returns -> second reload works!
        st.onActivityPaused(home2, LAUNCHER);
        st.onActivityStopped(home2, LAUNCHER);
        check("second toggle after first recreate schedules pending reload",
                st.onLiveMods(tileMods, modsMap("tile-a", Boolean.TRUE, "tile-b", Boolean.TRUE, "plain", Boolean.FALSE)));
        h.drainMain();
        check("still no recreate while stopped", Arrays.asList("home-1").equals(h.recreated));
        st.onActivityStarted(home2, LAUNCHER);
        h.drainMain();
        check("second return to Home recreates home-2 cleanly",
                Arrays.asList("home-1", "home-2").equals(h.recreated));

        // 4. Reload requested while owner is actively looking at Home (started == true):
        //    never recreates mid-interaction (nor after translucent pause/resume), only after
        //    onActivityStopped -> next onActivityStarted.
        FakeActivity home3 = new FakeActivity("home-3");
        st.onActivityCreated(home3, LAUNCHER);
        st.onActivityStarted(home3, LAUNCHER);
        st.onActivityResumed(home3, LAUNCHER);
        check("ModContext.reloadLauncher() while visible returns true without immediate recreate",
                st.request() && Arrays.asList("home-1", "home-2").equals(h.recreated));
        // Translucent overlay pauses and resumes without stopping -> still no mid-screen flash
        st.onActivityPaused(home3, LAUNCHER);
        st.onActivityResumed(home3, LAUNCHER);
        h.drainMain();
        check("pause/resume without stop does not flash Home screen",
                Arrays.asList("home-1", "home-2").equals(h.recreated));
        // Owner leaves Home (stop) -> still no background recreate!
        st.onActivityPaused(home3, LAUNCHER);
        st.onActivityStopped(home3, LAUNCHER);
        h.drainMain();
        check("onActivityStopped does not recreate in background",
                Arrays.asList("home-1", "home-2").equals(h.recreated));
        // Owner returns to Home (start) -> recreates once!
        st.onActivityStarted(home3, LAUNCHER);
        h.drainMain();
        check("next onActivityStarted after leaving Home recreates home-3",
                Arrays.asList("home-1", "home-2", "home-3").equals(h.recreated));

        // 5. If Launcher stops again before the posted main-thread runnable runs, pendingReload
        //    is preserved rather than calling recreate() on a stopped activity.
        FakeActivity home4 = new FakeActivity("home-4");
        st.onActivityCreated(home4, LAUNCHER);
        st.onActivityStarted(home4, LAUNCHER);
        st.onActivityStopped(home4, LAUNCHER);
        st.request();
        st.onActivityStarted(home4, LAUNCHER);
        // Before mainQueue drains, another app pre-empts and stops Launcher:
        st.onActivityStopped(home4, LAUNCHER);
        h.drainMain();
        check("if Launcher stops before posted runnable runs, stopped recreate is skipped",
                Arrays.asList("home-1", "home-2", "home-3").equals(h.recreated));
        st.onActivityStarted(home4, LAUNCHER);
        h.drainMain();
        check("pending reload survives and runs on the following onActivityStarted",
                Arrays.asList("home-1", "home-2", "home-3", "home-4").equals(h.recreated));

        System.exit(fail);
    }
}
