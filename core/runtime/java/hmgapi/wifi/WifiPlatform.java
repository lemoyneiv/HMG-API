package hmgapi.wifi;

import java.util.List;

/**
 * Hardware and OS abstraction for HomeWifiController (no Android SDK imports so the full
 * state machine is deterministically unit-testable in --fast host runs).
 */
public interface WifiPlatform {
    int WIFI_STATE_DISABLING = 0;
    int WIFI_STATE_DISABLED = 1;
    int WIFI_STATE_ENABLING = 2;
    int WIFI_STATE_ENABLED = 3;
    int WIFI_STATE_UNKNOWN = 4;

    int AP_STATE_DISABLING = 10;
    int AP_STATE_DISABLED = 11;
    int AP_STATE_ENABLING = 12;
    int AP_STATE_ENABLED = 13;

    enum SupState {
        DISCONNECTED,
        INACTIVE,
        SCANNING,
        AUTHENTICATING,
        ASSOCIATING,
        ASSOCIATED,
        FOUR_WAY_HANDSHAKE,
        GROUP_HANDSHAKE,
        COMPLETED,
        DORMANT,
        UNINITIALIZED,
        INVALID
    }

    final class ConfiguredNet {
        public final int netId;
        public final String ssid;
        public final boolean open;
        public final boolean enabled;

        public ConfiguredNet(int netId, String ssid, boolean open, boolean enabled) {
            this.netId = netId;
            this.ssid = WifiSecurity.cleanSsid(ssid);
            this.open = open;
            this.enabled = enabled;
        }
    }

    final class ConnectionSnapshot {
        public final SupState supState;
        public final int netId;
        public final String ssid;
        public final String bssid;
        public final int rssiDbm;
        public final int freqMhz;
        public final int wifiInfoIp;
        public final int dhcpIp;
        public final int dhcpGateway;
        public final int dhcpNetmask;
        public final int dhcpDns1;
        public final int dhcpDns2;

        public ConnectionSnapshot(SupState supState, int netId, String ssid, String bssid,
                                  int rssiDbm, int freqMhz, int wifiInfoIp,
                                  int dhcpIp, int dhcpGateway, int dhcpNetmask, int dhcpDns1, int dhcpDns2) {
            this.supState = supState == null ? SupState.DISCONNECTED : supState;
            this.netId = netId;
            this.ssid = WifiSecurity.cleanSsid(ssid);
            this.bssid = bssid == null ? "" : bssid;
            this.rssiDbm = rssiDbm;
            this.freqMhz = freqMhz;
            this.wifiInfoIp = wifiInfoIp;
            this.dhcpIp = dhcpIp;
            this.dhcpGateway = dhcpGateway;
            this.dhcpNetmask = dhcpNetmask;
            this.dhcpDns1 = dhcpDns1;
            this.dhcpDns2 = dhcpDns2;
        }
    }

    final class VehicleSnapshot {
        public final String power;   // "on", "logic_on", "system_ready", "delay_mode", "adm", "preparing_off", "off", "booting", ""
        public final boolean parked;
        public final boolean gearPark;
        public final boolean pluggedIn;
        public final boolean charging;
        public final int bat12vSoc;  // 0..100, or -1 if unknown
        public final boolean saver12v;
        public final int doorsClosed; // 1 = all closed, 0 = a door open, -1 = unknown
        public final int doorsLocked; // 1 = all locked, 0 = any door unlocked, -1 = unknown
        public final boolean ignOn;   // true when IBCMService.getIGNStatus() is active (1)

        public VehicleSnapshot(String power, boolean parked, boolean gearPark) {
            this(power, parked, gearPark, false, false, -1, false, -1, -1, false);
        }

        public VehicleSnapshot(String power, boolean parked, boolean gearPark,
                               boolean pluggedIn, boolean charging, int bat12vSoc, boolean saver12v) {
            this(power, parked, gearPark, pluggedIn, charging, bat12vSoc, saver12v, -1, -1, false);
        }

        public VehicleSnapshot(String power, boolean parked, boolean gearPark,
                               boolean pluggedIn, boolean charging, int bat12vSoc, boolean saver12v,
                               int doorsClosed) {
            this(power, parked, gearPark, pluggedIn, charging, bat12vSoc, saver12v, doorsClosed, -1, false);
        }

        public VehicleSnapshot(String power, boolean parked, boolean gearPark,
                               boolean pluggedIn, boolean charging, int bat12vSoc, boolean saver12v,
                               int doorsClosed, int doorsLocked) {
            this(power, parked, gearPark, pluggedIn, charging, bat12vSoc, saver12v, doorsClosed, doorsLocked, false);
        }

