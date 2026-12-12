#!/bin/sh
# Off-car test of install/common/lib.sh (the boot hook) against a fake root.
# UNIT_SH: the shell to run it with (an ARM busybox ash is closest to the unit's mksh).
set -e
cd "$(dirname "$0")"
SH=${UNIT_SH:-sh}
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
fail=0
check() { if [ "$2" = "$3" ]; then echo "ok    $1"; else echo "FAIL  $1: wanted [$2], got [$3]"; fail=1; fi; }
mkdir -p "$T/system/etc" "$T/bin" "$T/bak"
printf '#!/bin/sh\n[ -f "$1" ] || exit 1\nset -- $(md5sum "$1"); echo "$1 $2"\n' > "$T/bin/md5"; chmod +x "$T/bin/md5"   # the unit's md5
L() { env PATH="$T/bin:$PATH" ROOT="$T" $SH -c ". $PWD/lib.sh; $*"; }
LM() { L "$@"; }
printf '#!/system/bin/sh\n# NEMESIS\nnemesis watchdog\nexit 0\n' > "$T/system/etc/install-recovery.sh"; chmod 755 "$T/system/etc/install-recovery.sh"
printf 'echo qb stock\n# NEMESIS_QB_HOOK\nnemesis watchdog\n' > "$T/system/etc/qb_runtime.sh"
IR=$(md5sum < "$T/system/etc/install-recovery.sh"); QB=$(md5sum < "$T/system/etc/qb_runtime.sh")

L hook_add /system/etc/install-recovery.sh top
check "block after the first line" "# HMGAPI_HOOK begin (HMG-API: starts hmgapid. HMG-API's uninstall removes this block.)" "$(sed -n 2p "$T/system/etc/install-recovery.sh")"
check "still ends with exit 0" "exit 0" "$(tail -1 "$T/system/etc/install-recovery.sh")"
check "NEMESIS lines kept" "1" "$(grep -c 'nemesis watchdog' "$T/system/etc/install-recovery.sh")"
check "stays executable" "yes" "$([ -x "$T/system/etc/install-recovery.sh" ] && echo yes)"
L hook_add /system/etc/install-recovery.sh top
check "adding twice keeps one block" "1" "$(grep -c 'HMGAPI_HOOK begin' "$T/system/etc/install-recovery.sh")"
L hook_add /system/etc/qb_runtime.sh end
check "qb block at the end" "# HMGAPI_HOOK end" "$(tail -1 "$T/system/etc/qb_runtime.sh")"
check "qb not made executable" "no" "$([ -x "$T/system/etc/qb_runtime.sh" ] && echo yes || echo no)"
sh -n "$T/system/etc/install-recovery.sh" && echo "ok    hooked script parses" || { echo "FAIL  hooked script syntax"; fail=1; }

L hook_remove /system/etc/install-recovery.sh
L hook_remove /system/etc/qb_runtime.sh
check "install-recovery.sh back byte for byte" "$IR" "$(md5sum < "$T/system/etc/install-recovery.sh")"
check "qb_runtime.sh back byte for byte" "$QB" "$(md5sum < "$T/system/etc/qb_runtime.sh")"

rm "$T/system/etc/install-recovery.sh"
L hook_add /system/etc/install-recovery.sh top
check "created when missing" "yes" "$([ -x "$T/system/etc/install-recovery.sh" ] && grep -q HMGAPI_CREATED "$T/system/etc/install-recovery.sh" && echo yes)"
L hook_remove /system/etc/install-recovery.sh
check "created file removed again" "no" "$([ -e "$T/system/etc/install-recovery.sh" ] && echo yes || echo no)"

# every line written back as it is: echo expanded backslashes in both mksh (the unit) and dash,
# and "\c" ended the output (the line cut short, the next joined to it: an unclosed quote)
# (in $SH, and in mksh when it's installed: its print -r is what the unit uses)
bs_checks() {
    B=$T/system/etc/bs.sh
    printf '#!/system/bin/sh\nV="x\\cY"; echo ok\nP="a\\\\b"\nE="\\x1b[1;31m\\n\\t\\0101"\n  indented\\\n-n\n-e\nexit 0\n' > "$B"; chmod 755 "$B"
    BS=$(md5sum < "$B")
    L hook_add /system/etc/bs.sh top
    check "[$SH] backslashes: block in once" "1" "$(grep -c 'HMGAPI_HOOK begin' "$B")"
    check "[$SH] ... the file minus the block is the file as it was" "$BS" "$(grep -v HMGAPI_HOOK "$B" | grep -v 'hmgapid boot' | md5sum)"
    check "[$SH] ... the line with backslash-c whole" 'V="x\cY"; echo ok' "$(grep -F 'V="x' "$B")"
    sh -n "$B" && echo "ok    ... still parses" || { echo "FAIL  ... backslash script syntax"; fail=1; }
    L hook_add /system/etc/bs.sh top
    check "[$SH] ... adding again: one block, nothing else changed" "1|$BS" "$(grep -c 'HMGAPI_HOOK begin' "$B")|$(grep -v HMGAPI_HOOK "$B" | grep -v 'hmgapid boot' | md5sum)"
    L hook_remove /system/etc/bs.sh
    check "[$SH] ... hook_remove: back byte for byte" "$BS" "$(md5sum < "$B")"
    L hook_add /system/etc/bs.sh end
    check "[$SH] ... at the end too" "$BS" "$(grep -v HMGAPI_HOOK "$B" | grep -v 'hmgapid boot' | md5sum)"
    L hook_remove /system/etc/bs.sh
    check "[$SH] ... and back" "$BS" "$(md5sum < "$B")"
    printf 'A="\\\\"\nB="\\c"' > "$B"   # no newline at the end: the block goes after one
    L hook_add /system/etc/bs.sh end
    check "[$SH] no last newline: one added, nothing else changed" "$(printf 'A="\\\\"\nB="\\c"\n' | md5sum)" "$(grep -v HMGAPI_HOOK "$B" | grep -v 'hmgapid boot' | md5sum)"
    rm -f "$B"
    # nothing to write lines with that keeps them as they are: the file is left as it is
    printf 'echo qb stock\n' > "$B"; BS=$(md5sum < "$B")
    env PATH="$T/bin:$PATH" ROOT="$T" $SH -c ". $PWD/lib.sh; hook_line() { return 1; }; hook_add /system/etc/bs.sh end" && r=0 || r=$?
    check "[$SH] no faithful copy: hook_add fails, file untouched, no work files" "1|$BS|bs.sh" "$r|$(md5sum < "$B")|$(ls "$T/system/etc" | grep bs)"
    # a copy that changes a line (a shell's echo): caught before the file is replaced
    env PATH="$T/bin:$PATH" ROOT="$T" $SH -c ". $PWD/lib.sh; hook_line() { echo \"\$1x\"; }; hook_add /system/etc/bs.sh end" && r=0 || r=$?
    check "[$SH] a copy that changes lines: hook_add fails, file untouched" "1|$BS|bs.sh" "$r|$(md5sum < "$B")|$(ls "$T/system/etc" | grep bs)"
    rm -f "$B"
}
bs_checks
if [ "${SH##*/}" != mksh ] && command -v mksh >/dev/null 2>&1; then
    SH0=$SH; SH=mksh; bs_checks; SH=$SH0
else
    echo "skip  backslashes in mksh (no mksh here)"
fi
# bash as sh (Fedora and others): its echo leaves backslashes as they are, so hook_line
# needs its third way there
if [ "${SH##*/}" != bash ] && command -v bash >/dev/null 2>&1; then
    SH0=$SH; SH=bash; bs_checks; SH=$SH0
else
    echo "skip  backslashes in bash (no bash here, or it already ran as sh)"
fi

