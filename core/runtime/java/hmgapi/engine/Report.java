package hmgapi.engine;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * engine report [--usb]: the Car Report, what a maintainer needs to make HMG-API work
 * on a car it doesn't know yet (or fix what's missing on one it does), from the car
 * itself: what the head unit is (model, region, firmware), the hook map and which
 * points it lacks, this car mapped from its own files (MapProbe: names only, ready to
 * become its map), the last on-car map check, the unit's features, each installed
 * mod and whether it loads here, HMG-API's recent errors, and the unit's network
 * (NetReport: the stock firewall and its rules, routes, logged drops).
 *
 * Model-level facts only. Never: anything from /data but HMG-API's own state, VIN,
 * serials, phone numbers, IMEI, account details, addresses. Log lines are scrubbed
 * (scrub) before they're kept.
 *
 * HMG-API's errors come from its log keeper's file (logs/hmgapi/log.log), scrubbed.
 *
 * Writes /data/hmgapi/public/reports/<name>.json and .md (--usb: also to
 * "HMG-API reports" on every USB stick), and prints the summary, the file name and
 * a link to a pre-filled GitHub issue (issue-url: ...). The folder keeps the newest
 * KEEP_REPORTS Car Reports (prune); the copies on USB sticks are the owner's.
 */
final class Report {
    private Report() {}

    static final String REPO = "Open-HMG/HMG-API";
    static final String[] USB = { "/storage/usb0", "/storage/usb1", "/storage/usb2" };

