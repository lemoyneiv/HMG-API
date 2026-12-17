package hmgapi.hook;

import dalvik.system.DexClassLoader;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import hmgapi.engine.BaseState;
import hmgapi.engine.DexCacheCleanup;
import hmgapi.engine.Json;
import hmgapi.engine.SystemCheck;

/**
 * Reads the installed mods in the zygote (as root) and keeps what they provide
 * in memory, so every app forked afterwards has it without reading files.
 *
 *   /data/hmgapi/mods/<id>/mod.json       identity, provides.launcher, hooks
 *   /data/hmgapi/mods/<id>/settings.json  optional: settings and their defaults
 *   /data/hmgapi/mods/<id>/.disabled      optional: mod is off
 *   /data/hmgapi/settings/<id>.json       optional: the owner's values
 *   /data/hmgapi/settings/hmgapi.json     optional: HMG-API's own settings
 *
 * A mod whose "system" requirements this unit doesn't meet isn't loaded
 * (state "unsupported"), unless hmgapi.json overrides.ignore_system names it.
 * Safe mode (/data/hmgapi/SAFE, hmgapi.engine.Safe): no mod is loaded (state "safe");
 * HMG-API's own entries are.
 */
final class Mods {
    private Mods() {}

    static final File ROOT = new File("/data/hmgapi");
    static final File MODS = new File(ROOT, "mods");
    static final File SETTINGS = new File(ROOT, "settings");
    static final File DEX_CACHE = new File(ROOT, "dalvik-cache");

    /** A launcher menu entry a mod provides. */
    static final class LauncherEntry {
        final String mod, packageName, className, title;
        final int icon, iconDisabled, titleId;
        /** the mod's own tile pictures (mod.json "icon", "icon_night"), read in the zygote; null: the activity's icon */
        byte[] iconDay, iconNight;
        /** the greyed-out tile ("icon_disabled", "icon_disabled_night"); null: the normal tile */
        byte[] iconDisabledDay, iconDisabledNight;

        LauncherEntry(String mod, String packageName, String className, String title, int index) {
            this.mod = mod;
            this.packageName = packageName;
            this.className = className;
            this.title = title;
            int base = 0x7f7e0000 + 3 * index;   // made-up resource ids, answered by HMG-API's hooks
            this.icon = base + 1;
            this.iconDisabled = base + 2;
            this.titleId = base + 3;
        }
    }

    /** each loaded mod's class loader, and the API packages it exports (for the mods that require it) */
    static final Map<String, ClassLoader> loaders = new java.util.concurrent.ConcurrentHashMap<String, ClassLoader>();
    static final Map<String, List<String>> exportsOf = new java.util.concurrent.ConcurrentHashMap<String, List<String>>();

    /** A mod's hook code, with the API packages of the mods it requires visible to it. */
    @SuppressWarnings("unchecked")
    static ModEntry loadEntry(String id, Map<String, Object> raw, File dir, File optDir) throws Exception {
        Map<String, Object> hooks = (Map<String, Object>) raw.get("hooks");
        File jar = new File(dir, String.valueOf(hooks.containsKey("jar") ? hooks.get("jar") : "hooks.jar"));
        if (!jar.isFile()) throw new IOException("no " + jar);
        ApiLoader parent = new ApiLoader(Mods.class.getClassLoader());   // so mods see the hmgapi.hook API
        for (hmgapi.engine.Version.Dep d : hmgapi.engine.Version.deps(raw.get("requires"))) {
            ClassLoader l = loaders.get(d.id);
            List<String> ex = exportsOf.get(d.id);
            if (l != null && ex != null) parent.exports.add(new ApiLoader.Export(d.id, ex, l));
        }
        DexClassLoader cl = new DexClassLoader(jar.getPath(), ModDexCache.directory(optDir, id).getPath(), null, parent);
        loaders.put(id, cl);
        List<String> ex = new ArrayList<String>();
        Object api = raw.get("api");
        if (api instanceof Map && ((Map<String, Object>) api).get("packages") instanceof List) {
            for (Object o : (List<Object>) ((Map<String, Object>) api).get("packages")) ex.add(String.valueOf(o));
        }
        exportsOf.put(id, ex);
        return (ModEntry) cl.loadClass(String.valueOf(hooks.get("entry"))).newInstance();
    }

