# HMG-API installer: shared functions, sourced by install/uninstall on the head unit.
# mksh-safe: the unit has no sed, head, tail, wc or awk. ROOT prefixes paths in tests.
ROOT=${ROOT:-}
HOOK_BEGIN="# HMGAPI_HOOK begin"
HOOK_END="# HMGAPI_HOOK end"

# install.sh's and uninstall.sh's: a line to the screen and $LOG; an md5; give up (putting
# /system back to read-only first when the script set REMOUNTED; each script has its own remount)
log() { echo "$1"; echo "$1" >> "$LOG" 2>/dev/null; }
sum() { set -- $(md5 "$1" 2>/dev/null); echo "$1"; }

# One install or uninstall at a time. The USB stick can start one (Engineering Mode's DSP
# OTA) while NEMESIS offers the same package from it, and the app, adb and NEMESIS packages
# all call these scripts too. A folder on tmpfs (/dev): a run cut off by a power loss never
# blocks the next boot. Its pid file names the holder; one that's gone (that pid is no
# longer one of these scripts) is taken over. Given back when the script exits, however.
INSTALL_LOCK=$ROOT/dev/.hmgapi-install
LOCK_BUSY="FAIL: another HMG-API install or uninstall just started. Nothing was changed: wait for it to finish."
# the lock's holder, written whole (beside, then renamed): a reader never sees half a pid
lock_pid() {
    echo $$ > "$INSTALL_LOCK/pid.$$" && mv "$INSTALL_LOCK/pid.$$" "$INSTALL_LOCK/pid"
}
# a pid that's one of these scripts (install.sh or uninstall.sh; the USB stick runs install.sh
# as its own process). boot.sh has the same test for a progress file left running (keep the two alike)
lock_live() {
    [ -n "$1" ] && [ "$1" != $$ ] && grep -q install.sh "/proc/$1/cmdline" 2>/dev/null
}
# install.sh's and uninstall.sh's exit code when another run has the lock (or may have it: a stuck
# one): the USB stick then stops without its restart, which would cut that run off (isaacwisdom on
# #478), and the app says so. Not 75 or 76: those are gear_gate's (not in P, no reading), which the
# stick and the app read too (AwsomeFox on #478)
LOCK_HELD=77
LOCK_STUCK="FAIL: another HMG-API install or uninstall has the lock, or one that was cut off left it. Nothing was changed: wait for it to finish, or restart the head unit."
# a run that stops while taking a stale lock over: removes its own marker and, only then, take/
# (never another run's take/: AwsomeFox on #478)
lock_untake() {
    rmdir "$INSTALL_LOCK/take/$$" 2>/dev/null && rmdir "$INSTALL_LOCK/take" 2>/dev/null
}
install_lock() {
    local p q m try=0
    [ -z "$ROOT" ] || mkdir -p "$ROOT/dev"
    while :; do
        try=$((try + 1))
        if mkdir "$INSTALL_LOCK" 2>/dev/null; then
            # its pid written, or this run doesn't go on (the folder went away under it)
            lock_pid || { log "FAIL: couldn't take the install lock ($INSTALL_LOCK). Nothing was changed."; exit 1; }
            break
        fi
        # gone again by now: its holder just finished, so one more try gets it. Still none
        # after that: /dev can't be written, not another install
        if [ ! -d "$INSTALL_LOCK" ]; then
            [ $try -lt 2 ] && continue
            log "FAIL: couldn't take the install lock ($INSTALL_LOCK). Nothing was changed."; exit 1
        fi
        p=$(cat "$INSTALL_LOCK/pid" 2>/dev/null)
        # no pid yet: its holder may be between its mkdir and writing the pid; read it again
        [ -n "$p" ] || { sleep 1; p=$(cat "$INSTALL_LOCK/pid" 2>/dev/null); }
        if [ -z "$p" ]; then
            # released in the meantime: try again
            [ -d "$INSTALL_LOCK" ] || { [ $try -lt 2 ] && continue; }
            # still none: a holder that's slow to write it, or one cut off right after its
            # mkdir. They can't be told apart, so it's never taken over (a restart clears /dev)
            log "$LOCK_STUCK"; exit $LOCK_HELD
        fi
        if lock_live "$p"; then
            log "FAIL: another HMG-API install or uninstall is running (pid $p). Nothing was changed: wait for it to finish."
            exit $LOCK_HELD
        fi
        # A stale lock is taken over where it is: the folder stays, so there's never a moment
        # with no lock for a third run to take. Only one run may take it over: the one whose
        # mkdir of its take/ folder succeeds; inside, its own marker (its pid) says whose take/
        # it is. A holder that's alive never has a take/ (it got the lock by its own mkdir).
        # Under take/, the pid is read again: if it isn't the stale one found above, someone
        # took the lock in the meantime, and this run stops.
        if ! mkdir "$INSTALL_LOCK/take" 2>/dev/null; then
            [ -d "$INSTALL_LOCK" ] || { [ $try -lt 2 ] && continue; }   # released meanwhile: try again
            # another run's takeover: going on (wait), or cut off midway (stays until a restart)
            for m in "$INSTALL_LOCK"/take/*; do
                lock_live "${m##*/}" && { log "$LOCK_BUSY"; exit $LOCK_HELD; }
            done
            log "$LOCK_STUCK"; exit $LOCK_HELD
        fi
        # no marker: its take/ went with the lock (a holder's trap). The take/ there now may be
        # another run's, before its marker: left alone (AwsomeFox on #478)
        mkdir "$INSTALL_LOCK/take/$$" 2>/dev/null || { log "$LOCK_BUSY"; exit $LOCK_HELD; }
        q=$(cat "$INSTALL_LOCK/pid" 2>/dev/null)
        if [ "$q" != "$p" ] || lock_live "$q"; then
            lock_untake; log "$LOCK_BUSY"; exit $LOCK_HELD
        fi
        lock_pid || { lock_untake; log "$LOCK_BUSY"; exit $LOCK_HELD; }
        lock_untake
        break
    done
    trap 'rm -rf "$INSTALL_LOCK"' EXIT
}
# The gear from the car's own system service, with no map, hook or patched file (and no
# HMG-API vehicle service): com.hkmc.micom.system's getGearPStatus, transaction 36. The number
# comes from the build (ISystemService.Stub's TRANSACTION_getGearPStatus), so it's asked only on
# a build checked from its stock files: GEAR_BUILDS, the md5s of /system/framework/automotive.odex
# where it is 36: the builds in maps/ made from stock files (25). Any other
# build gets no reading, which every caller treats as not in P: on an unknown build 36 could be
# another method. hmgapi.vehicle.Hub.gearP reads the number from the framework itself.
# Prints 1 in P, 0 not in P, nothing when there's no reading (an unchecked build, Android not up,
# the service not answering). Toolbox's `service`; the reply is
# `Result: Parcel(00000000 00000001 '........')`.
if [ -z "${GEAR_BUILDS:-}" ]; then
    GEAR_BUILDS="$GEAR_BUILDS 031c413cad00994e47abf7b0cb0a1b91 05a63aacb68fddd4f31f3ab737638c77 0991b7af01146bf54f3fcc8e1b73ca68"
    GEAR_BUILDS="$GEAR_BUILDS 154d71db3bf9e7560758e323af6482a4 1eda44002b70be8bd693cbe9cb2d6742 2c432b9b9187b5e79937dbaa88ce0618"
    GEAR_BUILDS="$GEAR_BUILDS 2e86536759f7f00c16ad111c69f6b41e 3062920642cde523a17b500740d109cb 3f6c3bf1258723cfa2a6dc75280f19fb"
    GEAR_BUILDS="$GEAR_BUILDS 6547c9802fefc0b217bb83829f0ad2ad 6835278a0bf38a81aaf54c6b4387c9f8 6a8b149291a76de52a00656728f4017e"
    GEAR_BUILDS="$GEAR_BUILDS 6ce5b26455a52f72de69ee0a7e82e861 7c99638e39c369c45fab9c485b103cf0 7e24fd9ed2b763e4437b387606f7ecc8"
    GEAR_BUILDS="$GEAR_BUILDS 85f94dc6b9f7b331b8edcb0ec2183261 8be85094a396c2a62380e32974befd7f a0de8ed6a423c24af19565b184fd112e"
    GEAR_BUILDS="$GEAR_BUILDS c08ee753b357b2b88c27972ddef895e1 c76b8209ef171739b177eb14e8df61dd da5c4d37f1b5509cc74af65245292a32"
    GEAR_BUILDS="$GEAR_BUILDS e4228caf0c7296955647cfd161c31d31 efbfceed274a0b58d092e89aeaa8c66e fbde8503ded1f0575b9be2d866af9b29"
    GEAR_BUILDS="$GEAR_BUILDS fd4b72063da9bbd799b4cbe14319468b"
