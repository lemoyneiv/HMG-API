#!/bin/sh
# Off-car test of HMG-API's BLE stack:
#   1. core/loader/ble.c's Bluedroid HCI/ACL coexistence filter (non-blocking O_NONBLOCK
#      pipe backpressure, 0x3E capture and immediate LE handle tracking, Classic vs LE ACL
#      routing, 0x13 mixed Classic+LE credit zeroing, 0x0E copy-and-forward, 0x05 untrack,
#      and adapter-restart shutdown/restore);
#   2. BleAuth caller authorization via hmgapid public/services.txt session IDs & UID map,
#      BleSession non-blocking bounded queue, BleCentral scoped LE_Host_Support & BT off/on
#      recovery, controller version identification (BTM_ReadLocalVersion), shared ACL buffer guard,
#      27-byte LE ACL fragmentation/reassembly, live per-mod revocation, and hmgapi.client.Ble;
#   3. BleGate + BleHooks owner switch gate (settings/allow/ble, off by default): nothing
#      hooks or touches com.android.bluetooth when the switch is off.
set -e
cd "$(dirname "$0")/../.."
T=$(mktemp -d)
trap 'rm -rf "$T"' EXIT

cc -DBLE_HOST_TEST -O2 -Wall -o "$T/ble-filter-test" core/runtime/test/ble_filter_test.c
"$T/ble-filter-test"

# Minimal Android stand-ins so Ble.java, BleHooks.java, and BleSwitchTest compile in --fast runs (no Android SDK)
mkdir -p "$T/src/android/net" "$T/src/android/content/pm" "$T/src/android/os" "$T/src/android/bluetooth" \
         "$T/src/hmgapi/hook" "$T/classes" "$T/settings"
