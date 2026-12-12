package hmgapi.engine;

import java.io.File;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What a mod's hooks meet on this car, said before it's installed (Packages.check: the
 * install screen's notes and `engine install`). The same rules the mod loader uses
 * (HookPlan, with the mods already turned on), plus what only shows on this car:
 *   - hooks off on this car (no map that fits, or a failed map check);
 *   - per declared point: not mapped here and why, a safety function, a mode above the
 *     point's "allow", mapped on this unit only, a replace another mod already has;
 *   - a point whose app this car doesn't install: its hook never runs here (idle);
 *   - an optional point the mod can't hook here: it loads without that hook (skipped);
 *   - a point the catalogue says "needs" a feature this car has off (featurexml): the hook
 *     loads, but the app may never reach that code; a mod's "feature_flags" can turn it on;
 *   - a native recipe (hooks.native) that doesn't fit this unit's copy of the library.
 * Notes only: nothing here refuses an install (the loader still decides at each start).
 */
final class HookCheck {
    private HookCheck() {}

    static final String WARN = "WARNING: ", NOTE = "note     ";

    @SuppressWarnings("unchecked")
    static List<String> notes(Engine e, SystemCheck.Facts facts, File dir, String id, Map<String, Object> mod) {
        List<String> out = new ArrayList<String>();
        audioEffects(dir, id, out);   // patches.json, hooks or not
        Object hooks = mod.get("hooks");
        if (!(hooks instanceof Map)) return out;
        Map<String, Object> h = (Map<String, Object>) hooks;
        Object decl = h.get("points");
        Map<String, Object> points = decl instanceof Map ? PointIds.canonicalKeys((Map<String, Object>) decl) : new LinkedHashMap<String, Object>();
        if (points.isEmpty() && h.get("entry") != null) {
            out.add(NOTE + id + " declares no hook points: it hooks the head unit's apps directly, which HMG-API can't check against"
                    + " this car's map (the Car Report lists those hooks once it runs)");
        }
        Set<String> skipped = points.isEmpty() ? new LinkedHashSet<String>() : planNotes(e, facts, id, mod, points, out);
        // an optional point the mod loads without here: what it would need doesn't matter (AwsomeFox on #566)
        Map<String, Object> reached = new LinkedHashMap<String, Object>(points);
        reached.keySet().removeAll(skipped);
        needs(e, facts, id, mod, reached, out);
        natives(e, dir, id, h, out);
        return out;
    }

    /**
     * the loader's decision for this mod, with the mods turned on now; and per point, everything in
     * the way. Returns the optional points it loads without here (skipped).
     */
    static Set<String> planNotes(Engine e, SystemCheck.Facts facts, String id, Map<String, Object> mod, Map<String, Object> points, List<String> out) {
        CarMap map = CarMap.load(e.root, facts, e.hmgapi);
        if (!map.runnable && !(e.host && "1".equals(Engine.env("HMGAPI_TEST_ANY_CAR", "")))) {
            out.add(WARN + id + "'s hooks stay off on this unit for now (" + map.describe()
                    + (map.reason == null ? "" : ": " + map.reason) + "); its other parts still apply");
            return new LinkedHashSet<String>();
        }
        Map<String, Map<String, Object>> others = HookPlan.enabled(new File(e.data, "mods"));
        others.remove(id);
        // each point on its own, so every problem shows (the loader stops at the first)
        Set<String> seen = new LinkedHashSet<String>();
        Set<String> skipped = new LinkedHashSet<String>();
        boolean refused = false;
        for (Map.Entry<String, Object> p : points.entrySet()) {
            Map<String, Object> one = new LinkedHashMap<String, Object>(mod);
            Map<String, Object> hk = new LinkedHashMap<String, Object>((Map<String, Object>) mod.get("hooks"));
            Map<String, Object> only = new LinkedHashMap<String, Object>();
            only.put(p.getKey(), p.getValue());
            hk.put("points", only);
            one.put("hooks", hk);
            one.remove("requires");   // its requires and conflicts: checked once, below
            one.remove("conflicts");
            Map<String, Map<String, Object>> all = new LinkedHashMap<String, Map<String, Object>>(others);
            all.put(id, one);
            HookPlan plan = e.hookPlan(all, map);
            String why = plan.refused.get(id);
            if (why != null && seen.add(why)) {
                refused = true;
                String hint = CarMap.olderMap(map.missing.get(p.getKey()))
                        ? " (this car's map is older than the point: a newer HMG-API's map, or `hmgapid engine map-car --local` on this car, can add it)" : "";
                out.add(WARN + id + " won't load here: " + why + hint);
            }
            Map<String, String> sk = plan.skipped.get(id);
            if (sk != null && !sk.isEmpty()) skipped.add(p.getKey());
            for (Map<String, Map<String, String>> m : java.util.Arrays.asList(plan.capped, plan.idle, plan.skipped)) {
                Map<String, String> c = m.get(id);
                if (c != null) for (String w : c.values()) if (seen.add(w)) out.add(NOTE + id + ": " + w);
            }
        }
        // requires and conflicts, as the loader sees them with the whole mod
        Map<String, Map<String, Object>> all = new LinkedHashMap<String, Map<String, Object>>(others);
        all.put(id, mod);
        HookPlan plan = e.hookPlan(all, map);
        String why = plan.refused.get(id);
        if (why != null && !refused && seen.add(why)) out.add(WARN + id + " won't load here: " + why);
        List<String> without = plan.without.get(id);
        if (without != null) for (String w : without) out.add(NOTE + id + " runs without " + w);
        return skipped;
    }

    /** patches.json "effects": the mod's own code runs inside Android's audio server, said up front */
    @SuppressWarnings("unchecked")
    static void audioEffects(File dir, String id, List<String> out) {
        try {
            File pj = new File(dir, "patches.json");
            if (!pj.isFile()) return;
            Object ch = Json.object(Engine.read(pj)).get("changes");
            if (!(ch instanceof List)) return;
            for (Object o : (List<Object>) ch) {
                if (o instanceof Map && "effects".equals(((Map<String, Object>) o).get("type"))) {
                    out.add(WARN + id + " adds its own audio effects: its code runs inside Android's audio server (Android Auto, Bluetooth"
                            + " audio and apps' sound; not CarPlay's), from the head unit's next start. Reverse keeps its stock volume drop and"
                            + " beeps (the amplifier makes those). If the audio server crashes twice in one start, HMG-API turns the effects"
                            + " off and puts the stock list back. Install mods like this only from authors you trust");
                    return;
                }
            }
        } catch (Exception x) {
            // unreadable: Packages and apply say so
        }
    }

    /**
     * The catalogue's "needs" (an app's or a point's): system features without which the app
     * doesn't reach that code. A feature off here is featurexml's switch, not proof the car
     * lacks it, so this is a note, never a refusal.
     */
    @SuppressWarnings("unchecked")
    static void needs(Engine e, SystemCheck.Facts facts, String id, Map<String, Object> mod, Map<String, Object> points, List<String> out) {
        if (points.isEmpty()) return;
        Set<String> turnsOn = new LinkedHashSet<String>();
        Object ff = mod.get("feature_flags");
        if (ff instanceof List) for (Object f : (List<Object>) ff) turnsOn.add(String.valueOf(f));
        try {
            if (Engine.wifiAsk(mod.get("wifi"), "hotspot")) turnsOn.add(Engine.HOTSPOT);
        } catch (IllegalArgumentException ignored) {
            // a bad "wifi": Packages and apply say so
        }
        Map<String, Map<String, Object>> cats = new LinkedHashMap<String, Map<String, Object>>();
        Map<String, List<String>> offFor = new LinkedHashMap<String, List<String>>();   // feature -> points
        for (String point : points.keySet()) {
            String app = CarMap.appOfId(point);
            if (!cats.containsKey(app)) cats.put(app, catalogue(e, app));
            Map<String, Object> cat = cats.get(app);
            if (cat == null) continue;
            Set<String> need = new LinkedHashSet<String>();
            addAll(need, cat.get("needs"));
            Object pts = cat.get("points");
            if (pts instanceof List) {
                for (Object o : (List<Object>) pts) {
                    if (o instanceof Map && point.equals(((Map<String, Object>) o).get("id"))) addAll(need, ((Map<String, Object>) o).get("needs"));
                }
            }
            for (String f : need) {
                if (facts.features().contains(f)) continue;
                List<String> l = offFor.get(f);
                if (l == null) offFor.put(f, l = new ArrayList<String>());
                l.add(point);
            }
        }
        for (Map.Entry<String, List<String>> f : offFor.entrySet()) {
            String pts = f.getValue().size() == 1 ? "hook point " + f.getValue().get(0) + " runs" : f.getValue().size() + " hook points (" + join(f.getValue()) + ") run";
            if (turnsOn.contains(f.getKey())) {
                out.add(NOTE + id + ": " + pts + " only with " + f.getKey() + ", off on this car; " + id + " turns it on");
            } else {
                out.add(NOTE + id + ": " + pts + " only with " + f.getKey() + ", which this car has off (its featurexml.cfg):"
                        + " the hooks load, but the app may never reach them here. A mod can turn the feature on with \"feature_flags\"");
            }
        }
    }

    /** a catalogue on the unit (maps/catalogue/<app>.json), or null */
    @SuppressWarnings("unchecked")
    static Map<String, Object> catalogue(Engine e, String app) {
        try {
            File f = new File(e.data, "maps/catalogue/" + app + ".json");
            return f.isFile() ? Json.object(Engine.read(f)) : null;
        } catch (Exception x) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    static void addAll(Set<String> into, Object o) {
        if (o instanceof List) for (Object x : (List<Object>) o) into.add(String.valueOf(x));
    }

    static String join(List<String> l) {
        StringBuilder b = new StringBuilder();
        for (String s : l) b.append(b.length() == 0 ? "" : ", ").append(s);
        return b.toString();
    }

    /**
     * hooks.native: fixed recipes, one library build each. One that fits this unit's copy
     * (its verify regions are the library's bytes, or it lists the library's md5 as having it
     * already) is enough; with none, the patch stays off unless hooks.native_sites finds its
     * places (checked after install: `engine sites`).
     */
    @SuppressWarnings("unchecked")
    static void natives(Engine e, File dir, String id, Map<String, Object> h, List<String> out) {
        Object nat = h.get("native"), sites = h.get("native_sites");
        if (!(nat instanceof Map) && !(sites instanceof Map)) return;
        Set<String> libs = new LinkedHashSet<String>();
        if (nat instanceof Map) libs.addAll(((Map<String, Object>) nat).keySet());
        if (sites instanceof Map) libs.addAll(((Map<String, Object>) sites).keySet());
        for (String lib : libs) {
            Object fixed = nat instanceof Map ? ((Map<String, Object>) nat).get(lib) : null;
            boolean relocatable = sites instanceof Map && ((Map<String, Object>) sites).get(lib) instanceof List;
            List<MemRecipe> recipes = new ArrayList<MemRecipe>();
            if (fixed instanceof List) {
                for (Object f : (List<Object>) fixed) {
                    try {
                        recipes.add(MemRecipe.parse(Engine.read(new File(dir, String.valueOf(f)))));
                    } catch (Exception x) {
                        out.add(WARN + id + ": can't read its native recipe " + f + ": " + x.getMessage());
                    }
                }
            }
            String path = null;
            for (MemRecipe r : recipes) if (r.file != null && !r.file.isEmpty()) path = r.file;
            if (path == null) path = new File(e.root + "/system/lib/" + lib).exists() || !new File(e.root + "/system/vendor/lib/" + lib).exists()
                    ? "/system/lib/" + lib : "/system/vendor/lib/" + lib;
            File so = new File(e.root + path);
            if (!so.isFile()) {
                out.add(NOTE + id + ": " + lib + " isn't on this unit, so its native patch for it has nothing to patch here");
                continue;
            }
            String md5 = CarMap.md5(so);
            boolean fits = false;
            for (MemRecipe r : recipes) if (fits(r, so, md5)) fits = true;
            if (fits) continue;
            String which = lib + " (this unit's is " + md5.substring(0, Math.min(8, md5.length())) + ")";
            if (relocatable) {
                out.add(NOTE + id + (recipes.isEmpty() ? " finds its own places in " : "'s fixed recipes don't fit " + which + "; it finds its own places in ")
                        + (recipes.isEmpty() ? which : lib) + ": HMG-API checks that after it's installed (`engine sites`, then the mod log)");
            } else {
                out.add(WARN + id + "'s native patch doesn't fit " + which + ": none of its recipes is for this build of the library,"
                        + " so that part of the mod stays off here");
            }
        }
    }

    /** this recipe fits that library file: it lists the file's md5 as having it already, or every verify region is the stock bytes */
    static boolean fits(MemRecipe r, File so, String md5) {
        if (r.natives.contains(md5)) return true;
        if (r.verifies.isEmpty()) return false;
        try {
            RandomAccessFile f = new RandomAccessFile(so, "r");
            try {
                for (MemRecipe.Verify v : r.verifies) {
                    if (v.off < 0 || v.len <= 0 || v.off + v.len > f.length()) return false;
                    byte[] b = new byte[v.len];
                    f.seek(v.off);
                    f.readFully(b);
                    if (!MemRecipe.md5(b).equals(v.before)) return false;
                }
                return true;
            } finally {
                f.close();
            }
        } catch (Exception x) {
            return false;
        }
    }
}