fi
stock_gear_park() {
    local m r
    m=$(sum "$ROOT/system/framework/automotive.odex")
    [ -n "$m" ] || return 0
    case "$GEAR_BUILDS" in *"$m"*) ;; *) return 0 ;; esac
    r=$(service call com.hkmc.micom.system 36 2>/dev/null) || return 0
    case "$r" in
        *"Parcel(00000000 00000001"*) echo 1 ;;
        *"Parcel(00000000 00000000"*) echo 0 ;;
    esac
}
# HMG-API isn't installed alongside NEMESIS (2.0): the two take different approaches to the same
# core files (app_process, install-recovery.sh), and keeping both has been behind the worst failures
# (#397). Any of NEMESIS's own files on /system says it's installed: its binary, its app, or its
# LivePatch script at app_process. Not the factory `nemesis` service slot (init.daudio.rc), which is
# stock. Only a new install stops: a unit with HMG-API already on it (hmgapi_on_unit) is updated or
# repaired as before. HMGAPI_WITH_NEMESIS=1: install anyway, for maintainers and the off-car tests only (no stick
# file sets it, no message names it), as HMGAPI_FORCE is.
# what the stop says: NEMESIS itself, or only its LivePatch script left at app_process by an earlier
# removal (that script would run whatever is in .real, so it stops too). Both keep the words
# "HMG-API isn't installed alongside NEMESIS": the USB stick's toast looks for them.
nemesis_stop() {
    if [ -e "$ROOT/system/xbin/nemesis" ] || [ -e "$ROOT/system/app/NEMESIS.apk" ]; then
        echo "NEMESIS is installed on this unit, and HMG-API isn't installed alongside NEMESIS, so nothing was changed. To move to HMG-API, uninstall NEMESIS first with NEMESIS Manager (Wipe NEMESIS), restart the head unit, then install HMG-API."
    else
        echo "NEMESIS's LivePatch script is still at /system/bin/app_process (left from an earlier NEMESIS removal), and HMG-API isn't installed alongside NEMESIS, so nothing was changed. Ask for help: https://github.com/Open-HMG/HMG-API/issues/new/choose"
    fi
}
nemesis_installed() {
    [ -e "$ROOT/system/xbin/nemesis" ] || [ -e "$ROOT/system/app/NEMESIS.apk" ] || nemesis_livepatch
}
# HMG-API already on the unit: its wrapper anywhere in the zygote chain, its stock copy, or its
# install record. Such a unit (both installed by an older release, or left by an older uninstall
# under NEMESIS 1.17) still gets updates and repairs, or the #397 rescue (install again before the
# next restart) couldn't run and the unit wouldn't start.
hmgapi_on_unit() {
    local f
    [ -e "$ROOT/system/bin/app_process.hmgapi-stock" ] || [ -f "$ROOT/data/hmgapi/installed.txt" ] && return 0
    for f in $(zygote_files); do is_wrapper "$ROOT$f" && return 0; done
    return 1
}

