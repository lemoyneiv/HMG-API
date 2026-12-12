package hmgapi.engine;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Home Wi-Fi, and mods kept off the car's cellular link.
 *
 * Cellular: no mod's traffic goes over the car's cellular link (rmnet), DNS included. Its
 * apps (by uid) and its services (by group: hmgapid runs them with SERVICE_GID or
 * HOME_GID as their effective group, state/service-gids.txt) are refused there by the
 * network keeper (net.sh, chain HMGAPI_CELL), and their apps' DNS goes through wlan0 in
 * netd, which has no servers unless home Wi-Fi is up. The owner can let one mod use
 * cellular, at their own risk (hmgapi.json overrides.allow_cellular).
 *
 * Home Wi-Fi (the HMG-API app's switch, settings/allow/home_wifi, or hmgapi.json "home_wifi": true;
 * off by default): while the car is parked (car events), the keeper turns the projection hotspot
 * off and the car's own Wi-Fi client on (the stock client feature, android.hardware.wifi, is part of
 * the base state, BaseState, and comes on with the switch where that's off: one file, a restart),
 * which joins the networks in Android's own Wi-Fi config
 * (the HMG-API app adds and forgets them through hmgapid wifi). When the car is on again, the
 * client goes off and the hotspot comes back as it was. A client next to the hotspot (a second
 * interface) didn't hold up on the US EV6's driver (2026-11-18), the stock path does. While
 * joined, Android makes Wi-Fi its default; the keeper puts the car's own default route and DNS
 * back on rmnet0 (HKMC's mobile_hipri stays up for that), so only mods that ask ("wifi":
 * {"home": true}) use it: their traffic is marked (MARK) and routed through table TABLE. Home
 * Wi-Fi is the way HMG-API is meant to check for and fetch updates while parked.
 *
 * The projection AP (mod.json "wifi": {"projection": true}): HMG-API brings up the AP wireless
 * CarPlay and Android Auto join (apMode 2) as soon as Android's Wi-Fi service is there, once each
 * boot, before the phone's Bluetooth reconnects. On some builds the stock apps never start it for
 * Android Auto (MQ4PHEV US 260507, #314: PhoneProjection reads APMode.UNKNOWN and never tries
 * again), and they don't look again when it comes up later. Bringing Wi-Fi up is core's job, not a
 * mod's. It's left alone when it's already up (either mode), while a Wi-Fi client is on (the stock
 * one or home Wi-Fi's: they can't run together), and after it's up once: whatever the car does
 * with it later this boot is the car's. The same keeper as home Wi-Fi, which owns the radio.
 */
final class HomeWifi {
    private HomeWifi() {}

    static final int SERVICE_GID = 2950, HOME_GID = 2951, TABLE = 95, PRIORITY = 900;
    static final String MARK = "0x2951", IFACE = "wlan0";
    static final String SCRIPT_PATH = "/data/hmgapi/state/wifi.sh";

    /** mod.json "wifi": {"projection": true} (the hotspot feature comes with it: Engine.wifiAsk) */
    static boolean asksProjection(Map<String, Object> mj) {
        try {
            return mj != null && Engine.wifiAsk(mj.get("wifi"), "projection");
        } catch (IllegalArgumentException e) {
            // Apply reports the bad declaration against the mod. Ignore it when publishing state.
            return false;
        }
    }

    static List<String> projection(Map<String, Map<String, Object>> json, Set<String> on) {
        List<String> out = new ArrayList<String>();
        for (String id : on) if (asksProjection(json.get(id))) out.add(id);
        return out;
    }

    /** the owner's switch: the HMG-API app (settings/allow/home_wifi), or hmgapi.json "home_wifi" */
    static boolean on(Engine e) {
        return new File(e.data, "settings/allow/home_wifi").isFile() || (e.hmgapi != null && Boolean.TRUE.equals(e.hmgapi.get("home_wifi")));
    }

    @SuppressWarnings("unchecked")
    static List<Object> allowed(Map<String, Object> hmgapi) {
        Object ov = hmgapi == null ? null : hmgapi.get("overrides");
        Object l = ov instanceof Map ? ((Map<String, Object>) ov).get("allow_cellular") : null;
        return l instanceof List ? (List<Object>) l : new ArrayList<Object>();
    }

