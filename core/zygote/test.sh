#!/bin/sh
# Off-car test of the zygote wrapper under qemu-arm (binfmt): argument passthrough,
# the preload switch and the boot guard (counting, its watcher, failing closed).
set -e
cd "$(dirname "$0")"
T=$(mktemp -d)
trap 'rm -rf "$T"' EXIT
# The stock app_process stand-in. As the "zygote" (the wrapper execs it, so it keeps the
# wrapper's pid, which the watcher watches) it can fork the children the watcher looks for:
#   SS=s      a system_server after s seconds (none: unset)
#   LA=s      then a launcher after s more seconds, living LALIVE seconds (default 30)
#   LALOOP=n  then n launchers in turn, each living 0.3 s (a home screen that crash-loops)
#   STAY=s    the zygote lives s seconds, then exits (crashes)
cat > "$T/stock" <<S
#!/bin/sh
echo "ARGS:\$*"
echo "PRELOAD:\${LD_PRELOAD:-none}"
if [ -n "\$SS" ]; then
    (sleep "\$SS"; exec "$T/system_server" 30) </dev/null >/dev/null 2>&1 &
    if [ -n "\$LA" ]; then (sleep "\$SS"; sleep "\$LA"; exec "$T/launcher" "\${LALIVE:-30}") </dev/null >/dev/null 2>&1 & fi
    if [ -n "\$LALOOP" ]; then sleep "\$SS"; i=0; while [ \$i -lt "\$LALOOP" ]; do "$T/launcher" 0.3; i=\$((i + 1)); done; fi
fi
[ -n "\$STAY" ] && sleep "\$STAY"
exit 0
S
chmod +x "$T/stock"
# system_server and the launcher: a native program named by its path (its cmdline), a child
# of the stand-in; getprop answers what $T/boot_completed holds
printf '#include <stdlib.h>\n#include <time.h>\nint main(int c, char **v) { double s = c > 1 ? atof(v[1]) : 1; struct timespec t = { (time_t)s, (long)((s - (long)s) * 1e9) }; nanosleep(&t, 0); return 0; }\n' > "$T/nap.c"
cc -O2 -o "$T/system_server" "$T/nap.c"
cp "$T/system_server" "$T/launcher"
printf '#!/bin/sh\ncat %s/boot_completed 2>/dev/null || echo\n' "$T" > "$T/getprop"; chmod +x "$T/getprop"
echo 1 > "$T/boot_completed"
: > "$T/lib.so"
mkdir -p "$T/hook"
echo 5e1d0c34-aaaa-4bbb-8ccc-000000000001 > "$T/boot_id"   # one kernel boot, until a test changes it
. ../../tools/env.sh
# the backup stand-in, and both stand-ins' md5s as the known stock builds (the wrapper runs a copy
# stock.txt doesn't know only if it's an ELF binary)
printf '#!/bin/sh\necho "BAK:$*"\n' > "$T/bak.good"; chmod +x "$T/bak.good"
md5() { md5sum < "$1" | cut -c1-32; }
# the watcher's times, in ms: poll 0.2 s, booted after the launcher's 0.6 s, hung with no
# system_server at 1 s, booted without a launcher at 2 s, given up at 3 s, this boot's count reset 3 s after booting.
# The USB build below uses them too, so its watchers never poll the real getprop.
DEFS="-DPOLL_MS=200 -DUP_MS=600 -DHANG_MS=1000 -DNOLAUNCHER_MS=2000 -DGIVEUP_MS=3000 -DSTABLE_MS=3000 \
  -DKMSG=\"$T/kmsg\" -DHOOKDIR=\"$T/hook\" -DHOOKLIB=\"$T/lib.so\" -DHMGAPID=\"$T/hmgapid\" -DBOOTID=\"$T/boot_id\" -DSAFEFILE=\"$T/SAFE\" \
  -DGETPROP=\"$T/getprop\" -DSYSTEM_SERVER=\"$T/system_server\" -DLAUNCHER=\"$T/launcher\""
