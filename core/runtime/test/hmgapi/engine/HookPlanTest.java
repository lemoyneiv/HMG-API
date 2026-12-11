package hmgapi.engine;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * The mod loader's decisions (hook.Mods), off the car: which mods load at boot
 * (HookPlan.enabled on a mods folder, then HookPlan.of, the state the HMG-API app
 * shows) and whether a "live" mod loads in a running app (HookPlan.late). Only the
 * Dalvik part of the loader (class loaders, zygoteInit) isn't run here.
 * Run by core/runtime/hooks-test.sh with the folder to use.
 */
public final class HookPlanTest {
    static int fail;
    static File mods;
    static final Set<String> KNOWN = new HashSet<String>(Arrays.asList("launcher.MenuList.load", "framework.ContextImpl.startService"));

    static void check(String what, boolean ok, Object got) {
        System.out.println((ok ? "ok    " : "FAIL  ") + what + (ok ? "" : ": got " + got));
        if (!ok) fail = 1;
    }

    static void mod(String id, String extra) throws Exception {
        File d = new File(mods, id);
        d.mkdirs();
        FileOutputStream o = new FileOutputStream(new File(d, "mod.json"));
        o.write(("{\"id\": \"" + id + "\", \"version\": \"1.0.0\", \"hooks\": {\"entry\": \"x.X\", \"points\": "
                + "{\"launcher.menu_list.load\": \"observe\"}}" + extra + "}").getBytes("UTF-8"));
        o.close();
    }

    static void off(String id, boolean off) throws Exception {
        File f = new File(mods, id + "/.disabled");
        if (off) new FileOutputStream(f).close();
        else f.delete();
    }

    /** boot: what Mods.load decides */
    static HookPlan boot() {
        return HookPlan.of(HookPlan.enabled(mods), KNOWN, null);
    }

    static String why(HookPlan p, String id) {
        return p.refused.get(id);
    }

    static boolean has(String s, String part) {
        return s != null && s.contains(part);
    }

    static Map<String, Object> json(String id) throws Exception {
        return Json.object(HookPlan.read(new File(mods, id + "/mod.json")));
    }

