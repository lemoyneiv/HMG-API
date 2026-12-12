package hmgapi.engine;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * engine nemesis-sync: on a unit that has NEMESIS and an older HMG-API's listings in it
 * (HMG-API 2.0 never lists itself or its mods in NEMESIS, and never installs through it),
 * keeps those listings from doing harm until the owner moves off NEMESIS:
 *
 *   every "hmgapi" / "hmgapi.<id>" listing    its hooks become HMG-API's current ones
 *   "hmgapi.<id>" listed, the mod not installed   unlist it
 *
 * NEMESIS runs the hook copies a package got when it was listed; the current ones only drop
 * the listing in a wipe or a sync (HMGAPI_NEMESIS_SYNC=1, set here), and uninstall HMG-API or
 * remove the mod when the owner uninstalls the listing in NEMESIS Manager (keep NEMESIS,
 * remove HMG-API). Run after `engine install` and `engine remove` (not with --from-nemesis:
 * NEMESIS's own uninstall of a listing runs that), by install.sh, at boot and by hand.
 * uninstall.sh unlists everything itself. It never fails an install or a remove: what it
 * can't do it says, and the next sync tries again. The hooks come from /data/hmgapi/nemesis
 * (install.sh, from the payload). ROOT (HMGAPI_ROOT) prefixes every path, for tests.
 */
final class NemesisSync {
    static int run(Engine e) {
        java.io.RandomAccessFile lf = null;
        try {
            // one at a time (the boot hook runs from two boot scripts; NEMESIS itself has no lock)
            e.stateDir.mkdirs();
            lf = new java.io.RandomAccessFile(new File(e.stateDir, "nemesis-sync.lock"), "rw");
            java.nio.channels.FileLock lock = lf.getChannel().tryLock();
            if (lock == null) {
                e.out.add("NEMESIS sync: another one is running");
                return 0;
            }
            return sync(e);
        } catch (Exception x) {
            e.out.add("NEMESIS sync: " + x + " (the next sync tries again)");
            return 1;
        } finally {
            try {
                if (lf != null) lf.close();
            } catch (IOException x) {
                // released with the process anyway
            }
        }
    }

    static int sync(Engine e) throws Exception {
        File nemesis = new File(e.root + "/system/xbin/nemesis");
        if (!nemesis.isFile()) return 0;   // no NEMESIS: nothing listed
        File tpl = new File(e.data, "nemesis");
        if (!new File(tpl, "scripts/preuninstall.sh").isFile() || !new File(tpl, "mod/scripts/preuninstall.sh").isFile()) {
            e.out.add("NEMESIS sync: no NEMESIS scripts in " + tpl + " (install HMG-API again)");
            return 1;
        }
        Map<String, String> listed = listed(e);
        // every listing's hooks are HMG-API's current ones: NEMESIS runs the copies a package got when
        // it was listed, and an older one doesn't know a wipe (Wipe NEMESIS would uninstall HMG-API
        // and remove every mod)
        for (String pkg : listed.keySet()) {
            if (pkg.equals("hmgapi")) refresh(e, pkg, new File(tpl, "scripts"));
            else if (pkg.startsWith("hmgapi.")) refresh(e, pkg, new File(tpl, "mod/scripts"));
        }
        // listed in NEMESIS, gone from HMG-API. A mod's package can depend on another's (its
        // "requires"), and NEMESIS won't unlist that one while it's listed (exit 4): go round
        // until a round unlists nothing.
        List<String> gone = new ArrayList<String>();
        for (String pkg : listed.keySet()) {
            if (pkg.startsWith("hmgapi.") && !new File(e.data, "mods/" + pkg.substring(7) + "/mod.json").isFile()) gone.add(pkg);
        }
        Map<String, String> why = new LinkedHashMap<String, String>();
        for (boolean more = true; more && !gone.isEmpty(); ) {
            more = false;
            why.clear();
            for (java.util.Iterator<String> it = gone.iterator(); it.hasNext(); ) {
                String pkg = it.next();
                Engine.Run r = nemesis(nemesis, "uninstall", pkg);
                if (r.code == 0) {
                    e.out.add("NEMESIS sync: " + pkg + " isn't installed in HMG-API any more: unlisted it from NEMESIS");
                    it.remove();
                    more = true;
                } else why.put(pkg, last(r.text));
            }
        }
        for (Map.Entry<String, String> w : why.entrySet()) e.out.add("NEMESIS sync: couldn't unlist " + w.getKey() + " from NEMESIS: " + w.getValue());
        return why.isEmpty() ? 0 : 1;
    }


    /** id to package-version of every package NEMESIS has installed (/data/nemesis/apps/<id>/NEMESIS.data) */
    static Map<String, String> listed(Engine e) throws IOException {
        Map<String, String> out = new TreeMap<String, String>();
        File[] apps = new File(e.root + "/data/nemesis/apps").listFiles();
        if (apps == null) return out;
        for (File a : apps) {
            File d = new File(a, "NEMESIS.data");
            if (!d.isFile()) continue;
            Map<String, String> ini = ini(read(d));
            String id = ini.get("id");
            if (id != null && id.equals(a.getName())) out.put(id, ini.containsKey("package-version") ? ini.get("package-version") : "");
        }
        return out;
    }

    /**
     * HMG-API's current NEMESIS scripts over an installed package's own copies, before NEMESIS
     * runs them for an update or an uninstall: an older package's scripts don't know
     * HMGAPI_NEMESIS_SYNC, and would uninstall instead of only unlisting.
     */
    static void refresh(Engine e, String pkg, File scripts) throws IOException {
        File dst = new File(e.root + "/data/nemesis/apps/" + pkg + "/scripts");
        File[] fs = scripts.listFiles();
        if (!dst.isDirectory() || fs == null) return;
        for (File f : fs) {
            if (!f.isFile()) continue;
            FileOutputStream o = new FileOutputStream(new File(dst, f.getName()));
            try {
                o.write(bytes(f));
            } finally {
                o.close();
            }
        }
    }


    static Engine.Run nemesis(File nemesis, String... args) throws IOException, InterruptedException {
        List<String> cmd = new ArrayList<String>();
        cmd.add(nemesis.getPath());
        for (String a : args) cmd.add(a);
        ProcessBuilder pb = Engine.child(new ProcessBuilder(cmd));
        pb.environment().put("HMGAPI_NEMESIS_SYNC", "1");   // HMG-API's NEMESIS scripts: list or unlist only
        pb.redirectErrorStream(true);
        Process p = pb.start();
        Engine.Run r = new Engine.Run();
        r.text = new String(Engine.readAll(p.getInputStream()), "UTF-8");
        r.code = p.waitFor();
        return r;
    }






    static Map<String, String> ini(String text) {
        Map<String, String> out = new LinkedHashMap<String, String>();
        boolean in = false;
        for (String l : text.split("\n")) {
            l = l.trim();
            if (l.startsWith("[")) {
                in = l.equals("[nemesis]");
                continue;
            }
            int eq = l.indexOf('=');
            if (!in || eq <= 0) continue;
            String v = l.substring(eq + 1).trim();
            if (v.length() >= 2 && v.startsWith("\"") && v.endsWith("\"")) v = v.substring(1, v.length() - 1);
            out.put(l.substring(0, eq).trim(), v);
        }
        return out;
    }


    static String last(String text) {
        String[] l = text.trim().split("\n");
        return l.length == 0 || l[l.length - 1].isEmpty() ? "no output" : l[l.length - 1].trim();
    }


    static byte[] bytes(File f) throws IOException {
        InputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) o.write(b, 0, n);
            return o.toByteArray();
        } finally {
            in.close();
        }
    }

    static String read(File f) throws IOException {
        return new String(bytes(f), "UTF-8");
    }
}