# hook_restore (the uninstall): the install's backup byte for byte, for a stock file the
# shell can't write back exactly (backslashes, as the EV6's qb_runtime.sh has; no newline
# at the end), as long as nothing else changed the file since
Q=$T/system/etc/qb_runtime.sh
printf 'RED="\\x1b[1;31m"\necho "a\\nb\\\\c"\nnemesis watchdog' > "$Q"
cp "$Q" "$T/bak/qb"; QS=$(md5sum < "$Q")
L hook_add /system/etc/qb_runtime.sh end
check "hook_restore: the block is in" "1" "$(grep -c 'HMGAPI_HOOK begin' "$Q")"
LM hook_restore /system/etc/qb_runtime.sh "$T/bak/qb" && r=0 || r=$?
check "hook_restore: backslashes and no last newline: the backup's bytes back" "0|$QS" "$r|$(md5sum < "$Q")"
check "... no work files left" "qb" "$(ls "$T/bak" | tr '\n' ' ' | sed 's/ $//')"
check "... mode kept (not executable)" "no" "$([ -x "$Q" ] && echo yes || echo no)"
L hook_add /system/etc/qb_runtime.sh end
echo "something else's line" >> "$Q"; QC=$(md5sum < "$Q")
LM hook_restore /system/etc/qb_runtime.sh "$T/bak/qb" && r=0 || r=$?
check "hook_restore: changed by something else since: left alone (hook_remove's)" "1|$QC" "$r|$(md5sum < "$Q")"
L hook_remove /system/etc/qb_runtime.sh
check "... hook_remove takes the block out, the other line kept" "0|1" "$(grep -c HMGAPI_HOOK "$Q" || true)|$(grep -c "something else's line" "$Q")"
LM hook_restore /system/etc/qb_runtime.sh "$T/bak/qb" && r=0 || r=$?
check "hook_restore: no block in the file: nothing to do" "1" "$r"
cp "$T/bak/qb" "$Q"; L hook_add /system/etc/qb_runtime.sh end
LM hook_restore /system/etc/qb_runtime.sh "$T/bak/none" && r=0 || r=$?
check "hook_restore: no backup: not restored" "1" "$r"
cp "$Q" "$T/bak/hooked"
LM hook_restore /system/etc/qb_runtime.sh "$T/bak/hooked" && r=0 || r=$?
check "hook_restore: a backup that has the block itself is never put back" "1" "$r"
: > "$T/bak/absent"; : > "$T/bak/absent.absent"
LM hook_restore /system/etc/qb_runtime.sh "$T/bak/absent" && r=0 || r=$?
check "hook_restore: the file wasn't there at install: not restored (hook_remove deletes it)" "1" "$r"
printf 'echo qb stock\n# NEMESIS_QB_HOOK\nnemesis watchdog\n' > "$Q"

# hook-check.sh at boot: a NEMESIS install or update rewrites install-recovery.sh as a whole
D=$T/data/hmgapi
mkdir -p "$D"; cp lib.sh "$D/"; echo "version 1.0.0" > "$D/installed.txt"
HC() { env PATH="$T/bin:$PATH" ROOT="$T" $SH "$PWD/hook-check.sh" 2>&1; }
printf '#!/system/bin/sh\n# NEMESIS\nnemesis watchdog\nexit 0\n' > "$T/system/etc/install-recovery.sh"; chmod 755 "$T/system/etc/install-recovery.sh"
L hook_add /system/etc/install-recovery.sh top
L hook_add /system/etc/qb_runtime.sh end
IRH=$(md5sum < "$T/system/etc/install-recovery.sh"); QBH=$(md5sum < "$T/system/etc/qb_runtime.sh")
o=$(HC)
check "hook-check: both hooks there: nothing changed, nothing said" "|$IRH|$QBH" "$o|$(md5sum < "$T/system/etc/install-recovery.sh")|$(md5sum < "$T/system/etc/qb_runtime.sh")"
printf '#!/system/bin/sh\n# NEMESIS\nnemesis watchdog\nexit 0\n' > "$T/system/etc/install-recovery.sh"   # what a NEMESIS update writes
o=$(HC)
check "hook-check: install-recovery.sh rewritten: the block put back after the first line" "# HMGAPI_HOOK begin (HMG-API: starts hmgapid. HMG-API's uninstall removes this block.)" "$(sed -n 2p "$T/system/etc/install-recovery.sh")"
check "... as HMG-API's install puts it (same bytes)" "$IRH" "$(md5sum < "$T/system/etc/install-recovery.sh")"
check "... qb_runtime.sh left alone" "$QBH" "$(md5sum < "$T/system/etc/qb_runtime.sh")"
check "... said in install.log" "1" "$(grep -c 'boot hook put back in /system/etc/install-recovery.sh' "$D/install.log")"
check "... no lock left" "no" "$([ -e "$D/state/hook-check.pid" ] && echo yes || echo no)"
L hook_remove /system/etc/qb_runtime.sh
HC > /dev/null
check "hook-check: qb_runtime.sh lost it: put back at the end" "$QBH" "$(md5sum < "$T/system/etc/qb_runtime.sh")"
printf '#!/system/bin/sh\n# NEMESIS\nnemesis watchdog\nexit 0\n' > "$T/system/etc/install-recovery.sh"
rm "$D/installed.txt"
HC > /dev/null
check "hook-check: HMG-API not installed: nothing put back" "0" "$(grep -c HMGAPI_HOOK "$T/system/etc/install-recovery.sh")"
echo "version 1.0.0" > "$D/installed.txt"
if [ -f /proc/self/cmdline ]; then   # hook-check tells one is running from /proc/<pid>/cmdline, as on the unit
    cp "$(command -v sleep)" "$T/hook-check"; "$T/hook-check" 30 & sp=$!   # stands in for one already running
    echo $sp > "$D/state/hook-check.pid"
    HC > /dev/null
    check "hook-check: another one running: this one does nothing" "0" "$(grep -c HMGAPI_HOOK "$T/system/etc/install-recovery.sh")"
    kill $sp 2>/dev/null; wait $sp 2>/dev/null || true
else
    echo "skip  hook-check: another one running (no /proc here)"
fi
echo 999999 > "$D/state/hook-check.pid"
HC > /dev/null
check "hook-check: a stale lock (after a restart) doesn't stop it" "1" "$(grep -c 'HMGAPI_HOOK begin' "$T/system/etc/install-recovery.sh")"

# install_lock (lib.sh): one install or uninstall at a time
L="$T/dev/.hmgapi-install"
IL() { env ROOT="$T" LOG="$T/lock.log" $SH -c ". $PWD/lib.sh; install_lock; $1"; }
rm -rf "$L"
IL "echo held \$(cat $L/pid)" > "$T/lock.out" && r=0 || r=$?
check "install_lock: free: taken" "0 yes" "$r $(grep -q '^held [0-9]' "$T/lock.out" && echo yes)"
check "... and given back when the script exits" "no" "$([ -d "$L" ] && echo yes || echo no)"
printf 'sleep 5\n' > "$T/install.sh"
$SH "$T/install.sh" & hp=$!
sleep 0.3
if grep -q install.sh /proc/$hp/cmdline 2>/dev/null; then
    mkdir -p "$L"; echo $hp > "$L/pid"
    IL "echo got in" > "$T/lock.out" && r=0 || r=$?
    check "install_lock: another install running: refused" "77" "$r"
    check "... saying so, and nothing ran" "yes no" "$(grep -q 'another HMG-API install or uninstall is running' "$T/lock.out" && echo yes) $(grep -q 'got in' "$T/lock.out" && echo yes || echo no)"
    check "... its lock left alone" "$hp" "$(cat "$L/pid")"
else
    echo "skip  install_lock: another install running (no /proc here)"