    @SuppressWarnings("unchecked")
    static int run(Engine e, boolean usb) throws Exception {
        Map<String, Object> r = new LinkedHashMap<String, Object>();
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmm").format(new Date());
        r.put("report", "hmgapi car report 1");
        r.put("date", stamp);
        r.put("hmgapi", Engine.HMGAPI_VERSION);
        r.put("build", installedBuild(e));   // test builds share a version: which commit this is
        Map<String, Object> unit = new LinkedHashMap<String, Object>();
        for (String k : new String[] {"product", "make", "name", "model", "region", "firmware", "platform", "android", "onebin"}) {
            unit.put(k, e.facts.get(k));
        }
        unit.put("wifi_chip", e.facts.features().contains("hmgapi.wifi"));
        unit.put("wifi", e.facts.wifi());   // seen, stock hotspot, unpowered (the hotspot feature off) or none
        unit.put("features", new ArrayList<Object>(e.facts.features()));
        r.put("unit", unit);

        CarMap map = CarMap.load(e.root, e.facts, e.hmgapi);
        Map<String, Object> mj = new LinkedHashMap<String, Object>();
        mj.put("summary", map.describe());
        mj.put("status", map.status);
        mj.put("folder", map.folder);
        mj.put("hooks_on", map.runnable);
        mj.put("missing", notNoFiles(map.missing));
        mj.put("mapped_here", new ArrayList<Object>(map.local));   // state/local-map.json: for a maintainer to make official
        if (map.localWhy != null) mj.put("mapped_here_off", map.localWhy);
        r.put("map", mj);

        // this car mapped from its own files: names for a new map, or what changed on a known car
        Map<String, Object> pj = new LinkedHashMap<String, Object>();
        try {
            File maps = new File(e.root + "/data/hmgapi/maps");
            MapProbe p = new MapProbe(e.root + "/system", e.root + "/data/hmgapi/stock", maps, new File(maps, "catalogue"));
            p.run(new File(maps, "catalogue"));
            pj.put("found", (long) p.points.size());
            pj.put("by_reference", new ArrayList<Object>(p.byReference));
            // each app's name set: one HMG-API has mapped means this car's names for it are known
            // (maps/names); a new one is the only part a maintainer still maps
            pj.put("namesets", new TreeMap<String, Object>(p.namesets));
            pj.put("by_name_set", new ArrayList<Object>(p.byNameSet));
            pj.put("not_found", notNoFiles(p.missing));
            Map<String, Object> noFiles = new TreeMap<String, Object>();
            for (Map.Entry<String, String> m : p.missing.entrySet()) {
                if (m.getValue().startsWith("no stock ")) noFiles.put(CarMap.appOfId(m.getKey()), m.getValue());
            }
            pj.put("apps_absent", noFiles);
            pj.put("files", new TreeMap<String, Object>(p.files));
            pj.put("app_files", p.appFiles);
            pj.put("points", p.points);
            if (map.folder != null) {
                List<Object> differs = new ArrayList<Object>();
                for (Map.Entry<String, Map<String, Object>> en : p.points.entrySet()) {
                    Map<String, Object> have = map.points.get(en.getKey());
                    if (have != null && !String.valueOf(have).equals(String.valueOf(en.getValue()))) differs.add(en.getKey());
                }
                pj.put("differs_from_map", differs);
                // points HMG-API's map itself lists as missing (car.json "missing") that this
                // unit finds: the map is likely wrong there (#47), a maintainer should look
                pj.put("found_here_missing_in_map", foundHereMissingInMap(
                        map.carJson == null ? null : (Map<String, Object>) map.carJson.get("missing"), p.points, map.points));
            }
        } catch (Throwable t) {
            pj.put("error", scrub(String.valueOf(t)));
        }
        r.put("map_car", pj);

        File check = new File(e.stateDir, "map-check.json");
        if (check.isFile()) {
            Map<String, Object> c = Json.object(Engine.read(check));
            Map<String, Object> cj = new LinkedHashMap<String, Object>();
            // files (the map's stock-file md5s it was checked against) and product: model-level, and
            // what tools/mark-verified.py needs to mark the map verified from this report alone
            for (String k : new String[] {"folder", "ok", "points", "failed", "date", "files", "product"}) cj.put(k, c.get(k));
            r.put("verify_map", cj);
        }

        // mods: installed, on, and whether they load on this car
        boolean bleOn = ModRuntime.bleOn(e);
        List<String> bleModsWaiting = new ArrayList<String>();
        HookPlan plan = e.hookPlan();
        List<Object> mods = new ArrayList<Object>();
        File[] ds = new File(e.data, "mods").listFiles();
        if (ds != null) {
            java.util.Arrays.sort(ds);
            for (File d : ds) {
                File mf = new File(d, "mod.json");
                if (!mf.isFile()) continue;
                Map<String, Object> m = new LinkedHashMap<String, Object>();
                try {
                    Map<String, Object> raw = Json.object(Engine.read(mf));
                    boolean modOn = !new File(d, ".disabled").exists();
                    m.put("id", raw.get("id"));
                    m.put("version", raw.get("version"));
                    m.put("on", modOn);
                    String sys = raw.containsKey("system") ? SystemCheck.check(raw.get("system"), e.facts, SystemCheck.asksHotspot(raw)) : null;
                    m.put("supports_this_car", sys == null);
                    if (sys != null) m.put("why_not", sys);
                    if (plan.refused.containsKey(d.getName())) m.put("hooks_not_loaded", plan.refused.get(d.getName()));
                    ModRuntime.Decl decl = ModRuntime.of(d.getName(), raw, null);
                    if (decl.ble) {
                        m.put("ble", Boolean.TRUE);
                        if (modOn && !bleOn) {
                            m.put("ble_off_warning", "BLE is off (owner setting)");
                            bleModsWaiting.add(String.valueOf(raw.get("id") != null ? raw.get("id") : d.getName()));
                        }
                    }
                    if (plan.capped.containsKey(d.getName())) m.put("hooks_capped", new LinkedHashMap<String, Object>(plan.capped.get(d.getName())));
                    if (plan.idle.containsKey(d.getName())) m.put("hooks_idle", new LinkedHashMap<String, Object>(plan.idle.get(d.getName())));
                    if (plan.skipped.containsKey(d.getName())) m.put("hooks_skipped", new LinkedHashMap<String, Object>(plan.skipped.get(d.getName())));
                } catch (Exception x) {
                    m.put("id", d.getName());
                    m.put("error", scrub(String.valueOf(x)));
                }
                mods.add(m);
            }
        }
        r.put("mods", mods);
        Map<String, Object> ble = collectBle(e, bleOn, bleModsWaiting);
        r.put("ble", ble);
        r.put("protection", protection(e));
        r.put("errors", errors(e));
        Map<String, Object> net;
        try {
            net = NetReport.collect(e);
            net.put("summary", NetReport.summary(net));
        } catch (Throwable t) {
            net = new LinkedHashMap<String, Object>();
            net.put("error", scrub(String.valueOf(t)));
        }
        r.put("network", net);

        // out: public/reports (the Car Report app reads it), and USB sticks
        String name = "car-report-" + safe(e.facts.get("model")) + "-" + safe(e.facts.get("region")) + "-"
                + safe(e.facts.get("firmware")) + "-" + stamp;
        r.put("options", options(e, name));
        String json = Json.write(r), md = markdown(r, name);
        File dir = new File(e.data, "public/reports");
        dir.mkdirs();
        dir.setReadable(true, false);   // adb pull (shell user) and the HMG-API app
        dir.setExecutable(true, false);
        Engine.write(new File(dir, name + ".json"), json);
        Engine.write(new File(dir, name + ".md"), md);
        new File(dir, name + ".json").setReadable(true, false);
        new File(dir, name + ".md").setReadable(true, false);
        int pruned = prune(dir, "car-report-", KEEP_REPORTS);
        List<String> sticks = new ArrayList<String>();
        if (usb) {
            for (String u : USB) {
                File root = new File(e.root + u);
                if (!root.isDirectory() || root.list() == null) continue;
                File d = new File(root, "HMG-API reports");
                if (!d.isDirectory() && !d.mkdirs()) continue;
                Engine.write(new File(d, name + ".json"), json);
                Engine.write(new File(d, name + ".md"), md);
                sticks.add(u + "/HMG-API reports");
            }
        }
        e.out.add("report: " + name);
        e.out.add("car: " + carName(unit) + " " + unit.get("product"));
        e.out.add(map.describe());
        e.out.add("map-car: " + (mapCarError(pj) != null ? mapCarError(pj) : pj.get("found") + " hook point(s) found, "
                + ((Map<?, ?>) pj.get("not_found") == null ? 0 : ((Map<?, ?>) pj.get("not_found")).size()) + " not found"));
        String dis = disagreement(pj);
        if (dis != null) e.out.add("check the map: " + dis);
        e.out.add("saved: " + dir.getPath() + "/" + name + ".json");
        if (pruned > 0) e.out.add("removed: " + pruned + " older Car Report(s) (the newest " + KEEP_REPORTS + " are kept)");
        e.out.add("ble: " + bleSummaryLine(ble));
        if (net.get("summary") != null) e.out.add("network: " + net.get("summary"));
        Map<String, Object> pr = (Map<String, Object>) r.get("protection");
        e.out.add("safety: " + ((List<?>) pr.get("processes_seen")).size() + " protected process(es) started with no mod, "
                + ((List<?>) pr.get("refused")).size() + " mod hook(s) refused, " + ((List<?>) pr.get("undeclared_hooks")).size()
                + " direct hook(s) outside declared points");
        for (String s : sticks) e.out.add("usb: " + s + "/" + name + ".json");
        if (usb && sticks.isEmpty()) e.out.add("usb: no USB stick found (the report is in HMG-API's folder; adb pull works too)");
        e.out.add("issue-url: " + issueUrl(r, name));
        return 0;
    }

