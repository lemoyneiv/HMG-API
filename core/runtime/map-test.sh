#!/bin/sh
# Off-car test of the hook map gate (hmgapi.engine.CarMap, through `engine map`
# and `engine plan`): which map a car gets, when its hooks run, and which points a
# partial map lacks. Mods apply on any car; without a good map, without their hooks.
set -e
cd "$(dirname "$0")/../.."
CP=$(mktemp -d); T=$(mktemp -d); trap 'rm -rf "$T" "$CP"' EXIT
sh tools/engine-classes.sh "$CP" 2>/dev/null
javac --release 8 -cp "$CP" -d "$CP" core/runtime/test/hmgapi/engine/MapProbeTest.java
java -cp "$CP" hmgapi.engine.MapProbeTest "$T/probe"
javac --release 8 -cp "$CP" -d "$CP" core/runtime/test/hmgapi/engine/MapCheckTest.java
java -cp "$CP" hmgapi.engine.MapCheckTest
javac --release 8 -cp "$CP" -d "$CP" core/runtime/test/hmgapi/engine/MapProbeMethodTest.java
java -cp "$CP" hmgapi.engine.MapProbeMethodTest "$T/probe-method" "$(python3 -I -c 'import sys; sys.path.insert(0, "tools"); import dexsig; print(dexsig.SAMPLE_SIG)')"
# a field's accesses: tools/map-car.py and MapProbe agree on a real dex (the engine's own classes,
# and a bridge method: the same name and parameters as another, another return type)
D8=$(. tools/env.sh; echo "$D8"); AJ=$(. tools/env.sh; echo "$ANDROID_JAR")
JC=$(. tools/env.sh; echo "$JAVAC")   # JDK 17 where there is one: d8 can't read javac 21+ output
if [ -x "$D8" ] && [ -f "$AJ" ]; then
    javac --release 8 -cp "$CP" -d "$CP" core/runtime/test/hmgapi/engine/AccessDump.java
    mkdir "$T/dexin" "$T/dex"
    "$JC" --release 8 -d "$T/dexin" core/runtime/test/dex/Bridge.java
    cp -r "$CP/hmgapi" "$T/dexin/"
    "$D8" --min-api 19 --lib "$AJ" --output "$T/dex" $(find "$T/dexin" -name '*.class') 2>/dev/null
    java -cp "$CP" hmgapi.engine.AccessDump "$T/dex/classes.dex" > "$T/acc-java.txt"
    python3 -I - "$T/dex/classes.dex" "$T/acc-java.txt" > "$T/acc-py.txt" <<'PY'
import sys
sys.path.insert(0, 'tools')
import dexsig
code = dexsig.code(sys.argv[1])
for line in open(sys.argv[2]):
    cls, field = line.split()[0].rsplit('.', 1)
    acc = set()   # as MapCar.access (tools/map-car.py)
    for (c, _, _, _), (sig, fl) in code.items():
        if c == cls and (cls, field) in fl:
            acc.add('%s@%d' % (sig, fl.index((cls, field))))
    print(' '.join(['%s.%s' % (cls, field)] + sorted(acc)))
PY
    n=$(grep -c . "$T/acc-java.txt")
    if ! grep -q '^t\.Bridge\.yes .' "$T/acc-java.txt"; then
        echo "FAIL  field accesses: MapProbe finds no access of the bridge sample's Bridge.yes"; exit 1
    elif diff "$T/acc-java.txt" "$T/acc-py.txt" > "$T/acc.diff"; then
        echo "ok    field accesses: map-car.py and MapProbe agree on all $n fields (bridge methods included)"
    else
        echo "FAIL  field accesses differ between MapProbe (<) and map-car.py (>)"; cat "$T/acc.diff"; exit 1
    fi
else
    echo "skip  field accesses: no d8 or android.jar (tools/env.sh)"
