#!/bin/sh
# Off-car test of hook plans (hmgapi.engine.HookPlan through `engine plan`): load
# order, declared modes, and conflicts when two mods replace the same hook point.
# (The runtime guard and ordering are in the on-car self-test.)
set -e
cd "$(dirname "$0")/../.."
CP=$(mktemp -d); T=$(mktemp -d); trap 'rm -rf "$T" "$CP"' EXIT
sh tools/engine-classes.sh "$CP" 2>/dev/null
R=$T/root
fail=0
check() { if [ "$2" = "$3" ]; then echo "ok    $1"; else echo "FAIL  $1: wanted [$2], got [$3]"; fail=1; fi; }
has() { case "$3" in *"$2"*) echo "ok    $1" ;; *) echo "FAIL  $1: wanted [$2] in [$3]"; fail=1 ;; esac; }
hasnt() { case "$3" in *"$2"*) echo "FAIL  $1: [$2] in [$3]"; fail=1 ;; *) echo "ok    $1" ;; esac; }
eng() { set +e; out=$(HMGAPI_ROOT=$R HMGAPI_HOST=1 HMGAPI_TEST_ANY_CAR=1 java -cp "$CP" hmgapi.engine.Engine "$@" 2>&1); rc=$?; set -e; }
mkdir -p $R/data/hmgapi/mods $R/data/hmgapi/settings
mod() {   # mod <id> <points json> [requires json]
    mkdir -p $R/data/hmgapi/mods/$1
    printf '{"id": "%s", "version": "1.0.0", "hooks": {"jar": "hooks.jar", "entry": "x.X", "points": %s}%s}\n' "$1" "$2" "${3:+, \"requires\": $3}" > $R/data/hmgapi/mods/$1/mod.json
    printf '{"changes": []}\n' > $R/data/hmgapi/mods/$1/patches.json
}
mod a '{"launcher.menu_list.load": "change"}'
mod b '{"launcher.menu_list.load": "observe"}'
eng plan; check "plan" 0 $rc
has "two mods on one point: listed" "hooks    launcher.menu_list.load: a (change), b (observe) share it" "$out"
hasnt "no conflict between change and observe" "won't load" "$out"

mod c '{"framework.context_impl.start_service": "replace"}'
mod d '{"framework.context_impl.start_service": "replace"}'
eng plan; has "two replace hooks on one point: the later one refused" "hooks    d won't load: conflict: d and c both replace framework.context_impl.start_service" "$out"
hasnt "the first keeps loading" "c won't load" "$out"
: > $R/data/hmgapi/mods/c/.disabled
eng plan; hasnt "the other one off: no conflict" "won't load" "$out"
rm $R/data/hmgapi/mods/c/.disabled

mod e '{"framework.context_impl.start_service": "observe"}' '["d"]'
eng plan; has "a mod needing a refused mod is refused too" "e won't load: requires d, which isn't loaded" "$out"
rm -r $R/data/hmgapi/mods/c $R/data/hmgapi/mods/d $R/data/hmgapi/mods/e

