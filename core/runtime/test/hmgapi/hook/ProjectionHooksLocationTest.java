package hmgapi.hook;

import android.location.Location;
import android.location.LocationListener;
import android.os.Bundle;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Off-car unit tests for {@link ProjectionHooks} stationary Android Auto car compass
 * bearing stamping across {@code LocationManager} transports and {@code SensorSource} wrappers.
 */
public final class ProjectionHooksLocationTest {
    private static int checks = 0;
    private static int fails = 0;

    private static void check(String label, boolean ok) {
        checks++;
        if (ok) {
            System.out.println("ok    " + label);
        } else {
            System.out.println("FAIL  " + label);
            fails++;
        }
    }

    static class FakeSensorSource {
        public int reportLocation(Location loc) {
            return loc != null ? 0 : -1;
        }

        public int reportLocationData(long ts, double lat, double lon,
                boolean hasAcc, float acc, boolean hasAlt, double alt,
                boolean hasSpd, float spd, boolean hasBrg, float brg) {
            return 0;
        }

        public int reportLocationDataE6(long ts, int latE7, int lonE7,
                boolean hasAcc, int accE3, boolean hasAlt, int altE2,
                boolean hasSpd, int spdE3, boolean hasBrg, int brgE6) {
            return 0;
        }

        private native int nativeReportLocationData(long ts, int latE7, int lonE7,
                boolean hasAcc, int accE3, boolean hasAlt, int altE2,
                boolean hasSpd, int spdE3, boolean hasBrg, int brgE6);
    }

    static final class FakeTransport {
        @SuppressWarnings("unused")
        private LocationListener mListener;

        FakeTransport(LocationListener l) {
            this.mListener = l;
        }

        void deliver(Location loc) {
            mListener.onLocationChanged(loc);
        }
    }

    static final class FakeLm {
        final Map<LocationListener, FakeTransport> mListeners = new LinkedHashMap<LocationListener, FakeTransport>();
    }

    public static void main(String[] args) throws Exception {
        check("parseCompassPropertyE6: parses valid 97.5 deg",
                ProjectionHooks.parseCompassPropertyE6("97500000") == 97500000);
        check("parseCompassPropertyE6: rejects empty/out-of-range",
                ProjectionHooks.parseCompassPropertyE6("") == -1
                        && ProjectionHooks.parseCompassPropertyE6(null) == -1
                        && ProjectionHooks.parseCompassPropertyE6("360000000") == -1);

        // Candidate detection: hooks pure Java wrappers, NEVER ACC_NATIVE methods
        Method mLoc = FakeSensorSource.class.getDeclaredMethod("reportLocation", Location.class);
        Method mFloat = FakeSensorSource.class.getDeclaredMethod("reportLocationData",
                long.class, double.class, double.class, boolean.class, float.class,
                boolean.class, double.class, boolean.class, float.class, boolean.class, float.class);
        Method mInt = FakeSensorSource.class.getDeclaredMethod("reportLocationDataE6",
                long.class, int.class, int.class, boolean.class, int.class,
                boolean.class, int.class, boolean.class, int.class, boolean.class, int.class);
        Method mNative = FakeSensorSource.class.getDeclaredMethod("nativeReportLocationData",
                long.class, int.class, int.class, boolean.class, int.class,
                boolean.class, int.class, boolean.class, int.class, boolean.class, int.class);

        check("isLocationReportCandidate: accepts Location and unpacked Java wrappers",
                ProjectionHooks.isLocationReportCandidate(mLoc)
                        && ProjectionHooks.isLocationReportCandidate(mFloat)
                        && ProjectionHooks.isLocationReportCandidate(mInt));
        check("isLocationReportCandidate: strictly skips ACC_NATIVE methods",
                !ProjectionHooks.isLocationReportCandidate(mNative));

        // Primitive float & E6 stamping below 2.0 m/s
        Object[] fParked = { 1000L, 33.0d, -96.0d, true, 4.0f, false, 0.0d, true, 0.0f, false, 0.0f };
        check("stampStationaryPrimitiveLocationArgs: stamps float bearing when parked (0.0 m/s)",
                ProjectionHooks.stampStationaryPrimitiveLocationArgs(mFloat.getParameterTypes(), fParked, 97500000)
                        && Boolean.TRUE.equals(fParked[9])
                        && Math.abs(((Float) fParked[10]).floatValue() - 97.5f) < 0.001f);

        Object[] fMoving = { 1000L, 33.0d, -96.0d, true, 4.0f, false, 0.0d, true, 8.5f, true, 277.5f };
        check("stampStationaryPrimitiveLocationArgs: preserves moving float bearing (>= 2.0 m/s)",
                !ProjectionHooks.stampStationaryPrimitiveLocationArgs(mFloat.getParameterTypes(), fMoving, 97500000)
                        && Math.abs(((Float) fMoving[10]).floatValue() - 277.5f) < 0.001f);

        Object[] iParked = { 1000L, 330000000, -960000000, true, 4000, false, 0, true, 1200, true, 0 };
        check("stampStationaryPrimitiveLocationArgs: stamps E6 bearing when creeping (1.2 m/s < 2.0 m/s)",
                ProjectionHooks.stampStationaryPrimitiveLocationArgs(mInt.getParameterTypes(), iParked, 97500000)
                        && Boolean.TRUE.equals(iParked[9])
                        && Integer.valueOf(97500000).equals(iParked[10]));

        // LocationManager transport wrapper test with live hmgapi.aa.compass_e6 property
        final List<String> seen = new ArrayList<String>();
        LocationListener rawListener = new LocationListener() {
            @Override
            public void onLocationChanged(Location l) {
                seen.add(l.hasBearing() + ":" + (l.hasBearing() ? l.getBearing() : -1f));
            }
            @Override public void onStatusChanged(String p, int s, Bundle b) {}
            @Override public void onProviderEnabled(String p) {}
            @Override public void onProviderDisabled(String p) {}
        };
        FakeLm lm = new FakeLm();
        FakeTransport tr = new FakeTransport(rawListener);
        lm.mListeners.put(rawListener, tr);
        check("wrapLocationManagerTransports: wraps listener once and keeps key intact",
                ProjectionHooks.wrapLocationManagerTransports(lm) == 1
                        && ProjectionHooks.wrapLocationManagerTransports(lm) == 0
                        && lm.mListeners.containsKey(rawListener));

        try {
            System.setProperty(ProjectionHooks.PROP_AA_COMPASS_E6, "97500000");
            Location parked = new Location("gps");
            tr.deliver(parked);
            check("GpmStationaryLocationFilter: stamps 97.5 deg onto bearing-less parked Location without mutating caller",
                    !parked.hasBearing() && "true:97.5".equals(seen.get(0)));

            Location moving = new Location("gps");
            moving.setSpeed(6.0f);
            moving.setBearing(180.0f);
            tr.deliver(moving);
            check("GpmStationaryLocationFilter: leaves moving Location (>= 2.0 m/s) untouched",
                    "true:180.0".equals(seen.get(1)));
        } finally {
            System.setProperty(ProjectionHooks.PROP_AA_COMPASS_E6, "");
        }

        if (fails > 0) {
            System.err.println("FAIL  " + fails + " of " + checks + " ProjectionHooksLocation checks failed");
            System.exit(1);
        }
        System.out.println("ok    all " + checks + " ProjectionHooksLocation checks passed");
    }
}
