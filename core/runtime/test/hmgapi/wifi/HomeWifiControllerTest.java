package hmgapi.wifi;

import hmgapi.engine.Json;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Deterministic off-car unit and state-machine test suite for HomeWifiController,
 * HomeWifiStore, and WifiSecurity (runs in --fast host mode without Android SDK).
 */
public final class HomeWifiControllerTest {
    private static int checks = 0;
    private static int fails = 0;

    private static void check(String label, Object want, Object got) {
        checks++;
        boolean eq = (want == null) ? (got == null) : want.equals(got);
        if (eq) {
            System.out.println("ok    " + label);
        } else {
            System.out.println("FAIL  " + label + ": wanted [" + want + "], got [" + got + "]");
            fails++;
        }
    }

    private static void checkTrue(String label, boolean cond) {
        check(label, Boolean.TRUE, Boolean.valueOf(cond));
    }

    public static void main(String[] args) throws Exception {
        testSecurityAndDashcamClassification();
        testLegacyWpaSupplicantImport();
        testZeroSavedNetworksInteractiveScanAndLiveConnect();
        testDashcamAutoExcludeAndManualUseToggle();
        testBcmdhdAssociationWatchdogRecovery();
        testWrongPasswordDetectionAndLiveFix();
        testAutoParked30sTimerShiftOutAndRebootRestore();
        testParkedKeepAwakeUnpluggedAndPluggedIn();
        testKeepAwake12vGuardianAndPeerOpenLink();
        testAwayFromHomeAutoSleepAndOpenLinkPrecedence();
        testFlightLogPowerCutAndScrubbing();
        testAdmPreLatchDoorOpenAndSoftApHijackReclaim();
        testAdbOverWifiLifecycleAndScrubbing();
        testLockedCabinIccuPlugLatchAndNoZombieReentry();
        testSlowSoftApDisablingAndRapManualScanHandoff();
        testSilentDelayModeBackgroundWakeFastRelease();
        testDoorWakeSquashedProjectionSoftApRestoredOnIgOn();
        testDriverEntryGraceProjectionPreStartAndBootSoftApSelfHeal();
        testRemoteClimateIgnitionGuardAndTcuWakeClassification();
        testHomeAssistantDelegatedPeerLeaseAndSleepRequest();
        testManualParkScanPowerOffKeepsAdmPreLatchContinuously();
        testDisallowedDashcamContentionDuringFastConnectAndScan();
        testHotspotRoamAssociatingWatchdogAndManualUnwedge();
        testNoBroadcastSelfPolledReconnectAndChargingResilience();
        testDarkStandbyBluetoothCoexDisableAndSoftApOrderedRestore();
        testColdBootSystemReadyAndDoorOpenRefreshEntryGrace();
        testSilentParkedRebootDefersSoftApUntilEntryOrIgOn();
        testGraceGatedAdmExitFallbackAndShutdownSessionGuard();
        testDeferredApResumeDisablesStockBootSoftAp();
        testRemoteStartColdBootEntryGraceAndGuards();
        testDeadLinkGatewayWatchdogAndGuards();
        testRouterWithFakeToolsIfPresent();

        if (fails > 0) {
            System.err.println("FAIL  " + fails + " of " + checks + " HomeWifiController checks failed");
            System.exit(1);
        }
        System.out.println("all " + checks + " HomeWifiController checks passed");
    }

    private static void testSecurityAndDashcamClassification() {
        check("WPA2-CCMP classified cleanly",
                Integer.valueOf(WifiSecurity.SEC_WPA2_CCMP),
                Integer.valueOf(WifiSecurity.classifySecurityMode("[WPA2-PSK-CCMP][ESS]")));
        check("WPA+WPA2 TKIP mixed classified cleanly",
                Integer.valueOf(WifiSecurity.SEC_WPA_MIXED),
                Integer.valueOf(WifiSecurity.classifySecurityMode("[WPA-PSK-CCMP+TKIP][WPA2-PSK-CCMP+TKIP][ESS]")));
        check("Open network classified cleanly",
                Integer.valueOf(WifiSecurity.SEC_OPEN),
                Integer.valueOf(WifiSecurity.classifySecurityMode("[ESS]")));
        check("802.1X Enterprise marked unsupported",
                Integer.valueOf(WifiSecurity.SEC_UNSUPPORTED),
                Integer.valueOf(WifiSecurity.classifySecurityMode("[WPA2-EAP-CCMP][ESS]")));

        checkTrue("FITCAMX SSID detected as dashcam", WifiSecurity.isLikelyDashcamSsid("JsKiaEV6FITCAMX"));
        checkTrue("CAR_CAM SSID detected as dashcam", WifiSecurity.isLikelyDashcamSsid("CAR_CAM_84A1"));
        checkTrue("VIOFO SSID detected as dashcam", WifiSecurity.isLikelyDashcamSsid("VIOFO_A229_5G"));
        checkTrue("Normal home router not flagged as dashcam", !WifiSecurity.isLikelyDashcamSsid("MyHome5G"));

        check("Quotes and backslashes escaped in PSK",
                "\"my\\\"pass\\\\key\"",
                WifiSecurity.formatPreSharedKey("my\"pass\\key"));
        String hex64 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        check("64-hex PSK left unquoted", hex64, WifiSecurity.formatPreSharedKey(hex64));
        checkTrue("Short 7-char password rejected", !WifiSecurity.isValidPassword("1234567", WifiSecurity.SEC_WPA2_CCMP));
    }

    private static void testLegacyWpaSupplicantImport() throws Exception {
        File root = Files.createTempDirectory("hw-legacy").toFile();
        try {
            File wpaDir = new File(root, "data/misc/wifi");
            wpaDir.mkdirs();
            File wpaConf = new File(wpaDir, "wpa_supplicant.conf");
            String legacy = "ctrl_interface=/data/misc/wifi/sockets\nupdate_config=1\n\n"
                    + "network={\n\tssid=\"Willows\"\n\tpsk=\"willows-secret\"\n\tkey_mgmt=WPA-PSK\n}\n"
                    + "network={\n\tssid=\"CAR_CAM_9911\"\n\tpsk=\"12345678\"\n\tkey_mgmt=WPA-PSK\n}\n";
            Files.write(wpaConf.toPath(), legacy.getBytes("UTF-8"));

            HomeWifiStore store = new HomeWifiStore(root);
            store.importLegacyWpaSupplicantIfNeeded(wpaConf);

            HomeWifiStore.Profile home = store.findProfile("Willows");
            HomeWifiStore.Profile cam = store.findProfile("CAR_CAM_9911");
            checkTrue("Legacy home network imported as usable", home != null && home.useForHomeWifi);
            check("Legacy home PSK preserved", "willows-secret", home.psk);
            checkTrue("Legacy dashcam network imported with useForHomeWifi=false", cam != null && !cam.useForHomeWifi);
        } finally {
            deleteRec(root);
        }
    }