    /** loaded app parts: "<mod>/<package>" -> its loader in this app */
    static final Map<String, ClassLoader> parts = new java.util.concurrent.ConcurrentHashMap<String, ClassLoader>();

    /** ModContext.appPart: the class from the mod's jar, loaded with this app's classes behind it. */
    @SuppressWarnings("unchecked")
    static synchronized Class<?> appPart(ModContext ctx, LoadedApp app, String className) throws Exception {
        int dot = className.lastIndexOf('.');
        if (dot < 0) throw new IllegalArgumentException(className + ": an app part needs a package of its own");
        String pkg = className.substring(0, dot);
        ClassLoader main = loaders.get(ctx.id);
        if (main == null) throw new IllegalStateException(ctx.id + " isn't loaded");
        String key = ctx.id + "/" + pkg;
        ClassLoader cl = parts.get(key);
        if (cl == null) {
            Map<String, Object> hooks = (Map<String, Object>) rawOf.get(ctx.id).get("hooks");
            File jar = new File(ctx.dir, String.valueOf(hooks.containsKey("jar") ? hooks.get("jar") : "hooks.jar"));
            cl = new DexClassLoader(jar.getPath(), ModDexCache.directory(app.context.getDir("hmgapi-dex", 0), ctx.id).getPath(), null,
                    new AppPartLoader(pkg, main, app.classLoader));
            parts.put(key, cl);
            HmgApi.i("mods: " + ctx.id + " app part " + pkg + " loaded in " + app.processName);
        }
        return cl.loadClass(className);
    }

    /**
     * What the hook plan gives a mod, at boot (load) and on a live load (lateLoad) alike: each
     * point it declared, with its mode, the points it doesn't hook because it declared more
     * than they allow, the points of apps this car doesn't install (idle) and the optional
     * points it can't hook here (skipped) (ModContext.hook answers those with null and a log line).
     */
    static void fromPlan(ModContext ctx, hmgapi.engine.HookPlan plan, String id) {
        for (Map.Entry<String, Map<String, String>> e : plan.points.entrySet()) {
            String mode = e.getValue().get(id);
            if (mode != null) ctx.declared.put(e.getKey(), mode);
        }
        Map<String, String> capped = plan.capped.get(id);
        if (capped != null) {
            ctx.capped.putAll(capped);
            for (String why : capped.values()) HmgApi.i("mods: " + id + ": " + why);
        }
        Map<String, String> idle = plan.idle.get(id);   // an app this car doesn't install: hook() says so, returns null
        if (idle != null) {
            ctx.capped.putAll(idle);
            for (String why : idle.values()) HmgApi.i("mods: " + id + ": " + why);
        }
        Map<String, String> skipped = plan.skipped.get(id);   // an optional point it can't hook here: the same
        if (skipped != null) {
            ctx.capped.putAll(skipped);
            for (String why : skipped.values()) HmgApi.i("mods: " + id + ": " + why);
        }
    }

