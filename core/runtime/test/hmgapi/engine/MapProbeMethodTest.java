package hmgapi.engine;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * Methods only a smali pattern finds: another build's name is only a hint. The method taken is the
 * one whose code is the same as another map's ("sig"); with several such methods, none.
 * Seen on the Korean 260902 builds: py()Z is the test gate elsewhere but reads ro.product.model
 * there (the gate is pB), and gl()I is the getter of another field (the point is gk).
 */
public final class MapProbeMethodTest {
    static int checks;

    static Dex.Member method(String name, long sig) {
        Dex.Member m = new Dex.Member();
        m.name = name;
        m.ret = "boolean";
        m.isStatic = true;
        m.params = Arrays.asList();
        m.sig = sig;
        m.strings = new java.util.HashSet<String>();   // as Dex reads a method: its const-strings, none here
        return m;
    }

    static Dex.Member field(String name, String type, boolean isStatic) {
        Dex.Member m = new Dex.Member();
        m.name = name;
        m.type = type;
        m.isStatic = isStatic;
        return m;
    }

    static void reference(File maps, String build, String name, String sig) throws Exception {
        File dir = new File(maps, "make/model/region/" + build);
        dir.mkdirs();
        Engine.write(new File(dir, "test.json"), "{\"test.gate.on\":{\"method\":\"" + name
                + "\",\"params\":[],\"ret\":\"boolean\",\"static\":true" + (sig == null ? "" : ",\"sig\":\"" + sig + "\"") + "}}");
    }

    static final Map<String, Object> FIND = find();