mod z '{"launcher.menu_list.load": "observe"}'
mod y '{"launcher.menu_list.load": "replace"}' '["z"]'
eng plan; has "required mods load first, then by id" "launcher.menu_list.load: a (change), b (observe), z (observe), y (replace)" "$out"
mod f '{"launcher.menu_list.load": "rewrite"}'
eng plan; has "unknown mode refused" "mode \"rewrite\" (observe, change or replace)" "$out"
rm -r $R/data/hmgapi/mods/*

# "conflicts" between mods that only hook (no patches.json: the patch engine never sees them)
hookonly() {   # hookonly <id> <extra mod.json>
    mkdir -p $R/data/hmgapi/mods/$1
    printf '{"id": "%s", "version": "1.0.0", "hooks": {"jar": "hooks.jar", "entry": "x.X", "points": {"launcher.menu_list.load": "observe"}}%s}\n' "$1" "$2" > $R/data/hmgapi/mods/$1/mod.json
}
hookonly full ', "requires": ["wire"], "conflicts": ["lite"]'
hookonly lite ', "conflicts": ["full"]'
hookonly wire ''
eng plan; check "plan with two mods that list each other" 0 $rc
has "the second in load order won't load, and why" "hooks    lite won't load: conflict: lite 1.0.0 and full 1.0.0 can't run together (each lists the other in \"conflicts\"); full loads, turn it off to use lite instead" "$out"
hasnt "the first loads" "full won't load" "$out"
has "only the first's hooks are planned" "launcher.menu_list.load: wire (observe), full (observe) share it" "$out"
: > $R/data/hmgapi/mods/wire/.disabled
eng plan; has "a mod whose requirement is off won't load" "hooks    full won't load: requires wire, which isn't installed and turned on" "$out"
hasnt "... and the other loads in its place" "lite won't load" "$out"
rm $R/data/hmgapi/mods/wire/.disabled
: > $R/data/hmgapi/mods/full/.disabled
eng plan; hasnt "the first turned off: the other loads" "won't load" "$out"
rm -r $R/data/hmgapi/mods/*

# the mod loader's own decisions (hook.Mods: boot and live loads), on a mods folder
javac --release 8 -Xlint:-options -nowarn -cp "$CP" -d "$CP" core/runtime/test/hmgapi/engine/HookPlanTest.java
mkdir -p $T/loader; java -cp "$CP" hmgapi.engine.HookPlanTest $T/loader || fail=1

# hook priority ordering (Bridge.insertHook) and saved-menu coordination (hook.SavedMenuSync)
mkdir -p $T/sms
javac --release 8 -Xlint:-options -nowarn -cp "$CP" -d "$T/sms" \
    core/runtime/java/hmgapi/hook/MethodHook.java \
    core/runtime/java/hmgapi/hook/Bridge.java \
    core/runtime/java/hmgapi/hook/SavedMenuSync.java \
    core/runtime/test/hmgapi/hook/SavedMenuSyncTest.java
java -cp "$CP:$T/sms" hmgapi.hook.SavedMenuSyncTest "$T/sms" || fail=1

# background Launcher recreation state diff, foreground deferral, and coalescing
javac --release 8 -Xlint:-options -nowarn -cp "$CP" -d "$CP" \
    core/runtime/java/hmgapi/hook/LauncherReloadState.java \
    core/runtime/test/hmgapi/hook/LauncherReloadTest.java
java -cp "$CP" hmgapi.hook.LauncherReloadTest || fail=1

# volatile Bluetooth standby/bounce non-root enable() suppression (hook.BtStandby)
mkdir -p "$T/bt/android/bluetooth" "$T/bt/android/os" "$T/bt/hmgapi/hook" "$T/bt-cls"
printf 'package android.bluetooth;\npublic class BluetoothAdapter { public boolean enable() { return true; } }\n' > "$T/bt/android/bluetooth/BluetoothAdapter.java"
printf 'package android.os;\npublic class Process { public static int myUid() { return 1002; } }\n' > "$T/bt/android/os/Process.java"
printf 'package hmgapi.hook;\npublic class Hooks { public static void findAndHookMethod(Class<?> c, String n, Object... p) {} }\n' > "$T/bt/hmgapi/hook/Hooks.java"
printf 'package hmgapi.hook;\npublic class HmgApi { static void i(String m) {} static void e(String m, Throwable t) {} }\n' > "$T/bt/hmgapi/hook/HmgApi.java"
javac --release 8 -Xlint:-options -nowarn -cp "$CP:$T/sms" -d "$T/bt-cls" \
    "$T/bt/android/bluetooth/BluetoothAdapter.java" \
    "$T/bt/android/os/Process.java" \
    "$T/bt/hmgapi/hook/Hooks.java" \
    "$T/bt/hmgapi/hook/HmgApi.java" \
    core/runtime/java/hmgapi/hook/BtStandby.java \
    core/runtime/test/hmgapi/hook/BtStandbyTest.java
java -cp "$CP:$T/sms:$T/bt-cls" hmgapi.hook.BtStandbyTest || fail=1

if [ -n "$ANDROID_HOME" ] && [ -f "$ANDROID_HOME/platforms/android-19/android.jar" ]; then
    AJ="$ANDROID_HOME/platforms/android-19/android.jar"
elif [ -f /opt/android-sdk/platforms/android-19/android.jar ]; then
    AJ=/opt/android-sdk/platforms/android-19/android.jar
else
    AJ=""
fi
if [ -n "$AJ" ]; then
    mkdir -p "$T/btcm-cls"
    printf 'package hmgapi.hook;\npublic class LoadedApp { public android.content.Context context; public ClassLoader classLoader; }\n' > "$T/bt/hmgapi/hook/LoadedApp.java"
    javac --release 8 -Xlint:-options -nowarn -cp "$AJ:$CP:$T/sms" -d "$T/btcm-cls" \
        "$T/bt/hmgapi/hook/Hooks.java" \
        "$T/bt/hmgapi/hook/HmgApi.java" \
        "$T/bt/hmgapi/hook/LoadedApp.java" \
        core/runtime/java/hmgapi/hook/BtStandby.java \
        core/runtime/java/hmgapi/hook/BtcmFastConnect.java \
        core/runtime/test/hmgapi/hook/BtcmFastConnectTest.java
    java -cp "$AJ:$CP:$T/sms:$T/btcm-cls" hmgapi.hook.BtcmFastConnectTest || fail=1

    mkdir -p "$T/proj-cls" "$T/proj-stubs/hmgapi/hook" "$T/proj-stubs/android/location"
    cat > "$T/proj-stubs/android/location/Location.java" <<'J'
package android.location;
public class Location {
    private boolean hasSpd, hasBrg;
    private float spd, brg;
    public Location(String p) {}
    public Location(Location o) { if (o != null) { hasSpd = o.hasSpd; spd = o.spd; hasBrg = o.hasBrg; brg = o.brg; } }
    public boolean hasSpeed() { return hasSpd; }
    public float getSpeed() { return spd; }
    public void setSpeed(float s) { spd = s; hasSpd = true; }
    public boolean hasBearing() { return hasBrg; }
    public float getBearing() { return brg; }
    public void setBearing(float b) { brg = b; hasBrg = true; }
}
J
    printf 'package hmgapi.hook;\npublic class Points { public static void hook(ClassLoader cl, String id, MethodHook h) {} public static Object get(ClassLoader cl, String id, Object o) { return Integer.valueOf(3); } public static Class<?> cls(ClassLoader cl, String id) { return Object.class; } }\n' > "$T/proj-stubs/hmgapi/hook/Points.java"
    printf 'package hmgapi.hook;\npublic class Mods { static String read(java.io.File f) { return "{}"; } }\n' > "$T/proj-stubs/hmgapi/hook/Mods.java"
    printf 'package hmgapi.hook;\npublic class Live { static final java.io.File STATE = new java.io.File("/nonexistent"); }\n' > "$T/proj-stubs/hmgapi/hook/Live.java"
    javac --release 8 -Xlint:-options -nowarn -cp "$AJ:$CP:$T/sms:$T/btcm-cls" -d "$T/proj-cls" \
        "$T/bt/hmgapi/hook/HmgApi.java" \
        "$T/proj-stubs/android/location/Location.java" \
        "$T/proj-stubs/hmgapi/hook/Points.java" \
        "$T/proj-stubs/hmgapi/hook/Mods.java" \
        "$T/proj-stubs/hmgapi/hook/Live.java" \
        core/runtime/java/hmgapi/hook/ProjectionHooks.java \
        core/runtime/test/hmgapi/hook/ProjectionHooksLocationTest.java
    java -cp "$T/proj-cls:$AJ:$CP:$T/sms:$T/btcm-cls" hmgapi.hook.ProjectionHooksLocationTest || fail=1
fi
exit $fail
