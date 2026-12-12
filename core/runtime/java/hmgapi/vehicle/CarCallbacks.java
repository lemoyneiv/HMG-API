package hmgapi.vehicle;

import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.SystemClock;

import hmgapi.hook.Points;

/**
 * Values the car only pushes to listeners (no getter): the steering wheel heat and
 * rear defogger state (body control's onRemoteTeleHeatingStatusChanged), the drive mode
 * (body control's onDriveModeChanged: getDriveMode would ask the car, which can show the
 * drive mode pop-up), and the outside
 * temperature (climate control's onDatcStatus: DatcStatus, sent on registration and on
 * change; the system service's own ambient callbacks send 0 on the EV6), and the
 * ambient light (the system service's SML_STATUS_CHANGED broadcast, passed on by
 * hmgapi.hook.LightRelay in system_server: a binder registered here as a receiver was
 * accepted but never got a broadcast on the EV6), and the battery info the cluster
 * service answers requestBatteryInfoReq with (onHandleBatteryInfoResp, to every
 * listener: the navigation's own stays registered).
 *
 * A listener interface has dozens of callbacks; implementing it would mean a class
 * built against each car's exact interface. Instead this is a plain binder handed
 * to the car through its own proxy class (Stub.asInterface), answering only the
 * callbacks it reads, by the transaction codes the car's code defines (hook map
 * fields); every other callback is acknowledged and ignored.
 */
final class CarCallbacks {
    /** the outside temperature (climate control's status), with its -40 "no value yet": see Ambient */
    final Ambient outside = new Ambient();
    volatile boolean saidNoAmbient;
    /** body control's heating status: steering wheel heat, rear defogger (raw); MIN_VALUE: not heard yet */
    volatile int wheelHeat = Integer.MIN_VALUE, defogger = Integer.MIN_VALUE;
    /** body control's drive mode (onDriveModeChanged, raw); MIN_VALUE: not heard yet */
    volatile int driveMode = Integer.MIN_VALUE;

    private final BatteryInfo battery = new BatteryInfo();

    /** the ambient light's last status: r, g, b (2 bytes each), brightness, dimmed while driving, drive mode; null until heard */
    volatile byte[] sml;

    private Listener system, bcm;
    private volatile Listener cluster;
    private String lastFailure, lastBcmFailure, lastClusterFailure;   // logged once, not every tick
    private boolean lightAsked;

    /**
     * After QuickBoot STR suspend, clear the cached heating, drive mode and battery readings
     * so they cannot carry over to the next drive.
     */
    synchronized void onWake() {
        wheelHeat = Integer.MIN_VALUE;
        defogger = Integer.MIN_VALUE;
        driveMode = Integer.MIN_VALUE;   // the last drive's mode until the car pushes one
        lightAsked = false;
        battery.clear();
    }

    /** a binder answering some transactions of one interface */
    abstract static class Listener extends Binder {
        static final int MAX_OUT_ARRAY = 64 * 1024;   // a callback's array; a larger last int is something else
        final String descriptor;
        final int[] codes;

        Listener(String descriptor, int... codes) {
            this.descriptor = descriptor;
            this.codes = codes;
            // KitKat's Binder.queryLocalInterface (asInterface asks it) throws without a descriptor;
            // no local interface: asInterface wraps this binder in the car's own proxy
            attachInterface(null, descriptor);
        }

        abstract void got(int code, Parcel data);

        @Override
        protected boolean onTransact(int c, Parcel data, Parcel reply, int flags) {
            if (c == INTERFACE_TRANSACTION) {
                if (reply != null) reply.writeString(descriptor);
                return true;
            }
            try {
                for (int code : codes) {
                    if (c != code) continue;
                    data.enforceInterface(descriptor);
                    got(c, data);
                }
            } catch (Throwable t) {
                System.out.println("vehicle: callback " + c + ": " + t);
            }
            if (reply != null) answer(data, reply);
            return true;   // every other callback: acknowledged, ignored
        }

        /**
         * A callback with an `out` array (the car's IBCMListener.onDigitalKeyDataChanged) sends only
         * the array's length, as its last int, and its proxy reads an array of that length back.
         * Without one the proxy throws, in the car's service, and takes system_server down. Callbacks
         * without one never read past the exception, so the extra bytes don't reach them.
         */
        static void answer(Parcel data, Parcel reply) {
            reply.writeNoException();
            int end = data.dataSize();
            if (end < 4) return;
            data.setDataPosition(end - 4);
            int n = data.readInt();
            if (n >= 0 && n <= MAX_OUT_ARRAY) reply.writeByteArray(new byte[n]);
        }
    }

