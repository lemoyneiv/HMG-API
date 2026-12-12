package hmgapi.engine;

import java.io.File;
import java.security.MessageDigest;
import java.util.List;

/**
 * An app's name set, exactly as tools/nameset.py computes it (maps/names/README.md): a hash
 * of the name tables (fields, methods, classes, strings) of every stock file the app's points
 * come from. Odex optimisation leaves those tables alone, so a car whose app has a name set
 * HMG-API has mapped has that build's names for it, guaranteed (MapProbe).
 *
 * Reads the tables from the bytes, keeping offsets only (a unit's heap is 128 MB): the same
 * bytes as the Python, so the same hash.
 */
final class NameSet {
    private NameSet() {}

    /** "<12 hex>" for these /system/... files, each found by local (MapProbe.local) */
    static String of(List<Object> files, MapProbe p) throws Exception {
        MessageDigest h = MessageDigest.getInstance("SHA-256");
        for (Object o : files) {
            String path = String.valueOf(o);
            h.update((path + "=" + fileHash(p.local(path)) + "\n").getBytes("UTF-8"));
        }
        return hex(h.digest()).substring(0, 12);
    }

    /** one file's name hash: an .odex (dey), a .dex, or a jar/apk's classes.dex; "absent" or "nodex" */
    static String fileHash(File f) throws Exception {
        if (!f.isFile()) return "absent";
        byte[] b;
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        try {
            b = Dex.readAll(in, f.length());
        } finally {
            in.close();
        }
        if (b.length >= 2 && b[0] == 'P' && b[1] == 'K') {
            java.util.zip.ZipFile z = new java.util.zip.ZipFile(f);
            try {
                java.util.zip.ZipEntry e = z.getEntry("classes.dex");
                if (e == null) return "nodex";
                java.io.InputStream zi = z.getInputStream(e);
                try {
                    b = Dex.readAll(zi);
                } finally {
                    zi.close();
                }
            } finally {
                z.close();
            }
        }
        int base;
        if (b.length >= 16 && b[0] == 'd' && b[1] == 'e' && b[2] == 'y' && b[3] == '\n') base = u32(b, 8);
        else if (b.length >= 4 && b[0] == 'd' && b[1] == 'e' && b[2] == 'x' && b[3] == '\n') base = 0;
        else return "nodex";
        return dexNames(b, base);
    }

    static int u32(byte[] b, int o) {
        return (b[o] & 0xff) | (b[o + 1] & 0xff) << 8 | (b[o + 2] & 0xff) << 16 | (b[o + 3] & 0xff) << 24;
    }

    static int u16(byte[] b, int o) {
        return (b[o] & 0xff) | (b[o + 1] & 0xff) << 8;
    }

    /** SHA-256 hex of a dex's name tables (the dex starts at base), as nameset.py's dex_names */
    static String dexNames(byte[] b, int base) throws Exception {
        int sn = u32(b, base + 56), so = u32(b, base + 60);
        int tn = u32(b, base + 64), to = u32(b, base + 68);
        int pn = u32(b, base + 72), po = u32(b, base + 76);
        int fn = u32(b, base + 80), fo = u32(b, base + 84);
        int mn = u32(b, base + 88), mo = u32(b, base + 92);
        int cn = u32(b, base + 96), co = u32(b, base + 100);
        // each string: where its bytes start and end (offsets inside the dex are from its start)
        int[] ss = new int[sn], se = new int[sn];
        for (int i = 0; i < sn; i++) {
            int p = base + u32(b, base + so + 4 * i);
            while ((b[p] & 0x80) != 0) p++;   // the length (uleb128), skipped as the Python does
            p++;
            int e = p;
            while (b[e] != 0) e++;
            ss[i] = p;
            se[i] = e;
        }
        int[] types = new int[tn];
        for (int i = 0; i < tn; i++) types[i] = u32(b, base + to + 4 * i);
        MessageDigest h = MessageDigest.getInstance("SHA-256");
        byte[] nl = {'\n'};
        for (int i = 0; i < fn; i++) {
            int x = base + fo + 8 * i;
            h.update((byte) 'F');
            str(h, b, ss, se, types[u16(b, x)]);
            h.update((byte) '.');
            str(h, b, ss, se, u32(b, x + 4));
            h.update((byte) ':');
            str(h, b, ss, se, types[u16(b, x + 2)]);
            h.update(nl);
        }
        for (int i = 0; i < mn; i++) {
            int x = base + mo + 8 * i;
            h.update((byte) 'M');
            str(h, b, ss, se, types[u16(b, x)]);
            h.update((byte) '.');
            str(h, b, ss, se, u32(b, x + 4));
            int pr = base + po + 12 * u16(b, x + 2);
            str(h, b, ss, se, types[u32(b, pr + 4)]);
            h.update((byte) '(');
            int pl = u32(b, pr + 8);
            if (pl != 0) {
                int n = u32(b, base + pl);
                for (int k = 0; k < n; k++) {
                    if (k > 0) h.update((byte) ',');
                    str(h, b, ss, se, types[u16(b, base + pl + 4 + 2 * k)]);
                }
            }
            h.update((byte) ')');
            h.update(nl);
        }
        for (int i = 0; i < cn; i++) {
            int x = base + co + 32 * i;
            h.update((byte) 'C');
            str(h, b, ss, se, types[u32(b, x)]);
            h.update((":" + (u32(b, x + 4) & 0xffffffffL) + ":").getBytes("UTF-8"));
            int sup = u32(b, x + 8);
            if (sup == -1) h.update((byte) '-');
            else str(h, b, ss, se, types[sup]);
            h.update(nl);
        }
        for (int i = 0; i < sn; i++) {
            h.update((byte) 'S');
            h.update(b, ss[i], se[i] - ss[i]);
            h.update(nl);
        }
        return hex(h.digest());
    }

    static void str(MessageDigest h, byte[] b, int[] ss, int[] se, int i) {
        h.update(b, ss[i], se[i] - ss[i]);
    }

    static String hex(byte[] d) {
        StringBuilder s = new StringBuilder();
        for (byte x : d) s.append(String.format("%02x", x & 0xff));
        return s.toString();
    }
}