    public static void main(String[] a) throws Exception {
        mods = new File(a[0]);
        // two hook-only mods (no patches.json) that list each other, as egmp-aa-ev's two builds do
        mod("full", ", \"requires\": [\"wire\"], \"conflicts\": [\"lite\"]");
        mod("lite", ", \"conflicts\": [\"full\"]");
        mod("wire", "");
        HookPlan p = boot();
        check("boot: both on, the first in load order loads", why(p, "full") == null && p.points.get("launcher.MenuList.load").containsKey("full"), p.refused);
        check("... the other doesn't", has(why(p, "lite"), "conflict: lite 1.0.0 and full 1.0.0 can't run together (each lists the other in \"conflicts\"); full loads, turn it off to use lite instead"), why(p, "lite"));
        check("... its hooks aren't planned", !p.points.get("launcher.MenuList.load").containsKey("lite"), p.points);
        check("... the HMG-API app shows it as a conflict", "conflict".equals(HookPlan.state(why(p, "lite"))), HookPlan.state(why(p, "lite")));
        off("full", true);
        p = boot();
        check("the first one off: the other loads", why(p, "lite") == null, p.refused);
        off("full", false);
        off("wire", true);
        p = boot();
        check("the first one's requirement off: it doesn't load", has(why(p, "full"), "requires wire, which isn't installed and turned on"), why(p, "full"));
        check("... so it holds nothing back: the other loads", why(p, "lite") == null, p.refused);
        check("... shown as an error", "error".equals(HookPlan.state(why(p, "full"))), HookPlan.state(why(p, "full")));
        off("wire", false);
        mod("wire", ", \"hooks\": {\"entry\": \"x.X\", \"points\": {\"not.a.point\": \"observe\"}}");
        p = boot();
        check("the first one's requirement refused: it isn't loaded", has(why(p, "full"), "requires wire, which isn't loaded (hook point not.a.point"), why(p, "full"));
        check("... and the other loads", why(p, "lite") == null, p.refused);
        mod("wire", "");
        p = boot();
        check("all back: the first loads again", why(p, "full") == null && why(p, "lite") != null, p.refused);

        // one-sided: the first in load order loads, whichever one lists the other
        mod("one", ", \"conflicts\": [\"two\"]");
        mod("two", "");
        p = boot();
        check("only the first lists the second: the second doesn't load", has(why(p, "two"), "conflict: two 1.0.0 and one 1.0.0 can't run together (one's \"conflicts\" lists two); one loads"), why(p, "two"));
        mod("one", "");
        mod("two", ", \"conflicts\": [\"one\"]");
        p = boot();
        check("only the second lists the first: the same", has(why(p, "two"), "(two's \"conflicts\" lists one); one loads"), why(p, "two"));
        mod("two", ", \"conflicts\": [\"one <1.0\"]");
        p = boot();
        check("a version range the other isn't in: no conflict", why(p, "two") == null, why(p, "two"));
        mod("two", ", \"conflicts\": [{\"id\": \"one\", \"version\": \">=1.0\"}]");
        p = boot();
        check("the object form, in range: a conflict", has(why(p, "two"), "conflict: two"), why(p, "two"));
        mod("two", ", \"requires\": [\"one >=2\"]");
        p = boot();
        check("requires out of range: not loaded", has(why(p, "two"), "requires one >=2, but one 1.0.0 is installed"), why(p, "two"));
        new File(mods, "one/mod.json").delete();
        new File(mods, "one").delete();
        new File(mods, "two/mod.json").delete();
        new File(mods, "two").delete();

        // a mod with no hooks counts too: the loader doesn't load it (tiles, star keys) when refused
        File d = new File(mods, "tile");
        d.mkdirs();
        FileOutputStream o = new FileOutputStream(new File(d, "mod.json"));
        o.write("{\"id\": \"tile\", \"version\": \"1.0.0\", \"conflicts\": [\"full\"]}".getBytes("UTF-8"));
        o.close();
        p = boot();
        check("a mod without hooks after one it conflicts with: not loaded", has(why(p, "tile"), "conflict: tile 1.0.0 and full 1.0.0"), why(p, "tile"));
        new File(d, "mod.json").delete();
        d.delete();

        // live: turned on while an app runs (Mods.lateLoad)
        Map<String, String> on = new LinkedHashMap<String, String>();
        on.put("full", "1.0.0");
        on.put("lite", "1.0.0");
        on.put("wire", "1.0.0");
        Map<String, Map<String, Object>> loaded = new LinkedHashMap<String, Map<String, Object>>();
        loaded.put("full", json("full"));
        loaded.put("wire", json("wire"));
        p = HookPlan.late(loaded, "lite", json("lite"), on, KNOWN, null);
        check("live: the other one turned on while the first runs: not loaded", has(why(p, "lite"), "conflict: lite"), why(p, "lite"));
        loaded.remove("full");
        loaded.put("lite", json("lite"));
        p = HookPlan.late(loaded, "full", json("full"), on, KNOWN, null);
        check("live: the first in load order turned on while the other is loaded: not loaded either", has(why(p, "full"), "full loads, turn it off to use lite instead (lite is loaded in this app already: the next restart settles it)"), why(p, "full"));
        check("... nothing of it planned", !p.points.get("launcher.MenuList.load").containsKey("full"), p.points);
        loaded.remove("lite");
        p = HookPlan.late(loaded, "full", json("full"), on, KNOWN, null);
        check("live: with no conflict, it loads", why(p, "full") == null && p.points.get("launcher.MenuList.load").containsKey("full"), p.refused);
        loaded.remove("wire");
        p = HookPlan.late(loaded, "full", json("full"), on, KNOWN, null);
        check("live: a requirement that's on but not loaded in this app counts", why(p, "full") == null, p.refused);
        on.remove("wire");
        p = HookPlan.late(loaded, "full", json("full"), on, KNOWN, null);
        check("live: one that's off doesn't", has(why(p, "full"), "requires wire, which isn't installed and turned on"), why(p, "full"));

        // live: two replace hooks, the new one first in load order
        Map<String, Object> r1 = Json.object("{\"id\": \"r1\", \"version\": \"1.0.0\", \"hooks\": {\"points\": {\"framework.context_impl.start_service\": \"replace\"}}}");
        Map<String, Object> r2 = Json.object("{\"id\": \"r2\", \"version\": \"1.0.0\", \"hooks\": {\"points\": {\"framework.context_impl.start_service\": \"replace\"}}}");
        loaded.clear();
        loaded.put("r2", r2);
        p = HookPlan.late(loaded, "r1", r1, on, KNOWN, null);
        check("live: a second replace hook on a point isn't loaded, even first in load order", has(why(p, "r1"), "both replace framework.ContextImpl.startService"), why(p, "r1"));

        // a point's "allow": a mod declaring more doesn't hook that point, its other hooks do
        Map<String, String> allow = new LinkedHashMap<String, String>();
        allow.put("launcher.MenuList.load", "observe");
        Map<String, Map<String, Object>> two = new LinkedHashMap<String, Map<String, Object>>();
        two.put("cap", Json.object("{\"id\": \"cap\", \"version\": \"1.0.0\", \"hooks\": {\"points\": "
                + "{\"launcher.menu_list.load\": \"change\", \"framework.ContextImpl.startService\": \"replace\"}}}"));
        two.put("obs", Json.object("{\"id\": \"obs\", \"version\": \"1.0.0\", \"hooks\": {\"points\": {\"launcher.MenuList.load\": \"observe\"}}}"));
        p = HookPlan.of(two, KNOWN, null, null, allow);
        check("allow: a mod declaring more than a point allows still loads", why(p, "cap") == null, p.refused);
        check("... without that point (an old id counts as the new one)", !p.points.get("launcher.MenuList.load").containsKey("cap"), p.points);
        check("... with its other hooks", "replace".equals(p.points.get("framework.ContextImpl.startService").get("cap")), p.points);
        check("... and says why", p.capped.containsKey("cap") && has(p.capped.get("cap").get("launcher.MenuList.load"), "allows observe hooks only"), p.capped);
        check("... in the plan", has(String.valueOf(p.report()), "hooks    cap: hook point launcher.MenuList.load allows observe hooks only"), p.report());
        check("allow: an observe hook on it loads", "observe".equals(p.points.get("launcher.MenuList.load").get("obs")) && !p.capped.containsKey("obs"), p.points);
        allow.put("framework.ContextImpl.startService", "change");
        p = HookPlan.of(two, KNOWN, null, null, allow);
        check("allow change: a replace hook is off, with why", has(p.capped.get("cap").get("framework.ContextImpl.startService"), "observe and change hooks, not replace"), p.capped);
        check("allow: no limits without the list", HookPlan.of(two, KNOWN, null, null, null).capped.isEmpty(), "");
        // a capped replace hook doesn't conflict with another mod's replace
        loaded.clear();
        loaded.put("r2", r2);
        allow.clear();
        allow.put("framework.ContextImpl.startService", "change");
        p = HookPlan.late(loaded, "r1", r1, on, KNOWN, null, null, allow);
        check("allow: a capped replace hook doesn't count as a second one", why(p, "r1") == null && p.capped.containsKey("r1"), p.refused);
        check("allow: CarMap reads point-allow.txt", allowFile(), "");
        // a live load (Mods.lateLoad, through Mods.fromPlan) gets the idle points too, as at boot
        Map<String, Object> ev = Json.object("{\"id\": \"evl\", \"version\": \"1.0.0\", \"hooks\": {\"jar\": \"h.jar\", \"entry\": \"h.H\","
                + " \"points\": {\"ev.Ev.on\": \"observe\", \"launcher.MenuList.load\": \"observe\"}}}");
        Map<String, String> gone = new java.util.HashMap<String, String>();
        gone.put("ev.Ev.on", CarMap.NOT_INSTALLED + "none of its stock files is on this unit");
        loaded.clear();
        p = HookPlan.late(loaded, "evl", ev, on, KNOWN, gone, null, null);
        check("live: a point of an app this car doesn't install: loads, that hook idle", why(p, "evl") == null
                && p.idle.get("evl") != null && p.idle.get("evl").containsKey("ev.Ev.on"), p.refused + " " + p.idle);
        check("allow: without point-allow.txt, CarMap reads the catalogue's limits; with neither, none (and why)", allowCatalogue(), "");

        // optional "requires": one build of egmp-aa-ev that does more with the Wireless mod
        for (String id : new String[] {"full", "lite"}) {
            new File(mods, id + "/mod.json").delete();
            new File(mods, id).delete();
        }
        mod("ev", ", \"requires\": [{\"id\": \"zwire\", \"version\": \">=2\", \"optional\": true, \"adds\": \"preconditioning\"}, \"wire\"]");
        p = boot();
        check("optional, not installed: loads", why(p, "ev") == null && p.points.get("launcher.MenuList.load").containsKey("ev"), p.refused);
        check("... and says what it goes without", p.without.get("ev") != null && p.without.get("ev").contains("zwire (adds: preconditioning): isn't installed and turned on"), p.without);
        check("... in the plan's lines", p.report().contains("optional ev runs without zwire (adds: preconditioning): isn't installed and turned on"), p.report());
        mod("zwire", ", \"version\": \"2.1.0\"");
        p = boot();
        check("optional, there: loaded first (before ev, though its id sorts after)", p.order.indexOf("zwire") < p.order.indexOf("ev") && why(p, "ev") == null, p.order);
        check("... nothing said", p.without.get("ev") == null, p.without);
        mod("zwire", ", \"version\": \"1.0.0\"");
        p = boot();
        check("optional, out of range: loads without it", why(p, "ev") == null && has(String.valueOf(p.without.get("ev")), "zwire 1.0.0 is installed, it works with zwire >=2"), p.without);
        mod("zwire", ", \"version\": \"2.1.0\", \"hooks\": {\"points\": {\"not.a.point\": \"observe\"}}");
        p = boot();
        check("optional, refused: loads without it", why(p, "ev") == null && has(String.valueOf(p.without.get("ev")), "zwire (adds: preconditioning): isn't loaded (hook point not.a.point"), p.without);
        off("zwire", true);
        p = boot();
        check("optional, off: loads", why(p, "ev") == null, p.refused);
        off("wire", true);
        p = boot();
        check("a plain requires next to it still holds", has(why(p, "ev"), "requires wire, which isn't installed and turned on"), why(p, "ev"));
        off("wire", false);
        on.clear();
        on.put("wire", "1.0.0");
        loaded.clear();
        loaded.put("wire", json("wire"));
        p = HookPlan.late(loaded, "ev", json("ev"), on, KNOWN, null);
        check("live: optional not there: loads", why(p, "ev") == null, p.refused);

        // optional hook points ({"mode": ..., "optional": true}): a mod loads without one it can't hook here
        Map<String, String> lacks = new LinkedHashMap<String, String>();
        lacks.put("androidauto.SensorSource.shutdown", "newer than this map");
        Map<String, Map<String, Object>> opt = new LinkedHashMap<String, Map<String, Object>>();
        opt.put("opt", Json.object("{\"id\": \"opt\", \"version\": \"1.0.0\", \"hooks\": {\"points\": {\"launcher.MenuList.load\": \"observe\","
                + " \"androidauto.SensorSource.shutdown\": {\"mode\": \"change\", \"optional\": true}}}}"));
        p = HookPlan.of(opt, KNOWN, lacks);
        check("optional point not mapped here: the mod loads", why(p, "opt") == null && "observe".equals(p.points.get("launcher.MenuList.load").get("opt")), p.refused);
        check("... without that hook", !p.points.containsKey("androidauto.SensorSource.shutdown"), p.points);
        check("... and says why", has(p.skipped.get("opt") == null ? null : p.skipped.get("opt").get("androidauto.SensorSource.shutdown"),
                "optional hook point androidauto.SensorSource.shutdown isn't mapped on this car (newer than this map): the mod loads without that hook"), p.skipped);
        check("... in the plan's lines", has(String.valueOf(p.report()), "hooks    opt: optional hook point androidauto.SensorSource.shutdown isn't mapped"), p.report());
        Set<String> withIt = new HashSet<String>(KNOWN);
        withIt.add("androidauto.SensorSource.shutdown");
        p = HookPlan.of(opt, withIt, null);
        check("optional point mapped here: hooked with its mode", "change".equals(p.points.get("androidauto.SensorSource.shutdown").get("opt")) && p.skipped.isEmpty(), p.points);
        p = HookPlan.of(opt, KNOWN, null);
        check("optional point this HMG-API doesn't have: loads without it", why(p, "opt") == null
                && has(String.valueOf(p.skipped.get("opt")), "isn't one this HMG-API has"), p.refused + " " + p.skipped);
        p = HookPlan.of(opt, withIt, null, new HashSet<String>(Arrays.asList("androidauto.SensorSource.shutdown")));
        check("optional point mapped on this unit only, change hook: loads without it", why(p, "opt") == null
                && has(String.valueOf(p.skipped.get("opt")), "is mapped on this car only"), p.refused + " " + p.skipped);
        opt.put("opt", Json.object("{\"id\": \"opt\", \"version\": \"1.0.0\", \"hooks\": {\"points\": {\"androidauto.SensorSource.shutdown\": \"change\"}}}"));
        p = HookPlan.of(opt, KNOWN, lacks);
        check("the same point not optional: the mod's hooks don't load, as before", has(why(p, "opt"), "isn't mapped on this car"), p.refused);
        opt.put("opt", Json.object("{\"id\": \"opt\", \"version\": \"1.0.0\", \"hooks\": {\"points\": {\"framework.PgsService\": {\"mode\": \"observe\", \"optional\": true}}}}"));
        p = HookPlan.of(opt, KNOWN, null);
        check("optional doesn't get round a safety point", has(why(p, "opt"), "a safety function"), p.refused);
        opt.put("opt", Json.object("{\"id\": \"opt\", \"version\": \"1.0.0\", \"hooks\": {\"points\": {\"androidauto.SensorSource.shutdown\": {\"mode\": \"watch\", \"optional\": true}}}}"));
        p = HookPlan.of(opt, KNOWN, lacks);
        check("optional with an unknown mode: refused, as any point", has(why(p, "opt"), "mode \"watch\""), p.refused);
        opt.put("opt", Json.object("{\"id\": \"opt\", \"version\": \"1.0.0\", \"hooks\": {\"points\": {\"launcher.MenuList.load\": {\"mode\": \"observe\"}}}}"));
        p = HookPlan.of(opt, KNOWN, null);
        check("object form without optional: a plain point", "observe".equals(p.points.get("launcher.MenuList.load").get("opt")), p.points);
        opt.put("opt", Json.object("{\"id\": \"opt\", \"version\": \"1.0.0\", \"hooks\": {\"points\": {\"launcher.MenuList.load\": {\"mode\": \"replace\", \"optional\": true}}}}"));
        opt.put("rep", Json.object("{\"id\": \"aaa\", \"version\": \"1.0.0\", \"hooks\": {\"points\": {\"launcher.MenuList.load\": \"replace\"}}}"));
        p = HookPlan.of(opt, KNOWN, null);
        check("optional mapped, a second replace: a conflict, as any point", has(why(p, "rep"), "both replace launcher.MenuList.load"), p.refused);
        opt.remove("rep");
        opt.put("opt", Json.object("{\"id\": \"opt\", \"version\": \"1.0.0\", \"hooks\": {\"points\": {\"launcher.MenuList.load\": \"observe\","
                + " \"androidauto.SensorSource.shutdown\": {\"mode\": \"change\", \"optional\": true}}}}"));
        loaded.clear();
        on.clear();
        p = HookPlan.late(loaded, "opt", opt.get("opt"), on, KNOWN, lacks);
        check("live: optional point not mapped: loads, skipped", why(p, "opt") == null && p.skipped.containsKey("opt"), p.refused + " " + p.skipped);

        // ModContext.modOn
        Set<String> here = new HashSet<String>(Arrays.asList("wire", "ev"));
        Map<String, Object> state = Json.object("{\"wire\": {\"enabled\": true}, \"ev\": {\"enabled\": false}, \"zwire\": {\"enabled\": true}}");
        check("modOn: loaded here, before the state is read: on", HookPlan.on("wire", here, null), "false");
        check("modOn: loaded and on in the state", HookPlan.on("wire", here, state), "false");
        check("modOn: loaded, switched off since", !HookPlan.on("ev", here, state), "true");
        check("modOn: on, but not loaded in this process", !HookPlan.on("zwire", here, state), "true");
        check("modOn: not installed", !HookPlan.on("nope", here, state), "true");

        // egmp-aa-ev <= 0.8.4 forward-looking SensorSource.shutdown observe compatibility
        Set<String> aaKnown = new HashSet<String>(Arrays.asList("androidauto.SensorSource.init", "androidauto.SensorSource.shutdown"));
        Map<String, Map<String, Object>> egmpMods = new LinkedHashMap<String, Map<String, Object>>();
        String legacyInit = "gpm." + "sensor_source.init";
        egmpMods.put("egmp-aa-ev", Json.object("{\"id\":\"egmp-aa-ev\",\"version\":\"0.8.4\",\"hooks\":{\"entry\":\"x.X\",\"points\":{\"" + legacyInit + "\":\"change\"}}}"));
        HookPlan ep = HookPlan.of(egmpMods, aaKnown, null);
        check("egmp-aa-ev 0.8.4: grants observe on androidauto.SensorSource.shutdown when mapped",
                why(ep, "egmp-aa-ev") == null && ep.points.get("androidauto.SensorSource.shutdown") != null
                        && "observe".equals(ep.points.get("androidauto.SensorSource.shutdown").get("egmp-aa-ev")), ep.points);
        HookPlan epUnmapped = HookPlan.of(egmpMods, new HashSet<String>(Arrays.asList("androidauto.SensorSource.init")), null);
        check("egmp-aa-ev 0.8.4: still loads when androidauto.SensorSource.shutdown isn't mapped",
                why(epUnmapped, "egmp-aa-ev") == null && epUnmapped.points.get("androidauto.SensorSource.shutdown") == null, epUnmapped.refused);
        egmpMods.put("egmp-aa-ev", Json.object("{\"id\":\"egmp-aa-ev\",\"version\":\"0.8.5\",\"hooks\":{\"entry\":\"x.X\",\"points\":{\"androidauto.SensorSource.init\":\"change\"}}}"));
        HookPlan epNew = HookPlan.of(egmpMods, aaKnown, null);
        check("egmp-aa-ev >= 0.8.5: requires explicit mod.json declaration",
                epNew.points.get("androidauto.SensorSource.shutdown") == null, epNew.points);
        System.exit(fail);
    }