# NEMESIS 1.17's LivePatch puts its own shell script at /system/bin/app_process (its watchdog
# writes it again on every boot, LivePatch package or not) and runs app_process.real, which
# holds whatever binary it found there first: stock, or HMG-API's wrapper. Under that script
# HMG-API's wrapper goes into app_process.real and the uninstall gives the stock binary back
# there; app_process itself stays NEMESIS's. Writing app_process instead lasts one boot, and
# an uninstall that did would leave .real running a wrapper whose stock copy is gone: no zygote.
nemesis_livepatch() { is_livepatch_script "$ROOT/system/bin/app_process"; }
# a file that is NEMESIS 1.17's LivePatch script (its first two lines; native/livepatch.c
# is_wrapper), wherever it is: never a stock binary
is_livepatch_script() {
    local a= b=
    { read -r a; read -r b; } 2>/dev/null < "$1"   # 2> first: a file that isn't there says nothing
    [ "$a" = "#!/system/bin/sh" ] || return 1
    case "$b" in "# NEMESIS LivePatch"*) return 0 ;; esac
    return 1
}
# is_binary FILE: an ELF binary by its first four bytes: not empty, not a script, not missing. A
# stock app_process is one. A copy that was cut short still starts like one, so a copy is also
# checked by md5 against what it was made from.
is_binary() {
    [ -s "$1" ] || return 1
    case "$(dd if="$1" bs=4 count=1 2>/dev/null)" in ?ELF) return 0 ;; esac
    return 1
}
# is_wrapper FILE: an HMG-API zygote wrapper, never stock: every version's names the stock copy it
# runs. $WRAP, when set: the md5 of the one this release installs (install.sh) or the one that is
# installed (uninstall.sh, from installed.txt).
is_wrapper() { { [ -n "$WRAP" ] && [ "$(sum "$1")" = "$WRAP" ]; } || grep -q app_process.hmgapi-stock "$1" 2>/dev/null; }
# not_stock FILE: can't be a stock app_process: an HMG-API wrapper, NEMESIS 1.17's LivePatch
# script, or anything else that isn't a binary (another tool's script, an empty file, no file).
# install.sh and uninstall.sh both ask this, so neither keeps nor puts back what the other refuses.
not_stock() { is_wrapper "$1" || is_livepatch_script "$1" || ! is_binary "$1"; }
# the zygote binaries HMG-API wraps and gives back (/system paths, space-separated): app_process
# unless it's NEMESIS's script, and app_process.real whenever it's there. NEMESIS's watchdog runs
# .real from its next boot whatever app_process holds now: an older HMG-API's update or uninstall
# wrote over NEMESIS's script and left the wrapper before it in .real (#396). Empty: NEMESIS's
# script with no .real.
zygote_files() {
    local z=
    nemesis_livepatch || z=/system/bin/app_process
    [ -f "$ROOT/system/bin/app_process.real" ] && z="${z:+$z }/system/bin/app_process.real"
    echo "$z"
}
# what a refusal for an app_process build HMG-API hasn't checked asks of the owner (install.sh,
# uninstall.sh; the USB installer's toast says the same in short)
ASK_BUILD="HMG-API only takes app_process builds it has checked, and this one isn't checked yet. Please open an issue at https://github.com/Open-HMG/HMG-API/issues/new/choose with this line, your car and its head unit software version (e.g. 260507)"
REMOUNTED=
fail() {
    log "FAIL: $1"
    progress_end failed "$1"
    [ -n "$REMOUNTED" ] && remount ro >/dev/null 2>&1
    exit 1
}