    static String join(List<Object> l) {
        StringBuilder b = new StringBuilder();
        for (Object o : l) b.append(b.length() == 0 ? "" : ", ").append('`').append(o).append('`');
        return b.toString();
    }

    static Map<String, Object> notNoFiles(Map<String, String> missing) {
        Map<String, Object> m = new TreeMap<String, Object>();
        for (Map.Entry<String, String> x : missing.entrySet()) if (!x.getValue().startsWith("no stock ")) m.put(x.getKey(), x.getValue());
        return m;
    }

    /** how long a report waits for its own read of the options before it's written without them */
    static final long OPTIONS_WAIT_MS = 20000;
    static final String WAITING = "waiting for the head unit's answer (this report is updated when it comes)";

    /**
     * The car's trim and options (Vehicle.READINGS "option.*") through the vehicle service, so
     * Car Reports show how cars on one build differ. Raw values; "-" where the car doesn't say.
     * When the service isn't running, a read of its own (a second app_process and a binder call
     * that can take long, or not come back): it runs on its own, writes its answer to a file and
     * then runs `engine report-options`, which puts it into the report. The report waits
     * OPTIONS_WAIT_MS for it, then is written with "status": WAITING, so a Car Report (the
     * install's own included) never hangs on it.
     */
    static Map<String, Object> options(Engine e, String name) {
        Map<String, Object> out = new java.util.TreeMap<String, Object>();
        String read = Engine.env("HMGAPI_OPTIONS_READ", "");   // tests: the one-off read's command
        if (e.host && Engine.env("HMGAPI_HMGAPID", "").isEmpty()) return out;   // desktop tests: no car
        List<String> cmd = new ArrayList<String>();
        cmd.add(Engine.env("HMGAPI_HMGAPID", "/system/bin/hmgapid"));
        cmd.add("vehicle");
        for (String n : Vehicle.READINGS.keySet()) if (n.startsWith("option.")) cmd.add(n);
        try {
            Engine.Run run = Engine.exec(cmd.toArray(new String[0]));
            parse(run.text, out);
            if (out.isEmpty() && (!e.host || !read.isEmpty())) {
                // the vehicle service runs only while a mod reads the car: one read of its own instead
                StringBuilder one = new StringBuilder(read.isEmpty()
                        ? "CLASSPATH=/system/framework/hmgapi-hook.jar /system/bin/app_process /system/bin hmgapi.vehicle.Hub read" : read);
                for (String n : cmd.subList(2, cmd.size())) one.append(' ').append(n);
                File dir = new File(e.stateDir, "report-options");
                dir.mkdirs();
                File ans = new File(dir, name + ".txt");
                ans.delete();
                // its own stdio on /dev/null first (Android 4.4's ProcessBuilder can't redirect): it outlives this process
                String sh = "exec </dev/null >/dev/null 2>&1; " + one + " > '" + ans + ".part' 2>&1; mv '" + ans + ".part' '" + ans + "'; '"
                        + cmd.get(0) + "' engine report-options '" + name + "'";
                Process pr = new ProcessBuilder(e.host ? "sh" : "/system/bin/sh", "-c", sh).start();
                long until = System.currentTimeMillis() + Long.parseLong(Engine.env("HMGAPI_OPTIONS_WAIT_MS", String.valueOf(OPTIONS_WAIT_MS)));
                while (!ans.isFile() && System.currentTimeMillis() < until) Thread.sleep(200);
                if (ans.isFile()) {
                    String text = Engine.read(ans);
                    ans.delete();   // taken here: report-options finds nothing to do
                    parse(text, out);
                    if (out.isEmpty()) out.put("error", scrub((run.text + " " + text).trim()));
                } else {
                    out.put("status", WAITING);
                }
                pr.getOutputStream().close();
                pr.getInputStream().close();
                pr.getErrorStream().close();
            } else if (out.isEmpty() && !run.text.trim().isEmpty()) {
                out.put("error", scrub(run.text.trim()));
            }
        } catch (Exception x) {
            out.put("error", scrub(String.valueOf(x)));
        }
        return out;
    }

