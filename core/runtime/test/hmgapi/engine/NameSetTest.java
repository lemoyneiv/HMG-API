package hmgapi.engine;

import java.io.File;
import java.util.Map;

/**
 * NameSet gives tools/nameset.py's hash (the shell compares the two over nameset.py --sample's
 * files), and MapProbe takes a point the dex can't show by shape (a smali pattern) from a build
 * with this car's name set, but never from one with another name set.
 * args: <sample dir> <work dir> <the name set nameset.py gives app/Sample.odex>
 */
public final class NameSetTest {
    static int fails;

    static void check(String label, boolean ok) {
        System.out.println((ok ? "ok    " : "FAIL  ") + label);
        if (!ok) fails++;
    }

    @SuppressWarnings("unchecked")
    static MapProbe probe(File work, String odex, String ns) throws Exception {
        File sys = new File(work, "system"), maps = new File(work, "maps"), cat = new File(maps, "catalogue");
        new File(sys, "app").mkdirs();
        cat.mkdirs();
        java.nio.file.Files.copy(new File(odex).toPath(), new File(sys, "app/Sample.odex").toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        File build = new File(maps, "make/model/region/fw");
        build.mkdirs();
        Engine.write(new File(build, "test.json"), "{\"test.Sample\":{\"class\":\"a.B\"}}");
        Engine.write(new File(maps, "namesets.json"), "{\"test\":{\"" + ns + "\":[\"make/model/region/fw\"]}}");
        Engine.write(new File(cat, "test.json"), "{\"app\":\"test\",\"package\":\"x\",\"files\":[\"/system/app/Sample.odex\"],"
                + "\"points\":[{\"id\":\"test.Sample\",\"kind\":\"class\",\"find\":{\"name\":\"a.B\"}}]}");   // found by its shape (a pattern-found class is always probed)
        MapProbe p = new MapProbe(sys.getPath(), null, maps, cat);
        p.run(cat);
        return p;
    }

    public static void main(String[] a) throws Exception {
        File dir = new File(a[0]), work = new File(a[1]);
        for (String n : new String[] {"sample.dex", "sample.odex", "sample.jar", "other.odex", "absent.odex"}) {
            System.out.println(NameSet.fileHash(new File(dir, n)) + " " + n);
        }
        MapProbe p = probe(new File(work, "same"), new File(dir, "sample.odex").getPath(), a[2]);
        check("this car's name set is the Python's", a[2].equals(p.namesets.get("test")));
        check("a point from a build with the same name set", "a.B".equals(String.valueOf(((Map<String, Object>) p.points.get("test.Sample")).get("class")))
                && p.byNameSet.contains("test.Sample"));
        MapProbe q = probe(new File(work, "other"), new File(dir, "other.odex").getPath(), a[2]);
        // another name set: never taken by name set (the older way, another build's class name
        // checked against this car's classes, may still find it)
        check("another name set: not taken by name set", q.byNameSet.isEmpty() && !a[2].equals(q.namesets.get("test")));
        check("the result carries the name sets", p.result().get("namesets") instanceof Map && p.result().get("by_name_set") != null);
        if (fails > 0) System.exit(1);
    }
}