        public VehicleSnapshot(String power, boolean parked, boolean gearPark,
                               boolean pluggedIn, boolean charging, int bat12vSoc, boolean saver12v,
                               int doorsClosed, int doorsLocked, boolean ignOn) {
            this.power = power == null ? "" : power.trim();
            this.parked = parked;
            this.gearPark = gearPark;
            this.pluggedIn = pluggedIn || charging;
            this.charging = charging;
            this.bat12vSoc = bat12vSoc;
            this.saver12v = saver12v;
            this.doorsClosed = doorsClosed;
            this.doorsLocked = doorsLocked;
            this.ignOn = ignOn;
        }

        public boolean isPowerOn() {
            return "on".equalsIgnoreCase(power) || power.isEmpty();
        }
    }

    static String micomPowerCodeToName(int p) {
        switch (p) {
            case 0: return "on";
            case 1: return "logic_on";
            case 2: return "adm";
            case 3: return "accessory";
            case 4: return "starting";
            case 5: return "system_ready";
            case 6: return "delay_mode";
            case 7: return "preparing_off";
            case 255: return "off";
            default: return "";
        }
    }

    /**
     * Returns true when direct BCM ignition=1 should promote MICOM power to "on" ~1s ahead of
     * IMicomPowerService. Locked/closed delay_mode (parked Remote Climate) stays parked until
     * a door is unlocked or opened, or IMicomPowerService transitions to ACC_ON (0).
     *
     * During ACC_ON (0) -> ADM (2) power-off, IMicomPowerService flips to ADM (2) up to ~1s
     * before IBCMService.getIGNStatus() drops 1 -> 0; sawIgnOffSincePowerOn prevents promoting
     * ADM back to "on" until ignition has actually dropped to 0 at least once since leaving ACC_ON.
     */
    static boolean shouldPromoteIgnitionToPowerOn(String power, boolean directIgnOn, int doorsLocked, int doorsClosed) {
        return shouldPromoteIgnitionToPowerOn(power, directIgnOn, doorsLocked, doorsClosed, true);
    }

    static boolean shouldPromoteIgnitionToPowerOn(String power, boolean directIgnOn, int doorsLocked, int doorsClosed,
                                                  boolean sawIgnOffSincePowerOn) {
        if (!directIgnOn || power == null) return false;
        if ("adm".equalsIgnoreCase(power)) {
            return sawIgnOffSincePowerOn;
        }
        if ("delay_mode".equalsIgnoreCase(power) || "system_ready".equalsIgnoreCase(power)) {
            return doorsLocked == 0 || doorsClosed == 0;
        }
        return false;
    }

    static boolean isHscanCharging(int chargingStatus) {
        return chargingStatus > 0 && chargingStatus < 0xff;
    }

    static boolean isHscanPluggedIn(int chargingStatus, int connectStatus, int obcPdStat) {
        return isHscanCharging(chargingStatus)
                || (connectStatus > 0 && connectStatus < 0x0f)
                || obcPdStat == 1
                || obcPdStat == 2;
    }