    /**
     * engine report-options <report name>: the options read's answer (state/report-options) into
     * that Car Report, here and on the USB sticks that have it, if it still says WAITING. Nothing
     * to do when the report took the answer itself. The report may not be written yet (it waits
     * OPTIONS_WAIT_MS): tried again for a while.
     */
    @SuppressWarnings("unchecked")
    static int fillOptions(Engine e, String name) throws Exception {
        if (!name.matches("car-report-[A-Za-z0-9.-]+")) {
            e.out.add("report-options: not a report name: " + name);
            return 2;
        }
        File ans = new File(new File(e.stateDir, "report-options"), name + ".txt");
        File json = new File(new File(e.data, "public/reports"), name + ".json");
        for (int i = 0; i < 60 && ans.isFile() && !json.isFile(); i++) Thread.sleep(1000);
        if (!ans.isFile()) {
            e.out.add("report-options: " + name + ": nothing to do");
            return 0;
        }
        String text = Engine.read(ans);
        ans.delete();
        if (!json.isFile()) {
            e.out.add("report-options: " + name + ": no such report");
            return 1;
        }
        Map<String, Object> r = Json.object(Engine.read(json));
        Object o = r.get("options");
        if (!(o instanceof Map) || !WAITING.equals(((Map<String, Object>) o).get("status"))) {
            e.out.add("report-options: " + name + ": has its options already");
            return 0;
        }
        Map<String, Object> out = new java.util.TreeMap<String, Object>();
        parse(text, out);
        if (out.isEmpty()) out.put("error", scrub(text.trim()));
        r.put("options", out);
        String js = Json.write(r), md = markdown(r, name);
        List<File> dirs = new ArrayList<File>();
        dirs.add(json.getParentFile());
        for (String u : USB) dirs.add(new File(e.root + u, "HMG-API reports"));
        for (File d : dirs) {
            if (!new File(d, name + ".json").isFile()) continue;
            Engine.write(new File(d, name + ".json"), js);
            Engine.write(new File(d, name + ".md"), md);
            new File(d, name + ".json").setReadable(true, false);
            new File(d, name + ".md").setReadable(true, false);
        }
        e.out.add("report-options: " + name + ": " + (out.containsKey("error") ? "no answer: " + out.get("error") : out.size() + " option(s)"));
        return 0;
    }

    static void parse(String text, Map<String, Object> out) {
        for (String l : text.split("\n")) {
            String[] w = l.trim().split(" ", 2);
            if (w.length == 2 && Vehicle.READINGS.containsKey(w[0])) out.put(w[0], w[1]);
        }
    }

    static String safe(String s) {
        return s == null ? "unknown" : s.replaceAll("[^A-Za-z0-9.]", "").toLowerCase();
    }

    /** Car Reports kept in public/reports; a new one deletes the oldest past this (/data is small on these units) */
    static final int KEEP_REPORTS = 5;

    /**
     * Keeps the newest `keep` reports in dir whose names start with prefix (a report: its files with
     * one name, .json and .md or .txt), newest by their files' times; deletes the others. Returns how
     * many it deleted.
     */
    static int prune(File dir, String prefix, int keep) {
        File[] fs = dir.listFiles();
        if (fs == null) return 0;
        final Map<String, Long> newest = new TreeMap<String, Long>();
        for (File f : fs) {
            String n = f.getName();
            if (!f.isFile() || !n.startsWith(prefix)) continue;
            String base = base(n);
            Long t = newest.get(base);
            if (t == null || f.lastModified() > t) newest.put(base, f.lastModified());
        }
        List<String> bases = new ArrayList<String>(newest.keySet());
        java.util.Collections.sort(bases, new java.util.Comparator<String>() {
            public int compare(String a, String b) {
                int c = Long.compare(newest.get(b), newest.get(a));
                return c != 0 ? c : b.compareTo(a);   // the same second: the later stamp in the name
            }
        });
        java.util.Set<String> old = new java.util.HashSet<String>(bases.subList(Math.min(keep, bases.size()), bases.size()));
        for (File f : fs) if (f.isFile() && f.getName().startsWith(prefix) && old.contains(base(f.getName()))) f.delete();
        return old.size();
    }

    /** a report file's name without its extension (names can have dots: the firmware, the region) */
    private static String base(String n) {
        int dot = n.lastIndexOf('.');
        return dot > 0 ? n.substring(0, dot) : n;
    }