    /**
     * A "live" mod turned on (or installed) while this app runs: loaded here now, with
     * its settings from the public state. Its zygoteInit runs here (late, as this app's
     * uid), then appLoaded. The mods it requires are loaded first.
     */
    @SuppressWarnings("unchecked")
    static synchronized void lateLoad(String id, LoadedApp app, Map<String, Object> state, java.util.Set<String> trail) {
        // never in a protected process; safe mode: none
        if (Bridge.modsOff || loaders.containsKey(id) || !trail.add(id) || Boolean.TRUE.equals(state.get("safe"))) return;
        Map<String, Object> mods = (Map<String, Object>) state.get("mods");
        Map<String, Object> s = (Map<String, Object>) mods.get(id);
        if (s == null || !Boolean.TRUE.equals(s.get("enabled")) || !Boolean.TRUE.equals(s.get("live"))) return;
        File dir = new File(MODS, id);
        try {
            Map<String, Object> raw = Json.object(read(new File(dir, "mod.json")));
            if (!(raw.get("hooks") instanceof Map)) {
                loadedIds.add(id);   // nothing to load in an app; on, as at boot (modOn)
                return;
            }
            for (hmgapi.engine.Version.Dep d : hmgapi.engine.Version.deps(raw.get("requires"))) lateLoad(d.id, app, state, trail);
            Map<String, String> on = new java.util.HashMap<String, String>();   // turned on now, for "requires"
            for (Map.Entry<String, Object> m : mods.entrySet()) {
                Map<String, Object> ms = (Map<String, Object>) m.getValue();
                if (Boolean.TRUE.equals(ms.get("enabled"))) on.put(m.getKey(), ms.get("version") == null ? "0" : String.valueOf(ms.get("version")));
            }
            hmgapi.engine.HookPlan p = hmgapi.engine.HookPlan.late(rawOf, id, raw, on,
                    Points.map == null ? null : Points.map.points.keySet(), Points.map == null ? null : Points.map.missing,
                    Points.map == null ? null : Points.map.localOnly(), Points.map == null ? null : Points.map.allow);
            if (p.refused.containsKey(id)) {
                HmgApi.i("mods: " + id + " not loaded live: " + p.refused.get(id));
                return;
            }
            JSONObject settings = new JSONObject((Map<String, Object>) s.get("settings"));
            ModContext ctx = new ModContext(id, String.valueOf(raw.get("version")), dir, settings);
            for (hmgapi.engine.Version.Dep d : hmgapi.engine.Version.deps(raw.get("requires"))) ctx.requires.add(d.id);
            fromPlan(ctx, p, id);   // as at boot: a point's ceiling and idle points hold on a live load too (AwsomeFox on #531)
            ModEntry entry = loadEntry(id, raw, dir, app.context.getDir("hmgapi-dex", 0));
            rawOf.put(id, raw);
            entry.zygoteInit(ctx);
            entry.appLoaded(ctx, app);
            withHooks.add(new Loaded(ctx, entry));
            loadedIds.add(id);
            HmgApi.i("mods: " + id + " loaded live in " + app.processName);
        } catch (Throwable t) {
            HmgApi.e("mods: " + id + " live load in " + app.processName, t);
        }
    }