fi
kill $hp 2>/dev/null || true; wait $hp 2>/dev/null || true
mkdir -p "$L"; echo 999999 > "$L/pid"
IL "echo got in" > "$T/lock.out" && r=0 || r=$?
check "install_lock: a holder that's gone (a run cut off): taken over" "0 yes" "$r $(grep -q 'got in' "$T/lock.out" && echo yes)"
if [ -d /proc/self ]; then
    # just taken by another run that hasn't written its pid yet: read again, then refused
    printf 'sleep 5\n' > "$T/install.sh"; $SH "$T/install.sh" & hp=$!
    rm -rf "$L"; mkdir -p "$L"; (sleep 0.3; echo $hp > "$L/pid") &
    IL "echo got in" > "$T/lock.out" && r=0 || r=$?
    check "install_lock: taken a moment ago, no pid yet: read again, refused" "77 no" "$r $(grep -q 'got in' "$T/lock.out" && echo yes || echo no)"
    kill $hp 2>/dev/null || true; wait 2>/dev/null || true
else
    echo "skip  install_lock: taken a moment ago (no /proc here)"
fi
# taking a stale lock over (#478, isaacwisdom): run A finds it stale; before A's takeover,
# run B (alive) has taken it over. A must stop, B keeps it, and the lock is never gone in
# between, so a third run C can't get in either. A mkdir that hands the lock to B first.
if [ -d /proc/self ]; then
    printf 'sleep 5\n' > "$T/install.sh"; $SH "$T/install.sh" & hp=$!
    mkdir -p "$T/mkbin"; printf '#!/bin/sh\ncase "$1" in */take) [ -e "%s/mk.done" ] || { echo %s > "%s/pid"; : > "%s/mk.done"; } ;; esac\nexec %s "$@"\n' \
        "$T" "$hp" "$L" "$T" "$(command -v mkdir)" > "$T/mkbin/mkdir"; chmod 755 "$T/mkbin/mkdir"
    rm -rf "$L" "$T/mk.done"; mkdir -p "$L"; echo 999999 > "$L/pid"
    env PATH="$T/mkbin:$PATH" ROOT="$T" LOG="$T/lock.log" $SH -c ". $PWD/lib.sh; install_lock; echo got in" > "$T/lock.out" 2>&1 && r=0 || r=$?
    check "install_lock: a stale lock another run took over meanwhile: refused" "77 no" "$r $(grep -q 'got in' "$T/lock.out" && echo yes || echo no)"
    check "... the other run keeps it, never moved or removed" "$hp yes" "$(cat "$L/pid" 2>/dev/null) $([ -d "$L" ] && echo yes)"
    check "... no take/ left behind" "no" "$([ -d "$L/take" ] && echo yes || echo no)"
    IL "echo got in" > "$T/lock.out" && r=0 || r=$?
    check "... and a third run is refused too" "77 no" "$r $(grep -q 'got in' "$T/lock.out" && echo yes || echo no)"
    kill $hp 2>/dev/null || true; wait $hp 2>/dev/null || true
    rm -rf "$L" "$T/mk.done" "$T/mkbin"
else
    echo "skip  install_lock: a stale lock taken over meanwhile (no /proc here)"
fi
# another run is taking a stale lock over right now (its take/ is there, its marker its pid): refused, left alone
if [ -d /proc/self ]; then
    printf 'sleep 5\n' > "$T/install.sh"; $SH "$T/install.sh" & hp=$!
    rm -rf "$L"; mkdir -p "$L/take/$hp"; echo 999999 > "$L/pid"
    IL "echo got in" > "$T/lock.out" && r=0 || r=$?
    check "install_lock: a takeover in progress: refused" "77 no" "$r $(grep -q 'got in' "$T/lock.out" && echo yes || echo no)"
    check "... told to wait" "yes" "$(grep -q 'just started' "$T/lock.out" && echo yes)"
    check "... the lock and its take/ left alone" "999999 yes" "$(cat "$L/pid") $([ -d "$L/take/$hp" ] && echo yes)"
    kill $hp 2>/dev/null || true; wait $hp 2>/dev/null || true
else
    echo "skip  install_lock: a takeover in progress (no /proc here)"
fi
# a take/ left by a run cut off midway (its marker's pid gone): waiting won't help, a restart does
rm -rf "$L"; mkdir -p "$L/take/999998"; echo 999999 > "$L/pid"
IL "echo got in" > "$T/lock.out" && r=0 || r=$?
check "install_lock: a take/ left by a run that was cut off: refused" "77 no" "$r $(grep -q 'got in' "$T/lock.out" && echo yes || echo no)"
check "... saying a restart clears it" "yes" "$(grep -q 'restart the head unit' "$T/lock.out" && echo yes)"
check "... left as it is" "999999 yes" "$(cat "$L/pid") $([ -d "$L/take/999998" ] && echo yes)"
# a run that stops removes only its own take/: another run's marker in it keeps it there
rm -rf "$L"; mkdir -p "$L/take/999998"
env ROOT="$T" $SH -c ". $PWD/lib.sh; lock_untake" && r=0 || r=$?
check "lock_untake: another run's take/ (its marker) stays" "1 yes" "$r $([ -d "$L/take/999998" ] && echo yes)"
mkdir "$L/take/self"; env ROOT="$T" $SH -c ". $PWD/lib.sh; mv \"\$INSTALL_LOCK/take/self\" \"\$INSTALL_LOCK/take/\$\$\"; rmdir \"\$INSTALL_LOCK/take/999998\"; lock_untake" && r=0 || r=$?
check "lock_untake: its own (only its marker in it): removed" "0 no" "$r $([ -d "$L/take" ] && echo yes || echo no)"
# the lock given back while this run reads it (no pid, then no folder): one more try gets it
rm -rf "$L"; mkdir -p "$L"; (sleep 0.3; rm -rf "$L") &
IL "echo got in" > "$T/lock.out" && r=0 || r=$?
wait 2>/dev/null || true
check "install_lock: a lock given back while read: taken on the next try" "0 yes" "$r $(grep -q 'got in' "$T/lock.out" && echo yes)"
# a lock with no pid even after reading again: never taken over (a restart clears /dev)
rm -rf "$L"; mkdir -p "$L"
IL "echo got in" > "$T/lock.out" && r=0 || r=$?
check "install_lock: a lock with no pid: refused" "77 no" "$r $(grep -q 'got in' "$T/lock.out" && echo yes || echo no)"
check "... saying a restart clears it" "yes" "$(grep -q 'restart the head unit' "$T/lock.out" && echo yes)"
check "... left as it is" "yes no" "$([ -d "$L" ] && echo yes) $([ -e "$L/pid" ] && echo yes || echo no)"
rm -rf "$L"
# /dev can't be written: says the lock couldn't be taken (not "another install")
mkdir -p "$T/ro"; : > "$T/ro/dev"
env ROOT="$T/ro" LOG="$T/lock.log" $SH -c ". $PWD/lib.sh; install_lock; echo got in" > "$T/lock.out" 2>&1 && r=0 || r=$?
check "install_lock: no lock folder possible: refused" "1 no" "$r $(grep -q 'got in' "$T/lock.out" && echo yes || echo no)"
check "... saying the lock couldn't be taken" "yes" "$(grep -q "couldn't take the install lock" "$T/lock.out" && echo yes)"
rm -rf "$T/ro"
mkdir -p "$L"; echo $$ > "$L/pid"
IL "echo got in" > "$T/lock.out" && r=0 || r=$?
check "install_lock: its pid now another process (not an installer): taken over" "0" "$r"
rm -rf "$L"
# stock_gear_park (lib.sh): the gear from the car's system service, no map needed, only on a
# build whose automotive.odex is on GEAR_BUILDS (transaction 36 checked from its stock files)
mkdir -p "$T/gb" "$T/system/framework"
echo "a checked build's framework" > "$T/system/framework/automotive.odex"
GOOD=$(md5sum < "$T/system/framework/automotive.odex" | cut -c1-32)
GP() { rm -f "$T/gb/args"; printf '#!/bin/sh\necho "$*" > %s/gb/args\n%s\n' "$T" "$1" > "$T/gb/service"; chmod +x "$T/gb/service"
    env ROOT="$T" GEAR_BUILDS="${2-x $GOOD y}" PATH="$T/gb:$T/bin:$PATH" $SH -c ". $PWD/lib.sh; stock_gear_park"; }