    /** (re)registers when not registered or the car's service went away; called every tick */
    synchronized void ensure() {
        ensureLight();
        if (bcm != null && !alive("framework.CarServices.bcm")) {   // the service restarted: look it up again
            Hub.services.remove("framework.CarServices.bcm");
            bcm = null;
        }
        if (bcm == null) {
            try {
                Object svc = Hub.bcm();
                if (svc != null) {
                    final int code = (Integer) Points.get(null, "framework.BcmListenerStub.heating", null);
                    final boolean mode = Points.has("framework.BcmListenerStub.driveMode");   // not in every car's map yet
                    final int modeCode = mode ? (Integer) Points.get(null, "framework.BcmListenerStub.driveMode", null) : Integer.MIN_VALUE;
                    // the door status: on a map that has it (registration sends the current one)
                    final int doorCode = Points.has("framework.BcmListenerStub.doors") ? (Integer) Points.get(null, "framework.BcmListenerStub.doors", null) : Integer.MIN_VALUE;
                    java.util.List<Integer> want = new java.util.ArrayList<Integer>();
                    want.add(code);
                    if (mode) want.add(modeCode);
                    if (doorCode != Integer.MIN_VALUE) want.add(doorCode);
                    int[] codes = new int[want.size()];
                    for (int i = 0; i < codes.length; i++) codes[i] = want.get(i);
                    Listener l = new Listener(Points.cls(null, "framework.BcmListener").getName(), codes) {
                        @Override
                        void got(int c, Parcel d) {
                            if (mode && c == modeCode) {
                                int m = d.readInt();
                                if (driveMode == Integer.MIN_VALUE) System.out.println("vehicle: drive mode, first value: " + m);
                                driveMode = m;
                                return;
                            }
                            if (c == doorCode) {
                                int[] v = new int[10];
                                for (int i = 0; i < v.length; i++) v[i] = d.readInt();
                                Hub.doors(v[4], v[5], v[6], v[7]);   // after the four unlock states: driver, passenger, rear left, rear right open
                                return;
                            }
                            int w = d.readInt(), f = d.readInt();
                            if (wheelHeat == Integer.MIN_VALUE) System.out.println("vehicle: heating status, first values: wheel " + w + ", defogger " + f);
                            wheelHeat = w;
                            defogger = f;
                        }
                    };
                    Object proxy = Points.call(null, "framework.BcmListenerStub.asInterface", null, l);
                    Points.call(svc.getClass().getClassLoader(), "framework.BcmService.registerListener", svc, proxy, l);
                    bcm = l;
                    lastBcmFailure = null;
                    System.out.println("vehicle: listening to the body control service (wheel heat, defogger" + (mode ? ", drive mode" : "")
                            + (doorCode == Integer.MIN_VALUE ? "; no door status in this car's map" : ", doors") + ")");
                }
            } catch (Throwable t) {
                String why = String.valueOf(t.getCause() != null ? t.getCause() : t);
                if (!why.equals(lastBcmFailure)) System.out.println("vehicle: body control listener: " + why + " (trying again every few seconds)");
                lastBcmFailure = why;
                Hub.services.remove("framework.CarServices.bcm");
            }
        }
        if (cluster != null && !alive("framework.CarServices.cluster")) {
            Hub.services.remove("framework.CarServices.cluster");
            cluster = null;
        }
        if (cluster == null) {
            try {
                Object svc = Hub.cluster();
                if (svc != null) {
                    int code = (Integer) Points.get(null, "framework.ClusterListenerStub.batteryInfo", null);
                    Listener l = new Listener(Points.cls(null, "framework.ClusterListener").getName(), code) {
                        @Override
                        void got(int c, Parcel d) {
                            battery.received(d.createIntArray(), SystemClock.elapsedRealtime());
                        }
                    };
                    Object proxy = Points.call(null, "framework.ClusterListenerStub.asInterface", null, l);
                    Points.call(svc.getClass().getClassLoader(), "framework.ClusterService.addListener", svc, proxy);
                    cluster = l;
                    lastClusterFailure = null;
                    System.out.println("vehicle: listening to the cluster service (battery info)");
                }
            } catch (Throwable t) {
                String why = String.valueOf(t.getCause() != null ? t.getCause() : t);
                if (!why.equals(lastClusterFailure)) System.out.println("vehicle: cluster listener: " + why + " (trying again every few seconds)");
                lastClusterFailure = why;
                Hub.services.remove("framework.CarServices.cluster");
            }
        }
        if (system != null && !alive("framework.CarServices.datc")) {
            Hub.services.remove("framework.CarServices.datc");
            system = null;
        }
        if (system == null) {
            try {
                Object svc = Hub.datc();
                if (svc != null) {
                    int code = (Integer) Points.get(null, "framework.DatcListenerStub.status", null);
                    final Object creator = Points.get(null, "framework.DatcStatus.creator", null);
                    Listener l = new Listener(Points.cls(null, "framework.DatcListener").getName(), code) {
                        @Override
                        void got(int c, Parcel d) {
                            if (d.readInt() == 0) return;   // a null status
                            Object st = ((android.os.Parcelable.Creator<?>) creator).createFromParcel(d);
                            float f = (Float) Points.call(null, "framework.DatcStatus.outsideTempFahrenheit", st);
                            float cc = (Float) Points.call(null, "framework.DatcStatus.outsideTempCelsius", st);
                            int stateC = (Integer) Points.call(null, "framework.DatcStatus.outsideTempCelsiusState", st);
                            String said = outside.status(f, cc, stateC, android.os.SystemClock.elapsedRealtime());
                            if ("ignored".equals(said) && !saidNoAmbient) {
                                System.out.println("vehicle: climate status: outside temperature " + f + " F, likely no value yet (held back; counts if it stays " + Ambient.HOLD_MS / 60000 + " min)");
                                saidNoAmbient = true;
                            }
                            if ("first".equals(said)) System.out.println("vehicle: climate status, first outside temperature: " + f + " F, " + cc + " C (state " + stateC + ")");
                        }
                    };
                    Object proxy = Points.call(null, "framework.DatcListenerStub.asInterface", null, l);
                    Points.call(svc.getClass().getClassLoader(), "framework.DatcService.registerListener", svc, proxy, l);
                    system = l;
                    lastFailure = null;
                    System.out.println("vehicle: listening to climate control (outside temperature)");
                }
            } catch (Throwable t) {
                String why = String.valueOf(t.getCause() != null ? t.getCause() : t);
                if (!why.equals(lastFailure)) System.out.println("vehicle: climate listener: " + why + " (trying again every few seconds)");
                lastFailure = why;
                Hub.services.remove("framework.CarServices.datc");
            }
        }
    }

