package hmgapi.wifi;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Split-tunnel routing for Home Wi-Fi on wlan0:
 *   - Removes Android's main-table default route on wlan0 so the car's own telemetry stays on rmnet0.
 *   - Installs default and subnet routes on wlan0 into policy routing table 95 (fwmark 0x2951).
 *   - Keeps netd's default resolver on rmnet0 while setting wlan0 DNS + HMGAPI_HOMEDNS DNAT for gid 2951.
 */
public final class HomeWifiRouter {
    public static final String IFACE = "wlan0";
    public static final int TABLE = 95;
    public static final int HOME_GID = 2951;
    public static final String HOME_MARK_HEX = "0x2951";
    public static final int HOME_SOURCE_PRIO = 904;
    public static final int ADB_PORT = 5555;
    public static final int ADB_SOURCE_PRIO = 906;
    public static final String CHAIN_HOMEADB = "HMGAPI_HOMEADB";
    public static final String CHAIN_HOMEWLAN = "HMGAPI_HOMEWLAN";
    /**
     * Single-space {@code <domains>} argument for Android 4.4 {@code /system/bin/ndc}: KitKat's
     * {@code ndc.c} only quotes arguments containing {@code ' '} ({@code strchr(arg, ' ')}), so an
     * empty {@code ""} is collapsed by {@code netd}'s {@code FrameworkListener} (shifting
     * {@code dns1} into {@code <domains>} or failing with {@code 500 Missing argument} when only
     * one DNS server is supplied). {@code " "} is quoted over {@code @netd} and tokenizes into zero
     * search domains in Bionic's {@code _resolv_set_nameservers_for_iface}.
     */
    private static final String NDC_EMPTY_DOMAINS = " ";

    private static final long EXEC_TIMEOUT_MS = 2500L;
    private static final long ADBD_BOUNCE_SLEEP_MS = 450L;

    private String activeLeaseSignature = "";
    private String activeAppliedSignature = "";
    private String activeSourceRuleIp = "";
    private String activeAdbIp = "";
    private String activeWlanGuardSig = "";
    private final Object adbdLock = new Object();
    private boolean desiredAdbTcp = false;
    private Thread pendingAdbThread = null;
    private final Set<String> activeDnsHostRoutes = new LinkedHashSet<String>();

