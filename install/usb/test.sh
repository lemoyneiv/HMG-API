#!/bin/sh
# Off-car test of the USB stick installer (troubleShooter, as the DSP OTA runs it)
# and of the NEMESIS package's scripts, on a fake head unit: install, update,
# uninstall from the stick; NEMESIS install, update (HMG-API stays), uninstall.
# /system must come back byte-identical. Builds out/dist (tools/mkinstallers.sh) if it isn't there.
set -e
cd "$(dirname "$0")/../.."
SH=${UNIT_SH:-sh}
V=$(cat out/payload/VERSION 2>/dev/null)
NB=$PWD/out/dist/hmgapi-$V-nemesis.zip UZ=$PWD/out/dist/hmgapi-$V-usb.zip
# made again when the build is newer than them (old downloads would test old packaging)
[ -f "$NB" ] && [ -f "$UZ" ] && [ ! out/payload/BUILD -nt "$NB" ] || tools/mkinstallers.sh >/dev/null
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
NZ=$T/hmgapi.zip   # the package itself, from inside the NEMESIS download
R=$T/root; S=$T/stick
fail=0
check() { if [ "$2" = "$3" ]; then echo "ok    $1"; else echo "FAIL  $1: wanted [$2], got [$3]"; fail=1; fi; }
has() { case "$3" in *"$2"*) echo "ok    $1" ;; *) echo "FAIL  $1: wanted [$2] in [$3]"; fail=1 ;; esac; }
hasnt() { case "$3" in *"$2"*) echo "FAIL  $1: [$2] in [$3]"; fail=1 ;; *) echo "ok    $1" ;; esac; }
# the downloads, as NEMESIS's USB handler reads a stick (native/usb.c): NEMESIS.data at the root with
# a type= and relative paths (no leading /, no .., no shell characters) to package zips,
# whose own NEMESIS.data names them
ini() { unzip -p "$1" "$2" | grep "^$3=" | head -1 | cut -d= -f2-; }
relok() { case "$1" in ''|/*|*..*|*[\;\|\&\`\$\'\"\(\)\<\>]*) echo no ;; *) echo yes ;; esac; }
# the USB stick: the DSP OTA route only. NEMESIS reading a NEMESIS.data on it would offer the same
# package while the DSP route runs: two installs at once
n=${UZ##*/}
check "$n: no NEMESIS.data (NEMESIS doesn't offer a second install)" "" "$(unzip -Z1 "$UZ" | grep -x NEMESIS.data || true)"
check "$n: no NEMESIS package on it" "" "$(unzip -Z1 "$UZ" | grep -x HMGAPI/install/hmgapi.zip || true)"
check "$n: the DSP OTA entry and the payload" "HMGAPI/install/payload/install.sh ota_package.tar" "$(unzip -Z1 "$UZ" | grep -x -e ota_package.tar -e HMGAPI/install/payload/install.sh | LC_ALL=C sort | tr '\n' ' ' | sed 's/ $//')"
# the NEMESIS download: a Package Store list (type=list, NEMESIS 1.16; StoreList.parseList):
# [package.0], [package.1], ... with no gaps, each a path= to a package on the stick, HMG-API first
n=${NB##*/}
unzip -p "$NB" NEMESIS.data > $T/list.data
check "$n: NEMESIS.data is a Package Store list" "list" "$(grep '^type=' $T/list.data | cut -d= -f2)"
check "$n: [package.N] sections numbered from 0 with no gaps" yes "$(grep '^\[package\.' $T/list.data | python3 -c 'import sys; n=[int(l.strip()[9:-1]) for l in sys.stdin]; print("yes" if n and n == list(range(len(n))) else "no")')"
rows=$(grep -c '^\[package\.' $T/list.data)
check "$n: one row per package on the stick" "$rows" "$(unzip -Z1 "$NB" | grep -c '^packages/.*\.zip$')"
i=0
while [ $i -lt $rows ]; do
    sec=$(sed -n "/^\[package\.$i\]/,/^\[/p" $T/list.data)
    rel=$(echo "$sec" | grep '^path=' | cut -d= -f2-)
    check "$n: row $i: path= is one NEMESIS takes ($rel)" yes "$(relok "$rel")"
    unzip -p "$NB" "$rel" > $T/inner.zip 2>/dev/null || :
    id=$(ini $T/inner.zip NEMESIS.data id)
    check "$n: row $i: the zip is the package its name says ($rel)" "packages/$id.zip" "$rel"
    check "$n: row $i: named, with a short-desc and a YYYY-MM-DD date" yes "$(echo "$sec" | grep -q '^name=.' && echo "$sec" | grep -q '^short-desc=.' && echo "$sec" | grep -qE '^published=[0-9]{4}-[0-9]{2}-[0-9]{2}$' && echo yes)"
    [ $i -eq 0 ] && check "$n: row 0 is HMG-API" hmgapi "$id"
    i=$((i + 1))
done
unzip -p "$NB" packages/hmgapi.zip > "$NZ"
# the package's own NEMESIS.data, descriptor 1.1 as NEMESIS reads it (04-Packages.md, native/meta.c) and as
# the Package Store takes it (07-Submit-a-Package.md): version= is the descriptor's, package-version= ours
val() { ini "$NZ" NEMESIS.data "$1" | sed 's/^"\(.*\)"$/\1/'; }
check "package: descriptor version 1.1" 1.1 "$(val version)"
check "package: type= (1.1), not types=" "application " "$(val type) $(val types)"
check "package: package-version is dotted numbers" yes "$(val package-version | grep -qxE '[0-9]+(\.[0-9]+)*' && echo yes)"
check "package: a pre-release's package-version comes before its release" yes "$(case $V in *-*) python3 -c 'import sys; a=[int(x) for x in sys.argv[1].split(".")]; b=[int(x) for x in sys.argv[2].split("-")[0].split(".")]; print("yes" if a < b else "no")' "$(val package-version)" "$V" ;; *) echo yes ;; esac)"
check "package: short-desc at most 64 characters" yes "$([ -n "$(val short-desc)" ] && [ ${#V} -gt 0 ] && python3 -c 'import sys; print("yes" if len(sys.argv[1]) <= 64 else "no")' "$(val short-desc)")"
check "package: detailed-desc at most 256 characters" yes "$(python3 -c 'import sys; print("yes" if len(sys.argv[1]) <= 256 else "no")' "$(val detailed-desc)")"
check "package: os, models and depends set" yes "$([ -n "$(val os)" ] && [ -n "$(val models)" ] && unzip -p "$NZ" NEMESIS.data | grep -q '^depends=' && echo yes)"
check "package: os any, so every Gen5W car is a full match in NEMESIS" any "$(val os)"
check "package: refuses HMG Leafia Plus' package" yes "$(val depends | tr ',' '\n' | grep -qx '!wireless.carplay.aa' && echo yes)"
check "package: NEMESIS Manager's Launch runs bin/open.sh" "kind=sh path=bin/open.sh" "$(echo $(unzip -p "$NZ" NEMESIS.data | grep -A3 '^\[app.0\]' | grep '^kind=\|^path='))"
check "... naming no app, so NEMESIS never pm uninstalls HMG-API's app" "" "$(unzip -p "$NZ" NEMESIS.data | grep '^package=\|^component=')"
check "... and the script is in the package" yes "$(unzip -Z1 "$NZ" | grep -qx bin/open.sh && echo yes)"
check "package: a boot service, so NEMESIS's svcmgr starts HMG-API too (hmgapid boot)" "name=boot kind=sh path=bin/start.sh uid=root mode=background yes" "$(echo $(unzip -p "$NZ" NEMESIS.data | grep -A5 '^\[service.0\]' | grep -v '^\[')) $(unzip -Z1 "$NZ" | grep -qx bin/start.sh && echo yes)"
check "the package on its own (for the Package Store) is the one in the NEMESIS download" "$(md5sum < "$NZ")" "$(md5sum < "$PWD/out/dist/hmgapi-$V-nemesis-package.zip")"
# every download unzips the same on a FAT/exFAT stick, Windows and macOS: no two names that differ
# only in case (payload/MAPS next to payload/maps lost one of them there), nothing FAT can't name
names() {   # names <zip>: what's wrong with its names, nothing if all is well
    unzip -Z1 "$1" | python3 -c '
import sys
seen = {}
for n in (l.rstrip("\n") for l in sys.stdin):
    parts = n.rstrip("/").split("/")
    for i in range(1, len(parts) + 1):
        p = "/".join(parts[:i])
        if seen.setdefault(p.lower(), p) != p:
            print("case clash: %s / %s" % (seen[p.lower()], p))
        if any(c in parts[i - 1] for c in "<>:\"\\|?*") or parts[i - 1].endswith((".", " ")):
            print("not a FAT name: " + p)
' | sort -u
}
for z in "$NB" "$UZ" "$PWD/out/dist/hmgapi-$V-adb.zip" "$NZ"; do
    check "${z##*/}: every name fits a FAT stick, any case" "" "$(names "$z")"
done
check "the NEMESIS download says how to use it" yes "$(unzip -p "$NB" README.txt | grep -q 'top level of a USB stick' && echo yes)"

mkdir -p $T/bin
printf '#!/bin/sh\n[ -f "$1" ] || exit 1\nset -- $(md5sum "$1"); echo "$1 $2"\n' > $T/bin/md5
printf '#!/bin/sh\nexit 0\n' > $T/bin/chown
chmod +x $T/bin/*
run() { set +e; out=$(cd ${CWD:-$T} && env PATH="$T/bin:$PATH" ROOT=$R CAPCHECK=0 HMGAPI_USB_DIRS="$T/none $S" $SH "$@" 2>&1); rc=$?; set -e; }
tree() { (cd $R/system && find . -type f | sort | while read f; do echo "$(md5sum < "$f" | cut -c1-32) $f"; done) }
installed() { [ -f $R/system/bin/hmgapid ] && [ -f $R/system/bin/app_process.hmgapi-stock ] && echo yes || echo no; }

mkdir -p $R/system/bin $R/system/lib $R/system/framework $R/system/etc $R/data/dalvik-cache $R/data/local/tmp
# a car's own app_process when tools/cars.py runs this on its stock tree (HMGAPI_CAR, docs/car-trees.md)
STOCK=${HMGAPI_CAR:+$HMGAPI_CAR/bin/app_process}
if [ -f "$STOCK" ]; then cp $STOCK $R/system/bin/app_process; else { printf '\177ELF'; head -c 9000 /dev/urandom; } > $R/system/bin/app_process; fi
chmod 755 $R/system/bin/app_process
printf 'echo qb stock\n' > $R/system/etc/qb_runtime.sh
BEFORE=$(tree)
# the stick, as tools/mkinstallers.sh lays it out, with this tree's scripts
mkdir -p $S/HMGAPI/install
unzip -q "$NZ" 'payload/*' -d $T/pk
P=$S/HMGAPI/install/payload; mv $T/pk/payload $P
cp install/common/install.sh install/common/uninstall.sh install/common/lib.sh install/common/stock.txt install/common/app-pending.sh install/common/app-open.sh install/common/hook-check.sh install/common/boot.sh $P/
[ -f "$STOCK" ] || echo "$(md5sum < $R/system/bin/app_process | cut -c1-32) test stock" > $P/stock.txt
(cd $P && md5sum hmgapid lpatch app_process libhmgapi_hook.so hmgapi-hook.jar HmgApi.apk install.sh uninstall.sh lib.sh stock.txt app-pending.sh app-open.sh hook-check.sh MAPS.md5 > MANIFEST)
TS=$PWD/install/usb/troubleShooter

mv $S/HMGAPI $S/X
run $TS
has "no HMGAPI folder: says so" "no HMGAPI folder on the USB stick. Nothing was changed" "$out"
check "... and fails" 1 $rc
mv $S/X $S/HMGAPI

# NEMESIS installed (its binary), HMG-API not: refused, nothing changed, the toast says why
mkdir -p $R/system/xbin; : > $R/system/xbin/nemesis; NB4=$(tree)
run $TS
has "NEMESIS installed: the stick's install is refused, saying to uninstall NEMESIS first" "Uninstall NEMESIS first (NEMESIS Manager: Wipe NEMESIS)" "$out"
check "... nothing changed, HMG-API not in" "yes no" "$([ "$(tree)" = "$NB4" ] && echo yes || echo no) $(installed)"
rm $R/system/xbin/nemesis
# only NEMESIS's LivePatch script left at app_process: refused, its own toast
mv $R/system/bin/app_process $T/ap.keep; printf '#!/system/bin/sh\n# NEMESIS LivePatch\nexec /system/bin/app_process.real "$@"\n' > $R/system/bin/app_process
cp $T/ap.keep $R/system/bin/app_process.real; NB4=$(tree)
run $TS
has "only the LivePatch script left: refused, naming it" "NEMESIS's LivePatch script is still on this unit" "$out"
check "... nothing changed" "yes no" "$([ "$(tree)" = "$NB4" ] && echo yes || echo no) $(installed)"
rm $R/system/bin/app_process.real; mv $T/ap.keep $R/system/bin/app_process

run $TS
has "stick install: done" "HMG-API installed, restarting" "$out"
check "stick install: exit 0" 0 $rc
check "stick install: HMG-API is in" yes "$(installed)"
has "install log on the stick" "installed. Restart the head unit" "$(cat $S/HMGAPI/install.log)"
check "staging cleaned up" no "$([ -e $R/data/local/tmp/hmgapi-usb ] && echo yes || echo no)"
check "rescue stick: the unit's stock app_process in HMGAPI-RESCUE/" "$(md5sum < $R/system/bin/app_process.hmgapi-stock)" "$(md5sum < $S/HMGAPI-RESCUE/app_process 2>/dev/null)"
has "... logged" "rescue stick: HMGAPI-RESCUE/app_process is this unit's stock app_process" "$(cat $S/HMGAPI/install.log)"
check "... no partial file left" no "$([ -e $S/HMGAPI-RESCUE/app_process.new ] && echo yes || echo no)"
pv() { while IFS="=" read -r k v; do [ "$k" = "$1" ] && { echo "$v"; return; }; done < $R/data/hmgapi/public/progress; }
check "stick install: the progress file says done, from the stick, the unit restarts by itself" "done usb auto" "$(pv state) $(pv source) $(pv restart)"
# the progress screen shown (Android up, the app there, in P: stand-ins): it says the result, no toast on top
printf '#!/bin/sh\necho 1\n' > $T/bin/getprop; printf '#!/bin/sh\necho "Result: Parcel(00000000 00000001 \x27........\x27)"\n' > $T/bin/service
printf '#!/bin/sh\necho "am $*" >> %s/am.log\n' "$T" > $T/bin/am; chmod 755 $T/bin/getprop $T/bin/service $T/bin/am; mkdir -p $R/data/data/hmgapi.app
# a framework whose gear transaction is checked (lib.sh GEAR_BUILDS), so the stock reading is asked
mkdir -p $R/system/framework; echo "a checked build's framework" > $R/system/framework/automotive.odex
GEAR_BUILDS=$(md5sum < $R/system/framework/automotive.odex | cut -c1-32)
HMGAPI_TEST_SHOW=1; export HMGAPI_TEST_SHOW GEAR_BUILDS; run $TS; unset HMGAPI_TEST_SHOW GEAR_BUILDS
rm $R/system/framework/automotive.odex   # not part of the stock tree the later checks compare with
check "stick update with the progress screen up: done, the screen started" "0 yes" "$rc $(grep -q ProgressActivity $T/am.log && echo yes)"
hasnt "... and no success toast on top of it" "HMG-API installed, restarting" "$out"
rm -f $T/bin/getprop $T/bin/service $T/bin/am $T/am.log; rmdir $R/data/data/hmgapi.app
run $TS
has "stick again: update over itself" "HMG-API's wrapper is in place" "$(cat $S/HMGAPI/install.log)"
check "... the rescue file is still the stock one" "$(md5sum < $R/system/bin/app_process.hmgapi-stock)" "$(md5sum < $S/HMGAPI-RESCUE/app_process 2>/dev/null)"
rm -r $S/HMGAPI-RESCUE
has "... and restarts" "(restart)" "$out"

# another install or uninstall has the lock (an app or adb one, or another stick's): the stick
# stops with no restart and leaves the staging folder alone (isaacwisdom on #478)
if [ -d /proc/$$ ]; then
    sh -c 'sleep 60; :' x-install.sh & HOLDER=$!
    mkdir -p $R/dev/.hmgapi-install; echo $HOLDER > $R/dev/.hmgapi-install/pid
    mkdir -p $R/data/local/tmp/hmgapi-usb; echo theirs > $R/data/local/tmp/hmgapi-usb/install.sh
    LB4=$(tree)
    run $TS
    has "another install running: the stick says so" "another install or uninstall is running on this unit. Nothing was changed" "$out"
    check "... exits 77, no restart, nothing changed" "77 no yes" "$rc $(case "$out" in *"(restart)"*) echo yes ;; *) echo no ;; esac) $([ "$(tree)" = "$LB4" ] && echo yes || echo no)"
    check "... the running one's staging folder left alone" theirs "$(cat $R/data/local/tmp/hmgapi-usb/install.sh)"
    : > $S/HMGAPI/UNINSTALL
    run $TS
    check "UNINSTALL while another runs: 77, no restart, still installed" "77 no yes" "$rc $(case "$out" in *"(restart)"*) echo yes ;; *) echo no ;; esac) $(installed)"
    rm $S/HMGAPI/UNINSTALL
    kill $HOLDER; wait $HOLDER 2>/dev/null || :
    rm -rf $R/dev/.hmgapi-install $R/data/local/tmp/hmgapi-usb
else
    echo "skip  another install running (no /proc here)"
fi
# a lock with no pid (a run cut off right after taking it, or one slow to write it): the stick
# counts it as held before staging (install_lock refuses it too), with no restart
mkdir -p $R/dev/.hmgapi-install; LB4=$(tree)
run $TS
check "lock with no pid: refused (77), no restart, nothing changed" "77 no yes" "$rc $(case "$out" in *"(restart)"*) echo yes ;; *) echo no ;; esac) $([ "$(tree)" = "$LB4" ] && echo yes || echo no)"
has "... the stick says so" "another install or uninstall is running on this unit" "$out"
rmdir $R/dev/.hmgapi-install
# the lock taken between the stick's look and install.sh's: install.sh's 77 stops it the same way
cp $P/install.sh $T/install.real; printf 'echo "FAIL: another HMG-API install or uninstall is running"\nexit 77\n' > $P/install.sh; LB4=$(tree)
run $TS
check "install.sh refused by the lock (77): no restart, nothing changed" "77 no yes" "$rc $(case "$out" in *"(restart)"*) echo yes ;; *) echo no ;; esac) $([ "$(tree)" = "$LB4" ] && echo yes || echo no)"
has "... the stick says so" "another install or uninstall is running on this unit" "$out"
mv $T/install.real $P/install.sh

: > $S/HMGAPI/UNINSTALL
run $TS
has "UNINSTALL on the stick: uninstalled" "HMG-API uninstalled, restarting" "$out"
check "/system byte-identical to stock" "$BEFORE" "$(tree)"
has "uninstall log on the stick" "HMG-API uninstalled" "$(cat $S/HMGAPI/install.log)"
# out of P: the uninstall goes on (back to stock is never refused), the restart doesn't
rm $S/HMGAPI/UNINSTALL
run $TS
check "stick install again: HMG-API is in" yes "$(installed)"
printf '#!/bin/sh\n[ "$*" = "vehicle gear.park" ] && echo "gear.park 0"\n' > $T/gear0; chmod 755 $T/gear0
# an install out of P: install.sh's gear_gate exits 75, which the stick says as "not in P", not as
# the lock's 77 (AwsomeFox on #478)
export HMGAPI_HMGAPID=$T/gear0; run $TS; unset HMGAPI_HMGAPID
check "install, the car not in P: 75, the P toast, not the lock's" "75 yes no" "$rc $(case "$out" in *"isn't in P"*) echo yes ;; *) echo no ;; esac) $(case "$out" in *"another install or uninstall"*) echo yes ;; *) echo no ;; esac)"
: > $S/HMGAPI/UNINSTALL
export HMGAPI_HMGAPID=$T/gear0; run $TS; unset HMGAPI_HMGAPID
check "UNINSTALL, the car not in P: uninstalled all the same" "0|no" "$rc|$(installed)"
has "... saying it isn't restarting" "the head unit isn't restarting: with the car in P, restart it to finish" "$out"
has "... and the log warns" "warning: the car doesn't read as in P; going on, since the uninstall goes back to stock" "$(cat $S/HMGAPI/install.log)"
check "... /system byte-identical to stock" "$BEFORE" "$(tree)"
rm -r $R/data/hmgapi
run $TS
has "UNINSTALL with nothing installed: says so" "HMG-API isn't installed. Nothing was changed" "$out"
rm $S/HMGAPI/UNINSTALL

# another car's app_process: refused, and HMGAPI/FORCE on the stick doesn't change that (off for now)
cp $R/system/bin/app_process $R/../app_process.mine
echo "another car" >> $R/system/bin/app_process
OTHER=$(tree)
rm -rf $S/HMGAPI-RESCUE   # an earlier install in this test left one; the check is that this run writes none
run $TS
has "unknown app_process: refused, asks for an issue" "isn't a known stock build, so nothing was changed. HMG-API only takes app_process builds it has checked, and this one isn't checked yet. Please open an issue at https://github.com/Open-HMG/HMG-API/issues/new/choose" "$(cat $S/HMGAPI/install.log)"
has "... the toast says what happened and what to send" "HMG-API hasn't checked your car's software build yet, so nothing was changed. Please open an issue at github.com/Open-HMG/HMG-API with HMGAPI/install.log from this stick." "$out"
check "... and no rescue file written" no "$([ -e $S/HMGAPI-RESCUE ] && echo yes || echo no)"
check "... and names no way to force it" "" "$(grep -i 'FORCE' $S/HMGAPI/install.log || true)"
check "... nothing changed" "$OTHER" "$(tree)"
: > $S/HMGAPI/FORCE
run $TS
has "HMGAPI/FORCE on the stick: still refused (off for now)" "isn't a known stock build, so nothing was changed" "$(cat $S/HMGAPI/install.log)"
check "... nothing changed" "$OTHER" "$(tree)"
rm $S/HMGAPI/FORCE
# installed on that build by the maintainers' override (the environment, as over adb): the stick's
# uninstall refuses its backup, and the toast says why and what to send
HMGAPI_FORCE=1 run $TS; unset HMGAPI_FORCE
check "maintainers' override: installs on the unknown build" yes "$(installed)"
: > $S/HMGAPI/UNINSTALL
run $TS
has "... the stick's uninstall refuses, HMG-API stays" "isn't a known stock build, so nothing was changed and HMG-API is still installed" "$(cat $S/HMGAPI/install.log)"
has "... the toast says the same in short" "HMG-API hasn't checked your car's software build yet, so nothing was changed." "$out"
check "... still installed" yes "$(installed)"
HMGAPI_FORCE=1 run $TS; unset HMGAPI_FORCE
check "... with the override: back to that car's own bytes" "$OTHER" "$(tree)"
rm $S/HMGAPI/UNINSTALL
rm -rf $R/data/hmgapi
mv $R/../app_process.mine $R/system/bin/app_process

# NEMESIS: the package unpacked where NEMESIS puts it; postinstall runs there
A=$R/data/nemesis/apps/hmgapi
mkdir -p $A; unzip -q "$NZ" -d $A; rm -r $A/payload; cp -r $P $A/payload
has "package metadata" "postinstall=scripts/postinstall.sh" "$(cat $A/NEMESIS.data)"
# CWD set, then cleared: CWD=x run (a function) would leave it set after it in bash 3.2's sh (macOS)
CWD=$A; run scripts/postinstall.sh; CWD=
has "NEMESIS install: done" "installed. Restart the head unit" "$out"
check "NEMESIS install: HMG-API is in" yes "$(installed)"
mkdir -p $R/data/local/tmp/nemesis/stage/hmgapi
cp $A/NEMESIS.data $R/data/local/tmp/nemesis/stage/hmgapi/   # the new package, staged by nemesis install --update
CWD=$A; run scripts/preuninstall.sh; CWD=
has "NEMESIS update: preuninstall keeps HMG-API" "HMG-API stays installed" "$out"
check "... still installed" yes "$(installed)"
CWD=$A; run scripts/postinstall.sh; CWD=
has "... and the new postinstall updates it" "HMG-API's wrapper is in place" "$out"
# NEMESIS's wipe by its command line only (before 1.17): "nemesis wipe" is the hook's caller
if [ -f /proc/self/cmdline ]; then
    CWD=$A; run -c "$SH scripts/preuninstall.sh; :" /system/xbin/nemesis wipe; CWD=
    has "NEMESIS wipe (command line): preuninstall keeps HMG-API" "NEMESIS wipe: HMG-API stays installed" "$out"
    check "... still installed" yes "$(installed)"
fi
# NEMESIS's wipe: its hooks run with NEMESIS_JOB=wipe (NEMESIS 1.17, native/queue.c job_guard)
NEMESIS_JOB=wipe; export NEMESIS_JOB; CWD=$A; run scripts/preuninstall.sh; CWD=; unset NEMESIS_JOB
has "NEMESIS wipe: preuninstall keeps HMG-API" "NEMESIS wipe: HMG-API stays installed" "$out"
check "... still installed" yes "$(installed)"
rm $R/data/local/tmp/nemesis/stage/hmgapi/NEMESIS.data   # left over from an interrupted install: not a package
# the caller is "nemesis uninstall <id>": an id with "wipe" in it is still an uninstall, not a wipe
if [ -f /proc/self/cmdline ]; then CWD=$A; run -c "$SH scripts/preuninstall.sh; :" /system/xbin/nemesis uninstall hmgapi.wipe; CWD=
else CWD=$A; run scripts/preuninstall.sh; CWD=; fi
has "NEMESIS uninstall: uninstalled (a leftover stage doesn't stop it)" "HMG-API uninstalled" "$out"
case "$out" in *"NEMESIS wipe"*) echo "FAIL  ... an id with \"wipe\" in it taken for a wipe"; fail=1 ;; *) echo "ok    ... an id with \"wipe\" in it isn't taken for a wipe" ;; esac
check "/system byte-identical to stock again" "$BEFORE" "$(tree)"
# #477: USB recovery must work without installed.txt or the on-unit uninstaller.
NLP='#!/system/bin/sh
# NEMESIS LivePatch: apply patches before the zygote starts, then run the real binary.
exec /system/bin/app_process.real "$@"'
cp $R/system/bin/app_process $R/system/bin/app_process.real
printf '%s\n' "$NLP" > $R/system/bin/app_process
rm -rf $R/data/hmgapi
mkdir -p $R/data/hmgapi/stock/system/bin $R/data/hmgapi/hook
cp $R/system/bin/app_process.real $R/data/hmgapi/stock/system/bin/app_process
cp $P/hmgapid $R/system/bin/hmgapid; cp $P/lpatch $R/system/bin/lpatch
: > $S/HMGAPI/UNINSTALL
run $TS
check "partial install: USB uninstall succeeds" 0 $rc
has "... recovery log copied to the stick" "HMG-API uninstalled" "$(cat $S/HMGAPI/install.log)"
check "... daemon and patcher removed" no "$([ -e $R/system/bin/hmgapid ] || [ -e $R/system/bin/lpatch ] && echo yes || echo no)"
check "... NEMESIS script preserved" "$NLP" "$(cat $R/system/bin/app_process)"
check "... stock .real preserved" "$(md5sum < $R/data/hmgapi/stock/system/bin/app_process)" "$(md5sum < $R/system/bin/app_process.real)"
check "... recovery staging removed" no "$([ -e $R/data/local/tmp/hmgapi-usb ] && echo yes || echo no)"
cp $P/hmgapid $R/system/bin/hmgapid
rm $R/data/hmgapi/stock/system/bin/app_process
B4=$(tree); run $TS
check "partial install without backup: USB recovery fails" 1 $rc
check "... /system unchanged" "$B4" "$(tree)"
mv $P $P.away
run $TS
check "partial install without recovery payload: refuses" 1 $rc
has "... asks for the full download" "recovery payload is missing" "$out"
check "... /system unchanged" "$B4" "$(tree)"
mv $P.away $P
# A complete newer install keeps its on-unit uninstaller even with older
# recovery media. Equal/newer media use their own recovery script.
cp $P/uninstall.sh $T/uninstall.real; cp $P/VERSION $T/version.real
printf '#!/system/bin/sh\necho payload-uninstaller\n' > $P/uninstall.sh
printf '#!/system/bin/sh\necho on-unit-uninstaller\n' > $R/data/hmgapi/uninstall.sh
for installed in 1.0.2 1.1.0 2.0.0 unknown; do
    echo 1.1.0 > $P/VERSION
    echo "version $installed" > $R/data/hmgapi/installed.txt
    case $installed in 1.0.2|1.1.0) want=payload-uninstaller ;; *) want=on-unit-uninstaller ;; esac
    run $TS
    check "USB 1.1.0, installed $installed: uninstaller selection" "$want" "$(cat $S/HMGAPI/install.log)"
    check "... succeeds" 0 $rc
done
rm $R/data/hmgapi/uninstall.sh
run $TS
check "USB with missing on-unit script: payload recovery selected" payload-uninstaller "$(cat $S/HMGAPI/install.log)"
mv $T/uninstall.real $P/uninstall.sh; mv $T/version.real $P/VERSION
exit $fail