    /** mod.json "wifi": {"home": true} */
    @SuppressWarnings("unchecked")
    static boolean asks(Map<String, Object> mj) {
        Object w = mj == null ? null : mj.get("wifi");
        return w instanceof Map && Boolean.TRUE.equals(((Map<String, Object>) w).get("home"));
    }

    /** what each enabled mod gets: "home", "block" or "allow" */
    static Map<String, String> modes(Engine e, Map<String, Map<String, Object>> json, Set<String> on) {
        Map<String, String> out = new LinkedHashMap<String, String>();
        List<Object> allow = allowed(e.hmgapi);
        boolean home = on(e);
        for (String id : on) {
            if (allow.contains(id)) out.put(id, "allow");
            else out.put(id, home && asks(json.get(id)) ? "home" : "block");
        }
        return out;
    }

    /**
     * state/mods-net.txt (the network keeper's "mods" lines) and state/service-gids.txt
     * (hmgapid: each mod's services' group); true when the network keeper has to run for it.
     */
    static boolean publish(Engine e, Map<String, Map<String, Object>> json, Set<String> on) throws Exception {
        Map<String, String> modes = modes(e, json, on);
        StringBuilder net = new StringBuilder(), gids = new StringBuilder();
        boolean home = on(e);
        for (Map.Entry<String, String> m : modes.entrySet()) {
            String id = m.getKey(), mode = m.getValue();
            net.append(mode).append(' ').append(id).append('\n');
            gids.append(id).append(' ').append("allow".equals(mode) ? 0 : "home".equals(mode) ? HOME_GID : SERVICE_GID).append('\n');
            if ("allow".equals(mode)) {
                e.out.add("WARNING: " + id + ": may use the car's cellular link (overrides.allow_cellular): at your own risk, as its"
                        + " traffic and DNS lookups then go over the car's mobile data");
            } else if (!home && asks(json.get(id))) {
                e.out.add("note     " + id + ": asks for home Wi-Fi, which is off (HMG-API settings): it has no internet until it's on");
            }
        }
        if (home) net.append("homewifi on\n");
        ModRuntime.writeIfChanged(new File(e.stateDir, "mods-net.txt"), net.toString());
        ModRuntime.writeIfChanged(new File(e.stateDir, "service-gids.txt"), gids.toString());
        return net.length() > 0 || new File(e.stateDir, "mods-net.applied").isFile();
    }

    /**
     * the Wi-Fi keeper's services.txt line, or null when neither home Wi-Fi nor the projection AP is
     * wanted (its script and state/wifi.txt written: "home", "projection <mod>" lines). From boot:
     * the projection AP has to be up before the phone's Bluetooth reconnects.
     */
    static String service(Engine e, Map<String, Map<String, Object>> json, Set<String> on) throws Exception {
        File script = new File(e.stateDir, "wifi.sh");
        List<String> proj = projection(json, on);
        StringBuilder asks = new StringBuilder();
        if (on(e)) asks.append("home\n");
        for (String id : proj) asks.append("projection ").append(id).append('\n');
        ModRuntime.writeIfChanged(new File(e.stateDir, "wifi.txt"), asks.toString());
        if (asks.length() == 0) return null;
        if (!(script.isFile() && Engine.read(script).equals(SCRIPT))) {
            File tmp = new File(e.stateDir, ".wifi.sh.tmp");
            Engine.write(tmp, SCRIPT);
            if (!tmp.renameTo(script)) throw new java.io.IOException("can't write wifi.sh");
        }
        return "hmgapi wifi root boot yes script " + SCRIPT_PATH + " - " + Integer.toHexString(SCRIPT.hashCode());
    }

    /** the plan's lines */
    static List<String> describe(Engine e, Map<String, Map<String, Object>> json, Set<String> on) {
        List<String> out = new ArrayList<String>();
        boolean home = on(e);
        out.add("home Wi-Fi  " + (home ? "on: while the car is off, the hotspot off and the car's Wi-Fi client on the saved networks" : "off"));
        List<String> proj = projection(json, on);
        for (String id : proj) out.add("wifi     the projection AP up from boot, once each boot, unless a Wi-Fi client is on [" + id + "]");
        for (Map.Entry<String, String> m : modes(e, json, on).entrySet()) {
            String mode = m.getValue();
            out.add("network  " + ("home".equals(mode) ? "home Wi-Fi only (no cellular)" : "allow".equals(mode)
                    ? "may use cellular (overrides.allow_cellular, at your own risk)" : "no cellular" + (asks(json.get(m.getKey())) ? " (home Wi-Fi is off)" : ""))
                    + " [" + m.getKey() + "]");
        }
        return out;
    }