    /** the power listener, and its proxy (what the power service knows it by); null while not registered */
    private Listener power;
    private Object powerProxy;
    private boolean powerResponder;
    private String lastPowerFailure;
    static final String RESPONDER = "hmgapi";

    /**
     * A system-off responder on the power service while a mod asked for "shutdown" (want), so
     * the head unit waits for HMG-API's confirmSystemOff (10 s at most) before it shuts down;
     * none otherwise, so HMG-API never holds a shutdown up for nothing. The power status is
     * read every tick either way; the listener also gets its changes pushed.
     */
    synchronized void ensurePower(boolean want) {
        if (power != null && (!alive("framework.CarServices.power") || powerResponder != want)) dropPower();
        if (power != null || !want) return;
        if (!Points.has("framework.PowerService.registerSystemOffResponder") || !Points.has("framework.PowerListenerStub.systemOff")) {
            if (lastPowerFailure == null) System.out.println("vehicle: this car's map has no system-off responder points: no shutdown event");
            lastPowerFailure = "no points";
            return;
        }
        try {
            Object svc = Hub.power();
            if (svc == null) return;
            final int changed = (Integer) Points.get(null, "framework.PowerListenerStub.powerStatusChanged", null);
            final int off = (Integer) Points.get(null, "framework.PowerListenerStub.systemOff", null);
            Listener l = new Listener(Points.cls(null, "framework.PowerListener").getName(), changed, off) {
                @Override
                void got(int c, Parcel d) {
                    if (c == changed) Hub.power(d.readInt());
                    else if (c == off) Hub.systemOff();
                }
            };
            Object proxy = Points.call(null, "framework.PowerListenerStub.asInterface", null, l);
            Points.call(svc.getClass().getClassLoader(), "framework.PowerService.registerSystemOffResponder", svc, proxy, RESPONDER);
            power = l;
            powerProxy = proxy;
            powerResponder = true;
            lastPowerFailure = null;
            System.out.println("vehicle: a system-off responder on the power service (the shutdown event)");
        } catch (Throwable t) {
            String why = String.valueOf(t.getCause() != null ? t.getCause() : t);
            if (!why.equals(lastPowerFailure)) System.out.println("vehicle: power listener: " + why + " (trying again every few seconds)");
            lastPowerFailure = why;
            Hub.services.remove("framework.CarServices.power");
        }
    }

