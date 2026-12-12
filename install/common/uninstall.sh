#!/system/bin/sh
# HMG-API: uninstall from the head unit, as full root:
#   sh /data/hmgapi/uninstall.sh [--purge]
# First every file and setting mods changed goes back to stock (engine restore),
# then HMG-API's own files: app_process and the boot scripts get their stock
# bytes back (md5 checked), HMG-API's files in /system are removed, and the app
# is uninstalled. /data/hmgapi (mods, settings, stock backups) stays unless
# --purge. Takes full effect at the next restart.
# HMGAPI_FORCE=1: restore a backup whose md5 isn't a known stock build (own risk). For maintainers
# only, over adb, for now: no USB stick file sets it and no message names it.
# ROOT prefixes every path, for off-car tests only.
umask 077
# a cut-off uninstall can leave /system half changed: a dropped reader of its output (adb, the
# NEMESIS Manager or Engineering Mode screen closed, say by the reverse camera taking over) or a
# hang-up doesn't end it. Each file still goes back whole (copied beside, synced, renamed), for a
# reset or a SIGKILL.
trap '' HUP PIPE INT TERM
H=${0%/*}
ROOT=${ROOT:-}
. "$H/lib.sh"
D=$ROOT/data/hmgapi
LOG=$D/install.log
# hmgapid's remount is a socket call to a running daemon, not a system call (install.sh
# says the same). One is up whenever the hooks are on, but not with them off (the boot
# guard, or an install that never got its restart), so start one when nothing answers.
DAEMON_TRIED=
remount() {
    [ -n "$ROOT" ] && [ "$HMGAPI_TEST_REMOUNT" != 1 ] && return 0
    # Like install.sh, bypass NEMESIS 1.17.1+ read-only LivePatch farms while
    # writing; ordinary remount ro restores them. Older NEMESIS falls back.
    if [ -x "$ROOT/system/xbin/nemesis" ]; then
        if [ "$1" = rw ]; then
            "$ROOT/system/xbin/nemesis" remount rw --bypass-livepatch >/dev/null 2>&1 && return 0
        fi
        "$ROOT/system/xbin/nemesis" remount "$1" >/dev/null 2>&1 && return 0
    fi
    [ -n "$ROOT" ] && return 1
    if [ -z "$DAEMON_TRIED" ] && ! $ROOT/system/bin/hmgapid ping >/dev/null 2>&1; then
        DAEMON_TRIED=1
        $ROOT/system/bin/hmgapid daemon >/dev/null 2>&1 && log "started hmgapid (nothing was listening)"
    fi
    $ROOT/system/bin/hmgapid remount "$1" >/dev/null 2>&1 && return 0
    mount -o remount,"$1" /system >/dev/null 2>&1   # works in the DSP OTA's process (USB uninstall)
}
capcheck() {
    [ "${CAPCHECK:-1}" = 1 ] || return 0
    local k v
    while read k v; do [ "$k" = "CapEff:" ] && break; done < /proc/self/status
    v=${v#????????}
    [ $((0x$v & 0x200003)) = $((0x200003)) ] && return 0
    echo "FAIL: not full root (CapEff ${v}). Use install/adb/hmgapi-adb.sh uninstall, or hmgapid sh."
    exit 1
}
capcheck
install_lock
log "HMG-API uninstall $(date)"
# the progress screen (lib.sh, progress_begin): 4 steps; at the last the app itself goes, and
# its screen with it (the USB stick's toast and adb's output say how it ended)
VERSION=
[ -f "$D/installed.txt" ] && while read k v; do [ "$k" = version ] && { VERSION=$v; break; }; done < "$D/installed.txt"
progress_begin uninstall 4
gear_gate "the uninstall" warn   # back to stock: out of P a warning, and on (lib.sh)

# the zygote binaries the install wrapped: app_process unless it's NEMESIS 1.17's LivePatch script,
# and app_process.real whenever it's there (lib.sh, zygote_files). The stock bytes go back into each,
# and NEMESIS's script stays: its watchdog writes it again on every boot, and then runs .real.
# Z, B: the last of them (.real when there is one), for the checks below
ZS=$(zygote_files)
[ -n "$ZS" ] || fail "app_process is NEMESIS LivePatch's script but app_process.real, the binary it runs, is missing, so nothing was changed. Please send this line to the HMG-API maintainers."
nemesis_livepatch && log "app_process: NEMESIS LivePatch's script, which runs app_process.real: the stock binary goes back there"
for z in $ZS; do Z=$z; done
B=$ROOT$Z
KEEP=$ROOT/system/bin/app_process.hmgapi-stock
BAK=$D/stock/system/bin/app_process
# a firmware update since the install put /system back to stock: HMG-API's wrapper and its stock
# copy are gone (and hmgapid and the engine with them). app_process is the new firmware's own then,
# and the backups hold the old firmware's bytes: they never go back. Mods' file changes went with
# the update; what's left is /data, settings and the NEMESIS listings.
WRAPPED=
[ -f "$D/installed.txt" ] && while read k m f; do [ "$k $f" = "file /system/bin/app_process" ] && WRAPPED=$m; done < "$D/installed.txt"
RESET=
LIVE=$(sum "$B")
if [ ! -f "$KEEP" ] && [ -n "$WRAPPED" ] && [ "$LIVE" != "$WRAPPED" ]; then
    RESET=1
    log "a firmware update replaced /system since HMG-API was installed: app_process is the new firmware's ($LIVE) and stays, and the old firmware's backups aren't put back"
else
    [ -f "$BAK" ] || fail "no stock app_process backup in $D/stock; nothing changed"
    # What goes back is a stock binary, whatever HMGAPI_FORCE says: never an HMG-API wrapper,
    # NEMESIS 1.17's LivePatch script (what an older release installed with FORCE over it kept as
    # stock, #397) or something that isn't a binary (lib.sh, not_stock): each of those in
    # app_process.real starts no zygote. Nor a backup that isn't the bytes of the stock copy the
    # wrapper runs, unless it's a known stock build: a copy that was cut off is a short file.
    # Then the stock bytes come from that stock copy, or from a zygote file that is a stock binary.
    # A backup that is a known stock build goes back even when it differs from the stock copy, as
    # install.sh keeps it: its md5 says it is a whole stock app_process (a copy that was cut off has
    # no build's md5), and a known build going back is the rule the owner already knows. No order
    # of events is known to leave the two different.
    WRAP=$WRAPPED
    SRC=$BAK; why=
    if not_stock "$BAK"; then
        why="the app_process backup is NEMESIS LivePatch's script, an HMG-API wrapper or not a binary"
    elif [ -f "$KEEP" ] && ! not_stock "$KEEP" && [ "$(sum "$BAK")" != "$(sum "$KEEP")" ]; then
        s=$(sum "$BAK"); bk=
        while read m label; do [ "$m" = "$s" ] && bk=$label; done < "$H/stock.txt"
        [ -n "$bk" ] || why="the app_process backup isn't the bytes of app_process.hmgapi-stock (a copy that was cut off?)"
    fi
    if [ -n "$why" ]; then
        SRC=
        for c in "$KEEP" $(for z in $ZS; do echo "$ROOT$z"; done); do
            not_stock "$c" || { SRC=$c; break; }
        done
        # no stock binary anywhere: what 1.1.0-rc.9's update over an older release installed with
        # FORCE left (its wrapper in app_process.real, NEMESIS's script as the stock copy and the
        # backup). Installing again can't help either (install.sh refuses the same unit), so this
        # doesn't send the owner there
        [ -n "$SRC" ] || fail "$why, and no other stock app_process is left on this unit: app_process.hmgapi-stock and ${ZS#/system/bin/} aren't one either. That's what 1.1.0-rc.9's update over an older release installed with FORCE leaves (#397), and Android doesn't start on it. Installing HMG-API again can't bring the stock file back. It needs the stock app_process of this exact firmware build copied to ${Z}, or the firmware installed again: see https://github.com/Open-HMG/HMG-API/issues/397. Nothing was changed."
        log "$why: the stock bytes come from ${SRC#$ROOT} instead"
    fi
    ORIG=$(sum "$SRC")
    known=
    while read m label; do [ "$m" = "$ORIG" ] && known=$label; done < "$H/stock.txt"
    if [ -z "$known" ] && [ "$HMGAPI_FORCE" != 1 ]; then
        fail "the app_process backup (md5 $ORIG) isn't a known stock build, so nothing was changed and HMG-API is still installed. $ASK_BUILD, and we'll help you finish the uninstall."
    fi
fi

progress 1 "Putting back the files and settings your mods changed"
# 1. mods: every changed file and setting back to stock, while the engine is still here
if [ -n "$RESET" ]; then
    # the next install drops the old firmware's records and backups (install.sh, engine firmware-reset)
    : > "$D/firmware-reset"
    [ -f "$D/state/files.json" ] && log "mods' file changes went with the firmware update. Settings mods changed stay as they are: to put them back too, install HMG-API again, then uninstall it"
elif [ -z "$ROOT" ] && [ -f "$D/state/files.json" ]; then
    /system/bin/hmgapid ping >/dev/null 2>&1 || /system/bin/hmgapid daemon >/dev/null 2>&1   # the engine runs through it
    # an unfinished apply rolled back, and apps an apply left stopped started again
    if [ -f "$D/state/journal.json" ] || [ -f "$D/state/held.txt" ]; then /system/bin/hmgapid engine recover; fi
    # --gear-unknown-ok: gear_gate above warned when it couldn't read the gear (the restore, back
    # to stock, warns out of P and goes on, like gear_gate)
    if ! r=$(/system/bin/hmgapid engine restore --gear-unknown-ok 2>&1); then
        echo "$r"
        fail "engine restore didn't put every file back to stock, so HMG-API stays installed (mods' files must go back first). See the lines above."
    fi
    log "mods' changes back to stock"
fi

progress 2 "Putting back the star keys and update settings"
# 2. star keys and OTA updates back to the owner's stock settings (needs Android up)
if [ -z "$ROOT" ] && [ "$(getprop sys.boot_completed)" = 1 ]; then
    case "$(getprop persist.sys.key.swrccustom)" in
        hmgapi.star.*) setprop persist.sys.key.swrccustom com.mobis.intent.action.SWRC_CUSTOM_SHORTCUT; log "wheel star key: set to None" ;;
    esac
    case "$(getprop persist.sys.key.custom)" in
        hmgapi.star.*) service call com.hkmc.micom.mode 37 s16 com.mobis.intent.action.CUSTOM_SHORTCUT >/dev/null 2>&1 && log "head unit star key: set to None" ;;
    esac
    if [ "$(getprop persist.sys.hmgapi.otaoff)" = 1 ]; then pm enable com.hkmc.system.app.OTAClient >/dev/null && setprop persist.sys.hmgapi.otaoff ""; fi
    p=$(getprop persist.sys.hmgapi.autoupd)
    [ -n "$p" ] && settings put system gen_auto_update "$p" && setprop persist.sys.hmgapi.autoupd ""
    # the parking guide lines a mod changed (vehicle command guide_lines): their stock state back
    if [ -f "$D/state/guide-lines.stock" ]; then
        if r=$(CLASSPATH=/system/framework/hmgapi-hook.jar app_process /system/bin hmgapi.vehicle.Hub restore-lines 2>&1); then
            log "parking guide lines: back to stock ($r)"
        else
            log "parking guide lines: couldn't put them back ($r); set them in the camera settings"
        fi
    fi
    # the side panel's page lists: HMG-API's page (slot 22) out
    for k in ss_list ss_list_dr1 ss_list_dr2 ss_setting ss_setting_dr1 ss_setting_dr2; do
        v=$(settings get system $k)
        case ",$v," in *,22,*) ;; *) continue ;; esac
        n=""; o=$IFS; IFS=,
        for i in $v; do [ "$i" = 22 ] || n="${n:+$n,}$i"; done
        IFS=$o
        settings put system $k "$n" && log "side panel: HMG-API's page out of $k"
    done
fi

# mods' services stop (hmgapid keeps running until the restart; an empty list stops them)
if [ -f "$D/state/services.txt" ]; then
    : > "$D/state/services.txt"
    [ -n "$ROOT" ] || sleep 7
    log "mods' services stopped"
fi
# mods' network rules, routes and settings out (the keeper does it when stopped; again in case it couldn't)
if [ -z "$ROOT" ] && [ -f "$D/state/wifi.sh" ]; then
    sh "$D/state/wifi.sh" down >/dev/null 2>&1 && log "home Wi-Fi off, its routes out"
fi
if [ -z "$ROOT" ] && [ -f "$D/state/net.sh" ]; then
    sh "$D/state/net.sh" down >/dev/null 2>&1 && log "mods' network rules out"
fi

# 3. hooks off at the next start even if a step below fails
: > "$D/hook/disable" 2>/dev/null

progress 3 "Putting back the stock /system files"
# 4. /system back
# NEMESIS may take farms down before its underlying remount fails. fail()
# must restore them even when no writable remount ultimately succeeds.
REMOUNTED=1
remount rw || fail "can't remount /system rw"
if [ -n "$RESET" ]; then
    log "app_process: the new firmware's, left as it is"
else
    for z in $ZS; do
        b=$ROOT$z
        if [ "$(sum "$b")" != "$ORIG" ]; then
            cp "$SRC" "$b.hmgapi-new" || fail "copy the stock app_process"
            chmod 755 "$b.hmgapi-new"; chown root:shell "$b.hmgapi-new" 2>/dev/null
            [ "$(sum "$b.hmgapi-new")" = "$ORIG" ] || { rm -f "$b.hmgapi-new"; fail "app_process md5 mismatch after copy"; }
            sync   # on disk before the rename: a reset right after it never leaves an empty file (no zygote)
            mv "$b.hmgapi-new" "$b" || { rm -f "$b.hmgapi-new"; fail "rename onto ${z#/system/bin/}"; }
        fi
        log "${z#/system/bin/}: stock again ($ORIG)"
    done
fi
rm -f "$KEEP"
# the boot scripts: the install's backup byte for byte when nothing else changed the file
# since (lib.sh, hook_restore); otherwise only HMG-API's block comes out. Never the backup
# after a firmware update: it's the old firmware's.
for f in /system/etc/install-recovery.sh /system/etc/qb_runtime.sh; do
    if [ -z "$RESET" ] && hook_restore "$f" "$D/stock$f"; then log "$f: stock bytes back ($(sum "$ROOT$f"))"
    else hook_remove "$f" || fail "boot hook in $f"; fi
done
for f in /system/lib/libhmgapi_hook.so /system/framework/hmgapi-hook.jar /system/bin/lpatch /system/bin/hmgapid; do
    rm -f "$ROOT$f"
done
rm -f "$ROOT/data/dalvik-cache/system@framework@hmgapi-hook.jar@classes.dex"
sync
remount ro || log "note: /system stays rw until the next restart"
REMOUNTED=
for f in /system/lib/libhmgapi_hook.so /system/framework/hmgapi-hook.jar /system/bin/lpatch /system/bin/hmgapid /system/bin/app_process.hmgapi-stock; do
    [ ! -e "$ROOT$f" ] || fail "$f is still there"
done
if [ -z "$RESET" ]; then
    for z in $ZS; do [ "$(sum "$ROOT$z")" = "$ORIG" ] || fail "${z#/system/bin/} isn't stock after the restore"; done
fi
log "/system: HMG-API's files removed, app_process and boot scripts stock"

progress 4 "Removing the HMG-API app (this screen closes)"
# 5. the app
if [ -z "$ROOT" ]; then
    pm uninstall hmgapi.app >/dev/null 2>&1 && log "removed the HMG-API app"
    # the mods' own apps: off (data kept, they come back with a reinstall), or gone with --purge
    for a in $(cat "$D/state/apps.installed" 2>/dev/null); do
        if [ "$1" = --purge ]; then pm uninstall "$a" >/dev/null 2>&1 && log "removed $a (a mod's app)"
        else pm disable "$a" >/dev/null 2>&1 && log "turned off $a (a mod's app; its data stays)"; fi
    done
    [ -s "$D/state/apps.installed" ] && : > "$D/state/apps.alloff"   # a reinstall turns them on again
fi
rm -f "$D/installed.txt" "$D/hook/enable" "$D/public/HmgApi.apk" "$D/HmgApi.apk" "$D/open.sh" "$D/hook-check.sh" "$D/after-nemesis.sh" "$D/boot.sh" \
    "$D/public/after-nemesis" "$D/state/nemesis.seen" "$ROOT/data/data/com.android.launcher3/files/hmgapi-seeded-menu.json"

# 6. NEMESIS's package list: HMG-API and its mods off it too, the mods first (they depend on
# HMG-API's package). HMGAPI_NEMESIS_SYNC=1: their scripts only unlist (refreshed first: an
# older package's copies would uninstall again). Not when NEMESIS runs this: it's unlisting it already.
N=$ROOT/system/xbin/nemesis
unlist() {   # unlist <package dir> [quiet]: 0 if NEMESIS unlisted it
    [ -f "$1/NEMESIS.data" ] || return 1
    id=${1##*/}
    t=$D/nemesis/scripts; [ "$id" = hmgapi ] || t=$D/nemesis/mod/scripts
    [ -d "$t" ] && [ -d "$1/scripts" ] && cp "$t"/*.sh "$1/scripts/" 2>/dev/null
    if r=$(HMGAPI_NEMESIS_SYNC=1 "$N" uninstall "$id" 2>&1); then log "NEMESIS: $id unlisted"; return 0; fi
    [ -n "$2" ] || log "NEMESIS: couldn't unlist $id ($r): uninstall it in NEMESIS Manager"
    return 1
}
if [ "$HMGAPI_FROM_NEMESIS" != 1 ] && [ -x "$N" ] && [ -d "$ROOT/data/nemesis/apps" ]; then
    # a mod's package can depend on another's (its "requires"), and NEMESIS won't unlist that
    # one while it's listed (exit 4): go round until a round unlists nothing (at most 20)
    n=0 more=1
    while [ -n "$more" ] && [ $n -lt 20 ]; do
        n=$((n + 1)) more=
        for a in "$ROOT"/data/nemesis/apps/hmgapi.*; do unlist "$a" quiet && more=1; done
    done
    for a in "$ROOT"/data/nemesis/apps/hmgapi.* "$ROOT/data/nemesis/apps/hmgapi"; do unlist "$a"; done
fi
if [ "$HMGAPI_SOURCE" = usb ]; then RESTART_BY=auto; else RESTART_BY=owner; fi
progress_end done "HMG-API uninstalled." $RESTART_BY
if [ "$1" = --purge ]; then
    rm -r "$D"
    echo "removed /data/hmgapi (mods, settings, backups)"
else
    log "kept /data/hmgapi (mods, settings and stock backups); uninstall with --purge to remove it"
fi
echo "HMG-API uninstalled. Restart the head unit."