cat > "$T/src/android/net/LocalSocketAddress.java" <<'J'
package android.net;
public class LocalSocketAddress {
    public enum Namespace { ABSTRACT, RESERVED, FILESYSTEM }
    public LocalSocketAddress(String name, Namespace ns) {}
}
J
cat > "$T/src/android/net/Credentials.java" <<'J'
package android.net;
public class Credentials {
    public int getUid() { return 0; }
    public int getPid() { return 0; }
}
J
cat > "$T/src/android/net/LocalSocket.java" <<'J'
package android.net;
import java.io.*;
public class LocalSocket implements Closeable {
    public static volatile int connectCalls = 0;
    public void connect(LocalSocketAddress a) throws IOException {
        connectCalls++;
        throw new IOException("stub");
    }
    public Credentials getPeerCredentials() throws IOException { return new Credentials(); }
    public FileDescriptor getFileDescriptor() { return null; }
    public void setSoTimeout(int ms) throws IOException {}
    public InputStream getInputStream() throws IOException { return null; }
    public OutputStream getOutputStream() throws IOException { return null; }
    public void shutdownInput() throws IOException {}
    public void shutdownOutput() throws IOException {}
    public void close() throws IOException {}
}
J
cat > "$T/src/android/net/LocalServerSocket.java" <<'J'
package android.net;
import java.io.*;
public class LocalServerSocket implements Closeable {
    public static volatile int bindCalls = 0;
    private volatile boolean closed = false;
    public LocalServerSocket(String name) throws IOException { bindCalls++; }
    public FileDescriptor getFileDescriptor() { return null; }
    public synchronized LocalSocket accept() throws IOException {
        while (!closed) {
            try { wait(200); } catch (InterruptedException e) { break; }
        }
        throw new IOException("closed");
    }
    public synchronized void close() throws IOException {
        closed = true;
        notifyAll();
    }
}
J
cat > "$T/src/android/net/Uri.java" <<'J'
package android.net;
public class Uri {
    public static Uri parse(String s) { return new Uri(); }
}
J
cat > "$T/src/android/content/ComponentName.java" <<'J'
package android.content;
public class ComponentName {
    public ComponentName(String pkg, String cls) {}
}
J
cat > "$T/src/android/content/ContentValues.java" <<'J'
package android.content;
public class ContentValues {
    public void put(String k, String v) {}
}
J
cat > "$T/src/android/content/ContentResolver.java" <<'J'
package android.content;
import android.database.Cursor;
import android.net.Uri;
public class ContentResolver {
    public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    public int update(Uri u, ContentValues v, String w, String[] a) { return 0; }
}
J
cat > "$T/src/android/content/Intent.java" <<'J'
package android.content;
public class Intent {
    public String getAction() { return null; }
    public int getIntExtra(String name, int def) { return def; }
}
J
cat > "$T/src/android/content/IntentFilter.java" <<'J'
package android.content;
public class IntentFilter {
    public IntentFilter(String action) {}
    public void addAction(String action) {}
}
J
cat > "$T/src/android/content/BroadcastReceiver.java" <<'J'
package android.content;
public abstract class BroadcastReceiver {
    public abstract void onReceive(Context context, Intent intent);
}
J
cat > "$T/src/android/R.java" <<'J'
package android;
public final class R {
    public static final class drawable {
        public static final int sym_def_app_icon = 1;
    }
}
J
cat > "$T/src/android/content/pm/ApplicationInfo.java" <<'J'
package android.content.pm;
public class ApplicationInfo {
    public String packageName;
}
J
cat > "$T/src/android/content/pm/ActivityInfo.java" <<'J'
package android.content.pm;
public class ActivityInfo {
    public CharSequence loadLabel(PackageManager pm) { return ""; }
}
J
cat > "$T/src/android/content/pm/PackageManager.java" <<'J'
package android.content.pm;
import android.content.ComponentName;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
public class PackageManager {
    public static class NameNotFoundException extends Exception {}
    public String[] getPackagesForUid(int uid) { return null; }
    public ActivityInfo getActivityInfo(ComponentName c, int f) throws NameNotFoundException { return new ActivityInfo(); }
    public Resources getResourcesForApplication(String pkg) throws NameNotFoundException { return new Resources(); }
    public Drawable getActivityIcon(ComponentName c) throws NameNotFoundException { return null; }
}
J
cat > "$T/src/android/content/Context.java" <<'J'
package android.content;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import java.io.File;
public class Context {
    public volatile int registeredReceivers = 0;
    public volatile int unregisteredReceivers = 0;
    public Intent registerReceiver(BroadcastReceiver r, IntentFilter f) {
        registeredReceivers++;
        return null;
    }
    public void unregisterReceiver(BroadcastReceiver r) {
        unregisteredReceivers++;
    }
    public PackageManager getPackageManager() { return null; }
    public ContentResolver getContentResolver() { return new ContentResolver(); }
    public Resources getResources() { return new Resources(); }
    public File getFilesDir() { return new File("."); }
}
J
mkdir -p "$T/src/android/content/res" "$T/src/android/database" "$T/src/android/graphics/drawable" "$T/src/org/json"
cat > "$T/src/android/content/res/Configuration.java" <<'J'
package android.content.res;
public class Configuration {
    public static final int UI_MODE_NIGHT_MASK = 0x30;
    public static final int UI_MODE_NIGHT_YES = 0x20;
    public int uiMode = 0;
}
J
cat > "$T/src/android/content/res/Resources.java" <<'J'
package android.content.res;
import android.graphics.drawable.Drawable;
public class Resources {
    public static class NotFoundException extends RuntimeException {}
    public static Resources getSystem() { return new Resources(); }
    public Configuration getConfiguration() { return new Configuration(); }
    public int getIdentifier(String n, String t, String p) { return 0; }
    public Drawable getDrawable(int id) { return null; }
}
J
cat > "$T/src/android/database/Cursor.java" <<'J'
package android.database;
public interface Cursor {
    int getColumnIndex(String n);
    boolean moveToNext();
    String getString(int i);
    void close();
}
J
cat > "$T/src/android/graphics/Bitmap.java" <<'J'
package android.graphics;
public class Bitmap {}
J
cat > "$T/src/android/graphics/BitmapFactory.java" <<'J'
package android.graphics;
public class BitmapFactory {
    public static Bitmap decodeByteArray(byte[] d, int o, int l) { return null; }
}
J
cat > "$T/src/android/graphics/drawable/Drawable.java" <<'J'
package android.graphics.drawable;
import android.content.res.Resources;
public class Drawable {
    public static abstract class ConstantState {
        public abstract Drawable newDrawable(Resources r);
    }
    public ConstantState getConstantState() { return null; }
}
J
cat > "$T/src/android/graphics/drawable/BitmapDrawable.java" <<'J'
package android.graphics.drawable;
import android.content.res.Resources;
import android.graphics.Bitmap;
public class BitmapDrawable extends Drawable {
    public BitmapDrawable(Resources r, Bitmap b) {}
}
J
cat > "$T/src/org/json/JSONException.java" <<'J'
package org.json;
public class JSONException extends RuntimeException {}
J
cat > "$T/src/org/json/JSONArray.java" <<'J'
package org.json;
public class JSONArray {
    public JSONArray() {}
    public JSONArray(String s) {}
    public int length() { return 0; }
    public String optString(int i) { return ""; }
    public JSONObject getJSONObject(int i) { return new JSONObject(); }
    public JSONArray put(Object v) { return this; }
    public JSONArray put(int i, Object v) { return this; }
}
J
cat > "$T/src/org/json/JSONObject.java" <<'J'
package org.json;
import java.util.*;
public class JSONObject {
    private final Map<String, Object> m = new LinkedHashMap<String, Object>();
    public JSONObject() {}
    public JSONObject(String s) {}
    public static Object wrap(Object o) { return o; }
    public JSONObject put(String k, Object v) { m.put(k, v); return this; }
    public Object opt(String k) { return m.get(k); }
    public int optInt(String k, int d) { return d; }
    public String optString(String k) { return ""; }
    public JSONArray getJSONArray(String k) { return new JSONArray(); }
    public JSONArray optJSONArray(String k) { return null; }
    public int length() { return m.size(); }
    public Iterator<String> keys() { return m.keySet().iterator(); }
    public String toString() { return "{}"; }
}
J
cat > "$T/src/android/os/ParcelFileDescriptor.java" <<'J'
package android.os;
import java.io.*;
public class ParcelFileDescriptor implements Closeable {
    public static ParcelFileDescriptor[] createPipe() throws IOException {
        return new ParcelFileDescriptor[] { new ParcelFileDescriptor(), new ParcelFileDescriptor() };
    }
    public int getFd() { return -1; }
    public void close() throws IOException {}
    public static class AutoCloseOutputStream extends ByteArrayOutputStream {
        public AutoCloseOutputStream(ParcelFileDescriptor pfd) {}
    }
    public static class AutoCloseInputStream extends ByteArrayInputStream {
        public AutoCloseInputStream(ParcelFileDescriptor pfd) { super(new byte[0]); }
    }
}
J
cat > "$T/src/android/bluetooth/BluetoothAdapter.java" <<'J'
package android.bluetooth;
public class BluetoothAdapter {
    public static BluetoothAdapter getDefaultAdapter() { return null; }
    public int getState() { return 12; }
}
J
cat > "$T/src/hmgapi/hook/Bridge.java" <<'J'
package hmgapi.hook;
import java.io.*;
public final class Bridge {
    static volatile boolean modsOff = false;
    public static volatile int bleInitCalls = 0;
    public static volatile int bleStateCalls = 0;
    public static volatile int bleStatCalls = 0;
    public static volatile int bleShutdownCalls = 0;
    static void log(int priority, String message) {}
    static String trace(Throwable t) {
        StringWriter w = new StringWriter();
        t.printStackTrace(new PrintWriter(w));
        return w.toString();
    }
    static int bleInitNative(int txFd, int rxFd) { bleInitCalls++; return -1; }
    static int bleStateNative(int listening, int handleOp) { bleStateCalls++; return 0; }
    static int bleStatNative(int which) { bleStatCalls++; return 0; }
    static void bleShutdownNative() { bleShutdownCalls++; }
}
J
cat > "$T/src/hmgapi/hook/HookPeers.java" <<'J'
package hmgapi.hook;
import android.content.Context;
import org.json.JSONObject;
import java.io.*;
import java.lang.reflect.*;
import java.util.*;
final class Mods {
    static final String APP_PACKAGE = "hmgapi.app", APP_CLASS = "hmgapi.app.MainActivity";
    static final File MODS = new File("."), SETTINGS = new File(".");
    static final List<Loaded> withHooks = new ArrayList<Loaded>();
    static volatile boolean testBleAllowed = false;
    static volatile int appLoadedCalls = 0;
    static final class LauncherEntry {
        final String mod = "", packageName = "", className = "", title = null;
        final int icon = 0, iconDisabled = 0, titleId = 0;
        byte[] iconDay, iconNight, iconDisabledDay, iconDisabledNight;
    }
    static final class StarAction {
        final String packageName = "", title = "", modName = "";
    }
    static final class Loaded {
        ModContext context;
        ModEntry entry;
    }
    static void load() {}
    static boolean bleAllowed() { return testBleAllowed; }
    static void appLoaded(LoadedApp app) { appLoadedCalls++; }
    static void lateLoad(String id, LoadedApp app, Map<String, Object> state, Set<String> seen) {}
    static void syncLiveEnabled(Map<String, Object> state) {}
    static List<LauncherEntry> launcherEntries() { return Collections.emptyList(); }
    static Set<String> disabledLauncherClasses() { return Collections.emptySet(); }
    static boolean modEnabled(String id) { return true; }
    static boolean modInstalled(String id) { return true; }
    static String statusJson(String u) { return "{}"; }
    static String read(File f) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        InputStream in = new FileInputStream(f);
        try {
            byte[] b = new byte[4096];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            return out.toString("UTF-8");
        } finally {
            in.close();
        }
    }
}
final class ModContext {
    String id;
    boolean enabled;
    JSONObject settings = new JSONObject();
    void error(String w, Throwable t) {}
}
interface ModEntry {
    void onEnabled(ModContext c, boolean on) throws Throwable;
    void onSettingsChanged(ModContext c) throws Throwable;
}
final class Driving {
    static volatile int appLoadedCalls = 0;
    static void systemServer(ClassLoader cl) {}
    static void appLoaded(LoadedApp app) { appLoadedCalls++; }
}
final class Input {
    static void zygote() {}
    static void systemServer(ClassLoader cl) {}
}
final class ProjectionAp { static void zygote() {} }
final class BtStandby { static void zygote() {} }
final class BtcmFastConnect { static void init(LoadedApp app) {} }
final class CarEvents { static void systemServer(ClassLoader cl) {} }
final class NativePatch { static void zygoteInit() {} }
final class SelfTest { static void selfTest() {} }
final class LauncherReload {
    static void start(Context ctx) {}
    static void onStateSynced(Map<String, Object> mods) {}
    static boolean request() { return false; }
}
final class Panel {
    static final String PACKAGE = "com.hkmc.system.app.panel";
    static final int TITLE_ID = 0x7f7f0001;
    static void panel(LoadedApp app) {}
    static void editor(ClassLoader cl) {}
    static void settings(ClassLoader cl) {}
    static int pages() { return 0; }
    static String slotTitle(int n) { return ""; }
}
final class StarKey {
    static void settingsScreens(ClassLoader cl) {}
    static void start(Context ctx) {}
    static Mods.StarAction forResource(int id) { return null; }
    static android.graphics.drawable.Drawable icon(Mods.StarAction a) { return null; }
    static CharSequence text(Mods.StarAction a, int id) { return ""; }
}
final class ProjectionHooks {
    static void gpm(LoadedApp app) {}
    static void dipo(LoadedApp app) {}
}
final class Updates {
    static final String OTA = "com.example.ota";
    static final String NOT_BLOCKED = "no";
    static void systemServer(ClassLoader cl) {}
    static void otaProcess(LoadedApp app) {}
    static void apply(Context ctx) {}
    static String state() { return NOT_BLOCKED; }
}
final class Points {
    static hmgapi.engine.CarMap map;
    static void init() {}
    static boolean ready() { return false; }
    static boolean need(String w, String p) { return false; }
    static boolean needAll(String w, String... p) { return false; }
    static Constructor<?> ctor(ClassLoader cl, String p) { return null; }
    static Field field(ClassLoader cl, String p) { return null; }
    static Object get(ClassLoader cl, String p, Object o) { return null; }
    static Object call(ClassLoader cl, String p, Object o, Object... a) { return null; }
    static void hook(ClassLoader cl, String p, MethodHook h) {}
}
final class Hooks {
    static Class<?> findClass(String n, ClassLoader cl) { return Object.class; }
    static Object getObjectField(Object o, String f) { return null; }
    static Object callMethod(Object o, String m, Object... a) { return null; }
    static void findAndHookMethod(Class<?> c, String m, Object... a) {}
    static void findAndHookMethod(String c, ClassLoader cl, String m, Object... a) {}
    static void hookAllMethods(Class<?> c, String m, MethodHook h) {}
}
abstract class MethodHook {
    static final int PRIORITY_CORE_AFTER = 100;
    int priority;
    static final class Param {
        Object thisObject;
        Object[] args;
        Object getResult() { return null; }
        void setResult(Object r) {}
    }
    protected void beforeHookedMethod(Param p) throws Throwable {}
    protected void afterHookedMethod(Param p) throws Throwable {}
}
J