    public synchronized boolean routeUp(String ip, String gatewayHint, String dns1Hint, String dns2Hint) {
        guardClientWlanEgress(true);
        String gw = validIpv4(gatewayHint) ? gatewayHint : null;
        String routesRaw = execOut("ip", "route", "show", "dev", IFACE);
        List<String> subnets = new ArrayList<String>();
        boolean mainHasDefault = false;
        for (String line : routesRaw.split("\n")) {
            String t = line.trim();
            if (t.isEmpty()) continue;
            String[] parts = t.split("\\s+");
            if ("default".equals(parts[0])) {
                mainHasDefault = true;
                if (parts.length >= 3 && "via".equals(parts[1]) && validIpv4(parts[2])) {
                    gw = parts[2];
                }
            } else if (parts[0].indexOf('/') > 0) {
                subnets.add(parts[0]);
            }
        }
        if (gw == null || !validIpv4(gw)) {
            return false;
        }

        String d1 = validIpv4(dns1Hint) ? dns1Hint : validProp("dhcp." + IFACE + ".dns1");
        String d2 = validIpv4(dns2Hint) ? dns2Hint : validProp("dhcp." + IFACE + ".dns2");
        if (d1 == null) d1 = gw;

        String appliedSig = (ip == null ? "" : ip) + "|" + gw + "|" + d1 + "|" + (d2 == null ? "" : d2);
        if (!mainHasDefault && appliedSig.equals(activeAppliedSignature)) {
            String t95 = execOut("ip", "route", "show", "table", String.valueOf(TABLE));
            if (t95.contains("default")) {
                return true;
            }
        }

        // Remove Android's default route on wlan0 in main table so stock head-unit traffic stays on rmnet0
        if (mainHasDefault) {
            for (int i = 0; i < 8; i++) {
                if (execCode("ip", "route", "del", "default", "dev", IFACE) != 0) break;
            }
        }

        execCode("ip", "route", "replace", "default", "via", gw, "dev", IFACE, "table", String.valueOf(TABLE));
        for (String subnet : subnets) {
            execCode("ip", "route", "replace", subnet, "dev", IFACE, "table", String.valueOf(TABLE));
        }

        // Install source-IP policy rule 904 (from <wlanIp>/32 table 95) so allow_cellular mods
        // (e.g. OpenLink, Brake Indicator) that bind sockets to wlan0 route cleanly over Home Wi-Fi.
        String srcPrio = String.valueOf(HOME_SOURCE_PRIO);
        if (validIpv4(ip)) {
            if (!ip.equals(activeSourceRuleIp) || !hasIpRulePriority(HOME_SOURCE_PRIO)) {
                for (int i = 0; i < 4; i++) {
                    if (execCode("ip", "rule", "del", "priority", srcPrio) != 0) break;
                }
                execCode("ip", "rule", "add", "priority", srcPrio,
                        "from", ip + "/32", "table", String.valueOf(TABLE));
                activeSourceRuleIp = ip;
            }
        }

        restoreCellularResolver(false);
        if (d2 != null && !d2.isEmpty()) {
            execCode("ndc", "resolver", "setifdns", IFACE, NDC_EMPTY_DOMAINS, d1, d2);
        } else {
            execCode("ndc", "resolver", "setifdns", IFACE, NDC_EMPTY_DOMAINS, d1);
        }

        writeSystemLeaseQuietly(gw, d1, d2, ip);

        String sig = gw + "|" + d1 + "|" + (d2 == null ? "" : d2);
        if (!sig.equals(activeLeaseSignature)) {
            clearDnsHostRoutes();
            for (String d : new String[] { d1, d2 }) {
                if (d == null || d.isEmpty() || d.equals(gw)) continue;
                String hostRoute = d + "/32";
                if (execCode("ip", "route", "replace", hostRoute, "via", gw, "dev", IFACE, "metric", "1000") == 0) {
                    activeDnsHostRoutes.add(hostRoute);
                }
            }
            execCode("iptables", "-t", "nat", "-N", "HMGAPI_HOMEDNS");
            execCode("iptables", "-t", "nat", "-F", "HMGAPI_HOMEDNS");
            if (execCode("iptables", "-t", "nat", "-C", "OUTPUT", "-j", "HMGAPI_HOMEDNS") != 0) {
                execCode("iptables", "-t", "nat", "-I", "OUTPUT", "1", "-j", "HMGAPI_HOMEDNS");
            }
            for (String proto : new String[] { "udp", "tcp" }) {
                execCode("iptables", "-t", "nat", "-A", "HMGAPI_HOMEDNS",
                        "-m", "owner", "--gid-owner", String.valueOf(HOME_GID),
                        "-p", proto, "--dport", "53", "-j", "DNAT", "--to-destination", d1);
            }
            activeLeaseSignature = sig;
        }
        activeAppliedSignature = appliedSig;
        return true;
    }

    public static void restoreCellularResolver() {
        restoreCellularResolver(true);
    }

    /**
     * Gen5W configures {@code rmnet0} via QMI RIL (leaving {@code dhcp.rmnet0.dns*} and
     * {@code net.rmnet0.dns*} empty) while installing carrier DNS servers (e.g. {@code 172.16.172.10},
     * {@code 172.16.172.20}) as {@code /32} gateway host routes on {@code rmnet0}, and
     * {@code ConnectivityService} wipes {@code net.dns1/2} and {@code netd} whenever {@code wlan0}
     * toggles. Re-seeds {@code rmnet0}'s carrier DNS in {@code netd} (with KitKat-safe {@code " "}
     * domain quoting), publishes {@code /data/hmgapi/public/cell-dns.txt}, and restores
     * {@code net.dns1/2} when tearing down {@code wlan0}.
     */
    public static void restoreCellularResolver(boolean updateNetDnsProps) {
        List<String> dns = resolveCellularDnsServers();
        String cd1 = dns.size() >= 1 ? dns.get(0) : null;
        String cd2 = dns.size() >= 2 ? dns.get(1) : null;
        if (cd1 != null) {
            if (cd2 != null && !cd2.equals(cd1)) {
                execCode("ndc", "resolver", "setifdns", "rmnet0", NDC_EMPTY_DOMAINS, cd1, cd2);
            } else {
                execCode("ndc", "resolver", "setifdns", "rmnet0", NDC_EMPTY_DOMAINS, cd1);
            }
            writePublicCellDnsQuietly(cd1, cd2);
            if (updateNetDnsProps) {
                execCode("setprop", "net.dns1", cd1);
                if (cd2 != null && !cd2.equals(cd1)) {
                    execCode("setprop", "net.dns2", cd2);
                }
            }
        }
        execCode("ndc", "resolver", "setdefaultif", "rmnet0");
    }