    private void dropPower() {
        try {
            Object svc = Hub.services.get("framework.CarServices.power");
            if (svc != null && powerProxy != null) {
                Points.call(svc.getClass().getClassLoader(), "framework.PowerService.unregisterSystemOffResponder", svc, powerProxy, RESPONDER);
            }
        } catch (Throwable t) {
            // the service went away: so did the registration
        }
        power = null;
        powerProxy = null;
        powerResponder = false;
    }

    /** the responder is done: the power service may go on with the shutdown */
    synchronized boolean confirmSystemOff() {
        try {
            Object svc = Hub.services.get("framework.CarServices.power");
            if (svc == null || powerProxy == null) return false;
            Points.call(svc.getClass().getClassLoader(), "framework.PowerService.confirmSystemOff", svc, powerProxy, RESPONDER);
            return true;
        } catch (Throwable t) {
            System.out.println("vehicle: confirmSystemOff: " + t);
            return false;
        }
    }

    /** after a suspend the power service may still count HMG-API as confirmed: register again */
    synchronized void powerAfterWake() {
        if (power != null) dropPower();
    }

    /**
     * The pack's minimum temperature (whole °C): asks the cluster, waits up to waitMs for
     * the answer. Integer.MIN_VALUE when there's none, or it isn't 8 values with a
     * temperature of -40..60 °C (Launchpad's ClusterBatteryTemperatureReader).
     */
    int packTempMin(long waitMs) {
        return BatteryInfo.packTempMin(batteryInfo(waitMs));
    }

    int rangeKm(long waitMs) {
        return BatteryInfo.rangeKm(batteryInfo(waitMs));
    }

    /**
     * Use a recent cluster reply or wait up to waitMs for one. Readers share the reply
     * and send at most one request every two seconds, even when the cluster doesn't answer.
     */
    private int[] batteryInfo(long waitMs) {
        long started = SystemClock.elapsedRealtime();
        int[] reply = battery.fresh(started);
        if (reply != null || cluster == null) return reply;
        if (battery.beginRequest(SystemClock.elapsedRealtime())) {
            try {
                Object svc = Hub.cluster();
                if (svc == null) return null;
                Points.call(svc.getClass().getClassLoader(), "framework.ClusterService.batteryInfo", svc);
            } catch (Throwable t) {
                Hub.services.remove("framework.CarServices.cluster");
                return null;
            }
        }
        long now = SystemClock.elapsedRealtime();
        while ((reply = battery.fresh(now)) == null && now - started < waitMs) {
            try {
                Thread.sleep(Math.min(20, waitMs - (now - started)));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
            now = SystemClock.elapsedRealtime();
        }
        return reply;
    }

    /** the light's status from LightRelay: hex of r, g, b (2 bytes each), brightness, dimmed, drive mode */
    void lightStatus(String hex) {
        if (hex.length() < 18 || hex.length() % 2 != 0) return;
        byte[] s = new byte[hex.length() / 2];
        try {
            for (int i = 0; i < s.length; i++) s[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        } catch (NumberFormatException e) {
            return;
        }
        if (sml == null) System.out.println("vehicle: ambient light status heard");
        sml = s;
        if (Hub.commands != null) Hub.commands.lightReported(Hub.CarServices.light(s));
    }

    /** asks the car once for its light's status, so the owner's light is known before a mod changes it */
    synchronized void ensureLight() {
        if (lightAsked) return;
        try {
            Object svc = Hub.system();
            if (svc == null) return;
            Points.call(svc.getClass().getClassLoader(), "framework.SystemService.ambientLightStatus", svc);
            lightAsked = true;
        } catch (Throwable t) {
            // the system service isn't up yet: next tick
        }
    }

    /** the car's service binder is still there (it restarts with its process) */
    static boolean alive(String namePoint) {
        Object s = Hub.services.get(namePoint);
        if (s == null) return false;
        try {
            IBinder b = (IBinder) s.getClass().getMethod("asBinder").invoke(s);
            return b != null && b.isBinderAlive();
        } catch (Throwable t) {
            return false;
        }
    }
}
