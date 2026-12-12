package hmgapi.engine;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Hook point ids from before the naming convention (docs/hook-naming.md): each old id and
 * its new one (PointAliases, generated from core/hookpoints-aliases.json). Every place an id
 * comes in (mods' mod.json and calls, maps made on a unit by an older HMG-API, older
 * car.json files) goes through canonical(), so the rest of HMG-API only sees new ids.
 */
public final class PointIds {
    private PointIds() {}

    static final Map<String, String> ALIASES, APPS;

    static {
        Map<String, String> a = new HashMap<String, String>(), ap = new HashMap<String, String>();
        String[] on = PointAliases.OLD_NEW;
        for (int i = 0; i + 1 < on.length; i += 2) {
            a.put(on[i], on[i + 1]);
            ap.put(CarMap.appOfId(on[i]), CarMap.appOfId(on[i + 1]));
        }
        ALIASES = Collections.unmodifiableMap(a);
        APPS = Collections.unmodifiableMap(ap);
    }

    /** the id a point has now (itself unless it's an old id) */
    public static String canonical(String id) {
        if (id == null) return null;
        String now = ALIASES.get(id);
        if (now != null) return now;
        // a point HMG-API doesn't have (a fork's, a newer one) under an old app id: the new app id
        int dot = id.indexOf('.');
        String app = dot < 0 ? null : APPS.get(id.substring(0, dot));
        return app == null ? id : app + id.substring(dot);
    }

    public static boolean isOld(String id) {
        return id != null && !canonical(id).equals(id);
    }

    /** a catalogue app's id now ("gpm" -> "androidauto") */
    public static String app(String app) {
        String now = APPS.get(app);
        return now == null ? app : now;
    }

    /** the same map with every key's current id (a key given both ways keeps the new one's value) */
    public static <V> Map<String, V> canonicalKeys(Map<String, V> in) {
        Map<String, V> out = new LinkedHashMap<String, V>();
        for (Map.Entry<String, V> e : in.entrySet()) {
            String k = canonical(e.getKey());
            if (!out.containsKey(k) || k.equals(e.getKey())) out.put(k, e.getValue());
        }
        return out;
    }
}