sh tools/engine-classes.sh "$T/classes" 2>/dev/null
javac --release 8 -Xlint:-options -nowarn -cp "$T/classes" -d "$T/classes" \
    $(find "$T/src" -name '*.java') \
    $(find core/runtime/stubs/libcore -name '*.java') \
    core/runtime/java/hmgapi/ble/*.java \
    core/client/java/hmgapi/client/Ble.java \
    core/runtime/java/hmgapi/hook/BleGate.java \
    core/runtime/java/hmgapi/hook/LoadedApp.java \
    core/runtime/java/hmgapi/hook/BleHooks.java \
    core/runtime/java/hmgapi/hook/SavedMenuSync.java \
    core/runtime/java/hmgapi/hook/Live.java \
    core/runtime/java/hmgapi/hook/HmgApi.java \
    core/runtime/test/hmgapi/ble/BleTest.java \
    core/runtime/test/hmgapi/hook/BleSwitchTest.java
# the native filter's LE handle slots (core/loader/ble.c), for BleTest's check that links stay below them
SLOTS=$(sed -n 's/^#define MAX_TRACKED_LE_HANDLES *\([0-9][0-9]*\).*/\1/p' core/loader/ble.c)
java -Dble.native_slots="$SLOTS" -cp "$T/classes" hmgapi.ble.BleTest
java -cp "$T/classes" hmgapi.hook.BleSwitchTest "$T/settings"