# gear_gate <what> [warn]: an install only starts in P (the engine's ParkGate, hmgapid reboot):
# shifting into reverse while one runs can cut it off half done (2026-11-27: a NEMESIS install,
# no HMG-API, cut off that way left a unit that didn't start). Read through a running hmgapid
# (`vehicle gear.park`, HMG-API's vehicle service); with no answer there (no hmgapid yet, as on
# a first install, or its vehicle service isn't up), the car's own system service, read
# straight (stock_gear_park, #489). Not
# in P: exit 75, nothing changed, no override. warn (the uninstall, the way back to stock): not
# in P is a warning, and on, so a car whose map reads P wrong is never kept from stock. No
# reading from either: a warning to keep the car in P, and on: these routes (USB stick,
# NEMESIS, adb) have no one to ask, and the owner who started it is the override. HMGAPI_HMGAPID: a stand-in, for off-car
# tests (with ROOT and none, no check).
gear_gate() {
    local what=$1 mode=${2:-} h=${HMGAPI_HMGAPID:-} g=
    if [ -z "$h" ]; then
        [ -n "$ROOT" ] && return 0
        h=/system/bin/hmgapid
    fi
    [ -x "$h" ] && set -- $("$h" vehicle gear.park 2>/dev/null) && [ "$1" = gear.park ] && g=$2
    case "$g" in 0|1) ;; *) if type stock_gear_park >/dev/null 2>&1; then g=$(stock_gear_park); fi ;; esac
    case "$g" in
        1) log "in P: keep the car in P until $what is done" ;;
        0) if [ "$mode" = warn ]; then
               log "warning: the car doesn't read as in P; going on, since $what goes back to stock (a wrong reading mustn't keep a car from stock). Shift to P and keep it there until $what is done."
               return 0
           fi
           log "FAIL: the car isn't in P, and $what only starts in P (shifting into reverse while it runs can cut it off half done). Shift to P, stay there, and start again. Nothing was changed."
           progress_end failed "The car isn't in P: shift to P and start again. Nothing was changed."
           exit 75 ;;
        *) log "warning: the gear can't be read, so HMG-API can't check that the car is in P: keep it in P until $what is done" ;;
    esac
}

