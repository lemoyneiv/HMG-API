package hmgapi.engine;

/** MapCheck.loadable: the file verify-map's class loader opens for each of an app's map files. */
public final class MapCheckTest {
    static int checks;

    static void is(String label, String want, String got) {
        if (!want.equals(got)) throw new AssertionError(label + ": wanted " + want + ", got " + got);
        checks++;
    }

    public static void main(String[] args) {
        is("an app in /system/app: its APK", "/system/app/DiPO.apk", MapCheck.loadable("/system/app/DiPO.odex"));
        // SystemUI is a privileged app: before, it was given a SystemUI.jar that isn't there, and every
        // SystemUI point failed verify-map (ClassNotFoundException), so the whole map and the hooks were off
        is("an app in /system/priv-app (SystemUI): its APK", "/system/priv-app/SystemUI.apk",
                MapCheck.loadable("/system/priv-app/SystemUI.odex"));
        is("a library an app uses: its jar", "/system/framework/com.tcc.iap2.jar",
                MapCheck.loadable("/system/framework/com.tcc.iap2.odex"));
        is("a name already without .odex: as it is", "/system/framework/x.jar", MapCheck.loadable("/system/framework/x.jar"));
        System.out.println("ok    verify-map opens each app's APK, /system/priv-app included (" + checks + " checks)");
    }
}