    static Map<String, Object> find() {
        try {
            return Json.object("{\"pattern\":\"gate\",\"group\":\"m\",\"params\":[],\"ret\":\"boolean\",\"static\":true}");
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    static void found(String label, MapProbe p, Dex.Cls c, String want) throws Exception {
        String got = p.methodByReference(java.util.Collections.singletonMap(c.name, c), c, "test.gate.on", FIND).name;
        if (!want.equals(got)) throw new AssertionError(label + ": wanted " + want + ", got " + got);
        checks++;
    }

    static void missing(String label, MapProbe p, Dex.Cls c, String reason) throws Exception {
        try {
            String got = p.methodByReference(java.util.Collections.singletonMap(c.name, c), c, "test.gate.on", FIND).name;
            throw new AssertionError(label + ": took " + got);
        } catch (MapProbe.Miss miss) {
            if (!miss.getMessage().contains(reason)) throw new AssertionError(label + ": " + miss.getMessage());
            checks++;
        }
    }

    public static void main(String[] args) throws Exception {
        File root = new File(args[0]), maps = new File(root, "maps");
        String gate = Dex.sigHex(0x1111L);

        // the other builds say py; here py is something else and the gate is pB
        reference(maps, "us", "py", gate);
        MapProbe p = new MapProbe(root.getPath(), null, maps);
        Dex.Cls c = new Dex.Cls();
        c.name = "sample.v";
        c.methods.add(method("py", 0x2222L));
        c.methods.add(method("pB", 0x1111L));
        found("same code under another name", p, c, "pB");
        if (!p.byReference.contains("test.gate.on")) throw new AssertionError("not recorded by reference");
        checks++;

        // the name alone is never enough
        c.methods.get(1).sig = 0x3333L;
        missing("a same-named method with other code", p, c, "0 methods in sample.v have the other cars' code");

        // several methods with that code (getters of different fields): no guess, even by name
        c.methods.get(0).sig = 0x1111L;
        c.methods.get(1).sig = 0x1111L;
        missing("two methods with the same code", p, c, "needs this car's map");

        // the shape still has to fit
        c.methods.get(1).ret = "int";
        found("shape first, then code", p, c, "py");

        // code that reads the class's layout (a quickened field offset): Button Settings' isCheck and
        // isCheckOne getters swap code between an obfuscated build and the others, so such code is
        // only taken under the name another map gives it
        Dex.Cls lc = new Dex.Cls();
        lc.name = "sample.l";
        Dex.Member ax = method("AX", 0x2222L), ay = method("AY", 0x1111L);
        ax.layout = ay.layout = true;
        lc.methods.add(ax);
        lc.methods.add(ay);
        missing("layout code under another name", p, lc, "reads the class's layout");
        ay.name = "py";
        found("layout code under the other map's name", p, lc, "py");

        // the same code twice, but the pattern calls it with invoke-virtual: the private one is out
        Map<String, Object> virtualFind = Json.object("{\"pattern\":\"gate\",\"group\":\"m\",\"params\":[],\"ret\":\"boolean\",\"static\":true,\"site\":{\"virtual\":true}}");
        Dex.Cls vc = new Dex.Cls();
        vc.name = "sample.v";
        Dex.Member priv = method("L", 0x1111L), pub = method("K", 0x1111L);
        pub.isVirtual = true;
        vc.methods.add(priv);
        vc.methods.add(pub);
        String got = p.methodByReference(java.util.Collections.singletonMap(vc.name, vc), vc, "test.gate.on", virtualFind).name;
        if (!"K".equals(got)) throw new AssertionError("site virtual: wanted K, got " + got);
        checks++;

        // maps without signatures give no evidence
        File old = new File(root, "old-maps");
        reference(old, "us", "py", null);
        missing("references without sig", new MapProbe(root.getPath(), null, old), c, "no other car's map has its code signature");

        // Dex.walk signs the same sample as tools/dexsig.py (SAMPLE_UNITS, SAMPLE_SIG)
        int[] units = { 0x0162, 0x0007, 0x011d, 0x10f2, 0x0010, 0x011e, 0x002b, 0x0004, 0x0000, 0x000f,
                        0x0100, 0x0001, 0x0000, 0x0000, 0x0005, 0x0000 };
        String want = args[1];
        if (!want.equals(Dex.sigHex(sign(units)))) throw new AssertionError("Dex.walk: wanted " + want + ", got " + Dex.sigHex(sign(units)));
        checks++;
        units[0] = 0x0262;   // another register, another field index, another table value
        units[1] = 0x0099;
        units[13] = 0x7777;
        if (!want.equals(Dex.sigHex(sign(units)))) throw new AssertionError("Dex.walk: registers, indices or table data changed the signature");
        checks++;
        units[4] = 0x0014;   // another field offset
        if (want.equals(Dex.sigHex(sign(units)))) throw new AssertionError("Dex.walk: a quickened operand didn't change the signature");
        checks++;
        sites();
        nameSet(root, gate);
        fieldsByCode(new File(root, "fields"));
        System.out.println("ok    by-reference methods by their code and call sites (" + checks + " checks)");
    }

    static Dex.Member field(String name, String type) {
        Dex.Member f = new Dex.Member();
        f.name = name;
        f.type = type;
        f.isStatic = true;
        return f;
    }

    static Dex.Member code(String name, long sig, String... fields) {
        Dex.Member m = method(name, sig);
        m.ret = "void";
        m.fieldRefs = Arrays.asList(fields);
        return m;
    }

    static String fieldPoint(MapProbe p, Dex.Cls c, Map<String, Object> pt) throws Exception {
        @SuppressWarnings("unchecked")
        Map<String, Object> e = (Map<String, Object>) p.point(java.util.Collections.singletonMap(c.name, c), pt);
        return String.valueOf(e.get("field"));
    }

    static void fieldMissing(String label, MapProbe p, Dex.Cls c, Map<String, Object> pt, String reason) throws Exception {
        try {
            String got = fieldPoint(p, c, pt);
            throw new AssertionError(label + ": took " + got);
        } catch (MapProbe.Miss miss) {
            if (!miss.getMessage().contains(reason)) throw new AssertionError(label + ": " + miss.getMessage());
            checks++;
        }
    }

    /**
     * Fields only a smali pattern finds (#549): taken by the code that uses them ("access": sig@n,
     * the n-th field instruction of a method of the class with that code), never by another
     * build's name. Seen on the iAP2 app: routeGuidance is iAP2UsedRouteGuidance on most builds,
     * u on the Singapore one, and wireless writes 1 into it, so a wrong pick sets another flag.
     */
    @SuppressWarnings("unchecked")
    static void fieldsByCode(File root) throws Exception {
        String set = Dex.sigHex(0xa1L), get = Dex.sigHex(0xa2L), init = Dex.sigHex(0xa3L);
        File dir = new File(root, "maps/make/model/region/plain");
        dir.mkdirs();
        Engine.write(new File(dir, "test.json"), "{\"test.ii.rg\":{\"field\":\"iAP2UsedRouteGuidance\",\"type\":\"int\",\"static\":true,"
                + "\"access\":[\"" + set + "@0\",\"" + get + "@0\",\"" + init + "@2\"]},"
                + "\"test.ii.vi\":{\"field\":\"q\",\"type\":\"int\",\"static\":true}}");
        MapProbe p = new MapProbe(root.getPath(), null, new File(root, "maps"));
        Map<String, Object> rg = Json.object("{\"id\":\"test.ii.rg\",\"kind\":\"field\",\"of\":\"test.ii\","
                + "\"find\":{\"pattern\":\"init_flags\",\"group\":\"rg\",\"type\":\"int\",\"static\":true}}");
        Dex.Cls c = new Dex.Cls();
        c.name = "sample.c";
        p.found.put("test.ii", c.name);
        for (String n : new String[] { "u", "q", "p" }) c.fields.add(field(n, "int"));
        c.fields.add(field("s", "java.lang.String"));
        c.methods.add(code("y", 0xa1L, "sample.c.u"));                              // sets it
        c.methods.add(code("M", 0xa2L, "sample.c.u"));                              // its getter ...
        c.methods.add(code("N", 0xa2L, "sample.c.q"));                              // ... and another's, the same code
        c.methods.add(code("j", 0xa3L, "sample.c.q", "sample.c.p", "sample.c.u"));  // the flags, in order

        if (!"u".equals(fieldPoint(p, c, rg))) throw new AssertionError("fields: u, which the other builds' code sets, not taken");
        checks++;
        if (!p.byReference.contains("test.ii.rg")) throw new AssertionError("fields: not recorded by reference");
        checks++;
        Map<String, Object> e = (Map<String, Object>) p.point(java.util.Collections.singletonMap(c.name, c), rg);
        if (!Arrays.asList(set + "@0", get + "@0", init + "@2").equals(e.get("access")))
            throw new AssertionError("fields: this build's access, sorted, wanted; got " + e.get("access"));
        checks++;

        // another build's name is never enough: the map calls it iAP2UsedRouteGuidance, this build
        // has a field named so, but the code that sets the flag sets u
        c.fields.add(field("iAP2UsedRouteGuidance", "int"));
        if (!"u".equals(fieldPoint(p, c, rg))) throw new AssertionError("fields: took the other build's name over the code");
        checks++;
        c.fields.remove(c.fields.size() - 1);

        // the code that sets it here sets another field: the accesses disagree, so none
        c.methods.set(0, code("y", 0xa1L, "sample.c.q"));
        fieldMissing("code that names two fields", p, c, rg, "names 2 fields");
        c.methods.set(0, code("y", 0xa1L, "sample.c.u"));

        // only the shared getter code is left: it names u and q, so it says nothing
        c.methods.remove(3);
        c.methods.remove(0);
        fieldMissing("only code several fields share", p, c, rg, "no method in sample.c has the other cars' code");

        // the code names a field of another shape
        c.methods.add(code("y", 0xa1L, "sample.c.s"));
        fieldMissing("a field of another type", p, c, rg, "not a field of its shape");
        c.methods.remove(c.methods.size() - 1);

        // a map entry with no access (one made before #549): no name is taken from it
        Map<String, Object> vi = Json.object("{\"id\":\"test.ii.vi\",\"kind\":\"field\",\"of\":\"test.ii\","
                + "\"find\":{\"pattern\":\"init_flags\",\"group\":\"vi\",\"type\":\"int\",\"static\":true}}");
        fieldMissing("a map with no access", p, c, vi, "no other car's map has the code that uses it");

        // the name set path: the name set's name only while the code here still uses it
        c.methods.add(0, code("y", 0xa1L, "sample.c.u"));
        Map<String, Object> ne = Json.object("{\"field\":\"u\",\"type\":\"int\",\"static\":true,\"access\":[\"" + set + "@0\"]}");
        Map<String, Dex.Cls> classes = java.util.Collections.singletonMap(c.name, c);
        Object got = p.fromNameSet(classes, rg, ne);
        if (!(got instanceof Map) || !"u".equals(((Map<String, Object>) got).get("field"))) throw new AssertionError("name set: u not taken: " + got);
        checks++;
        c.methods.set(0, code("y", 0xa1L, "sample.c.p"));
        if (p.fromNameSet(classes, rg, ne) != null) throw new AssertionError("name set: took u, which the code here no longer sets");
        checks++;
        // a field no code names (only quickened reads): the name set's name, as there's nothing else
        ne.remove("access");
        Object plain = p.fromNameSet(classes, rg, ne);
        if (!(plain instanceof Map) || !"u".equals(((Map<String, Object>) plain).get("field")) || ((Map<String, Object>) plain).containsKey("access"))
            throw new AssertionError("name set: a field with no access not taken by its name set name: " + plain);
        checks++;
    }

    /**
     * A build with this car's name set has this car's names, but an obfuscated build can still
     * give two methods' code each other's names: a smali-only method is taken by name set only
     * when its code here is one those builds have, else it is probed by its code like any other.
     */
    @SuppressWarnings("unchecked")
    static void nameSet(File root, String gate) throws Exception {
        MapProbe p = new MapProbe(root.getPath(), null, new File(root, "maps"));
        Dex.Cls c = new Dex.Cls();
        c.name = "sample.w";
        c.methods.add(method("py", 0x2222L));   // the other builds' gate name, here other code
        c.methods.add(method("pz", 0x1111L));   // the gate's code
        Map<String, Dex.Cls> classes = java.util.Collections.singletonMap(c.name, c);
        p.found.put("test.gate", c.name);
        Map<String, Object> pt = Json.object("{\"id\":\"test.gate.on\",\"kind\":\"method\",\"of\":\"test.gate\"}");
        Map<String, Object> e = Json.object("{\"method\":\"py\",\"params\":[],\"ret\":\"boolean\",\"static\":true,\"sig\":\"" + gate + "\"}");
        p.nameSetSigs.put("test.gate.on", new java.util.HashSet<String>(Arrays.asList(gate)));
        if (p.fromNameSet(classes, pt, e) != null) throw new AssertionError("name set: took py, whose code isn't the gate's here");
        checks++;
        c.methods.get(0).sig = 0x1111L;   // py has the gate's code here too ...
        if (p.fromNameSet(classes, pt, e) != null) throw new AssertionError("name set: took py while pz has the same code (the probe finds 2)");
        checks++;
        c.methods.get(1).sig = 0x3333L;   // ... and pz no longer does: py is the only fit (AwsomeFox on #524)
        Object got = p.fromNameSet(classes, pt, e);
        if (!(got instanceof Map) || !"py".equals(((Map<String, Object>) got).get("method")) || !gate.equals(((Map<String, Object>) got).get("sig")))
            throw new AssertionError("name set: py with the gate's code not taken: " + got);
        checks++;
        // pz now has code another build (not of this name set) has for the gate: the probe counts
        // it, so it finds 2 and the name set doesn't keep py either (AwsomeFox on #524)
        List<Map<String, Object>> keep = p.references.get("test.gate.on");
        p.references.put("test.gate.on", new ArrayList<Map<String, Object>>(Arrays.asList(
            Json.object("{\"method\":\"pB\",\"sig\":\"" + Dex.sigHex(0x3333L) + "\"}"))));
        if (p.fromNameSet(classes, pt, e) != null) throw new AssertionError("name set: took py while pz has another build's code for it");
        checks++;
        if (keep == null) p.references.remove("test.gate.on"); else p.references.put("test.gate.on", keep);
        p.nameSetSigs.remove("test.gate.on");   // no build of the name set has a code signature for it
        if (p.fromNameSet(classes, pt, e) != null) throw new AssertionError("name set: took py with no code to compare");
        checks++;

        // a method found by its strings (no code signature): the name set's name is taken only
        // while its code here still holds them, as a firmware update can move the code between
        // methods of the same shape and keep the name set (isaacwisdom on #524)
        Dex.Member qa = method("qa", 0L), qb = method("qb", 0L);
        qa.strings = new java.util.HashSet<String>(Arrays.asList("other"));
        qb.strings = new java.util.HashSet<String>(Arrays.asList("page_id"));
        c.methods.add(qa);
        c.methods.add(qb);
        Map<String, Object> sp = Json.object("{\"id\":\"test.home.page_for_id\",\"kind\":\"method\",\"of\":\"test.gate\","
                + "\"find\":{\"ret\":\"boolean\",\"params\":[],\"strings\":[\"page_id\"]}}");
        Map<String, Object> se = Json.object("{\"method\":\"qa\",\"params\":[],\"ret\":\"boolean\",\"static\":true}");
        if (p.fromNameSet(classes, sp, se) != null) throw new AssertionError("name set: took qa, which doesn't hold the point's string here");
        checks++;
        Object probed = p.point(classes, sp);   // the probe finds the method that does
        if (!(probed instanceof Map) || !"qb".equals(((Map<String, Object>) probed).get("method")))
            throw new AssertionError("probe after the name set's name failed: " + probed);
        checks++;
        se.put("method", "qb");   // the name set's name holds the string: taken by name set
        Object byName = p.fromNameSet(classes, sp, se);
        if (!(byName instanceof Map) || !"qb".equals(((Map<String, Object>) byName).get("method")))
            throw new AssertionError("name set: qb, which holds the string, not taken: " + byName);
        checks++;
        // a second method now holds it too: the probe would refuse "2 methods match", so the
        // name set doesn't keep the old name either (AwsomeFox on #524)
        Dex.Member qc = method("qc", 0L);
        qc.strings = new java.util.HashSet<String>(Arrays.asList("page_id"));
        c.methods.add(qc);
        if (p.fromNameSet(classes, sp, se) != null) throw new AssertionError("name set: took qb while qc holds the string too");
        checks++;
        c.methods.remove(qc);

        // two stubs with the same code that only the call site tells apart (rightscreen.TestGate.on):
        // the name set's name is taken only while the site still picks it here. A firmware update
        // can change just the caller and keep the name set and the code (isaacwisdom on #524)
        Dex.Cls st = new Dex.Cls();
        st.name = "sample.s";
        Dex.Member sa = method("sa", 0x1111L), sb = method("sb", 0x1111L);
        sb.isVirtual = true;   // what the pattern calls (invoke-virtual)
        st.methods.add(sa);
        st.methods.add(sb);
        Map<String, Dex.Cls> cls3 = new java.util.HashMap<String, Dex.Cls>(classes);
        cls3.put(st.name, st);
        p.found.put("test.stub", st.name);
        Map<String, Object> vp = Json.object("{\"id\":\"test.stub.on\",\"kind\":\"method\",\"of\":\"test.stub\","
                + "\"find\":{\"pattern\":\"gate\",\"group\":\"m\",\"params\":[],\"ret\":\"boolean\",\"static\":true,\"site\":{\"virtual\":true}}}");
        Map<String, Object> ve = Json.object("{\"method\":\"sa\",\"params\":[],\"ret\":\"boolean\",\"static\":true,\"sig\":\"" + gate + "\"}");
        p.nameSetSigs.put("test.stub.on", new java.util.HashSet<String>(Arrays.asList(gate)));
        if (p.fromNameSet(cls3, vp, ve) != null) throw new AssertionError("name set: took sa, which the call site no longer picks");
        checks++;
        ve.put("method", "sb");
        Object bySiteName = p.fromNameSet(cls3, vp, ve);
        if (!(bySiteName instanceof Map) || !"sb".equals(((Map<String, Object>) bySiteName).get("method")))
            throw new AssertionError("name set: sb, which the call site picks, not taken: " + bySiteName);
        checks++;

        // a class found by its shape: taken by name set only while that shape holds here
        Dex.Cls home = new Dex.Cls();
        home.name = "sample.h";
        home.strings = new java.util.HashSet<String>(Arrays.asList("home"));
        Map<String, Dex.Cls> cls2 = new java.util.HashMap<String, Dex.Cls>(classes);
        cls2.put(home.name, home);
        Map<String, Object> cp = Json.object("{\"id\":\"test.home\",\"kind\":\"class\",\"find\":{\"strings\":[\"home_screen\"]}}");
        Map<String, Object> ce = Json.object("{\"class\":\"sample.h\"}");
        if (p.fromNameSet(cls2, cp, ce) != null) throw new AssertionError("name set: took sample.h without the class's string");
        checks++;
        home.strings = new java.util.HashSet<String>(Arrays.asList("home_screen"));
        if (!"sample.h".equals(p.fromNameSet(cls2, cp, ce))) throw new AssertionError("name set: sample.h with its string not taken");
        checks++;
        // still the only class of that shape: another one that took on the string (carplay.Iap2Manager's,
        // with the name set unchanged) sends it to the probe, which finds two (isaacwisdom on #524)
        Dex.Cls other = new Dex.Cls();
        other.name = "sample.o";
        other.strings = new java.util.HashSet<String>(Arrays.asList("home_screen"));
        cls2.put(other.name, other);
        if (p.fromNameSet(cls2, cp, ce) != null) throw new AssertionError("name set: took sample.h while sample.o has its string too");
        checks++;
        cls2.remove(other.name);

        // a field found by its type: taken only while no other field of the class fits
        home.fields.add(field("a", "int", false));
        p.found.put("test.home", home.name);
        Map<String, Object> fp = Json.object("{\"id\":\"test.home.count\",\"kind\":\"field\",\"of\":\"test.home\",\"find\":{\"type\":\"int\",\"static\":false}}");
        Map<String, Object> fe = Json.object("{\"field\":\"a\",\"type\":\"int\",\"static\":false}");
        if (p.fromNameSet(cls2, fp, fe) == null) throw new AssertionError("name set: the only int field not taken");
        checks++;
        home.fields.add(field("b", "int", false));   // was static in the name set's build
        if (p.fromNameSet(cls2, fp, fe) != null) throw new AssertionError("name set: took a while b fits as well");
        checks++;

        // a class only a smali pattern finds (rightscreen.TestPage): a class of that name being
        // here proves nothing, so it's probed, never taken by name set (AwsomeFox on #524)
        Map<String, Object> pp = Json.object("{\"id\":\"test.page\",\"kind\":\"class\",\"find\":{\"pattern\":\"page\",\"group\":\"c\"}}");
        if (p.fromNameSet(cls2, pp, ce) != null) throw new AssertionError("name set: took a pattern-found class by its name");
        checks++;
    }

    static void put4(byte[] b, int o, int v) {
        for (int i = 0; i < 4; i++) b[o + i] = (byte) (v >> (8 * i));
    }

    static void put2(byte[] b, int o, int v) {
        b[o] = (byte) v;
        b[o + 1] = (byte) (v >> 8);
    }

    /**
     * Dex.sitesAt on a hand-made dex: strings, types, one proto ()Z, methods A.f and A.g, and a
     * code item that calls A.f with invoke-static, then a quickened invoke-virtual:
     *   invoke-static {}, LA;->f()Z / move-result v0 / if-eqz v0 / iget-object-quick v0, p0, [obj+8] / goto
     *   invoke-virtual-quick {p0}, vtable@3 / move-result-object v0 / return-object v0
     */
    static void sites() {
        String[] str = { "LA;", "Z", "f", "g", "Z" };
        byte[] b = new byte[0x200];
        b[0] = 'd'; b[1] = 'e'; b[2] = 'x'; b[3] = '\n';
        int strIds = 0x70, typeIds = strIds + str.length * 4, protoIds = typeIds + 8, methodIds = protoIds + 12, data = methodIds + 16;
        put4(b, 0x38, str.length); put4(b, 0x3c, strIds);
        put4(b, 0x40, 2); put4(b, 0x44, typeIds);
        put4(b, 0x48, 1); put4(b, 0x4c, protoIds);
        put4(b, 0x58, 2); put4(b, 0x5c, methodIds);
        int at = data;
        for (int i = 0; i < str.length; i++) {
            put4(b, strIds + i * 4, at);
            b[at++] = (byte) str[i].length();
            for (char ch : str[i].toCharArray()) b[at++] = (byte) ch;
            b[at++] = 0;
        }
        put4(b, typeIds, 0);       // LA;
        put4(b, typeIds + 4, 1);   // Z
        put4(b, protoIds, 4); put4(b, protoIds + 4, 1); put4(b, protoIds + 8, 0);   // ()Z
        put2(b, methodIds, 0); put2(b, methodIds + 2, 0); put4(b, methodIds + 4, 2);     // A.f()Z
        put2(b, methodIds + 8, 0); put2(b, methodIds + 10, 0); put4(b, methodIds + 12, 3); // A.g()Z
        int[] units = { 0x0071, 0x0000, 0x0000, 0x000a, 0x0038, 0x0004, 0x00f4, 0x0008, 0x0028,
                        0x10f8, 0x0003, 0x0000, 0x000c, 0x0011 };
        int item = (at + 3) & ~3;
        put4(b, item + 12, units.length);
        for (int i = 0; i < units.length; i++) put2(b, item + 16 + i * 2, units[i]);
        Dex d = new Dex(b);
        d.strings = new String[str.length];
        d.types = new String[2];
        java.util.List<Dex.Site> ss = d.sitesAt(item, 4);
        if (ss.size() != 2) throw new AssertionError("sites: wanted 2 calls, got " + ss.size());
        Dex.Site st = ss.get(0);
        if (!"invoke-static".equals(st.op) || !"A.f()boolean".equals(st.target)) throw new AssertionError("static call: " + st.op + " " + st.target);
        if (!st.next.equals(Arrays.asList("move-result", "if-eqz", "iget-object", "goto")))
            throw new AssertionError("families after the call (iget-object-quick is an iget-object): " + st.next);
        checks += 2;
        Dex.Site q = ss.get(1);
        if (!"invoke-virtual".equals(q.op) || q.target != null) throw new AssertionError("quickened call: " + q.op + " " + q.target);
        if (!q.next.equals(Arrays.asList("move-result-object", "return-object"))) throw new AssertionError("after the quickened call: " + q.next);
        checks += 2;
    }

    /** a code item (16-byte header, then the units) after a bare dex header */
    static long sign(int[] units) {
        byte[] b = new byte[0x70 + 16 + units.length * 2];
        b[0] = 'd';
        b[1] = 'e';
        b[2] = 'x';
        b[3] = '\n';
        int item = 0x70, n = units.length;
        b[item + 12] = (byte) n;
        b[item + 13] = (byte) (n >> 8);
        for (int i = 0; i < n; i++) {
            b[item + 16 + i * 2] = (byte) units[i];
            b[item + 17 + i * 2] = (byte) (units[i] >> 8);
        }
        return new Dex(b).walk(item, new LinkedHashSet<String>());
    }
}