    static List<String> resolveCellularDnsServers() {
        Set<String> out = new LinkedHashSet<String>();
        for (String p : new String[] { "dhcp.rmnet0.dns1", "net.rmnet0.dns1", "dhcp.rmnet0.dns2", "net.rmnet0.dns2" }) {
            String v = validProp(p);
            if (v != null) out.add(v);
        }
        // Harvest /32 gateway host routes on rmnet* from /proc/net/route (or ip route show dev rmnet0),
        // ordering RFC1918 / CGNAT carrier DNS servers ahead of public requestRouteToHost endpoints.
        List<String> privHostRoutes = new ArrayList<String>(4);
        List<String> pubHostRoutes = new ArrayList<String>(4);
        String procRoutePath = System.getenv("HMGAPI_PROCROUTE");
        if ((procRoutePath != null && !procRoutePath.isEmpty()) || !isHostTestMode()) {
            java.io.File pr = new java.io.File(
                    (procRoutePath != null && !procRoutePath.isEmpty()) ? procRoutePath : "/proc/net/route");
            collectRmnetHostRoutesFromProc(pr, privHostRoutes, pubHostRoutes);
        }
        String rmnetRoutes = execOut("ip", "route", "show", "dev", "rmnet0");
        if (!rmnetRoutes.isEmpty()) {
            for (String line : rmnetRoutes.split("\n")) {
                String t = line.trim();
                if (t.isEmpty()) continue;
                String[] parts = t.split("\\s+");
                if (parts.length >= 3 && "via".equals(parts[1]) && !"default".equals(parts[0])) {
                    String candidate = parts[0].endsWith("/32")
                            ? parts[0].substring(0, parts[0].length() - 3)
                            : parts[0];
                    if (candidate.indexOf('/') < 0 && validIpv4(candidate)) {
                        if (isPrivateOrCgnatIpv4(candidate)) {
                            if (!privHostRoutes.contains(candidate)) privHostRoutes.add(candidate);
                        } else {
                            if (!pubHostRoutes.contains(candidate)) pubHostRoutes.add(candidate);
                        }
                    }
                }
            }
        }
        out.addAll(privHostRoutes);
        out.addAll(pubHostRoutes);
        if (out.isEmpty()) {
            readSavedCellDnsQuietly(out);
        }
        return new ArrayList<String>(out);
    }

    public synchronized void routeDown() {
        setAdbOverWifi(false, "", false);
        guardClientWlanEgress(false);
        String srcPrio = String.valueOf(HOME_SOURCE_PRIO);
        for (int i = 0; i < 4; i++) {
            if (execCode("ip", "rule", "del", "priority", srcPrio) != 0) break;
        }
        activeSourceRuleIp = "";
        execCode("ip", "route", "flush", "table", String.valueOf(TABLE));
        execCode("iptables", "-t", "nat", "-F", "HMGAPI_HOMEDNS");
        clearDnsHostRoutes();
        restoreCellularResolver(true);
        activeLeaseSignature = "";
        activeAppliedSignature = "";
        java.io.File lf = new java.io.File("/data/hmgapi/wifi/lease");
        if (lf.isFile()) lf.delete();
    }

