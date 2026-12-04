package hmgapi.hook;

import android.content.Context;
import android.content.Intent;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Android Auto settings and events for mods (public/state.json "projection", settled
 * by hmgapi.engine.Projection), in GPM's process. Nothing in GPM is replaced:
 *
 * - density: VideoSink.nearestVideoConfiguration gets the asked DPI as density and
 *   real density (what aa-proxy-rs and AA DPI do), for every video setting
 * - sensors, fuel and connector types: SensorSource.init gets the changed lists
 *   (speed left out: the phone doesn't know the car reports speed and doesn't limit
 *   taps; types added; fuel/EV connector types instead of "unknown")
 * - events: the mods that ask hear hmgapi.intent.action.PROJECTION with extras
 *   "event" (aa_connected, aa_disconnected, aa_navigation_focus, aa_guidance,
 *   aa_navigation_message, cp_connected (value 1: wireless), cp_disconnected) and
 *   "value" (int) or "type" (int) + "data" (byte[], an
 *   Android Auto navigation message: 0x8006 destinations and charging stops, 0x8007
 *   next turn distance and time)
 *
 * Settings are read when GPM's process starts; a change applies once GPM restarts
 * (applying changes in HMG-API restarts the apps they touch).
 */
public final class ProjectionHooks {
    private ProjectionHooks() {}

    public static final String ACTION = "hmgapi.intent.action.PROJECTION";
    public static final String PROP_AA_COMPASS_E6 = "hmgapi.aa.compass_e6";
    public static final float STATIONARY_SPEED_MPS = 2.0f;
    public static final int STATIONARY_SPEED_E3 = 2000;

    static Context context;
    static final List<String> listeners = new ArrayList<String>();
    static final Set<Method> hookedLocationMethods = Collections.synchronizedSet(new HashSet<Method>());
    static volatile boolean locationManagerHooked;
    static volatile boolean stampedLocationLogged;

    /** this process's settings and the apps that hear events */
    static JSONObject settings(LoadedApp app) throws Exception {
        context = app.context;
        JSONObject p;
        try {
            p = new JSONObject(Mods.read(Live.STATE)).optJSONObject("projection");
        } catch (Exception e) {
            p = null;
        }
        if (p == null) p = new JSONObject();
        listeners.clear();
        JSONArray ev = p.optJSONArray("events");
        for (int i = 0; ev != null && i < ev.length(); i++) listeners.add(ev.getString(i));
        return p;
    }

    /** CarPlay (DiPO's process): sessions */
    static void dipo(LoadedApp app) throws Exception {
        settings(app);
        if (listeners.isEmpty()) return;
        Points.hook(app.classLoader, "dipo.carplay.session_started", new MethodHook() {
            @Override
            protected void afterHookedMethod(Param m) {
                tell("cp_connected", (Integer) m.args[0]);   // transport: 1 wireless
            }
        });
        Points.hook(app.classLoader, "dipo.carplay.session_finalized", new MethodHook() {
            @Override
            protected void afterHookedMethod(Param m) {
                tell("cp_disconnected", 0);
            }
        });
    }

    static volatile boolean aaConnected;

