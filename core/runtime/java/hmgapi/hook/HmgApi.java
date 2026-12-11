package hmgapi.hook;

import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.database.Cursor;
import android.graphics.drawable.Drawable;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * HMG-API's own hooks. In the zygote: load the installed mods (Mods) and hook
 * ActivityThread.handleBindApplication (every app start: package, process,
 * class loader). In the launcher and the home-screen editor (HomeSetting): the
 * mods' launcher entries in their all-apps menu.
 *
 * Launcher_WP3 builds that list in com.android.launcher3.view.a.g.load() as
 * a/Q(g, Context, package, class, iconId, disabledIconId, titleId) entries
 * with ids from its own resources, and drops any saved menu item that isn't on
 * the list. HMG-API adds a Q per entry with made-up ids (0x7f7e00xx, a resource
 * type the launcher doesn't have) and answers Resources.getDrawable/getText for
 * those ids with the target activity's own icon and label. Launching is the
 * launcher's: it starts MAIN/LAUNCHER on the entry's package and class.
 *
 * HomeSetting (Edit menu) has the same design: entries allmenuedit/c(z,
 * Context, package, class, ids) in the static list allmenuedit/z.cs filled
 * by z.load(), matched against the saved menu by package and class. HMG-API
 * adds the same entries there, so the editor can show, move and save them.
 *
 * The saved menu (HomeSetting provider all_menu, one JSON row per profile) is
 * synced at the launcher's first menu load: a new entry goes into the first
 * "Empty view" slot (the owner's placement is kept after that), and a HMG-API
 * item (itemId >= 9000) whose mod is gone becomes an empty slot again.
 */
final class HmgApi {
    private HmgApi() {}

    static void i(String msg) { Bridge.log(4, msg); }

    static void e(String msg, Throwable t) { Bridge.log(6, msg + ": " + Bridge.trace(t)); }

    /**
     * In the zygote: this car's hook map first (CarMap). Without a good one, HMG-API's
     * hooks and the mods stay off; the only hook left is the one that tells the
     * HMG-API app why (Android's own names, the same on every car).
     */
    @SuppressWarnings("unchecked")
    static void zygoteInit() {
        java.util.Map<String, Object> lj = null;
        try {
            java.io.File f = new java.io.File(Mods.SETTINGS, "hmgapi.json");
            if (f.isFile()) lj = hmgapi.engine.Json.object(Mods.read(f));
        } catch (Exception x) {
            e("hmgapi.json", x);
        }
        Points.map = hmgapi.engine.CarMap.load("", new hmgapi.engine.SystemCheck.Facts("",
                lj == null ? null : (java.util.Map<String, Object>) lj.get("car")), lj);
        i(Points.map.describe());
        if (!Points.ready() || !Points.needAll("hooks", "framework.ActivityThread.handleBindApplication",
                "framework.AppBindData.appInfo", "framework.AppBindData.processName", "framework.ActivityThread.initialApplication")) {
            statusOnly();
            return;
        }
        Mods.load();
        try {
            Input.zygote();   // mods' button bindings, in system_server
        } catch (Throwable t) {
            e("input", t);
        }
        try {
            ProjectionAp.zygote();   // the wireless projection AP's name and key, in system_server
        } catch (Throwable t) {
            e("projection AP", t);
        }
        try {
            BtStandby.zygote();   // suppress BTCM 2s auto-enable while /dev/.openlink-bt or /dev/.hmgapi-bounce-bt active
        } catch (Throwable t) {
            e("bt standby", t);
        }
        MethodHook bind = new MethodHook() {
                    @Override
                    protected void beforeHookedMethod(Param param) {
                        // before the app's own code runs (Application.onCreate comes inside this method)
                        try {
                            Object data = param.args[0];
                            String pkg = ((android.content.pm.ApplicationInfo) Points.get(null, "framework.AppBindData.appInfo", data)).packageName;
                            String proc = (String) Points.get(null, "framework.AppBindData.processName", data);
                            // a safety function's process: mods' hooks pass through from here on, nothing more is added
                            String why = hmgapi.engine.Protected.process(pkg, proc);
                            if (why != null) {
                                Bridge.modsOff = true;
                                protectedWhy = why;
                                i(hmgapi.engine.Protected.MARK + (proc == null ? pkg : proc) + " runs " + why
                                        + ": no mod loads here, mods' hooks pass through, HMG-API adds nothing (built in, no override)");
                                return;
                            }
                            if (Updates.OTA.equals(pkg)) {
                                Updates.otaProcess(new LoadedApp(pkg, proc, null, null));
                            }
                        } catch (Throwable t) {
                            e("handleBindApplication before hook", t);
                        }
                    }

                    @Override
                    protected void afterHookedMethod(Param param) {
                        try {
                            Object data = param.args[0];
                            String pkg = ((android.content.pm.ApplicationInfo) Points.get(null, "framework.AppBindData.appInfo", data)).packageName;
                            String proc = (String) Points.get(null, "framework.AppBindData.processName", data);
                            Object app = Points.get(null, "framework.ActivityThread.initialApplication", param.thisObject);
                            ClassLoader cl = app == null ? null : (ClassLoader) Hooks.callMethod(app, "getClassLoader");
                            appLoaded(new LoadedApp(pkg, proc, cl, (Context) app));
                        } catch (Throwable t) {
                            e("handleBindApplication hook", t);
                        }
                    }
                };
        bind.priority = Integer.MIN_VALUE;   // before every mod's hook on it: the protected check comes first
        Points.hook(null, "framework.ActivityThread.handleBindApplication", bind);
        i("zygote: hooked ActivityThread.handleBindApplication");
    }

    /** HMG-API is off on this car: only the HMG-API app hears why. */
    static void statusOnly() {
        Hooks.findAndHookMethod(Hooks.findClass("android.app.ActivityThread", null), "handleBindApplication",
                "android.app.ActivityThread$AppBindData", new MethodHook() {
                    @Override
                    protected void afterHookedMethod(Param param) {
                        try {
                            Object appInfo = Hooks.getObjectField(param.args[0], "appInfo");
                            if (!Mods.APP_PACKAGE.equals(Hooks.getObjectField(appInfo, "packageName"))) return;
                            Object app = Hooks.getObjectField(param.thisObject, "mInitialApplication");
                            ClassLoader cl = (ClassLoader) Hooks.callMethod(app, "getClassLoader");
                            Hooks.findClass("hmgapi.app.HmgApiStatus", cl).getField("json").set(null, Mods.statusJson(Updates.NOT_BLOCKED));
                        } catch (Throwable t) {
                            e("status for the HMG-API app", t);
                        }
                    }
                });
    }

    /** this process runs a safety function (hmgapi.engine.Protected): why, or null */
    static volatile String protectedWhy;

    static void appLoaded(LoadedApp app) {
        if (protectedWhy != null) return;   // logged at the bind: no mods, no live state, no driving guard here
        i("app " + app.packageName + " (" + app.processName + ")");
        if (app.classLoader == null) return;
        try {
            // always, even with no entries: the launcher's sync also clears items of removed mods
            // each feature hooks one app's points: all of them mapped on this car, or the feature is off
            if ("com.android.launcher3".equals(app.packageName)) {
                if (Points.needAll("launcher entries", "launcher.MenuList", "launcher.MenuList.load",
                        "launcher.MenuList.getContext", "launcher.MenuList.items", "launcher.MenuList.lock",
                        "launcher.MenuEntry", "launcher.MenuEntry.new")) launcher(app.classLoader);
            } else if ("com.hkmc.system.app.homesetting".equals(app.packageName)) {
                if (Points.needAll("menu editor entries", "homesettings.EditList", "homesettings.EditList.load",
                        "homesettings.EditList.getContext", "homesettings.EditList.items", "homesettings.EditEntry",
                        "homesettings.EditEntry.new", "homesettings.EditEntry.getClassName")) editor(app.classLoader);
            } else if ("com.android.buttonsettings".equals(app.packageName)) {
                if (Points.need("star key choices", "buttonsettings")) StarKey.settingsScreens(app.classLoader);
            } else if (Panel.PACKAGE.equals(app.packageName)) {
                if (Points.need("side panel pages", "rightscreen")) Panel.panel(app);
            } else if ("com.android.themesettings".equals(app.packageName)) {
                if (Points.need("split-screen editor", "themesettings")) Panel.editor(app.classLoader);
            } else if ("com.android.settings".equals(app.packageName)) {
                if (Points.need("split-screen settings", "systemsettings")) Panel.settings(app.classLoader);
            } else if ("com.google.android.projection.sink".equals(app.packageName)) {
                ProjectionHooks.gpm(app);   // needs only the points it hooks (ProjectionHooks.GPM_POINTS)
            } else if ("com.daudio.app.dipo".equals(app.packageName)) {
                if (Points.need("CarPlay projection", "carplay")) ProjectionHooks.dipo(app);
            } else if (BleHooks.PACKAGE.equals(app.packageName)) {
                BleHooks.init(app, Mods.bleAllowed());
                BtcmFastConnect.init(app);
            }
            else if (Mods.APP_PACKAGE.equals(app.packageName)) {
                Hooks.findClass("hmgapi.app.HmgApiStatus", app.classLoader).getField("json")
                        .set(null, Mods.statusJson(Updates.state()));
            }
            if ("com.android.launcher3".equals(app.packageName) && app.context != null) {
                try {
                    LauncherReload.start(app.context);
                } catch (Throwable t) {
                    e("launcher reload", t);
                }
                StarKey.start(app.context);
                Updates.apply(app.context);
            }
        } catch (Throwable t) {
            e(app.packageName + " hooks", t);
        }
        Mods.appLoaded(app);
        try {
            Driving.appLoaded(app);
        } catch (Throwable t) {
            e("driving restriction in " + app.processName, t);
        }
        if (app.context != null) {
            try {
                Live.start(app);   // mods on/off and settings without a restart
            } catch (Throwable t) {
                e("live state in " + app.processName, t);
            }
        }
    }

    static final int ITEM_ID_BASE = 9000;   // HMG-API's saved items; neither app indexes with itemId
    static final int ITEM_ID_LEGACY = 90;   // the first test build's NEMESIS item
    static final Uri ALL_MENU = Uri.parse("content://com.hkmc.system.app.homesetting.provider/all_menu");

    static volatile Context appContext;   // this process's context, for icons and labels
    static volatile Context launcherContext;
    static volatile boolean savedSynced;
    private static final Object SAVED_MENU_LOCK = new Object();

    static void launcher(ClassLoader cl) throws Exception {
        final ClassLoader loader = cl;
        final Constructor<?> newEntry = Points.ctor(cl, "launcher.MenuEntry.new");
        hookEntryResources();

        MethodHook loadHook = new MethodHook() {
            @Override
            protected void afterHookedMethod(Param param) throws Throwable {
                Context ctx = (Context) Points.call(loader, "launcher.MenuList.getContext", param.thisObject);
                appContext = ctx;
                @SuppressWarnings("unchecked")
                List<Object> list = (List<Object>) Points.get(loader, "launcher.MenuList.items", param.thisObject);
                if (list == null) return;
                int added = 0;
                synchronized (Points.get(loader, "launcher.MenuList.lock", param.thisObject)) {
                    for (Mods.LauncherEntry m : Mods.launcherEntries()) {
                        if (!activeEntry(ctx, m)) continue;
                        list.add(newEntry.newInstance(param.thisObject, ctx, m.packageName, m.className, m.icon,
                                m.iconDisabled, m.titleId));
                        added++;
                    }
                }
                i("launcher: menu list loaded (" + param.getResult() + "), added " + added + ", " + list.size()
                        + " entries");
                if (!savedSynced) {   // load() runs on the launcher's background task
                    savedSynced = true;
                    syncSavedMenu(ctx);
                }
                launcherContext = ctx;
            }
        };
        loadHook.priority = MethodHook.PRIORITY_CORE_AFTER;
        Points.hook(cl, "launcher.MenuList.load", loadHook);
        i("launcher: hooked menu list and entry resources");
    }

    static void onLiveModsChanged() {
        Context ctx = launcherContext;
        if (ctx != null) syncSavedMenu(ctx);
    }

    static void editor(ClassLoader cl) throws Exception {
        final ClassLoader loader = cl;
        final Constructor<?> newEntry = Points.ctor(cl, "homesettings.EditEntry.new");
        final Field cs = Points.field(cl, "homesettings.EditList.items");
        hookEntryResources();

        MethodHook loadHook = new MethodHook() {
            @Override
            protected void afterHookedMethod(Param param) throws Throwable {
                Context ctx = (Context) Points.call(loader, "homesettings.EditList.getContext", param.thisObject);
                appContext = ctx;
                @SuppressWarnings("unchecked")
                List<Object> list = (List<Object>) cs.get(null);
                if (list == null) return;
                int added = 0;
                synchronized (list) {
                    for (java.util.Iterator<Object> it = list.iterator(); it.hasNext();) {
                        Object o = it.next();
                        Mods.LauncherEntry em = entryForClass(
                                String.valueOf(Points.call(loader, "homesettings.EditEntry.getClassName", o)));
                        if (em != null && !activeEntry(ctx, em)) it.remove();
                    }
                    for (Mods.LauncherEntry m : Mods.launcherEntries()) {
                        if (!activeEntry(ctx, m) || listed(loader, list, m)) continue;
                        list.add(newEntry.newInstance(param.thisObject, ctx, m.packageName, m.className, m.icon,
                                m.iconDisabled, m.titleId));
                        added++;
                    }
                }
                i("editor: menu list loaded (" + param.getResult() + "), added " + added + ", " + list.size()
                        + " entries");
            }
        };
        loadHook.priority = MethodHook.PRIORITY_CORE_AFTER;
        Points.hook(cl, "homesettings.EditList.load", loadHook);
        i("editor: hooked menu list and entry resources");
    }

    static boolean listed(ClassLoader cl, List<Object> list, Mods.LauncherEntry m) {
        for (Object o : list) {
            if (m.className.equals(Points.call(cl, "homesettings.EditEntry.getClassName", o))) return true;
        }
        return false;
    }

    static boolean activeEntry(Context ctx, Mods.LauncherEntry m) {
        return Mods.modEnabled(m.mod) && Mods.modInstalled(m.mod) && installed(ctx, m);
    }

    static boolean installed(Context ctx, Mods.LauncherEntry m) {
        try {
            ctx.getPackageManager().getActivityInfo(new ComponentName(m.packageName, m.className), 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            i("[" + m.mod + "] launcher entry " + m.className + " not installed, skipped");
            return false;
        }
    }

    static Mods.LauncherEntry entryForClass(String cls) {
        for (Mods.LauncherEntry m : Mods.launcherEntries()) {
            if (m.className.equals(cls)) return m;
        }
        return null;
    }

    /** Seeds new active entries into each profile's saved menu once and empties HMG-API items whose mod is gone. */
    static void syncSavedMenu(Context ctx) {
        synchronized (SAVED_MENU_LOCK) {
            ContentResolver cr = ctx.getContentResolver();
            Cursor cur = null;
            try {
                cur = cr.query(ALL_MENU, null, null, null, null);
                if (cur == null) return;
                List<Mods.LauncherEntry> all = Mods.launcherEntries();
                List<SavedMenuSync.Spec> specs = new java.util.ArrayList<SavedMenuSync.Spec>(all.size());
                for (int i = 0; i < all.size(); i++) {
                    Mods.LauncherEntry m = all.get(i);
                    boolean presentOnDisk = Mods.modInstalled(m.mod) && installed(ctx, m);
                    specs.add(new SavedMenuSync.Spec(m.packageName, m.className, ITEM_ID_BASE + i,
                            Mods.modEnabled(m.mod), presentOnDisk));
                }
                Set<String> disabledClasses = Mods.disabledLauncherClasses();
                java.io.File seededFile = new java.io.File(ctx.getFilesDir(), SavedMenuSync.SEEDED_FILE);
                SavedMenuSync.SeededState state = SavedMenuSync.readState(seededFile);
                boolean stateDirty = false;
                int userCol = cur.getColumnIndex("userName"), itemsCol = cur.getColumnIndex("menu_items");
                while (cur.moveToNext()) {
                    String user = cur.getString(userCol);
                    String json = cur.getString(itemsCol);
                    if (user == null || json == null) continue;
                    SavedMenuSync.ProfileResult r = SavedMenuSync.syncProfile(
                            user, json, specs, disabledClasses, state.seededFor(user), state.parkedFor(user));
                    for (String line : r.logs) i(line);
                    if (r.seededChanged) stateDirty = true;
                    if (r.updatedMenuJson != null) {
                        ContentValues v = new ContentValues();
                        v.put("menu_items", r.updatedMenuJson);
                        cr.update(ALL_MENU, v, "userName=?", new String[] { user });
                    }
                }
                // Small atomic write + fsync on a background thread (menu load or hmgapi-live), only when state changes.
                if (stateDirty) SavedMenuSync.writeState(seededFile, state);
            } catch (Throwable t) {
                e("saved menu", t);
            } finally {
                if (cur != null) cur.close();
            }
        }
    }

    static Mods.LauncherEntry entryForResource(int id) {
        if ((id & 0xffff0000) != 0x7f7e0000) return null;
        for (Mods.LauncherEntry m : Mods.launcherEntries()) {
            if (id == m.icon || id == m.iconDisabled || id == m.titleId) return m;
        }
        return null;
    }

    static boolean resourcesHooked;

    static synchronized void hookEntryResources() {
        if (resourcesHooked) return;
        resourcesHooked = true;
        if (!Points.needAll("HMG-API's pictures and labels", "framework.Resources.getDrawable", "framework.Resources.getText")) return;
        Points.hook(null, "framework.Resources.getDrawable", new MethodHook() {
            @Override
            protected void beforeHookedMethod(Param param) {
                int id = (Integer) param.args[0];
                Mods.StarAction a = StarKey.forResource(id);
                if (a != null) {
                    param.setResult(StarKey.icon(a));
                    return;
                }
                Mods.LauncherEntry m = entryForResource(id);
                if (m == null) return;
                Drawable d = icon(m, id == m.iconDisabled);
                // never let a made-up id reach the real lookup: it would throw NotFoundException
                param.setResult(d != null ? d
                        : Resources.getSystem().getDrawable(android.R.drawable.sym_def_app_icon));
            }
        });
        Points.hook(null, "framework.Resources.getText", new MethodHook() {
            @Override
            protected void beforeHookedMethod(Param param) {
                int id = (Integer) param.args[0];
                if (id == Panel.TITLE_ID) {
                    param.setResult(Panel.slotTitle(Panel.pages()));
                    return;
                }
                Mods.StarAction a = StarKey.forResource(id);
                if (a != null) {
                    param.setResult(StarKey.text(a, id));
                    return;
                }
                Mods.LauncherEntry m = entryForResource(id);
                if (m == null) return;
                CharSequence t = label(m);
                param.setResult(t != null ? t : "HMG-API");
            }
        });
    }

    static Drawable icon(Mods.LauncherEntry m, boolean disabled) {
        Context ctx = appContext;
        if (ctx == null) return null;
        // the mod's own pictures: the night one while the car's display is in night mode
        // (the launcher's own icons switch the same way, by drawable-night resources)
        boolean night = (ctx.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        byte[] pic = null;
        if (disabled) {
            pic = night && m.iconDisabledNight != null ? m.iconDisabledNight : m.iconDisabledDay;
            if (pic == null && Mods.APP_PACKAGE.equals(m.packageName)) {
                // HMG-API's own greyed-out tile is in its app (ic_hmgapi_disabled, day and night)
                try {
                    Resources r = ctx.getPackageManager().getResourcesForApplication(Mods.APP_PACKAGE);
                    int rid = r.getIdentifier("ic_hmgapi_disabled", "drawable", Mods.APP_PACKAGE);
                    if (rid != 0) return r.getDrawable(rid);
                } catch (Exception e) {
                    e("[" + m.mod + "] disabled entry icon", e);
                }
            }
        }
        if (pic == null) pic = night && m.iconNight != null ? m.iconNight : m.iconDay;
        if (pic != null) {
            android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeByteArray(pic, 0, pic.length);
            if (b != null) return new android.graphics.drawable.BitmapDrawable(ctx.getResources(), b);
            i("[" + m.mod + "] tile picture isn't a PNG/JPEG; using the app's icon");
        }
        try {
            Drawable d = ctx.getPackageManager().getActivityIcon(new ComponentName(m.packageName, m.className));
            Drawable.ConstantState cs = d.getConstantState();
            return cs != null ? cs.newDrawable(ctx.getResources()) : d;   // one per view
        } catch (Exception e) {
            e("[" + m.mod + "] entry icon", e);
            return null;
        }
    }

    static CharSequence label(Mods.LauncherEntry m) {
        if (m.title != null) return m.title;
        Context ctx = appContext;
        if (ctx == null) return null;
        try {
            PackageManager pm = ctx.getPackageManager();
            return pm.getActivityInfo(new ComponentName(m.packageName, m.className), 0).loadLabel(pm);
        } catch (Exception e) {
            e("[" + m.mod + "] entry label", e);
            return null;
        }
    }
}