    /**
     * HMG-API's home Wi-Fi keeper, run by hmgapid as root (service "hmgapi wifi") once
     * Android is up; mksh and the unit's toolbox only. hmgapid vehicle reads "parked" and "power"
     * (car events), WifiAp switches the hotspot and the car's own client, hmgapid wpa talks to that
     * client's wpa_supplicant.
     */
    static final String SCRIPT = Network.lines(
        "# HMG-API's home Wi-Fi keeper (written by the engine: hmgapi.engine.HomeWifi). hmgapid runs it",
        "# as root (service \"hmgapi wifi\"). While the car is off (30 s, or parked), the hotspot goes off and",
        "# the car's own Wi-Fi client joins the saved networks; when the car is on, the client goes off and",
        "# the hotspot comes back as it was. While joined, the car's own traffic stays on mobile data; only",
        "# the mods that asked (and HMG-API) go through home Wi-Fi. For mods that ask (\"wifi\": {\"projection\": true}),",
        "# it brings the projection AP (apMode 2) up once each boot, as soon as Android's Wi-Fi service is there.",
        "# What's wanted: $ASKS (\"home\", \"projection <mod>\" lines; the engine writes it).",
        "#   sh wifi.sh                 keep (the service)",
        "#   sh wifi.sh down            the client off, the hotspot back (the uninstaller, home Wi-Fi off)",
        "#   sh wifi.sh now [minutes] | back   home Wi-Fi on request (the car in P; 0: until out of P), and back (hmgapid wifi)",
        "#   sh wifi.sh saved | seen | join <network> | forget <network>   for HMG-API's app (hmgapid wifi);",
        "#                              join's key comes in HMGAPI_WIFI_PSK, never on the command line",
        "set -f",
        "X=${HMGAPI_TEST_ROOT:-}   # off-car tests only",
        "W=$X/data/hmgapi/wifi I=" + IFACE + " T=" + TABLE,
        "NET=$X/data/misc/wifi/wpa_supplicant.conf   # Android's own Wi-Fi config: the saved networks",
        "WPA=$X/data/misc/wifi/sockets/$I            # the car's own client's control socket, while it runs",
        "PUB=$X/data/hmgapi/public/wifi.json",
        "ASKS=$X/data/hmgapi/state/wifi.txt",
        "JAR=/system/framework/hmgapi-hook.jar",
        "nl='",
        "'",
        "tab='\t'",
        "say() { echo \"$(date '+%m-%d %H:%M:%S') $*\"; }",
        "wpa() { hmgapid wpa $WPA \"$1\" 2>/dev/null; }",
        "field() { while IFS== read -r k v; do [ \"$k\" = \"$1\" ] && { echo \"$v\"; return; }; done; }",
        "status() { echo \"{\\\"state\\\": \\\"$1\\\", \\\"rssi\\\": ${2:-0}, \\\"freq\\\": ${3:-0}}\" > $PUB.tmp && chmod 644 $PUB.tmp && mv $PUB.tmp $PUB; }",
        "reading() { hmgapid vehicle \"$1\" 2>/dev/null | while read -r k v; do [ \"$k\" = \"$1\" ] && echo \"$v\"; done; }",
        "tool() { CLASSPATH=$JAR app_process /system/bin hmgapi.engine.WifiAp \"$@\" 2>&1; }",
        "# the car's Wi-Fi library starts the client only if wpa_supplicant_crc32.conf holds the networks",
        "# file's CRC-32 (WifiAp.crc): after every edit here, and before switching the client on. A failure",
        "# is said (the keeper's log; join's and forget's answer): otherwise home Wi-Fi only stays \"searching\"",
        "crc_fix() {",
        "    [ -f $NET ] || return 0",
        "    r=$(tool crc $NET) && return 0",
        "    say \"the car's Wi-Fi checksum not updated, so its Wi-Fi client may not start: $r\"",
        "    return 1",
        "}",
        "TEMPLATE=$X/system/etc/wifi/wpa_supplicant.conf   # what the car's library starts a new config from",
        "boot() { cat $X/proc/sys/kernel/random/boot_id 2>/dev/null; }",
        "wants() { [ -f $ASKS ] && while read -r w rest; do [ \"$w\" = \"$1\" ] && { echo \"${rest:-$w}\"; }; done < $ASKS; }",
        "wifi_svc() { case $(service check wifi 2>/dev/null) in *\": found\"*) true ;; *) false ;; esac; }",
        "",
        "# ---- the saved networks: Android's own config (the network={...} blocks; the rest is left as it is)",
        "ssid_of() { while IFS= read -r l; do case $l in *ssid=\\\"*) l=${l#*ssid=\\\"}; echo \"${l%\\\"}\"; return ;; esac; done; }",
        "saved() {   # each saved network's name",
        "    b=",
        "    [ -f $NET ] && while IFS= read -r l; do",
        "        case $l in network=*) b= ;; esac",
        "        b=\"$b$l$nl\"",
        "        case $l in \"}\") echo \"$b\" | ssid_of ;; esac",
        "    done < $NET",
        "}",
        "without() {   # the config without the network named $1",
        "    b= in= keep=1",
        "    while IFS= read -r l; do",
        "        case $l in network=*) in=1 b= keep=1 ;; esac",
        "        if [ -z \"$in\" ]; then echo \"$l\"; continue; fi",
        "        case $l in *ssid=\\\"*) [ \"$(echo \"$l\" | ssid_of)\" = \"$1\" ] && keep= ;; esac",
        "        b=\"$b$l$nl\"",
        "        case $l in \"}\") [ -n \"$keep\" ] && echo -n \"$b\"; in= b= ;; esac",
        "    done < $NET",
        "}",
        "safe() {   # a name or key that can't break the config: no quotes, backslashes or line breaks",
        "    case $1 in *\\\"*|*\\\\*|*\"$nl\"*) return 1 ;; esac",
        "    return 0",
        "}",
        "client_mode() { [ -f $W/mode ] && [ \"$(cat $W/mode)\" = \"$(boot)\" ]; }",
        "put_net() {   # $1: the new config's text; Android's owner and mode kept",
        "    umask 077",
        "    echo -n \"$1\" > $NET.hmgapi",
        "    chown wifi:wifi $NET.hmgapi 2>/dev/null; chmod 660 $NET.hmgapi",
        "    mv $NET.hmgapi $NET",
        "    crc_fix",
        "}",
        "join() {",
        "    s=$1 k=$HMGAPI_WIFI_PSK",
        "    [ -n \"$s\" ] && [ ${#s} -le 32 ] && safe \"$s\" || { echo \"that network name can't be used\"; return 2; }",
        "    safe \"$k\" || { echo \"that key can't be used (quotes, backslashes)\"; return 2; }",
        "    if [ -n \"$k\" ] && [ ${#k} -lt 8 -o ${#k} -gt 63 ]; then echo \"a Wi-Fi key is 8 to 63 characters\"; return 2; fi",
        "    client_mode && { echo \"home Wi-Fi is on right now (parked): add networks while the car is on\"; return 1; }",
        "    # the text first, then one put_net: with no config yet, the car's own template (as its library",
        "    # does; no printf on the unit), never a file of ours written before put_net sets its owner",
        "    if [ -f $NET ]; then c=$(without \"$s\")",
        "    elif [ -f $TEMPLATE ]; then c=$(cat $TEMPLATE)",
        "    else c=\"ctrl_interface=wlan0${nl}update_config=1\"; fi",
        "    c=\"$c${nl}network={$nl\tssid=\\\"$s\\\"$nl\"",
        "    if [ -n \"$k\" ]; then c=\"$c\tpsk=\\\"$k\\\"$nl\tkey_mgmt=WPA-PSK$nl\"; else c=\"$c\tkey_mgmt=NONE$nl\"; fi",
        "    c=\"$c\tpriority=1$nl}$nl\"",
        "    put_net \"$c\"",
        "    echo \"saved: $s\"",
        "}",
        "forget() {",
        "    client_mode && { echo \"home Wi-Fi is on right now (parked): forget networks while the car is on\"; return 1; }",
        "    [ -f $NET ] || { echo \"forgotten: $1\"; return 0; }",
        "    put_net \"$(without \"$1\")$nl\"",
        "    echo \"forgotten: $1\"",
        "}",
        "seen() {   # the networks home Wi-Fi saw last time it was on: \"<MHz>\\t<dBm>\\t<flags>\\t<name>\"",
        "    cat $W/seen 2>/dev/null",
        "}",
        "",
        "# ---- while joined: the car's own traffic on mobile data, the mods that asked on home Wi-Fi",
        "# table 95 is never empty: while home Wi-Fi isn't up it holds an unreachable default, so traffic",
        "# marked for home Wi-Fi (the mods that asked, HMG-API's own downloads) fails instead of falling",
        "# through to the main table and the car's mobile data",
        "no_route() { [ -n \"$(ip route show table $T 2>/dev/null)\" ] || ip route add unreachable default table $T 2>/dev/null; }",
        "# HMG-API's update check, once each time home Wi-Fi comes up (Catalog: the catalogue, nothing installed",
        "# unless the owner chose that); off with the owner's switch no_update_check",
        "update_check() {",
        "    [ -z \"$X\" ] || { echo \"update check\" >> $W/update-check.test; cp $PUB $W/update-check.pub; return; }",
        "    [ -f /data/hmgapi/settings/allow/no_update_check ] && return",
        "    (hmgapid engine update-check >/dev/null 2>&1 &)",
        "}",
        "route_up() {",
        "    gw=",
        "    for r in $(ip route show dev $I 2>/dev/null | while read -r a b c rest; do [ \"$a\" = default ] && [ \"$b\" = via ] && echo $c; done); do gw=$r; done",
        "    [ -n \"$gw\" ] || gw=$(cat $W/lease 2>/dev/null | while read -r g rest; do echo $g; done)",
        "    [ -n \"$gw\" ] || return 1",
        "    for _ in 1 2 3 4 5 6 7 8; do ip route del default dev $I 2>/dev/null || break; done   # Android's, in main",
        "    ip route replace default via $gw dev $I table $T",
        "    for r in $(ip route show dev $I 2>/dev/null | while read -r n rest; do case $n in (*/*) echo $n ;; esac; done); do",
        "        ip route replace $r dev $I table $T",
        "    done",
        "    d1=$(getprop dhcp.$I.dns1) d2=$(getprop dhcp.$I.dns2)",
        "    [ -n \"$d1\" ] || d1=$gw",
        "    ndc resolver setdefaultif rmnet0 >/dev/null 2>&1   # the car's own lookups: its carrier's DNS, as before",
        "    ndc resolver setifdns $I '' $d1 $d2 >/dev/null 2>&1",
        "    if [ \"$(cat $W/lease 2>/dev/null)\" != \"$gw $d1\" ]; then",
        "        for r in $(cat $W/dnsroutes 2>/dev/null); do ip route del $r dev $I 2>/dev/null; done",
        "        : > $W/dnsroutes",
        "        for d in $d1 $d2; do   # mods' lookups through wlan0 (netd): via the gateway, unless it is the gateway",
        "            [ \"$d\" = \"$gw\" ] && continue",
        "            ip route replace $d/32 via $gw dev $I metric 1000 && echo $d/32 >> $W/dnsroutes",
        "        done",
        "        iptables -t nat -N HMGAPI_HOMEDNS 2>/dev/null; iptables -t nat -F HMGAPI_HOMEDNS",
        "        for p in udp tcp; do iptables -t nat -A HMGAPI_HOMEDNS -m owner --gid-owner " + HOME_GID + " -p $p --dport 53 -j DNAT --to-destination $d1; done",
        "        echo 0 > $LOCALNET 2>/dev/null   # off before the guard goes: 127/8 from wlan0 is never unguarded",
        "        iptables -F HMGAPI_HOMELO 2>/dev/null   # the guard for the new server: lo_guard builds it",
        "        echo \"$gw $d1\" > $W/lease",
        "        say \"home Wi-Fi up: the mods that asked go through it; the car stays on mobile data\"",
        "        fresh=1   # the update check, once wifi.json says up (the engine reads it to see it's online)",
        "    fi",
        "    # checked on every pass, not only when the lease changes: the stock firewall (iptrules) restarting",
        "    # flushes INPUT and can put its own rules first",
        "    iptables -t nat -C OUTPUT -j HMGAPI_HOMEDNS 2>/dev/null || iptables -t nat -I OUTPUT 1 -j HMGAPI_HOMEDNS",
        "    if lo_guard $d1; then echo 1 > $LOCALNET 2>/dev/null; else echo 0 > $LOCALNET 2>/dev/null; fi",
        "}",
        "# A service's resolver (ANDROID_DNS_MODE=local) has no servers in its process on these units, so it",
        "# asks 127.0.0.1:53: HMGAPI_HOMEDNS's DNAT sends that on to the DNS server with the source still",
        "# 127.0.0.1, which the kernel only routes out of (and back in through) wlan0 with route_localnet.",
        "# Masqueraded (HMGAPI_HOMEOUT: marked), so nothing leaves as 127.0.0.1. route_localnet is on only",
        "# while HMGAPI_HOMELO is first in INPUT: for 127.x on wlan0, only the DNS server's answers (source",
        "# $1, port 53; the DNAT is undone after filter INPUT, so they still carry its address) get past it,",
        "# nothing else a home network sends. $1: the DNS server. Built again when missing or not first.",
        "LOCALNET=$X/proc/sys/net/ipv4/conf/$I/route_localnet",
        "lo_rules() {   # $1 the server, $2 -C (check) or -A (add)",
        "    for p in udp tcp; do iptables $2 HMGAPI_HOMELO -i $I -s $1/32 -d 127.0.0.0/8 -p $p --sport 53 -m state --state ESTABLISHED -j RETURN 2>/dev/null || return 1; done",
        "    iptables $2 HMGAPI_HOMELO -i $I -d 127.0.0.0/8 -j DROP 2>/dev/null",
        "}",
        "lo_first() { [ \"$(iptables -S INPUT 2>/dev/null | while read -r a b rest; do [ \"$a\" = -A ] && { echo \"$rest\"; break; }; done)\" = '-j HMGAPI_HOMELO' ]; }",
        "lo_guard() {",
        "    lo_rules $1 -C && lo_first && return 0",
        "    echo 0 > $LOCALNET 2>/dev/null   # while it's rebuilt",
        "    again=; iptables -S HMGAPI_HOMELO >/dev/null 2>&1 && [ -f $W/lo.$1 ] && again=1",
        "    iptables -N HMGAPI_HOMELO 2>/dev/null; iptables -F HMGAPI_HOMELO",
        "    lo_rules $1 -A",
        "    for _ in 1 2 3 4; do iptables -D INPUT -j HMGAPI_HOMELO 2>/dev/null || break; done",
        "    iptables -I INPUT 1 -j HMGAPI_HOMELO",
        "    if lo_rules $1 -C && lo_first; then",
        "        rm -f $W/lo.*; : > $W/lo.$1",
        "        [ -n \"$again\" ] && say \"home Wi-Fi's 127.x guard put back (moved or removed since: the stock firewall reloaded?)\"",
        "        return 0",
        "    fi",
        "    say \"home Wi-Fi's 127.x guard can't be put in: mods' services' lookups stay off (route_localnet off)\"",
        "    return 1",
        "}",
        "route_down() {",
        "    ip route flush table $T 2>/dev/null",
        "    no_route",
        "    echo 0 > $LOCALNET 2>/dev/null",
        "    for _ in 1 2 3 4; do iptables -D INPUT -j HMGAPI_HOMELO 2>/dev/null || break; done",
        "    iptables -F HMGAPI_HOMELO 2>/dev/null; iptables -X HMGAPI_HOMELO 2>/dev/null; rm -f $W/lo.*",
        "    iptables -t nat -F HMGAPI_HOMEDNS 2>/dev/null",
        "    for r in $(cat $W/dnsroutes 2>/dev/null); do ip route del $r dev $I 2>/dev/null; done",
        "    rm -f $W/dnsroutes $W/lease",
        "}",
        "",
        "# ---- switching",
        "client_on() {",
        "    m=$(tool stop | while read -r l; do case $l in ([012]) echo $l ;; esac; done)",
        "    [ \"$m\" = 1 ] || [ \"$m\" = 2 ] || m=2   # the hotspot wasn't on: the projection one when it comes back",
        "    echo $m > $W/apmode",
        "    boot > $W/mode",
        "    crc_fix",
        "    r=$(tool client on)",
        "    if manual && [ \"$pw\" = on ]; then say \"on request: the hotspot off, the car's Wi-Fi client on ($r)\"",
        "    else say \"the car off: the hotspot off, the car's Wi-Fi client on ($r)\"; fi",
        "}",
        "client_off() {",
        "    route_down",
        "    r=$(tool client off)",
        "    m=$(cat $W/apmode 2>/dev/null); [ \"$m\" = 1 ] || m=2",
        "    a=$(tool start $m)",
        "    rm -f $W/mode",
        "    say \"$1: the car's Wi-Fi client off, the hotspot back ($r; $a)\"",
        "}",
        "# the car's own Wi-Fi client, not switched on by HMG-API (its Wi-Fi settings, Tilepad): left alone",
        "stock_client() { ! client_mode && case $(getprop init.svc.wpa_supplicant)$(getprop init.svc.p2p_supplicant) in *running*) true ;; *) false ;; esac; }",
        "",
        "now() { u=0; [ -r $X/proc/uptime ] && read -r u rest < $X/proc/uptime; u=${u%.*}; echo ${u:-0}; }",
        "# home Wi-Fi's moment: the car off (its screen goes dark with it, and the stock apps end projection",
        "# then) for 30 s, or parked (the car events' rule), whichever comes first; a quick off and on again",
        "# (a stop for a moment) doesn't switch anything",
        "off_long() {",
        "    [ \"$p\" = 1 ] && return 0",
        "    case $pw in on|\"\") rm -f $W/offsince; return 1 ;; esac",
        "    t=$(now) b=$(boot)",
        "    [ -f $W/offsince ] && read -r ob ot < $W/offsince && [ \"$ob\" = \"$b\" ] || { echo \"$b $t\" > $W/offsince; return 1; }",
        "    [ $((t - ot)) -ge 30 ]",
        "}",
        "",
        "# on request (the app's \"Connect now\", later HMG-API's updater): until \"back\", out of P, a restart,",
        "# or the time is up (0 minutes: no time limit)",
        "manual() {",
        "    [ -f $W/manual ] && read -r mb mu < $W/manual || return 1",
        "    [ \"$mb\" = \"$(boot)\" ] && { [ \"$mu\" = 0 ] || [ \"$(now)\" -lt \"$mu\" ] 2>/dev/null; } && return 0",
        "    rm -f $W/manual; return 1",
        "}",
        "now_on() {",
        "    m=${1:-30}",
        "    case $m in [0-9]|[0-9][0-9]|[0-9][0-9][0-9]) ;; *) echo \"minutes: 1 to 240, or 0 for no time limit\"; return 2 ;; esac",
        "    [ \"$m\" -le 240 ] || { echo \"minutes: 1 to 240, or 0 for no time limit\"; return 2; }",
        "    [ -n \"$(saved)\" ] || { echo \"no saved networks: add one first\"; return 1; }",
        "    [ \"$(reading gear.park)\" = 1 ] || { echo \"shift to P first: home Wi-Fi turns the car's Wi-Fi for CarPlay and Android Auto off\"; return 1; }",
        "    while case $m in 0?*) true ;; *) false ;; esac; do m=${m#0}; done   # 030 is 30, not octal",
        "    mkdir -p $W",
        "    if [ \"$m\" = 0 ]; then",
        "        echo \"$(boot) 0\" > $W/manual",
        "        echo \"home Wi-Fi on until you shift out of P (wireless CarPlay and Android Auto are off meanwhile)\"",
        "    else",
        "        echo \"$(boot) $(($(now) + m * 60))\" > $W/manual",
        "        echo \"home Wi-Fi on for $m minutes (wireless CarPlay and Android Auto are off meanwhile); it ends sooner if you shift out of P\"",
        "    fi",
        "}",
        "back() {",
        "    rm -f $W/manual",
        "    echo \"back to the car's Wi-Fi within a few seconds\"",
        "}",
        "",
        "# ---- the projection AP: up once each boot (and after a QuickBoot suspend) for the mods that ask;",
        "# then the car's. A mod attaching a phone asks again itself (hmgapi.hook.Wifi.projectionAp).",
        "nap=10 apn=0",
        "ap_keep() {",
        "    mods=$(wants projection)",
        "    [ -n \"$mods\" ] || return 0",
        "    [ \"$(cat $W/ap.boot 2>/dev/null)\" = \"$(boot)\" ] && return 0",
        "    nap=2   # until it's up: the phone's Bluetooth reconnects early",
        "    client_mode && return 0   # home Wi-Fi has the radio: it brings the AP back itself",
        "    if r=$(tool ensure-projection); then   # WifiAp checked the AP and client through Android",
        "        boot > $W/ap.boot; nap=10 apn=0; say \"projection AP: $r (requested by $(echo $mods))\"",
        "    else",
        "        [ \"$(cat $W/ap.fail 2>/dev/null)\" = \"$(boot)\" ] || { boot > $W/ap.fail; say \"projection AP: not up yet, trying again ($r)\"; }",
        "        apn=$((apn + 1))",
        "        [ $apn -lt 30 ] || nap=30   # about a minute of tries, then every 30 s (each try is a Dalvik start)",
        "    fi",
        "}",
        "# QuickBoot: the head unit suspends with the car off and resumes as the same boot. /proc/uptime",
        "# counts the suspended time (as elapsedRealtime does), so a sleep that took far longer than asked",
        "# was a suspend: the projection AP gets checked again, as after a boot.",
        "woke() {",
        "    rm -f $W/ap.boot $W/ap.fail; apn=0",
        "    [ -n \"$(wants projection)\" ] && say \"back from a suspend ($1 s): the projection AP checked again\"",
        "}",
        "",
        "keep() {",
        "    mkdir -p $W",
        "    nap=10",
        "    wifi_svc || { nap=2; return; }   # from boot: Android's Wi-Fi service isn't there yet",
        "    # HMG-API's client from before a restart (Android remembers \"Wi-Fi on\"): the hotspot back first",
        "    if [ -f $W/mode ] && ! client_mode; then",
        "        boot > $W/mode",
        "        client_off \"after a restart while home Wi-Fi was on\"",
        "    fi",
        "    ap_keep",
        "    [ -n \"$(wants home)\" ] || { status off; return; }",
        "    if stock_client; then status stock; return; fi",
        "    pw=$(reading power) p=$(reading parked)",
        "    if client_mode; then",
        "        if [ \"$pw\" = on ]; then",
        "            rm -f $W/offsince",
        "            if manual; then",
        "                if [ \"$(reading gear.park)\" != 1 ]; then rm -f $W/manual; client_off \"out of P\"; status waiting; return; fi",
        "            else",
        "                client_off \"back to the car's Wi-Fi (the car is on)\"; status waiting; return",
        "            fi",
        "        fi",
        "        st=$(wpa STATUS)",
        "        if [ \"$(echo \"$st\" | field wpa_state)\" = COMPLETED ] && route_up; then",
        "            rssi=$(wpa SIGNAL_POLL | field RSSI)",
        "            status up \"$rssi\" \"$(echo \"$st\" | field freq)\"",
        "            [ -z \"$fresh\" ] || { fresh=; update_check; }",
        "        else",
        "            [ -f $W/lease ] && { route_down; say \"home Wi-Fi lost\"; }",
        "            status searching",
        "        fi",
        "        wpa SCAN_RESULTS | while IFS=$tab read -r b f sig fl name; do",
        "            case $f in [0-9]*) [ -n \"$name\" ] && echo \"$f$tab$sig$tab$fl$tab$name\" ;; esac",
        "        done > $W/seen.tmp && [ -s $W/seen.tmp ] && mv $W/seen.tmp $W/seen",
        "        return",
        "    fi",
        "    if off_long || { manual && [ \"$(reading gear.park)\" = 1 ]; }; then",
        "        if [ -n \"$(saved)\" ]; then client_on; status searching; return; fi",
        "        status nonetworks; return",
        "    fi",
        "    status waiting",
        "}",
        "# home Wi-Fi off, the uninstaller, the service stopped: table 95's unreachable default out too (the",
        "# network keeper's fwmark rule goes with home Wi-Fi; until then, marked traffic is still dropped on rmnet)",
        "down() { client_mode && client_off \"home Wi-Fi off\"; route_down; ip route flush table $T 2>/dev/null; status off; }",
        "umask 077",
        "case $1 in",
        "    down) down; exit 0 ;;",
        "    saved) saved; exit 0 ;;",
        "    seen) seen; exit 0 ;;",
        "    now) now_on \"$2\"; exit $? ;;",
        "    back) back; exit 0 ;;",
        "    join) join \"$2\"; exit $? ;;",
        "    forget) forget \"$2\"; exit $? ;;",
        "esac",
        "trap 'down; say stopped; exit 0' TERM   # never left with the hotspot off",
        "no_route",
        "tick() { t0=$(now); sleep $nap; d=$(($(now) - t0)); [ $d -le $((nap + 60)) ] || woke $d; }",
        "while :; do",
        "    keep",
        "    tick",
        "done");
}