    static void gpm(LoadedApp app) throws Exception {
        final ClassLoader cl = app.classLoader;
        JSONObject p = settings(app);
        final int density = p.optInt("aa_density", 0);
        final boolean noSpeed = has(p.optJSONArray("aa_sensors_remove"), "speed");
        final int[] add = ints(p.optJSONArray("aa_sensors_add"));
        final int[] fuel = ints(p.optJSONArray("aa_fuel_types")), conn = ints(p.optJSONArray("aa_ev_connectors"));
        if (density > 0) {
            Points.hook(cl, "gpm.video_sink.nearest", new MethodHook() {
                @Override
                protected void beforeHookedMethod(Param m) {
                    m.args[2] = density;
                    m.args[3] = density;
                }
            });
            HmgApi.i("projection: Android Auto density " + density + " (" + p.optString("aa_density_by") + ")");
        }
        hookLocationManagerInGpm();
        try {
            hookSensorSourceLocations(Points.cls(cl, "gpm.sensor_source"));
        } catch (Throwable t) {
            HmgApi.e("projection: SensorSource location hook", t);
        }
        final int speed = (Integer) Points.get(cl, "gpm.sensor_source.speed", null);
        Points.hook(cl, "gpm.sensor_source.init", new MethodHook() {
            @Override
            protected void beforeHookedMethod(Param m) {
                stampedLocationLogged = false;
                int[] sensors = (int[]) m.args[2];
                if (sensors != null && (noSpeed || add.length > 0)) m.args[2] = sensors(sensors, noSpeed ? speed : -1, add);
                if (fuel.length > 0) m.args[4] = fuel;
                if (conn.length > 0) m.args[5] = conn;
            }

            @Override
            protected void afterHookedMethod(Param m) {
                if (m.thisObject != null) {
                    try {
                        hookSensorSourceLocations(m.thisObject.getClass());
                    } catch (Throwable t) {
                        HmgApi.e("projection: SensorSource subclass location hook", t);
                    }
                }
                aaConnected = true;
                tell("aa_connected", 0);
            }
        });
        // a clean end calls destroy; a phone that's just gone (Wi-Fi off, ping timeout) only
        // onDisconnected. One aa_disconnected per session either way
        MethodHook ended = new MethodHook() {
            @Override
            protected void beforeHookedMethod(Param m) {
                if (!aaConnected) return;
                aaConnected = false;
                tell("aa_disconnected", 0);
            }
        };
        Points.hook(cl, "gpm.receiver.destroy", ended);
        Points.hook(cl, "gpm.receiver_service.disconnected", ended);
        Points.hook(cl, "gpm.receiver.send_navigation_focus", new MethodHook() {
            @Override
            protected void beforeHookedMethod(Param m) {
                tell("aa_navigation_focus", (Integer) m.args[0]);   // NAVIGATION_FOCUS_STATE_NATIVE: the car's navigation
            }
        });
        Points.hook(cl, "gpm.navigation_status.status", new MethodHook() {
            @Override
            protected void beforeHookedMethod(Param m) {
                tell("aa_guidance", (Integer) m.args[0]);   // 1 active, 2 inactive, 3 rerouting
            }
        });
    }