fi
# name sets: the unit's hash is tools/nameset.py's, and the mapper takes names only from the same name set
python3 tools/nameset.py --sample "$T/ns" > "$T/ns-py.txt"
mkdir -p "$T/ns-tree/app" && cp "$T/ns/sample.odex" "$T/ns-tree/app/Sample.odex"
NS=$(python3 -I -c 'import sys; sys.path.insert(0, "tools"); import nameset; print(nameset.nameset(sys.argv[1], ["/system/app/Sample.odex"]))' "$T/ns-tree")
javac --release 8 -cp "$CP" -d "$CP" core/runtime/test/hmgapi/engine/NameSetTest.java
java -cp "$CP" hmgapi.engine.NameSetTest "$T/ns" "$T/ns-work" "$NS" > "$T/ns-java.txt" || { cat "$T/ns-java.txt"; exit 1; }
grep -v '^ok    \|^FAIL  ' "$T/ns-java.txt" | diff "$T/ns-py.txt" - >/dev/null && echo "ok    name hashes: Java (NameSet) and tools/nameset.py agree (dex, odex, jar, absent)" \
    || { echo "FAIL  name hashes differ between NameSet.java and tools/nameset.py"; diff "$T/ns-py.txt" "$T/ns-java.txt"; exit 1; }
grep '^ok    \|^FAIL  ' "$T/ns-java.txt"
javac --release 8 -cp "$CP" -d "$CP" core/runtime/test/hmgapi/engine/ReportMapTest.java
java -cp "$CP" hmgapi.engine.ReportMapTest
javac --release 8 -cp "$CP" -d "$CP" core/runtime/test/hmgapi/engine/MemoryTest.java
mkdir "$T/memory"; HMGAPI_ROOT="$T/memory" java -cp "$CP" hmgapi.engine.MemoryTest
R=$T/root
fail=0
check() { if [ "$2" = "$3" ]; then echo "ok    $1"; else echo "FAIL  $1: wanted [$2], got [$3]"; fail=1; fi; }
has() { case "$3" in *"$2"*) echo "ok    $1" ;; *) echo "FAIL  $1: wanted [$2] in [$3]"; fail=1 ;; esac; }
eng() { set +e; out=$(HMGAPI_ROOT=$R HMGAPI_HOST=1 java -cp "$CP" hmgapi.engine.Engine "$@" 2>&1); rc=$?; set -e; }
M=$R/data/hmgapi/maps/kia/test/usa/260507
mkdir -p $M $R/system/app $R/data/hmgapi/state $R/data/hmgapi/mods $R/data/hmgapi/settings
printf 'ro.build.product=TEST.USA.0000.V015.012.260507\nro.board.platform=tcc803x\n' > $R/props.txt
echo stock-app > $R/system/app/Test.odex
S=$(md5sum < $R/system/app/Test.odex | cut -c1-32)
mkdir -p $R/system/framework; echo stock-fw > $R/system/framework/framework.odex
F=$(md5sum < $R/system/framework/framework.odex | cut -c1-32)
car() {   # car <status> [extra car.json fields]
    printf '{"make": "kia", "model": "test", "name": "Test", "region": "usa", "firmware": "260507", "products": ["TEST.USA."], "status": "%s", "files": {"/system/app/Test.odex": "%s", "/system/framework/framework.odex": "%s"}, "apps": ["test", "framework"], "app_files": {"test": {"package": "x", "files": ["/system/app/Test.odex"]}, "framework": {"package": null, "files": ["/system/framework/framework.odex"]}}%s}\n' "$1" "$S" "$F" "$2" > $M/car.json
}
printf '{"test.a": {"class": "x.A"}, "test.a.go": {"method": "b", "params": [], "ret": "void", "static": false}}\n' > $M/test.json
printf '{"framework.x": {"class": "android.X"}}\n' > $M/framework.json
printf 'test.a\ntest.a.go\nframework.x\n' > $R/data/hmgapi/maps/points.txt

eng map; has "no map for another car" "no hook map for this car" "$out"
car verified
eng map; has "map found by product prefix and firmware" "hook map: verified for Test (usa 260507), hooks on" "$out"
printf 'ro.build.product=TEST.USA.0000.V015.012.260206\n' > $R/props.txt
eng map; has "other firmware: no map" "no hook map for this car" "$out"
printf 'ro.build.product=TEST.USA.0000.V015.012.260507\nro.board.platform=tcc803x\n' > $R/props.txt

printf 'test.a\ntest.a.go\nframework.x\ntest.a.new_point\n' > $R/data/hmgapi/maps/points.txt
eng map; has "a point newer than the map: hooks still on" "hooks on, 1 point(s) not mapped" "$out"
printf 'test.a\ntest.a.go\nframework.x\n' > $R/data/hmgapi/maps/points.txt
car verified ', "missing": {"test.a.later": "0 methods match in x.A"}'
eng map; has "a point the mapper didn't find: hooks still on" "hooks on, 1 point(s) not mapped" "$out"
car verified