    @SuppressWarnings("unchecked")
    private static void testZeroSavedNetworksInteractiveScanAndLiveConnect() throws Exception {
        File root = Files.createTempDirectory("hw-live").toFile();
        try {
            HomeWifiStore store = new HomeWifiStore(root);
            FakeWifiPlatform plat = new FakeWifiPlatform();
            plat.vehicle = new WifiPlatform.VehicleSnapshot("on", false, false);
            HomeWifiController ctl = new HomeWifiController(store, plat);
            ctl.start();

            // Out of Park -> refused cleanly
            HomeWifiController.CmdResult rOutP = ctl.handleCommand(Arrays.asList("scan", "30"));
            check("Scan out of Park refused", Integer.valueOf(1), Integer.valueOf(rOutP.code));
            checkTrue("Clear Park message", rOutP.output.contains("Shift to Park"));

            // Shift to Park with ZERO saved networks -> scan succeeds (no Catch-22!)
            plat.vehicle = new WifiPlatform.VehicleSnapshot("on", false, true);
            HomeWifiController.CmdResult rScan = ctl.handleCommand(Arrays.asList("scan", "30"));
            check("Scan in Park with 0 saved networks allowed", Integer.valueOf(0), Integer.valueOf(rScan.code));
            checkTrue("SoftAP disabled on scan start", !plat.softApActive);

            // Simulate WIFI_AP_STATE_DISABLED -> WIFI_STATE_ENABLED -> SCAN_RESULTS_AVAILABLE
            ctl.onApStateChanged(WifiPlatform.AP_STATE_DISABLED);
            checkTrue("Station hardware requested", plat.wifiState == WifiPlatform.WIFI_STATE_ENABLED);

            plat.scanResults = Arrays.asList(
                    new HomeWifiStore.SeenNetwork("CAR_CAM_001", "aa:11", 2437, -42, "[WPA2-PSK-CCMP][ESS]"),
                    new HomeWifiStore.SeenNetwork("Home5G", "bb:22", 5180, -56, "[WPA2-PSK-CCMP][ESS]"),
                    new HomeWifiStore.SeenNetwork("Home5G", "bb:23", 2412, -68, "[WPA2-PSK-CCMP][ESS]"),
                    new HomeWifiStore.SeenNetwork("GuestOpen", "cc:33", 2462, -64, "[ESS]")
            );
            ctl.onScanResultsAvailable();

            Map<String, Object> st = Json.object(ctl.statusJson());
            check("Phase while scanning with 0 saved profiles", "scanning", st.get("phase"));
            List<Map<String, Object>> nearby = (List<Map<String, Object>>) st.get("nearby");
            check("Deduplicated 4 BSSIDs into 3 SSIDs", Integer.valueOf(3), Integer.valueOf(nearby.size()));
            check("Non-dashcam strongest network sorted first", "Home5G", nearby.get(0).get("ssid"));
            check("Strongest BSSID RSSI kept for Home5G", Long.valueOf(-56), nearby.get(0).get("rssi"));
            check("Dashcam sorted last despite stronger RSSI", "CAR_CAM_001", nearby.get(2).get("ssid"));

            // Tap Connect on Home5G WHILE Home Wi-Fi is active and scanning!
            HomeWifiController.CmdResult rConn = ctl.handleCommand(Arrays.asList("connect", "Home5G", "correct-horse-battery"));
            check("Live connect while active succeeds", Integer.valueOf(0), Integer.valueOf(rConn.code));
            check("Phase moves to connecting", "connecting", Json.object(ctl.statusJson()).get("phase"));
            check("Exact WPA2-CCMP cipher mode configured", "[WPA2-PSK-CCMP][ESS]", plat.lastUpsertCaps);

            // Complete WPA2 handshake + fresh DHCP lease
            int ipInt = ipToInt(192, 168, 1, 42);
            int gwInt = ipToInt(192, 168, 1, 1);
            int dnsInt = ipToInt(1, 1, 1, 1);
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.COMPLETED, plat.lastEnabledNetId, "Home5G", "bb:22",
                    -55, 5180, ipInt, ipInt, gwInt, ipToInt(255, 255, 255, 0), dnsInt, 0);
            ctl.onSupplicantStateChanged(WifiPlatform.SupState.COMPLETED, false);

            Map<String, Object> connSt = Json.object(ctl.statusJson());
            check("Connected phase reached", "connected", connSt.get("phase"));
            check("Connected SSID reported to owner UI", "Home5G", connSt.get("connectedSsid"));
            check("Connected IP reported to owner UI", "192.168.1.42", connSt.get("ip"));
            checkTrue("Split-tunnel table 95 route installed", plat.routeUpCalls > 0);

            // Public wifi.json contract: state=up, rssi=-55, freq=5180, ZERO SSID/PSK!
            String pubJson = HomeWifiStore.readText(new File(root, "data/hmgapi/public/wifi.json")).trim();
            check("Public wifi.json contract", "{\"state\": \"up\", \"rssi\": -55, \"freq\": 5180}", pubJson);
            checkTrue("Public wifi.json never exposes SSID", !pubJson.contains("Home5G"));

            // Forget while active disconnects cleanly without blocking
            HomeWifiController.CmdResult rForget = ctl.handleCommand(Arrays.asList("forget", "Home5G"));
            check("Forget while active succeeds", Integer.valueOf(0), Integer.valueOf(rForget.code));
            checkTrue("Route torn down on forget", plat.routeDownCalls > 0);
        } finally {
            deleteRec(root);
        }
    }

    private static void testDashcamAutoExcludeAndManualUseToggle() throws Exception {
        File root = Files.createTempDirectory("hw-dashcam").toFile();
        try {
            HomeWifiStore store = new HomeWifiStore(root);
            FakeWifiPlatform plat = new FakeWifiPlatform();
            // Pre-populate Android WifiManager with a saved FITCAMX dashcam profile (id=7)
            plat.configured.add(new FakeWifiPlatform.NetEntry(7, "CAR_CAM_FITCAMX", false, true));
            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", true, true); // Parked!

            HomeWifiController ctl = new HomeWifiController(store, plat);
            // Save a normal home network too
            ctl.handleCommand(Arrays.asList("join", "GarageWiFi", "garage-pass-123"));
            ctl.start();
            ctl.onApStateChanged(WifiPlatform.AP_STATE_DISABLED);

            checkTrue("Dashcam profile disabled in WifiManager RAM", plat.disabledInRamIds.contains(Integer.valueOf(7)));
            checkTrue("Dashcam profile NOT deleted from Android WifiManager", !plat.removedIds.contains(Integer.valueOf(7)));
            checkTrue("Dashcam auto-marked useForHomeWifi=false", !store.findProfile("CAR_CAM_FITCAMX").useForHomeWifi);

            // Suppose wpa_supplicant briefly associated with CAR_CAM_FITCAMX anyway -> controller disconnects immediately!
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.COMPLETED, 7, "CAR_CAM_FITCAMX", "aa:bb", -40, 2437, 0, 0, 0, 0, 0, 0);
            int discBefore = plat.disconnectCalls;
            ctl.onSupplicantStateChanged(WifiPlatform.SupState.COMPLETED, false);
            checkTrue("Excluded dashcam connection immediately disconnected", plat.disconnectCalls > discBefore);
            checkTrue("Excluded dashcam never triggers connected phase", !"connected".equals(Json.object(ctl.statusJson()).get("phase")));

            // Connect to GarageWiFi, then toggle "Use for Home Wi-Fi" OFF on GarageWiFi live
            int ipInt = ipToInt(10, 0, 0, 25);
            int gwInt = ipToInt(10, 0, 0, 1);
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.COMPLETED, plat.lastEnabledNetId, "GarageWiFi", "cc:dd",
                    -58, 2412, ipInt, ipInt, gwInt, ipToInt(255, 255, 255, 0), gwInt, 0);
            ctl.onSupplicantStateChanged(WifiPlatform.SupState.COMPLETED, false);
            check("GarageWiFi connected", "connected", Json.object(ctl.statusJson()).get("phase"));

            HomeWifiController.CmdResult rOff = ctl.handleCommand(Arrays.asList("use", "GarageWiFi", "off"));
            check("Toggling Use for Home Wi-Fi off succeeds", Integer.valueOf(0), Integer.valueOf(rOff.code));
            checkTrue("GarageWiFi immediately disconnected when excluded", !"connected".equals(Json.object(ctl.statusJson()).get("phase")));
            checkTrue("GarageWiFi profile still retained in store", store.findProfile("GarageWiFi") != null);
        } finally {
            deleteRec(root);
        }
    }

    private static void testBcmdhdAssociationWatchdogRecovery() throws Exception {
        File root = Files.createTempDirectory("hw-watchdog").toFile();
        try {
            HomeWifiStore store = new HomeWifiStore(root);
            FakeWifiPlatform plat = new FakeWifiPlatform();
            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", true, true);
            HomeWifiController ctl = new HomeWifiController(store, plat);
            ctl.handleCommand(Arrays.asList("join", " PatioMesh", "patio-mesh-password".trim()));
            // Clean exact SSID
            ctl.handleCommand(Arrays.asList("forget", " PatioMesh"));
            ctl.handleCommand(Arrays.asList("join", "PatioMesh", "patio-mesh-password"));

            ctl.start();
            ctl.onApStateChanged(WifiPlatform.AP_STATE_DISABLED);

            // Simulate Broadcom bcmdhd stuck in ASSOCIATING
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.ASSOCIATING, plat.lastEnabledNetId, "PatioMesh", "11:22",
                    -65, 2412, 0, 0, 0, 0, 0, 0);
            int reconnectBefore = plat.reconnectCalls;
            plat.fireTimer(HomeWifiController.TAG_ASSOC_WATCHDOG);
            checkTrue("Watchdog called disconnect() first", plat.disconnectCalls > 0);
            plat.fireTimer(HomeWifiController.TAG_ASSOC_SETTLE);
            checkTrue("Watchdog re-enabled and reconnected after 400ms settle", plat.reconnectCalls > reconnectBefore);
        } finally {
            deleteRec(root);
        }
    }

    private static void testWrongPasswordDetectionAndLiveFix() throws Exception {
        File root = Files.createTempDirectory("hw-auth").toFile();
        try {
            HomeWifiStore store = new HomeWifiStore(root);
            FakeWifiPlatform plat = new FakeWifiPlatform();
            plat.vehicle = new WifiPlatform.VehicleSnapshot("on", false, true);
            HomeWifiController ctl = new HomeWifiController(store, plat);
            ctl.start();

            ctl.handleCommand(Arrays.asList("connect", "HomeFiber", "wrong-password-1"));
            ctl.onApStateChanged(WifiPlatform.AP_STATE_DISABLED);

            // Simulate 2x WPA 4-way handshake drops (rejected PSK)
            ctl.onSupplicantStateChanged(WifiPlatform.SupState.FOUR_WAY_HANDSHAKE, false);
            ctl.onSupplicantStateChanged(WifiPlatform.SupState.DISCONNECTED, false);
            ctl.onSupplicantStateChanged(WifiPlatform.SupState.FOUR_WAY_HANDSHAKE, false);
            ctl.onSupplicantStateChanged(WifiPlatform.SupState.DISCONNECTED, false);

            Map<String, Object> st = Json.object(ctl.statusJson());
            check("Wrong password sets auth_failed phase", "auth_failed", st.get("phase"));
            check("Failed SSID surfaced", "HomeFiber", st.get("errorSsid"));

            // User taps Password and enters the right password while still active
            ctl.handleCommand(Arrays.asList("connect", "HomeFiber", "right-password-2"));
            int ipInt = ipToInt(192, 168, 50, 10);
            int gwInt = ipToInt(192, 168, 50, 1);
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.COMPLETED, plat.lastEnabledNetId, "HomeFiber", "dd:ee",
                    -51, 5180, ipInt, ipInt, gwInt, ipToInt(255, 255, 255, 0), gwInt, 0);
            ctl.onSupplicantStateChanged(WifiPlatform.SupState.COMPLETED, false);

            Map<String, Object> fixed = Json.object(ctl.statusJson());
            check("Updating password live connects immediately", "connected", fixed.get("phase"));
            check("Auth error cleared on connect", "", fixed.get("errorSsid"));
        } finally {
            deleteRec(root);
        }
    }

    private static void testAutoParked30sTimerShiftOutAndRebootRestore() throws Exception {
        File root = Files.createTempDirectory("hw-parked").toFile();
        try {
            HomeWifiStore store = new HomeWifiStore(root);
            FakeWifiPlatform plat = new FakeWifiPlatform();
            plat.softApMode = 2;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("on", false, true);
            HomeWifiController ctl = new HomeWifiController(store, plat);
            ctl.handleCommand(Arrays.asList("join", "DrivewayAP", "driveway-secret"));
            ctl.start();

            // Car turns off (power=adm, parked=false): <30s keeps Projection SoftAP untouched
            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", false, true);
            plat.nowMs = 10000L;
            ctl.tickVehicleAndHealth();
            checkTrue("At 0s off, Projection SoftAP stays up", plat.softApActive);

            plat.nowMs = 35000L; // 25s off
            ctl.tickVehicleAndHealth();
            checkTrue("At 25s off, Projection SoftAP still up", plat.softApActive);

            plat.nowMs = 41000L; // 31s off -> switches!
            ctl.tickVehicleAndHealth();
            checkTrue("After 30s off, Projection SoftAP disabled and Home Wi-Fi starts", !plat.softApActive);
            ctl.onApStateChanged(WifiPlatform.AP_STATE_DISABLED);

            // Car turns back on -> Projection SoftAP Mode 2 restored immediately
            plat.vehicle = new WifiPlatform.VehicleSnapshot("on", false, true);
            ctl.tickVehicleAndHealth();
            checkTrue("Car back on restores SoftAP", plat.softApActive);
            check("Restored exact Mode 2 Projection AP", Integer.valueOf(2), Integer.valueOf(plat.lastRestoredApMode));

            // Manual Connect Now in Park -> shifting out of Park restores Mode 2 Projection AP immediately
            ctl.handleCommand(Arrays.asList("now", "30"));
            ctl.onApStateChanged(WifiPlatform.AP_STATE_DISABLED);
            checkTrue("Manual session active in Park", !plat.softApActive);
            plat.vehicle = new WifiPlatform.VehicleSnapshot("on", false, false); // Shifted to Drive/Reverse!
            ctl.tickVehicleAndHealth();
            checkTrue("Shifting out of Park immediately restores Projection AP", plat.softApActive);

            // Simulate reboot while Home Wi-Fi was active (leftover boot-1 mode file)
            store.saveApMode(2);
            store.saveActiveBootId("boot-old");
            plat.bootId = "boot-new";
            plat.softApActive = false;
            plat.wifiState = WifiPlatform.WIFI_STATE_ENABLED;
            HomeWifiController afterReboot = new HomeWifiController(store, plat);
            afterReboot.start();
            checkTrue("Reboot cleanup restores Projection AP", plat.softApActive);
            check("Mode boot marker cleared after cleanup", "", store.loadActiveBootId());
        } finally {
            deleteRec(root);
        }
    }

    private static void testParkedKeepAwakeUnpluggedAndPluggedIn() throws Exception {
        File root = Files.createTempDirectory("hw-keepawake").toFile();
        try {
            HomeWifiStore store = new HomeWifiStore(root);
            store.upsertOwnerProfile("Garage5G", "garage-password", true, "[WPA2-PSK-CCMP][ESS]", true);

            // Verify defaults: 30m unplugged, plugged (unlimited) when plugged in
            check("Default keepAwakeUnplugged", "30m", store.getKeepAwakeUnplugged());
            check("Default keepAwakePlugged", "plugged", store.getKeepAwakePlugged());

            FakeWifiPlatform plat = new FakeWifiPlatform();
            plat.nowMs = 10000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("on", false, true, false, false, 88, false);
            HomeWifiController ctl = new HomeWifiController(store, plat);
            ctl.start();
            checkTrue("No power lock while car is ON", !plat.holdParkedPower && !plat.holdWifiLock);

            // 1. Park unplugged (default 30m)
            plat.nowMs = 20000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", true, true, false, false, 88, false);
            ctl.tickVehicleAndHealth();
            ctl.onApStateChanged(WifiPlatform.AP_STATE_DISABLED);
            checkTrue("Unplugged parked session holds WifiLock + ParkedPower", plat.holdWifiLock && plat.holdParkedPower);

            // Simulate DHCP completion and verify /data/hmgapi/wifi/lease is written BEFORE public/wifi.json
            int ip = ipToInt(192, 168, 50, 42);
            int gw = ipToInt(192, 168, 50, 1);
            int dns1 = ipToInt(1, 1, 1, 1);
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.COMPLETED, 10, "Garage5G", "aa:bb:cc:dd:ee:01",
                    -52, 5180, ip, ip, gw, ipToInt(255, 255, 255, 0), dns1, 0);
            ctl.onSupplicantStateChanged(WifiPlatform.SupState.COMPLETED, false);
            File leaseFile = new File(root, "data/hmgapi/wifi/lease");
            checkTrue("Root /data/hmgapi/wifi/lease written on connect", leaseFile.isFile());
            String leaseTxt = HomeWifiStore.readText(leaseFile).trim();
            check("Lease contains gw, dns1, ip", "192.168.50.1 1.1.1.1 192.168.50.42", leaseTxt);

            File kaFile = new File(root, "data/hmgapi/public/keepawake.json");
            checkTrue("Public keepawake.json written while parked", kaFile.isFile());
            Map<String, Object> kaObj = Json.object(HomeWifiStore.readText(kaFile));
            check("keepawake.json active=true", Boolean.TRUE, kaObj.get("active"));

            // At +20 minutes: still awake and connected!
            plat.nowMs = 20000L + 20L * 60000L;
            ctl.tickVehicleAndHealth();
            Map<String, Object> st20 = Json.object(ctl.statusJson());
            check("Still connected at +20m unplugged", "connected", st20.get("phase"));
            checkTrue("Still holding parked power at +20m", plat.holdParkedPower && plat.holdWifiLock);

            // At +30m + 1s: keep-awake expires -> client Wi-Fi stopped WITHOUT starting SoftAP in empty garage!
            plat.nowMs = 20000L + 30L * 60000L + 1000L;
            ctl.tickVehicleAndHealth();
            Map<String, Object> st31 = Json.object(ctl.statusJson());
            check("Phase transitions to sleep at +30m", "sleep", st31.get("phase"));
            checkTrue("Locks released at +30m", !plat.holdParkedPower && !plat.holdWifiLock);
            checkTrue("Client Wi-Fi disabled for sleep", plat.wifiState == WifiPlatform.WIFI_STATE_DISABLED);
            checkTrue("SoftAP NOT turned on while car is still off", !plat.softApActive);
            checkTrue("Lease file cleared on sleep", !leaseFile.isFile());

            // Now turn car ON -> SoftAP restored immediately!
            plat.nowMs += 5000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("on", false, true, false, false, 90, false);
            ctl.tickVehicleAndHealth();
            checkTrue("SoftAP restored immediately when car turns ON", plat.softApActive);
            checkTrue("keepawake.json cleared when car turns ON", !kaFile.isFile());

            // 2. Park PLUGGED IN while idle (at target SoC / waiting for TOU: pluggedIn=true, charging=false!)
            plat.nowMs = 3000000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", true, true, true, false, 85, false);
            ctl.tickVehicleAndHealth();
            ctl.onApStateChanged(WifiPlatform.AP_STATE_DISABLED);
            checkTrue("Plugged-in idle session holds power for 30m window", plat.holdParkedPower);
            check("Idle EVSE (charging=false) is bounded (not unlimited)",
                    Boolean.FALSE, Json.object(ctl.statusJson()).get("keepAwakeUnlimited"));

            // At +30m + 1s while still idle (charging=false) -> sleeps cleanly instead of draining 12V overnight!
            plat.nowMs = 3000000L + 30L * 60000L + 1000L;
            ctl.tickVehicleAndHealth();
            checkTrue("Idle EVSE sleeps cleanly after 30m cap",
                    !plat.holdParkedPower && "sleep".equals(Json.object(ctl.statusJson()).get("phase")));

            // Scheduled TOU charging begins (charging: false -> true) -> wakes into unlimited keep-awake!
            plat.nowMs += 60000L;
            long touStartMs = plat.nowMs;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", true, true, true, true, 90, false);
            ctl.tickVehicleAndHealth();
            ctl.onSupplicantStateChanged(WifiPlatform.SupState.COMPLETED, false);
            checkTrue("TOU charging start holds parked power", plat.holdParkedPower);

            // Advance +4 hours while actively charging -> STILL awake ("plugged" = unlimited while charging=true)!
            plat.nowMs = touStartMs + 4L * 3600L * 1000L;
            ctl.tickVehicleAndHealth();
            Map<String, Object> stPlug4h = Json.object(ctl.statusJson());
            check("Unlimited while actively charging after 4 hours", Boolean.TRUE, stPlug4h.get("keepAwakeUnlimited"));
            checkTrue("Power still held at +4h while charging", plat.holdParkedPower);

            // Unplug cable at +4 hours -> 60s grace window for final sync, then sleeps!
            plat.nowMs += 1000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", true, true, false, false, 89, false);
            ctl.tickVehicleAndHealth();
            checkTrue("60s unplug sync grace keeps Wi-Fi/power briefly", plat.holdParkedPower);

            plat.nowMs += 61000L;
            ctl.tickVehicleAndHealth();
            checkTrue("Sleeps cleanly after 60s unplug grace", !plat.holdParkedPower && "sleep".equals(Json.object(ctl.statusJson()).get("phase")));

            // Configure custom keepawake via IPC verb
            HomeWifiController.CmdResult rKa = ctl.handleCommand(Arrays.asList("keepawake", "15m", "2h"));
            check("keepawake IPC succeeds", Integer.valueOf(0), Integer.valueOf(rKa.code));
            check("Updated keepAwakeUnplugged", "15m", store.getKeepAwakeUnplugged());
            check("Updated keepAwakePlugged", "2h", store.getKeepAwakePlugged());
        } finally {
            deleteRec(root);
        }
    }

    private static void testKeepAwake12vGuardianAndPeerOpenLink() throws Exception {
        File root = Files.createTempDirectory("hw-peer-12v").toFile();
        try {
            HomeWifiStore store = new HomeWifiStore(root);
            store.upsertOwnerProfile("HomeNet", "home-password", true, "[WPA2-PSK-CCMP][ESS]", true);
            store.setKeepAwakePolicy("5m", "plugged");

            FakeWifiPlatform plat = new FakeWifiPlatform();
            plat.nowMs = 50000L;
            // Peer OpenLink lease wants 30m!
            File peerFile = new File(root, "data/hmgapi/public/openlink-keepawake.json");
            peerFile.getParentFile().mkdirs();
            long peerExp = 50000L + 30L * 60000L;
            Files.write(peerFile.toPath(),
                    ("{\"bootId\":\"boot-1\",\"active\":true,\"unlimited\":false,\"cutBy12vFloor\":false,"
                            + "\"expiresAtElapsedMs\":" + peerExp + ",\"remainingSec\":1800,\"updatedAtElapsedMs\":50000}\n")
                            .getBytes("UTF-8"));

            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", true, true, false, false, 82, false);
            HomeWifiController ctl = new HomeWifiController(store, plat);
            ctl.start();
            ctl.onApStateChanged(WifiPlatform.AP_STATE_DISABLED);
            int ip = ipToInt(192, 168, 1, 55);
            int gw = ipToInt(192, 168, 1, 1);
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.COMPLETED, 10, "HomeNet", "aa:bb:cc:dd:ee:11",
                    -56, 5180, ip, ip, gw, ipToInt(255, 255, 255, 0), gw, 0);
            ctl.onSupplicantStateChanged(WifiPlatform.SupState.COMPLETED, false);

            // At +10 minutes AT HOME (past Home Wi-Fi's own 5m, inside OpenLink's 30m): stays connected via OpenLink coordination!
            plat.nowMs = 50000L + 10L * 60000L;
            Files.write(peerFile.toPath(),
                    ("{\"bootId\":\"boot-1\",\"active\":true,\"unlimited\":false,\"cutBy12vFloor\":false,"
                            + "\"expiresAtElapsedMs\":" + peerExp + ",\"remainingSec\":1200,\"updatedAtElapsedMs\":" + plat.nowMs + "}\n")
                            .getBytes("UTF-8"));
            ctl.tickVehicleAndHealth();
            Map<String, Object> stExt = Json.object(ctl.statusJson());
            check("Extended by OpenLink peer lease", Boolean.TRUE, stExt.get("keepAwakeExtendedByOpenLink"));
            checkTrue("Stays in client mode at home while OpenLink lease active", (Boolean) stExt.get("active"));

            // Single 12V dip to 62% -> 1st sample debounced (does NOT cut yet!)
            plat.nowMs += 5000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", true, true, false, false, 62, false);
            ctl.tickVehicleAndHealth();
            checkTrue("Single 12V dip debounced", plat.holdParkedPower);

            // Second consecutive 12V sample at 62% (< 65% floor) -> cuts off immediately!
            plat.nowMs += 5000L;
            ctl.tickVehicleAndHealth();
            Map<String, Object> stCut = Json.object(ctl.statusJson());
            check("12V cutoff flagged", Boolean.TRUE, stCut.get("keepAwakeCutBy12v"));
            checkTrue("Power & Wi-Fi released on 12V cutoff", !plat.holdParkedPower && !(Boolean) stCut.get("active"));
        } finally {
            deleteRec(root);
        }
    }

    private static void testAwayFromHomeAutoSleepAndOpenLinkPrecedence() throws Exception {
        File root = Files.createTempDirectory("hw-away-home").toFile();
        try {
            HomeWifiStore store = new HomeWifiStore(root);
            store.upsertOwnerProfile("MyHomeWiFi", "home-secret-123", true, "[WPA2-PSK-CCMP][ESS]", true);
            // User configured 2h unplugged & "While plugged in" (default) when plugged in — NO OpenLink installed!
            store.setKeepAwakePolicy("2h", "plugged");

            FakeWifiPlatform plat = new FakeWifiPlatform();
            plat.nowMs = 10000L;
            // Nearby networks at grocery store / public charger do NOT include MyHomeWiFi
            plat.scanResults = Arrays.asList(
                    new HomeWifiStore.SeenNetwork("CoffeeShop_Guest", "11:22:33:44:55:01", 2412, -62, "[ESS]"),
                    new HomeWifiStore.SeenNetwork("Store_POS", "11:22:33:44:55:02", 5180, -70, "[WPA2-PSK-CCMP][ESS]"));

            // 1. Park UNPLUGGED away from home (no OpenLink)
            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", true, true, false, false, 88, false);
            HomeWifiController ctl = new HomeWifiController(store, plat);
            ctl.start();
            ctl.onApStateChanged(WifiPlatform.AP_STATE_DISABLED);
            ctl.onScanResultsAvailable();
            checkTrue("Initially searches and holds power during 2m home-check window",
                    plat.holdParkedPower && plat.holdWifiLock);

            // At +7s: fast-connect fallback switches into normal 4s scanning
            plat.nowMs = 10000L + 7000L;
            plat.fireTimer(HomeWifiController.TAG_FAST_FALLBACK);

            // At +90s: still inside 2-minute home-detection window
            plat.nowMs = 10000L + 90000L;
            ctl.tickVehicleAndHealth();
            checkTrue("Still searching at +90s", plat.holdParkedPower && "scanning".equals(Json.object(ctl.statusJson()).get("phase")));

            // At +2m + 1s (well before the 2h home keep-awake!): no saved Home Wi-Fi connected -> powers off!
            plat.nowMs = 10000L + 121000L;
            ctl.tickVehicleAndHealth();
            Map<String, Object> stAway = Json.object(ctl.statusJson());
            check("Away from home transitions to sleep at 2m", "sleep", stAway.get("phase"));
            check("keepAwakeAwayFromHome flagged", Boolean.TRUE, stAway.get("keepAwakeAwayFromHome"));
            checkTrue("Releases parked power & WifiLock away from home", !plat.holdParkedPower && !plat.holdWifiLock);
            checkTrue("Client Wi-Fi stopped without turning SoftAP back on",
                    plat.wifiState == WifiPlatform.WIFI_STATE_DISABLED && !plat.softApActive);

            // 2. Plug into a PUBLIC EV CHARGER away from home (keepAwakePlugged="plugged", no OpenLink):
            //    gets one 2-minute check, sees no Home Wi-Fi, and goes right back to sleep instead of staying awake all night!
            plat.nowMs += 10000L;
            long plugStart = plat.nowMs;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", true, true, true, true, 90, false);
            ctl.tickVehicleAndHealth();
            checkTrue("Plug-in triggers fresh 2m home check", plat.holdParkedPower);

            plat.nowMs = plugStart + 121000L;
            ctl.tickVehicleAndHealth();
            checkTrue("Public EV charger away from home sleeps after 2m instead of staying awake forever",
                    !plat.holdParkedPower && "sleep".equals(Json.object(ctl.statusJson()).get("phase")));

            // 3. OpenLink precedence: drive & park away from home WITH an active OpenLink 30m lease ->
            //    stays awake for OpenLink's full 30m even after Home Wi-Fi's 2m home-check times out!
            plat.nowMs += 10000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("on", false, true, false, false, 90, false);
            ctl.tickVehicleAndHealth(); // IG ON resets keep-awake

            plat.nowMs += 10000L;
            long olStart = plat.nowMs;
            long olExp = olStart + 30L * 60000L;
            File peerFile = new File(root, "data/hmgapi/public/openlink-keepawake.json");
            peerFile.getParentFile().mkdirs();
            Files.write(peerFile.toPath(),
                    ("{\"bootId\":\"boot-1\",\"active\":true,\"unlimited\":false,\"cutBy12vFloor\":false,"
                            + "\"expiresAtElapsedMs\":" + olExp + ",\"remainingSec\":1800,\"updatedAtElapsedMs\":" + olStart + "}\n")
                            .getBytes("UTF-8"));

            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", true, true, false, false, 87, false);
            ctl.tickVehicleAndHealth();
            ctl.onApStateChanged(WifiPlatform.AP_STATE_DISABLED);

            // At +10 minutes away from home: Home Wi-Fi's own demand is false and client Wi-Fi stops scanning,
            // while OpenLink's active lease still keeps parked power held!
            plat.nowMs = olStart + 10L * 60000L;
            Files.write(peerFile.toPath(),
                    ("{\"bootId\":\"boot-1\",\"active\":true,\"unlimited\":false,\"cutBy12vFloor\":false,"
                            + "\"expiresAtElapsedMs\":" + olExp + ",\"remainingSec\":1200,\"updatedAtElapsedMs\":" + plat.nowMs + "}\n")
                            .getBytes("UTF-8"));
            ctl.tickVehicleAndHealth();
            Map<String, Object> ownKa = Json.object(HomeWifiStore.readText(new File(root, "data/hmgapi/public/keepawake.json")));
            check("Home Wi-Fi's own published lease is inactive away from home", Boolean.FALSE, ownKa.get("active"));
            checkTrue("OpenLink lease takes precedence and holds power", plat.holdParkedPower);
            checkTrue("Client Wi-Fi stops scanning in store parking lot once awayTimedOut trips",
                    !plat.holdWifiLock && plat.wifiState == WifiPlatform.WIFI_STATE_DISABLED && !plat.softApActive);
            check("wifi.json reports waiting (not searching) once awayTimedOut idles wlan0",
                    "waiting", Json.object(HomeWifiStore.readText(new File(root, "data/hmgapi/public/wifi.json"))).get("state"));

            // Store Stop #1 IG ON: peer lease deleted & car switches ON -> SoftAP Mode 2 restored immediately!
            peerFile.delete();
            plat.nowMs += 30000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("on", false, true, false, false, 90, false);
            ctl.tickVehicleAndHealth();
            checkTrue("IG ON after away-from-home store stop immediately restores Mode 2 SoftAP",
                    plat.softApActive && plat.softApMode == 2 && !plat.holdParkedPower);

            // Stale persisted seen_networks.json from home must NOT delay awayTimedOut past 2m on next store stop:
            store.saveSeenNetworks(Arrays.asList(
                    new HomeWifiStore.SeenNetwork("MyHomeWiFi", "aa:bb:cc:dd:ee:99", 5500, -61, "[WPA2-PSK-CCMP][ESS]")));
            HomeWifiController ctl2 = new HomeWifiController(store, plat);
            plat.nowMs += 10000L;
            long store2Start = plat.nowMs;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", true, true, false, false, 88, false);
            ctl2.tickVehicleAndHealth();
            ctl2.onApStateChanged(WifiPlatform.AP_STATE_DISABLED);
            plat.nowMs = store2Start + 121000L; // 2m 01s (< 3m!)
            ctl2.tickVehicleAndHealth();
            checkTrue("Stale persisted home scan cleared at session start so awayTimedOut trips at 2m (not 3m)",
                    !plat.holdParkedPower && "sleep".equals(Json.object(ctl2.statusJson()).get("phase")));

            // 4. Mid-session router power loss at home: connects at home, then drops for > 3m without OpenLink -> sleeps!
            plat.nowMs += 10000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("on", false, true, false, false, 90, false);
            ctl.tickVehicleAndHealth();

            plat.nowMs += 10000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", true, true, true, false, 88, false);
            ctl.tickVehicleAndHealth();
            ctl.onApStateChanged(WifiPlatform.AP_STATE_DISABLED);
            int ip = ipToInt(192, 168, 1, 77);
            int gw = ipToInt(192, 168, 1, 1);
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.COMPLETED, 10, "MyHomeWiFi", "aa:bb:cc:dd:ee:99",
                    -55, 5180, ip, ip, gw, ipToInt(255, 255, 255, 0), gw, 0);
            ctl.onSupplicantStateChanged(WifiPlatform.SupState.COMPLETED, false);
            check("Connected at home while plugged in", "connected", Json.object(ctl.statusJson()).get("phase"));

            // 1 hour later, home router loses power -> Wi-Fi drops
            plat.nowMs += 3600L * 1000L;
            long dropMs = plat.nowMs;
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.DISCONNECTED, -1, "", "", 0, 0, 0, 0, 0, 0, 0, 0);
            ctl.onSupplicantStateChanged(WifiPlatform.SupState.DISCONNECTED, false);
            ctl.tickVehicleAndHealth();
            checkTrue("Keeps power during 3m reconnect grace after drop", plat.holdParkedPower);

            // Still down after 3m + 1s -> releases power so car can sleep!
            plat.nowMs = dropMs + 181000L;
            ctl.tickVehicleAndHealth();
            checkTrue("Powers off after 3m continuous Home Wi-Fi loss",
                    !plat.holdParkedPower && "sleep".equals(Json.object(ctl.statusJson()).get("phase")));
        } finally {
            deleteRec(root);
        }
    }

    private static void testFlightLogPowerCutAndScrubbing() throws Exception {
        File root = Files.createTempDirectory("hmg-wifi-flightlog").toFile();
        try {
            FakeWifiPlatform plat = new FakeWifiPlatform();
            plat.bootId = "44e9b2a1-1122-3344-5566-778899aabbcc";
            HomeWifiStore store = new HomeWifiStore(root);
            store.upsertOwnerProfile("SecretGarageNet", "SuperSecretKey99!", true, "[WPA2-PSK-CCMP][ESS]", true);
            HomeWifiController ctl = new HomeWifiController(store, plat);
            ctl.start();

            // Park car & connect to SecretGarageNet
            plat.nowMs = 10000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", true, true, false, false, 88, false);
            ctl.tickVehicleAndHealth();
            plat.listener.onApStateChanged(WifiPlatform.AP_STATE_DISABLED);
            plat.scanResults = Arrays.asList(
                    new HomeWifiStore.SeenNetwork("SecretGarageNet", "aa:bb:cc:dd:ee:ff", 5220, -52, "[WPA2-PSK-CCMP][ESS]")
            );
            plat.listener.onScanResultsAvailable();
            int ip = ipToInt(192, 168, 50, 77);
            int gw = ipToInt(192, 168, 50, 1);
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.COMPLETED, 10, "SecretGarageNet", "aa:bb:cc:dd:ee:ff",
                    -52, 5220, ip, ip, gw, ipToInt(255, 255, 255, 0), gw, 0);
            plat.listener.onSupplicantStateChanged(WifiPlatform.SupState.COMPLETED, false);

            // Advance +16s while parked so a 15s HEARTBEAT is persisted
            plat.nowMs = 26500L;
            ctl.tickVehicleAndHealth();

            checkTrue("Active session marker exists during parked session", store.flightLog().hasActiveMarker());

            HomeWifiController.CmdResult logRes = ctl.handleCommand(Arrays.asList("log"));
            check("wifi log command succeeds", Integer.valueOf(0), Integer.valueOf(logRes.code));
            checkTrue("Owner log contains SSID for in-car UI", logRes.output.contains("SecretGarageNet"));
            checkTrue("Owner log never contains Wi-Fi PSK", !logRes.output.contains("SuperSecretKey99!"));
            checkTrue("Owner log records SESSION_START, DHCP_UP, and HEARTBEAT",
                    logRes.output.contains("SESSION_START")
                            && logRes.output.contains("DHCP_UP")
                            && logRes.output.contains("HEARTBEAT"));

            String pubLog = store.flightLog().readPublicTail(65536);
            checkTrue("Public log never contains SSID", !pubLog.contains("SecretGarageNet"));
            checkTrue("Public log never contains PSK", !pubLog.contains("SuperSecretKey99!"));
            checkTrue("Public log never contains raw boot UUID", !pubLog.contains("44e9b2a1-1122"));
            checkTrue("Public log never contains full client IP", !pubLog.contains("192.168.50.77"));
            checkTrue("Public log redacts SSID to saved#1 and IP to .x",
                    pubLog.contains("saved#1") && pubLog.contains("192.168.50.x"));

            // USB export: returns error when no USB stick exists, succeeds when USB stick is mounted
            HomeWifiController.CmdResult noUsb = ctl.handleCommand(Arrays.asList("log-usb"));
            check("wifi log-usb returns 1 when no USB stick is mounted", Integer.valueOf(1), Integer.valueOf(noUsb.code));

            File usb0 = new File(root, "storage/usb0");
            usb0.mkdirs();
            HomeWifiController.CmdResult okUsb = ctl.handleCommand(Arrays.asList("log-usb"));
            check("wifi log-usb succeeds with USB stick present", Integer.valueOf(0), Integer.valueOf(okUsb.code));
            File[] exported = new File(usb0, "HMG-API reports").listFiles();
            checkTrue("USB export file written", exported != null && exported.length == 1);
            String usbContent = HomeWifiStore.readText(exported[0]);
            checkTrue("USB exported log is scrubbed of SSID and PSK",
                    !usbContent.contains("SecretGarageNet")
                            && !usbContent.contains("SuperSecretKey99!")
                            && usbContent.contains("saved#1"));

            // Simulate abrupt MICOM 12V power cut at +2m (no clean exitClientSession / shutdown!)
            FakeWifiPlatform nextBootPlat = new FakeWifiPlatform();
            nextBootPlat.bootId = "99f0c3d2-8877-6655-4433-221100ffeedd";
            nextBootPlat.nowMs = 4500L;
            nextBootPlat.vehicle = new WifiPlatform.VehicleSnapshot("on", false, true);
            HomeWifiStore nextStore = new HomeWifiStore(root);
            HomeWifiController nextCtl = new HomeWifiController(nextStore, nextBootPlat);
            nextCtl.start();

            checkTrue("Active marker cleared after cold-boot recovery", !nextStore.flightLog().hasActiveMarker());
            String postCutPub = nextStore.flightLog().readPublicTail(65536);
            checkTrue("Cold-boot power cut detected and logged to public journal",
                    postCutPub.contains("UNEXPECTED_POWER_CUT") && postCutPub.contains("outcome=COLD_BOOT_CUT"));

            // Simulate QuickBoot STR suspend gap
            nextBootPlat.nowMs = 150000L;
            nextBootPlat.suspendOffsetMs = 120000L;
            nextCtl.tickVehicleAndHealth();
            String postStrPub = nextStore.flightLog().readPublicTail(65536);
            checkTrue("QuickBoot STR suspend gap logged",
                    postStrPub.contains("STR_RESUME") && postStrPub.contains("gapDeltaMs=120000"));

            // Clear command wipes logs cleanly
            HomeWifiController.CmdResult clr = nextCtl.handleCommand(Arrays.asList("log-clear"));
            check("wifi log-clear succeeds", Integer.valueOf(0), Integer.valueOf(clr.code));
            check("Public log empty after clear", "", nextStore.flightLog().readPublicTail(65536));
        } finally {
            deleteRec(root);
        }
    }

    private static void testAdmPreLatchDoorOpenAndSoftApHijackReclaim() throws Exception {
        File root = Files.createTempDirectory("hw-adm-hijack").toFile();
        try {
            HomeWifiStore store = new HomeWifiStore(root);
            store.upsertOwnerProfile("Garage5G", "garage-password", true, "[WPA2-PSK-CCMP][ESS]", true);

            FakeWifiPlatform plat = new FakeWifiPlatform();
            plat.nowMs = 10000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("on", false, true, false, false, 95, false, 1);
            HomeWifiController ctl = new HomeWifiController(store, plat);
            ctl.start();

            // 1. Driver presses Power OFF (power="adm", parked=false, doorsClosed=1 while still seated):
            //    PwrKeep(1) MUST pre-latch immediately so MICOM stays in ADM (2) instead of DELAY_MODE (6),
            //    while keeping Wireless Projection SoftAP & RAP untouched!
            plat.nowMs = 12000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", false, true, false, false, 95, false, 1);
            ctl.onVehicleSignalChanged();
            checkTrue("ADM pre-latches holdParkedPower immediately before door open", plat.holdParkedPower);
            checkTrue("ADM keeps holdWifiLock false while driver seated", !plat.holdWifiLock);
            checkTrue("ADM keeps Projection SoftAP untouched while seated", plat.softApActive);

            // 2. Driver opens door 5s later (doorsClosed=0, parked still false before door closes):
            //    Session starts immediately without waiting 15s for door close or 30s timeout!
            plat.nowMs = 17000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", false, true, false, false, 95, false, 0);
            ctl.onVehicleSignalChanged();
            checkTrue("Opening door in Park immediately disables Projection SoftAP", !plat.softApActive);
            checkTrue("Opening door holds both WifiLock and ParkedPower", plat.holdWifiLock && plat.holdParkedPower);
            ctl.onApStateChanged(WifiPlatform.AP_STATE_DISABLED);

            int ip = ipToInt(192, 168, 1, 44);
            int gw = ipToInt(192, 168, 1, 1);
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.COMPLETED, 10, "Garage5G", "aa:bb:cc:dd:ee:22",
                    -62, 5500, ip, ip, gw, ipToInt(255, 255, 255, 0), gw, 0);
            ctl.onSupplicantStateChanged(WifiPlatform.SupState.COMPLETED, false);

            File wifiPub = new File(root, "data/hmgapi/public/wifi.json");
            File leaseFile = new File(root, "data/hmgapi/wifi/lease");
            check("Home Wi-Fi public status is up", "up", Json.object(HomeWifiStore.readText(wifiPub)).get("state"));
            checkTrue("Lease file present while up", leaseFile.isFile());

            // 3. Simulate respawned background projection enabling SoftAP (192.168.0.1) mid-park:
            //    Controller must immediately drop "up" & lease, disable SoftAP, and reclaim client Wi-Fi!
            plat.softApActive = true;
            plat.wifiState = WifiPlatform.WIFI_STATE_DISABLED;
            ctl.onApStateChanged(WifiPlatform.AP_STATE_ENABLED);
            check("Public wifi.json immediately leaves 'up' on SoftAP hijack",
                    "searching", Json.object(HomeWifiStore.readText(wifiPub)).get("state"));
            checkTrue("Stale lease cleared on SoftAP hijack", !leaseFile.isFile());
            checkTrue("Hijacking SoftAP immediately disabled", !plat.softApActive);

            ctl.onApStateChanged(WifiPlatform.AP_STATE_DISABLED);
            ctl.onSupplicantStateChanged(WifiPlatform.SupState.COMPLETED, false);
            check("Home Wi-Fi automatically reconnects after reclaiming wlan0",
                    "up", Json.object(HomeWifiStore.readText(wifiPub)).get("state"));
            checkTrue("Flight log recorded SOFTAP_RECLAIM",
                    store.flightLog().readPublicTail(65536).contains("SOFTAP_RECLAIM"));

            // 4. Resume IG ON: wifi.json must flip to 'waiting' BEFORE restoreSoftAp() sleeps/completes
            //    so OpenLink drops ip rule 905 at t=0ms instead of 5s later!
            plat.wifiPubFile = wifiPub;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("on", false, true);
            ctl.tickVehicleAndHealth();
            check("Public wifi.json cleared to waiting BEFORE restoreSoftAp completes",
                    "waiting", plat.wifiStateDuringRestoreAp);

            // 5. Untimed manual scan in Park ("scan" / "0") has no arbitrary 30m cutoff (manualRemainingSec == -1)
            ctl.handleCommand(Arrays.asList("scan", "0"));
            check("Untimed Park scan sets manualRemainingSec=-1",
                    Long.valueOf(-1), Json.object(ctl.statusJson()).get("manualRemainingSec"));
        } finally {
            deleteRec(root);
        }
    }

    private static void testAdbOverWifiLifecycleAndScrubbing() throws Exception {
        File root = Files.createTempDirectory("hw-adb-tcp").toFile();
        try {
            HomeWifiStore store = new HomeWifiStore(root);
            store.upsertOwnerProfile("GarageLab", "garage-lab-secret", true, "[WPA2-PSK-CCMP][ESS]", true);
            check("ADB over Wi-Fi defaults to false", Boolean.FALSE, Boolean.valueOf(store.isAdbOverWifi()));

            FakeWifiPlatform plat = new FakeWifiPlatform();
            plat.nowMs = 10000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", true, true, false, false, 92, false);
            HomeWifiController ctl = new HomeWifiController(store, plat);
            ctl.start();
            ctl.onApStateChanged(WifiPlatform.AP_STATE_DISABLED);

            int ip = ipToInt(192, 168, 77, 19);
            int gw = ipToInt(192, 168, 77, 1);
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.COMPLETED, 10, "GarageLab", "aa:bb:cc:dd:ee:44",
                    -53, 5180, ip, ip, gw, ipToInt(255, 255, 255, 0), gw, 0);
            ctl.onSupplicantStateChanged(WifiPlatform.SupState.COMPLETED, false);

            Map<String, Object> stDefault = Json.object(ctl.statusJson());
            check("ADB inactive when setting is off", Boolean.FALSE, stDefault.get("adbActive"));
            check("adbEndpoint empty when setting is off", "", stDefault.get("adbEndpoint"));
            checkTrue("Platform ADB stayed disabled", !plat.adbEnabled);

            // 1. Live toggle ON while already connected!
            HomeWifiController.CmdResult onRes = ctl.handleCommand(Arrays.asList("adb", "on"));
            check("wifi adb on succeeds", Integer.valueOf(0), Integer.valueOf(onRes.code));
            checkTrue("Persisted adbOverWifi=true", new HomeWifiStore(root).isAdbOverWifi());
            checkTrue("Platform ADB enabled immediately on live IP", plat.adbEnabled);
            check("Platform ADB bound to wlan0 IP", "192.168.77.19", plat.adbIp);

            Map<String, Object> stOn = Json.object(ctl.statusJson());
            check("statusJson reports adbOverWifi=true", Boolean.TRUE, stOn.get("adbOverWifi"));
            check("statusJson reports adbActive=true", Boolean.TRUE, stOn.get("adbActive"));
            check("statusJson reports adbEndpoint", "192.168.77.19:5555", stOn.get("adbEndpoint"));
            checkTrue("Status detail includes ADB endpoint",
                    String.valueOf(stOn.get("detail")).contains("ADB: 192.168.77.19:5555"));

            // Verify flight log scrubbing: owner log has full IP, public log redacts last octet!
            String ownLog = store.flightLog().readOwnerTail(65536);
            String pubLog = store.flightLog().readPublicTail(65536);
            checkTrue("Owner log records ADB_TCP_UP with full endpoint",
                    ownLog.contains("ADB_TCP_UP") && ownLog.contains("192.168.77.19:5555"));
            checkTrue("Public log redacts ADB endpoint IP",
                    pubLog.contains("ADB_TCP_UP")
                            && pubLog.contains("192.168.77.x:5555")
                            && !pubLog.contains("192.168.77.19"));

            // 2. Live toggle OFF while connected: passes deferTeardown=true for ADB CLI callers!
            HomeWifiController.CmdResult offRes = ctl.handleCommand(Arrays.asList("adb", "off"));
            check("wifi adb off succeeds", Integer.valueOf(0), Integer.valueOf(offRes.code));
            checkTrue("Platform ADB disabled", !plat.adbEnabled);
            checkTrue("Live wifi adb off defers teardown briefly for CLI response", plat.lastAdbDeferTeardown);
            Map<String, Object> stOff = Json.object(ctl.statusJson());
            check("statusJson clears adbActive", Boolean.FALSE, stOff.get("adbActive"));
            check("statusJson clears adbEndpoint", "", stOff.get("adbEndpoint"));
            checkTrue("Detail removes ADB endpoint",
                    !String.valueOf(stOff.get("detail")).contains("ADB:"));
            checkTrue("Public log records ADB_TCP_DOWN",
                    store.flightLog().readPublicTail(65536).contains("ADB_TCP_DOWN"));

            // 3. Turn ON in Standby, connect automatically when parked, then IG ON tears down immediately!
            plat.vehicle = new WifiPlatform.VehicleSnapshot("on", false, true, false, false, 92, false);
            ctl.tickVehicleAndHealth();
            ctl.handleCommand(Arrays.asList("adb", "on"));
            checkTrue("ADB stays inactive while in Standby", !plat.adbEnabled);

            plat.nowMs += 10000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", true, true, false, false, 92, false);
            ctl.tickVehicleAndHealth();
            ctl.onApStateChanged(WifiPlatform.AP_STATE_DISABLED);
            ctl.onSupplicantStateChanged(WifiPlatform.SupState.COMPLETED, false);
            checkTrue("ADB activates automatically when Home Wi-Fi connects", plat.adbEnabled);

            plat.nowMs += 5000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("on", false, true, false, false, 92, false);
            ctl.tickVehicleAndHealth();
            checkTrue("ADB disabled immediately on IG ON", !plat.adbEnabled);
            checkTrue("Session teardown does NOT defer firewall close", !plat.lastAdbDeferTeardown);
        } finally {
            deleteRec(root);
        }
    }

    private static void testLockedCabinIccuPlugLatchAndNoZombieReentry() throws Exception {
        File root = Files.createTempDirectory("hw-iccu-latch").toFile();
        try {
            HomeWifiStore store = new HomeWifiStore(root);
            store.upsertOwnerProfile("GarageEV", "garage-ev-secret", true, "[WPA2-PSK-CCMP][ESS]", true);
            store.setKeepAwakePolicy("30m", "plugged");

            FakeWifiPlatform plat = new FakeWifiPlatform();
            plat.bootId = "2b7445cc-overnight";
            plat.nowMs = 10000L;
            // Car parked, EVSE plugged in, HV charging active (charging=true), doors closed & locked
            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", true, true, true, true, 90, false, 1, 1);
            HomeWifiController ctl = new HomeWifiController(store, plat);
            ctl.start();
            ctl.onApStateChanged(WifiPlatform.AP_STATE_DISABLED);

            int ip = ipToInt(192, 168, 1, 44);
            int gw = ipToInt(192, 168, 1, 1);
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.COMPLETED, 10, "GarageEV", "aa:bb:cc:dd:ee:99",
                    -58, 5180, ip, ip, gw, ipToInt(255, 255, 255, 0), gw, 0);
            ctl.onSupplicantStateChanged(WifiPlatform.SupState.COMPLETED, false);

            checkTrue("Plugged & charging session holds parked power", plat.holdParkedPower);
            check("Status reports unlimited plugged remainingSec=-1 while charging",
                    Long.valueOf(-1), Json.object(ctl.statusJson()).get("keepAwakeRemainingSec"));

            // Advance +5 hours of active overnight L2 charging -> still unlimited!
            long tChargeDone = 10000L + 5L * 3600L * 1000L;
            plat.nowMs = tChargeDone;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", true, true, true, true, 91, false, 1, 1);
            ctl.tickVehicleAndHealth();
            checkTrue("Remains unlimited 5+ hours during active overnight L2 charge", plat.holdParkedPower);
            check("Still unlimited while charging",
                    Long.valueOf(-1), Json.object(ctl.statusJson()).get("keepAwakeRemainingSec"));

            // 10 minutes after charge completes (charging=false), VCMS HS-CAN sleeps and drops
            // raw pluggedIn=false while doors stay closed (1) & locked (1) -> stays awake in 30m post-charge window!
            long tCanSleep = tChargeDone + 10L * 60000L;
            plat.nowMs = tCanSleep;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", true, true, false, false, 90, false, 1, 1);
            ctl.tickVehicleAndHealth();
            checkTrue("VCMS CAN sleep conn=0 drop while locked keeps holdParkedPower=true during 30m post-charge window",
                    plat.holdParkedPower);

            // At +17 minutes after charge completion (still inside 30m post-charge window): still awake!
            long t4h = tChargeDone + 17L * 60000L;
            plat.nowMs = t4h;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", true, true, false, false, 91, false, 1, 1);
            ctl.tickVehicleAndHealth();
            checkTrue("Remains awake during 30m post-charge window after VCMS CAN sleep while cabin stays locked",
                    plat.holdParkedPower);

            // Verify stricter 65% MIN_12V_UNPLUGGED floor applies whenever raw pluggedIn==false && !charging:
            HomeWifiKeepAwake kaCheck = new HomeWifiKeepAwake();
            kaCheck.evaluate(new WifiPlatform.VehicleSnapshot("adm", true, true, true, false, 85, false, 1, 1),
                    1000L, "b1", "30m", "plugged", null, true, true);
            HomeWifiKeepAwake.Verdict v64a = kaCheck.evaluate(
                    new WifiPlatform.VehicleSnapshot("adm", true, true, false, false, 64, false, 1, 1),
                    2000L, "b1", "30m", "plugged", null, true, true);
            checkTrue("1st sample at 64% (below 65% raw-unplugged floor) debounced", !v64a.cutBy12v && kaCheck.isPlugLatchedWhileLocked());
            HomeWifiKeepAwake.Verdict v64b = kaCheck.evaluate(
                    new WifiPlatform.VehicleSnapshot("adm", true, true, false, false, 64, false, 1, 1),
                    3000L, "b1", "30m", "plugged", null, true, true);
            checkTrue("2nd sample at 64% while raw pluggedIn==false trips 65% 12V guardian", v64b.cutBy12v && !v64b.holdPower);

            // Morning (07:47 AM): owner presses Unlock on key fob (doorsLocked: 1 -> 0) while raw pluggedIn==false
            long tUnlock = t4h + 60000L;
            plat.nowMs = tUnlock;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", true, true, false, false, 90, false, 1, 0);
            ctl.tickVehicleAndHealth();
            checkTrue("Key-fob unlock immediately starts 60s unplug grace without dropping at t+0s", plat.holdParkedPower);

            plat.nowMs = tUnlock + 30000L;
            ctl.tickVehicleAndHealth();
            checkTrue("Still holding power at +30s of post-unlock unplug grace", plat.holdParkedPower);

            plat.nowMs = tUnlock + 61000L;
            ctl.tickVehicleAndHealth();
            checkTrue("Releases parked power once 60s post-unlock grace completes", !plat.holdParkedPower);
            check("Enters sleep phase cleanly after expiry", "sleep", Json.object(ctl.statusJson()).get("phase"));

            // Post-expiry zombie prevention:
            //  1) OpenLink writing a 4s flushingFinalSync=true teardown lease must NOT spin up a new Wi-Fi session
            File peerLeaseFile = new File(root, "data/hmgapi/public/openlink-keepawake.json");
            peerLeaseFile.getParentFile().mkdirs();
            Files.write(peerLeaseFile.toPath(),
                    ("{\"bootId\":\"" + plat.bootId + "\",\"active\":true,\"unlimited\":false,"
                            + "\"flushingFinalSync\":true,\"expiresAtElapsedMs\":" + (plat.nowMs + 4000L)
                            + ",\"remainingSec\":4,\"updatedAtElapsedMs\":" + plat.nowMs + "}\n").getBytes("UTF-8"));
            plat.nowMs += 1000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("delay_mode", true, true, false, false, 90, false, 1, 0);
            ctl.tickVehicleAndHealth();
            checkTrue("Does NOT re-enter zombie session for peer flushingFinalSync teardown lease",
                    !plat.holdWifiLock && !plat.holdParkedPower && "sleep".equals(Json.object(ctl.statusJson()).get("phase")));

            //  2) Even if power steps to preparing_off, never start a new session
            peerLeaseFile.delete();
            plat.nowMs += 5000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("preparing_off", true, true, true, false, 90, false, 1, 1);
            ctl.tickVehicleAndHealth();
            checkTrue("Never starts a new parked session during preparing_off",
                    !plat.holdWifiLock && !plat.holdParkedPower);
        } finally {
            deleteRec(root);
        }
    }

    private static void testRouterWithFakeToolsIfPresent() throws Exception {
        String fw = System.getenv("FW");
        if (fw == null || fw.isEmpty()) return;
        new File(fw, "props").mkdirs();
        Files.write(new File(fw, "props/dhcp.rmnet0.dns1").toPath(), "172.16.172.10".getBytes("UTF-8"));
        Files.write(new File(fw, "props/dhcp.rmnet0.dns2").toPath(), "172.16.172.20".getBytes("UTF-8"));
        HomeWifiRouter router = new HomeWifiRouter();
        boolean up = router.routeUp("10.4.0.22", "10.4.0.1", "10.10.10.100", "");
        checkTrue("HomeWifiRouter.routeUp succeeds", up);

        String routes = HomeWifiStore.readText(new File(fw, "ip4.route"));
        checkTrue("Main-table default route on wlan0 removed", !routes.contains("default via 10.4.0.1 dev wlan0 table main"));
        checkTrue("Table 95 default route installed", routes.contains("default via 10.4.0.1 dev wlan0 table 95"));
        checkTrue("Table 95 subnet route installed", routes.contains("10.4.0.0/16 dev wlan0 table 95"));
        checkTrue("Off-subnet DNS host route installed", routes.contains("10.10.10.100/32 via 10.4.0.1 dev wlan0 metric 1000"));

        String ndcLog = HomeWifiStore.readText(new File(fw, "ndc.log"));
        checkTrue("rmnet0 carrier DNS seeded on routeUp with KitKat-safe quoted space domain",
                ndcLog.contains("resolver setifdns rmnet0   172.16.172.10 172.16.172.20"));
        checkTrue("Car default DNS kept on rmnet0", ndcLog.contains("resolver setdefaultif rmnet0"));
        checkTrue("wlan0 DNS set for mods with KitKat-safe quoted space domain",
                ndcLog.contains("resolver setifdns wlan0   10.10.10.100"));
        checkTrue("Priority 904 source-IP rule installed for wlan0-bound allow_cellular mods",
                HomeWifiStore.readText(new File(fw, "ip4.rule")).contains("904:\tfrom 10.4.0.22/32 table 95"));

        String homedns = HomeWifiStore.readText(new File(fw, "4/nat/HMGAPI_HOMEDNS"));
        checkTrue("Mod service UDP DNS DNAT installed", homedns.contains("-m owner --gid-owner 2951 -p udp --dport 53 -j DNAT --to-destination 10.10.10.100"));
        checkTrue("Mod service TCP DNS DNAT installed", homedns.contains("-m owner --gid-owner 2951 -p tcp --dport 53 -j DNAT --to-destination 10.10.10.100"));

        String manglePost = HomeWifiStore.readText(new File(fw, "4/mangle/POSTROUTING"));
        checkTrue("mangle POSTROUTING jumps wlan0 egress to HMGAPI_HOMEWLAN",
                manglePost.contains("-o wlan0 -j HMGAPI_HOMEWLAN"));
        String homewlan = HomeWifiStore.readText(new File(fw, "4/mangle/HMGAPI_HOMEWLAN"));
        checkTrue("HMGAPI_HOMEWLAN allows RFC1918 LAN CIDRs",
                homewlan.contains("-d 10.0.0.0/8 -j ACCEPT")
                        && homewlan.contains("-d 172.16.0.0/12 -j ACCEPT")
                        && homewlan.contains("-d 192.168.0.0/16 -j ACCEPT"));
        checkTrue("HMGAPI_HOMEWLAN allows Home Wi-Fi mark 0x2951 and gid 2951",
                homewlan.contains("-m mark --mark 0x2951 -j ACCEPT")
                        && homewlan.contains("-m owner --gid-owner 2951 -j ACCEPT"));
        checkTrue("HMGAPI_HOMEWLAN allows registered HMG-API mod app UIDs",
                homewlan.contains("-m owner --uid-owner 10091 -j ACCEPT")
                        && homewlan.contains("-m owner --uid-owner 10072 -j ACCEPT"));
        checkTrue("HMGAPI_HOMEWLAN ends with -j DROP to block non-HMG-API WAN checks",
                homewlan.trim().endsWith("-j DROP"));

        // Verify HomeWifiRouter ADB over TCP firewall, source-IP policy rule 906, and volatile property lifecycle
        boolean adbUp = router.setAdbOverWifi(true, "10.4.0.22", false);
        checkTrue("HomeWifiRouter.setAdbOverWifi(true) succeeds", adbUp);
        String homeadb = HomeWifiStore.readText(new File(fw, "4/filter/HMGAPI_HOMEADB")).trim();
        check("HMGAPI_HOMEADB accepts TCP 5555 on wlan0", "-i wlan0 -p tcp --dport 5555 -j ACCEPT", homeadb);
        String inputChain = HomeWifiStore.readText(new File(fw, "4/filter/INPUT"));
        checkTrue("INPUT jumps to HMGAPI_HOMEADB", inputChain.contains("-j HMGAPI_HOMEADB"));
        String ipRules = HomeWifiStore.readText(new File(fw, "ip4.rule"));
        checkTrue("Priority 906 source-IP rule installed for adbd return traffic",
                ipRules.contains("906:\tfrom 10.4.0.22/32 table 95"));
        check("Volatile service.adb.tcp.port set to 5555",
                "5555", HomeWifiStore.readText(new File(fw, "props/service.adb.tcp.port")));
        checkTrue("NEVER touches persist.service.adb.tcp.enable (protects CarPlay/AA eth0)",
                !new File(fw, "props/persist.service.adb.tcp.enable").exists());
        checkTrue("NEVER touches persist.adb.tcp.port",
                !new File(fw, "props/persist.adb.tcp.port").exists());
        check("adbd stopped and restarted onto TCP 5555",
                "adbd", HomeWifiStore.readText(new File(fw, "props/ctl.start")));

        // Verify routeDown() tears down HMGAPI_HOMEADB, ip rules 904 & 906, restores rmnet0 DNS (even when dhcp.rmnet0.dns* is empty, via /32 host routes!), and resets volatile service.adb.tcp.port=-1
        new File(fw, "props/dhcp.rmnet0.dns1").delete();
        new File(fw, "props/dhcp.rmnet0.dns2").delete();
        new File(fw, "cell-dns.txt").delete();
        File procSample = new File(fw, "proc.route.sample");
        Files.write(procSample.toPath(),
                ("Iface\tDestination\tGateway\tFlags\tRefCnt\tUse\tMetric\tMask\tMTU\tWindow\tIRTT\n"
                        + "rmnet0\t00000000\t2D1F8B0A\t0003\t0\t0\t0\t00000000\t0\t0\t0\n"
                        + "rmnet0\t2D1F8B0A\t00000000\t0005\t0\t0\t0\tFFFFFFFF\t0\t0\t0\n"
                        + "rmnet0\t140ABB67\t2D1F8B0A\t0007\t0\t0\t0\tFFFFFFFF\t0\t0\t0\n"
                        + "rmnet0\t0AAC10AC\t2D1F8B0A\t0007\t0\t0\t0\tFFFFFFFF\t0\t0\t0\n"
                        + "rmnet0\t14AC10AC\t2D1F8B0A\t0007\t0\t0\t0\tFFFFFFFF\t0\t0\t0\n").getBytes("UTF-8"));
        List<String> privProc = new ArrayList<String>();
        List<String> pubProc = new ArrayList<String>();
        HomeWifiRouter.collectRmnetHostRoutesFromProc(procSample, privProc, pubProc);
        check("QMI RIL /32 carrier DNS routes prioritized over public telematics host route",
                Arrays.asList("172.16.172.10", "172.16.172.20"), privProc);
        check("Public /32 telematics host route classified separately (gateway link route excluded)",
                Arrays.asList("103.187.10.20"), pubProc);

        // Also seed fake ip4.route with the Ioniq 5's rmnet0 /32 host routes (no dhcp.rmnet0.dns* props!)
        Files.write(new File(fw, "ip4.route").toPath(),
                (HomeWifiStore.readText(new File(fw, "ip4.route"))
                        + "103.187.10.20 via 10.139.31.45 dev rmnet0 table main\n"
                        + "172.16.172.10 via 10.139.31.45 dev rmnet0 table main\n"
                        + "172.16.172.20 via 10.139.31.45 dev rmnet0 table main\n").getBytes("UTF-8"));
        Files.write(new File(fw, "ndc.log").toPath(), new byte[0]);
        router.routeDown();
        String ndcDown = HomeWifiStore.readText(new File(fw, "ndc.log"));
        checkTrue("rmnet0 carrier DNS harvested from /32 host routes on routeDown",
                ndcDown.contains("resolver setifdns rmnet0   172.16.172.10 172.16.172.20"));
        checkTrue("rmnet0 default resolver restored on routeDown", ndcDown.contains("resolver setdefaultif rmnet0"));
        check("net.dns1 restored on routeDown", "172.16.172.10", HomeWifiStore.readText(new File(fw, "props/net.dns1")));
        check("net.dns2 restored on routeDown", "172.16.172.20", HomeWifiStore.readText(new File(fw, "props/net.dns2")));
        check("cell-dns.txt published for cellular-allowed mods",
                "172.16.172.10\n172.16.172.20", HomeWifiStore.readText(new File(fw, "cell-dns.txt")).trim());
        String routesAfter = HomeWifiStore.readText(new File(fw, "ip4.route"));
        checkTrue("Table 95 flushed on routeDown", !routesAfter.contains("table 95"));
        checkTrue("HMGAPI_HOMEADB chain removed on routeDown", !new File(fw, "4/filter/HMGAPI_HOMEADB").exists());
        checkTrue("HMGAPI_HOMEWLAN chain removed on routeDown", !new File(fw, "4/mangle/HMGAPI_HOMEWLAN").exists());
        checkTrue("mangle POSTROUTING jump to HMGAPI_HOMEWLAN removed on routeDown",
                !HomeWifiStore.readText(new File(fw, "4/mangle/POSTROUTING")).contains("HMGAPI_HOMEWLAN"));
        String rulesAfter = HomeWifiStore.readText(new File(fw, "ip4.rule"));
        checkTrue("ip rule 904 removed on routeDown", !rulesAfter.contains("904:"));
        checkTrue("ip rule 906 removed on routeDown", !rulesAfter.contains("906:"));
        check("Volatile service.adb.tcp.port reset to -1 (USB-only)",
                "-1", HomeWifiStore.readText(new File(fw, "props/service.adb.tcp.port")));

        // Verify coexistence when owner ALSO has Open-HMG/hmgapi-adb Wi-Fi toggle enabled (persist.adb.tcp.port=5555)
        new File(fw, "props").mkdirs();
        Files.write(new File(fw, "props/persist.adb.tcp.port").toPath(), "5555".getBytes("UTF-8"));
        Files.write(new File(fw, "props/service.adb.tcp.port").toPath(), "".getBytes("UTF-8"));
        new File(fw, "props/ctl.stop").delete();
        new File(fw, "props/ctl.start").delete();

        router.setAdbOverWifi(true, "10.4.0.22", false);
        checkTrue("With persist.adb.tcp.port=5555 already set, adbd is NOT bounced unnecessarily",
                !new File(fw, "props/ctl.stop").exists());
        checkTrue("HMGAPI_HOMEADB still installed so home LAN subnet can reach :5555",
                new File(fw, "4/filter/HMGAPI_HOMEADB").isFile());

        router.setAdbOverWifi(false, "", false);
        check("Teardown preserves persist.adb.tcp.port=5555",
                "5555", HomeWifiStore.readText(new File(fw, "props/persist.adb.tcp.port")));
        check("Teardown leaves service.adb.tcp.port empty so permanent hotspot ADB stays up",
                "", HomeWifiStore.readText(new File(fw, "props/service.adb.tcp.port")));
        checkTrue("adbd NOT stopped when persist.adb.tcp.port=5555 is active",
                !new File(fw, "props/ctl.stop").exists());
    }

    private static void testSlowSoftApDisablingAndRapManualScanHandoff() throws Exception {
        File root = Files.createTempDirectory("hw-ap-disabling").toFile();
        try {
            HomeWifiStore store = new HomeWifiStore(root);
            FakeWifiPlatform plat = new FakeWifiPlatform();
            plat.holdDisablingOnStop = true; // disableSoftAp enters AP_STATE_DISABLING (10) instead of instant 11
            plat.nowMs = 10000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", true, true, false, false, 85, false);

            HomeWifiController ctl = new HomeWifiController(store, plat);
            ctl.handleCommand(Arrays.asList("join", "GarageNet", "garage-pass-99"));
            ctl.start();

            check("Enters disabling_ap on park while SoftAP is stopping",
                    "disabling_ap", Json.object(ctl.statusJson()).get("phase"));
            check("Zero premature setWifiEnabled(true) calls initially",
                    Integer.valueOf(0), Integer.valueOf(plat.setWifiEnabledCalls));

            // Simulate 62 seconds of GalReceiver / hostapd socket teardown while apState == AP_STATE_DISABLING (10)
            for (int sec = 1; sec <= 62; sec++) {
                plat.nowMs += 1000L;
                plat.fireTimer(HomeWifiController.TAG_AP_FALLBACK);
                ctl.tickVehicleAndHealth();
            }
            check("Stays in disabling_ap across 62s AP_STATE_DISABLING without wedging WifiStateMachine",
                    "disabling_ap", Json.object(ctl.statusJson()).get("phase"));
            check("setWifiEnabled(true) NEVER called while SoftAP is still AP_STATE_DISABLING",
                    Integer.valueOf(0), Integer.valueOf(plat.setWifiEnabledCalls));

            // At +63s SoftAP finally reaches AP_STATE_DISABLED (11)
            plat.softApStateOverride = WifiPlatform.AP_STATE_DISABLED;
            plat.nowMs += 1000L;
            plat.fireTimer(HomeWifiController.TAG_AP_FALLBACK);
            check("setWifiEnabled(true) called cleanly once SoftAP reaches AP_STATE_DISABLED",
                    Integer.valueOf(1), Integer.valueOf(plat.setWifiEnabledCalls));

            // Verify slow 63s SoftAP teardown did NOT eat into wpa_supplicant's 120s scan window:
            // advancing +100s (total 163s since park, but only 100s since WIFI_READY) must still be scanning!
            plat.nowMs += 100000L;
            ctl.tickVehicleAndHealth();
            checkTrue("Full 2-minute scan window preserved after slow SoftAP stop",
                    plat.holdWifiLock && !"sleep".equals(Json.object(ctl.statusJson()).get("phase")));

            // Connect to GarageNet cleanly
            int ip = ipToInt(192, 168, 1, 88);
            int gw = ipToInt(192, 168, 1, 1);
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.COMPLETED, plat.lastEnabledNetId, "GarageNet", "aa:bb:cc:dd:ee:88",
                    -58, 5180, ip, ip, gw, ipToInt(255, 255, 255, 0), gw, 0);
            ctl.onSupplicantStateChanged(WifiPlatform.SupState.COMPLETED, false);
            check("Connected after slow SoftAP stop", "connected", Json.object(ctl.statusJson()).get("phase"));

            // Now test RAP manual scan ("Live Wi-Fi scan in Park" while power=adm) auto-exiting on IG_ON:
            plat.holdDisablingOnStop = false;
            plat.softApStateOverride = -1;
            plat.nowMs += 5000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("on", false, true, false, false, 85, false);
            ctl.tickVehicleAndHealth();
            checkTrue("Driving restores SoftAP", plat.softApActive);

            // Enter RAP (power=adm, parked=false, doors closed) and open Home Wi-Fi UI scan
            plat.nowMs += 5000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", false, true, false, false, 85, false, 1, 1);
            ctl.tickVehicleAndHealth();
            ctl.handleCommand(Arrays.asList("now", "0")); // manual scan started while power=adm (!isPowerOn)
            ctl.onApStateChanged(WifiPlatform.AP_STATE_DISABLED);
            checkTrue("Manual scan active in RAP", !plat.softApActive && plat.wifiState == WifiPlatform.WIFI_STATE_ENABLED);

            // Driver switches car back ON (IG_ON) while still in Park (gearPark=true):
            // Must immediately exit client mode and restore Mode 2 SoftAP for Wireless AA/CarPlay!
            plat.nowMs += 5000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("on", false, true, false, false, 85, false, 1, 1);
            ctl.tickVehicleAndHealth();
            checkTrue("RAP manual scan automatically restores Mode 2 SoftAP on IG_ON in Park",
                    plat.softApActive && plat.wifiState == WifiPlatform.WIFI_STATE_DISABLED);
            check("Phase returns to standby on IG_ON after RAP scan",
                    "standby", Json.object(ctl.statusJson()).get("phase"));
        } finally {
            deleteRec(root);
        }
    }

    private static void testSilentDelayModeBackgroundWakeFastRelease() throws Exception {
        File root = Files.createTempDirectory("hw-silent-wake").toFile();
        try {
            HomeWifiStore store = new HomeWifiStore(root);
            store.upsertOwnerProfile("MyHome", "homepassword", true, "[WPA2-PSK-CCMP][ESS]", true);

            FakeWifiPlatform plat = new FakeWifiPlatform();
            // Simulate silent Bluelink/BCM cold boot directly into delay_mode (pwrSt=6, never power=on)
            plat.vehicle = new WifiPlatform.VehicleSnapshot("delay_mode", false, false, false, false, 82, false, 1, 1);
            HomeWifiController ctl = new HomeWifiController(store, plat);
            ctl.start();

            // After 5s (SILENT_WAKE_OFF_DELAY_MS), client Wi-Fi starts scanning immediately without waiting 30s
            plat.nowMs += 5500L;
            ctl.tickVehicleAndHealth();
            ctl.onApStateChanged(WifiPlatform.AP_STATE_DISABLED);
            checkTrue("Silent delay_mode wake starts scanning after 5s",
                    plat.wifiState == WifiPlatform.WIFI_STATE_ENABLED);

            // At +20s away from home: still scanning
            plat.nowMs += 20000L;
            ctl.tickVehicleAndHealth();
            checkTrue("Silent delay_mode wake still scanning at +20s",
                    plat.wifiState == WifiPlatform.WIFI_STATE_ENABLED);

            // At +36s (>= SILENT_WAKE_ACQUIRE_TIMEOUT_MS=35s) with 0 saved SSIDs seen: releases Wi-Fi & power lock!
            plat.nowMs += 16000L;
            ctl.tickVehicleAndHealth();
            checkTrue("Silent delay_mode wake away from home shuts down Wi-Fi & power lock after 35s",
                    plat.wifiState == WifiPlatform.WIFI_STATE_DISABLED && !plat.holdParkedPower);
            check("Silent delay_mode wake enters sleep phase",
                    "sleep", Json.object(ctl.statusJson()).get("phase"));
            Map<String, Object> silentKa = Json.object(
                    HomeWifiStore.readText(new File(root, "data/hmgapi/public/keepawake.json")));
            check("Silent delay_mode wake publishes awayFromHome=true in keepawake.json for peer mods",
                    Boolean.TRUE, silentKa.get("awayFromHome"));
        } finally {
            deleteRec(root);
        }
    }

    private static void testDoorWakeSquashedProjectionSoftApRestoredOnIgOn() throws Exception {
        File root = Files.createTempDirectory("hw-doorwake-ap").toFile();
        try {
            File stateDir = new File(root, "data/hmgapi/state");
            stateDir.mkdirs();
            Files.write(new File(stateDir, "wifi.txt").toPath(),
                    "projection wireless-carplay-aa\nhome hmgapi\n".getBytes("UTF-8"));
            HomeWifiStore store = new HomeWifiStore(root);
            FakeWifiPlatform plat = new FakeWifiPlatform();
            // Cold boot away from home in delay_mode (driver opened door at +17s); stock Mode 2 SoftAP is up initially
            plat.vehicle = new WifiPlatform.VehicleSnapshot("delay_mode", false, false, false, false, 82, false, 0, 0);
            HomeWifiController ctl = new HomeWifiController(store, plat);
            ctl.start();
            check("Session stays inactive during initial delay_mode window",
                    "standby", Json.object(ctl.statusJson()).get("phase"));

            // At +18.6s OpenLink's Dark Guard squashes SoftAP before HomeWifiController enters client mode,
            // leaving SoftAP in AP_STATE_DISABLING (10) / AP_STATE_DISABLED (11)
            plat.softApActive = false;
            plat.softApStateOverride = WifiPlatform.AP_STATE_DISABLING;
            plat.lastRestoredApMode = -1;

            // At +19.9s driver presses START (delay_mode -> on)
            plat.nowMs += 2500L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("on", false, true, false, false, 82, false, 1, 0);
            ctl.tickVehicleAndHealth();

            check("Mode 2 projection SoftAP restored on delay_mode -> on transition",
                    Integer.valueOf(2), Integer.valueOf(plat.lastRestoredApMode));
            checkTrue("SoftAP active again for Wireless CarPlay / Android Auto", plat.softApActive);
        } finally {
            deleteRec(root);
        }
    }

    private static void testDriverEntryGraceProjectionPreStartAndBootSoftApSelfHeal() throws Exception {
        File root = Files.createTempDirectory("hw-entry-grace").toFile();
        try {
            File stateDir = new File(root, "data/hmgapi/state");
            stateDir.mkdirs();
            Files.write(new File(stateDir, "wifi.txt").toPath(),
                    "projection wireless-carplay-aa\nhome\n".getBytes("UTF-8"));
            HomeWifiStore store = new HomeWifiStore(root);
            store.upsertOwnerProfile("Garage5G", "garage-password", true, "[WPA2-PSK-CCMP][ESS]", true);

            // 1. Locked-cabin silent delay_mode wake: must NEVER enter Driver Entry Grace or fast-start projection!
            FakeWifiPlatform silentPlat = new FakeWifiPlatform();
            silentPlat.vehicle = new WifiPlatform.VehicleSnapshot("delay_mode", false, true, false, false, 85, false, 1, 1);
            HomeWifiController silentCtl = new HomeWifiController(store, silentPlat);
            silentCtl.start();
            check("Silent locked delay_mode wake never calls fastStartProjectionStack",
                    Integer.valueOf(0), Integer.valueOf(silentPlat.fastStartCalls));
            checkTrue("Silent locked delay_mode wake never sets fast-start approval marker",
                    !silentPlat.fastStartMarkerPresent);

            // 2. Cold delay_mode boot with door open & unlocked in Park (doorsClosed=0, doorsLocked=0, gearPark=true):
            //    Enters 45s Driver Entry Grace, self-heals squashed Mode 2 SoftAP, and fast-starts projection!
            FakeWifiPlatform gracePlat = new FakeWifiPlatform();
            gracePlat.softApActive = false; // squashed at boot
            gracePlat.bootCompleted = false; // sys.boot_completed still 0 initially
            gracePlat.vehicle = new WifiPlatform.VehicleSnapshot("delay_mode", false, true, false, false, 85, false, 0, 0);
            HomeWifiController graceCtl = new HomeWifiController(store, gracePlat);
            graceCtl.start();

            check("Driver Entry Grace keeps controller in standby even with doorsClosed=0 + gearPark=true",
                    "standby", Json.object(graceCtl.statusJson()).get("phase"));
            checkTrue("Driver Entry Grace does NOT pre-latch parked power", !gracePlat.holdParkedPower);
            check("Squashed Mode 2 SoftAP self-healed during Driver Entry Grace",
                    Integer.valueOf(2), Integer.valueOf(gracePlat.lastRestoredApMode));
            check("Projection fast-start waits while sys.boot_completed=0",
                    Integer.valueOf(0), Integer.valueOf(gracePlat.fastStartCalls));

            // 400ms later sys.boot_completed flips to 1 -> TAG_PROJ_FASTSTART fires without waiting 4s!
            gracePlat.bootCompleted = true;
            gracePlat.nowMs += 400L;
            gracePlat.fireTimer(HomeWifiController.TAG_PROJ_FASTSTART);
            check("Projection fast-start fires on 400ms poll as soon as boot_completed=1",
                    Integer.valueOf(1), Integer.valueOf(gracePlat.fastStartCalls));
            check("Fast-start reason is driver_entry_grace",
                    "driver_entry_grace", gracePlat.lastFastStartReason);
            checkTrue("Fast-start approval marker active during Driver Entry Grace",
                    gracePlat.fastStartMarkerPresent);

            // Still in grace at +25s while driver sits unlocked (doorsClosed=1, doorsLocked=0)
            gracePlat.nowMs += 25000L;
            gracePlat.vehicle = new WifiPlatform.VehicleSnapshot("delay_mode", false, true, false, false, 85, false, 1, 0);
            graceCtl.tickVehicleAndHealth();
            check("Still in standby at +25s while driver is seated & unlocked",
                    "standby", Json.object(graceCtl.statusJson()).get("phase"));
            check("Projection fast-start remains strictly one-shot per boot",
                    Integer.valueOf(1), Integer.valueOf(gracePlat.fastStartCalls));

            // Driver exits, closes door, and locks car (doorsClosed=1, doorsLocked=1) -> immediate grace exit!
            gracePlat.nowMs += 2000L;
            gracePlat.vehicle = new WifiPlatform.VehicleSnapshot("delay_mode", false, true, false, false, 85, false, 1, 1);
            graceCtl.tickVehicleAndHealth();
            checkTrue("Re-locking car immediately clears fast-start approval marker",
                    !gracePlat.fastStartMarkerPresent);
            checkTrue("Re-locking car immediately starts parked Home Wi-Fi session",
                    !gracePlat.softApActive);

            // 3. 45s timeout when car stays unlocked in delay_mode without IG ON
            FakeWifiPlatform timeoutPlat = new FakeWifiPlatform();
            timeoutPlat.vehicle = new WifiPlatform.VehicleSnapshot("delay_mode", false, true, false, false, 85, false, 1, 0);
            HomeWifiController timeoutCtl = new HomeWifiController(store, timeoutPlat);
            timeoutCtl.start();
            checkTrue("Unlocked cold delay_mode starts in Driver Entry Grace", timeoutPlat.softApActive);
            timeoutPlat.nowMs += 45500L;
            timeoutCtl.tickVehicleAndHealth();
            checkTrue("45s timeout clears fast-start marker and hands off to parked Home Wi-Fi",
                    !timeoutPlat.fastStartMarkerPresent && !timeoutPlat.softApActive);

            // 4. Normal power=on cold boot with squashed Mode 2 SoftAP (no false->true power transition!)
            FakeWifiPlatform onPlat = new FakeWifiPlatform();
            onPlat.softApActive = false;
            onPlat.vehicle = new WifiPlatform.VehicleSnapshot("on", false, true, false, false, 90, false, 1, 0);
            HomeWifiController onCtl = new HomeWifiController(store, onPlat);
            onCtl.start();
            check("Cold power=on boot self-heals squashed Mode 2 SoftAP immediately",
                    Integer.valueOf(2), Integer.valueOf(onPlat.lastRestoredApMode));
            check("Cold power=on boot triggers fastStartProjectionStack",
                    Integer.valueOf(1), Integer.valueOf(onPlat.fastStartCalls));
            check("Cold power=on fast-start reason is power_on", "power_on", onPlat.lastFastStartReason);
        } finally {
            deleteRec(root);
        }
    }

    private static void testRemoteClimateIgnitionGuardAndTcuWakeClassification() throws Exception {
        // 1. Ignition promotion guard: ADM promotes ign=1 ONLY after ign has dropped to 0 since leaving power=on,
        //    so ACC_ON (0) -> ADM (2) power-off never mis-promotes back to "on" while BCM getIGNStatus() lags!
        checkTrue("ADM does NOT promote lagging ign=1 during ACC_ON -> ADM power-off (sawIgnOffSincePowerOn=false)",
                !WifiPlatform.shouldPromoteIgnitionToPowerOn("adm", true, 1, 1, false)
                        && !WifiPlatform.shouldPromoteIgnitionToPowerOn("adm", true, 0, 0, false));
        checkTrue("ADM promotes ign=1 to power=on once ign dropped to 0 while parked (sawIgnOffSincePowerOn=true)",
                WifiPlatform.shouldPromoteIgnitionToPowerOn("adm", true, 1, 1, true)
                        && WifiPlatform.shouldPromoteIgnitionToPowerOn("adm", true, 1, 1));
        checkTrue("Locked+closed delay_mode (Remote Climate) does NOT promote ign=1 to power=on",
                !WifiPlatform.shouldPromoteIgnitionToPowerOn("delay_mode", true, 1, 1));
        checkTrue("Cold-boot delay_mode with unknown lock state does NOT prematurely promote ign=1",
                !WifiPlatform.shouldPromoteIgnitionToPowerOn("delay_mode", true, -1, -1));
        checkTrue("Unlocked delay_mode promotes ign=1 to power=on immediately on driver approach",
                WifiPlatform.shouldPromoteIgnitionToPowerOn("delay_mode", true, 0, 1));
        checkTrue("Open-door delay_mode promotes ign=1 to power=on immediately",
                WifiPlatform.shouldPromoteIgnitionToPowerOn("delay_mode", true, 1, 0));
        checkTrue("preparing_off and off never promote ign=1 to power=on",
                !WifiPlatform.shouldPromoteIgnitionToPowerOn("preparing_off", true, 0, 0)
                        && !WifiPlatform.shouldPromoteIgnitionToPowerOn("off", true, 0, 0));

        // 2. Clean overnight TCU wake classification vs same-boot restart
        File root = Files.createTempDirectory("hmg-wifi-tcu-wake").toFile();
        try {
            HomeWifiFlightLog fl = new HomeWifiFlightLog(new File(root, "wifi"));
            fl.recordDaemonStart("boot-tcu-1", 1700000000L, 5000L, 0L);
            fl.markSessionActive("boot-tcu-1", 1700000180L, 185000L, "searching", "delay_mode", "pwr=delay_mode");

            // Next cold boot after MICOM shut down unattended TCU wake without PREPARE_OFF
            fl.recordDaemonStart("boot-drive-2", 1700028800L, 4200L, 0L);
            String pubAfterTcu = fl.readPublicTail(65536);
            checkTrue("Cross-boot delay_mode marker logged as PRIOR_TCU_WAKE_END (TCU_WAKE_OFF)",
                    pubAfterTcu.contains("PRIOR_TCU_WAKE_END")
                            && pubAfterTcu.contains("outcome=TCU_WAKE_OFF")
                            && !pubAfterTcu.contains("UNEXPECTED_POWER_CUT"));

            // Same-boot daemon crash/restart during delay_mode MUST still log UNEXPECTED_POWER_CUT
            fl.markSessionActive("boot-drive-2", 1700028900L, 104200L, "searching", "delay_mode", "pwr=delay_mode");
            fl.recordDaemonStart("boot-drive-2", 1700028905L, 109200L, 0L);
            String pubAfterSameBoot = fl.readPublicTail(65536);
            checkTrue("Same-boot process restart in delay_mode still logs UNEXPECTED_POWER_CUT",
                    pubAfterSameBoot.contains("UNEXPECTED_POWER_CUT")
                            && pubAfterSameBoot.contains("outcome=PROC_RESTART_SAME_BOOT"));
        } finally {
            deleteRec(root);
        }
    }

    private static void testHomeAssistantDelegatedPeerLeaseAndSleepRequest() throws Exception {
        File root = Files.createTempDirectory("hw-ha-peer").toFile();
        try {
            HomeWifiStore store = new HomeWifiStore(root);
            store.upsertOwnerProfile("GarageHA", "garage-ha-secret", true, "[WPA2-PSK-CCMP][ESS]", true);
            // Owner disabled Home Wi-Fi's own timer ("off"), relying on Home Assistant's 15m peer lease
            store.setKeepAwakePolicy("off", "off");

            FakeWifiPlatform plat = new FakeWifiPlatform();
            plat.bootId = "boot-ha-1";
            plat.nowMs = 20000L;

            String haJson = "{\"bootId\":\"boot-ha-1\",\"peer\":\"hmgapi-homeassistant\","
                    + "\"delegatedPlatformControl\":true,\"sleepRequested\":false,"
                    + "\"active\":true,\"unlimited\":false,\"cutBy12vFloor\":false,\"flushingFinalSync\":false,"
                    + "\"expiresAtElapsedMs\":" + (plat.nowMs + 900000L)
                    + ",\"remainingSec\":900,\"updatedAtElapsedMs\":" + plat.nowMs + "}\n";
            HomeWifiKeepAwake.PeerLease parsed = HomeWifiKeepAwake.parsePeerLeaseJson(haJson);
            checkTrue("HA peer lease parses delegatedPlatformControl=true",
                    parsed != null && parsed.delegatedPlatformControl && !parsed.sleepRequested);
            checkTrue("HA peer lease is fresh and active", parsed.isFreshAndActive("boot-ha-1", plat.nowMs));

            HomeWifiKeepAwake.PeerLease legacyOl = HomeWifiKeepAwake.parsePeerLeaseJson(
                    "{\"bootId\":\"boot-ha-1\",\"active\":true,\"unlimited\":false,\"cutBy12vFloor\":false,"
                            + "\"expiresAtElapsedMs\":999999,\"remainingSec\":900,\"updatedAtElapsedMs\":20000}\n");
            checkTrue("Legacy OpenLink lease keeps delegatedPlatformControl=false",
                    legacyOl != null && !legacyOl.delegatedPlatformControl);

            File peerFile = new File(root, "data/hmgapi/public/openlink-keepawake.json");
            peerFile.getParentFile().mkdirs();
            Files.write(peerFile.toPath(), haJson.getBytes("UTF-8"));

            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", true, true, false, false, 89, false);
            HomeWifiController ctl = new HomeWifiController(store, plat);
            ctl.start();
            ctl.onApStateChanged(WifiPlatform.AP_STATE_DISABLED);

            int ip = ipToInt(192, 168, 10, 42);
            int gw = ipToInt(192, 168, 10, 1);
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.COMPLETED, 10, "GarageHA", "aa:bb:cc:dd:ee:42",
                    -54, 5180, ip, ip, gw, ipToInt(255, 255, 255, 0), gw, 0);
            ctl.onSupplicantStateChanged(WifiPlatform.SupState.COMPLETED, false);
            ctl.tickVehicleAndHealth();

            checkTrue("HA peer lease holds parked power when Home Wi-Fi own code is off", plat.holdParkedPower);
            Map<String, Object> ownKa = Json.object(HomeWifiStore.readText(new File(root, "data/hmgapi/public/keepawake.json")));
            check("keepawake.json reports own active=false when own code is off", Boolean.FALSE, ownKa.get("active"));
            check("keepawake.json reports effectiveActive=true while HA peer lease holds power",
                    Boolean.TRUE, ownKa.get("effectiveActive"));

            // Now owner triggers Sleep Now in Home Assistant (even if Home Wi-Fi's own timer was 30m!):
            store.setKeepAwakePolicy("30m", "plugged");
            plat.nowMs += 5000L;
            String sleepJson = "{\"bootId\":\"boot-ha-1\",\"peer\":\"hmgapi-homeassistant\","
                    + "\"delegatedPlatformControl\":true,\"sleepRequested\":true,"
                    + "\"active\":false,\"unlimited\":false,\"cutBy12vFloor\":false,\"flushingFinalSync\":false,"
                    + "\"expiresAtElapsedMs\":0,\"remainingSec\":0,\"updatedAtElapsedMs\":" + plat.nowMs + "}\n";
            Files.write(peerFile.toPath(), sleepJson.getBytes("UTF-8"));
            ctl.tickVehicleAndHealth();

            checkTrue("HA sleepRequested=true immediately releases parked power and Wi-Fi lock",
                    !plat.holdParkedPower && !plat.holdWifiLock);
            check("HA sleepRequested=true transitions controller to sleep phase",
                    "sleep", Json.object(ctl.statusJson()).get("phase"));
            Map<String, Object> sleepKa = Json.object(HomeWifiStore.readText(new File(root, "data/hmgapi/public/keepawake.json")));
            check("keepawake.json reports effectiveActive=false after sleepRequested",
                    Boolean.FALSE, sleepKa.get("effectiveActive"));
        } finally {
            deleteRec(root);
        }
    }

    private static void testManualParkScanPowerOffKeepsAdmPreLatchContinuously() throws Exception {
        File root = Files.createTempDirectory("hw-manual-park-off").toFile();
        try {
            HomeWifiStore store = new HomeWifiStore(root);
            store.setKeepAwakePolicy("1h", "plugged");
            FakeWifiPlatform plat = new FakeWifiPlatform();
            plat.vehicle = new WifiPlatform.VehicleSnapshot("on", false, true, false, false, 93, false, 1, 0);
            HomeWifiController ctl = new HomeWifiController(store, plat);
            ctl.start();

            // 1. User taps "Scan & Connect Now" while READY in Park, then joins & connects WorkNet (10.32.47.5)
            ctl.handleCommand(Arrays.asList("scan", "0"));
            ctl.onApStateChanged(WifiPlatform.AP_STATE_DISABLED);
            ctl.handleCommand(Arrays.asList("connect", "WorkNet", "work-secret-99"));
            int ip = ipToInt(10, 32, 47, 5);
            int gw = ipToInt(10, 32, 47, 1);
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.COMPLETED, plat.lastEnabledNetId, "WorkNet", "aa:bb:cc:dd:ee:05",
                    -48, 2427, ip, ip, gw, ipToInt(255, 255, 255, 0), gw, 0);
            ctl.onSupplicantStateChanged(WifiPlatform.SupState.COMPLETED, false);
            check("Connected to WorkNet in manual Park session", "connected", Json.object(ctl.statusJson()).get("phase"));
            checkTrue("No parked power hold while car is ON", !plat.holdParkedPower);

            // 2. User presses Power Off -> MICOM transitions ACC_ON (0) -> ADM (2) while doorsClosed=1 (offLong == false!)
            plat.nowMs += 5000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", false, true, false, false, 93, false, 1, 0);
            ctl.tickVehicleAndHealth();

            checkTrue("Manual Park handoff on IG_OFF immediately preserves ADM pre-latch power hold (zero PWRKEEP_STOP dip)",
                    plat.holdParkedPower && plat.holdWifiLock);
            check("Manual flag cleared cleanly on IG_OFF handoff",
                    Boolean.FALSE, Json.object(ctl.statusJson()).get("manual"));
            check("Connected phase preserved without reconnect glitch on IG_OFF",
                    "connected", Json.object(ctl.statusJson()).get("phase"));

            // 3. Driver opens door 2s later -> offLong becomes true and 1h keep-awake verdict takes over seamlessly
            plat.nowMs += 2000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", false, true, false, false, 93, false, 0, 0);
            ctl.tickVehicleAndHealth();
            checkTrue("1h parked keep-awake continues holding power seamlessly on door open",
                    plat.holdParkedPower && plat.holdWifiLock);
            checkTrue("1h remainingSec populated on door open",
                    ((Number) Json.object(ctl.statusJson()).get("keepAwakeRemainingSec")).intValue() > 3500);

            // 4. Also verify direct 'connect SavedNet' from standby while READY in Park sets manualStartedWhilePowerOn
            plat.nowMs += 5000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("on", false, true, false, false, 93, false, 1, 0);
            ctl.tickVehicleAndHealth();
            check("IG_ON restores standby", "standby", Json.object(ctl.statusJson()).get("phase"));

            ctl.handleCommand(Arrays.asList("connect", "WorkNet"));
            ctl.onApStateChanged(WifiPlatform.AP_STATE_DISABLED);
            check("Direct connect in Park sets manual=true",
                    Boolean.TRUE, Json.object(ctl.statusJson()).get("manual"));
            plat.nowMs += 2000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", false, true, false, false, 93, false, 1, 0);
            ctl.tickVehicleAndHealth();
            check("Direct connect in Park clears manual=false on IG_OFF handoff",
                    Boolean.FALSE, Json.object(ctl.statusJson()).get("manual"));
            checkTrue("Direct connect in Park holds ADM pre-latch power on IG_OFF",
                    plat.holdParkedPower);
        } finally {
            deleteRec(root);
        }
    }

    private static void testDisallowedDashcamContentionDuringFastConnectAndScan() throws Exception {
        File root = Files.createTempDirectory("hw-dashcam-contention").toFile();
        try {
            HomeWifiStore store = new HomeWifiStore(root);
            store.upsertOwnerProfile("HomeNet", "home-pass-123", true, "[WPA2-PSK-CCMP][ESS]", true);

            FakeWifiPlatform plat = new FakeWifiPlatform();
            int dashcamId = plat.upsertWifiNetwork("JsKiaEV6FITCAMX", "12345678", false, "[WPA2-PSK-CCMP][ESS]", true);
            plat.vehicle = new WifiPlatform.VehicleSnapshot("on", false, true, false, false, 93, false, 1, 0);
            HomeWifiController ctl = new HomeWifiController(store, plat);
            ctl.start();

            // Start "Live Wi-Fi scan in Park" while away from HomeNet -> kicks off fast=true connect to HomeNet
            ctl.handleCommand(Arrays.asList("scan", "0"));
            ctl.onApStateChanged(WifiPlatform.AP_STATE_DISABLED);
            check("Initial fast-connect targets HomeNet", "connecting", Json.object(ctl.statusJson()).get("phase"));

            // Simulate fitcamx-gen5w background service forcing association to dashcam AP (SupState.COMPLETED)
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.COMPLETED, dashcamId, "JsKiaEV6FITCAMX", "11:22:33:44:55:66",
                    -42, 2437, 0, 0, 0, 0, 0, 0);
            int beforeDisc = plat.disconnectCalls;

            // 1. Association watchdog at +5.5s must evict COMPLETED dashcam via disconnect + settle (not no-op reconnect!)
            plat.nowMs += 5500L;
            plat.fireTimer(HomeWifiController.TAG_ASSOC_WATCHDOG);
            checkTrue("Assoc watchdog disconnects disallowed COMPLETED dashcam AP",
                    plat.disconnectCalls > beforeDisc && plat.disabledInRamIds.contains(Integer.valueOf(dashcamId)));
            checkTrue("Assoc watchdog schedules ASSOC_SETTLE after evicting dashcam AP",
                    plat.timers.containsKey(HomeWifiController.TAG_ASSOC_SETTLE));

            // 2. Fast-connect fallback at +8s must NOT be fooled by SupState.COMPLETED on disallowed dashcam AP:
            //    must drop out of fast=true immediately into scanning instead of burning 25s of ASSOC_RETRY!
            int beforeFastDisc = plat.disconnectCalls;
            plat.nowMs += 2500L;
            plat.fireTimer(HomeWifiController.TAG_FAST_FALLBACK);
            checkTrue("TAG_FAST_FALLBACK evicts disallowed dashcam AP",
                    plat.disconnectCalls > beforeFastDisc);
            check("TAG_FAST_FALLBACK yields immediately to scanning phase at +8s",
                    "scanning", Json.object(ctl.statusJson()).get("phase"));

            // 3. While sitting in scanning phase typing a password, maintainActiveSession evicts background dashcam hijack
            int beforeHealthDisc = plat.disconnectCalls;
            ctl.tickVehicleAndHealth();
            checkTrue("Active scanning health tick evicts background dashcam association",
                    plat.disconnectCalls > beforeHealthDisc);
        } finally {
            deleteRec(root);
        }
    }

    private static void testHotspotRoamAssociatingWatchdogAndManualUnwedge() throws Exception {
        File root = Files.createTempDirectory("hwifi-roam").toFile();
        try {
            HomeWifiStore store = new HomeWifiStore(root);
            store.upsertOwnerProfile("PhoneHotspot", "hotspotpass123", true, "[WPA2-PSK-CCMP][ESS]", true);
            store.recordConnectedNow("PhoneHotspot", 1700000100L);

            FakeWifiPlatform plat = new FakeWifiPlatform();
            plat.vehicle = new WifiPlatform.VehicleSnapshot("on", false, true);
            HomeWifiController ctl = new HomeWifiController(store, plat);
            ctl.start();

            // 1. Start manual Park scan and connect on 5 GHz (5220 MHz)
            ctl.handleCommand(Arrays.asList("scan", "0"));
            plat.softApActive = false;
            ctl.onApStateChanged(WifiPlatform.AP_STATE_DISABLED);
            plat.wifiState = WifiPlatform.WIFI_STATE_ENABLED;
            ctl.onWifiStateChanged(WifiPlatform.WIFI_STATE_ENABLED);

            int hotspotNetId = plat.lastEnabledNetId;
            int ip = ipToInt(10, 32, 47, 5);
            int gw = ipToInt(10, 32, 47, 1);
            int dns = ipToInt(8, 8, 8, 8);
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.COMPLETED, hotspotNetId, "PhoneHotspot", "aa:bb:cc:dd:ee:01",
                    -43, 5220, ip, ip, gw, dns, 0, 144);
            ctl.onSupplicantStateChanged(WifiPlatform.SupState.COMPLETED, false);
            check("Initial 5 GHz hotspot connection established", "connected", Json.object(ctl.statusJson()).get("phase"));

            // 2. Hotspot band-steers 5220 -> 2417 MHz, putting bcmdhd into ASSOCIATING without DISCONNECTED
            plat.nowMs += 19000L;
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.ASSOCIATING, hotspotNetId, "PhoneHotspot", "aa:bb:cc:dd:ee:02",
                    -40, 2417, 0, 0, 0, 0, 0, 0);
            ctl.tickVehicleAndHealth();
            check("LINK_LOST with sup=ASSOCIATING transitions to tracked connecting phase",
                    "connecting", Json.object(ctl.statusJson()).get("phase"));
            checkTrue("LINK_LOST with sup=ASSOCIATING arms TAG_ASSOC_WATCHDOG",
                    plat.timers.containsKey(HomeWifiController.TAG_ASSOC_WATCHDOG));

            // 3. bcmdhd wedges in ASSOCIATING -> TAG_ASSOC_WATCHDOG fires, disconnects, settles, and reconnects on 2.4 GHz
            int beforeDisc = plat.disconnectCalls;
            int beforeRec = plat.reconnectCalls;
            plat.nowMs += 5000L;
            plat.fireTimer(HomeWifiController.TAG_ASSOC_WATCHDOG);
            checkTrue("Watchdog disconnects wedged bcmdhd roam", plat.disconnectCalls > beforeDisc);
            checkTrue("Watchdog schedules ASSOC_SETTLE", plat.timers.containsKey(HomeWifiController.TAG_ASSOC_SETTLE));
            plat.nowMs += 500L;
            plat.fireTimer(HomeWifiController.TAG_ASSOC_SETTLE);
            checkTrue("Watchdog reconnects after settle", plat.reconnectCalls > beforeRec);

            // 4. Suppose bcmdhd finishes associating silently while controller is in scanning (no COMPLETED broadcast edge)
            ctl.handleCommand(Arrays.asList("scan", "0"));
            // Force a wedged ASSOCIATING state >= 2s, verify explicit Rescan unwedges it
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.ASSOCIATING, hotspotNetId, "PhoneHotspot", "aa:bb:cc:dd:ee:02",
                    -35, 2417, 0, 0, 0, 0, 0, 0);
            plat.nowMs += 2500L;
            int discBeforeRescan = plat.disconnectCalls;
            ctl.handleCommand(Arrays.asList("scan", "0"));
            checkTrue("Explicit Rescan Networks unwedges stalled ASSOCIATING supplicant",
                    plat.disconnectCalls > discBeforeRescan);

            // And explicit Connect while stuck in ASSOCIATING also unwedges + reconnects immediately
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.ASSOCIATING, hotspotNetId, "PhoneHotspot", "aa:bb:cc:dd:ee:02",
                    -35, 2417, 0, 0, 0, 0, 0, 0);
            int discBeforeConnect = plat.disconnectCalls;
            int recBeforeConnect = plat.reconnectCalls;
            ctl.handleCommand(Arrays.asList("connect", "PhoneHotspot"));
            checkTrue("Explicit Connect unwedges stalled ASSOCIATING supplicant and reconnects",
                    plat.disconnectCalls > discBeforeConnect && plat.reconnectCalls > recBeforeConnect);

            // 5. Silent COMPLETED while in scanning phase is recovered automatically on health tick
            plat.timers.remove(HomeWifiController.TAG_ASSOC_WATCHDOG);
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.DISCONNECTED, -1, "", "", 0, 0, 0, 0, 0, 0, 0, 0);
            plat.nowMs += 3000L;
            ctl.handleCommand(Arrays.asList("scan", "0"));
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.COMPLETED, hotspotNetId, "PhoneHotspot", "aa:bb:cc:dd:ee:02",
                    -32, 2417, ip, ip, gw, dns, 0, 72);
            ctl.tickVehicleAndHealth();
            check("Health tick recovers silent COMPLETED association on 2.4 GHz",
                    "connected", Json.object(ctl.statusJson()).get("phase"));
        } finally {
            deleteRec(root);
        }
    }

    private static void testNoBroadcastSelfPolledReconnectAndChargingResilience() throws Exception {
        // 1. Pure-Java EVSE plug & charging reading decoders
        checkTrue("parseChargingReading rejects 0, -, -1, 255 (0xff), off, false",
                !WifiPlatform.parseChargingReading(null)
                        && !WifiPlatform.parseChargingReading("")
                        && !WifiPlatform.parseChargingReading("-")
                        && !WifiPlatform.parseChargingReading("0")
                        && !WifiPlatform.parseChargingReading("-1")
                        && !WifiPlatform.parseChargingReading("255")
                        && !WifiPlatform.parseChargingReading("off")
                        && !WifiPlatform.parseChargingReading("false"));
        checkTrue("parseChargingReading accepts 1..254 and true",
                WifiPlatform.parseChargingReading("1")
                        && WifiPlatform.parseChargingReading("2")
                        && WifiPlatform.parseChargingReading("true"));
        checkTrue("isHscanPluggedIn detects physical J1772 plug before/after active charging",
                WifiPlatform.isHscanPluggedIn(0, 1, 0)
                        && WifiPlatform.isHscanPluggedIn(0, 0, 1)
                        && WifiPlatform.isHscanPluggedIn(0, 0, 2)
                        && WifiPlatform.isHscanPluggedIn(1, 0, 0)
                        && !WifiPlatform.isHscanPluggedIn(0, 0, 0)
                        && !WifiPlatform.isHscanPluggedIn(0xff, 0xff, 0xff)
                        && !WifiPlatform.isHscanPluggedIn(-1, -1, -1));

        File root = Files.createTempDirectory("hwifi-nobroadcast").toFile();
        try {
            HomeWifiStore store = new HomeWifiStore(root);
            store.upsertOwnerProfile("HomeGarage", "home-garage-pass", true, "[WPA2-PSK-CCMP][ESS]", true);
            store.recordConnectedNow("HomeGarage", 1700000100L);
            store.upsertOwnerProfile("PhoneHotspot", "hotspot-pass-99", true, "[WPA2-PSK-CCMP][ESS]", true);
            // Hotspot was connected more recently away from home
            store.recordConnectedNow("PhoneHotspot", 1700005000L);
            store.setKeepAwakePolicy("1h", "plugged");

            FakeWifiPlatform plat = new FakeWifiPlatform();
            plat.nowMs = 10000L;
            // Suppress automatic onWifiStateChanged callback to simulate standalone app_process with zero broadcasts!
            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", true, true, false, false, 95, false, 1, 1);
            plat.scanResults = Arrays.asList(
                    new HomeWifiStore.SeenNetwork("HomeGarage", "aa:bb:cc:11:22:33", 2412, -73, "[WPA2-PSK-CCMP][ESS]")
            );

            HomeWifiController ctl = new HomeWifiController(store, plat);
            ctl.start();
            // Poll SoftAP stop via TAG_AP_FALLBACK (zero onApStateChanged broadcast!)
            plat.nowMs += 1000L;
            plat.fireTimer(HomeWifiController.TAG_AP_FALLBACK);
            check("Initial fast-connect targets most-recent PhoneHotspot",
                    "PhoneHotspot", Json.object(ctl.statusJson()).get("targetSsid"));

            // 2. Next health tick (1.5s later, ZERO onScanResultsAvailable broadcast!) self-polls getScanResults(),
            //    sees HomeGarage in range while PhoneHotspot is absent, and fails over immediately to HomeGarage!
            plat.nowMs += 1500L;
            ctl.tickVehicleAndHealth();
            check("Self-polled scan immediately fails over from absent PhoneHotspot to in-range HomeGarage",
                    "HomeGarage", Json.object(ctl.statusJson()).get("targetSsid"));

            int homeNetId = plat.lastEnabledNetId;
            int ip = ipToInt(192, 168, 1, 44);
            int gw = ipToInt(192, 168, 1, 1);
            int dns = ipToInt(192, 168, 1, 1);
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.COMPLETED, homeNetId, "<unknown ssid>", "aa:bb:cc:11:22:33",
                    -73, 2412, ip, ip, gw, ipToInt(255, 255, 255, 0), dns, 0);
            // Again ZERO onSupplicantStateChanged broadcast -> next health tick recovers COMPLETED & brings up DHCP!
            plat.nowMs += 1500L;
            ctl.tickVehicleAndHealth();
            check("Self-polled health tick brings HomeGarage to connected without broadcasts (even with placeholder SSID)",
                    "connected", Json.object(ctl.statusJson()).get("phase"));

            // 3. Mid-park drop into wedged FOUR_WAY_HANDSHAKE (reproducing 10:16:41 CST -70..-73 dBm drop!)
            plat.nowMs += 30000L;
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.FOUR_WAY_HANDSHAKE, homeNetId, "HomeGarage", "aa:bb:cc:11:22:33",
                    -73, 2412, 0, 0, 0, 0, 0, 0);
            ctl.tickVehicleAndHealth();
            check("Mid-park FOUR_WAY_HANDSHAKE drop enters authenticating with watchdog",
                    "authenticating", Json.object(ctl.statusJson()).get("phase"));

            int discBefore = plat.disconnectCalls;
            plat.nowMs += 5500L;
            plat.fireTimer(HomeWifiController.TAG_ASSOC_WATCHDOG);
            check("First watchdog tick in FOUR_WAY_HANDSHAKE grants 1 extra 3.5s EAPOL grace window",
                    Integer.valueOf(discBefore), Integer.valueOf(plat.disconnectCalls));

            plat.nowMs += 3500L;
            plat.fireTimer(HomeWifiController.TAG_ASSOC_WATCHDOG);
            checkTrue("Second watchdog tick unwedges stalled FOUR_WAY_HANDSHAKE via disconnect + settle",
                    plat.disconnectCalls > discBefore && plat.timers.containsKey(HomeWifiController.TAG_ASSOC_SETTLE));

            // 4. Exhaust remaining retries while garage door blocks RF -> ASSOC_TIMEOUT must NOT permanently ban HomeGarage!
            plat.scanResults = new ArrayList<HomeWifiStore.SeenNetwork>();
            for (int r = 0; r < 3; r++) {
                plat.nowMs += 500L;
                plat.fireTimer(HomeWifiController.TAG_ASSOC_SETTLE);
                plat.nowMs += 5500L;
                plat.fireTimer(HomeWifiController.TAG_ASSOC_WATCHDOG);
                if (plat.timers.containsKey(HomeWifiController.TAG_ASSOC_WATCHDOG)) {
                    plat.nowMs += 3500L;
                    plat.fireTimer(HomeWifiController.TAG_ASSOC_WATCHDOG);
                }
            }
            check("Enters scanning after 3-retry ASSOC_TIMEOUT", "scanning", Json.object(ctl.statusJson()).get("phase"));

            // 11s later (>= PAUSED_RETRY_COOLDOWN_MS=10s) HomeGarage beacon returns -> self-polled tick unpauses & reconnects!
            plat.scanResults = Arrays.asList(
                    new HomeWifiStore.SeenNetwork("HomeGarage", "aa:bb:cc:11:22:33", 2412, -72, "[WPA2-PSK-CCMP][ESS]")
            );
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.DISCONNECTED, -1, "", "", 0, 0, 0, 0, 0, 0, 0, 0);
            plat.nowMs += 11000L;
            int recBeforeUnpause = plat.reconnectCalls;
            ctl.tickVehicleAndHealth();
            check("HomeGarage automatically unpaused and reconnected after 10s transient ASSOC_TIMEOUT cooldown",
                    "connecting", Json.object(ctl.statusJson()).get("phase"));
            checkTrue("Reconnect invoked on unpaused HomeGarage", plat.reconnectCalls > recBeforeUnpause);

            // Complete reconnect
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.COMPLETED, homeNetId, "HomeGarage", "aa:bb:cc:11:22:33",
                    -72, 2412, ip, ip, gw, ipToInt(255, 255, 255, 0), dns, 0);
            plat.nowMs += 1500L;
            ctl.tickVehicleAndHealth();
            check("Reconnected to HomeGarage cleanly", "connected", Json.object(ctl.statusJson()).get("phase"));

            // 5. Mid-charge extended router reboot (5 full minutes > 180s HOME_RECONNECT_TIMEOUT_MS):
            //    Must NEVER declare awayFromHome or drop holdParkedPower while actively charging at home!
            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", true, true, true, true, 95, false, 1, 1);
            plat.nowMs += 2000L;
            ctl.tickVehicleAndHealth();
            check("Unlimited keep-awake active while plugged in and charging",
                    Boolean.TRUE, Json.object(ctl.statusJson()).get("keepAwakeUnlimited"));

            // Router goes offline completely (DISCONNECTED + 0 scan beacons) for 300 seconds (5 minutes)
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.DISCONNECTED, -1, "", "", 0, 0, 0, 0, 0, 0, 0, 0);
            plat.scanResults = new ArrayList<HomeWifiStore.SeenNetwork>();
            for (int step = 0; step < 30; step++) {
                plat.nowMs += 10000L;
                ctl.tickVehicleAndHealth();
            }
            Map<String, Object> midOutage = Json.object(ctl.statusJson());
            checkTrue("Active charging at home stays awake and keeps Wi-Fi active across 5-minute router reboot",
                    plat.holdParkedPower && plat.holdWifiLock && !"sleep".equals(midOutage.get("phase")));
            check("keepAwakeAwayFromHome stays FALSE during mid-charge router outage",
                    Boolean.FALSE, midOutage.get("keepAwakeAwayFromHome"));

            // Also verify fallback direct reconnect fired even with empty scanResults (hidden SSID / weak beacon)
            check("Direct reconnect fallback targets lastConnectedSsidThisSession even with 0 scan beacons",
                    "HomeGarage", midOutage.get("targetSsid"));

            // Router comes back up at +305s -> immediately reconnects!
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.COMPLETED, homeNetId, "HomeGarage", "aa:bb:cc:11:22:33",
                    -70, 2412, ip, ip, gw, ipToInt(255, 255, 255, 0), dns, 0);
            plat.nowMs += 2000L;
            ctl.tickVehicleAndHealth();
            check("Automatically reconnects to HomeGarage once router finishes rebooting mid-charge",
                    "connected", Json.object(ctl.statusJson()).get("phase"));
        } finally {
            deleteRec(root);
        }
    }

    private static void testDarkStandbyBluetoothCoexDisableAndSoftApOrderedRestore() {
        // 1. Disables Bluetooth in parked ADM (pwrSt=2) and DELAY_MODE (pwrSt=6) when ign=0 and BT is on/turning on
        check("ADM Dark Standby disables active Bluetooth (STATE_ON=12) to stop 2.4 GHz link-loss paging",
                Boolean.TRUE,
                Boolean.valueOf(WifiPlatform.shouldDisableBluetoothForDarkStandby(2, false, true, 12)));
        check("DELAY_MODE Dark Standby disables Bluetooth even while STATE_TURNING_ON=11",
                Boolean.TRUE,
                Boolean.valueOf(WifiPlatform.shouldDisableBluetoothForDarkStandby(6, false, false, 11)));
        check("Already-off Bluetooth (STATE_OFF=10, isEnabled=false) is left untouched",
                Boolean.FALSE,
                Boolean.valueOf(WifiPlatform.shouldDisableBluetoothForDarkStandby(2, false, false, 10)));

        // 2. Never disables Bluetooth while car is ON (0/1), shutting down (7/255), or while direct BCM ignition is ON
        check("Never disables Bluetooth during ACC_ON (0)",
                Boolean.FALSE,
                Boolean.valueOf(WifiPlatform.shouldDisableBluetoothForDarkStandby(0, false, true, 12)));
        check("Never disables Bluetooth during LOGIC_ON (1)",
                Boolean.FALSE,
                Boolean.valueOf(WifiPlatform.shouldDisableBluetoothForDarkStandby(1, false, true, 12)));
        check("Never disables Bluetooth during PRE_SYSTEM_OFF (7) or OFF (255)",
                Boolean.FALSE,
                Boolean.valueOf(WifiPlatform.shouldDisableBluetoothForDarkStandby(7, false, true, 12)
                        || WifiPlatform.shouldDisableBluetoothForDarkStandby(255, false, true, 12)));
        check("Never disables Bluetooth when BCM ignition=1 leads ADM->ACC_ON transition",
                Boolean.FALSE,
                Boolean.valueOf(WifiPlatform.shouldDisableBluetoothForDarkStandby(2, true, true, 12)));

        // 3. Post-standby Bluetooth restore waits for Mode 2 SoftAP (so phone projection doesn't race wlan0)
        //    with immediate restore when projection AP isn't asked and bounded 3.5s fallback timeout
        check("Waits while wlan0 client is still enabled and SoftAP is disabled at t=0",
                Boolean.FALSE,
                Boolean.valueOf(WifiPlatform.shouldCompleteBluetoothRestoreAfterStandby(
                        true, WifiPlatform.AP_STATE_DISABLED, WifiPlatform.WIFI_STATE_ENABLED, 1000L, 1250L, 3500L)));
        check("Waits while SoftAP is still AP_STATE_ENABLING before maxWaitMs",
                Boolean.FALSE,
                Boolean.valueOf(WifiPlatform.shouldCompleteBluetoothRestoreAfterStandby(
                        true, WifiPlatform.AP_STATE_ENABLING, WifiPlatform.WIFI_STATE_DISABLED, 1000L, 2000L, 3500L)));
        check("Restores Bluetooth immediately once SoftAP is AP_STATE_ENABLED and client Wi-Fi is disabled",
                Boolean.TRUE,
                Boolean.valueOf(WifiPlatform.shouldCompleteBluetoothRestoreAfterStandby(
                        true, WifiPlatform.AP_STATE_ENABLED, WifiPlatform.WIFI_STATE_DISABLED, 1000L, 2100L, 3500L)));
        check("Restores Bluetooth after 3.5s fallback even if SoftAP has not yet reached AP_STATE_ENABLED",
                Boolean.TRUE,
                Boolean.valueOf(WifiPlatform.shouldCompleteBluetoothRestoreAfterStandby(
                        true, WifiPlatform.AP_STATE_ENABLING, WifiPlatform.WIFI_STATE_DISABLED, 1000L, 4500L, 3500L)));
        check("Restores Bluetooth immediately when no mod requests projection SoftAP",
                Boolean.TRUE,
                Boolean.valueOf(WifiPlatform.shouldCompleteBluetoothRestoreAfterStandby(
                        false, WifiPlatform.AP_STATE_DISABLED, WifiPlatform.WIFI_STATE_ENABLED, 1000L, 1000L, 3500L)));
    }

    private static void testColdBootSystemReadyAndDoorOpenRefreshEntryGrace() throws Exception {
        // 1. MICOM power code 5 (SYSTEM_READY) MUST map to "system_ready" (never "" -> synthetic "on"!)
        check("MICOM power code 5 maps to system_ready",
                "system_ready", WifiPlatform.micomPowerCodeToName(5));
        check("MICOM power code 0 maps to on",
                "on", WifiPlatform.micomPowerCodeToName(0));
        check("MICOM power code 6 maps to delay_mode",
                "delay_mode", WifiPlatform.micomPowerCodeToName(6));

        // 2. 16s SoftAP-ordered BT restore holds across a 13s Android 4.4 Station -> Mode 2 SoftAP teardown,
        //    then restores immediately at 13s once AP_STATE_ENABLED is reached!
        check("16s BT restore guard holds at +10s while Mode 2 SoftAP is still restarting",
                Boolean.FALSE,
                Boolean.valueOf(WifiPlatform.shouldCompleteBluetoothRestoreAfterStandby(
                        true, WifiPlatform.AP_STATE_DISABLED, WifiPlatform.WIFI_STATE_DISABLING, 1000L, 11000L, 16000L)));
        check("16s BT restore guard releases immediately at +13s once Mode 2 SoftAP reaches AP_STATE_ENABLED",
                Boolean.TRUE,
                Boolean.valueOf(WifiPlatform.shouldCompleteBluetoothRestoreAfterStandby(
                        true, WifiPlatform.AP_STATE_ENABLED, WifiPlatform.WIFI_STATE_DISABLED, 1000L, 14000L, 16000L)));

        // 3. Exact Drive 1 (2026-12-15 06:40:17 -> 06:41:05) cold-boot sequence:
        //    +10.5s: booting -> system_ready (locked/unknown) -> +11.6s: delay_mode + unlock (doorsLocked=0, doorsClosed=1)
        //    -> +45.0s: driver opens door (doorsClosed=0, 33.4s after unlock!) -> +55s: presses Start (power=on)!
        File root = Files.createTempDirectory("hw-drive1-repro").toFile();
        try {
            File stateDir = new File(root, "data/hmgapi/state");
            stateDir.mkdirs();
            Files.write(new File(stateDir, "wifi.txt").toPath(),
                    "projection wireless-carplay-aa\nhome\n".getBytes("UTF-8"));
            HomeWifiStore store = new HomeWifiStore(root);
            store.upsertOwnerProfile("Home5G", "secret-pass", true, "[WPA2-PSK-CCMP][ESS]", true);

            FakeWifiPlatform plat = new FakeWifiPlatform();
            plat.nowMs = 10500L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("booting", false, true, false, false, -1, false, -1, -1);
            HomeWifiController ctl = new HomeWifiController(store, plat);
            ctl.start();
            check("Early booting snapshot keeps standby without latching sawPowerOnThisBoot",
                    "standby", Json.object(ctl.statusJson()).get("phase"));
            checkTrue("Early booting snapshot does NOT pre-latch parked power", !plat.holdParkedPower);

            plat.nowMs = 11000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("system_ready", false, true, false, false, -1, false, 1, -1);
            ctl.tickVehicleAndHealth();
            check("Cold-boot system_ready (code 5) stays in standby without latching sawPowerOnThisBoot",
                    "standby", Json.object(ctl.statusJson()).get("phase"));
            checkTrue("system_ready (code 5) does NOT pre-latch MICOM PwrKeep(1)", !plat.holdParkedPower);

            plat.nowMs = 11600L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("delay_mode", false, true, false, false, 88, false, 1, 0);
            ctl.tickVehicleAndHealth();
            check("Unlocking car after system_ready enters 45s Driver Entry Grace",
                    "standby", Json.object(ctl.statusJson()).get("phase"));
            checkTrue("Mode 2 SoftAP remains active during Driver Entry Grace", plat.softApActive);
            check("Projection fast-start fires during Driver Entry Grace",
                    Integer.valueOf(1), Integer.valueOf(plat.fastStartCalls));

            // 33.4s after unlock (+45.0s, right where Drive 1 previously hijacked SoftAP & BT!), driver opens door!
            plat.nowMs = 45000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("delay_mode", false, false, false, false, 88, false, 0, 0);
            ctl.tickVehicleAndHealth();
            check("Opening driver door at +45s keeps SoftAP Mode 2 active and refreshes entry grace",
                    "standby", Json.object(ctl.statusJson()).get("phase"));
            checkTrue("SoftAP never torn down at +45s", plat.softApActive);

            // 15s later (+60s, i.e. 48.4s after initial unlock — past original 45s!), driver is buckling up: still in grace!
            plat.nowMs = 60000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("delay_mode", false, false, false, false, 88, false, 1, 0);
            ctl.tickVehicleAndHealth();
            check("Refreshed Driver Entry Grace holds SoftAP & BT ready at +60s while driver buckles up",
                    "standby", Json.object(ctl.statusJson()).get("phase"));
            checkTrue("SoftAP still untouched at +60s", plat.softApActive);

            // Driver presses Start at +62s -> seamless IG ON with zero SoftAP/BT interruption!
            plat.nowMs = 62000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("on", false, false, false, false, 88, false, 1, 0);
            ctl.tickVehicleAndHealth();
            check("Seamless transition to power=on with Mode 2 SoftAP continuously up",
                    "standby", Json.object(ctl.statusJson()).get("phase"));
            checkTrue("Mode 2 SoftAP stayed up across entire unlock -> door open -> Start sequence", plat.softApActive);
        } finally {
            deleteRec(root);
        }
    }

    private static void testSilentParkedRebootDefersSoftApUntilEntryOrIgOn() throws Exception {
        // 1. Silent 30-minute BMU/TCU dark wake while locked away from home (2026-12-16 15:25 / 15:56 / 16:25 repro):
        File root = Files.createTempDirectory("hw-silent-reboot").toFile();
        try {
            HomeWifiStore store = new HomeWifiStore(root);
            store.upsertOwnerProfile("Home5G", "secret-pass", true, "[WPA2-PSK-CCMP][ESS]", true);
            store.saveApMode(2);
            store.saveActiveBootId("boot-prev");

            FakeWifiPlatform plat = new FakeWifiPlatform();
            plat.bootId = "boot-darkwake";
            plat.nowMs = 4000L;
            plat.softApActive = false;
            plat.wifiState = WifiPlatform.WIFI_STATE_ENABLED;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("delay_mode", false, true, false, false, 86, false, 1, 1);

            HomeWifiController ctl = new HomeWifiController(store, plat);
            ctl.start();
            checkTrue("Silent locked dark_standby reboot stops leftover client Wi-Fi",
                    plat.wifiState == WifiPlatform.WIFI_STATE_DISABLED);
            checkTrue("Silent locked dark_standby reboot does NOT spin up Mode 2 SoftAP", !plat.softApActive);
            check("Active boot marker retained on disk while SoftAP restore is still deferred",
                    "boot-prev", store.loadActiveBootId());
            checkTrue("Dark standby still pre-latches MICOM PwrKeep(1)", plat.holdParkedPower);

            // 9s later (+13s, past 8s SILENT_WAKE_OFF_DELAY_MS): enters Home Wi-Fi directly without SoftAP disable churn!
            plat.nowMs = 13000L;
            ctl.tickVehicleAndHealth();
            checkTrue("Home Wi-Fi station hardware enabled directly without SoftAP spin-up/teardown",
                    plat.wifiState == WifiPlatform.WIFI_STATE_ENABLED && !plat.softApActive);
            check("Active boot marker updated to current boot on resumed client session",
                    "boot-darkwake", store.loadActiveBootId());

            // 2. Second silent wake where driver walks up and unlocks door 3s after boot -> restores SoftAP Mode 2!
            store.saveApMode(2);
            store.saveActiveBootId("boot-darkwake");
            FakeWifiPlatform plat2 = new FakeWifiPlatform();
            plat2.bootId = "boot-morning";
            plat2.nowMs = 5000L;
            plat2.softApActive = false;
            plat2.wifiState = WifiPlatform.WIFI_STATE_DISABLED;
            plat2.vehicle = new WifiPlatform.VehicleSnapshot("delay_mode", false, true, false, false, 85, false, 1, 1);

            HomeWifiController ctl2 = new HomeWifiController(store, plat2);
            ctl2.start();
            checkTrue("Initially locked boot keeps SoftAP deferred", !plat2.softApActive);

            // Driver unlocks door at +8s -> enters Driver Entry Grace and immediately restores Mode 2 SoftAP!
            plat2.nowMs = 8000L;
            plat2.vehicle = new WifiPlatform.VehicleSnapshot("delay_mode", false, true, false, false, 85, false, 1, 0);
            ctl2.tickVehicleAndHealth();
            checkTrue("Unlocking door after silent boot immediately restores deferred Mode 2 SoftAP", plat2.softApActive);
            check("Restored Mode 2 SoftAP on driver entry", Integer.valueOf(2), Integer.valueOf(plat2.lastRestoredApMode));
            check("Boot marker cleared once deferred SoftAP is restored", "", store.loadActiveBootId());

            // 3. Cold boot directly with door already open (system_ready + doorsClosed=0) restores immediately on start():
            store.saveApMode(2);
            store.saveActiveBootId("boot-prev2");
            FakeWifiPlatform plat3 = new FakeWifiPlatform();
            plat3.bootId = "boot-dooropen";
            plat3.nowMs = 5000L;
            plat3.softApActive = false;
            plat3.wifiState = WifiPlatform.WIFI_STATE_ENABLED;
            plat3.vehicle = new WifiPlatform.VehicleSnapshot("system_ready", false, true, false, false, 85, false, 0, 0);

            HomeWifiController ctl3 = new HomeWifiController(store, plat3);
            ctl3.start();
            checkTrue("Cold boot with open door restores Mode 2 SoftAP immediately", plat3.softApActive);
            check("Boot marker cleared immediately when driver is already entering", "", store.loadActiveBootId());
        } finally {
            deleteRec(root);
        }
    }

    private static void testGraceGatedAdmExitFallbackAndShutdownSessionGuard() throws Exception {
        // 1. Pure decision helper for grace-gated requestDelayModeOnADM() 12V fail-safe (210s)
        long waitMs = WifiPlatform.ADM_EXIT_FALLBACK_WAIT_MS;
        check("ADM fallback waits at 0ms when still in ADM (pwrSt=2) and unplugged/unheld",
                Integer.valueOf(WifiPlatform.ADM_EXIT_WAIT),
                Integer.valueOf(WifiPlatform.evaluateAdmExitFallback(2, false, false, false, 0L, waitMs)));
        check("ADM fallback waits just before 210s threshold",
                Integer.valueOf(WifiPlatform.ADM_EXIT_WAIT),
                Integer.valueOf(WifiPlatform.evaluateAdmExitFallback(2, false, false, false, waitMs - 1L, waitMs)));
        check("ADM fallback fires at exact 210s threshold when stuck in ADM (pwrSt=2)",
                Integer.valueOf(WifiPlatform.ADM_EXIT_FALLBACK),
                Integer.valueOf(WifiPlatform.evaluateAdmExitFallback(2, false, false, false, waitMs, waitMs)));
        check("ADM fallback fires past 210s threshold when stuck in ADM (pwrSt=2)",
                Integer.valueOf(WifiPlatform.ADM_EXIT_FALLBACK),
                Integer.valueOf(WifiPlatform.evaluateAdmExitFallback(2, false, false, false, waitMs + 30000L, waitMs)));
        check("ADM fallback cancels when MICOM exits ADM naturally to DELAY_MODE (pwrSt=6)",
                Integer.valueOf(WifiPlatform.ADM_EXIT_CANCEL),
                Integer.valueOf(WifiPlatform.evaluateAdmExitFallback(6, false, false, false, 180000L, waitMs)));
        check("ADM fallback cancels on PREPARING_OFF (pwrSt=7)",
                Integer.valueOf(WifiPlatform.ADM_EXIT_CANCEL),
                Integer.valueOf(WifiPlatform.evaluateAdmExitFallback(7, false, false, false, waitMs, waitMs)));
        check("ADM fallback cancels on OFF (pwrSt=255)",
                Integer.valueOf(WifiPlatform.ADM_EXIT_CANCEL),
                Integer.valueOf(WifiPlatform.evaluateAdmExitFallback(255, false, false, false, waitMs, waitMs)));
        check("ADM fallback cancels when IG_ON (ignOn=true) even if pwrSt is still transiently 2",
                Integer.valueOf(WifiPlatform.ADM_EXIT_CANCEL),
                Integer.valueOf(WifiPlatform.evaluateAdmExitFallback(2, true, false, false, waitMs, waitMs)));
        check("ADM fallback cancels when PwrKeep is re-acquired (pwrKeepHeld=true)",
                Integer.valueOf(WifiPlatform.ADM_EXIT_CANCEL),
                Integer.valueOf(WifiPlatform.evaluateAdmExitFallback(2, false, true, false, waitMs, waitMs)));
        check("ADM fallback cancels when peer OpenLink lease manages hardware (peerManaging=true)",
                Integer.valueOf(WifiPlatform.ADM_EXIT_CANCEL),
                Integer.valueOf(WifiPlatform.evaluateAdmExitFallback(2, false, false, true, waitMs, waitMs)));
        checkTrue("isShuttingDownPower matches preparing_off and off only",
                WifiPlatform.isShuttingDownPower("preparing_off")
                        && WifiPlatform.isShuttingDownPower("OFF")
                        && !WifiPlatform.isShuttingDownPower("delay_mode")
                        && !WifiPlatform.isShuttingDownPower("adm")
                        && !WifiPlatform.isShuttingDownPower("on")
                        && !WifiPlatform.isShuttingDownPower(null));

        // 2. Active connected parked session exits cleanly on preparing_off without restoring SoftAP,
        //    holding parked power, or triggering SOFTAP_RECLAIM (2026-12-17 19:50:57 repro).
        File root = Files.createTempDirectory("hw-shutdown-guard").toFile();
        try {
            HomeWifiStore store = new HomeWifiStore(root);
            store.upsertOwnerProfile("Garage5G", "secret-pass", true, "[WPA2-PSK-CCMP][ESS]", true);
            store.setKeepAwakePolicy("1h", "plugged");
            store.saveApMode(2);

            FakeWifiPlatform plat = new FakeWifiPlatform();
            plat.bootId = "boot-shut-1";
            plat.nowMs = 1000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("on", false, true, false, false, 95, false, 1, 1);
            HomeWifiController ctl = new HomeWifiController(store, plat);
            ctl.start();

            plat.nowMs = 2000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("delay_mode", true, true, false, false, 95, false, 0, 0);
            ctl.tickVehicleAndHealth();
            ctl.onApStateChanged(WifiPlatform.AP_STATE_DISABLED);

            int ip = ipToInt(192, 168, 1, 44);
            int gw = ipToInt(192, 168, 1, 1);
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.COMPLETED, 10, "Garage5G", "aa:bb:cc:dd:ee:33",
                    -60, 5500, ip, ip, gw, ipToInt(255, 255, 255, 0), gw, 0);
            ctl.onSupplicantStateChanged(WifiPlatform.SupState.COMPLETED, false);
            check("Session connected before shutdown", "connected", Json.object(ctl.statusJson()).get("phase"));
            checkTrue("Both locks held while connected in parked keep-awake",
                    plat.holdWifiLock && plat.holdParkedPower);

            int enablesBefore = plat.setWifiEnabledCalls;
            plat.lastRestoredApMode = -1;
            plat.nowMs = 360000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("preparing_off", true, true, false, false, 95, false, 1, 1);
            plat.wifiState = WifiPlatform.WIFI_STATE_DISABLED;
            ctl.tickVehicleAndHealth();

            check("Active session transitions to sleep on preparing_off",
                    "sleep", Json.object(ctl.statusJson()).get("phase"));
            checkTrue("WifiLock released on preparing_off", !plat.holdWifiLock);
            checkTrue("ParkedPower lock released on preparing_off (not held during shutdown)", !plat.holdParkedPower);
            check("SoftAP is NOT restored during preparing_off",
                    Integer.valueOf(-1), Integer.valueOf(plat.lastRestoredApMode));
            check("Zero setWifiEnabled(true) reclaim calls during preparing_off",
                    Integer.valueOf(enablesBefore), Integer.valueOf(plat.setWifiEnabledCalls));
            String pubLog1 = store.flightLog().readPublicTail(65536);
            checkTrue("Flight log recorded clean SESSION_END for preparing_off",
                    pubLog1.contains("SESSION_END") && pubLog1.contains("preparing_off") && pubLog1.contains("restoreApNow=false"));
            checkTrue("Flight log did NOT record SOFTAP_RECLAIM on preparing_off",
                    !pubLog1.contains("SOFTAP_RECLAIM"));

            // Subsequent tick in power=off stays asleep without re-entering or reclaiming
            plat.nowMs = 366000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("off", true, true, false, false, 95, false, 1, 1);
            ctl.tickVehicleAndHealth();
            check("Subsequent off tick stays asleep", "sleep", Json.object(ctl.statusJson()).get("phase"));
            check("Still zero setWifiEnabled(true) calls in off",
                    Integer.valueOf(enablesBefore), Integer.valueOf(plat.setWifiEnabledCalls));
            checkTrue("ParkedPower stays false in off", !plat.holdParkedPower);

            // 3. WIFI_STATE_DISABLED broadcast arriving during power=off BEFORE the next vehicle tick
            //    must consult readVehicle() and exit cleanly instead of calling reclaimFromSoftApHijack().
            File root2 = Files.createTempDirectory("hw-shutdown-guard-race").toFile();
            try {
                HomeWifiStore store2 = new HomeWifiStore(root2);
                store2.upsertOwnerProfile("Garage5G", "secret-pass", true, "[WPA2-PSK-CCMP][ESS]", true);
                store2.setKeepAwakePolicy("1h", "plugged");
                store2.saveApMode(2);

                FakeWifiPlatform plat2 = new FakeWifiPlatform();
                plat2.bootId = "boot-shut-2";
                plat2.nowMs = 1000L;
                plat2.vehicle = new WifiPlatform.VehicleSnapshot("on", false, true, false, false, 94, false, 1, 1);
                HomeWifiController ctl2 = new HomeWifiController(store2, plat2);
                ctl2.start();

                plat2.nowMs = 2000L;
                plat2.vehicle = new WifiPlatform.VehicleSnapshot("delay_mode", true, true, false, false, 94, false, 0, 0);
                ctl2.tickVehicleAndHealth();
                ctl2.onApStateChanged(WifiPlatform.AP_STATE_DISABLED);
                plat2.conn = new WifiPlatform.ConnectionSnapshot(
                        WifiPlatform.SupState.COMPLETED, 10, "Garage5G", "aa:bb:cc:dd:ee:33",
                        -61, 5500, ip, ip, gw, ipToInt(255, 255, 255, 0), gw, 0);
                ctl2.onSupplicantStateChanged(WifiPlatform.SupState.COMPLETED, false);
                check("Race-case session connected", "connected", Json.object(ctl2.statusJson()).get("phase"));

                int enablesBefore2 = plat2.setWifiEnabledCalls;
                plat2.lastRestoredApMode = -1;
                // Stock power-off flips vehicle to "off" and disables wlan0 before tickVehicleAndHealth runs
                plat2.vehicle = new WifiPlatform.VehicleSnapshot("off", true, true, false, false, 94, false, 1, 1);
                plat2.wifiState = WifiPlatform.WIFI_STATE_DISABLED;
                ctl2.onWifiStateChanged(WifiPlatform.WIFI_STATE_DISABLED);

                check("Early WIFI_STATE_DISABLED during power=off exits cleanly to sleep",
                        "sleep", Json.object(ctl2.statusJson()).get("phase"));
                checkTrue("Early WIFI_STATE_DISABLED releases both locks",
                        !plat2.holdWifiLock && !plat2.holdParkedPower);
                check("Early WIFI_STATE_DISABLED does NOT restore SoftAP",
                        Integer.valueOf(-1), Integer.valueOf(plat2.lastRestoredApMode));
                check("Early WIFI_STATE_DISABLED issues zero setWifiEnabled(true) calls",
                        Integer.valueOf(enablesBefore2), Integer.valueOf(plat2.setWifiEnabledCalls));
                String pubLog2 = store2.flightLog().readPublicTail(65536);
                checkTrue("Early WIFI_STATE_DISABLED recorded SESSION_END and no SOFTAP_RECLAIM",
                        pubLog2.contains("SESSION_END") && pubLog2.contains("off") && !pubLog2.contains("SOFTAP_RECLAIM"));
            } finally {
                deleteRec(root2);
            }
        } finally {
            deleteRec(root);
        }
    }

    private static void testDeferredApResumeDisablesStockBootSoftAp() throws Exception {
        // Repro of 2026-12-17 21:49:39 CST (0x0173 resetForUpdate silent reboot):
        // Stock boot brought Mode 2 SoftAP to AP_STATE_ENABLED (13) 0.3s before HomeWifiController
        // started. KitKat WifiStateMachine ignores setWifiEnabled(true) while SoftAP is enabled.
        File root = Files.createTempDirectory("hw-deferred-ap-softap").toFile();
        try {
            HomeWifiStore store = new HomeWifiStore(root);
            store.upsertOwnerProfile("Home5G", "secret-pass", true, "[WPA2-PSK-CCMP][ESS]", true);
            store.setKeepAwakePolicy("1h", "plugged");
            store.saveApMode(2);
            store.saveActiveBootId("boot-before-0173");

            FakeWifiPlatform plat = new FakeWifiPlatform();
            plat.bootId = "boot-after-0173";
            plat.nowMs = 4000L;
            plat.softApActive = true;
            plat.softApMode = 2;
            plat.wifiState = WifiPlatform.WIFI_STATE_DISABLED;
            plat.blockWifiEnableWhileSoftApActive = true;
            plat.holdDisablingOnStop = true;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("delay_mode", false, true, true, true, 97, false, 1, 1);

            HomeWifiController ctl = new HomeWifiController(store, plat);
            ctl.start();
            checkTrue("Initial locked boot defers SoftAP restore and holds parked power", plat.holdParkedPower);

            // Past SILENT_WAKE_OFF_DELAY_MS: must disable stock SoftAP first instead of spinning in enabling_wifi.
            plat.nowMs = 13000L;
            ctl.tickVehicleAndHealth();
            check("Deferred-AP resume enters disabling_ap when stock Mode 2 SoftAP is active",
                    "disabling_ap", Json.object(ctl.statusJson()).get("phase"));
            checkTrue("Stock Mode 2 SoftAP disable requested during deferred-AP resume", !plat.softApActive);
            check("Saved AP mode preserved as 2 on deferred-AP resume",
                    Integer.valueOf(2), Integer.valueOf(store.loadApMode()));
            checkTrue("Flight log records resumedFromDeferredAp=true with priorSoftAp=mode2",
                    store.flightLog().readPublicTail(65536).contains("resumedFromDeferredAp=true priorSoftAp=mode2"));

            // Once SoftAP finishes stopping, station Wi-Fi enables cleanly.
            plat.softApStateOverride = WifiPlatform.AP_STATE_DISABLED;
            ctl.onApStateChanged(WifiPlatform.AP_STATE_DISABLED);
            check("Station Wi-Fi enables cleanly after stock SoftAP finishes stopping",
                    Integer.valueOf(WifiPlatform.WIFI_STATE_ENABLED), Integer.valueOf(plat.wifiState));
            checkTrue("Flight log reaches WIFI_READY instead of timing out in enabling_wifi",
                    store.flightLog().readPublicTail(65536).contains("WIFI_READY"));

            // 2. Defense-in-depth: if SoftAP silently pops up while in enabling_wifi (missed broadcast),
            //    the wifi-enable poll stops SoftAP and switches to disabling_ap instead of spinning.
            File root2 = Files.createTempDirectory("hw-enable-poll-softap").toFile();
            try {
                HomeWifiStore store2 = new HomeWifiStore(root2);
                store2.upsertOwnerProfile("Home5G", "secret-pass", true, "[WPA2-PSK-CCMP][ESS]", true);
                store2.setKeepAwakePolicy("1h", "plugged");
                store2.saveApMode(2);
                store2.saveActiveBootId("boot-prev");

                FakeWifiPlatform plat2 = new FakeWifiPlatform();
                plat2.bootId = "boot-next";
                plat2.nowMs = 4000L;
                plat2.softApActive = false;
                plat2.wifiState = WifiPlatform.WIFI_STATE_DISABLED;
                plat2.blockWifiEnableWhileSoftApActive = true;
                plat2.holdDisablingOnStop = true;
                plat2.vehicle = new WifiPlatform.VehicleSnapshot("delay_mode", false, true, true, true, 97, false, 1, 1);

                HomeWifiController ctl2 = new HomeWifiController(store2, plat2);
                ctl2.start();
                // Simulate SoftAP already enabling without firing onApStateChanged right as setWifiEnabled runs
                plat2.wifiState = WifiPlatform.WIFI_STATE_ENABLING;
                plat2.nowMs = 13000L;
                ctl2.tickVehicleAndHealth();
                check("Entered enabling_wifi while waiting on WIFI_STATE_ENABLING",
                        "enabling_wifi", Json.object(ctl2.statusJson()).get("phase"));

                plat2.softApActive = true;
                plat2.softApStateOverride = -1;
                plat2.wifiState = WifiPlatform.WIFI_STATE_DISABLED;
                plat2.fireTimer(HomeWifiController.TAG_WIFI_ENABLE);
                check("wifi_enable poll disables newly-active SoftAP instead of spinning",
                        "disabling_ap", Json.object(ctl2.statusJson()).get("phase"));
                checkTrue("SoftAP disabled by wifi_enable poll defense-in-depth", !plat2.softApActive);
            } finally {
                deleteRec(root2);
            }
        } finally {
            deleteRec(root);
        }
    }

    private static void testRemoteStartColdBootEntryGraceAndGuards() throws Exception {
        // 1. Keyfob remote start (delay_mode, doorsClosed=1, doorsLocked=1, ignOn=true, charging=false)
        //    enters 45s ENTRY_GRACE without immediately exiting on locked doors, restores SoftAP across reboot,
        //    stays in standby during the 45s window, and hands off to parked policy on ENTRY_GRACE_TIMEOUT.
        File root = Files.createTempDirectory("hw-remote-start-grace").toFile();
        try {
            HomeWifiStore store = new HomeWifiStore(root);
            store.upsertOwnerProfile("Home5G", "secret-pass", true, "[WPA2-PSK-CCMP][ESS]", true);
            store.setKeepAwakePolicy("1h", "plugged");
            store.saveApMode(2);
            store.saveActiveBootId("boot-prev-rs");

            FakeWifiPlatform plat = new FakeWifiPlatform();
            plat.bootId = "boot-rs-1";
            plat.nowMs = 5000L;
            plat.softApActive = false;
            plat.wifiState = WifiPlatform.WIFI_STATE_DISABLED;
            plat.vehicle = new WifiPlatform.VehicleSnapshot(
                    "delay_mode", false, true, false, false, 95, false, 1, 1, true);

            HomeWifiController ctl = new HomeWifiController(store, plat);
            ctl.start();
            check("Remote start restores Mode 2 SoftAP on cross-boot cleanup",
                    Integer.valueOf(2), Integer.valueOf(plat.lastRestoredApMode));
            check("Remote start stays in standby during 45s grace",
                    "standby", Json.object(ctl.statusJson()).get("phase"));
            String log1 = store.flightLog().readPublicTail(65536);
            checkTrue("Remote start logs ENTRY_GRACE_START with remoteStart=true",
                    log1.contains("ENTRY_GRACE_START") && log1.contains("remoteStart=true"));
            checkTrue("Remote start does NOT immediately emit ENTRY_GRACE_RELOCK while locked",
                    !log1.contains("ENTRY_GRACE_RELOCK"));

            // At +35s still locked with ignOn=true: remains in grace (does not hijack SoftAP)
            plat.nowMs = 40000L;
            ctl.tickVehicleAndHealth();
            check("Remote start still in standby at +35s",
                    "standby", Json.object(ctl.statusJson()).get("phase"));

            // At +45s: ENTRY_GRACE_TIMEOUT fires and hands off to parked policy
            plat.nowMs = 50000L;
            ctl.tickVehicleAndHealth();
            String log2 = store.flightLog().readPublicTail(65536);
            checkTrue("Remote start emits ENTRY_GRACE_TIMEOUT after 45s",
                    log2.contains("ENTRY_GRACE_TIMEOUT"));
            checkTrue("Remote start hands off out of standby after 45s timeout",
                    !"standby".equals(Json.object(ctl.statusJson()).get("phase")));
        } finally {
            deleteRec(root);
        }

        // 2. Remote start exits grace immediately when ignOn drops to false while still locked.
        File root2 = Files.createTempDirectory("hw-remote-start-ign-off").toFile();
        try {
            HomeWifiStore store2 = new HomeWifiStore(root2);
            store2.upsertOwnerProfile("Home5G", "secret-pass", true, "[WPA2-PSK-CCMP][ESS]", true);
            store2.setKeepAwakePolicy("1h", "plugged");

            FakeWifiPlatform plat2 = new FakeWifiPlatform();
            plat2.bootId = "boot-rs-2";
            plat2.nowMs = 5000L;
            plat2.vehicle = new WifiPlatform.VehicleSnapshot(
                    "delay_mode", false, true, false, false, 95, false, 1, 1, true);
            HomeWifiController ctl2 = new HomeWifiController(store2, plat2);
            ctl2.start();
            check("Remote start #2 initially in standby",
                    "standby", Json.object(ctl2.statusJson()).get("phase"));

            plat2.nowMs = 15000L;
            plat2.vehicle = new WifiPlatform.VehicleSnapshot(
                    "delay_mode", false, true, false, false, 95, false, 1, 1, false);
            ctl2.tickVehicleAndHealth();
            String logOff = store2.flightLog().readPublicTail(65536);
            checkTrue("Remote start exits immediately with ENTRY_GRACE_IGN_OFF when ignOn drops",
                    logOff.contains("ENTRY_GRACE_IGN_OFF"));
            checkTrue("After ignOn drops, controller leaves standby for parked policy",
                    !"standby".equals(Json.object(ctl2.statusJson()).get("phase")));
        } finally {
            deleteRec(root2);
        }

        // 3. charging=true and adm (pwrSt=2) do NOT trigger remote-start grace.
        File root3 = Files.createTempDirectory("hw-remote-start-guards").toFile();
        try {
            HomeWifiStore store3 = new HomeWifiStore(root3);
            store3.upsertOwnerProfile("Home5G", "secret-pass", true, "[WPA2-PSK-CCMP][ESS]", true);
            store3.setKeepAwakePolicy("1h", "plugged");

            FakeWifiPlatform plat3 = new FakeWifiPlatform();
            plat3.bootId = "boot-rs-3";
            plat3.nowMs = 5000L;
            plat3.vehicle = new WifiPlatform.VehicleSnapshot(
                    "delay_mode", false, true, true, true, 95, false, 1, 1, true);
            HomeWifiController ctl3 = new HomeWifiController(store3, plat3);
            ctl3.start();
            checkTrue("Active charging with ignOn=true does NOT enter ENTRY_GRACE",
                    !store3.flightLog().readPublicTail(65536).contains("ENTRY_GRACE_START"));

            plat3.nowMs = 15000L;
            plat3.vehicle = new WifiPlatform.VehicleSnapshot(
                    "adm", false, true, false, false, 95, false, 1, 1, true);
            ctl3.tickVehicleAndHealth();
            checkTrue("ADM (pwrSt=2) with ignOn=true does NOT enter ENTRY_GRACE",
                    !store3.flightLog().readPublicTail(65536).contains("ENTRY_GRACE_START"));
        } finally {
            deleteRec(root3);
        }
    }

    private static void testDeadLinkGatewayWatchdogAndGuards() throws Exception {
        // 1. Real loopback TCP probe: ECONNREFUSED on a closed port proves bidirectional RST -> reachable=true
        java.net.ServerSocket probeSock = new java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"));
        int closedPort = probeSock.getLocalPort();
        probeSock.close();
        checkTrue("HomeWifiRouter.probeGatewayTcp treats loopback ECONNREFUSED (TCP RST) as alive",
                HomeWifiRouter.probeGatewayTcp("127.0.0.1", "127.0.0.1", closedPort, 500));

        // 2. Full state-machine test: healthy -> single transient miss -> Luna zombie 5GHz 2-miss recovery -> cooldown
        File root = Files.createTempDirectory("hw-deadlink").toFile();
        try {
            HomeWifiStore store = new HomeWifiStore(root);
            store.upsertOwnerProfile("FartHouse", "secret-pass", true, "[WPA2-PSK-CCMP][ESS]", true);
            store.setKeepAwakePolicy("30m", "plugged");
            store.setAdbOverWifi(true);

            FakeWifiPlatform plat = new FakeWifiPlatform();
            plat.bootId = "boot-luna-1";
            plat.nowMs = 10000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("on", false, true, false, false, 90, false, 1, 0, true);
            plat.scanResults.add(new HomeWifiStore.SeenNetwork("FartHouse", "aa:bb:cc:dd:ee:01", 5500, -67, "[WPA2-PSK-CCMP][ESS]"));
            HomeWifiController ctl = new HomeWifiController(store, plat);
            ctl.start();

            // Park and connect
            plat.nowMs = 20000L;
            plat.vehicle = new WifiPlatform.VehicleSnapshot("adm", true, true, false, false, 90, false, 1, 1, false);
            ctl.tickVehicleAndHealth();
            ctl.onApStateChanged(WifiPlatform.AP_STATE_DISABLED);
            plat.wifiState = WifiPlatform.WIFI_STATE_ENABLED;
            ctl.onWifiStateChanged(WifiPlatform.WIFI_STATE_ENABLED);
            int netId = plat.lastEnabledNetId;
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.COMPLETED, netId, "FartHouse", "aa:bb:cc:dd:ee:01",
                    -67, 5500, ipToInt(192, 168, 1, 63), ipToInt(192, 168, 1, 63),
                    ipToInt(192, 168, 1, 1), ipToInt(255, 255, 255, 0), ipToInt(192, 168, 1, 1), 0);
            ctl.tickVehicleAndHealth();
            check("Dead-link test connected to FartHouse", "connected", Json.object(ctl.statusJson()).get("phase"));
            checkTrue("ADB active while connected", plat.adbEnabled);
            check("No gateway probe immediately at DHCP_UP", Integer.valueOf(0), Integer.valueOf(plat.gwProbeCalls));

            // +45s: probe #1 succeeds -> everSucceeded=true, stays connected
            plat.gatewayReachable = true;
            plat.nowMs += HomeWifiController.DEAD_LINK_PROBE_INTERVAL_MS;
            ctl.tickVehicleAndHealth();
            check("Probe #1 fired at +45s", Integer.valueOf(1), Integer.valueOf(plat.gwProbeCalls));
            check("Healthy link stays connected", "connected", Json.object(ctl.statusJson()).get("phase"));
            check("Zero disconnects on healthy link", Integer.valueOf(0), Integer.valueOf(plat.disconnectCalls));

            // +45s: single transient miss -> GW_PROBE_MISS, still connected; next probe succeeds -> counter resets
            plat.gatewayReachable = false;
            plat.nowMs += HomeWifiController.DEAD_LINK_PROBE_INTERVAL_MS;
            ctl.tickVehicleAndHealth();
            check("Single miss does NOT disconnect", "connected", Json.object(ctl.statusJson()).get("phase"));
            check("Still zero disconnects after 1 miss", Integer.valueOf(0), Integer.valueOf(plat.disconnectCalls));
            plat.gatewayReachable = true;
            plat.nowMs += HomeWifiController.DEAD_LINK_PROBE_INTERVAL_MS;
            ctl.tickVehicleAndHealth();
            check("Success after single miss keeps link connected", "connected", Json.object(ctl.statusJson()).get("phase"));

            // Now simulate Luna zombie 5GHz wedge: supplicant stays COMPLETED & RSSI stays -67, gateway stops answering
            plat.gatewayReachable = false;
            plat.nowMs += HomeWifiController.DEAD_LINK_PROBE_INTERVAL_MS;
            ctl.tickVehicleAndHealth();
            check("1st consecutive zombie miss stays connected", "connected", Json.object(ctl.statusJson()).get("phase"));
            plat.nowMs += HomeWifiController.DEAD_LINK_PROBE_INTERVAL_MS;
            ctl.tickVehicleAndHealth();
            check("2nd consecutive zombie miss triggers DEAD_LINK_RECOVER -> scanning",
                    "scanning", Json.object(ctl.statusJson()).get("phase"));
            check("DEAD_LINK_RECOVER called platform.disconnect()", Integer.valueOf(1), Integer.valueOf(plat.disconnectCalls));
            checkTrue("DEAD_LINK_RECOVER tore down ADB over Wi-Fi", !plat.adbEnabled);
            String pubLog = store.flightLog().readPublicTail(65536);
            checkTrue("Flight log recorded GW_PROBE_MISS", pubLog.contains("GW_PROBE_MISS"));
            checkTrue("Flight log recorded DEAD_LINK_RECOVER", pubLog.contains("DEAD_LINK_RECOVER"));

            // Reconnect immediately and verify 180s cooldown suppresses immediate re-disconnect thrash
            plat.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.COMPLETED, netId, "FartHouse", "aa:bb:cc:dd:ee:02",
                    -70, 2437, ipToInt(192, 168, 1, 63), ipToInt(192, 168, 1, 63),
                    ipToInt(192, 168, 1, 1), ipToInt(255, 255, 255, 0), ipToInt(192, 168, 1, 1), 0);
            plat.nowMs += 5000L;
            ctl.tickVehicleAndHealth();
            check("Reconnected cleanly after DEAD_LINK_RECOVER", "connected", Json.object(ctl.statusJson()).get("phase"));
            plat.gatewayReachable = false;
            plat.nowMs += HomeWifiController.DEAD_LINK_PROBE_INTERVAL_MS;
            ctl.tickVehicleAndHealth();
            plat.nowMs += HomeWifiController.DEAD_LINK_PROBE_INTERVAL_MS;
            ctl.tickVehicleAndHealth();
            check("Cooldown suppresses second disconnect within 180s", "connected", Json.object(ctl.statusJson()).get("phase"));
            check("Disconnect count still 1 during cooldown", Integer.valueOf(1), Integer.valueOf(plat.disconnectCalls));

            // Stale async probe callback ignored if car switches on before callback arrives
            plat.deferGatewayProbe = true;
            plat.nowMs += HomeWifiController.DEAD_LINK_RECOVER_COOLDOWN_MS;
            ctl.tickVehicleAndHealth();
            checkTrue("Deferred gateway probe is queued in-flight", plat.pendingGwProbeCallback != null);
            plat.vehicle = new WifiPlatform.VehicleSnapshot("on", false, true, false, false, 90, false, 1, 0, true);
            plat.nowMs += 1000L;
            ctl.tickVehicleAndHealth();
            check("Car power-on exited Home Wi-Fi to standby", "standby", Json.object(ctl.statusJson()).get("phase"));
            int discBeforeStale = plat.disconnectCalls;
            plat.deliverPendingGatewayProbe(false);
            check("Stale async probe callback ignored after session exit",
                    Integer.valueOf(discBeforeStale), Integer.valueOf(plat.disconnectCalls));
        } finally {
            deleteRec(root);
        }

        // 3. Stealth router guard: gateway never responds from second 0 -> 1 recovery, then DEAD_LINK_PAUSED
        File root2 = Files.createTempDirectory("hw-deadlink-stealth").toFile();
        try {
            HomeWifiStore store2 = new HomeWifiStore(root2);
            store2.upsertOwnerProfile("StealthNet", "secret-pass", true, "[WPA2-PSK-CCMP][ESS]", true);
            store2.setKeepAwakePolicy("30m", "plugged");

            FakeWifiPlatform plat2 = new FakeWifiPlatform();
            plat2.bootId = "boot-stealth-1";
            plat2.nowMs = 10000L;
            plat2.gatewayReachable = false;
            plat2.vehicle = new WifiPlatform.VehicleSnapshot("adm", true, true, false, false, 92, false, 1, 1, false);
            plat2.scanResults.add(new HomeWifiStore.SeenNetwork("StealthNet", "aa:bb:cc:dd:ee:03", 2412, -65, "[WPA2-PSK-CCMP][ESS]"));
            HomeWifiController ctl2 = new HomeWifiController(store2, plat2);
            ctl2.start();
            ctl2.onApStateChanged(WifiPlatform.AP_STATE_DISABLED);
            plat2.wifiState = WifiPlatform.WIFI_STATE_ENABLED;
            ctl2.onWifiStateChanged(WifiPlatform.WIFI_STATE_ENABLED);
            int netId2 = plat2.lastEnabledNetId;
            plat2.conn = new WifiPlatform.ConnectionSnapshot(
                    WifiPlatform.SupState.COMPLETED, netId2, "StealthNet", "aa:bb:cc:dd:ee:03",
                    -65, 2412, ipToInt(10, 0, 0, 50), ipToInt(10, 0, 0, 50),
                    ipToInt(10, 0, 0, 1), ipToInt(255, 255, 255, 0), ipToInt(10, 0, 0, 1), 0);
            ctl2.tickVehicleAndHealth();
            check("Stealth router test connected", "connected", Json.object(ctl2.statusJson()).get("phase"));

            // First 2 failures trigger the single allowed unconfirmed recovery (catches dead-from-second-0 links)
            plat2.nowMs += HomeWifiController.DEAD_LINK_PROBE_INTERVAL_MS;
            ctl2.tickVehicleAndHealth();
            plat2.nowMs += HomeWifiController.DEAD_LINK_PROBE_INTERVAL_MS;
            ctl2.tickVehicleAndHealth();
            check("Unconfirmed dead-from-start link gets 1 recovery attempt",
                    Integer.valueOf(1), Integer.valueOf(plat2.disconnectCalls));

            // Reconnect past cooldown; gateway still drops all probes -> pauses watchdog instead of thrashing
            plat2.nowMs += HomeWifiController.DEAD_LINK_RECOVER_COOLDOWN_MS + 5000L;
            ctl2.tickVehicleAndHealth();
            check("StealthNet reconnected", "connected", Json.object(ctl2.statusJson()).get("phase"));
            plat2.nowMs += HomeWifiController.DEAD_LINK_PROBE_INTERVAL_MS;
            ctl2.tickVehicleAndHealth();
            plat2.nowMs += HomeWifiController.DEAD_LINK_PROBE_INTERVAL_MS;
            ctl2.tickVehicleAndHealth();
            check("Stealth router stays connected after DEAD_LINK_PAUSED",
                    "connected", Json.object(ctl2.statusJson()).get("phase"));
            check("No second disconnect on stealth router", Integer.valueOf(1), Integer.valueOf(plat2.disconnectCalls));
            checkTrue("Flight log recorded DEAD_LINK_PAUSED",
                    store2.flightLog().readPublicTail(65536).contains("DEAD_LINK_PAUSED"));
            int probesAfterPause = plat2.gwProbeCalls;
            plat2.nowMs += HomeWifiController.DEAD_LINK_PROBE_INTERVAL_MS * 2L;
            ctl2.tickVehicleAndHealth();
            check("Zero further probes once DEAD_LINK_PAUSED",
                    Integer.valueOf(probesAfterPause), Integer.valueOf(plat2.gwProbeCalls));
        } finally {
            deleteRec(root2);
        }
    }

    private static int ipToInt(int a, int b, int c, int d) {
        return (a & 0xFF) | ((b & 0xFF) << 8) | ((c & 0xFF) << 16) | ((d & 0xFF) << 24);
    }

    private static void deleteRec(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) {
            for (File k : kids) deleteRec(k);
        }
        f.delete();
    }

    // ---- FakeWifiPlatform for deterministic testing ----

    private static final class FakeWifiPlatform implements WifiPlatform {
        static final class NetEntry {
            final int id;
            final String ssid;
            boolean open;
            boolean enabled;
            NetEntry(int id, String ssid, boolean open, boolean enabled) {
                this.id = id;
                this.ssid = ssid;
                this.open = open;
                this.enabled = enabled;
            }
        }

        Events listener;
        long nowMs = 1000L;
        long suspendOffsetMs = 0L;
        String bootId = "boot-1";
        VehicleSnapshot vehicle = new VehicleSnapshot("on", false, true);
        boolean softApActive = true;
        int softApStateOverride = -1; // -1 = derive from softApActive (13 vs 11)
        boolean holdDisablingOnStop = false;
        boolean blockWifiEnableWhileSoftApActive = false;
        int softApMode = 2;
        int lastRestoredApMode = -1;
        int wifiState = WIFI_STATE_DISABLED;
        int setWifiEnabledCalls = 0;
        boolean holdWifiLock = false;
        boolean holdParkedPower = false;
        int nextNetId = 10;
        int lastEnabledNetId = -1;
        String lastUpsertCaps = null;
        int disconnectCalls = 0;
        int reconnectCalls = 0;
        int routeUpCalls = 0;
        int routeDownCalls = 0;
        boolean adbEnabled = false;
        String adbIp = "";
        boolean lastAdbDeferTeardown = false;
        boolean gatewayReachable = true;
        boolean deferGatewayProbe = false;
        int gwProbeCalls = 0;
        ProbeCallback pendingGwProbeCallback = null;
        boolean bootCompleted = true;
        int fastStartCalls = 0;
        String lastFastStartReason = null;
        boolean fastStartMarkerPresent = false;

        void deliverPendingGatewayProbe(boolean reachable) {
            ProbeCallback cb = pendingGwProbeCallback;
            pendingGwProbeCallback = null;
            if (cb != null) cb.onProbeResult(reachable);
        }

        final List<NetEntry> configured = new ArrayList<NetEntry>();
        final Set<Integer> disabledInRamIds = new LinkedHashSet<Integer>();
        final Set<Integer> removedIds = new LinkedHashSet<Integer>();
        List<HomeWifiStore.SeenNetwork> scanResults = new ArrayList<HomeWifiStore.SeenNetwork>();
        ConnectionSnapshot conn = new ConnectionSnapshot(SupState.DISCONNECTED, -1, "", "", 0, 0, 0, 0, 0, 0, 0, 0);
        final Map<String, Runnable> timers = new LinkedHashMap<String, Runnable>();

        void fireTimer(String tag) {
            Runnable r = timers.remove(tag);
            if (r != null) r.run();
        }

        File wifiPubFile = null;
        String wifiStateDuringRestoreAp = "";

        @Override public void setEventListener(Events l) { this.listener = l; }
        @Override public long elapsedRealtimeMs() { return nowMs; }
        @Override public long uptimeMillis() { return nowMs - suspendOffsetMs; }
        @Override public long wallEpochSec() { return 1700000000L + (nowMs / 1000L); }
        @Override public String bootId() { return bootId; }
        @Override public VehicleSnapshot readVehicle() { return vehicle; }
        @Override public boolean isSoftApActiveOrEnabling() { return softApActive; }
        @Override
        public int getSoftApState() {
            if (softApStateOverride >= 0) return softApStateOverride;
            return softApActive ? AP_STATE_ENABLED : AP_STATE_DISABLED;
        }
        @Override public int getSoftApMode() { return softApMode; }
        @Override public void captureSoftApConfig() {}

        @Override
        public boolean disableSoftAp(int currentMode) {
            softApActive = false;
            if (holdDisablingOnStop) {
                softApStateOverride = AP_STATE_DISABLING;
            } else if (softApStateOverride == AP_STATE_DISABLING) {
                softApStateOverride = AP_STATE_DISABLED;
            }
            return true;
        }

        @Override
        public boolean restoreSoftAp(int mode) {
            if (wifiPubFile != null && wifiPubFile.isFile()) {
                try {
                    wifiStateDuringRestoreAp = String.valueOf(Json.object(HomeWifiStore.readText(wifiPubFile)).get("state"));
                } catch (Exception ignored) {
                }
            }
            wifiState = WIFI_STATE_DISABLED;
            softApActive = true;
            softApStateOverride = -1;
            softApMode = mode;
            lastRestoredApMode = mode;
            return true;
        }

        @Override
        public void stopClientWifiOnly() {
            wifiState = WIFI_STATE_DISABLED;
        }

        @Override
        public void setSessionLocks(boolean holdWifi, boolean holdPower) {
            this.holdWifiLock = holdWifi;
            this.holdParkedPower = holdPower;
        }

        @Override public int getWifiState() { return wifiState; }

        @Override
        public boolean setWifiEnabled(boolean enabled) {
            if (enabled) setWifiEnabledCalls++;
            if (enabled && blockWifiEnableWhileSoftApActive
                    && (softApActive || getSoftApState() == AP_STATE_ENABLED || getSoftApState() == AP_STATE_ENABLING)) {
                return false;
            }
            wifiState = enabled ? WIFI_STATE_ENABLED : WIFI_STATE_DISABLED;
            if (enabled && listener != null) {
                listener.onWifiStateChanged(WIFI_STATE_ENABLED);
            }
            return true;
        }

        @Override public boolean startScan() { return wifiState == WIFI_STATE_ENABLED; }
        @Override public List<HomeWifiStore.SeenNetwork> getScanResults() { return scanResults; }

        @Override
        public List<ConfiguredNet> getConfiguredNetworks() {
            List<ConfiguredNet> out = new ArrayList<ConfiguredNet>();
            for (NetEntry e : configured) {
                out.add(new ConfiguredNet(e.id, e.ssid, e.open, e.enabled));
            }
            return out;
        }

        @Override
        public int upsertWifiNetwork(String ssid, String psk, boolean open, String capabilities, boolean forceUpdateCredentials) {
            lastUpsertCaps = capabilities;
            for (NetEntry e : configured) {
                if (e.ssid.equalsIgnoreCase(ssid)) {
                    e.open = open;
                    e.enabled = true;
                    return e.id;
                }
            }
            int id = nextNetId++;
            configured.add(new NetEntry(id, ssid, open, true));
            return id;
        }

        @Override
        public boolean enableOnlyNetwork(int netId) {
            return enableNetwork(netId, true);
        }

        @Override
        public boolean enableNetwork(int netId, boolean disableOthers) {
            lastEnabledNetId = netId;
            for (NetEntry e : configured) {
                if (e.id == netId) e.enabled = true;
                else if (disableOthers) e.enabled = false;
            }
            return true;
        }

        @Override
        public boolean disableNetworkInRam(int netId) {
            disabledInRamIds.add(Integer.valueOf(netId));
            for (NetEntry e : configured) {
                if (e.id == netId) e.enabled = false;
            }
            return true;
        }

        @Override
        public boolean removeWifiNetwork(int netId) {
            removedIds.add(Integer.valueOf(netId));
            for (Iterator<NetEntry> it = configured.iterator(); it.hasNext(); ) {
                if (it.next().id == netId) it.remove();
            }
            return true;
        }

        @Override public boolean reconnect() { reconnectCalls++; return true; }
        @Override public boolean reassociate() { reconnectCalls++; return true; }
        @Override public boolean disconnect() { disconnectCalls++; return true; }
        @Override public ConnectionSnapshot getConnectionSnapshot() { return conn; }
        @Override public boolean routeUp(String ip, String gateway, String dns1, String dns2) { routeUpCalls++; return true; }
        @Override public void routeDown() { routeDownCalls++; adbEnabled = false; adbIp = ""; }
        @Override
        public boolean setAdbOverWifi(boolean enable, String wlanIp, boolean deferTeardown) {
            this.lastAdbDeferTeardown = deferTeardown;
            if (enable && HomeWifiRouter.validIpv4(wlanIp)) {
                this.adbEnabled = true;
                this.adbIp = wlanIp;
                return true;
            }
            this.adbEnabled = false;
            this.adbIp = "";
            return false;
        }
        @Override
        public void probeGatewayAsync(String localIp, String gatewayIp, int timeoutMs, ProbeCallback callback) {
            gwProbeCalls++;
            if (callback == null) return;
            if (deferGatewayProbe) {
                pendingGwProbeCallback = callback;
            } else {
                callback.onProbeResult(gatewayReachable);
            }
        }
        @Override
        public boolean fastStartProjectionStack(String reason) {
            if (!bootCompleted) return false;
            fastStartCalls++;
            lastFastStartReason = reason;
            fastStartMarkerPresent = true;
            return true;
        }
        @Override
        public void clearProjectionFastStart() {
            fastStartMarkerPresent = false;
        }
        @Override public void scheduleDelayed(String tag, long delayMs, Runnable task) { timers.put(tag, task); }
        @Override public void cancelScheduled(String tag) { timers.remove(tag); }
        @Override public void log(String line) {}
    }
}