    public static int parseCompassPropertyE6(String raw) {
        if (raw == null) return -1;
        String s = raw.trim();
        if (s.isEmpty()) return -1;
        try {
            int e6 = Integer.parseInt(s);
            return (e6 >= 0 && e6 < 360000000) ? e6 : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    static int activeCarCompassE6() {
        try {
            return parseCompassPropertyE6(System.getProperty(PROP_AA_COMPASS_E6));
        } catch (Throwable ignored) {
            return -1;
        }
    }

    /**
     * Stamps {@code bearingE6} onto stationary ({@code < 2 m/s}) unpacked primitive
     * {@code SensorSource.reportLocationData} arguments ({@code (..., hasSpeed, speed, hasBearing, bearing)}).
     */
    public static boolean stampStationaryPrimitiveLocationArgs(Class<?>[] paramTypes, Object[] args, int bearingE6) {
        if (bearingE6 < 0 || bearingE6 >= 360000000 || paramTypes == null || args == null) return false;
        int n = paramTypes.length;
        if (n < 7 || args.length != n || paramTypes[0] != long.class) return false;
        if (paramTypes[n - 4] != boolean.class || paramTypes[n - 2] != boolean.class) return false;

        Class<?> spdType = paramTypes[n - 3];
        Class<?> brgType = paramTypes[n - 1];
        boolean hasSpd = Boolean.TRUE.equals(args[n - 4]);

        if (spdType == float.class && brgType == float.class) {
            float spd = (hasSpd && args[n - 3] instanceof Number) ? ((Number) args[n - 3]).floatValue() : 0f;
            if (hasSpd && spd >= STATIONARY_SPEED_MPS) return false;
            args[n - 2] = Boolean.TRUE;
            args[n - 1] = Float.valueOf(bearingE6 / 1000000.0f);
            return true;
        }
        if (spdType == int.class && brgType == int.class) {
            int spdE3 = (hasSpd && args[n - 3] instanceof Number) ? ((Number) args[n - 3]).intValue() : 0;
            if (hasSpd && spdE3 >= STATIONARY_SPEED_E3) return false;
            args[n - 2] = Boolean.TRUE;
            args[n - 1] = Integer.valueOf(bearingE6);
            return true;
        }
        return false;
    }

    public static Location stampStationaryLocation(Location loc, int bearingE6) {
        if (loc == null || bearingE6 < 0 || bearingE6 >= 360000000) return loc;
        boolean hasSpd = loc.hasSpeed();
        float spd = hasSpd ? loc.getSpeed() : 0f;
        if (hasSpd && spd >= STATIONARY_SPEED_MPS) return loc;
        Location copy = new Location(loc);
        copy.setBearing(bearingE6 / 1000000.0f);
        return copy;
    }

    static boolean isLocationReportCandidate(Method meth) {
        int mod = meth.getModifiers();
        if (Modifier.isNative(mod) || Modifier.isAbstract(mod)) return false;
        Class<?>[] pts = meth.getParameterTypes();
        for (int i = 0; i < pts.length; i++) {
            if (pts[i] == Location.class) return true;
        }
        if (!meth.getName().toLowerCase(Locale.US).contains("location")) return false;
        int n = pts.length;
        return n >= 7 && pts[0] == long.class && pts[n - 4] == boolean.class && pts[n - 2] == boolean.class
                && ((pts[n - 3] == float.class && pts[n - 1] == float.class)
                || (pts[n - 3] == int.class && pts[n - 1] == int.class));
    }

    private static void hookSensorSourceLocations(Class<?> startCls) {
        final MethodHook hook = new MethodHook() {
            @Override
            protected void beforeHookedMethod(Param p) {
                int e6 = activeCarCompassE6();
                if (e6 < 0 || p.args == null || !(p.method instanceof Method)) return;
                Method meth = (Method) p.method;
                boolean stamped = false;
                for (int i = 0; i < p.args.length; i++) {
                    if (p.args[i] instanceof Location) {
                        Location orig = (Location) p.args[i];
                        Location next = stampStationaryLocation(orig, e6);
                        if (next != orig) {
                            p.args[i] = next;
                            stamped = true;
                        }
                    }
                }
                if (!stamped) {
                    stamped = stampStationaryPrimitiveLocationArgs(meth.getParameterTypes(), p.args, e6);
                }
                if (stamped && !stampedLocationLogged) {
                    stampedLocationLogged = true;
                    HmgApi.i("projection: stamped stationary car compass (" + (e6 / 1000000.0f)
                            + " deg) on " + meth.getDeclaringClass().getSimpleName() + "." + meth.getName());
                }
            }
        };
        for (Class<?> c = startCls; c != null && c != Object.class; c = c.getSuperclass()) {
            String cname = c.getName();
            if (cname.startsWith("android.") || cname.startsWith("java.")) break;
            for (Method m : c.getDeclaredMethods()) {
                if (!isLocationReportCandidate(m)) continue;
                if (!hookedLocationMethods.add(m)) continue;
                m.setAccessible(true);
                Bridge.hookMethod(m, hook);
            }
        }
    }

    private static void hookLocationManagerInGpm() {
        if (locationManagerHooked) return;
        locationManagerHooked = true;
        try {
            MethodHook afterReq = new MethodHook() {
                @Override
                protected void afterHookedMethod(Param p) {
                    if (p.thisObject != null) {
                        wrapLocationManagerTransports(p.thisObject);
                    }
                }
            };
            for (Method m : LocationManager.class.getDeclaredMethods()) {
                int mod = m.getModifiers();
                if (Modifier.isNative(mod) || Modifier.isAbstract(mod)) continue;
                if (!"requestLocationUpdates".equals(m.getName())) continue;
                m.setAccessible(true);
                Bridge.hookMethod(m, afterReq);
            }
        } catch (Throwable t) {
            HmgApi.e("projection: LocationManager hook", t);
        }
    }

    @SuppressWarnings("unchecked")
    static int wrapLocationManagerTransports(Object lm) {
        if (lm == null) return 0;
        try {
            Field mapField = null;
            for (Class<?> c = lm.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                try {
                    Field f = c.getDeclaredField("mListeners");
                    if (Map.class.isAssignableFrom(f.getType())) {
                        f.setAccessible(true);
                        mapField = f;
                        break;
                    }
                } catch (NoSuchFieldException ignored) {
                }
            }
            if (mapField == null) return 0;
            Object raw = mapField.get(lm);
            if (!(raw instanceof Map)) return 0;
            Map<Object, Object> map = (Map<Object, Object>) raw;
            int wrapped = 0;
            synchronized (map) {
                for (Object transport : map.values()) {
                    if (transport == null) continue;
                    Field lf = null;
                    for (Class<?> tc = transport.getClass(); tc != null && tc != Object.class; tc = tc.getSuperclass()) {
                        try {
                            Field f = tc.getDeclaredField("mListener");
                            if (LocationListener.class.isAssignableFrom(f.getType())) {
                                f.setAccessible(true);
                                lf = f;
                                break;
                            }
                        } catch (NoSuchFieldException ignored) {
                        }
                    }
                    if (lf == null) continue;
                    Object cur = lf.get(transport);
                    if (cur instanceof LocationListener
                            && !(cur instanceof GpmStationaryLocationFilter)
                            && !cur.getClass().getName().contains("StationaryBearingFilter")) {
                        lf.set(transport, new GpmStationaryLocationFilter((LocationListener) cur));
                        wrapped++;
                    }
                }
            }
            return wrapped;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    static final class GpmStationaryLocationFilter implements LocationListener {
        private final LocationListener delegate;

        GpmStationaryLocationFilter(LocationListener delegate) {
            this.delegate = delegate;
        }

        @Override
        public void onLocationChanged(Location loc) {
            int e6 = activeCarCompassE6();
            if (loc != null && e6 >= 0) {
                Location next = stampStationaryLocation(loc, e6);
                if (next != loc && !stampedLocationLogged) {
                    stampedLocationLogged = true;
                    HmgApi.i("projection: stamped stationary car compass (" + (e6 / 1000000.0f)
                            + " deg) via GPM LocationManager");
                }
                delegate.onLocationChanged(next);
                return;
            }
            delegate.onLocationChanged(loc);
        }

        @Override
        public void onStatusChanged(String provider, int status, Bundle extras) {
            delegate.onStatusChanged(provider, status, extras);
        }

        @Override
        public void onProviderEnabled(String provider) {
            delegate.onProviderEnabled(provider);
        }

        @Override
        public void onProviderDisabled(String provider) {
            delegate.onProviderDisabled(provider);
        }
    }

    /** the offered sensor list without one type (-1: none) and with the added ones */
    static int[] sensors(int[] in, int drop, int[] add) {
        int[] tmp = new int[in.length + add.length];
        int n = 0;
        for (int s : in) if (s != drop) tmp[n++] = s;
        for (int a : add) {
            boolean dup = false;
            for (int i = 0; i < n; i++) dup |= tmp[i] == a;
            if (!dup) tmp[n++] = a;
        }
        int[] out = new int[n];
        System.arraycopy(tmp, 0, out, 0, n);
        return out;
    }

    /**
     * For a mod's code in GPM that sees Android Auto's navigation messages (the
     * wireless mod's library patch hands them over as "S|P <len> <hex>"): passes
     * them on to the mods that asked for projection events.
     */
    public static void navigationDump(String line) {
        if (line == null || listeners.isEmpty()) return;
        String[] w = line.trim().split(" ");
        if (w.length < 3) return;
        int type = "S".equals(w[0]) ? 0x8006 : "P".equals(w[0]) ? 0x8007 : 0;
        if (type == 0 || w[2].length() % 2 != 0) return;
        byte[] data = new byte[w[2].length() / 2];
        try {
            for (int i = 0; i < data.length; i++) data[i] = (byte) Integer.parseInt(w[2].substring(2 * i, 2 * i + 2), 16);
        } catch (NumberFormatException e) {
            return;
        }
        Intent i = new Intent(ACTION).putExtra("event", "aa_navigation_message").putExtra("type", type).putExtra("data", data);
        send(i);
    }

    static void tell(String event, int value) {
        if (listeners.isEmpty()) return;
        send(new Intent(ACTION).putExtra("event", event).putExtra("value", value));
    }

    static void send(Intent i) {
        if (context == null) return;
        for (String pkg : listeners) {
            try {
                // a mod's app that was never opened is "stopped": without the flag Android drops it
                context.sendBroadcast(new Intent(i).setPackage(pkg).addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES));
            } catch (Throwable t) {
                HmgApi.e("projection: event to " + pkg, t);
            }
        }
    }

    static boolean has(JSONArray a, String v) {
        for (int i = 0; a != null && i < a.length(); i++) if (v.equals(a.optString(i))) return true;
        return false;
    }

    static int[] ints(JSONArray a) {
        int n = a == null ? 0 : a.length();
        int[] out = new int[n];
        for (int i = 0; i < n; i++) out[i] = a.optInt(i);
        return out;
    }
}