    static boolean parseChargingReading(String raw) {
        if (raw == null) return false;
        String v = raw.trim();
        if (v.isEmpty() || "-".equals(v) || "0".equals(v)
                || "off".equalsIgnoreCase(v) || "false".equalsIgnoreCase(v)) {
            return false;
        }
        if ("true".equalsIgnoreCase(v)) return true;
        try {
            return isHscanCharging(Integer.parseInt(v));
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /**
     * Returns true when parked Dark Standby should disable Classic Bluetooth in RAM
     * ({@code IBluetoothManager.disable(false)}) to prevent {@code BTCMStateMachine}'s
     * zero-backoff 2.4 GHz {@code HCI_Create_Connection} link-loss paging storm from starving
     * {@code wlan0} once the driver's phone walks indoors.
     */
    static boolean shouldDisableBluetoothForDarkStandby(int pwrSt, boolean directIgnOn,
                                                        boolean btEnabledFlag, int btAdapterState) {
        if (directIgnOn) return false;
        if (pwrSt < 0 || pwrSt == 0 || pwrSt == 1 || pwrSt == 7 || pwrSt == 255) {
            return false;
        }
        // BluetoothAdapter.STATE_TURNING_ON == 11, STATE_ON == 12
        return btEnabledFlag || btAdapterState == 11 || btAdapterState == 12;
    }

    /**
     * Orders post-standby Bluetooth re-enable behind Mode 2 SoftAP readiness so wireless
     * CarPlay / Android Auto never starts its Bluetooth handshake while {@code wlan0} is still
     * switching out of station mode, with a bounded timeout fallback so Bluetooth always recovers.
     */
    static boolean shouldCompleteBluetoothRestoreAfterStandby(boolean projectionApRequested,
                                                              int apState,
                                                              int wifiState,
                                                              long restoreStartedMs,
                                                              long nowElapsedMs,
                                                              long maxWaitMs) {
        if (!projectionApRequested) return true;
        if (apState == AP_STATE_ENABLED && wifiState == WIFI_STATE_DISABLED) return true;
        return restoreStartedMs <= 0L || (nowElapsedMs - restoreStartedMs) >= maxWaitMs;
    }

    long ADM_EXIT_POLL_MS = 10000L;
    long ADM_EXIT_FALLBACK_WAIT_MS = 210000L;
    int ADM_EXIT_WAIT = 0;
    int ADM_EXIT_CANCEL = 1;
    int ADM_EXIT_FALLBACK = 2;

    /**
     * Returns true when MICOM has already entered or completed system power-off, so Home Wi-Fi
     * must exit any active session rather than fighting stock Wi-Fi teardown or holding parked
     * power locks.
     */
    static boolean isShuttingDownPower(String power) {
        return power != null
                && ("preparing_off".equalsIgnoreCase(power) || "off".equalsIgnoreCase(power));
    }

    /**
     * Decides whether the post-{@code requestPwrKeepStop(1)} ADM-exit watchdog should keep waiting,
     * cancel, or fire the {@code ISystemService.requestDelayModeOnADM()} ({@code 0x011d}) 12V
     * fail-safe. MICOM latches {@code 0x011d} across a same-boot {@code IG_ON} resume without
     * reboot (with no Java cancel/reset API), so we only invoke it if MICOM stays stuck in ADM
     * ({@code pwrSt == 2}) past stock ADM's ~180 s timeout ({@value #ADM_EXIT_FALLBACK_WAIT_MS} ms).
     */
    static int evaluateAdmExitFallback(int pwrSt,
                                       boolean ignOn,
                                       boolean pwrKeepHeld,
                                       boolean peerManaging,
                                       long elapsedSinceStopMs,
                                       long maxWaitMs) {
        if (pwrKeepHeld || peerManaging || ignOn || pwrSt != 2) {
            return ADM_EXIT_CANCEL;
        }
        return elapsedSinceStopMs >= maxWaitMs ? ADM_EXIT_FALLBACK : ADM_EXIT_WAIT;
    }

    interface Events {
        void onApStateChanged(int apState);
        void onWifiStateChanged(int wifiState);
        void onScanResultsAvailable();
        void onSupplicantStateChanged(SupState state, boolean authError);
        void onNetworkConnected();
        void onVehicleSignalChanged();
    }

    void setEventListener(Events listener);

    long elapsedRealtimeMs();
    long uptimeMillis();
    long wallEpochSec();
    String bootId();

    VehicleSnapshot readVehicle();

    boolean isSoftApActiveOrEnabling();
    int getSoftApState();
    int getSoftApMode();
    void captureSoftApConfig();
    boolean disableSoftAp(int currentMode);
    boolean restoreSoftAp(int mode);
    void stopClientWifiOnly();

    void setSessionLocks(boolean holdWifiLock, boolean holdParkedPower);

    int getWifiState();
    boolean setWifiEnabled(boolean enabled);
    boolean startScan();
    List<HomeWifiStore.SeenNetwork> getScanResults();
    List<ConfiguredNet> getConfiguredNetworks();

    int upsertWifiNetwork(String ssid, String psk, boolean open, String capabilities, boolean forceUpdateCredentials);
    boolean enableOnlyNetwork(int netId);
    boolean enableNetwork(int netId, boolean disableOthers);
    boolean disableNetworkInRam(int netId);
    boolean removeWifiNetwork(int netId);
    boolean reconnect();
    boolean reassociate();
    boolean disconnect();

    ConnectionSnapshot getConnectionSnapshot();

    boolean routeUp(String ip, String gateway, String dns1, String dns2);
    void routeDown();
    boolean setAdbOverWifi(boolean enable, String wlanIp, boolean deferTeardown);

    interface ProbeCallback {
        void onProbeResult(boolean reachable);
    }

    /**
     * Asynchronously probes bidirectional LAN reachability from {@code localIp} to
     * {@code gatewayIp} off the controller lock, invoking {@code callback} on the platform
     * handler thread once complete.
     */
    void probeGatewayAsync(String localIp, String gatewayIp, int timeoutMs, ProbeCallback callback);

    boolean fastStartProjectionStack(String reason);
    void clearProjectionFastStart();

    void scheduleDelayed(String tag, long delayMs, Runnable task);
    void cancelScheduled(String tag);
    void log(String line);
}