    static boolean allowFile() throws Exception {
        File f = new File(mods, "../point-allow.txt");
        FileOutputStream o = new FileOutputStream(f);
        o.write("framework.HscanService.carSpeed observe\nframework.X.y change\nbad line here\nframework.X.z replace\n".getBytes("UTF-8"));
        o.close();
        Map<String, String> m = CarMap.readAllow(f);
        return m.size() == 2 && "observe".equals(m.get("framework.HscanService.carSpeed")) && "change".equals(m.get("framework.X.y"))
                && CarMap.readAllow(new File(mods, "../none.txt")) == null;
    }

    /** no point-allow.txt: the same limits from the catalogue beside the maps; neither: null (the plan says so) */
    static boolean allowCatalogue() throws Exception {
        File cat = new File(mods, "../catalogue-allow-test");
        cat.mkdirs();
        FileOutputStream o = new FileOutputStream(new File(cat, "framework.json"));
        o.write(("{\"points\": [{\"id\": \"framework.HscanService.carSpeed\", \"allow\": \"observe\"},"
                + " {\"id\": \"framework.X.y\"}, {\"id\": \"framework.X.z\", \"allow\": \"change\"}]}").getBytes("UTF-8"));
        o.close();
        Map<String, String> m = CarMap.readAllowFromCatalogue(cat);
        boolean ok = m != null && m.size() == 2 && "observe".equals(m.get("framework.HscanService.carSpeed")) && "change".equals(m.get("framework.X.z"));
        ok &= CarMap.readAllowFromCatalogue(new File(mods, "../no-catalogue")) == null;
        o = new FileOutputStream(new File(cat, "broken.json"));
        o.write("{not json".getBytes("UTF-8"));
        o.close();
        return ok && CarMap.readAllowFromCatalogue(cat) == null;   // a broken file could be the one with the limits
    }
}