# ---- Progress: what the HMG-API app's progress screen (ProgressActivity) shows, for
# install.sh and uninstall.sh on every route. One file, /data/hmgapi/public/progress, replaced
# whole at each step (written beside it, then renamed), readable by the app:
#   op install|update|uninstall, version, step N of steps, text (the step), state
#   running|done|failed, result (one line), restart no|owner|auto (the USB stick restarts by
#   itself), source (HMGAPI_SOURCE: usb, app, adb), pid (this script: the screen tells a run
#   that stopped halfway), shown 1 once the screen was started.
# The screen is started only with Android up, the app installed and the car in P by an explicit
# reading (the stock gear reading, else HMG-API's): never over the reverse camera. Without it,
# the routes' own messages (the USB stick's toasts, adb's output) are all there is.
PROGRESS=
progress_begin() {   # <op> <steps>
    PROGRESS=$D/public/progress P_OP=$1 P_M=$2 P_N=0 P_TEXT= P_STATE=running P_RESULT= P_RESTART=no P_SHOWN=
    if [ "${HMGAPI_SUITE_MANAGED:-}" = 1 ]; then
        P_M=${HMGAPI_SUITE_STEPS:-$2} P_N=${HMGAPI_SUITE_STEP:-0} P_TITLE=${HMGAPI_SUITE_TITLE:-} P_PID=${HMGAPI_SUITE_PID:-$$}
    else
        P_TITLE= P_PID=$$
    fi
    mkdir -p "$D/public" 2>/dev/null && chmod 711 "$D" && chmod 755 "$D/public" || { PROGRESS=; return 0; }
    progress_write
    progress_show
}
progress() {   # <step> <text>
    [ -n "$PROGRESS" ] || return 0
    if [ "${HMGAPI_SUITE_MANAGED:-}" = 1 ]; then
        P_N=${HMGAPI_SUITE_STEP:-$1} P_TEXT="HMG-API Core ($1/6): $2"
        log "[HMG-API $1/6] $2"
    else
        P_N=$1 P_TEXT=$2
        log "[$1/$P_M] $2"
    fi
    progress_write
}
progress_end() {   # done|failed <result> [no|owner|auto]
    [ -n "$PROGRESS" ] || return 0
    if [ "${HMGAPI_SUITE_MANAGED:-}" = 1 ] && [ "$1" = done ]; then
        return 0
    fi
    P_STATE=$1 P_RESULT=$2 P_RESTART=${3:-no}
    if [ "${HMGAPI_SUITE_MANAGED:-}" = 1 ] && [ "$1" = failed ] && [ -n "${HMGAPI_SUITE_FAIL_TITLE:-}" ]; then
        P_TITLE=$HMGAPI_SUITE_FAIL_TITLE
    fi
    [ "$1" = done ] && P_N=$P_M
    progress_write
}
progress_write() {
    { echo "op=$P_OP"; echo "version=$VERSION"
      [ -n "${P_TITLE:-}" ] && echo "title=$P_TITLE"
      echo "step=$P_N"; echo "steps=$P_M"; echo "text=$P_TEXT"
      echo "state=$P_STATE"; echo "result=$P_RESULT"; echo "restart=$P_RESTART"; echo "source=${HMGAPI_SOURCE:-}"
      echo "pid=${P_PID:-$$}"; echo "shown=$P_SHOWN"; } > "$PROGRESS.new" 2>/dev/null \
        && chmod 644 "$PROGRESS.new" && mv "$PROGRESS.new" "$PROGRESS" 2>/dev/null
}
# start the screen once it can be shown: again after the app was installed (an update replaces
# the app under it, which closes it). ROOT (off-car tests): only with HMGAPI_TEST_SHOW=1, through
# the test's own getprop, service and am.
progress_show() {
    [ -n "$PROGRESS" ] || return 0
    [ -z "$ROOT" ] || [ "$HMGAPI_TEST_SHOW" = 1 ] || return 0
    [ "$(getprop sys.boot_completed 2>/dev/null)" = 1 ] || return 0
    [ -d "$ROOT/data/data/hmgapi.app" ] || return 0
    in_park || { log "progress screen: not shown (the car isn't in P by a reading)"; return 0; }
    am start -n hmgapi.app/.ProgressActivity >/dev/null 2>&1 || return 0
    P_SHOWN=1; progress_write
}
# in P by an explicit reading: the car's own system service, else HMG-API's vehicle service
in_park() {
    local g
    g=$(stock_gear_park)
    if [ -z "$g" ] && [ -x "$ROOT/system/bin/hmgapid" ]; then
        case "$("$ROOT/system/bin/hmgapid" vehicle gear.park 2>/dev/null)" in *"gear.park 1"*) g=1 ;; esac
    fi
    [ "$g" = 1 ]
}
# Installer versions: the release forms emitted by HMG-API (x.y.z and
# x.y.z-alpha.N/-beta.N/-rc.N). Unknown forms keep the on-unit uninstaller.
# Build metadata does not change precedence. Bounded decimal fields also avoid
# octal interpretation and overflow in the head unit's shell arithmetic/tests.
uninstall_version_key() {
    local v=${1%%+*} core pre stage=3 n=0 part key= oldifs=$IFS
    core=${v%%-*}
    case "$core" in ''|*[!0-9.]*|.*|*.|*..*) return 1 ;; esac
    IFS=.; set -- $core; IFS=$oldifs
    [ $# = 3 ] || return 1
    for part in "$@"; do
        [ ${#part} -le 9 ] || return 1
        while [ "${part#0}" != "$part" ]; do part=${part#0}; done
        key="$key${part:-0} "
    done
    case "$v" in
        *-*)
            pre=${v#*-}
            case "$pre" in
                alpha.*) stage=0; n=${pre#alpha.} ;;
                beta.*) stage=1; n=${pre#beta.} ;;
                rc.*) stage=2; n=${pre#rc.} ;;
                *) return 1 ;;
            esac
            case "$n" in ''|*[!0-9]*|0?*) return 1 ;; esac
            [ ${#n} -le 9 ] || return 1 ;;
    esac
    echo "$key$stage $n"
}
# payload_uninstaller_ok <payload dir> <installed.txt> <on-unit uninstall.sh>:
# a missing on-unit script needs recovery regardless of the recorded version.
# Otherwise only use a payload whose version is known to be at least as new.
payload_uninstaller_ok() {
    local k v rest pv a b x y
    [ -f "$3" ] || return 0
    [ -f "$2" ] || return 1
    while read -r k v rest; do [ "$k" = version ] && break; done < "$2"
    [ "$k" = version ] && [ -n "$v" ] || return 1
    pv=$(cat "$1/VERSION" 2>/dev/null)
    a=$(uninstall_version_key "$pv") || return 1
    b=$(uninstall_version_key "$v") || return 1
    while :; do
        x=${a%% *}; y=${b%% *}
        [ "$x" -gt "$y" ] && return 0
        [ "$x" -lt "$y" ] && return 1
        [ "$a" != "${a#* }" ] || return 0
        a=${a#* }; b=${b#* }
    done
}

# The boot hook: `hmgapid boot`, which returns at once (the boot script goes straight on
# to NEMESIS's start) and, detached, starts hmgapid and runs /data/hmgapi/boot.sh
# (HMG-API's boot steps) once per boot.
hook_block() {
    echo "$HOOK_BEGIN (HMG-API: starts hmgapid. HMG-API's uninstall removes this block.)"
    echo 'if [ -x /system/bin/hmgapid ]; then /system/bin/hmgapid boot; fi'
    echo "$HOOK_END"
}

# hook_line <line>: the line and a newline, byte for byte. Never echo: the unit's mksh and dash
# (the off-car tests) both expand backslashes in echo's arguments, so "\\" became "\" and a
# "\c" ended the output there, cutting the line short and joining the next one to it (a stock
# line like V="x\cY" left an unclosed quote, and the boot script no longer ran). On the unit:
# mksh's `print -r`. A shell without it (dash in the off-car tests; the unit has no printf):
# echo with every backslash doubled, which an expanding echo turns back into one. Either is
# checked here on a line with backslashes; with neither exact, nothing is written (hook_add
# fails, the file stays as it is). A leading "-" goes as \0055, so echo never takes a line
# like "-n" for an option; hook_add's check catches anything else.
hook_echo() {
    _r=$1; _o=
    while :; do
        case "$_r" in
            *\\*) _o="$_o${_r%%\\*}\\\\"; _r=${_r#*\\} ;;
            *) break ;;
        esac
    done
    _o=$_o$_r
    case "$_o" in -*) _o="\\0055${_o#-}" ;; esac
    echo "$_o"
}
# hook_cat: a here-document, exact in any shell (an expanded parameter's backslashes aren't read
# again), for a shell with neither (bash, whose echo leaves backslashes as they are): one cat per
# line, so only where the two above don't fit
hook_cat() {
    cat <<HMGAPI_LINE
$1
HMGAPI_LINE
}
if [ "$(print -r -- 'a\\c\n' 2>/dev/null)" = 'a\\c\n' ]; then
    hook_line() { print -r -- "$1"; }
elif [ "$(hook_echo 'a\\c\n\x41')" = 'a\\c\n\x41' ] && [ "$(hook_echo '-n')" = '-n' ] && [ "$(hook_echo '-e \\')" = '-e \\' ]; then
    hook_line() { hook_echo "$1"; }
elif [ "$(hook_cat 'a\\c\n\x41')" = 'a\\c\n\x41' ] && [ "$(hook_cat '-n')" = '-n' ] && [ "$(hook_cat '-e \\')" = '-e \\' ]; then
    hook_line() { hook_cat "$1"; }
else
    hook_line() { return 1; }
fi

# copy <file> without the HMG-API block to stdout: every other line as it is (a last line
# with no newline gets one)
hook_strip() {
    _in=0
    while IFS= read -r _l || [ -n "$_l" ]; do
        case "$_l" in
            "$HOOK_BEGIN"*) _in=1; continue ;;
            "$HOOK_END"*) _in=0; continue ;;
        esac
        [ $_in = 1 ] || hook_line "$_l" || return 1
    done < "$1"
}