echo changed >> $R/system/app/Test.odex
eng map; has "different app build: only its points go" "hooks on, 2 point(s) not mapped" "$out"
mkdir -p $R/data/hmgapi/mods/hooker
printf '{"id": "hooker", "name": "H", "version": "1.0.0", "hmgapi": ">=1.0.0", "hooks": {"jar": "h.jar", "entry": "h.H", "points": {"test.a.go": "observe"}}}\n' > $R/data/hmgapi/mods/hooker/mod.json
printf '{"enabled": {"hooker": true}}\n' > $R/data/hmgapi/settings/hmgapi.json
eng plan; has "a mod hooking an app that changed isn't loaded, and says why" "hook point test.a.go isn't mapped on this car (/system/app/Test.odex is" "$out"
rm -r $R/data/hmgapi/mods/hooker $R/data/hmgapi/settings/hmgapi.json
mkdir -p $R/data/hmgapi/stock/system/app; echo stock-app > $R/data/hmgapi/stock/system/app/Test.odex
eng map; has "a mod's change to the app: checked against HMG-API's stock backup" "hooks on" "$out"
rm -r $R/data/hmgapi/stock; echo stock-app > $R/system/app/Test.odex
echo changed >> $R/system/framework/framework.odex
eng map; has "different framework build: hooks off" "hook map: mismatch" "$out"
echo stock-fw > $R/system/framework/framework.odex

car mapped
eng map; has "mapped, not checked, stock files match: on (the owner's call, 2026-11-30)" "hooks on (map not checked on a car yet (its stock files match this car))" "$out"
eng plan; check "mods apply then" 0 $rc
eng restore; check "restore still works" 0 $rc
printf '{"folder": "kia/test/usa/260507", "files": {"/system/app/Test.odex": "%s", "/system/framework/framework.odex": "%s"}, "ok": true}\n' "$S" "$F" > $R/data/hmgapi/state/map-check.json
eng map; has "mapped + checked on this car: on" "map checked on this car" "$out"
eng plan; check "engine applies mods then" 0 $rc
printf '{"folder": "kia/test/usa/260507", "files": {"/system/app/Test.odex": "%s", "/system/framework/framework.odex": "%s"}, "ok": false}\n' "$S" "$F" > $R/data/hmgapi/state/map-check.json
eng map; has "a failed check here: off, says why" "failed \`hmgapid engine verify-map\` on this car" "$out"
has "... hooks off" "hooks off" "$out"
eng plan; check "mods still apply then" 0 $rc
has "without their hooks" "hooks are off on this car" "$out"
eng restore
printf '{"testing_maps": true}\n' > $R/data/hmgapi/settings/hmgapi.json
eng map; has "failed check + testing mode: still off" "failed \`hmgapid engine verify-map\` on this car" "$out"
has "... hooks off" "hooks off" "$out"
rm $R/data/hmgapi/settings/hmgapi.json


