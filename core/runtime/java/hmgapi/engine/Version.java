package hmgapi.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Mod and HMG-API versions (semver: major.minor.patch, missing parts are 0) and
 * version ranges for "hmgapi", "requires" and "conflicts" in mod.json. A "-tag"
 * is a pre-release, ordered by semver precedence (docs/releasing.md): below the
 * plain release, compared one dot-separated identifier at a time, numbers as
 * numbers and below words, words by ASCII, fewer identifiers first:
 *   1.1.0-alpha.1 < 1.1.0-beta.1 < 1.1.0-rc.1 < 1.1.0-rc.2 < 1.1.0-rc.10 < 1.1.0
 * A "+build" suffix is ignored. Ranges:
 *
 *   ">=2.0.0"   ">1.2"   "<=3"   "<3"   "=1.4.2"   "1.4.2" (same as =)
 *   "^1.2.3"    same major, at least 1.2.3   (^0.x: same minor)
 *   "~1.2.3"    same minor, at least 1.2.3
 *   ">=2.1 <3"  every part must hold          "" or "*": any version
 *
 * A dependency is "id", "id <range>", or {"id": ..., "version": <range>}. In "requires"
 * the object form may add "optional": true (the mod runs without it; see HookPlan) and
 * "adds": what it brings when it's there, for the owner.
 */
public final class Version implements Comparable<Version> {
    final int[] n = new int[3];
    final String tag;