check "stock_gear_park: in P" "1" "$(GP "echo \"Result: Parcel(00000000 00000001   '........')\"")"
check "... asks com.hkmc.micom.system for transaction 36" "call com.hkmc.micom.system 36" "$(cat "$T/gb/args")"
check "stock_gear_park: not in P" "0" "$(GP "echo \"Result: Parcel(00000000 00000000   '........')\"")"
check "stock_gear_park: the service not there: no reading" "" "$(GP "echo \"Result: Parcel(fffffffe ffffffb6 '........')\"")"
check "stock_gear_park: service fails: no reading" "" "$(GP "exit 1")"
check "stock_gear_park: a build not checked: no reading" "" "$(GP "echo \"Result: Parcel(00000000 00000001   '........')\"" "0123456789abcdef0123456789abcdef")"
check "... and the service isn't called at all (36 could be another method there)" "no" "$([ -f "$T/gb/args" ] && echo yes || echo no)"
rm "$T/system/framework/automotive.odex"
check "stock_gear_park: no framework file: no reading, no call" "|no" "$(GP "echo \"Result: Parcel(00000000 00000001   '........')\"")|$([ -f "$T/gb/args" ] && echo yes || echo no)"
check "the shipped list holds the US EV6 260903 build (from its map)" "1" "$(. ./lib.sh; echo "$GEAR_BUILDS" | grep -c fd4b72063da9bbd799b4cbe14319468b)"
rm -rf "$T/gb"
# gear_gate: an install or uninstall only starts in P (a running hmgapid's reading); with no
# reading, a warning and on
printf '#!/bin/sh\n[ "$*" = "vehicle gear.park" ] || exit 2\ncat "%s/gear.out" 2>/dev/null || { echo "the vehicle service isn'"'"'t running (yet)"; exit 69; }\n' "$T" > "$T/gear-hmgapid"
chmod +x "$T/gear-hmgapid"
G() { set +e; out=$(env ROOT="$T" LOG="$T/gear.log" HMGAPI_HMGAPID="$T/gear-hmgapid" $SH -c ". $PWD/lib.sh; gear_gate 'the install'; echo went on" 2>&1); rc=$?; set -e; }
echo "gear.park 1" > "$T/gear.out"; G
check "gear_gate: in P: on, the owner told to stay in P" "0|in P: keep the car in P until the install is done
went on" "$rc|$out"
echo "gear.park 0" > "$T/gear.out"; G
check "gear_gate: not in P: stops with 75, before anything" "75|0" "$rc|$(echo "$out" | grep -c 'went on')"
check "... says why" "1" "$(echo "$out" | grep -c "FAIL: the car isn't in P, and the install only starts in P")"
set +e; out=$(env ROOT="$T" LOG="$T/gear.log" HMGAPI_HMGAPID="$T/gear-hmgapid" $SH -c ". $PWD/lib.sh; gear_gate 'the uninstall' warn; echo went on" 2>&1); rc=$?; set -e
check "gear_gate warn (the uninstall, back to stock): not in P: a warning, and on" "0|1|1" "$rc|$(echo "$out" | grep -c "^warning: the car doesn't read as in P; going on, since the uninstall goes back to stock")|$(echo "$out" | grep -c 'went on')"
echo "gear.park -" > "$T/gear.out"; G
check "gear_gate: the car didn't answer: a warning, and on" "0|1|1" "$rc|$(echo "$out" | grep -c '^warning: the gear can')|$(echo "$out" | grep -c 'went on')"
rm -f "$T/gear.out"; G
check "gear_gate: no vehicle service: a warning, and on" "0|1" "$rc|$(echo "$out" | grep -c 'went on')"
set +e; out=$(env ROOT="$T" LOG="$T/gear.log" HMGAPI_HMGAPID="$T/missing" $SH -c ". $PWD/lib.sh; gear_gate 'the install'; echo went on" 2>&1); rc=$?; set -e
check "gear_gate: no hmgapid (a first install): a warning, and on" "0|1" "$rc|$(echo "$out" | grep -c 'went on')"
check "... in install.log too" "yes" "$(grep -q 'keep it in P until the install is done' "$T/gear.log" && echo yes || echo no)"
# no answer from hmgapid: the car's own system service, read straight (stock_gear_park, #489;
# a stand-in here: it prints 1, 0, or nothing)
S() { set +e; out=$(env ROOT="$T" LOG="$T/gear.log" HMGAPI_HMGAPID="$1" $SH -c ". $PWD/lib.sh; stock_gear_park() { printf '%s' '$2'; }; gear_gate 'the install'; echo went on" 2>&1); rc=$?; set -e; }
S "$T/missing" 0
check "gear_gate: no hmgapid, the car's service says not in P: stops with 75" "75|0" "$rc|$(echo "$out" | grep -c 'went on')"
S "$T/missing" 1
check "gear_gate: no hmgapid, the car's service says P: on" "0|1|1" "$rc|$(echo "$out" | grep -c '^in P: keep the car in P')|$(echo "$out" | grep -c 'went on')"
S "$T/missing" ""
check "gear_gate: neither answers: a warning, and on" "0|1|1" "$rc|$(echo "$out" | grep -c '^warning: the gear can')|$(echo "$out" | grep -c 'went on')"
echo "gear.park 1" > "$T/gear.out"; S "$T/gear-hmgapid" 0
check "gear_gate: hmgapid's reading first (the car's service not asked)" "0|1" "$rc|$(echo "$out" | grep -c 'went on')"
set +e; out=$(env ROOT="$T" LOG="$T/gear.log" $SH -c ". $PWD/lib.sh; gear_gate 'the install'; echo went on" 2>&1); rc=$?; set -e
check "gear_gate: off-car with no stand-in: no check" "0|went on" "$rc|$out"

# nemesis_installed / hmgapi_on_unit (lib.sh): the 2.0 install gate's two questions
NI() { env ROOT="$T/ni" $SH -c ". $PWD/lib.sh; $1 && echo yes || echo no"; }
rm -rf "$T/ni"; mkdir -p "$T/ni/system/bin" "$T/ni/system/xbin" "$T/ni/system/app" "$T/ni/data/hmgapi"
printf '\177ELFstock' > "$T/ni/system/bin/app_process"
check "gate: a stock unit: no NEMESIS, no HMG-API" "no no" "$(NI nemesis_installed) $(NI hmgapi_on_unit)"
: > "$T/ni/system/xbin/nemesis"
check "gate: NEMESIS's binary: installed" "yes" "$(NI nemesis_installed)"
check "... the stop says to uninstall NEMESIS with its Manager first" "yes" "$(NI nemesis_stop | grep -q 'uninstall NEMESIS first with NEMESIS Manager (Wipe NEMESIS)' && echo yes)"
rm "$T/ni/system/xbin/nemesis"; : > "$T/ni/system/app/NEMESIS.apk"
check "gate: NEMESIS's app: installed" "yes" "$(NI nemesis_installed)"
rm "$T/ni/system/app/NEMESIS.apk"
mv "$T/ni/system/bin/app_process" "$T/ni/system/bin/app_process.real"
printf '#!/system/bin/sh\n# NEMESIS LivePatch\nexec /system/bin/app_process.real "$@"\n' > "$T/ni/system/bin/app_process"
check "gate: NEMESIS's LivePatch script at app_process: installed" "yes" "$(NI nemesis_installed)"
check "... the stop names the leftover script, not NEMESIS" "yes no" "$(NI nemesis_stop | grep -q 'LivePatch script is still at /system/bin/app_process' && echo yes) $(NI nemesis_stop | grep -q 'NEMESIS is installed' && echo yes || echo no)"
check "... HMG-API not on it (stock .real)" "no" "$(NI hmgapi_on_unit)"
printf '\177ELFwrapper app_process.hmgapi-stock' > "$T/ni/system/bin/app_process.real"
check "gate: HMG-API's wrapper in .real, its stock copy gone (#397, before the restart): HMG-API on the unit" "yes" "$(NI hmgapi_on_unit)"
printf '\177ELFstock' > "$T/ni/system/bin/app_process.real"; : > "$T/ni/data/hmgapi/installed.txt"
check "gate: HMG-API's install record: on the unit" "yes" "$(NI hmgapi_on_unit)"
mkdir -p "$T/ni/data/local/tmp/nemesis"; : > "$T/ni/data/local/tmp/nemesis/nemesis"
rm -f "$T/ni/system/bin/app_process" "$T/ni/data/hmgapi/installed.txt"; mv "$T/ni/system/bin/app_process.real" "$T/ni/system/bin/app_process"
check "gate: only the factory slot's file (/data/local/tmp/nemesis): not NEMESIS" "no" "$(NI nemesis_installed)"

