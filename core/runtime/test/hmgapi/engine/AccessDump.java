package hmgapi.engine;

import java.io.File;
import java.util.Map;
import java.util.TreeMap;

/**
 * Prints MapProbe.access for every field each class of a dex declares, as
 * "class.field sig@n ..." (sorted; a field no code names has none), for map-test.sh to compare
 * with tools/map-car.py's access.
 */
public final class AccessDump {
    public static void main(String[] a) throws Exception {
        Map<String, String> out = new TreeMap<String, String>();
        for (Dex.Cls c : Dex.read(new File(a[0])).values()) {
            for (Dex.Member f : c.fields) {
                java.util.List<String> acc = MapProbe.access(c, f.name);
                out.put(c.name + "." + f.name, String.join(" ", acc));
            }
        }
        for (Map.Entry<String, String> e : out.entrySet()) System.out.println((e.getKey() + " " + e.getValue()).trim());
    }
}
