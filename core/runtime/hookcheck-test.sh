#!/bin/sh
# Off-car test of the install-time hook check (hmgapi.engine.HookCheck, through `engine install`):
# what a mod's hooks meet on this car, said before it's installed, and the loader's "idle"
# state for a point whose app this car doesn't install.
set -e
cd "$(dirname "$0")/../.."
CP=$(mktemp -d); T=$(mktemp -d); trap 'rm -rf "$T" "$CP"' EXIT
sh tools/engine-classes.sh "$CP" 2>/dev/null
R=$T/root
fail=0
check() { if [ "$2" = "$3" ]; then echo "ok    $1"; else echo "FAIL  $1: wanted [$2], got [$3]"; fail=1; fi; }
has() { case "$3" in *"$2"*) echo "ok    $1" ;; *) echo "FAIL  $1: wanted [$2] in [$3]"; fail=1 ;; esac; }
hasnt() { case "$3" in *"$2"*) echo "FAIL  $1: [$2] in [$3]"; fail=1 ;; *) echo "ok    $1" ;; esac; }
eng() { set +e; out=$(HMGAPI_ROOT=$R HMGAPI_HOST=1 java -cp "$CP" hmgapi.engine.Engine "$@" 2>&1); rc=$?; set -e; }
sig() { java -cp "$CP" hmgapi.engine.Signing "$@"; }

# a car with three apps: test and framework installed, climate left out (pkg.cfg)
M=$R/data/hmgapi/maps/kia/test/usa/260507
mkdir -p $M $R/system/app $R/system/framework $R/system/lib $R/system/etc/permissions $R/data/hmgapi/state $R/data/hmgapi/mods \
    $R/data/hmgapi/settings $R/data/hmgapi/maps/catalogue
printf 'ro.build.product=TEST.USA.0000.V015.012.260507\nro.board.platform=tcc803x\n' > $R/props.txt
echo stock-app > $R/system/app/Test.odex
echo stock-fw > $R/system/framework/framework.odex
S=$(md5sum < $R/system/app/Test.odex | cut -c1-32); F=$(md5sum < $R/system/framework/framework.odex | cut -c1-32)
printf '{"make": "kia", "model": "test", "name": "Test", "region": "usa", "firmware": "260507", "products": ["TEST.USA."], "status": "verified", "files": {"/system/app/Test.odex": "%s", "/system/app/Climate.odex": "0123456789abcdef0123456789abcdef", "/system/framework/framework.odex": "%s"}, "apps": ["test", "climate", "framework"], "app_files": {"test": {"package": "x", "files": ["/system/app/Test.odex"]}, "climate": {"package": "c", "files": ["/system/app/Climate.odex"]}, "framework": {"package": null, "files": ["/system/framework/framework.odex"]}}}\n' "$S" "$F" > $M/car.json
printf '{"test.a": {"class": "x.A"}, "test.a.go": {"method": "b", "params": [], "ret": "void", "static": false}, "test.a.set": {"method": "s", "params": [], "ret": "void", "static": false}}\n' > $M/test.json
printf '{"climate.C": {"class": "c.C"}, "climate.C.on": {"method": "on", "params": [], "ret": "void", "static": false}}\n' > $M/climate.json
printf '{"framework.x": {"class": "android.X"}, "framework.PgsService": {"class": "android.P"}}\n' > $M/framework.json
printf 'test.a\ntest.a.go\ntest.a.set\ntest.a.later\nclimate.C\nclimate.C.on\nframework.x\nframework.PgsService\n' > $R/data/hmgapi/maps/points.txt
printf 'test.a.set observe\n' > $R/data/hmgapi/maps/point-allow.txt
printf '{"app": "test", "points": [{"id": "test.a.go", "needs": ["com.hkmc.hardware.ev"]}, {"id": "test.a.later", "needs": ["com.hkmc.hardware.ev"]}]}\n' > $R/data/hmgapi/maps/catalogue/test.json
printf '{"overrides": {"allow_unsigned": true}}\n' > $R/data/hmgapi/settings/hmgapi.json
# an app this build's stock image doesn't have at all (map-car.py lists its points as "no stock <file> in the tree")
python3 - $M/car.json <<'PY'
import json, sys
c = json.load(open(sys.argv[1]))
c['apps'].append('ev')
c['app_files']['ev'] = {'package': 'e', 'files': ['/system/app/Ev.odex']}
c['missing'] = {'ev.E': 'no stock /system/app/Ev.odex in the tree', 'ev.E.on': 'no stock /system/app/Ev.odex in the tree'}
json.dump(c, open(sys.argv[1], 'w'))
PY
printf '{}\n' > $M/ev.json   # all its points missing: an empty map, as expand writes it
printf 'ev.E\nev.E.on\n' >> $R/data/hmgapi/maps/points.txt