# shellcheck disable=SC2086
clang $ARM_STATIC $DEFS -DSTOCK="\"$T/stock\"" -DSTOCKBAK="\"$T/bak\"" -DBAKDIRS=0 -DSTOCKSUMS="\"$(md5 "$T/stock"),$(md5 "$T/bak.good")\"" \
  -o "$T/wrap" zygote.c
fail=0
check() {  # name, expected-substring, actual
    case "$3" in *"$2"*) echo "ok    $1" ;; *) echo "FAIL  $1: wanted '$2' in: $3"; fail=1 ;; esac
}
run() { : > "$T/kmsg"; LD_PRELOAD=old.so "$T/wrap" "$@" 2>/dev/null; }
fresh() { rm -f "$T/hook/starts" "$T/hook/boot" "$T/hook/tripped" "$T/hook"/*.tmp "$T/hook/starts.w" "$T/hook/boot.w"; echo 0 > "$T/hook/starts"; }
there() { [ -e "$1" ] && echo yes || echo no; }
id() { echo "5e1d0c34-aaaa-4bbb-8ccc-00000000000$1" > "$T/boot_id"; }

out=$(run -Xzygote /system/bin --zygote --start-system-server)
check "passes arguments" "ARGS:-Xzygote /system/bin --zygote --start-system-server" "$out"
check "no enable file: keeps env" "PRELOAD:old.so" "$out"
check "kernel log line" "hmgapi-hook: zygote, exec $T/stock" "$(cat "$T/kmsg")"

touch "$T/hook/enable"
out=$(run --zygote)
check "enabled: preload set" "PRELOAD:$T/lib.so" "$out"
check "start counter" "1" "$(cat "$T/hook/starts")"
check "log says on" "hooks on, start 1" "$(cat "$T/kmsg")"
check "counters written through .tmp, none left" "no no" "$(there "$T/hook/starts.tmp") $(there "$T/hook/boot.tmp")"

: > "$T/kmsg"; out=$(NO_ADDR_COMPAT_LAYOUT_FIXUP=1 LD_PRELOAD="$T/lib.so" "$T/wrap" --zygote 2>/dev/null)
check "re-exec: preload kept" "PRELOAD:$T/lib.so" "$out"
check "re-exec: not counted" "1" "$(cat "$T/hook/starts")"
check "re-exec: logged" "zygote (re-exec), exec" "$(cat "$T/kmsg")"

# hmgapid: started by every zygote start (not the re-exec, not other app_process runs)
printf '#!/bin/sh\necho "$*" >> %s/hmgapid.ran\n' "$T" > "$T/hmgapid"; chmod +x "$T/hmgapid"
run --zygote >/dev/null; sleep 0.3
check "zygote starts hmgapid boot (the daemon and, once per boot, boot.sh)" "boot" "$(cat "$T/hmgapid.ran" 2>/dev/null)"
check "... and logs it" ", hmgapid, exec" "$(cat "$T/kmsg")"
: > "$T/hmgapid.ran"
NO_ADDR_COMPAT_LAYOUT_FIXUP=1 "$T/wrap" --zygote >/dev/null 2>&1; "$T/wrap" /system/bin com.android.commands.am.Am >/dev/null 2>&1; sleep 0.3
check "re-exec and plain app_process don't" "" "$(cat "$T/hmgapid.ran")"
rm "$T/hmgapid" "$T/hmgapid.ran"

out=$(run /system/bin com.android.commands.am.Am)
check "not zygote: no preload" "PRELOAD:old.so" "$out"

fresh; echo 1 > "$T/hook/starts"; echo "$(cat "$T/boot_id") 1" > "$T/hook/boot"   # one earlier start, in this boot
run --zygote >/dev/null; run --zygote >/dev/null
out=$(run --zygote)
# the first trip: safe mode (no mod loads, none of their services run), HMG-API alone gets a try
check "boot guard after 3 starts: hooks stay on for HMG-API alone" "PRELOAD:$T/lib.so" "$out"
check "... logged: safe mode on" "boot guard (starts=3, this boot 3): safe mode on, hooks on without mods" "$(cat "$T/kmsg")"
check "... the safe mode file says why" "boot guard" "$(cat "$T/SAFE")"
check "... the counters start again, this start the first" "1" "$(cat "$T/hook/starts")"
check "... in this boot too" "$(cat "$T/boot_id") 1" "$(cat "$T/hook/boot")"
run --zygote >/dev/null
check "safe mode: hooks on, logged" "hooks on, start 2 (this boot 2), safe mode: no mods" "$(cat "$T/kmsg")"
run --zygote >/dev/null
out=$(run --zygote)
check "tripping again in safe mode: hooks off" "PRELOAD:old.so" "$out"
check "... logged" "hooks off (boot guard, starts=3, this boot 3; in safe mode)" "$(cat "$T/kmsg")"
check "... and it trips: which limit, the counts" "boot 3 3" "$(cat "$T/hook/tripped" 2>/dev/null)"
check "... the file stays" "boot guard" "$(cat "$T/SAFE")"
fresh; echo owner > "$T/SAFE"
out=$(run --zygote)
check "safe mode by the owner: hooks on (HMG-API's own)" "PRELOAD:$T/lib.so" "$out"
check "... the file untouched" "owner" "$(cat "$T/SAFE")"
rm -f "$T/SAFE"

fresh; touch "$T/hook/disable"
out=$(run --zygote)
check "disable file" "PRELOAD:old.so" "$out"
rm "$T/hook/disable"; rm "$T/lib.so"
out=$(run --zygote)
check "missing lib" "hooks off (no $T/lib.so)" "$(cat "$T/kmsg")"
: > "$T/lib.so"

# ---- the watcher: a start counts until Android booted (system_server, the launcher up
# UP_MS, sys.boot_completed 1); hook/boot stays for the whole kernel boot
fresh
: > "$T/kmsg"; SS=0.1 LA=0.1 STAY=3 LD_PRELOAD=old.so "$T/wrap" --zygote >/dev/null 2>&1 &
zp=$!
sleep 0.4
check "watcher: counted" "1" "$(cat "$T/hook/starts")"
sleep 1.6
check "watcher: reset once Android booted" "0" "$(cat "$T/hook/starts")"
wait $zp
check "watcher: logged" "booted ($T/launcher up 0 s, boot completed)" "$(sed 's/up [0-9]* s/up 0 s/' "$T/kmsg")"
check "watcher: this boot's count kept" "$(cat "$T/boot_id") 1" "$(cat "$T/hook/boot" 2>/dev/null)"

# from here the guard's limits trip it (hooks off) as safe mode is already on: the owner's
echo owner > "$T/SAFE"
# up STABLE_MS after booting: this boot's count goes back to 0 (QuickBoot: one kernel boot can
# last weeks, and crashes days apart mustn't add up); a start that dies before then doesn't
fresh; echo "$(cat "$T/boot_id") 2" > "$T/hook/boot"
: > "$T/kmsg"; SS=0.1 LA=0.1 STAY=8 LD_PRELOAD=old.so "$T/wrap" --zygote >/dev/null 2>&1 &
zp=$!
sleep 2
check "stable: counted in this boot at first" "$(cat "$T/boot_id") 3" "$(cat "$T/hook/boot" 2>/dev/null)"
wait $zp
check "stable: up STABLE_MS after booting, this boot's count back to 0" "$(cat "$T/boot_id") 0" "$(cat "$T/hook/boot" 2>/dev/null)"
check "... logged" "s since it booted, this boot's count reset" "$(cat "$T/kmsg")"
check "... nothing left over" "no" "$(there "$T/hook/boot.w")"

# the review's late crash: Android booted each time, then died (STAY), in one kernel boot
fresh
for n in 1 2 3; do
    SS=0.1 LA=0.1 STAY=2 LD_PRELOAD=old.so "$T/wrap" --zygote >/dev/null 2>&1; sleep 0.3
done
check "late crashes: each booted, so the row count is back to 0" "0" "$(cat "$T/hook/starts")"
out=$(run --zygote)
check "late crashes: 3 starts in one boot, the 4th has no hooks" "PRELOAD:old.so" "$out"
check "... logged" "boot guard, starts=0, this boot 3" "$(cat "$T/kmsg")"
check "... tripped" "boot 0 3" "$(cat "$T/hook/tripped" 2>/dev/null)"

# tripped stays: a new kernel boot doesn't lift it, and nothing more is counted
id 2; out=$(run --zygote)
check "tripped: still off in a new boot" "PRELOAD:old.so" "$out"
check "... logged" "hooks off (boot guard tripped earlier" "$(cat "$T/kmsg")"
check "... not counted" "5e1d0c34-aaaa-4bbb-8ccc-000000000001 4" "$(cat "$T/hook/boot")"
fresh; out=$(run --zygote)
check "reset (starts 0, no boot, no tripped): on again" "PRELOAD:$T/lib.so" "$out"
id 1

# not booted: no reset, the start stays counted
fresh; echo 0 > "$T/boot_completed"
SS=0.1 LA=0.1 STAY=1.8 LD_PRELOAD=old.so "$T/wrap" --zygote >/dev/null 2>&1; sleep 0.3
check "boot never completed: still counted" "1" "$(cat "$T/hook/starts")"
echo 1 > "$T/boot_completed"
fresh
SS=0.1 LALOOP=5 LD_PRELOAD=old.so "$T/wrap" --zygote >/dev/null 2>&1; sleep 0.3
check "launcher crash-looping (never up 0.6 s): still counted" "1" "$(cat "$T/hook/starts")"
fresh
SS=0.1 LA=0.1 LALIVE=0.3 STAY=1.8 LD_PRELOAD=old.so "$T/wrap" --zygote >/dev/null 2>&1; sleep 0.3
check "launcher died before it was up 0.6 s: still counted" "1" "$(cat "$T/hook/starts")"
fresh; echo 0 > "$T/boot_completed"
: > "$T/kmsg"; SS=0.1 STAY=4.5 LD_PRELOAD=old.so "$T/wrap" --zygote >/dev/null 2>&1; sleep 0.3
check "no launcher and the boot never completed: given up at GIVEUP_MS, still counted" "1" "$(cat "$T/hook/starts")"
check "... logged" "not booted in 3 s, counted as a failed start" "$(cat "$T/kmsg")"
echo 1 > "$T/boot_completed"
# another home app (no launcher child ever): booted once system_server stayed up NOLAUNCHER_MS
fresh
: > "$T/kmsg"; SS=0.1 STAY=3 LD_PRELOAD=old.so "$T/wrap" --zygote >/dev/null 2>&1; sleep 0.3
check "no launcher child, system_server up 2 s, boot completed: booted" "0" "$(cat "$T/hook/starts")"
check "... logged" "booted (no $T/launcher child, $T/system_server up" "$(cat "$T/kmsg")"
fresh
: > "$T/kmsg"; STAY= LD_PRELOAD=old.so "$T/wrap" --zygote >/dev/null 2>&1
sleep 1
check "watcher: no reset after zygote died" "1" "$(cat "$T/hook/starts")"

# a hang before system_server (a mod's zygoteInit): stopped at HANG_MS, so it counts in this boot
fresh
: > "$T/kmsg"; s=$(date +%s)
set +e; STAY=6 LD_PRELOAD=old.so "$T/wrap" --zygote >/dev/null 2>&1; rc=$?; set -e
check "hang: the watcher stops the zygote (SIGKILL)" "137" "$rc"
check "... soon after HANG_MS, not when it would have ended" "yes" "$([ $(($(date +%s) - s)) -lt 4 ] && echo yes || echo no)"
check "... logged" "has no $T/system_server after 1 s (hung before it" "$(cat "$T/kmsg")"
check "... counted" "1" "$(cat "$T/hook/starts")"
for n in 2 3; do set +e; STAY=6 LD_PRELOAD=old.so "$T/wrap" --zygote >/dev/null 2>&1; set -e; done
out=$(run --zygote)
check "3 hangs in one boot: the 4th start has no hooks (Android starts)" "PRELOAD:old.so" "$out"
check "... tripped" "boot 3 3" "$(cat "$T/hook/tripped" 2>/dev/null)"

# ---- the boot guard tells a crash loop (one kernel boot) from restarts (a new boot_id each)
fresh; id 1
run --zygote >/dev/null; run --zygote >/dev/null; run --zygote >/dev/null
out=$(run --zygote)
check "crash loop in one boot: off after 3" "PRELOAD:old.so" "$out"
check "... logged with this boot's count" "boot guard, starts=3, this boot 3" "$(cat "$T/kmsg")"
check "... this boot's count kept" "5e1d0c34-aaaa-4bbb-8ccc-000000000001 4" "$(cat "$T/hook/boot")"
fresh
for n in 1 2 3 4 5 6; do id $n; out=$(run --zygote); done
check "6 short restarts (6 boots): hooks still on" "PRELOAD:$T/lib.so" "$out"
check "... logged as the first start of its boot" "hooks on, start 6 (this boot 1)" "$(cat "$T/kmsg")"
id 7; out=$(run --zygote)
check "the 7th in a row: off (a restart loop, or 6 boots that hung)" "PRELOAD:old.so" "$out"
check "... logged" "boot guard, starts=6, this boot 0" "$(cat "$T/kmsg")"
check "... tripped" "row 6 0" "$(cat "$T/hook/tripped" 2>/dev/null)"
fresh; rm -f "$T/boot_id"
run --zygote >/dev/null; run --zygote >/dev/null; run --zygote >/dev/null
out=$(run --zygote)
check "no boot_id: every start counts, off after 3 as before" "PRELOAD:old.so" "$out"
check "... no boot file written" no "$(there "$T/hook/boot")"
rm -f "$T/SAFE"
id 1

# ---- fail closed: a counter that can't be read or written in full means no hooks
for f in starts.tmp boot.tmp; do
    fresh; ln -s /dev/full "$T/hook/$f"
    out=$(run --zygote)
    check "write error ($f on a full disk): no hooks" "PRELOAD:old.so" "$out"
    check "... logged" "hooks off (can't read or write the boot guard's counters)" "$(cat "$T/kmsg")"
done
check "... the half-written temp file removed" no "$(there "$T/hook/boot.tmp")"
fresh; ln -sf /dev/full "$T/hook/starts"; ln -sf /dev/full "$T/hook/boot"
n=0; on=0
while [ $n -lt 10 ]; do out=$(run --zygote); case "$out" in *"PRELOAD:$T/lib.so"*) on=$((on + 1)) ;; esac; n=$((n + 1)); done
check "the review's case (counters on /dev/full, 10 starts): hooks on none" "0" "$on"
fresh; rm "$T/hook/starts"; mkdir "$T/hook/starts"
out=$(run --zygote)
check "starts unreadable (a directory): no hooks" "PRELOAD:old.so" "$out"
rmdir "$T/hook/starts"; fresh; printf 'x\n' > "$T/hook/starts"
out=$(run --zygote)
check "starts not a number: no hooks" "PRELOAD:old.so" "$out"
fresh; : > "$T/hook/starts"
out=$(run --zygote)
check "starts empty: no hooks" "PRELOAD:old.so" "$out"
fresh; rm "$T/hook/starts"
out=$(run --zygote)
check "starts absent: from 0, hooks on" "PRELOAD:$T/lib.so" "$out"
check "... written with a newline" "1" "$(cat "$T/hook/starts")"
fresh

# fallback to the install's stock backup (#397: stock copy gone; #400: it's a wrapper)
cp "$T/bak.good" "$T/bak"
cp "$T/stock" "$T/stock.good"; rm "$T/stock"
: > "$T/kmsg"; out=$("$T/wrap" --zygote 2>/dev/null)
check "stock gone: runs the backup" "BAK:--zygote" "$out"
check "... logged" "falling back to $T/bak" "$(cat "$T/kmsg")"
cp "$T/wrap" "$T/stock"
: > "$T/kmsg"; out=$("$T/wrap" --zygote 2>/dev/null)
check "stock is a wrapper: not run, backup instead" "BAK:--zygote" "$out"
check "... logged" "$T/stock is a wrapper or LivePatch script" "$(cat "$T/kmsg")"
printf '#!/system/bin/sh\n# NEMESIS LivePatch\nexec %s/wrap "$@"\n' "$T" > "$T/stock"; chmod +x "$T/stock"
out=$("$T/wrap" --zygote 2>/dev/null)
check "stock is LivePatch's script: backup instead" "BAK:--zygote" "$out"
: > "$T/stock"; chmod +x "$T/stock"
out=$("$T/wrap" --zygote 2>/dev/null)
check "stock empty (exec fails): backup instead" "BAK:--zygote" "$out"
printf 'short' > "$T/stock"; chmod 755 "$T/stock"   # cut short: no binary, not a script (#436)
: > "$T/kmsg"; out=$("$T/wrap" -Xzygote --zygote 2>/dev/null)
check "stock cut short (not ELF, not known): backup instead, same arguments" "BAK:-Xzygote --zygote" "$out"
check "... logged, with its md5" "$T/stock is neither a known stock build nor an ELF binary (md5 $(md5 "$T/stock"))" "$(cat "$T/kmsg")"
# #530 review: whole ELF headers, later blocks lost (the exec would pass and the start die in the
# linker, with nothing after it tried): a known backup goes first
{ printf '\177ELF'; head -c 9488 /dev/zero; } > "$T/stock"; chmod 755 "$T/stock"
: > "$T/kmsg"; out=$("$T/wrap" --zygote 2>/dev/null)
check "stock damaged past its ELF headers, backup known: the backup runs" "BAK:--zygote" "$out"
check "... logged why" "falling back to $T/bak (a known stock build; $T/stock isn't)" "$(cat "$T/kmsg")"
printf '#!/bin/sh\necho "OTHER:$*"\n' > "$T/bak"; chmod 755 "$T/bak"
: > "$T/kmsg"; set +e; out=$("$T/wrap" --zygote 2>/dev/null); rc=$?; set -e
check "... and with a backup that is some other script: that isn't run" "127" "$rc"
check "... logged" "$T/bak is neither a known stock build nor an ELF binary" "$(cat "$T/kmsg")"
cp "$T/system_server" "$T/bak"   # an ELF binary stock.txt doesn't know: a forced install's build
: > "$T/kmsg"; set +e; out=$("$T/wrap" 0 2>/dev/null); rc=$?; set -e
check "... an unknown ELF backup (forced install) is still tried after the stock copy" "0" "$rc"
check "... the stock copy first, then the backup" "exec $T/stock failed, errno 8" "$(cat "$T/kmsg")"
check "... ..." "falling back to $T/bak" "$(cat "$T/kmsg")"
cp "$T/bak.good" "$T/bak"
cp "$T/stock.good" "$T/stock"
out=$("$T/wrap" --zygote 2>/dev/null)
check "stock fine: backup not used" "ARGS:--zygote" "$out"
rm "$T/stock"; cp "$T/wrap" "$T/bak"
: > "$T/kmsg"; set +e; out=$("$T/wrap" --zygote 2>/dev/null); rc=$?; set -e
check "backup is a wrapper too: not run, exits 127 (no loop)" "127" "$rc"
check "... logged" "$T/bak is a wrapper or LivePatch script" "$(cat "$T/kmsg")"
{ printf '\177ELF'; printf 'garbage'; } > "$T/bak"; chmod 600 "$T/bak"   # a backup that won't exec either (#436)
: > "$T/kmsg"; set +e; "$T/wrap" --zygote 2>/dev/null; rc=$?; set -e
check "backup won't exec either: exits 127" "127" "$rc"
check "... the backup's failure logged, with its errno" "exec $T/bak failed, errno 8" "$(cat "$T/kmsg")"
rm "$T/bak"
: > "$T/kmsg"; set +e; "$T/wrap" --zygote 2>/dev/null; rc=$?; set -e
check "exec failure exits 127" "127" "$rc"
check "exec failure logged" "failed, errno 2" "$(cat "$T/kmsg")"

# USB rescue: a known stock app_process from a stick becomes the backup. USBTEST reads $T/usb
# instead of mounting sticks (the mount, sys.boot.vbus and /dev/block need a head unit)
mkdir -p "$T/usb/HMGAPI-RESCUE" "$T/edge"
for n in 0 55 56 63 64 119 120 9492; do head -c $n /dev/urandom > "$T/edge/$n"; done
SUMS=$(md5sum < "$T/stock.good" | cut -c1-32)
for n in 0 55 56 63 64 119 120 9492; do SUMS="$SUMS,$(md5sum < "$T/edge/$n" | cut -c1-32)"; done
# shellcheck disable=SC2086
clang $ARM_STATIC $DEFS -DUSBTEST -DUSBMNT="\"$T/usb\"" -DSTOCKSUMS="\"$SUMS\"" -DSTOCK="\"$T/stock\"" -DSTOCKBAK="\"$T/st/bak/app_process\"" -DBAKDIRS=2 \
  -o "$T/wrapu" zygote.c
urun() { : > "$T/kmsg"; set +e; out=$("$T/wrapu" "$@" 2>/dev/null); rc=$?; set -e; }
# #530 review: the unit waits for its stick with hooks on; init starts the zygote every few seconds
fresh; rm -f "$T/SAFE"; n=0
while [ $n -lt 8 ]; do urun --zygote; n=$((n + 1)); done
check "USB: 8 starts with nothing to run, hooks on: each 127" "127" "$rc"
check "... none counted: the boot guard didn't trip" "no" "$(there "$T/hook/tripped")"
check "... nor went to safe mode" "no" "$(there "$T/SAFE")"
check "... the counts as they were" "0 $(cat "$T/boot_id") 0" "$(cat "$T/hook/starts") $(cat "$T/hook/boot")"
check "... logged" "nothing to run, this start not counted" "$(cat "$T/kmsg")"
cp "$T/stock.good" "$T/usb/HMGAPI-RESCUE/app_process"
urun --zygote
check "... then the stick: the rescued zygote starts with hooks on" "PRELOAD:$T/lib.so" "$out"
check "... counted as the first start" "1" "$(cat "$T/hook/starts")"
rm -f "$T/usb/HMGAPI-RESCUE/app_process" "$T/st/bak/app_process"; fresh
urun --zygote
check "USB: no stick file, nothing to run: 127" "127" "$rc"
printf '#!/bin/sh\necho NOT-STOCK\n' > "$T/usb/HMGAPI-RESCUE/app_process"
urun --zygote
check "USB: unknown file not used: 127" "127" "$rc"
check "... logged" "not a known stock build: not used" "$(cat "$T/kmsg")"
check "... no backup written" no "$([ -e "$T/st/bak/app_process" ] && echo yes || echo no)"
cp "$T/stock.good" "$T/usb/HMGAPI-RESCUE/app_process"
urun -Xzygote /system/bin --zygote
check "USB: known stock runs, same arguments" "ARGS:-Xzygote /system/bin --zygote" "$out"
check "... logged" "is now $T/st/bak/app_process" "$(cat "$T/kmsg")"
check "... it is the backup now (folders made)" "$(md5sum < "$T/stock.good")" "$(md5sum < "$T/st/bak/app_process")"
check "... any caller can run it (am, pm): folders 711, file 755" "711 711 755" "$(stat -c %a "$T/st" "$T/st/bak" "$T/st/bak/app_process" | xargs)"
rm "$T/usb/HMGAPI-RESCUE/app_process"
chmod 600 "$T/st/bak/app_process"; chmod 700 "$T/st/bak" "$T/st"   # as an older install left them
urun --zygote
check "USB: next start runs the backup, no stick needed" "ARGS:--zygote" "$out"
check "... root-only backup opened before running it" "711 711 755" "$(stat -c %a "$T/st" "$T/st/bak" "$T/st/bak/app_process" | xargs)"
cp "$T/wrapu" "$T/st/bak/app_process"; cp "$T/wrapu" "$T/usb/HMGAPI-RESCUE/app_process"
urun --zygote
check "USB: a wrapper on the stick is not stock: 127" "127" "$rc"
for n in 0 55 56 63 64 119 120 9492; do
    rm -f "$T/st/bak/app_process"; cp "$T/edge/$n" "$T/usb/HMGAPI-RESCUE/app_process"
    urun --zygote
    check "md5 matches md5sum, $n bytes" "known stock" "$(cat "$T/kmsg")"
done
exit $fail