# after-nemesis.sh: HMG-API's own state, checked once after NEMESIS was removed
AN=$T/an; AD=$AN/data/hmgapi
an_setup() {
    rm -rf "$AN"; mkdir -p "$AN/system/bin" "$AN/system/xbin" "$AN/system/app" "$AN/system/lib" "$AN/system/framework" "$AN/system/etc" "$AD/state" "$AD/hook" "$AN/bin"
    cp lib.sh after-nemesis.sh "$AD/"
    printf '\177ELFstock' > "$AN/system/bin/app_process.hmgapi-stock"
    echo "$(md5sum < "$AN/system/bin/app_process.hmgapi-stock" | cut -c1-32) test stock build" > "$AD/stock.txt"
    printf '\177ELFwrapper app_process.hmgapi-stock' > "$AN/system/bin/app_process"
    for f in bin/hmgapid bin/lpatch lib/libhmgapi_hook.so framework/hmgapi-hook.jar; do echo "$f" > "$AN/system/$f"; done
    { echo "version 2.0.0"; for f in /system/bin/hmgapid /system/bin/lpatch /system/lib/libhmgapi_hook.so /system/framework/hmgapi-hook.jar; do echo "file $(md5sum < "$AN$f" | cut -c1-32) $f"; done
      echo "file $(md5sum < "$AN/system/bin/app_process" | cut -c1-32) /system/bin/app_process"; } > "$AD/installed.txt"
    for f in install-recovery.sh qb_runtime.sh; do printf '#!/system/bin/sh\n# HMGAPI_HOOK begin\n# HMGAPI_HOOK end\n' > "$AN/system/etc/$f"; done
    : > "$AD/hook/enable"
    printf '#!/bin/sh\necho Permissive\n' > "$AN/bin/getenforce"; chmod +x "$AN/bin/getenforce"
    cp "$T/bin/md5" "$AN/bin/md5"   # the unit's md5
}
AR() { env ROOT="$AN" PATH="$AN/bin:$PATH" $SH "$AD/after-nemesis.sh" > /dev/null 2>&1; }
ao() { cat "$AD/public/after-nemesis" 2>/dev/null; }
an_setup; : > "$AN/system/xbin/nemesis"
AR
check "after-nemesis: NEMESIS still there: remembered, nothing checked" "yes no" "$([ -f "$AD/state/nemesis.seen" ] && echo yes) $([ -f "$AD/public/after-nemesis" ] && echo yes || echo no)"
rm "$AN/system/xbin/nemesis"; AR
check "... NEMESIS gone: everything checks out" "result ok" "$(ao | grep '^result')"
check "... each check listed (wrapper, stock copy, 2 boot lines, files, hooks)" "6" "$(ao | grep -c '^ok ')"
check "... the app can read it" "-rw-r--r--" "$(ls -l "$AD/public/after-nemesis" | cut -c1-10)"
check "... and it runs no more (the mark gone)" "no" "$([ -f "$AD/state/nemesis.seen" ] && echo yes || echo no)"
check "... the result in install.log" "yes" "$(grep -q 'after NEMESIS: ok' "$AD/install.log" && echo yes)"
an_setup; AR
check "after-nemesis: never had NEMESIS: nothing" "no" "$([ -f "$AD/public/after-nemesis" ] && echo yes || echo no)"
# NEMESIS's LivePatch script left at app_process, HMG-API's wrapper in .real
an_setup; : > "$AD/state/nemesis.seen"
mv "$AN/system/bin/app_process" "$AN/system/bin/app_process.real"
printf '#!/system/bin/sh\n# NEMESIS LivePatch\nexec /system/bin/app_process.real "$@"\n' > "$AN/system/bin/app_process"
AR
check "after-nemesis: a LivePatch script left: a leftover, named, not touched" "result leftovers|yes|yes" "$(ao | grep '^result')|$(ao | grep -q "^leftover NEMESIS's LivePatch script is still at /system/bin/app_process" && echo yes)|$(grep -q 'NEMESIS LivePatch' "$AN/system/bin/app_process" && echo yes)"
check "... the wrapper found in .real" "yes" "$(ao | grep -q '^ok app_process: HMG-API.s wrapper (/system/bin/app_process.real)' && echo yes)"
check "... checked again at the next start, so removing it clears the notice" "yes yes" "$([ -f "$AD/state/nemesis.seen" ] && echo yes || echo no) $([ -f "$AD/public/after-nemesis" ] && echo yes || echo no)"
w1=$(ao | grep '^when'); sleep 1; AR
check "... the same findings at the next start: the file as it was (a hidden notice stays hidden)" "$w1" "$(ao | grep '^when')"
mv "$AN/system/bin/app_process.real" "$AN/system/bin/app_process"; AR
check "... the script removed: ok now, a new notice, and it runs no more" "result ok|yes|no" "$(ao | grep '^result')|$([ "$(ao | grep '^when')" != "$w1" ] && echo yes)|$([ -f "$AD/state/nemesis.seen" ] && echo yes || echo no)"
# HMG-API's own state not right: each named
an_setup; : > "$AD/state/nemesis.seen"
printf '#!/system/bin/sh\nnemesis watchdog\n' > "$AN/system/etc/install-recovery.sh"
echo changed > "$AN/system/bin/hmgapid"; rm -f "$AD/hook/enable"
printf '\177ELFother' > "$AN/system/bin/app_process.hmgapi-stock"
AR
check "after-nemesis: boot line gone, a file changed, hooks off, stock copy unknown: 4 problems" "4" "$(ao | grep -c '^problem ')"
check "... the boot script named" "yes" "$(ao | grep -q "^problem HMG-API's boot line is missing from /system/etc/install-recovery.sh" && echo yes)"
check "... the changed file named" "yes" "$(ao | grep -q '^problem changed or missing since HMG-API installed them: /system/bin/hmgapid\.' && echo yes)"
check "... NEMESIS's own lines: a note (they do nothing now)" "yes" "$(ao | grep -q "^note NEMESIS's lines are still in /system/etc/install-recovery.sh" && echo yes)"
check "... HMG-API's own state not right: checked again at the next start" "yes" "$([ -f "$AD/state/nemesis.seen" ] && echo yes)"
# hook/disable (an uninstall that didn't finish leaves it): a problem, named as what it is
an_setup; : > "$AD/state/nemesis.seen"; : > "$AD/hook/disable"
AR
check "after-nemesis: hook/disable there: a problem, result problems" "result problems|yes|1" "$(ao | grep '^result')|$(ao | grep -q "^problem hooks are off: /data/hmgapi/hook/disable is there (an uninstall that didn't finish" && echo yes)|$(ao | grep -c '^problem ')"
check "... checked again" "yes" "$([ -f "$AD/state/nemesis.seen" ] && echo yes || echo no)"
rm -f "$AD/hook/disable"
# the boot guard tripped (#429: hook/tripped, hook/enable kept): never "hooks on"
an_setup; : > "$AD/state/nemesis.seen"; echo "row 6 2" > "$AD/hook/tripped"
AR
check "after-nemesis: a tripped boot guard: a problem, not hooks on" "result problems|yes|no" "$(ao | grep '^result')|$(ao | grep -q '^problem hooks are off: the boot guard turned them off' && echo yes)|$(ao | grep -q '^ok hooks on' && echo yes || echo no)"
check "... checked again, so the reset clears it" "yes" "$([ -f "$AD/state/nemesis.seen" ] && echo yes || echo no)"
rm -f "$AD/hook/tripped"; AR
check "... reset: hooks on, result ok" "result ok|yes" "$(ao | grep '^result')|$(ao | grep -q '^ok hooks on' && echo yes)"
# harmless leftovers and SELinux: notes, still ok
an_setup; : > "$AD/state/nemesis.seen"; mkdir -p "$AN/data/nemesis"; echo '# NEMESIS_QB_HOOK' >> "$AN/system/etc/qb_runtime.sh"
printf '#!/bin/sh\necho Enforcing\n' > "$AN/bin/getenforce"
AR
check "after-nemesis: /data/nemesis, NEMESIS's qb hook, Enforcing: notes, result ok" "result ok 3" "$(ao | grep '^result') $(ao | grep -c '^note ')"

# progress (lib.sh): the file the HMG-API app's progress screen reads, and when the screen is started
PR=$T/pr; rm -rf "$PR"; mkdir -p "$PR/bin" "$PR/root/data/hmgapi"
PF=$PR/root/data/hmgapi/public/progress
# stand-ins: getprop (Android up?), service (the stock gear reading), am (calls logged), hmgapid (its gear reading)
mkstub() { printf '#!/bin/sh\n%s\n' "$2" > "$PR/bin/$1"; chmod +x "$PR/bin/$1"; }
mkstub getprop 'cat '"$PR"'/boot 2>/dev/null'
mkstub service 'cat '"$PR"'/gear 2>/dev/null'
mkstub am 'echo "am $*" >> '"$PR"'/am.log'
mkstub md5 '[ -f "$1" ] || exit 1; set -- $(md5sum "$1"); echo "$1 $2"'
# a framework whose gear transaction is checked (lib.sh GEAR_BUILDS): the stock reading is asked
mkdir -p "$PR/root/system/framework"; echo "a checked build's framework" > "$PR/root/system/framework/automotive.odex"
PRGEAR=$(md5sum < "$PR/root/system/framework/automotive.odex" | cut -c1-32)
PG() { env ROOT="$PR/root" LOG="$PR/log" HMGAPI_TEST_SHOW=1 HMGAPI_SOURCE=usb VERSION=2.0.0 GEAR_BUILDS="$PRGEAR" PATH="$PR/bin:$PATH" D="$PR/root/data/hmgapi" \
       $SH -c ". $PWD/lib.sh; D=$PR/root/data/hmgapi; $*" > /dev/null 2>&1; }
val() { while IFS='=' read -r k v; do [ "$k" = "$1" ] && { echo "$v"; return; }; done < "$PF"; }
echo 1 > "$PR/boot"; echo "Result: Parcel(00000000 00000001   '........')" > "$PR/gear"; mkdir -p "$PR/root/data/data/hmgapi.app"
PG 'progress_begin install 6; progress 2 "Saving stock copies"'
check "progress: begun, at step 2 of 6" "install 2 6 running Saving stock copies usb 2.0.0" "$(val op) $(val step) $(val steps) $(val state) $(val text) $(val source) $(val version)"
mode() { set -- $(ls -ld "$1"); echo "${1%[.+@]}"; }   # not stat -c: macOS
check "... the app can read it (public 755, the file 644, /data/hmgapi 711)" "drwxr-xr-x -rw-r--r-- drwx--x--x" "$(mode "${PF%/*}") $(mode "$PF") $(mode "$PR/root/data/hmgapi")"
check "... Android up, the app there, in P: the screen started" "am start -n hmgapi.app/.ProgressActivity|1" "$(cat "$PR/am.log" | tr '\n' '|')$(val shown)"
check "... each step logged" "[2/6] Saving stock copies" "$(grep '^\[' "$PR/log")"
PG 'progress_begin install 6; progress 6 "Installing the app"; progress_end done "HMG-API 2.0.0 installed." auto'
check "progress_end done: the last step, the result and who restarts" "6 done HMG-API 2.0.0 installed. auto" "$(val step) $(val state) $(val result) $(val restart)"
PG 'progress_begin update 6; progress 3 "Putting files"; fail "can'"'"'t remount /system rw"' || true
check "fail(): the screen says failed, with the reason, at the step it was" "update failed can't remount /system rw 3" "$(val op) $(val state) $(val result) $(val step)"
: > "$PR/am.log"; echo "Result: Parcel(00000000 00000000   '........')" > "$PR/gear"
PG 'progress_begin install 6'
check "not in P (the stock reading): the screen isn't started" "|" "$(cat "$PR/am.log")|$(val shown)"
check "... and the log says why" "yes" "$(grep -q "not shown (the car isn't in P" "$PR/log" && echo yes)"
: > "$PR/gear"; mkdir -p "$PR/root/system/bin"
printf '#!/bin/sh\necho "gear.park 1"\n' > "$PR/root/system/bin/hmgapid"; chmod +x "$PR/root/system/bin/hmgapid"
PG 'progress_begin install 6'
check "no stock reading, HMG-API's says P: started" "yes" "$(grep -q ProgressActivity "$PR/am.log" && echo yes)"
: > "$PR/am.log"; printf '#!/bin/sh\necho "gear.park 0"\n' > "$PR/root/system/bin/hmgapid"
PG 'progress_begin install 6'
check "no stock reading, HMG-API's says not P: not started" "" "$(cat "$PR/am.log")"
rm "$PR/root/system/bin/hmgapid"
PG 'progress_begin install 6'
check "no reading at all: never taken for P, not started" "" "$(cat "$PR/am.log")"
echo "Result: Parcel(00000000 00000001   '........')" > "$PR/gear"; echo 0 > "$PR/boot"
PG 'progress_begin install 6'
check "Android not up: not started" "" "$(cat "$PR/am.log")"
echo 1 > "$PR/boot"; rmdir "$PR/root/data/data/hmgapi.app"
PG 'progress_begin install 6'
check "the app not installed yet (a first install): not started" "" "$(cat "$PR/am.log")"
mkdir -p "$PR/root/data/data/hmgapi.app"
PG 'progress_begin install 6; progress_show'
check "... progress_show once it is (after the app install): started" "yes" "$(grep -q ProgressActivity "$PR/am.log" && echo yes)"

# boot.sh: an apply that was cut off (or a trial) is rolled back, then one restart, in the
# background once the car is parked (never holding the boot). A recover that fails part-way
# keeps its journal, so restarting on it would loop.
mkdir -p "$T/system/bin" "$D/public"
cat > "$T/system/bin/hmgapid" <<EOF
#!/bin/sh
echo "\$*" >> "$T/hmgapid.calls"
case "\$1" in
    vehicle) cat "$T/vehicle.out" 2>/dev/null || echo "the vehicle service isn't running (yet)"; exit 0 ;;
    reboot) exit \$(cat "$T/reboot.rc" 2>/dev/null || echo 0) ;;
esac
[ "\$1 \$2" = "engine recover" ] || exit 0
cat "$T/recover.out"
exit \$(cat "$T/recover.rc")
EOF
chmod +x "$T/system/bin/hmgapid"
# the car: gear.park, power, parked (what hmgapid's vehicle reading answers)
car() { printf 'gear.park %s\npower %s\nparked %s\n' "$1" "$2" "$3" > "$T/vehicle.out"; }
BOOT() { rm -f "$T/hmgapid.calls"; : > "$D/state/journal.json"; printf '%s\n' "$1" > "$T/recover.out"; echo "$2" > "$T/recover.rc"
         env ROOT="$T" HMGAPI_PARK_POLL=1 HMGAPI_PARK_TRIES=${TRIES:-60} HMGAPI_PARK_HOLD=${HOLD:-120} $SH "$PWD/boot.sh" > "$T/boot.out" 2>&1; }
calls() { [ ! -f "$T/hmgapid.calls" ] || tr '\n' '|' < "$T/hmgapid.calls"; }
# the calls but the readings
once() { [ ! -f "$T/hmgapid.calls" ] || grep -v '^vehicle' "$T/hmgapid.calls" | tr '\n' '|'; }
# until the background wait has restarted or given up (15 s at most)
settled() {
    i=0
    while [ $i -lt 30 ]; do
        grep -q 'restarting$' "$T/boot.out" 2>/dev/null && grep -q '^reboot' "$T/hmgapid.calls" 2>/dev/null && return
        grep -q 'not restarting' "$T/boot.out" 2>/dev/null && return
        sleep 0.5; i=$((i + 1))
    done
}

car 1 logic_on 0
BOOT "rolled back /system/app/A.apk
unfinished apply rolled back" 0
settled
check "boot: an unfinished apply rolled back: one restart, with the car off in P" "engine recover|reboot|" "$(once)"
check "... after reading the car" "vehicle gear.park power parked" "$(grep -m1 '^vehicle' "$T/hmgapid.calls")"
check "... the app told a restart is coming" "yes" "$([ -f "$D/public/restart-needed" ] && echo yes || echo no)"
BOOT "trial undone" 0
settled
check "boot: a waiting trial undone: one restart" "engine recover|reboot|" "$(once)"

# driving (not in P): boot.sh ends at once, and the restart waits
car 0 on 0
t0=$(date +%s)
BOOT "unfinished apply rolled back" 0
check "boot: driving: boot.sh doesn't wait for the car" "yes" "$([ $(( $(date +%s) - t0 )) -lt 3 ] && echo yes || echo no)"
sleep 2
check "... no restart while not in P" "engine recover|" "$(once)"
# just switched on, in P: the driver may reverse next, so still no restart
car 1 on 0
sleep 2
check "... none in P with the car on either" "engine recover|" "$(once)"
car 1 on 1
settled
check "... the restart once HMG-API's parked state is on" "engine recover|reboot|" "$(once)"

# hmgapid refuses (shifted out of P in between): waits again, then restarts
car 1 logic_on 0
echo 75 > "$T/reboot.rc"
BOOT "unfinished apply rolled back" 0
i=0; while [ $i -lt 20 ] && ! grep -q "didn't restart" "$T/boot.out"; do sleep 0.5; i=$((i + 1)); done
echo 0 > "$T/reboot.rc"
i=0; while [ $i -lt 20 ] && [ "$(grep -c '^reboot' "$T/hmgapid.calls")" -lt 2 ]; do sleep 0.5; i=$((i + 1)); done
check "boot: hmgapid's reboot refused: tried again" "2" "$(grep -c '^reboot' "$T/hmgapid.calls")"
sleep 1

# no power status: in P for HMGAPI_PARK_HOLD seconds in a row
car 1 - 0
HOLD=2 BOOT "unfinished apply rolled back" 0
settled
check "boot: no power status: a restart once in P for a while" "engine recover|reboot|" "$(once)"

# no gear reading at all: no restart, and the app asks the owner
rm -f "$T/vehicle.out"
TRIES=2 BOOT "unfinished apply rolled back" 0
settled
check "boot: no gear reading: no restart" "engine recover|" "$(once)"
check "... the notice left for the app" "1" "$(grep -c 'left to the owner' "$D/public/restart-needed" 2>/dev/null)"
rm -f "$D/state/journal.json"
env ROOT="$T" $SH "$PWD/boot.sh" > /dev/null 2>&1
check "... gone at the next start" "no" "$([ -f "$D/public/restart-needed" ] && echo yes || echo no)"

BOOT "nothing to recover" 0
check "boot: nothing rolled back: no restart" "engine recover|" "$(once)"
BOOT "rolled back /system/app/A.apk
engine error: java.io.IOException: No space left on device" 1
check "boot: recover failed part-way (journal kept): no restart, or it would restart at every start" "engine recover|" "$(once)"
check "... and boot.log says so" "1" "$(grep -c "recover didn't finish" "$T/boot.out")"
rm -f "$D/state/journal.json"; rm -f "$T/hmgapid.calls"
env ROOT="$T" $SH "$PWD/boot.sh" > /dev/null 2>&1; wait
check "boot: no journal: recover isn't run" "" "$(calls)"
# apps an apply stopped and never started again (a power cut mid-apply): once Android is up, release-held
mkdir -p "$T/fakebin"; printf '#!/bin/sh\necho 1\n' > "$T/fakebin/getprop"; chmod +x "$T/fakebin/getprop"
echo com.example.gpm > "$D/state/held.txt"; rm -f "$T/hmgapid.calls"
env ROOT="$T" PATH="$T/fakebin:$PATH" $SH "$PWD/boot.sh" > /dev/null 2>&1
n=0; until grep -q release-held "$T/hmgapid.calls" 2>/dev/null || [ $n -ge 50 ]; do sleep 0.1; n=$((n + 1)); done
check "boot: apps left held: engine release-held once Android is up (no recover without a journal)" "engine release-held|" "$(calls)"
rm -f "$D/state/held.txt"
# an install cut off (a power cut): its progress file still says running
mkdir -p "$D/public"
pg() { printf 'op=install\nversion=2.0.0\nstep=3\nsteps=6\ntext=Putting files on /system\nstate=%s\nresult=\nrestart=no\nsource=usb\npid=4242\nshown=1\n' "$1" > "$D/public/progress"; }
pgb() { printf 'op=install\nstep=3\ntext=Put \\back a\\c b=c\nstate=running\nresult=\nrestart=owner\n' > "$D/public/progress"; }
pgv() { while IFS='=' read -r k v; do [ "$k" = "$1" ] && echo "$v"; done < "$D/public/progress"; }
pg running; env ROOT="$T" $SH "$PWD/boot.sh" > "$T/boot.out" 2>&1
check "boot: a progress file left running by a cut-off install: marked failed" "failed no" "$(pgv state) $(pgv restart)"
check "... saying it was cut off, run it again" "yes" "$(pgv result | grep -q 'cut off before it finished' && echo yes)"
check "... the step it stopped at kept for the screen" "3 Putting files on /system" "$(pgv step) $(pgv text)"
check "... readable by the app" "-rw-r--r--" "$(ls -l "$D/public/progress" | cut -c1-10)"
pg done; env ROOT="$T" $SH "$PWD/boot.sh" > /dev/null 2>&1
check "boot: a finished one is left alone" "done" "$(pgv state)"
pgb; env ROOT="$T" $SH "$PWD/boot.sh" > /dev/null 2>&1
# grep -F -x reads the file itself: echo (pgv, check's own output) would expand the backslashes in dash
check "boot: the lines it doesn't change come through byte for byte (backslashes, a second =)" "1 failed no" \
    "$(grep -c -F -x 'text=Put \back a\c b=c' "$D/public/progress") $(pgv state) $(pgv restart)"
check "... one line per key, nothing left beside it" "1 1 1 no" "$(grep -c '^state=' "$D/public/progress") $(grep -c '^result=' "$D/public/progress") $(grep -c '^restart=' "$D/public/progress") $([ -e "$D/public/progress.new" ] && echo yes || echo no)"
# the install lock, without /proc: a lock being taken (no pid yet) is left alone; one whose
# holder is gone (no such pid) doesn't keep a stale file running
mkdir -p "$T/dev/.hmgapi-install"
pg running; env ROOT="$T" $SH "$PWD/boot.sh" > /dev/null 2>&1
check "boot: the install lock being taken (no pid yet): left running" "running" "$(pgv state)"
echo 999999999 > "$T/dev/.hmgapi-install/pid"
env ROOT="$T" $SH "$PWD/boot.sh" > /dev/null 2>&1
check "boot: a lock whose holder is gone: marked failed" "failed" "$(pgv state)"
rm -rf "$T/dev/.hmgapi-install"
if [ -d /proc/$$ ]; then
    sh -c 'sleep 30; :' x-install.sh & HOLDER=$!
    mkdir -p "$T/dev/.hmgapi-install"; echo $HOLDER > "$T/dev/.hmgapi-install/pid"
    pg running; env ROOT="$T" $SH "$PWD/boot.sh" > /dev/null 2>&1
    check "boot: one that holds the install lock right now: left running" "running" "$(pgv state)"
    kill $HOLDER; wait $HOLDER 2>/dev/null || :; rm -rf "$T/dev/.hmgapi-install"
else
    echo "skip  boot: a progress file whose install is running (no /proc here)"
fi
rm -f "$D/public/progress"


# boot.sh, once after an install: opens the app (open.sh) when Android is up, the app is
# installed and, with a gear reading, the car is in P. Then never again.
mkdir -p "$T/bin"
cat > "$T/bin/getprop" <<EOF
#!/bin/sh
cat "$T/boot_completed" 2>/dev/null
EOF
chmod +x "$T/bin/getprop"
cat > "$T/system/bin/hmgapid" <<EOF
#!/bin/sh
echo "\$*" >> "$T/hmgapid.calls"
[ "\$1 \$2" = "vehicle gear.park" ] && cat "$T/gear" 2>/dev/null
exit 0
EOF
echo 'echo opened >> "$ROOT/opened"' > "$D/open.sh"
# boot.sh leaves the job running: wait for its last line (opened, or given up), or 30 s with no flag
OB() {
    rm -f "$T/opened" "$D/open-once.log"
    env PATH="$T/bin:$PATH" ROOT="$T" HMGAPI_TEST_STEP=0.1 HMGAPI_TEST_TRIES=${1:-20} HMGAPI_TEST_SETTLE=${SETTLE:-0} $SH "$PWD/boot.sh" > /dev/null 2>&1; wait
    [ -f "$D/state/open-once" ] || return 0
    i=0; while [ $i -lt 300 ] && ! grep -q -e "open-once: opened" -e "next start" "$D/open-once.log" 2>/dev/null; do sleep 0.1; i=$((i + 1)); done
    sleep 0.3
}
opened() { [ -f "$T/opened" ] && wc -l < "$T/opened" | tr -d ' ' || echo 0; }
echo 1 > "$T/boot_completed"; rm -f "$T/gear"
: > "$D/state/open-once"; OB 10
check "open-once: Android up, no gear reading at all: not opened (never taken for P)" "0 yes" "$(opened) $([ -f "$D/state/open-once" ] && echo yes || echo no)"
# the car's own system service (lib.sh stock_gear_park, #489) when the vehicle service gives nothing
cp "$D/lib.sh" "$T/lib.keep" 2>/dev/null || true
printf 'stock_gear_park() { cat %s/stockgear 2>/dev/null; }\n' "$T" > "$D/lib.sh"
echo 0 > "$T/stockgear"; OB 10
check "open-once: no vehicle reading, the car's service says not in P: not opened" "0" "$(opened)"
echo 1 > "$T/stockgear"; OB
check "open-once: no vehicle reading, the car's service says P: opened" "1" "$(opened)"
check "... once: the flag is gone" "no" "$([ -f "$D/state/open-once" ] && echo yes || echo no)"
OB
check "... and not at the next start" "0" "$(opened)"
: > "$D/state/open-once"; echo "gear.park 0" > "$T/gear"; echo 1 > "$T/stockgear"; OB 10
check "open-once: the vehicle service says not in P: not opened, whatever the other says" "0" "$(opened)"
rm -f "$T/stockgear" "$D/lib.sh" "$D/state/open-once"; [ -f "$T/lib.keep" ] && mv "$T/lib.keep" "$D/lib.sh"; rm -f "$T/gear"
: > "$D/state/open-once"; echo "gear.park 0" > "$T/gear"; OB 10
check "open-once: not in P: not opened" "0" "$(opened)"
check "... the flag kept for the next start" "yes" "$([ -f "$D/state/open-once" ] && echo yes || echo no)"
echo "gear.park 1" > "$T/gear"; OB
check "open-once: in P: opened" "1" "$(opened)"
: > "$D/state/open-once"; rm -f "$T/gear"; echo 0 > "$T/boot_completed"; OB 10
check "open-once: Android not up: not opened, kept" "0 yes" "$(opened) $([ -f "$D/state/open-once" ] && echo yes || echo no)"
echo 1 > "$T/boot_completed"; mkdir -p "$D/public"; : > "$D/public/HmgApi.apk"; OB 10
check "open-once: the app's own install still waiting: not opened" "0" "$(opened)"
rm -f "$D/public/HmgApi.apk" "$D/state/open-once"
# P when Android and the app are ready, out of P before the 20 s are up: P is checked after
# the wait, right before opening, so the app doesn't open over a moving car
: > "$D/state/open-once"; echo "gear.park 1" > "$T/gear"
( sleep 0.5; echo "gear.park 0" > "$T/gear" ) & SETTLE=2 OB 10; wait
check "open-once: in P at first, out of P during the 20 s wait: not opened" "0" "$(opened)"
check "... the flag kept" "yes" "$([ -f "$D/state/open-once" ] && echo yes || echo no)"
# open.sh fails (am start refused, the app not installable): the flag stays for the next start
echo "gear.park 1" > "$T/gear"; mv "$D/open.sh" "$T/open.keep"; echo 'echo tried >> "$ROOT/tried"; exit 1' > "$D/open.sh"
rm -f "$T/tried"; OB 10
check "open-once: open.sh fails: the flag kept for the next start" "1 yes" "$(cat "$T/tried" 2>/dev/null | wc -l | tr -d ' ') $([ -f "$D/state/open-once" ] && echo yes || echo no)"
check "... and the log says so" "1" "$(grep -c 'open.sh failed' "$D/open-once.log")"
mv "$T/open.keep" "$D/open.sh"; rm -f "$D/state/open-once" "$T/gear" "$T/tried"
# Recovery media may replace the on-unit uninstaller only at equal/newer
# precedence. An unknown recorded or payload version keeps the on-unit script.
mkdir -p "$T/payload"
: > "$T/on-unit-uninstall.sh"
while read pv iv expected; do
    echo "$pv" > "$T/payload/VERSION"
    echo "version $iv" > "$T/installed.txt"
    got=no
    if L payload_uninstaller_ok "$T/payload" "$T/installed.txt" "$T/on-unit-uninstall.sh"; then got=yes; fi
    check "payload $pv vs installed $iv: use payload" "$expected" "$got"
done <<'VERSIONS'
1.1.0 1.1.0 yes
1.1.0 1.1.1 no
1.1.1 1.1.0 yes
1.1.0 2.0.0 no
2.0.0 1.9.9 yes
1.10.0 1.9.0 yes
1.1.10 1.1.9 yes
1.1.0 1.1.0-rc.10 yes
1.1.0-rc.10 1.1.0 no
1.1.0-rc.9 1.1.0-rc.10 no
1.1.0-rc.10 1.1.0-rc.9 yes
1.1.0-beta.2 1.1.0-alpha.99 yes
1.1.0-beta.2 1.1.0-rc.1 no
1.1.0+build.1 1.1.0+build.2 yes
1.1.0-test.1 1.1.0 no
1.1.0 1.1.0-test.1 no
1.1.0-rc.01 1.1.0-rc.1 no
9999999999.0.0 1.1.0 no
1.1 1.1.0 no
VERSIONS
rm "$T/payload/VERSION"
got=no
if L payload_uninstaller_ok "$T/payload" "$T/installed.txt" "$T/on-unit-uninstall.sh"; then got=yes; fi
check "missing payload version: keep on-unit uninstaller" no "$got"
rm "$T/on-unit-uninstall.sh"
got=no
if L payload_uninstaller_ok "$T/payload" "$T/installed.txt" "$T/on-unit-uninstall.sh"; then got=yes; fi
check "missing on-unit uninstaller: allow recovery without version comparison" yes "$got"
exit $fail
