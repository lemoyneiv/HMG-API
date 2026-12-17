package hmgapi.hook;

public final class BtStandbyTest {
    private static int fail = 0;

    private static void check(String name, boolean cond) {
        if (cond) {
            System.out.println("ok    " + name);
        } else {
            System.out.println("FAIL  " + name);
            fail = 1;
        }
    }

    public static void main(String[] args) {
        String bootA = "11223344-5566-7788-99aa-bbccddeeff00";
        String bootB = "ffeeddcc-bbaa-9988-7766-554433221100";

        check("BtStandby: marker paths match OpenLink and Bounce daemons",
                "/dev/.openlink-bt".equals(BtStandby.OPENLINK_BT_MARKER.getPath())
                        && "/dev/.hmgapi-bounce-bt".equals(BtStandby.BOUNCE_BT_MARKER.getPath()));
        check("BtStandby: idle allows BTCMService (uid 1002)",
                !BtStandby.shouldSuppressEnable(1002, bootA, "", ""));
        check("BtStandby: active OpenLink marker suppresses BTCMService (uid 1002)",
                BtStandby.shouldSuppressEnable(1002, bootA, bootA + "\n", ""));
        check("BtStandby: active Bounce marker suppresses Iap2Service (uid 1000)",
                BtStandby.shouldSuppressEnable(1000, bootA, "", bootA + "\n"));
        check("BtStandby: uid 0 daemon is NEVER suppressed even with marker present",
                !BtStandby.shouldSuppressEnable(0, bootA, bootA, bootA));
        check("BtStandby: stale boot_id marker never suppresses enable",
                !BtStandby.shouldSuppressEnable(1002, bootA, bootB, bootB));
        check("BtStandby: missing boot_id fails open",
                !BtStandby.shouldSuppressEnable(1002, "", bootA, bootA));

        BtStandby.LogThrottle throttle = new BtStandby.LogThrottle();
        String first = throttle.onSuppressed("enable", 1002, 10_000L);
        check("BtStandby: first suppression logs immediately",
                first != null && first.contains("enable() (uid=1002)") && !first.contains("since last log"));
        check("BtStandby: rapid 2s polling within 15m window is silent",
                throttle.onSuppressed("enable", 1002, 12_000L) == null
                        && throttle.onSuppressed("enable", 1002, 40_000L) == null
                        && throttle.onSuppressed("enable", 1002, 70_000L) == null);
        // Simulate steady 20s polling up to 15m boundary without hitting 60s idle reset
        long t = 70_000L;
        String summary = null;
        while (t < 10_000L + BtStandby.LOG_SUMMARY_INTERVAL_MS) {
            t += 20_000L;
            summary = throttle.onSuppressed("enable", 1002, t);
        }
        check("BtStandby: 15m summary emits exact count of intervening suppressions",
                summary != null && summary.contains("(+") && summary.contains("since last log)"));
        check("BtStandby: immediately quiet again after 15m summary",
                throttle.onSuppressed("enable", 1002, t + 2_000L) == null);
        String nextWindow = throttle.onSuppressed("enable", 1002, t + 2_000L + BtStandby.LOG_IDLE_RESET_MS);
        check("BtStandby: 60s idle gap resets throttle so next parked session logs immediately",
                nextWindow != null && !nextWindow.contains("since last log"));

        System.exit(fail);
    }
}