# the Car Report carries what tools/mark-verified.py needs, so a map is marked verified from the report alone
printf '{"folder": "kia/test/usa/260507", "files": {"/system/app/Test.odex": "%s", "/system/framework/framework.odex": "%s"}, "ok": true, "points": 3, "failed": [], "date": "test", "product": "TEST.USA.0000.V015.012.260507"}\n' "$S" "$F" > $R/data/hmgapi/state/map-check.json
rm -rf $R/data/hmgapi/public/reports
eng report; check "report runs" 0 $rc
REP=$(ls $R/data/hmgapi/public/reports/*.json)
check "report: verify_map has the map's stock files and the product" "$S TEST.USA.0000.V015.012.260507" "$(python3 -I -c 'import json,sys; v=json.load(open(sys.argv[1]))["verify_map"]; print(v["files"]["/system/app/Test.odex"], v["product"])' "$REP")"
cp -r $R/data/hmgapi/maps $T/mv
set +e; mv_out=$(python3 -I tools/mark-verified.py "$REP" --by tester --maps $T/mv 2>&1); mv_rc=$?; set -e
check "mark-verified takes the Car Report" 0 $mv_rc
check "... and marks the map verified" verified "$(python3 -I -c 'import json,sys; print(json.load(open(sys.argv[1]))["status"])' $T/mv/kia/test/usa/260507/car.json)"
python3 -I -c 'import json,sys; d=json.load(open(sys.argv[1])); [d["verify_map"].pop(k) for k in ("files","product")]; d["map_car"]={"files":d["verify_map"].get("files") or {"/system/app/Test.odex": sys.argv[2], "/system/framework/framework.odex": sys.argv[3]}}; json.dump(d,open(sys.argv[1],"w"))' "$REP" "$S" "$F"
rm -r $T/mv; cp -r $R/data/hmgapi/maps $T/mv
set +e; mv_out=$(python3 -I tools/mark-verified.py "$REP" --by tester --maps $T/mv 2>&1); mv_rc=$?; set -e
check "... an older report (no files in verify_map): refused, map_car's files can't stand in for the check's" 1 $mv_rc
has "... and says to check again" "run the map check again" "$mv_out"
check "... the map stays unverified" no "$(python3 -I -c 'import json,sys; print("yes" if json.load(open(sys.argv[1])).get("status")=="verified" else "no")' $T/mv/kia/test/usa/260507/car.json)"
python3 -I -c 'import json,sys; d=json.load(open(sys.argv[1])); d["verify_map"]["files"]={"/system/app/Test.odex": sys.argv[2], "/system/framework/framework.odex": sys.argv[3]}; d["unit"]={"product":"TEST.USA.0000.V015.012.260507"}; json.dump(d,open(sys.argv[1],"w"))' "$REP" "$S" "$F"
rm -r $T/mv; cp -r $R/data/hmgapi/maps $T/mv
set +e; mv_out=$(python3 -I tools/mark-verified.py "$REP" --by tester --maps $T/mv 2>&1); mv_rc=$?; set -e
check "... files in verify_map, product only in unit: taken from the report" 0 $mv_rc
has "... and says so" "note: product from the report's unit" "$mv_out"

# install-check, the installer's last step: an owner with no adb and no NEMESIS can't open the
# app (its tile needs the hooks), so the install checks the map itself and leaves a Car Report
rm -f $R/data/hmgapi/state/map-check.json; rm -rf $R/data/hmgapi/public/reports
ieng() { set +e; out=$(HMGAPI_TEST_MAPCHECK=$1 HMGAPI_ROOT=$R HMGAPI_HOST=1 java -cp "$CP" hmgapi.engine.Engine install-check 2>&1); rc=$?; set -e; }
ieng pass
check "install-check: never fails the install" 0 $rc
has "... a mapped map not checked here: checked now" "checking it now" "$out"
has "... passes: hooks on from the next start" "map checked on this car" "$out"
check "... the check is kept" yes "$(grep -q '"ok": true' $R/data/hmgapi/state/map-check.json && echo yes)"
has "... and a Car Report, so the map can be marked verified" "so this car's map can be marked verified" "$out"
check "... saved" yes "$(ls $R/data/hmgapi/public/reports/*.json >/dev/null 2>&1 && echo yes)"
rm -rf $R/data/hmgapi/public/reports
ieng pass
check "... run again: not checked twice" "" "$(echo "$out" | grep 'checking it now' || true)"
rm -f $R/data/hmgapi/state/map-check.json
ieng fail:test.a.go
check "... a check that fails: still 0" 0 $rc
has "... hooks stay off, says so" "HMG-API's hooks stay off on this car for now" "$out"
rm -f $R/data/hmgapi/state/map-check.json; rm -rf $R/data/hmgapi/public/reports
car verified
ieng pass
check "... a verified map: no check" "" "$(echo "$out" | grep 'checking it now' || true)"
check "... and no report" no "$(ls $R/data/hmgapi/public/reports/*.json >/dev/null 2>&1 && echo yes || echo no)"
printf 'ro.build.product=OTHER.USA.0000.V015.012.260507\nro.board.platform=tcc803x\n' > $R/props.txt
ieng pass
has "... no map for this car: says so" "no hook map for this car" "$out"
has "... and leaves a Car Report" "HMG-API's hooks stay off on this car for now" "$out"
check "... saved" yes "$(ls $R/data/hmgapi/public/reports/*.json >/dev/null 2>&1 && echo yes)"
exit $fail