mk() {   # mk <id> <hooks json> [more mod.json fields]
    rm -rf $T/m; mkdir -p $T/m
    printf '{"id": "%s", "version": "1.0.0", "hmgapi": ">=1.0.0", "hooks": %s%s}\n' "$1" "$2" "$3" > $T/m/mod.json
}
inst() { rm -rf $R/data/hmgapi/mods/$1; eng install $T/m --force; }

mk m1 '{"jar": "h.jar", "entry": "h.H", "points": {"test.a": "observe"}}'
inst m1
check "a point on this car's map: installs" 0 $rc
hasnt "... and says nothing about hooks" "hook point" "$out"

mk m2 '{"jar": "h.jar", "entry": "h.H", "points": {"test.a.later": "observe", "framework.x": "observe"}}'
inst m2
check "a point newer than this car's map: still installs (notes only)" 0 $rc
has "... warns it won't load here, with the map's why" "WARNING: m2 won't load here: hook point test.a.later isn't mapped on this car (newer than this car's map)" "$out"
has "... and how it could be added" "engine map-car --local" "$out"

mk m3 '{"jar": "h.jar", "entry": "h.H", "points": {"climate.C.on": "change", "test.a": "observe"}}'
inst m3
check "a point on an app this car doesn't install: installs" 0 $rc
has "... says the hook never runs here" "note     m3: hook point climate.C.on never runs here: its app is not installed on this car" "$out"
hasnt "... and isn't a reason not to load" "won't load" "$out"
printf '{"enabled": {"m3": true}, "overrides": {"allow_unsigned": true}}\n' > $R/data/hmgapi/settings/hmgapi.json
eng plan
hasnt "the loader loads it" "m3 won't load" "$out"
has "... and the plan says which hook never runs" "hooks    m3: hook point climate.C.on never runs here" "$out"
eng report
has "... and the Car Report lists it" "some hooks never run on this car ([climate.C.on]" "$(cat $R/data/hmgapi/public/reports/*.md 2>/dev/null)"
# the Car Report's options (the car's trim as the head unit knows it), through hmgapid vehicle
printf '#!/bin/sh\n[ "$1" = vehicle ] && printf "option.doors 4\\noption.trim 2\\n"\n' > $T/fake-hmgapid; chmod +x $T/fake-hmgapid
rm -rf $R/data/hmgapi/public/reports
set +e; out=$(HMGAPI_HMGAPID=$T/fake-hmgapid HMGAPI_ROOT=$R HMGAPI_HOST=1 java -cp "$CP" hmgapi.engine.Engine report 2>&1); set -e
has "the Car Report lists the car's options" "- \`option.doors\`: 4" "$(cat $R/data/hmgapi/public/reports/*.md 2>/dev/null)"
has "... in its JSON too" '"option.trim": "2"' "$(cat $R/data/hmgapi/public/reports/*.json 2>/dev/null)"
# no vehicle service running: the report's own read, which can be slow or never come back. Answered
# in time: in the report. Late: the report says it's waiting, then is filled in (never a hang)
printf '#!/bin/sh\n[ "$1" = vehicle ] && exit 0\n[ "$1" = engine ] && { shift; exec java -cp "%s" hmgapi.engine.Engine "$@"; }\n' "$CP" > $T/fake-hmgapid2; chmod +x $T/fake-hmgapid2
printf '#!/bin/sh\nsleep "$SLOW"\necho "option.doors 2"\n' > $T/read-options; chmod +x $T/read-options
rep() { rm -rf $R/data/hmgapi/public/reports; set +e; out=$(SLOW=$1 HMGAPI_OPTIONS_WAIT_MS=$2 HMGAPI_OPTIONS_READ=$T/read-options HMGAPI_HMGAPID=$T/fake-hmgapid2 \
    HMGAPI_ROOT=$R HMGAPI_HOST=1 java -cp "$CP" hmgapi.engine.Engine report 2>&1); set -e; }
