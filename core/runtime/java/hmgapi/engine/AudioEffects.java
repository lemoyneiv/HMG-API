package hmgapi.engine;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A mod's own audio effects in Android's effects list (patches.json "effects" on
 * /system/etc/audio_effects.conf), and the guard that takes them out again when the audio
 * server crashes with them.
 *
 *   {"type": "effects", "path": "/system/etc/audio_effects.conf", "stock": "any",
 *    "libraries": {"myeq": "/system/lib/soundfx/libmyeq.so"},
 *    "effects": {"myeq_eq": {"library": "myeq", "uuid": "<the effect's implementation uuid>"}}}
 *
 * The library file is the mod's own, put there with an "add" change (stock check, exact
 * restore). HMG-API writes the entries inside the file's libraries {} and effects {} blocks,
 * merged with other mods' (the same name twice: only if both say the same), and never
 * replaces or removes a stock entry: a name or uuid the stock file has is refused. Android's
 * audio server reads the list when it starts, so a change takes effect at the head unit's
 * next start; HMG-API never restarts the audio server itself.
 *
 * What an effect can and can't reach on these units (stock files, 2026-12-08): it runs in
 * Android's audio server on the music Android mixes (Android Auto, Bluetooth audio, apps).
 * CarPlay's library can write to the sound hardware directly (tinyalsa) or through Android
 * (AudioTrack); in the EV6 logs we have, its music and Siri streams opened the hardware
 * directly, so no effect here touched them (not checked on other cars yet). Reverse lowers the volume and plays its beeps on
 * the amplifier side (the car's audio service sends both to the MICOM), after any effect, so
 * an effect can't take them away; the reverse camera app plays nothing through Android.
 *
 * Before a mod's entries go in, its libraries are test-loaded in a throwaway process (tryLoad,
 * FxProbe): one that crashes or hangs never reaches the audio server; that mod's effects are
 * turned off instead (state/audio-effects-off.json, the reason per mod).
 *
 * The guard (main: HMG-API's service "audioguard", run by hmgapid while an enabled mod has
 * effects on): it watches the audio server's process. A new process with a new crash dump of
 * /system/bin/mediaserver is a crash (a restart someone asked for, or init's when Android's
 * framework restarts, leaves no crash dump). A crash whose backtrace runs through a mod's effect
 * library turns that mod's effects off at once; otherwise two crashes in one start, or two early
 * ones (the first EARLY_S seconds) across starts, turn every mod's effects off. Early crashes are
 * counted across starts because a crash while Android's framework starts can restart the whole
 * head unit (the stock audio service fails on the server's restart). Then it builds the effects
 * list again without them (`engine audio-effects off`: that file only) and says so on screen, or
 * that it couldn't. Updating the mod turns its effects on again; so does `hmgapid engine
 * audio-effects on`. The guard starts at boot, before Android: a crash loop that keeps Android
 * from starting is counted too.
 */
public final class AudioEffects {
    private AudioEffects() {}

    public static final String CONF = "/system/etc/audio_effects.conf";
    static final String OFF = "audio-effects-off.json";
    static final String GUARD = "audio-guard.json";
    static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{1,40}");
    static final Pattern LIB = Pattern.compile("/(system|vendor)/lib/soundfx/[A-Za-z0-9_.-]{1,80}\\.so");
    static final Pattern UUID = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    /** crashes in one start that turn the effects off */
    static final int CRASHES = 2;

    /** mods whose effects the guard turned off, and why */
    @SuppressWarnings("unchecked")
    static Map<String, String> off(Engine e) {
        Map<String, String> out = new LinkedHashMap<String, String>();
        try {
            File f = new File(e.stateDir, OFF);
            if (!f.isFile()) return out;
            for (Map.Entry<String, Object> m : Json.object(Engine.read(f)).entrySet()) out.put(m.getKey(), String.valueOf(m.getValue()));
        } catch (Exception x) {
            // unreadable: as if none
        }
        return out;
    }

    /** a mod installed again (an update): its effects back on. The reason they were off, or null if they weren't */
    static String clearOff(Engine e, String mod) {
        Map<String, String> off = off(e);
        String why = off.remove(mod);
        if (why == null) return null;
        try {
            File f = new File(e.stateDir, OFF);
            if (off.isEmpty()) f.delete();
            else Engine.write(f, Json.write(new LinkedHashMap<String, Object>(off)));
        } catch (Exception x) {
            return null;   // left as it was
        }
        return why;
    }

    /** the files a mod's patches.json adds ("add" changes, in its active parts): the only libraries its effects may name */
    @SuppressWarnings("unchecked")
    static Set<String> adds(Map<String, Object> patches, Set<String> activeParts) {
        Set<String> out = new LinkedHashSet<String>();
        Object list = patches == null ? null : patches.get("changes");
        if (!(list instanceof List)) return out;
        for (Object o : (List<Object>) list) {
            if (!(o instanceof Map)) continue;
            Map<String, Object> c = (Map<String, Object>) o;
            String part = (String) c.get("part");
            if (part != null && (activeParts == null || !activeParts.contains(part))) continue;
            if ("add".equals(c.get("type")) && c.get("path") != null) out.add(String.valueOf(c.get("path")));
        }
        return out;
    }

    /** one mod's "effects" change into the merged set: null, or what's wrong with it. own: the files the mod adds */
    @SuppressWarnings("unchecked")
    static String declare(Map<String, String[]> into, String path, Map<String, Object> c, String mod, Set<String> own, List<String> problems) {
        if (!CONF.equals(path)) return "audio effects go in " + CONF + " only";
        if (!"any".equals(c.get("stock"))) return "an \"effects\" change merges onto any version of the file: \"stock\": \"any\"";
        Object libs = c.get("libraries"), fx = c.get("effects");
        if (!(libs instanceof Map) || !(fx instanceof Map) || ((Map<String, Object>) fx).isEmpty()) {
            return "\"effects\" needs \"libraries\": {\"<name>\": \"/system/lib/soundfx/<file>.so\"} and \"effects\": {\"<name>\": {\"library\": \"<name>\", \"uuid\": \"<uuid>\"}}";
        }
        for (Map.Entry<String, Object> l : ((Map<String, Object>) libs).entrySet()) {
            if (!NAME.matcher(l.getKey()).matches()) return "library name \"" + l.getKey() + "\" (letters, digits, _)";
            if (!LIB.matcher(String.valueOf(l.getValue())).matches()) return "library " + l.getKey() + ": a file in /system/lib/soundfx (got " + l.getValue() + ")";
            if (!own.contains(String.valueOf(l.getValue()))) {
                return "library " + l.getKey() + ": " + l.getValue() + " isn't a file this mod adds (an \"add\" change): a mod's effects run its own library only, never a stock one";
            }
            merge(into, path, "library " + l.getKey(), String.valueOf(l.getValue()), mod, problems);
        }
        for (Map.Entry<String, Object> x : ((Map<String, Object>) fx).entrySet()) {
            if (!NAME.matcher(x.getKey()).matches()) return "effect name \"" + x.getKey() + "\" (letters, digits, _)";
            Map<String, Object> v = x.getValue() instanceof Map ? (Map<String, Object>) x.getValue() : null;
            String lib = v == null ? null : String.valueOf(v.get("library")), uuid = v == null ? null : String.valueOf(v.get("uuid")).toLowerCase();
            if (lib == null || !((Map<String, Object>) libs).containsKey(lib)) return "effect " + x.getKey() + ": \"library\" must be one of this change's libraries";
            if (!UUID.matcher(uuid).matches()) return "effect " + x.getKey() + ": \"uuid\" like 01234567-89ab-cdef-0123-456789abcdef";
            merge(into, path, "effect " + x.getKey(), lib + " " + uuid, mod, problems);
        }
        return null;
    }

    static final String PROBED = "audio-probe.json";

    /**
     * Each of the change's libraries test-loaded (FxProbe) with the effects that name it, before
     * anything goes in the list: null, or why the mod's effects stay out (its library crashed or
     * hung: they're turned off, state/audio-effects-off.json, as the guard would after a crash,
     * and installing the mod again turns them on to be tried again). A library that won't load or
     * lacks an effect is only a warning: Android's audio server skips it the same way. Each answer
     * that let them in is kept by the library's md5 and the uuids (state/audio-probe.json), so it
     * runs once per library. With nothing to test-load with (off the car, or an older install with no probe
     * library), a note says so and the guard is the only check.
     */
    @SuppressWarnings("unchecked")
    static String tryLoad(Engine e, Engine.Mod mod, Map<String, Object> c) {
        Map<String, Object> libs = (Map<String, Object>) c.get("libraries"), fx = (Map<String, Object>) c.get("effects");
        Map<String, File> src = sources(mod);
        for (Map.Entry<String, Object> l : libs.entrySet()) {
            String path = String.valueOf(l.getValue());
            List<String> uuids = new ArrayList<String>();
            for (Object v : fx.values()) {
                Map<String, Object> m = (Map<String, Object>) v;
                if (l.getKey().equals(m.get("library"))) uuids.add(String.valueOf(m.get("uuid")).toLowerCase());
            }
            if (uuids.isEmpty()) continue;
            File f = src.get(path);
            if (f == null || !f.isFile()) continue;   // declare() and the "add" change report it
            try {
                StringBuilder key = new StringBuilder(Engine.md5(f));
                for (String u : uuids) key.append(' ').append(u);
                Map<String, Object> seen = probed(e);
                Object was = seen.get(key.toString());
                String answer;
                if (was != null) {
                    answer = String.valueOf(was);
                } else {
                    FxProbe.Result r = FxProbe.run(e, f, uuids);
                    if (r == null) {
                        e.out.add("note     " + CONF + ": " + mod.id + ": " + path + " not test-loaded (HMG-API's test-load library isn't here: install HMG-API again);"
                                + " the audio effects guard still watches it");
                        continue;
                    }
                    if (!r.started) {   // the test-load itself failed: nothing known of the library, nothing kept
                        String last = r.text.trim();
                        last = last.isEmpty() ? "" : last.substring(last.lastIndexOf('\n') + 1);
                        e.out.add("note     " + CONF + ": " + mod.id + ": " + path + " not test-loaded (HMG-API's test-load didn't start: "
                                + (r.code == -1 ? "no answer in time" : "ended with " + r.code) + (last.isEmpty() ? "" : ", " + last) + ");"
                                + " the audio effects guard still watches it");
                        continue;
                    }
                    answer = (r.bad() ? "bad " : r.code == 0 ? "ok " : "warn ") + r.why();
                    if (!r.bad() && !e.planOnly) {   // a crash isn't kept: the effects go off, and installing the mod again tries again
                        seen.put(key.toString(), answer);
                        e.stateDir.mkdirs();
                        Engine.write(new File(e.stateDir, PROBED), Json.write(seen));
                    }
                }
                if (answer.startsWith("bad ")) {
                    String why = path + ": " + answer.substring(4);
                    if (e.planOnly) return why;   // engine plan writes nothing: the apply turns them off
                    Map<String, Object> off = new LinkedHashMap<String, Object>(off(e));
                    off.put(mod.id, why);
                    e.stateDir.mkdirs();
                    Engine.write(new File(e.stateDir, OFF), Json.write(off));
                    return why;
                }
                if (answer.startsWith("warn ")) e.out.add("warning  " + CONF + ": " + mod.id + ": " + path + ": " + answer.substring(5) + " (Android's audio server skips it)");
            } catch (Exception x) {
                e.out.add("note     " + CONF + ": " + mod.id + ": " + path + " not test-loaded (" + x + "); the audio effects guard still watches it");
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> probed(Engine e) {
        try {
            File f = new File(e.stateDir, PROBED);
            if (f.isFile()) return Json.object(Engine.read(f));
        } catch (Exception x) {
            // unreadable: test-load again
        }
        return new LinkedHashMap<String, Object>();
    }

    /** the mod's "add" changes (active parts): target path -> the mod's file */
    /**
     * The guard's step (takeOut) builds the list from what's on the unit: a mod's effects go in only
     * when each of its libraries is there with the mod's bytes, so a mod installed but not applied
     * (or a trial its recover just undid) never gets its effects listed. null, or the first library
     * that isn't.
     */
    @SuppressWarnings("unchecked")
    static String notInPlace(Engine e, Engine.Mod mod, Map<String, Object> c) {
        Map<String, File> src = sources(mod);
        for (Object v : ((Map<String, Object>) c.get("libraries")).values()) {
            String path = String.valueOf(v);
            File f = src.get(path), on = e.sys(path);
            try {
                if (f == null || !on.isFile() || !Engine.md5(f).equals(Engine.md5(on))) return path;
            } catch (Exception x) {
                return path;
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    static Map<String, File> sources(Engine.Mod mod) {
        Map<String, File> out = new LinkedHashMap<String, File>();
        Object list = mod.patches == null ? null : mod.patches.get("changes");
        if (!(list instanceof List)) return out;
        for (Object o : (List<Object>) list) {
            if (!(o instanceof Map)) continue;
            Map<String, Object> c = (Map<String, Object>) o;
            String part = (String) c.get("part");
            if (part != null && !mod.activeParts.contains(part)) continue;
            Object v = c.get("src");
            if (v instanceof List) v = ((List<?>) v).isEmpty() ? null : ((List<?>) v).get(0);
            if ("add".equals(c.get("type")) && c.get("path") != null && v != null) {
                out.put(String.valueOf(c.get("path")), new File(mod.dir, String.valueOf(v).replace("{set}", mod.set == null ? "" : mod.set)));
            }
        }
        return out;
    }

    static void merge(Map<String, String[]> into, String path, String key, String value, String mod, List<String> problems) {
        String[] prev = into.get(key);
        if (prev != null && !prev[0].equals(value)) problems.add("conflict: " + path + ": " + key + ": " + prev[1] + " and " + mod + " declare it differently");
        into.put(key, new String[] { value, mod });
    }

    /**
     * The effects list with the mods' entries added: {text, null}, or {null, why}. The entries
     * go last inside the top-level libraries {} and effects {} blocks (each block made when the
     * file has none). Comments are kept; a stock name or uuid is never replaced.
     */
    static String[] edit(String conf, Map<String, String[]> entries) {
        List<String> lines = new ArrayList<String>(java.util.Arrays.asList(conf.split("\n", -1)));
        Map<String, int[]> blocks = blocks(lines);   // "libraries"/"effects" -> {open line, close line}
        Set<String> stock = names(lines, blocks);
        StringBuilder libs = new StringBuilder(), fx = new StringBuilder();
        for (Map.Entry<String, String[]> en : entries.entrySet()) {
            String[] k = en.getKey().split(" ", 2);
            String[] v = en.getValue()[0].split(" ");
            if (stock.contains(en.getKey())) return new String[] { null, en.getValue()[1] + ": " + en.getKey() + " is already in the stock list (a mod adds its own, never replaces one)" };
            if ("effect".equals(k[0]) && stock.contains("uuid " + v[1])) {
                return new String[] { null, en.getValue()[1] + ": effect " + k[1] + ": the stock list already has uuid " + v[1] };
            }
            if ("library".equals(k[0])) libs.append("  ").append(k[1]).append(" {\n    path ").append(v[0]).append("\n  }\n");
            else fx.append("  ").append(k[1]).append(" {\n    library ").append(v[0]).append("\n    uuid ").append(v[1]).append("\n  }\n");
        }
        // insert the later block first, so the earlier one's line numbers still hold
        List<String[]> ins = new ArrayList<String[]>();
        ins.add(new String[] { "libraries", libs.toString() });
        ins.add(new String[] { "effects", fx.toString() });
        java.util.Collections.sort(ins, new java.util.Comparator<String[]>() {
            public int compare(String[] a, String[] b) {
                return line(blocks, b[0]) - line(blocks, a[0]);
            }
        });
        for (String[] i : ins) {
            if (i[1].isEmpty()) continue;
            int[] b = blocks.get(i[0]);
            List<String> add = new ArrayList<String>(java.util.Arrays.asList(i[1].split("\n")));
            if (b == null) {
                int at = lines.size() > 0 && lines.get(lines.size() - 1).isEmpty() ? lines.size() - 1 : lines.size();
                add.add(0, i[0] + " {");
                add.add("}");
                lines.addAll(at, add);
            } else {
                lines.addAll(b[1], add);
            }
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) out.append(lines.get(i)).append(i + 1 < lines.size() ? "\n" : "");
        return new String[] { out.toString(), null };
    }

    static int line(Map<String, int[]> blocks, String name) {
        int[] b = blocks.get(name);
        return b == null ? Integer.MAX_VALUE : b[0];
    }

    /** the top-level libraries {} and effects {} blocks: {open line, close line}; # comments skipped */
    static Map<String, int[]> blocks(List<String> lines) {
        Map<String, int[]> out = new LinkedHashMap<String, int[]>();
        int depth = 0;
        String open = null;
        int openAt = -1;
        for (int i = 0; i < lines.size(); i++) {
            String l = code(lines.get(i));
            for (int j = 0; j < l.length(); j++) {
                char ch = l.charAt(j);
                if (ch == '{') {
                    if (depth == 0) {
                        String head = l.substring(0, j).trim();
                        open = head.isEmpty() && i > 0 ? code(lines.get(i - 1)).trim() : head;
                        openAt = i;
                    }
                    depth++;
                } else if (ch == '}') {
                    depth--;
                    if (depth == 0 && open != null) {
                        if (("libraries".equals(open) || "effects".equals(open)) && !out.containsKey(open)) out.put(open, new int[] { openAt, i });
                        open = null;
                    }
                }
            }
        }
        return out;
    }

    /** "library <name>", "effect <name>" and "uuid <uuid>" already in the list */
    static Set<String> names(List<String> lines, Map<String, int[]> blocks) {
        Set<String> out = new LinkedHashSet<String>();
        for (Map.Entry<String, int[]> b : blocks.entrySet()) {
            String kind = "libraries".equals(b.getKey()) ? "library " : "effect ";
            int depth = 0;
            for (int i = b.getValue()[0]; i <= b.getValue()[1]; i++) {
                String l = code(lines.get(i));
                Matcher m = Pattern.compile("^\\s*([A-Za-z0-9_]+)\\s*\\{").matcher(l);
                if (depth == 1 && m.find()) out.add(kind + m.group(1));
                Matcher u = Pattern.compile("^\\s*uuid\\s+([0-9a-fA-F-]{36})").matcher(l);
                if (u.find()) out.add("uuid " + u.group(1).toLowerCase());
                for (char ch : l.toCharArray()) depth += ch == '{' ? 1 : ch == '}' ? -1 : 0;
            }
        }
        return out;
    }

    static String code(String l) {
        int h = l.indexOf('#');
        return h < 0 ? l : l.substring(0, h);
    }

    /** engine audio-effects [on|off]: which mods have effects and whether the guard turned them off; on: back on; off: the guard's step */
    static int command(Engine e, String[] args) throws Exception {
        if (args.length > 1 && "off".equals(args[1])) return takeOut(e, args.length > 2 && "--guard".equals(args[2]));
        if (args.length > 1 && "on".equals(args[1])) {
            new File(e.stateDir, OFF).delete();
            new File(e.stateDir, GUARD).delete();
            e.out.add("audio effects: back on; run `engine apply` (Apply changes in the app), then restart the head unit");
            return 0;
        }
        List<String> mods = withEffects(e.data);
        Map<String, String> off = off(e);
        if (mods.isEmpty()) e.out.add("audio effects: no enabled mod has any");
        for (String m : mods) e.out.add("audio effects: " + m + (off.containsKey(m) ? ": off (" + off.get(m) + ")" : ": on"));
        return 0;
    }

    /** the enabled mods whose patches.json has an "effects" change */
    @SuppressWarnings("unchecked")
    static List<String> withEffects(File data) {
        List<String> out = new ArrayList<String>();
        File[] ds = new File(data, "mods").listFiles();
        if (ds == null) return out;
        java.util.Arrays.sort(ds);
        for (File d : ds) {
            if ("hmgapi".equals(d.getName()) || new File(d, ".disabled").exists()) continue;
            try {
                File pj = new File(d, "patches.json");
                if (!pj.isFile()) continue;
                Object ch = Json.object(Engine.read(pj)).get("changes");
                if (ch instanceof List) {
                    for (Object o : (List<Object>) ch) {
                        if (o instanceof Map && "effects".equals(((Map<String, Object>) o).get("type"))) {
                            out.add(d.getName());
                            break;
                        }
                    }
                }
            } catch (Exception x) {
                // unreadable: the engine reports it when it applies
            }
        }
        return out;
    }

    /**
     * engine audio-effects off: the effects list built again with every mod's effects that the
     * guard turned off left out (state/audio-effects-off.json), and nothing else. Only this file
     * is written (Plan.only): the stock list, or the other mods' changes to it without those
     * effects. Whatever else the owner installed but hasn't applied stays as it is, and a problem
     * in another mod's other files doesn't stop it. The mods' state is published either way, so
     * hmgapid drops the guard once no mod's effects are on. guard: the guard asked (--guard), so
     * this says it on screen, before the state goes out: publishing it stops the guard.
     * An apply waiting (a trial, or one a power cut stopped before boot.sh's recover ran) is
     * recovered first, as boot.sh does: an apply over its journal would lose what it saved. Only
     * the effects of mods whose libraries are on the unit go in (notInPlace).
     */
    static int takeOut(Engine e, boolean guard) throws Exception {
        int rc = 3;
        try {
            if (e.journalFile.exists()) {
                e.out.add("audio effects: an earlier apply isn't finished or is a trial: recovering it first (engine recover)");
                int before = e.out.size();
                e.recover();
                if (e.journalFile.exists()) {
                    e.out.add("audio effects: " + CONF + " not rebuilt: the recover didn't finish (`engine recover` says why)");
                    return rc;
                }
                for (String l : e.out.subList(before, e.out.size())) {
                    if (l.startsWith("rolled back")) {
                        e.out.add("audio effects: restart the head unit once parked: running apps may still use the files the recover put back");
                        break;
                    }
                }
            }
            e.effectsInPlaceOnly = true;
            Engine.Plan p = e.plan(false, false);
            p.only(CONF, e.problems);
            if (!e.problems.isEmpty()) {
                e.out.add("audio effects: " + CONF + " not rebuilt: " + e.problems.size() + " problem(s)");
                for (String x : e.problems) e.out.add("  " + x);
                rc = 3;
            } else if (p.isEmpty()) {
                e.out.add("audio effects: " + CONF + " already without them");
                rc = 0;
            } else {
                rc = e.apply(p, false);
            }
        } finally {
            if (guard) {
                try {
                    Engine.exec("/system/bin/am", "broadcast", "-a", "com.hkmc.intent.action.TOAST", "-e", "com.hkmc.intent.extra.TOAST_MESSAGE",
                            toast(rc), "--ez", "com.hkmc.intent.extra.TOAST_POPUPSHOWING", "true");
                } catch (Exception x) {
                    e.out.add("audio effects: couldn't say it on screen: " + x);   // Android not up yet: the log and the app say it
                }
            }
            LiveState.publish(e);
        }
        return rc;
    }

    // ---- the guard

    /** a crash dump's identity: its name, length and time (rotated names are written again) */
    static String key(File t) {
        return t.getName() + " " + t.length() + " " + t.lastModified();
    }

    /** the crash dumps there now (the guard's start: none of them is a crash of this start) */
    static Set<String> dumps(String root) {
        Set<String> out = new LinkedHashSet<String>();
        File[] ts = new File(root + "/data/tombstones").listFiles();
        if (ts != null) for (File t : ts) if (t.getName().startsWith("tombstone_")) out.add(key(t));
        return out;
    }

    /**
     * A crash dump of the audio server process pid that the guard hasn't seen yet, or null.
     * debuggerd starts a dump with "pid: <pid>, tid: ..., name: ... >>> <command> <<<". Matched by
     * the pid and by being new, never by the file's time: these units start on a boot clock and set
     * the real time later, so times jump (and a dump from an earlier start can look newer).
     */
    static File crashDump(String root, int pid, Set<String> seen) {
        File[] ts = new File(root + "/data/tombstones").listFiles();
        if (ts == null) return null;
        for (File t : ts) {
            if (!t.getName().startsWith("tombstone_") || seen.contains(key(t))) continue;
            if (mediaDump(t, pid)) {
                seen.add(key(t));
                return t;
            }
        }
        return null;
    }

    /** a crash dump of the audio server (of process pid; any: -1) */
    static boolean mediaDump(File t, int pid) {
        try {
            String head = Engine.read(t);
            if (head.length() > 8192) head = head.substring(0, 8192);
            return head.contains(">>> /system/bin/mediaserver <<<") && (pid < 0 || head.contains("pid: " + pid + ","));
        } catch (Exception x) {
            return false;   // unreadable: not counted
        }
    }

    /** the pid of the process whose command line starts with name ("/system/bin/mediaserver", "zygote"), or -1 */
    static int pid(String root, String name) {
        File[] ps = new File(root + "/proc").listFiles();
        if (ps == null) return -1;
        for (File p : ps) {
            if (!p.getName().matches("[0-9]+")) continue;
            try {
                String cmd = Engine.read(new File(p, "cmdline"));
                int z = cmd.indexOf('\0');
                if ((z < 0 ? cmd : cmd.substring(0, z)).equals(name)) return Integer.parseInt(p.getName());
            } catch (Exception x) {
                // gone meanwhile
            }
        }
        return -1;
    }

    /** the guard's memory between looks */
    static final class Watch {
        int media;
        final Set<String> seen;
        /** audio server crash dumps an earlier start's guard never saw (Watch(Engine, String)) */
        final List<File> missed = new ArrayList<File>();

        /** no earlier start's list: every dump there now was before the guard */
        Watch(String root) {
            seen = dumps(root);
        }

        /**
         * The guard's start with the dumps it saw before (state/audio-guard.json "seen", saveSeen).
         * A crash that restarts the head unit between two looks (2 s) leaves a dump no look saw:
         * an audio server dump that isn't on that list is such a crash (missed), counted at this
         * start. The list counts only for the same effects list (conf): with another one, or none
         * saved, every dump there now was before these effects (a stock crash while no mod's
         * effects were on, or another mod's).
         */
        @SuppressWarnings("unchecked")
        Watch(Engine e, String conf) {
            seen = dumps(e.root);
            Map<String, Object> g = rawGuard(e);
            if (!(g.get("seen") instanceof List) || !conf.equals(g.get("seen_conf"))) return;
            Set<String> before = new LinkedHashSet<String>();
            for (Object o : (List<Object>) g.get("seen")) before.add(String.valueOf(o));
            File[] ts = new File(e.root + "/data/tombstones").listFiles();
            if (ts == null) return;
            java.util.Arrays.sort(ts);
            for (File t : ts) if (t.getName().startsWith("tombstone_") && !before.contains(key(t)) && mediaDump(t, -1)) missed.add(t);
        }
    }

    /** audio-guard.json as it is, whichever effects list it counted for */
    static Map<String, Object> rawGuard(Engine e) {
        try {
            File f = new File(e.stateDir, GUARD);
            if (f.isFile()) return Json.object(Engine.read(f));
        } catch (Exception x) {
            // unreadable: as if nothing was saved
        }
        return new LinkedHashMap<String, Object>();
    }

    /** the dumps the guard has seen, for its next start (Watch(Engine, String)), with the effects list they go with */
    static void saveSeen(Engine e, Set<String> seen, String conf) throws Exception {
        Map<String, Object> g = rawGuard(e);
        g.put("seen", new ArrayList<String>(seen));
        g.put("seen_conf", conf);
        e.stateDir.mkdirs();
        Engine.write(new File(e.stateDir, GUARD), Json.write(g));
    }

    /**
     * One look: the audio server's pid now, against the last look. Returns the crash dump when
     * the audio server crashed since, else null: a new audio server, with a new dump of the old
     * one. The dump alone proves a crash (debuggerd writes one only for a crash signal; a restart
     * someone asked for, or init's when Android's framework restarts, leaves none), so a crash
     * that also brought the framework down counts too. The dump can be written seconds before the
     * new process shows up (init restarts a process that lived under 5 s only 5 s after its
     * start), so it isn't matched by time.
     */
    static File crashed(String root, Watch w) {
        int media = pid(root, "/system/bin/mediaserver");
        File dump = null;
        if (w.media > 0 && media > 0 && media != w.media) dump = crashDump(root, w.media, w.seen);
        if (media > 0) w.media = media;
        return dump;
    }

    /** seconds since the kernel started (/proc/uptime), or -1 */
    static long uptime(String root) {
        try {
            String u = Engine.read(new File(root + "/proc/uptime")).trim();
            int sp = u.indexOf(' ');
            return (long) Double.parseDouble(sp < 0 ? u : u.substring(0, sp));
        } catch (Exception x) {
            return -1;
        }
    }

    /** a crash this long after the kernel started is early: one that can come back at every start */
    static final long EARLY_S = 300;

    /**
     * The guard's count after one more crash (state/audio-guard.json): {this start's, early ones
     * across starts}. A crash while Android's framework starts can restart the whole head unit
     * (a stock framework bug), which a count per start alone would start again from zero at each
     * restart: early crashes (the first EARLY_S seconds) are counted across starts too, until a
     * start gets past EARLY_S with none (resetEarly) or the effects list changes (conf: its md5).
     */
    @SuppressWarnings("unchecked")
    static int[] count(Engine e, String bootId, String conf, long up) throws Exception {
        Map<String, Object> g = guardState(e, conf);
        Map<String, Object> raw = rawGuard(e);   // the seen list stays, whichever list it counted for
        for (String k : new String[] { "seen", "seen_conf" }) if (raw.containsKey(k)) g.put(k, raw.get(k));
        int n = bootId.equals(g.get("boot")) ? num(g, "crashes") : 0;
        int early = num(g, "early") + (up >= 0 && up < EARLY_S ? 1 : 0);
        g.put("conf", conf);
        g.put("boot", bootId);
        g.put("crashes", ++n);
        g.put("early", early);
        e.stateDir.mkdirs();
        Engine.write(new File(e.stateDir, GUARD), Json.write(g));
        return new int[] { n, early };
    }

    /** this start got past EARLY_S with no crash: the early count back to 0 */
    static void resetEarly(Engine e, String bootId, String conf) throws Exception {
        Map<String, Object> g = guardState(e, conf);
        if (num(g, "early") == 0 || bootId.equals(g.get("boot"))) return;   // nothing counted, or a crash this start
        g.put("early", 0);
        Engine.write(new File(e.stateDir, GUARD), Json.write(g));
    }

    /** the guard's state; empty when it was counted for another effects list */
    static Map<String, Object> guardState(Engine e, String conf) {
        try {
            File f = new File(e.stateDir, GUARD);
            if (f.isFile()) {
                Map<String, Object> g = Json.object(Engine.read(f));
                if (conf.equals(g.get("conf"))) return g;
            }
        } catch (Exception x) {
            // unreadable: as if nothing was counted
        }
        return new LinkedHashMap<String, Object>();
    }

    static int num(Map<String, Object> g, String k) {
        return g.get(k) instanceof Number ? ((Number) g.get(k)).intValue() : 0;
    }

    /** the enabled mods' effect libraries (their "effects" changes): path -> mod */
    @SuppressWarnings("unchecked")
    static Map<String, String> libraries(File data) {
        Map<String, String> out = new LinkedHashMap<String, String>();
        for (String m : withEffects(data)) {
            try {
                for (Object o : (List<Object>) Json.object(Engine.read(new File(data, "mods/" + m + "/patches.json"))).get("changes")) {
                    if (!(o instanceof Map) || !"effects".equals(((Map<String, Object>) o).get("type"))) continue;
                    Object libs = ((Map<String, Object>) o).get("libraries");
                    if (libs instanceof Map) for (Object v : ((Map<String, Object>) libs).values()) out.put(String.valueOf(v), m);
                }
            } catch (Exception x) {
                // unreadable: the engine reports it when it applies
            }
        }
        return out;
    }

    /** the libraries in the dump's backtrace (the crashing thread's: "#00  pc 0001234  /system/lib/soundfx/libx.so") */
    static Set<String> frames(String dump) {
        Set<String> out = new LinkedHashSet<String>();
        int at = dump.indexOf("\nbacktrace:");
        if (at < 0) return out;
        Matcher m = Pattern.compile("\n\\s+#[0-9]+\\s+pc\\s+[0-9a-f]+\\s+(/\\S+)").matcher(dump);
        int pos = at + 1;
        while (m.find(pos) && m.start() == dump.indexOf('\n', pos)) {   // only the block right after "backtrace:"
            out.add(m.group(1));
            pos = m.end();
        }
        return out;
    }

    /**
     * The guard's step after a crash: the mods turned off now (empty: none yet). A crash inside a
     * mod's effect library (a frame of the dump's backtrace) turns that mod's effects off at once;
     * otherwise CRASHES in one start, or CRASHES early ones across starts, turn every mod's off.
     */
    static Set<String> afterCrash(Engine e, String bootId, String conf, long up, File dump) throws Exception {
        int[] n = count(e, bootId, conf, up);
        System.out.println("audioguard: Android's audio server crashed (" + dump.getName() + "), " + n[0] + " this start, " + n[1] + " early across starts");
        Map<String, Object> off = new LinkedHashMap<String, Object>(off(e));
        Set<String> now = new LinkedHashSet<String>();
        String text = "";
        try {
            text = Engine.read(dump);
        } catch (Exception x) {
            // unreadable: counted only
        }
        Map<String, String> libs = libraries(e.data);
        for (String f : frames(text)) {
            String m = libs.get(f);
            if (m != null && !off.containsKey(m)) {
                off.put(m, "Android's audio server crashed in its library (" + f + ", " + dump.getName() + ")");
                now.add(m);
            }
        }
        if (now.isEmpty() && (n[0] >= CRASHES || n[1] >= CRASHES)) {
            String why = n[0] >= CRASHES ? n[0] + " times in one start" : n[1] + " times as the head unit started";
            for (String m : withEffects(e.data)) {
                if (!off.containsKey(m)) {
                    off.put(m, "Android's audio server crashed " + why + " with them loaded");
                    now.add(m);
                }
            }
        }
        if (now.isEmpty()) return now;
        e.stateDir.mkdirs();
        Engine.write(new File(e.stateDir, OFF), Json.write(off));
        System.out.println("audioguard: mods' audio effects off: " + now);
        return now;
    }

    /** what the guard says on screen once it turned the effects off: rc of `engine audio-effects off` */
    static String toast(int rc) {
        if (rc == 0) {
            return "HMG-API turned the mods' audio effects off: Android's audio server kept crashing with them."
                    + " Updating the mod turns its effects on again (or: hmgapid engine audio-effects on, then Apply changes)";
        }
        return "HMG-API couldn't take the mods' audio effects out of Android's effects list (Android's audio server kept crashing"
                + " with them): uninstall the mod with audio effects in the HMG-API app";
    }

    /**
     * afterCrash turned effects off: the effects list built again without them. hmgapid runs it on
     * its own: it says it on screen, and publishing the state ends this guard (hmgapid drops it once
     * no mod's effects are on), maybe before the answer comes back here. false: nothing left to watch.
     */
    static boolean stepOff(Engine e) throws Exception {
        System.out.println("audioguard: building the effects list again without them (engine audio-effects off)");
        Engine.Run r = Engine.exec(Engine.env("HMGAPI_HMGAPID", "/system/bin/hmgapid"), "engine", "audio-effects", "off", "--guard");
        System.out.println("audioguard: " + (r.code == 0 ? "effects list without them: " : "effects list NOT rebuilt (" + r.code + "): ") + r.text.trim());
        List<String> on = withEffects(e.data);
        on.removeAll(off(e).keySet());
        return !on.isEmpty();
    }

    public static void main(String[] a) throws Exception {
        Engine e = new Engine();
        List<String> on = withEffects(e.data);
        on.removeAll(off(e).keySet());
        if (on.isEmpty()) return;   // no mod's effects are on: nothing to watch (hmgapid drops the guard when the state is published)
        String bootId = Engine.read(new File(e.root + "/proc/sys/kernel/random/boot_id")).trim();
        String conf = Engine.md5(new File(e.root + CONF));
        // started at "boot", before the zygote, so a crash loop that keeps Android from starting is counted too
        Watch w = new Watch(e, conf);
        for (File dump : w.missed) {
            // the head unit restarted from it before a look: an early crash (one that restarts the
            // unit is what the count across starts is for), its own start
            System.out.println("audioguard: a crash dump no look saw (" + dump.getName() + "): an earlier start's crash");
            if (!afterCrash(e, "earlier start " + key(dump), conf, 0, dump).isEmpty()) {
                if (!stepOff(e)) System.exit(0);
                conf = Engine.md5(new File(e.root + CONF));
            }
        }
        saveSeen(e, w.seen, conf);
        boolean lasted = false;
        while (true) {
            File dump = crashed(e.root, w);
            long up = uptime(e.root);
            if (dump != null) saveSeen(e, w.seen, conf);
            if (dump != null && !afterCrash(e, bootId, conf, up, dump).isEmpty()) {
                if (!stepOff(e)) System.exit(0);
                conf = Engine.md5(new File(e.root + CONF));   // other mods' effects may still be on: watch on
                saveSeen(e, w.seen, conf);
            }
            if (!lasted && up >= EARLY_S) {
                lasted = true;
                resetEarly(e, bootId, conf);
            }
            Thread.sleep(2000);
        }
    }
}