    /**
     * Guards {@code wlan0} egress in {@code mangle POSTROUTING} ({@link #CHAIN_HOMEWLAN}) while
     * station Wi-Fi is active (including the initial DHCP window before {@link #routeUp} moves
     * {@code wlan0}'s default route out of the {@code main} table into {@code table 95}).
     *
     * <p>Allows all local/private/CGNAT/multicast/broadcast LAN subnets, DHCP, Wireless ADB
     * ({@code :5555}), core system/root/shell/wifi/dhcp UIDs, {@code 0x2951} marked packets,
     * {@code gid 2951} Home Wi-Fi mod services, and registered HMG-API mod app UIDs, while
     * dropping opportunistic WAN checks from non-HMG-API third-party apps (e.g. {@code com.nemesis.manager}
     * {@code UpdateService}). Removed cleanly whenever client Wi-Fi stops or Projection SoftAP resumes.</p>
     */
    public synchronized void guardClientWlanEgress(boolean enable) {
        if (!enable) {
            activeWlanGuardSig = "";
            if (execCode("iptables", "-t", "mangle", "-S", CHAIN_HOMEWLAN) == 0) {
                for (int i = 0; i < 4; i++) {
                    if (execCode("iptables", "-t", "mangle", "-D", "POSTROUTING",
                            "-o", IFACE, "-j", CHAIN_HOMEWLAN) != 0) {
                        break;
                    }
                }
                execCode("iptables", "-t", "mangle", "-F", CHAIN_HOMEWLAN);
                execCode("iptables", "-t", "mangle", "-X", CHAIN_HOMEWLAN);
            }
            return;
        }

        List<String> modUids = resolveRegisteredHmgApiModUids();
        StringBuilder sigSb = new StringBuilder("up");
        for (int i = 0; i < modUids.size(); i++) {
            sigSb.append(',').append(modUids.get(i));
        }
        String sig = sigSb.toString();
        boolean jumpPresent = execCode("iptables", "-t", "mangle", "-C", "POSTROUTING",
                "-o", IFACE, "-j", CHAIN_HOMEWLAN) == 0;
        if (jumpPresent && sig.equals(activeWlanGuardSig)) {
            return;
        }

        execCode("iptables", "-t", "mangle", "-N", CHAIN_HOMEWLAN);
        execCode("iptables", "-t", "mangle", "-F", CHAIN_HOMEWLAN);
        for (String lanCidr : new String[] {
                "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "100.64.0.0/10",
                "169.254.0.0/16", "224.0.0.0/4", "255.255.255.255/32" }) {
            execCode("iptables", "-t", "mangle", "-A", CHAIN_HOMEWLAN, "-d", lanCidr, "-j", "ACCEPT");
        }
        execCode("iptables", "-t", "mangle", "-A", CHAIN_HOMEWLAN, "-p", "udp", "--dport", "67:68", "-j", "ACCEPT");
        execCode("iptables", "-t", "mangle", "-A", CHAIN_HOMEWLAN, "-p", "tcp", "--sport", String.valueOf(ADB_PORT), "-j", "ACCEPT");
        execCode("iptables", "-t", "mangle", "-A", CHAIN_HOMEWLAN, "-m", "mark", "--mark", HOME_MARK_HEX, "-j", "ACCEPT");
        execCode("iptables", "-t", "mangle", "-A", CHAIN_HOMEWLAN, "-m", "owner", "--gid-owner", String.valueOf(HOME_GID), "-j", "ACCEPT");
        for (String sysUid : new String[] { "0", "1000", "1010", "1014", "1051", "2000" }) {
            execCode("iptables", "-t", "mangle", "-A", CHAIN_HOMEWLAN, "-m", "owner", "--uid-owner", sysUid, "-j", "ACCEPT");
        }
        for (int i = 0; i < modUids.size(); i++) {
            execCode("iptables", "-t", "mangle", "-A", CHAIN_HOMEWLAN,
                    "-m", "owner", "--uid-owner", modUids.get(i), "-j", "ACCEPT");
        }
        execCode("iptables", "-t", "mangle", "-A", CHAIN_HOMEWLAN, "-j", "DROP");

        if (!jumpPresent) {
            execCode("iptables", "-t", "mangle", "-A", "POSTROUTING", "-o", IFACE, "-j", CHAIN_HOMEWLAN);
        }
        activeWlanGuardSig = sig;
    }