    /** the installed build (installed.txt "build": commit and date, + if built with changes), or null */
    static String installedBuild(Engine e) {
        try {
            for (String l : Engine.read(new File(e.data, "installed.txt")).split("\n")) {
                // build.sh's stamp: a commit, + if built with changes, a date. Our own text, not
                // scrubbed (its date looks like a phone number), but nothing else kept
                if (l.startsWith("build ") && l.length() > 6) {
                    String b = l.substring(6).trim().replaceAll("[^0-9A-Za-z +.-]", "");
                    return b.isEmpty() ? null : b.length() > 40 ? b.substring(0, 40) : b;
                }
            }
        } catch (Exception ignored) {
            // not installed by the installer (dev setup)
        }
        return null;
    }

    /**
     * The safety functions no mod touches (Protected) and what the runtime did about them,
     * from the log keeper's lines: the protected processes that started (no mod loaded
     * there), mods' hooks refused, and mods' direct hooks outside their declared points.
     * Each distinct line once (the time and process id left out), scrubbed.
     */
    static final int LOG_TAIL_BYTES = 512 * 1024;

    interface LineConsumer {
        void accept(String line);
    }

    /** Stream at most the last maxBytes of a log file line-by-line without reading the whole file into heap. */
    static void scanLogTail(File f, int maxBytes, LineConsumer consumer) {
        if (f == null || !f.isFile()) return;
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(f, "r");
            long len = raf.length();
            long seek = len > maxBytes ? (len - maxBytes) : 0L;
            if (seek > 0L) raf.seek(seek);
            BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(raf.getFD()), "UTF-8"), 8192);
            if (seek > 0L) br.readLine();   // drop partial line at seek boundary
            for (String l; (l = br.readLine()) != null; ) {
                consumer.accept(l);
            }
        } catch (Exception ignored) {
            // unreadable: left out
        } finally {
            if (raf != null) {
                try { raf.close(); } catch (Exception ignored) {}
            }
        }
    }

    static Map<String, Object> protection(Engine e) {
        final java.util.Set<String> seen = new java.util.TreeSet<String>(), refused = new java.util.LinkedHashSet<String>(),
                undeclared = new java.util.LinkedHashSet<String>();
        for (String name : new String[] { "log.log.1", "log.log" }) {
            scanLogTail(new File(e.data, "logs/hmgapi/" + name), LOG_TAIL_BYTES, new LineConsumer() {
                public void accept(String l) {
                    if (!l.contains("/HMG-API")) return;
                    int at = l.indexOf("): ");
                    String msg = scrub(at < 0 ? l : l.substring(at + 3)).trim();
                    if (msg.startsWith(Protected.UNDECLARED)) undeclared.add(msg.substring(Protected.UNDECLARED.length()));
                    else if (msg.startsWith(Protected.MARK + "refused ")) refused.add(msg.substring(Protected.MARK.length()));
                    else if (msg.startsWith(Protected.MARK) && msg.contains(" runs ")) {
                        seen.add(msg.substring(Protected.MARK.length(), msg.indexOf(" runs ")));
                    }
                }
            });
        }
        Map<String, Object> p = new LinkedHashMap<String, Object>();
        p.put("rules", new ArrayList<Object>(Protected.describe()));
        p.put("processes_seen", new ArrayList<Object>(seen));
        p.put("refused", new ArrayList<Object>(refused));
        p.put("undeclared_hooks", new ArrayList<Object>(undeclared));
        return p;
    }

    static void pushBounded(List<String> ring, String line, int max) {
        if (ring.size() >= max) ring.remove(0);
        ring.add(line);
    }

    /** HMG-API's recent warnings and errors: hmgapid's log and the log keeper's (scrubbed, last 60) */
    static List<Object> errors(Engine e) {
        final List<String> lines = new ArrayList<String>(64);
        for (String name : new String[] { "hmgapid.log.1", "hmgapid.log" }) {
            scanLogTail(new File(e.data, name), LOG_TAIL_BYTES, new LineConsumer() {
                public void accept(String l) {
                    String x = l.toLowerCase();
                    if (x.contains("error") || x.contains("fail") || x.contains("refused") || x.contains("exception")) {
                        pushBounded(lines, l, 60);
                    }
                }
            });
        }
        // HMG-API's own log (the log keeper: every process's HMG-API lines), warnings and errors
        for (String name : new String[] { "log.log.1", "log.log" }) {
            scanLogTail(new File(e.data, "logs/hmgapi/" + name), LOG_TAIL_BYTES, new LineConsumer() {
                public void accept(String l) {
                    if (l.contains(" W/HMG-API") || l.contains(" E/HMG-API")) {
                        pushBounded(lines, l, 60);
                    }
                }
            });
        }
        List<Object> out = new ArrayList<Object>();
        for (int i = 0; i < lines.size(); i++) out.add(scrub(lines.get(i)));
        // the engine's last error, where it happened (Engine.failedAt): first 30 lines
        try {
            if (e.errorFile.isFile()) {
                BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(e.errorFile), "UTF-8"));
                try {
                    String l;
                    for (int i = 0; i < 30 && (l = br.readLine()) != null; i++) out.add(scrub(l));
                } finally {
                    br.close();
                }
            }
        } catch (Exception ignored) {
            // unreadable: left out
        }
        return out;
    }

    static final Pattern[] SECRETS = {
        Pattern.compile("(?i)\\b([0-9a-f]{2}[:-]){5}[0-9a-f]{2}\\b"),           // MAC / Bluetooth address
        Pattern.compile("\\b[A-HJ-NPR-Z0-9]{17}\\b"),                             // VIN
        Pattern.compile("\\b\\d{14,20}\\b"),                                      // IMEI, ICCID, serials
        Pattern.compile("\\+?\\d[\\d ()-]{8,}\\d"),                               // phone numbers
        Pattern.compile("[\\w.+-]+@[\\w-]+\\.[\\w.]+"),                           // email
    };

    /** A log line with anything that could identify the car or a person taken out. */
    /** what to call the car: its name, or its model code when HMG-API has no name for it yet (never "null") */
    static String carName(Map<String, Object> unit) {
        Object n = unit.get("name") != null ? unit.get("name") : unit.get("model");
        return n == null ? "unknown model" : String.valueOf(n);
    }

    static String scrub(String s) {
        for (Pattern p : SECRETS) s = p.matcher(s).replaceAll("[removed]");
        return s;
    }

    @SuppressWarnings("unchecked")
    static String markdown(Map<String, Object> r, String name) {
        Map<String, Object> unit = (Map<String, Object>) r.get("unit"), map = (Map<String, Object>) r.get("map"),
                pj = (Map<String, Object>) r.get("map_car");
        StringBuilder s = new StringBuilder();
        s.append("# Car Report: ").append(carName(unit)).append(' ').append(unit.get("region")).append(' ').append(unit.get("firmware")).append("\n\n");
        s.append("- File: `").append(name).append(".json` (attach it to the issue)\n");
        s.append("- HMG-API ").append(r.get("hmgapi")).append(r.get("build") != null ? " (build " + r.get("build") + ")" : "").append(", product `").append(unit.get("product")).append("`, platform ")
                .append(unit.get("platform")).append(", Android ").append(unit.get("android")).append(", Wi-Fi chip: ")
                .append(Boolean.TRUE.equals(unit.get("wifi_chip")) ? "yes" : "no").append("\n");
        @SuppressWarnings("unchecked")
        Map<String, Object> ble = (Map<String, Object>) r.get("ble");
        if (ble != null) {
            s.append("- Bluetooth LE (testing): ").append(bleSummaryLine(ble)).append("\n");
        }
        s.append("- ").append(map.get("summary")).append("\n");
        Map<String, Object> nf = (Map<String, Object>) pj.get("not_found");
        s.append("- Mapped from this car's files: ").append(mapCarError(pj) != null ? mapCarError(pj)
                : pj.get("found") + " points found, " + (nf == null ? 0 : nf.size()) + " not found").append("\n");
        String dis = disagreement(pj);
        if (dis != null) s.append("- **Check the map:** ").append(dis).append("\n");
        s.append("\n");
        Map<String, Object> fh = (Map<String, Object>) pj.get("found_here_missing_in_map");
        List<Object> df = (List<Object>) pj.get("differs_from_map");
        if (dis != null) {
            s.append("## This unit's mapper and HMG-API's map disagree\n\n");
            if (fh != null) for (Map.Entry<String, Object> x : fh.entrySet()) {
                s.append("- `").append(x.getKey()).append("`: found here; the map says missing (").append(x.getValue()).append(")\n");
            }
            if (df != null) for (Object x : df) s.append("- `").append(x).append("`: found here under another name than the map's\n");
            s.append("\n");
        }
        if (nf != null && !nf.isEmpty()) {
            s.append("## Hook points not found\n\n");
            for (Map.Entry<String, Object> x : nf.entrySet()) s.append("- `").append(x.getKey()).append("`: ").append(x.getValue()).append("\n");
            s.append("\n");
        }
        Object opts = r.get("options");
        if (opts instanceof Map && WAITING.equals(((Map<String, Object>) opts).get("status"))) {
            s.append("## What this car was built with\n\n");
            s.append("The head unit hasn't answered yet: ").append(WAITING).append(".\n\n");
        } else if (opts instanceof Map && !((Map<String, Object>) opts).isEmpty()) {
            s.append("## What this car was built with\n\n");
            s.append("Its trim and options as the head unit knows them (raw: Car Reports from other trims tell what they mean).\n\n");
            for (Map.Entry<String, Object> o : ((Map<String, Object>) opts).entrySet()) s.append("- `").append(o.getKey()).append("`: ").append(o.getValue()).append("\n");
            s.append("\n");
        }
        s.append("## Mods\n\n");
        for (Object o : (List<Object>) r.get("mods")) {
            Map<String, Object> m = (Map<String, Object>) o;
            s.append("- ").append(m.get("id")).append(' ').append(m.get("version")).append(Boolean.TRUE.equals(m.get("on")) ? " (on)" : " (off)");
            if (m.get("why_not") != null) s.append(": not for this car (").append(m.get("why_not")).append(")");
            if (m.get("hooks_not_loaded") != null) s.append(": hooks not loaded (").append(m.get("hooks_not_loaded")).append(")");
            if (m.get("ble_off_warning") != null) s.append(": ").append(m.get("ble_off_warning"));
            if (m.get("hooks_capped") != null) s.append(": some hooks off (").append(((Map<String, Object>) m.get("hooks_capped")).keySet()).append(" allow less than it declared)");
            if (m.get("hooks_idle") != null) s.append(": some hooks never run on this car (").append(((Map<String, Object>) m.get("hooks_idle")).keySet()).append(": their app isn't installed here)");
            s.append("\n");
        }
        Map<String, Object> pr = (Map<String, Object>) r.get("protection");
        if (pr != null) {
            List<Object> seen = (List<Object>) pr.get("processes_seen"), ref = (List<Object>) pr.get("refused"),
                    und = (List<Object>) pr.get("undeclared_hooks");
            s.append("\n## Safety functions (no mod, built in)\n\n");
            s.append("- Protected processes that started here, with no mod loaded: ")
                    .append(seen.isEmpty() ? "none seen in the kept log" : join(seen)).append("\n");
            s.append("- Mods' hooks refused: ").append(ref.size()).append("\n");
            for (Object x : ref) s.append("  - ").append(x).append("\n");
            s.append("- Direct hooks outside a mod's declared points: ").append(und.size()).append("\n");
            for (Object x : und) s.append("  - ").append(x).append("\n");
        }
        Map<String, Object> net = (Map<String, Object>) r.get("network");
        if (net != null && net.get("summary") != null) {
            s.append("\n## Network\n\n- ").append(net.get("summary")).append("\n");
            List<Object> drops = (List<Object>) net.get("drops");
            if (drops != null && !drops.isEmpty()) {
                s.append("\nLast packets the firewall logged:\n\n```\n");
                for (int i = Math.max(0, drops.size() - 15); i < drops.size(); i++) s.append(drops.get(i)).append("\n");
                s.append("```\n");
            }
        }
        List<Object> errs = (List<Object>) r.get("errors");
        if (!errs.isEmpty()) {
            s.append("\n## Recent HMG-API errors\n\n```\n");
            for (Object l : errs) s.append(l).append("\n");
            s.append("```\n");
        }
        return s.toString();
    }

    static Map<String, Object> collectBle(Engine e, boolean bleOn, List<String> bleModsWaiting) {
        Map<String, Object> b = new LinkedHashMap<String, Object>();
        b.put("on", Boolean.valueOf(bleOn));
        String ctrl = null;
        if (bleOn && !e.host) {
            ctrl = queryLiveBleController();
        }
        if (ctrl == null && bleOn) {
            ctrl = lastLoggedBleController(e);
        }
        b.put("controller", ctrl);
        if (!bleOn && !bleModsWaiting.isEmpty()) {
            b.put("warning", "BLE is off (owner setting: turn on Bluetooth LE (testing) in HMG-API settings); waiting: "
                    + ModRuntime.join(bleModsWaiting));
        }
        return b;
    }

    static String bleSummaryLine(Map<String, Object> ble) {
        if (ble == null) return "off";
        boolean on = Boolean.TRUE.equals(ble.get("on"));
        Object ctrl = ble.get("controller");
        Object warn = ble.get("warning");
        if (on) {
            return "on (" + (ctrl != null ? "controller: " + ctrl : "controller: none answered") + ")";
        }
        return warn != null ? "off — " + warn : "off";
    }

    /** Queries @hmgapi-ble CONTROLLER over Android's LocalSocket when BLE is on (never called when off). */
    static String queryLiveBleController() {
        Object sock = null;
        try {
            Class<?> sockCls = Class.forName("android.net.LocalSocket");
            Class<?> addrCls = Class.forName("android.net.LocalSocketAddress");
            Class<?> nsCls = Class.forName("android.net.LocalSocketAddress$Namespace");
            Object abstractNs = Enum.valueOf((Class<Enum>) nsCls.asSubclass(Enum.class), "ABSTRACT");
            Object addr = addrCls.getConstructor(String.class, nsCls).newInstance("hmgapi-ble", abstractNs);
            sock = sockCls.getConstructor().newInstance();
            sockCls.getMethod("connect", addrCls).invoke(sock, addr);
            sockCls.getMethod("setSoTimeout", int.class).invoke(sock, Integer.valueOf(3000));
            java.io.OutputStream out = (java.io.OutputStream) sockCls.getMethod("getOutputStream").invoke(sock);
            out.write("CONTROLLER\n".getBytes("UTF-8"));
            out.flush();
            java.io.InputStream in = (java.io.InputStream) sockCls.getMethod("getInputStream").invoke(sock);
            java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(in, "UTF-8"), 256);
            String rsp = br.readLine();
            if (rsp == null) return null;
            String t = rsp.trim();
            if (t.isEmpty() || "unknown".equalsIgnoreCase(t) || t.startsWith("ERR ")) return null;
            return scrub(t);
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (sock != null) {
                try { sock.getClass().getMethod("close").invoke(sock); } catch (Throwable ignored) {}
            }
        }
    }

    /** Fallback to the last "ble: controller: ..." line recorded by LogKeeper in logs/hmgapi/log.log. */
    static String lastLoggedBleController(Engine e) {
        final String[] found = new String[1];
        for (String name : new String[] { "log.log.1", "log.log" }) {
            scanLogTail(new File(e.data, "logs/hmgapi/" + name), LOG_TAIL_BYTES, new LineConsumer() {
                public void accept(String l) {
                    int idx = l.indexOf("ble: controller: ");
                    if (idx >= 0) {
                        String cand = l.substring(idx + "ble: controller: ".length()).trim();
                        if (!cand.isEmpty()) found[0] = scrub(cand);
                    }
                }
            });
        }
        return found[0];
    }

    /** the points the map's car.json lists as missing (said) that this unit found and the map still lacks, with the map's why */
    static Map<String, Object> foundHereMissingInMap(Map<String, Object> said, Map<String, ?> foundHere, Map<String, ?> inMap) {
        Map<String, Object> out = new TreeMap<String, Object>();
        if (said == null) return out;
        for (Map.Entry<String, Object> ms : said.entrySet()) {
            if (foundHere.containsKey(ms.getKey()) && !inMap.containsKey(ms.getKey())) out.put(ms.getKey(), ms.getValue());
        }
        return out;
    }

    /**
     * One line when this unit's own mapper and HMG-API's map disagree (map_car
     * found_here_missing_in_map, differs_from_map), else null: a sign the map is wrong.
     */
    @SuppressWarnings("unchecked")
    static String disagreement(Map<String, Object> pj) {
        Map<String, Object> fh = (Map<String, Object>) pj.get("found_here_missing_in_map");
        List<Object> df = (List<Object>) pj.get("differs_from_map");
        int a = fh == null ? 0 : fh.size(), b = df == null ? 0 : df.size();
        if (a + b == 0) return null;
        StringBuilder s = new StringBuilder("this unit's mapper and HMG-API's map disagree on " + (a + b) + " point(s)");
        if (a > 0) s.append(", ").append(a).append(" found here that the map lists as missing");
        if (b > 0) s.append(", ").append(b).append(" found here under other names");
        return s.toString();
    }

    /**
     * Why map-car couldn't run, in a line (short: it goes in the issue link too), or null if it ran.
     * Without this the summaries said "null points found" (#470).
     */
    static String mapCarError(Map<String, Object> pj) {
        Object err = pj.get("error");
        if (err == null) return null;
        // without the exception's class name ("java.lang.IllegalArgumentException: "), which takes room and says nothing
        String m = String.valueOf(err).replaceFirst("^[\\w.$]+(Exception|Error): ", "");
        return "didn't run, " + (m.length() > 160 ? m.substring(0, 157) + "..." : m);
    }

    /** A link that opens a new GitHub issue with the summary filled in (short: it goes in a QR code). */
    @SuppressWarnings("unchecked")
    static String issueUrl(Map<String, Object> r, String name) throws Exception {
        Map<String, Object> unit = (Map<String, Object>) r.get("unit"), map = (Map<String, Object>) r.get("map"),
                pj = (Map<String, Object>) r.get("map_car"), ble = (Map<String, Object>) r.get("ble");
        Map<String, Object> nf = (Map<String, Object>) pj.get("not_found");
        String title = "Car Report: " + carName(unit) + " " + unit.get("region") + " " + unit.get("firmware");
        String body = "Product: " + unit.get("product") + "\nHMG-API: " + r.get("hmgapi")
                + (r.get("build") != null ? "\nBuild: " + r.get("build") : "") + "\nMap: " + map.get("status")
                + (Boolean.TRUE.equals(map.get("hooks_on")) ? " (hooks on)" : " (hooks off)")
                + "\nFound on this car: " + (mapCarError(pj) != null ? mapCarError(pj)
                        : pj.get("found") + " points, " + (nf == null ? 0 : nf.size()) + " not found")
                + (ble != null && (Boolean.TRUE.equals(ble.get("on")) || ble.get("warning") != null)
                        ? "\nBLE: " + bleSummaryLine(ble) : "")
                + (r.get("network") instanceof Map && ((Map<String, Object>) r.get("network")).get("summary") != null
                        ? "\nNetwork: " + ((Map<String, Object>) r.get("network")).get("summary") : "")
                + "\n\nPlease attach " + name + ".json (USB stick: HMG-API reports; adb: adb pull /data/hmgapi/public/reports/).";
        // the "Car or firmware support" issue form (.github/ISSUE_TEMPLATE/2-car.yml), its summary field filled in
        return "https://github.com/" + REPO + "/issues/new?template=2-car.yml&title=" + URLEncoder.encode(title, "UTF-8")
                + "&summary=" + URLEncoder.encode(body, "UTF-8");
    }
}