# hook_same <a> <b>: the same bytes (by md5; never two empty answers taken for the same)
hook_same() {
    _sa=$(sum "$1"); _sb=$(sum "$2")
    [ -n "$_sa" ] && [ "$_sa" = "$_sb" ]
}

# hook_add <file> top|end: put the block after the first line (top: the file may
# end with "exit 0", as NEMESIS's install-recovery.sh does) or at the end. A
# missing file is created (and marked, so hook_remove deletes it again).
# The new file is checked before it goes in: without the block it is the file as it was (a file
# with no block yet: its own bytes, plus a newline when its last line had none). Otherwise 1,
# and the file is left as it is.
hook_add() {
    _f=$ROOT$1
    _t=$_f.hmgapi-new
    if [ ! -f "$_f" ]; then
        { echo "#!/system/bin/sh"; echo "# HMGAPI_CREATED"; hook_block; echo "exit 0"; } > "$_t" || return 1
        chmod 755 "$_t"
    else
        rm -f "$_t" "$_t.body" "$_t.nl" "$_t.check"
        hook_strip "$_f" > "$_t.body" || { rm -f "$_t.body"; return 1; }
        if ! grep -q "^$HOOK_BEGIN" "$_f"; then
            { cat "$_f"; echo; } > "$_t.nl"
            hook_same "$_t.body" "$_f" || hook_same "$_t.body" "$_t.nl" || { rm -f "$_t.body" "$_t.nl"; return 1; }
            rm -f "$_t.nl"
        fi
        if [ "$2" = top ]; then
            _first=1; _bad=
            while IFS= read -r _l || [ -n "$_l" ]; do
                hook_line "$_l" || { _bad=1; break; }
                if [ $_first = 1 ]; then hook_block; _first=0; fi
            done < "$_t.body" > "$_t"
            [ -z "$_bad" ] || { rm -f "$_t" "$_t.body"; return 1; }
        else
            { cat "$_t.body"; hook_block; } > "$_t" || { rm -f "$_t" "$_t.body"; return 1; }
        fi
        hook_strip "$_t" > "$_t.check" && hook_same "$_t.check" "$_t.body" && grep -q "^$HOOK_BEGIN" "$_t" \
            || { rm -f "$_t" "$_t.body" "$_t.check"; return 1; }
        rm -f "$_t.body" "$_t.check"
        chmod 755 "$_t"
        [ -x "$_f" ] || chmod 644 "$_t"
    fi
    sync   # whole on disk before it replaces the boot script
    mv "$_t" "$_f"
}