    /** the mods loaded in this process (at boot in the zygote, or live here), for ModContext.modOn */
    static final java.util.Set<String> loadedIds = java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<String, Boolean>());

    /** loaded mods' mod.json, for hook plans of mods loaded later */
    static final Map<String, Map<String, Object>> rawOf = new java.util.concurrent.ConcurrentHashMap<String, Map<String, Object>>();

    static final class Loaded {
        final ModContext context;
        final ModEntry entry;

        Loaded(ModContext context, ModEntry entry) {
            this.context = context;
            this.entry = entry;
        }
    }

    /**
     * A ★-key action a mod offers as a choice in the stock button settings:
     * open an activity, or send a broadcast. The key stores {@link #action}.
     */
    static final class StarAction {
        final String mod, modName, id, title, packageName, className, broadcast, action;
        final int titleId, summaryId, iconId;

        StarAction(String mod, String modName, String id, String title, String packageName, String className,
                String broadcast, int index) {
            this.mod = mod;
            this.modName = modName;
            this.id = id;
            this.title = title;
            this.packageName = packageName;
            this.className = className;
            this.broadcast = broadcast;
            this.action = "hmgapi.star." + mod + "." + id;
            int base = 0x7f7d0000 + 3 * index;   // made-up resource ids, answered by HMG-API's hooks
            this.titleId = base + 1;
            this.summaryId = base + 2;
            this.iconId = base + 3;
        }
    }

    /** Every mod folder seen at boot, for the HMG-API app's list. */
    static final class Info {
        final String id;
        String name, version, description = "", state = "loaded", error;
        int launcher, starKey;
        boolean hooks;

        Info(String id) {
            this.id = id;
            this.name = id;
            this.version = "?";
        }
    }

    static final String VERSION = hmgapi.engine.Engine.HMGAPI_VERSION;
    // HMG-API's own app: always offered (tile and star key choice) while it is installed
    static final String APP_PACKAGE = "hmgapi.app", APP_CLASS = "hmgapi.app.MainActivity";

    static final List<Info> infos = new ArrayList<Info>();
    static final List<StarAction> starActions = new ArrayList<StarAction>();
    static JSONObject hmgapiSettings = new JSONObject();
    static final List<LauncherEntry> launcher = new java.util.concurrent.CopyOnWriteArrayList<LauncherEntry>();
    static final java.util.Set<String> launcherMods = java.util.Collections.synchronizedSet(new java.util.HashSet<String>());
    static final Map<String, List<String>> bootDisabledTiles = new java.util.concurrent.ConcurrentHashMap<String, List<String>>();
    static volatile Map<String, Boolean> liveEnabled;
    static final List<Loaded> withHooks = new ArrayList<Loaded>();
    static hmgapi.engine.HookPlan plan;
    static final java.util.Set<String> installedIds = new java.util.LinkedHashSet<String>();

    static boolean bleAllowed() {
        return hmgapiSettings != null && hmgapiSettings.optBoolean("ble", false);
    }

    static void load() {
        try {
            File f = new File(SETTINGS, "hmgapi.json");
            if (f.isFile()) hmgapiSettings = new JSONObject(read(f));
            // the owner's switch from the HMG-API app (hmgapid allow ota_updates): read here, in the zygote (root)
            if (new File(SETTINGS, "allow/ota_updates").isFile()) hmgapiSettings.put("updates", true);
            if (new File(SETTINGS, "allow/home_wifi").isFile()) hmgapiSettings.put("home_wifi", true);
            if (BleGate.isAllowed(SETTINGS, hmgapiSettings.optBoolean("ble", false))) hmgapiSettings.put("ble", true);
        } catch (Exception e) {
            HmgApi.e("mods: hmgapi.json", e);
        }
        // HMG-API's own entries come first, so their ids never move
        launcher.add(new LauncherEntry("hmgapi", APP_PACKAGE, APP_CLASS, "HMG-API", 0));
        starActions.add(new StarAction("hmgapi", "HMG-API", "open", "Open HMG-API", APP_PACKAGE, APP_CLASS, null, 0));
        File[] dirs = MODS.listFiles();
        if (dirs == null) dirs = new File[0];
        Arrays.sort(dirs);
        // which mods load, in what order: requires, conflicts, hook points (HookPlan: the engine's plan uses the same rules)
        Map<String, File> dirOf = new java.util.LinkedHashMap<String, File>();
        for (File dir : dirs) {
            if (!dir.isDirectory()) continue;
            String id = dir.getName();
            if (DexCacheCleanup.validModId(id)) installedIds.add(id);
            dirOf.put(id, dir);
        }
        DexCacheCleanup.reconcile(DEX_CACHE, installedIds);
        boolean safe = hmgapi.engine.Safe.on(ROOT);
        if (safe) HmgApi.i("mods: safe mode is on: no mod loads (hmgapid engine safe off, then restart)");
        Map<String, Map<String, Object>> enabled = hmgapi.engine.HookPlan.enabled(MODS);   // an unreadable mod.json: reported when it's loaded; none in safe mode
        plan = hmgapi.engine.HookPlan.of(enabled, Points.map == null ? null : Points.map.points.keySet(), Points.map == null ? null : Points.map.missing,
                Points.map == null ? null : Points.map.localOnly(), Points.map == null ? null : Points.map.allow);
        List<String> order = new ArrayList<String>(plan.order);
        for (String id : dirOf.keySet()) if (!order.contains(id)) order.add(id);   // disabled ones, for the list
        for (String id : order) {
            File dir = dirOf.get(id);
            Info info = new Info(id);
            infos.add(info);
            if ("hmgapi".equals(id)) {
                info.state = "error";
                info.error = "the id hmgapi is reserved";
                continue;
            }
            if (new File(dir, ".disabled").exists()) {
                info.state = "disabled";
                List<String> tiles = SavedMenuSync.declaredClasses(id, dir);
                if (!tiles.isEmpty()) bootDisabledTiles.put(id, tiles);
                HmgApi.i("mods: " + id + " is disabled");
                continue;
            }
            if (safe) {
                info.state = "safe";
                info.error = "safe mode is on";
                continue;
            }
            if (plan.refused.containsKey(id)) {
                info.state = hmgapi.engine.HookPlan.state(plan.refused.get(id));
                info.error = plan.refused.get(id);
                launcherMods.add(id);
                HmgApi.i("mods: " + id + " not loaded: " + info.error);
                continue;
            }
            try {
                loadOne(id, dir, info);
            } catch (Throwable t) {
                info.state = "error";
                info.error = String.valueOf(t);
                launcherMods.add(id);
                HmgApi.e("mods: " + id + " not loaded", t);
            }
        }
        HmgApi.i("mods: " + launcher.size() + " launcher entries, " + starActions.size() + " star key actions, "
                + withHooks.size() + " with hooks");
    }

    private static void loadOne(String id, File dir, Info info) throws Throwable {
        String text = read(new File(dir, "mod.json"));
        JSONObject mod = new JSONObject(text);
        if (!id.equals(mod.optString("id"))) {
            throw new IllegalArgumentException("mod.json id \"" + mod.optString("id") + "\" doesn't match folder " + id);
        }
        String version = mod.optString("version", "?");
        info.name = mod.optString("name", id);
        info.version = version;
        info.description = mod.optString("description", "");
        Map<String, Object> raw = Json.object(text);
        if (raw.containsKey("system")) {
            Map<String, Object> hmgapi = hmgapiRaw();
            List<String> sysLogs = new ArrayList<String>();
            String why = SavedMenuSync.checkSystem(id, raw, hmgapi, facts(hmgapi), sysLogs);
            for (String line : sysLogs) HmgApi.i(line);
            if (why != null) {
                info.state = "unsupported";
                info.error = why;
                launcherMods.add(id);
                HmgApi.i("mods: " + id + " not loaded: " + why);
                return;
            }
        }
        ModContext ctx = new ModContext(id, version, dir, settings(id, dir));
        fromPlan(ctx, plan, id);

        synchronized (launcherMods) {
            launcherMods.add(id);
            for (LauncherEntry le : launcherEntriesOf(id, dir, raw, true)) {
                launcher.add(le);
                info.launcher++;
            }
        }

        JSONObject provides = mod.optJSONObject("provides");
        JSONArray star = provides == null ? null : provides.optJSONArray("star_key");
        for (int i = 0; star != null && i < star.length(); i++) {
            JSONObject a = star.getJSONObject(i);
            JSONObject act = a.optJSONObject("activity");
            String pkg = act == null ? null : act.getString("package");
            String cls = act == null ? null : act.getString("class");
            if (cls != null && cls.startsWith(".")) cls = pkg + cls;
            String bc = a.optString("broadcast", null);
            if (act == null && bc == null) throw new IllegalArgumentException("star_key " + a.optString("id") + ": needs activity or broadcast");
            starActions.add(new StarAction(id, mod.optString("name", id), a.getString("id"),
                    a.optString("title", a.getString("id")), pkg, cls, bc, starActions.size()));
            info.starKey++;
        }

        rawOf.put(id, raw);
        for (hmgapi.engine.Version.Dep d : hmgapi.engine.Version.deps(raw.get("requires"))) ctx.requires.add(d.id);
        JSONObject hooks = mod.optJSONObject("hooks");
        if (hooks != null) {
            DEX_CACHE.mkdirs();
            ModEntry entry = loadEntry(id, raw, dir, DEX_CACHE);
            entry.zygoteInit(ctx);
            withHooks.add(new Loaded(ctx, entry));
            info.hooks = true;
        }
        loadedIds.add(id);
        HmgApi.i("mods: loaded " + id + " " + version);
    }

    private static Map<String, Object> hmgapiRaw;
    private static SystemCheck.Facts facts;

    /** hmgapi.json as plain maps (SystemCheck's form); read once, only if a mod has requirements. */
    @SuppressWarnings("unchecked")
    private static synchronized Map<String, Object> hmgapiRaw() {
        if (hmgapiRaw == null) hmgapiRaw = Json.object(hmgapiSettings.toString());
        return hmgapiRaw;
    }

    @SuppressWarnings("unchecked")
    private static synchronized SystemCheck.Facts facts(Map<String, Object> hmgapi) {
        if (facts == null) {
            facts = new SystemCheck.Facts("", (Map<String, Object>) hmgapi.get("car"));
            facts.basePowersWifi = BaseState.powersWifi("", hmgapi);
            HmgApi.i("mods: this unit: " + facts.describe());
        }
        return facts;
    }

    /** Defaults from settings.json, overridden by the owner's /data/hmgapi/settings/<id>.json. */
    private static JSONObject settings(String id, File dir) {
        JSONObject out = new JSONObject();
        try {
            File f = new File(dir, "settings.json");
            if (f.isFile()) {
                JSONArray list = new JSONObject(read(f)).optJSONArray("settings");
                for (int i = 0; list != null && i < list.length(); i++) {
                    JSONObject s = list.getJSONObject(i);
                    if (s.has("key") && s.has("default")) out.put(s.getString("key"), s.get("default"));
                }
            }
            File own = new File(SETTINGS, id + ".json");
            if (own.isFile()) {
                JSONObject values = new JSONObject(read(own));
                for (Iterator<?> it = values.keys(); it.hasNext();) {
                    String k = (String) it.next();
                    out.put(k, values.get(k));
                }
            }
        } catch (Exception e) {
            HmgApi.e("mods: settings of " + id, e);
        }
        return out;
    }

    /** What the HMG-API app shows (hmgapi.app.HmgApiStatus.json). */
    static String statusJson(String updates) {
        try {
            JSONObject s = new JSONObject();
            s.put("hmgapi", VERSION);
            s.put("updates", updates);
            if (Points.map != null) {
                JSONObject m = new JSONObject();
                m.put("status", Points.map.status);
                m.put("on", Points.map.runnable);
                if (Points.map.car != null) m.put("car", Points.map.car);
                if (Points.map.folder != null) m.put("folder", Points.map.folder);
                if (Points.map.reason != null) m.put("reason", Points.map.reason);
                m.put("checked_here", Points.map.checkedHere);
                s.put("map", m);
            }
            JSONArray mods = new JSONArray();
            for (Info i : infos) {
                JSONObject m = new JSONObject();
                m.put("id", i.id);
                m.put("name", i.name);
                m.put("version", i.version);
                m.put("description", i.description);
                m.put("state", i.state);
                if (i.error != null) m.put("error", i.error);
                m.put("launcher", i.launcher);
                m.put("star_key", i.starKey);
                m.put("hooks", i.hooks);
                mods.put(m);
            }
            s.put("mods", mods);
            return s.toString();
        } catch (Exception e) {
            return null;
        }
    }

    static void appLoaded(LoadedApp app) {
        if (Bridge.modsOff) return;   // a protected process (hmgapi.engine.Protected): no mod's appLoaded
        try {
            if (app.context != null) DexCacheCleanup.reconcile(app.context.getDir("hmgapi-dex", 0), installedIds);
        } catch (Exception ignored) {
            // Stale optimized code is harmless; cleanup must not disrupt app startup.
        }
        for (Loaded m : withHooks) {
            try {
                m.entry.appLoaded(m.context, app);
            } catch (Throwable t) {
                m.context.error("appLoaded in " + app.packageName, t);
            }
        }
    }

    /**
     * Validates mod.json id + system requirements and builds a mod's LauncherEntry list
     * (including all four optional tile pictures). Shared by boot loading (loadOne) and
     * live enable (syncLiveEnabled); callers hold launcherMods so indices stay contiguous.
     */
    static List<LauncherEntry> launcherEntriesOf(String id, File dir, Map<String, Object> raw, boolean systemChecked) {
        boolean checkSys = !systemChecked && raw != null && raw.containsKey("system");
        Map<String, Object> hmgapi = checkSys ? hmgapiRaw() : null;
        SystemCheck.Facts f = checkSys ? facts(hmgapi) : null;
        List<String> logs = new ArrayList<String>();
        List<SavedMenuSync.Tile> tiles = SavedMenuSync.tilesOf(id, dir, raw, hmgapi, f, logs);
        for (String line : logs) HmgApi.i(line);
        if (tiles == null || tiles.isEmpty()) return Collections.emptyList();
        List<LauncherEntry> out = new ArrayList<LauncherEntry>(tiles.size());
        int base = launcher.size();
        for (int i = 0; i < tiles.size(); i++) {
            SavedMenuSync.Tile t = tiles.get(i);
            LauncherEntry le = new LauncherEntry(id, t.packageName, t.className, t.title, base + i);
            le.iconDay = t.iconDay;
            le.iconNight = t.iconNight;
            le.iconDisabledDay = t.iconDisabledDay;
            le.iconDisabledNight = t.iconDisabledNight;
            out.add(le);
        }
        return out;
    }

    static List<LauncherEntry> launcherEntries() {
        return Collections.unmodifiableList(launcher);
    }

    static boolean modEnabled(String id) {
        if ("hmgapi".equals(id)) return true;
        Map<String, Boolean> m = liveEnabled;
        return m == null || Boolean.TRUE.equals(m.get(id));
    }

    static boolean modInstalled(String id) {
        return "hmgapi".equals(id) || (id != null && new File(MODS, id).isDirectory());
    }

    static boolean declaresLauncherTile(String id) {
        return id != null && !"hmgapi".equals(id) && !SavedMenuSync.declaredClasses(id, new File(MODS, id)).isEmpty();
    }

    /** Tile classes of mods that were disabled at boot and are still installed on disk. */
    static java.util.Set<String> disabledLauncherClasses() {
        java.util.Set<String> out = new java.util.LinkedHashSet<String>();
        for (Map.Entry<String, List<String>> e : bootDisabledTiles.entrySet()) {
            String id = e.getKey();
            if (!launcherMods.contains(id) && new File(MODS, id).isDirectory()) {
                out.addAll(e.getValue());
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    static void syncLiveEnabled(Map<String, Object> mods) {
        if (mods == null) return;
        Map<String, Boolean> prev = liveEnabled;
        Map<String, Boolean> next = new java.util.HashMap<String, Boolean>();
        for (Map.Entry<String, Object> e : mods.entrySet()) {
            String id = e.getKey();
            Object v = e.getValue();
            Map<String, Object> ms = v instanceof Map ? (Map<String, Object>) v : null;
            boolean on = ms != null && Boolean.TRUE.equals(ms.get("enabled"));
            next.put(id, Boolean.valueOf(on));
            if (HmgApi.resourcesHooked && SavedMenuSync.claimLiveLauncher(id, ms, launcherMods)) {
                try {
                    File dir = new File(MODS, id);
                    File mj = new File(dir, "mod.json");
                    if (mj.isFile()) {
                        Map<String, Object> raw = Json.object(read(mj));
                        synchronized (launcherMods) {
                            launcher.addAll(launcherEntriesOf(id, dir, raw, false));
                        }
                    }
                } catch (Exception ex) {
                    HmgApi.e("mods: live launcher entries of " + id, ex);
                }
            }
        }
        liveEnabled = next;
        if (!next.equals(prev)) HmgApi.onLiveModsChanged();
    }

    static String read(File f) throws IOException {
        return new String(readBytes(f), "UTF-8");
    }

    static byte[] readBytes(File f) throws IOException {
        return SavedMenuSync.readBytes(f);
    }
}