    static List<String> resolveRegisteredHmgApiModUids() {
        Set<String> pkgs = new LinkedHashSet<String>();
        String rootEnv = System.getenv("HMGAPI_ROOT");
        String rootPrefix = (rootEnv != null && !rootEnv.isEmpty()) ? rootEnv : "";
        java.io.File appsTxt = new java.io.File(rootPrefix + "/data/hmgapi/state/apps.txt");
        if (appsTxt.isFile()) {
            try {
                for (String line : HomeWifiStore.readText(appsTxt).split("\n")) {
                    String t = line.trim();
                    if (t.isEmpty()) continue;
                    int sp = t.indexOf(' ');
                    String pkg = (sp > 0 ? t.substring(0, sp) : t).trim();
                    if (!pkg.isEmpty()) pkgs.add(pkg);
                }
            } catch (Exception ignored) {
            }
        }
        if (pkgs.isEmpty()) return new ArrayList<String>(0);

        String pkgListEnv = System.getenv("HMGAPI_PACKAGES");
        java.io.File pkgList = new java.io.File(
                (pkgListEnv != null && !pkgListEnv.isEmpty()) ? pkgListEnv : (rootPrefix + "/data/system/packages.list"));
        Set<String> uids = new LinkedHashSet<String>();
        if (pkgList.isFile()) {
            try {
                for (String line : HomeWifiStore.readText(pkgList).split("\n")) {
                    String t = line.trim();
                    if (t.isEmpty()) continue;
                    String[] parts = t.split("\\s+");
                    if (parts.length >= 2 && pkgs.contains(parts[0]) && parts[1].matches("[0-9]+")) {
                        uids.add(parts[1]);
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return new ArrayList<String>(uids);
    }

    /**
     * Enables or disables ADB over TCP (:5555) on Home Wi-Fi (wlan0):
     *   1. Never touches persist.service.adb.tcp.enable (which breaks CarPlay/AA eth0 DHCP on Gen5W)
     *      or persist.adb.tcp.port; uses only volatile service.adb.tcp.port=5555.
     *   2. Installs HMGAPI_HOMEADB (-i wlan0 -p tcp --dport 5555 -j ACCEPT) at the top of INPUT,
     *      satisfying net.sh's harmless() check so net.sh never removes or fights with it.
     *   3. Installs ip rule priority 906 from <wlanIp>/32 table 95 so adbd replies reach clients on
     *      other home VLANs/VPNs via wlan0's gateway without affecting unbound rmnet0 sockets.
     */
    public synchronized boolean setAdbOverWifi(boolean enable, String wlanIp, boolean deferTeardown) {
        if (enable && validIpv4(wlanIp)) {
            synchronized (adbdLock) {
                desiredAdbTcp = true;
            }
            String portStr = String.valueOf(ADB_PORT);
            String prioStr = String.valueOf(ADB_SOURCE_PRIO);
            if (!wlanIp.equals(activeAdbIp) || !hasIpRulePriority(ADB_SOURCE_PRIO)) {
                for (int i = 0; i < 4; i++) {
                    if (execCode("ip", "rule", "del", "priority", prioStr) != 0) break;
                }
                execCode("ip", "rule", "add", "priority", prioStr,
                        "from", wlanIp + "/32", "table", String.valueOf(TABLE));
            }
            if (!wlanIp.equals(activeAdbIp)
                    || execCode("iptables", "-C", CHAIN_HOMEADB,
                            "-i", IFACE, "-p", "tcp", "--dport", portStr, "-j", "ACCEPT") != 0) {
                execCode("iptables", "-N", CHAIN_HOMEADB);
                execCode("iptables", "-F", CHAIN_HOMEADB);
                execCode("iptables", "-A", CHAIN_HOMEADB,
                        "-i", IFACE, "-p", "tcp", "--dport", portStr, "-j", "ACCEPT");
            }
            if (!isHomeAdbJumpHealthy()) {
                for (int i = 0; i < 4; i++) {
                    if (execCode("iptables", "-D", "INPUT", "-j", CHAIN_HOMEADB) != 0) break;
                }
                execCode("iptables", "-I", "INPUT", "1", "-j", CHAIN_HOMEADB);
            }
            String svcPort = execOut("getprop", "service.adb.tcp.port").trim();
            String persistPort = execOut("getprop", "persist.adb.tcp.port").trim();
            boolean alreadyListening = portStr.equals(svcPort)
                    || (svcPort.isEmpty() && portStr.equals(persistPort));
            if (!alreadyListening) {
                execCode("setprop", "service.adb.tcp.port", portStr);
                scheduleAdbdTransition(true, 0L);
            }
            activeAdbIp = wlanIp;
            return true;
        }

        synchronized (adbdLock) {
            desiredAdbTcp = false;
        }
        activeAdbIp = "";
        if (deferTeardown && !isHostTestMode()) {
            scheduleAdbdTransition(false, 220L);
            return false;
        }
        removeHomeAdbFirewallAndRule();
        teardownVolatileAdbPropertyAndBounce(true);
        return false;
    }

    public void awaitPendingAdbTransition(long timeoutMs) {
        Thread t;
        synchronized (adbdLock) {
            t = pendingAdbThread;
        }
        if (t != null && t.isAlive()) {
            try {
                t.join(Math.max(100L, timeoutMs));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static void removeHomeAdbFirewallAndRule() {
        if (execCode("iptables", "-S", CHAIN_HOMEADB) == 0) {
            for (int i = 0; i < 4; i++) {
                if (execCode("iptables", "-D", "INPUT", "-j", CHAIN_HOMEADB) != 0) break;
            }
            execCode("iptables", "-F", CHAIN_HOMEADB);
            execCode("iptables", "-X", CHAIN_HOMEADB);
        }
        String prioStr = String.valueOf(ADB_SOURCE_PRIO);
        for (int i = 0; i < 4; i++) {
            if (execCode("ip", "rule", "del", "priority", prioStr) != 0) break;
        }
    }

    private void teardownVolatileAdbPropertyAndBounce(boolean asyncBounce) {
        String portStr = String.valueOf(ADB_PORT);
        String svcPort = execOut("getprop", "service.adb.tcp.port").trim();
        if (!portStr.equals(svcPort)) {
            return;
        }
        String persistPort = execOut("getprop", "persist.adb.tcp.port").trim();
        if (portStr.equals(persistPort)) {
            // Preserve permanent hotspot ADB configured by Open-HMG/hmgapi-adb without dropping adbd
            execCode("setprop", "service.adb.tcp.port", "");
            return;
        }
        execCode("setprop", "service.adb.tcp.port", "-1");
        if (asyncBounce && !isHostTestMode()) {
            scheduleAdbdTransition(false, 0L);
        } else {
            bounceAdbdNow(false);
        }
    }

    private void scheduleAdbdTransition(final boolean targetTcpOn, final long initialDelayMs) {
        if (isHostTestMode()) {
            if (!targetTcpOn && initialDelayMs > 0L) {
                removeHomeAdbFirewallAndRule();
                teardownVolatileAdbPropertyAndBounce(false);
            } else {
                bounceAdbdNow(targetTcpOn);
            }
            return;
        }
        Thread worker = new Thread("homewifi-adbd") {
            @Override
            public void run() {
                if (initialDelayMs > 0L) {
                    try {
                        Thread.sleep(initialDelayMs);
                    } catch (InterruptedException ignored) {
                        return;
                    }
                    synchronized (adbdLock) {
                        if (desiredAdbTcp != targetTcpOn) return;
                    }
                    if (!targetTcpOn) {
                        synchronized (HomeWifiRouter.this) {
                            synchronized (adbdLock) {
                                if (desiredAdbTcp) return;
                            }
                            removeHomeAdbFirewallAndRule();
                        }
                        String portStr = String.valueOf(ADB_PORT);
                        String svcPort = execOut("getprop", "service.adb.tcp.port").trim();
                        if (!portStr.equals(svcPort)) return;
                        String persistPort = execOut("getprop", "persist.adb.tcp.port").trim();
                        if (portStr.equals(persistPort)) {
                            execCode("setprop", "service.adb.tcp.port", "");
                            return;
                        }
                        execCode("setprop", "service.adb.tcp.port", "-1");
                    }
                }
                bounceAdbdNow(targetTcpOn);
            }
        };
        worker.setDaemon(true);
        synchronized (adbdLock) {
            pendingAdbThread = worker;
        }
        worker.start();
    }

    private void bounceAdbdNow(boolean expectTcpOn) {
        synchronized (adbdLock) {
            if (desiredAdbTcp != expectTcpOn) return;
            execCode("setprop", "ctl.stop", "adbd");
            if (!isHostTestMode()) {
                try {
                    Thread.sleep(ADBD_BOUNCE_SLEEP_MS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
            // Ensure service.adb.tcp.port matches the latest desired state before starting adbd
            if (desiredAdbTcp) {
                execCode("setprop", "service.adb.tcp.port", String.valueOf(ADB_PORT));
            }
            execCode("setprop", "ctl.start", "adbd");
        }
    }

    private static boolean isHostTestMode() {
        String fw = System.getenv("FW");
        return fw != null && !fw.isEmpty();
    }

    private static boolean hasIpRulePriority(int prio) {
        String prefix = prio + ":";
        String out = execOut("ip", "rule", "show");
        for (String line : out.split("\n")) {
            if (line.trim().startsWith(prefix)) return true;
        }
        return false;
    }

    private static boolean isHomeAdbJumpHealthy() {
        ProcResult r = runBounded("iptables", "-S", "INPUT");
        if (r.code != 0) return false;
        for (String line : r.output.split("\n")) {
            String t = line.trim();
            if (!t.startsWith("-A INPUT ")) continue;
            if (("-A INPUT -j " + CHAIN_HOMEADB).equals(t)) {
                return true;
            }
            if (t.startsWith("-A INPUT -j HMGAPI_")) {
                continue;
            }
            return false;
        }
        return false;
    }

    private static void writeSystemLeaseQuietly(String gw, String d1, String d2, String ip) {
        try {
            java.io.File dir = new java.io.File("/data/hmgapi/wifi");
            if (!dir.isDirectory()) return;
            java.io.File tmp = new java.io.File(dir, ".lease.tmp");
            java.io.File lf = new java.io.File(dir, "lease");
            String line = (gw == null ? "" : gw) + " " + (d1 == null ? "" : d1)
                    + (d2 != null && !d2.isEmpty() ? (" " + d2) : "")
                    + (ip != null && !ip.isEmpty() ? (" " + ip) : "") + "\n";
            java.io.FileOutputStream out = new java.io.FileOutputStream(tmp);
            try {
                out.write(line.getBytes(StandardCharsets.UTF_8));
            } finally {
                out.close();
            }
            tmp.setReadable(false, false);
            tmp.setWritable(false, false);
            tmp.setReadable(true, true);
            tmp.setWritable(true, true);
            tmp.renameTo(lf);
        } catch (Exception ignored) {
        }
    }

    private void clearDnsHostRoutes() {
        for (String r : activeDnsHostRoutes) {
            execCode("ip", "route", "del", r, "dev", IFACE);
        }
        activeDnsHostRoutes.clear();
    }

    static void collectRmnetHostRoutesFromProc(java.io.File procRoute, List<String> privOut, List<String> pubOut) {
        if (procRoute == null || !procRoute.isFile()) return;
        java.io.FileInputStream in = null;
        try {
            in = new java.io.FileInputStream(procRoute);
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[1024];
            for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
            String text = b.toString(StandardCharsets.UTF_8.name());
            for (String line : text.split("\n")) {
                String t = line.trim();
                if (t.isEmpty() || t.startsWith("Iface")) continue;
                String[] cols = t.split("\\s+");
                if (cols.length < 8 || !cols[0].startsWith("rmnet")) continue;
                String destHex = cols[1];
                String gwHex = cols[2];
                String flagsHex = cols[3];
                String maskHex = cols[7];
                if ("00000000".equals(destHex) || "00000000".equals(gwHex) || !"FFFFFFFF".equalsIgnoreCase(maskHex)) {
                    continue;
                }
                int flags;
                try {
                    flags = Integer.parseInt(flagsHex, 16);
                } catch (NumberFormatException e) {
                    continue;
                }
                if ((flags & 0x3) != 0x3) continue; // RTF_UP | RTF_GATEWAY
                String ip = decodeLittleEndianHexIpv4(destHex);
                if (!validIpv4(ip)) continue;
                if (isPrivateOrCgnatIpv4(ip)) {
                    if (!privOut.contains(ip)) privOut.add(ip);
                } else {
                    if (!pubOut.contains(ip)) pubOut.add(ip);
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (in != null) {
                try { in.close(); } catch (Exception ignored) {}
            }
        }
    }

    static String decodeLittleEndianHexIpv4(String hex) {
        if (hex == null || hex.length() != 8) return null;
        try {
            int b4 = Integer.parseInt(hex.substring(0, 2), 16);
            int b3 = Integer.parseInt(hex.substring(2, 4), 16);
            int b2 = Integer.parseInt(hex.substring(4, 6), 16);
            int b1 = Integer.parseInt(hex.substring(6, 8), 16);
            return b1 + "." + b2 + "." + b3 + "." + b4;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static boolean isPrivateOrCgnatIpv4(String ip) {
        if (!validIpv4(ip)) return false;
        String[] parts = ip.split("\\.");
        int o1 = Integer.parseInt(parts[0]);
        int o2 = Integer.parseInt(parts[1]);
        if (o1 == 10) return true;
        if (o1 == 172 && o2 >= 16 && o2 <= 31) return true;
        if (o1 == 192 && o2 == 168) return true;
        return o1 == 100 && o2 >= 64 && o2 <= 127;
    }

    private static java.io.File resolvePublicCellDnsFile() {
        String fw = System.getenv("FW");
        if (fw != null && !fw.isEmpty()) {
            return new java.io.File(fw, "cell-dns.txt");
        }
        return new java.io.File("/data/hmgapi/public/cell-dns.txt");
    }

    private static void writePublicCellDnsQuietly(String cd1, String cd2) {
        try {
            java.io.File target = resolvePublicCellDnsFile();
            java.io.File dir = target.getParentFile();
            if (dir == null || !dir.isDirectory()) return;
            java.io.File tmp = new java.io.File(dir, ".cell-dns.tmp");
            String text = cd1 + (cd2 != null && !cd2.isEmpty() && !cd2.equals(cd1) ? ("\n" + cd2) : "") + "\n";
            java.io.FileOutputStream out = new java.io.FileOutputStream(tmp);
            try {
                out.write(text.getBytes(StandardCharsets.UTF_8));
            } finally {
                out.close();
            }
            tmp.setReadable(true, false);
            tmp.setWritable(false, false);
            tmp.setWritable(true, true);
            tmp.renameTo(target);
        } catch (Exception ignored) {
        }
    }

    private static void readSavedCellDnsQuietly(Set<String> out) {
        java.io.File f = resolvePublicCellDnsFile();
        if (!f.isFile()) return;
        java.io.FileInputStream in = null;
        try {
            in = new java.io.FileInputStream(f);
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[256];
            for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
            for (String line : b.toString(StandardCharsets.UTF_8.name()).split("\n")) {
                String v = line.trim();
                if (validIpv4(v)) out.add(v);
            }
        } catch (Exception ignored) {
        } finally {
            if (in != null) {
                try { in.close(); } catch (Exception ignored) {}
            }
        }
    }

    private static String validProp(String prop) {
        String v = execOut("getprop", prop).trim();
        return validIpv4(v) ? v : null;
    }

    public static boolean validIpv4(String s) {
        if (s == null || s.isEmpty() || "0.0.0.0".equals(s)) return false;
        String[] parts = s.split("\\.");
        if (parts.length != 4) return false;
        try {
            for (String p : parts) {
                int n = Integer.parseInt(p);
                if (n < 0 || n > 255) return false;
            }
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static final class ProcResult {
        final int code;
        final String output;
        ProcResult(int code, String output) {
            this.code = code;
            this.output = output;
        }
    }

    private static ProcResult runBounded(String... cmd) {
        return runBounded(EXEC_TIMEOUT_MS, cmd);
    }

    private static ProcResult runBounded(long timeoutMs, String... cmd) {
        Process p = null;
        try {
            p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            final InputStream in = p.getInputStream();
            final ByteArrayOutputStream b = new ByteArrayOutputStream();
            Thread reader = new Thread("homewifi-exec") {
                @Override
                public void run() {
                    byte[] buf = new byte[512];
                    try {
                        for (int n; (n = in.read(buf)) > 0; ) {
                            b.write(buf, 0, n);
                        }
                    } catch (Exception ignored) {
                    } finally {
                        try { in.close(); } catch (Exception ignored) {}
                    }
                }
            };
            reader.setDaemon(true);
            reader.start();

            long deadline = System.currentTimeMillis() + Math.max(250L, timeoutMs);
            Integer exitCode = null;
            while (System.currentTimeMillis() < deadline) {
                try {
                    exitCode = Integer.valueOf(p.exitValue());
                    break;
                } catch (IllegalThreadStateException running) {
                    Thread.sleep(20L);
                }
            }
            if (exitCode == null) {
                p.destroy();
                reader.join(150L);
                return new ProcResult(-1, "");
            }
            reader.join(300L);
            return new ProcResult(exitCode.intValue(), b.toString(StandardCharsets.UTF_8.name()));
        } catch (Exception e) {
            if (p != null) {
                try { p.destroy(); } catch (Exception ignored) {}
            }
            return new ProcResult(-1, "");
        }
    }

    /**
     * Probes bidirectional LAN reachability from {@code localIp} to {@code gatewayIp} over
     * {@code wlan0} (source-bound to {@code localIp} so kernel policy rule {@code 904} routes via
     * table {@code 95}). Tries a single ICMP echo first, then falls back to a source-bound TCP
     * connect to port 53 (DNS) where either a SYN-ACK or a TCP RST ({@code ECONNREFUSED}) proves
     * the gateway replied over the RF link. Fails open ({@code true}) when either address is
     * missing or invalid.
     */
    public static boolean probeGateway(String localIp, String gatewayIp, int timeoutMs) {
        if (!validIpv4(localIp) || !validIpv4(gatewayIp)) {
            return true;
        }
        int clampedMs = Math.max(500, Math.min(5000, timeoutMs));
        int waitSec = Math.max(1, (clampedMs + 999) / 1000);
        String pingBin = new File("/system/bin/ping").isFile() ? "/system/bin/ping" : "ping";
        ProcResult r = runBounded(clampedMs + 800L, pingBin, "-c", "1", "-W", String.valueOf(waitSec),
                "-I", localIp, gatewayIp);
        if (r.code == 0) {
            return true;
        }
        return probeGatewayTcp(localIp, gatewayIp, 53, clampedMs);
    }

    static boolean probeGatewayTcp(String localIp, String gatewayIp, int port, int timeoutMs) {
        Socket s = null;
        try {
            s = new Socket();
            s.bind(new InetSocketAddress(InetAddress.getByName(localIp), 0));
            s.connect(new InetSocketAddress(InetAddress.getByName(gatewayIp), port), timeoutMs);
            return true;
        } catch (ConnectException ce) {
            String m = ce.getMessage();
            String low = m == null ? "" : m.toLowerCase(Locale.US);
            // ECONNREFUSED means the gateway received our SYN and returned a live TCP RST over wlan0
            return !low.contains("unreachable") && !low.contains("no route");
        } catch (Exception ignored) {
            return false;
        } finally {
            if (s != null) {
                try { s.close(); } catch (Exception ignored) {}
            }
        }
    }

    private static int execCode(String... cmd) {
        return runBounded(cmd).code;
    }

    private static String execOut(String... cmd) {
        return runBounded(cmd).output;
    }
}