    public Version(String s) {
        s = s.trim();
        if (s.startsWith("v")) s = s.substring(1);
        int plus = s.indexOf('+');
        if (plus >= 0) s = s.substring(0, plus);
        int dash = s.indexOf('-');
        tag = dash >= 0 ? s.substring(dash + 1) : "";
        String[] p = (dash >= 0 ? s.substring(0, dash) : s).split("\\.");
        for (int i = 0; i < 3 && i < p.length; i++) {
            try {
                n[i] = Integer.parseInt(p[i].trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("not a version: " + s);
            }
        }
    }

    @Override
    public int compareTo(Version o) {
        for (int i = 0; i < 3; i++) if (n[i] != o.n[i]) return n[i] < o.n[i] ? -1 : 1;
        if (tag.equals(o.tag)) return 0;
        if (tag.isEmpty()) return 1;      // 2.0.0 > 2.0.0-beta
        if (o.tag.isEmpty()) return -1;
        return prerelease(tag, o.tag);
    }

    /** semver precedence of two pre-release tags (neither empty) */
    static int prerelease(String a, String b) {
        String[] x = a.split("\\.", -1), y = b.split("\\.", -1);
        for (int i = 0; i < x.length && i < y.length; i++) {
            boolean nx = numeric(x[i]), ny = numeric(y[i]);
            int c;
            if (nx && ny) c = x[i].length() != y[i].length() ? x[i].length() - y[i].length() : x[i].compareTo(y[i]);
            else if (nx || ny) c = nx ? -1 : 1;   // rc.1 < rc.a
            else c = x[i].compareTo(y[i]);
            if (c != 0) return c < 0 ? -1 : 1;
        }
        return x.length == y.length ? 0 : x.length < y.length ? -1 : 1;   // rc < rc.1
    }

    private static boolean numeric(String s) {
        if (s.isEmpty() || s.length() > 1 && s.charAt(0) == '0') return false;   // semver: no leading zeros
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) < '0' || s.charAt(i) > '9') return false;
        return true;
    }

    @Override
    public String toString() {
        return n[0] + "." + n[1] + "." + n[2] + (tag.isEmpty() ? "" : "-" + tag);
    }

    /** Does version v satisfy the range? */
    public static boolean satisfies(String v, String range) {
        if (range == null) return true;
        range = range.trim();
        if (range.isEmpty() || "*".equals(range)) return true;
        Version have = new Version(v);
        for (String part : range.split("\\s+")) {
            if (!one(have, part)) return false;
        }
        return true;
    }

    /** why a range can't be read ("^x.y"), or null when it can */
    public static String rangeError(String range) {
        try {
            // every part read, not only until one fails to match (">=1.0.0 ^x.y" was let through)
            if (range == null) return null;
            Version zero = new Version("0.0.0");
            for (String part : range.trim().split("\\s+")) {
                if (part.isEmpty() || "*".equals(part)) continue;
                one(zero, part);
            }
            return null;
        } catch (IllegalArgumentException x) {
            return "\"" + range + "\" isn't a version range (" + x.getMessage() + ")";
        }
    }

    /**
     * Does HMG-API version core meet a mod's "hmgapi" range? A range of final versions
     * is checked against the release a pre-release leads to (1.1.0-rc.1 meets ">=1.1.0",
     * so mods made for 1.1.0 run on its betas and rcs); a range naming a pre-release
     * (">=1.1.0-rc.1", for a mod's own pre-release) against the full version, so
     * 1.1.0-beta.1 doesn't meet it and 1.1.0-rc.2 and 1.1.0 do.
     */
    public static boolean meetsHmgapi(String core, String range) {
        if (meetsVersion(core, range)) return true;
        String api = modApi(core);
        return api != null && meetsVersion(api, range);
    }

    /** Met only through the mod API a release keeps (modApi), not by its own version: worth a note. */
    public static boolean meetsHmgapiByModApi(String core, String range) {
        return !meetsVersion(core, range) && meetsHmgapi(core, range);
    }

    /**
     * The mod API a release keeps from the one before: 2.x keeps 1.x's (mod.json, hook point ids,
     * ModEntry/ModContext, the client jar). 2.0 is a major release for owners (HMG-API stopped
     * installing through NEMESIS), not for mods, so a mod made for 1.x ("^1.0.0", "<2.0.0",
     * ">=1.1.0 <2.0.0") still installs on 2.x, as if on 1.x's newest. A range that excludes newer
     * 1.x releases too ("~1.1.0", "<1.5.0") doesn't. Null: no such promise (3.x makes none yet).
     */
    static String modApi(String core) {
        return core.startsWith("2.") ? "1.999.999" : null;
    }

    private static boolean meetsVersion(String core, String range) {
        if (range == null || range.indexOf('-') < 0) core = core.replaceFirst("-.*$", "");
        return satisfies(core, range);
    }

    private static boolean one(Version have, String c) {
        String op;
        if (c.startsWith(">=") || c.startsWith("<=")) op = c.substring(0, 2);
        else if (c.startsWith(">") || c.startsWith("<") || c.startsWith("=") || c.startsWith("^") || c.startsWith("~")) op = c.substring(0, 1);
        else op = "=";
        Version want = new Version(c.substring("=".equals(op) && !c.startsWith("=") ? 0 : op.length()));
        int cmp = have.compareTo(want);
        if (">=".equals(op)) return cmp >= 0;
        if ("<=".equals(op)) return cmp <= 0;
        if (">".equals(op)) return cmp > 0;
        if ("<".equals(op)) return cmp < 0;
        if ("=".equals(op)) return cmp == 0;
        if (cmp < 0) return false;
        if ("^".equals(op)) return want.n[0] == 0 ? have.n[0] == 0 && have.n[1] == want.n[1] : have.n[0] == want.n[0];
        return have.n[0] == want.n[0] && have.n[1] == want.n[1];   // ~
    }

    /** A dependency entry: {id, range}. */
    public static final class Dep {
        public final String id, range;
        /** "requires" only: the mod runs without it; adds: what it brings (null: not said) */
        public final boolean optional;
        public final String adds;

        Dep(String id, String range) {
            this(id, range, false, null);
        }

        Dep(String id, String range, boolean optional, String adds) {
            this.id = id;
            this.range = range;
            this.optional = optional;
            this.adds = adds;
        }

        @Override
        public String toString() {
            return range == null || range.isEmpty() ? id : id + " " + range;
        }
    }

    /** "requires" without the optional ones: what a mod can't run without */
    public static List<Dep> needs(Object list) {
        List<Dep> out = new ArrayList<Dep>();
        for (Dep d : deps(list)) if (!d.optional) out.add(d);
        return out;
    }

    @SuppressWarnings("unchecked")
    public static List<Dep> deps(Object list) {
        List<Dep> out = new ArrayList<Dep>();
        if (!(list instanceof List)) return out;
        for (Object o : (List<Object>) list) {
            if (o instanceof Map) {
                Map<String, Object> m = (Map<String, Object>) o;
                out.add(new Dep(String.valueOf(m.get("id")), m.get("version") == null ? null : String.valueOf(m.get("version")),
                        Boolean.TRUE.equals(m.get("optional")), m.get("adds") == null ? null : String.valueOf(m.get("adds"))));
            } else {
                String s = String.valueOf(o).trim();
                int sp = s.indexOf(' ');
                out.add(sp < 0 ? new Dep(s, null) : new Dep(s.substring(0, sp), s.substring(sp + 1).trim()));
            }
        }
        return out;
    }
}