# hook_restore <file> <backup>: the backup's own bytes back, when the file is still that
# backup plus HMG-API's block and nothing else. hook_strip writes each line again through
# the shell, which can change bytes (a last line with no newline gets one, and releases
# before hook_line wrote lines with a plain echo, which expanded backslashes: a file they
# hooked still has that), so a stripped file is only close to stock; the backup
# taken at install is stock exactly. To see that nothing else changed the file since,
# both are stripped until another pass changes nothing, then compared: the file has been
# through the shell more often than the backup (once per install or update, and again
# here), and a pass isn't always the same as two (an echo that expands "\\\\" leaves
# "\\", and the next one "\"). 1: not the same (something else rewrote it, e.g. a NEMESIS
# install; no backup; no block), and nothing was changed: hook_remove then.
hook_settle() {   # <in> <out>: <in> stripped until it stays as it is
    cp "$1" "$2" || return 1
    _n=0
    while [ $_n -lt 8 ]; do
        hook_strip "$2" > "$2.next" || { rm -f "$2.next"; return 1; }
        if [ "$(sum "$2.next")" = "$(sum "$2")" ]; then rm -f "$2.next"; return 0; fi
        mv "$2.next" "$2" || return 1
        _n=$((_n + 1))
    done
    rm -f "$2.next"
    return 1
}
hook_restore() {
    _f=$ROOT$1
    _b=$2
    [ -f "$_f" ] && [ -s "$_b" ] && [ ! -f "$_b.absent" ] || return 1
    grep -q "^$HOOK_BEGIN" "$_f" || return 1
    grep -q "^$HOOK_BEGIN" "$_b" && return 1
    hook_settle "$_f" "$_b.now" && hook_settle "$_b" "$_b.then" || { rm -f "$_b.now" "$_b.then"; return 1; }
    _now=$(sum "$_b.now")
    _then=$(sum "$_b.then")
    rm -f "$_b.now" "$_b.then"
    [ -n "$_now" ] && [ "$_now" = "$_then" ] || return 1
    cp "$_b" "$_f.hmgapi-new" || return 1
    chmod 755 "$_f.hmgapi-new"
    [ -x "$_f" ] || chmod 644 "$_f.hmgapi-new"
    [ "$(sum "$_f.hmgapi-new")" = "$(sum "$_b")" ] || { rm -f "$_f.hmgapi-new"; return 1; }
    sync
    mv "$_f.hmgapi-new" "$_f"
}

# hook_remove <file>: take the block out; delete the file if HMG-API created it
hook_remove() {
    _f=$ROOT$1
    [ -f "$_f" ] || return 0
    if grep -q "^# HMGAPI_CREATED" "$_f"; then
        rm -f "$_f"
        return
    fi
    grep -q "^$HOOK_BEGIN" "$_f" || return 0
    hook_strip "$_f" > "$_f.hmgapi-new" || return 1
    chmod 755 "$_f.hmgapi-new"
    [ -x "$_f" ] || chmod 644 "$_f.hmgapi-new"
    sync
    mv "$_f.hmgapi-new" "$_f"
}