rep 0 10000
has "options read answered in time: in the report" "- \`option.doors\`: 2" "$(cat $R/data/hmgapi/public/reports/*.md 2>/dev/null)"
rep 4 300
has "a slow answer: the report doesn't wait for it, says so" "The head unit hasn't answered yet" "$(cat $R/data/hmgapi/public/reports/*.md 2>/dev/null)"
for i in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 17 18 19 20; do grep -q option.doors $R/data/hmgapi/public/reports/*.md 2>/dev/null && break; sleep 1; done
has "... and is filled in when it comes" "- \`option.doors\`: 2" "$(cat $R/data/hmgapi/public/reports/*.md 2>/dev/null)"
has "... in its JSON too" '"option.doors": "2"' "$(cat $R/data/hmgapi/public/reports/*.json 2>/dev/null)"
check "... the answer file taken" "" "$(ls $R/data/hmgapi/state/report-options 2>/dev/null)"
rm -r $R/data/hmgapi/mods/m1 $R/data/hmgapi/mods/m2 $R/data/hmgapi/mods/m3

# an app the build's image doesn't have, and this unit doesn't either: not installed, the hook idle
mk m5 '{"jar": "h.jar", "entry": "h.H", "points": {"ev.E.on": "observe", "test.a": "observe"}}'
inst m5
check "a point of an app the build doesn't ship: installs" 0 $rc
has "... says the hook never runs here" "note     m5: hook point ev.E.on never runs here: its app is not installed on this car" "$out"
hasnt "... and isn't a reason not to load" "won't load" "$out"
# ... but a unit that has the app's file runs a build of it no map covers: missing, as the map says
echo other-ev > $R/system/app/Ev.odex
inst m5
has "the same point on a unit that has the app: won't load, with the map's why" "WARNING: m5 won't load here: hook point ev.E.on isn't mapped on this car (no stock /system/app/Ev.odex in the tree)" "$out"
rm $R/system/app/Ev.odex
rm -r $R/data/hmgapi/mods/m5

mk m4 '{"jar": "h.jar", "entry": "h.H", "points": {"framework.PgsService": "observe", "test.nope": "observe", "test.a.set": "change"}}'
inst m4
has "a safety function: said" "hook point framework.PgsService reaches the parking guide lines" "$out"
has "an id HMG-API doesn't have: said too (every problem, not only the first)" "test.nope isn't one HMG-API has" "$out"
has "a mode above the point's allow: a note" "note     m4: hook point test.a.set allows observe hooks only" "$out"
rm -r $R/data/hmgapi/mods/m4

mk m5 '{"jar": "h.jar", "entry": "h.H", "points": {"test.a.go": "observe"}}'
inst m5
has "a point that needs a feature this car has off: a note" "note     m5: hook point test.a.go runs only with com.hkmc.hardware.ev, which this car has off" "$out"
rm -r $R/data/hmgapi/mods/m5
mk m6 '{"jar": "h.jar", "entry": "h.H", "points": {"test.a.go": "observe"}}' ', "feature_flags": ["com.hkmc.hardware.ev"]'
inst m6
has "... the mod turns it on itself: says so" "off on this car; m6 turns it on" "$out"
rm -r $R/data/hmgapi/mods/m6
# an optional point this car's map lacks, whose catalogue entry needs a feature that's off: skipped,
# and no note about what it would need (the mod loads without it)
mk m7 '{"jar": "h.jar", "entry": "h.H", "points": {"test.a": "observe", "test.a.later": {"mode": "observe", "optional": true}}}'
inst m7
has "an optional point this car's map lacks: said it's skipped" "optional hook point test.a.later" "$out"
hasnt "... with no note about what it would need" "test.a.later runs only with" "$out"
hasnt "... and no warning that the mod won't load" "m7 won't load here" "$out"
rm -r $R/data/hmgapi/mods/m7
printf '<permissions>\n    <feature name="com.hkmc.hardware.ev" />\n</permissions>\n' > $R/system/etc/permissions/ev.xml
mk m5 '{"jar": "h.jar", "entry": "h.H", "points": {"test.a.go": "observe"}}'
inst m5
hasnt "... the feature on here: no note" "only with" "$out"
rm -r $R/data/hmgapi/mods/m5

# another mod already replaces a point
mkdir -p $R/data/hmgapi/mods/first
printf '{"id": "first", "version": "1.0.0", "hooks": {"jar": "h.jar", "entry": "h.H", "points": {"test.a": "replace"}}}\n' > $R/data/hmgapi/mods/first/mod.json
mk zz '{"jar": "h.jar", "entry": "h.H", "points": {"test.a": "replace"}}'
inst zz
has "a replace another mod has: the conflict" "conflict: zz and first both replace test.a" "$out"
rm -r $R/data/hmgapi/mods/first $R/data/hmgapi/mods/zz

mk d1 '{"jar": "h.jar", "entry": "h.H"}'
inst d1
has "no declared points: says HMG-API can't check them" "d1 declares no hook points" "$out"
rm -r $R/data/hmgapi/mods/d1

# native recipes: one that fits this unit's library, one that doesn't, one that finds its own places
printf 'library-bytes-0123456789abcdef' > $R/system/lib/libx.so
GOOD=$(printf 'library-' | md5sum | cut -c1-32)
mk n1 '{"jar": "h.jar", "entry": "h.H", "native": {"libx.so": ["r.recipe"]}}'
printf 'id r\nfile /system/lib/libx.so\nverify 0 8 %s -\n' "$GOOD" > $T/m/r.recipe
inst n1
hasnt "a native recipe that fits this unit's library: nothing to say" "native patch" "$out"
printf 'id r\nfile /system/lib/libx.so\nverify 0 8 00000000000000000000000000000000 -\n' > $T/m/r.recipe
inst n1
has "one that doesn't: warned, with the library's md5" "WARNING: n1's native patch doesn't fit libx.so (this unit's is $(md5sum < $R/system/lib/libx.so | cut -c1-8))" "$out"
mk n1 '{"jar": "h.jar", "entry": "h.H", "native": {"libx.so": ["r.recipe"]}, "native_sites": {"libx.so": ["r.sites"]}}'
printf 'id r\nfile /system/lib/libx.so\nverify 0 8 00000000000000000000000000000000 -\n' > $T/m/r.recipe
inst n1
has "... with relocatable recipes too: checked after install" "it finds its own places in libx.so" "$out"
mk n2 '{"jar": "h.jar", "entry": "h.H", "native": {"libnone.so": ["r.recipe"]}}'
printf 'id r\nfile /system/lib/libnone.so\nverify 0 8 %s -\n' "$GOOD" > $T/m/r.recipe
inst n2
has "a library this unit doesn't have: said" "libnone.so isn't on this unit" "$out"
rm -rf $R/data/hmgapi/mods/n1 $R/data/hmgapi/mods/n2

# no map for this car: one line, not one per point
printf 'ro.build.product=OTHER.USA.0000.V015.012.260507\nro.board.platform=tcc803x\n' > $R/props.txt
mk m7 '{"jar": "h.jar", "entry": "h.H", "points": {"test.a": "observe", "test.a.go": "observe"}}'
inst m7
has "hooks off here: says so once" "WARNING: m7's hooks stay off on this unit for now" "$out"
check "... once" 1 "$(echo "$out" | grep -c "m7's hooks stay off")"
exit $fail
