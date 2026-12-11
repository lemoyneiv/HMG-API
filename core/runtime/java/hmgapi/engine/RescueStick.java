package hmgapi.engine;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * engine rescue-stick: makes a USB recovery stick. Copies this unit's stock app_process to
 * HMGAPI-RESCUE/app_process on every USB stick. If the zygote wrapper's stock copy and its
 * /data backup are both lost, the wrapper takes that file from the stick (core/README.md),
 * so Android starts again with nothing else on the unit. Only a file whose md5 is in the
 * installed stock.txt is copied (the wrapper has the same list built in and checks it too).
 * The USB stick installer leaves the same file on its own stick (install/usb/troubleShooter).
 */
final class RescueStick {
    private RescueStick() {}

    static final String FOLDER = "HMGAPI-RESCUE";
    static final String[] SOURCES = { "/system/bin/app_process.hmgapi-stock", "/data/hmgapi/stock/system/bin/app_process" };

    static int run(Engine e) throws IOException {
        Set<String> known = known(new File(e.root + "/data/hmgapi/stock.txt"));
        File src = null;
        String sum = null;
        for (String s : SOURCES) {
            File f = new File(e.root + s);
            String m = Engine.md5(f);
            if (known.contains(m)) { src = f; sum = m; break; }
        }
        if (src == null) {
            e.out.add("rescue-stick: no known stock app_process on this unit (HMG-API's stock copy and its backup are "
                    + "missing or not a checked build), so no stick was made");
            return 1;
        }
        List<String> made = new ArrayList<String>();
        for (File u : sticks(e)) {
            File d = new File(u, FOLDER), dst = new File(d, "app_process");
            File tmp = new File(d, "app_process." + Engine.pid() + ".tmp");
            try {
                if (!d.isDirectory() && !d.mkdirs()) throw new IOException("can't make " + d);
                Engine.copy(src, tmp);
                if (!sum.equals(Engine.md5(tmp))) throw new IOException("the copy on the stick reads back wrong");
                if (!tmp.renameTo(dst)) throw new IOException("rename onto " + dst);
                made.add(dst.getPath());
            } catch (IOException x) {
                tmp.delete();
                e.out.add("rescue-stick: " + u.getPath() + ": " + x.getMessage());
            }
        }
        if (made.isEmpty()) {
            e.out.add("rescue-stick: no USB stick written (plug one in; with ADB over USB on, the port can't take a stick)");
            return 1;
        }
        for (String m : made) e.out.add("rescue-stick: " + (e.host ? m : m.substring(e.root.length())) + " (" + sum + ")");
        return 0;
    }

    /** the md5s in stock.txt ("<md5> <label>" lines, # comments) */
    static Set<String> known(File f) throws IOException {
        Set<String> out = new HashSet<String>();
        if (!f.isFile()) return out;
        for (String l : Engine.read(f).split("\n")) {
            l = l.trim();
            if (l.isEmpty() || l.startsWith("#")) continue;
            out.add(l.split("\\s+")[0]);
        }
        return out;
    }

    /** the mounted sticks: /storage/usbN (each once; HMGAPI_USB_DIRS on a desktop test) */
    static List<File> sticks(Engine e) {
        List<File> out = new ArrayList<File>();
        String test = Engine.env("HMGAPI_USB_DIRS", null);
        for (String d : e.host && test != null ? test.split(":") : Report.USB) {
            File f = new File(e.host ? d : e.root + d);
            if (f.isDirectory() && f.list() != null) out.add(f);
        }
        return out;
    }
}
