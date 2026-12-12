package hmgapi.engine;

import java.io.File;
import java.io.InputStream;
import java.util.List;

/**
 * A mod's audio effect library test-loaded in a throwaway process before it goes in the effects
 * list (AudioEffects.tryLoad): /data/hmgapi/lib/libhmgapi_fxprobe.so (core/fxprobe/fxprobe.c) in
 * its own app_process, so a library that crashes takes down only that process, never the audio
 * server. main is that process; run starts it and reads what it said.
 *
 * Off the car (the tests) HMGAPI_FXPROBE names a command run as `<command> <library> <uuids>`
 * instead (HMGAPI_FXPROBE_WAIT_S: the wait for it); with neither, nothing is test-loaded (null).
 *
 * The test-load says "ready" once its handlers are set, before it loads the library, and
 * "done <rc>" when it's through. No "ready": the test-load itself didn't start (the probe library
 * didn't load, no such class, ...), so nothing is known of the effect library (started false).
 * "done": that rc, however the process ended after it.
 */
final class FxProbe {
    private FxProbe() {}

    static final String LIB = "/data/hmgapi/lib/libhmgapi_fxprobe.so", LIBC = "/system/lib/libc.so";
    /** seconds the library gets for all its steps (the library's own alarm), and the wait for the process on top */
    static final int TIMEOUT_S = 10, SLACK_S = 10;

    static native int probe(String cLib, String lib, String uuids, int timeoutS);

    /** FxProbe <probe library> <libc> <effect library> <uuids, space-separated> <timeout s> */
    public static void main(String[] a) {
        System.load(a[0]);
        System.exit(probe(a[1], a[2], a[3], Integer.parseInt(a[4])));
    }

    /** what a test-load said: rc (FxProbe.probe's, or the process's exit) and its lines */
    static final class Result {
        int code;
        String text;
        /** the test-load started ("ready"): false, and the effect library was never loaded */
        boolean started;

        /** it crashed or hung, or the process died some other way: the effects stay out */
        boolean bad() {
            return code >= 3 || code < 0;
        }

        /** the line that says why (the last one), for the owner */
        String why() {
            String[] l = text.trim().split("\n");
            String last = l.length == 0 ? "" : l[l.length - 1].trim();
            if (code == 3 && last.startsWith("crash ")) {
                String[] w = last.split(" ");
                return "its library crashed (signal " + w[1] + (w.length > 2 ? ", in " + w[2] : "") + (w.length > 3 ? " for " + w[3] : "") + ") when HMG-API test-loaded it";
            }
            if (code == 4 && last.startsWith("hang ")) {
                String[] w = last.split(" ");
                return "its library didn't answer in " + TIMEOUT_S + " s (" + (w.length > 1 ? w[1] : "?") + (w.length > 2 ? " for " + w[2] : "") + ") when HMG-API test-loaded it";
            }
            if (code < 0) return "HMG-API's test-load of its library didn't finish in " + (TIMEOUT_S + SLACK_S) + " s";
            if (code > 4) return "HMG-API's test-load of its library ended with " + code + (last.isEmpty() ? "" : " (" + last + ")");
            return last.startsWith("fail ") ? last.substring(5) : last;
        }
    }

    /** test-load lib (a file) for these effects; null when there's nothing to test-load it with */
    static Result run(Engine e, File lib, List<String> uuids) throws Exception {
        StringBuilder u = new StringBuilder();
        for (String x : uuids) u.append(u.length() == 0 ? "" : " ").append(x);
        String[] cmd;
        String fake = Engine.env("HMGAPI_FXPROBE", null);
        if (e.host) {
            if (fake == null) return null;
            cmd = new String[] { fake, lib.getPath(), u.toString() };
        } else {
            File so = new File(e.root + LIB);
            if (!so.isFile()) return null;
            cmd = new String[] { "/system/bin/app_process", "/system/bin", FxProbe.class.getName(), so.getPath(), LIBC, lib.getPath(), u.toString(),
                String.valueOf(TIMEOUT_S) };
        }
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        final Process pr = pb.start();
        final StringBuilder out = new StringBuilder();
        Thread reader = new Thread() {
            public void run() {
                try {
                    InputStream in = pr.getInputStream();
                    byte[] b = new byte[4096];
                    int n;
                    while ((n = in.read(b)) > 0) synchronized (out) { out.append(new String(b, 0, n, "UTF-8")); }
                } catch (Exception x) {
                    // the process went away
                }
            }
        };
        reader.setDaemon(true);
        reader.start();
        Result r = new Result();
        int waitS = TIMEOUT_S + SLACK_S;
        if (e.host) waitS = Integer.parseInt(Engine.env("HMGAPI_FXPROBE_WAIT_S", String.valueOf(waitS)));
        long end = System.currentTimeMillis() + waitS * 1000L;
        r.code = Integer.MIN_VALUE;
        while (r.code == Integer.MIN_VALUE) {
            try {
                r.code = pr.exitValue();
            } catch (IllegalThreadStateException running) {
                if (System.currentTimeMillis() > end) {
                    pr.destroy();
                    r.code = -1;
                } else {
                    Thread.sleep(100);
                }
            }
        }
        reader.join(2000);
        String said;
        synchronized (out) { said = out.toString(); }
        StringBuilder text = new StringBuilder();
        for (String l : said.split("\n")) {
            String t = l.trim();
            if ("ready".equals(t)) {
                r.started = true;
            } else if (t.matches("done -?[0-9]+")) {
                r.code = Integer.parseInt(t.substring(5));
            } else if (!t.isEmpty()) {
                text.append(t).append('\n');
            }
        }
        r.text = text.toString();
        return r;
    }
}
