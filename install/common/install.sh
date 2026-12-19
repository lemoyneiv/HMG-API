#!/system/bin/sh
# HMG-API: install or update on the head unit, from an unpacked payload folder.
# Every way in (adb script, NEMESIS package, USB stick) ends up here, as full root:
#   sh install.sh <payload dir>
# Puts hmgapid, lpatch, the zygote wrapper, the hook loader and runtime in /system,
# adds the boot hook, installs the HMG-API app, and turns the hooks on at the next
# restart. Every /system file it replaces is backed up once (stock bytes, md5
# checked) into /data/hmgapi/stock; uninstall.sh puts them back.
# HMGAPI_FORCE=1: go on when app_process isn't a known stock build (own risk). For maintainers only,
# over adb, for now: no USB stick file sets it and no message names it (the stick's HMGAPI/FORCE is
# off in troubleshooter and the NEMESIS package's postinstall, for putting back later).
# ROOT prefixes every path, for off-car tests only.
umask 077
# a cut-off install can leave /system half changed: a dropped reader of its output (adb, the
# NEMESIS Manager or Engineering Mode screen closed, say by the reverse camera taking over) or a
# hang-up doesn't end it. Each file still goes in whole (copied beside, synced, renamed), for a
# reset or a SIGKILL.
trap '' HUP PIPE INT TERM
P=${1:-${0%/*}}
ROOT=${ROOT:-}
. "$P/lib.sh"
D=$ROOT/data/hmgapi
LOG=$D/install.log
VERSION=$(cat "$P/VERSION" 2>/dev/null)

mkdir -p "$D" 2>/dev/null

capcheck() {
    [ "${CAPCHECK:-1}" = 1 ] || return 0
    local k v
    while read k v; do [ "$k" = "CapEff:" ] && break; done < /proc/self/status
    v=${v#????????}
    [ $((0x$v & 0x200003)) = $((0x200003)) ] && return 0
    echo "FAIL: not full root (CapEff ${v}). From adb, use install/adb/hmgapi-adb.sh, or run it"
    echo "through the NEMESIS daemon (a non-SUID copy of nemesis) or hmgapid."
    exit 1
}

# remount rw|ro: NEMESIS if it's there, else a running hmgapid, else toolbox
# mount (refused on these units, even as root, except in the DSP OTA's process,
# where the USB installer runs)
# hmgapid's remount is a socket call, not a system call: the payload's hmgapid is the
# client here and it needs a daemon listening on @hmgapid. One is up already on a unit
# that has HMG-API (the zygote wrapper starts it), and on a NEMESIS unit the first line
# does the work -- but on a first install with neither there is none, because this script
# only starts one further down, after the remount. So start the payload's own when
# nothing answers, once per run.
DAEMON_TRIED=
remount() {
    [ -n "$ROOT" ] && [ "$HMGAPI_TEST_REMOUNT" != 1 ] && return 0
    # NEMESIS 1.17.1+ keeps LivePatch farms read-only after a plain remount.
    # Bypass them while writing; ordinary remount ro restores them. Older
    # NEMESIS rejects the flag, so fall back to its existing remount command.
    if [ -x "$ROOT/system/xbin/nemesis" ]; then
        if [ "$1" = rw ]; then
            "$ROOT/system/xbin/nemesis" remount rw --bypass-livepatch >/dev/null 2>&1 && return 0
        fi
        "$ROOT/system/xbin/nemesis" remount "$1" >/dev/null 2>&1 && return 0
    fi
    [ -n "$ROOT" ] && return 1
    if [ -z "$DAEMON_TRIED" ] && ! "$P/hmgapid" ping >/dev/null 2>&1; then
        DAEMON_TRIED=1
        "$P/hmgapid" daemon >/dev/null 2>&1 && log "started hmgapid from the payload (nothing was listening)"
    fi
    "$P/hmgapid" remount "$1" >/dev/null 2>&1 && return 0
    mount -o remount,"$1" /system >/dev/null 2>&1
}

# put <payload file> <path> <mode> <group>: copy, md5 check, rename into place
put() {
    local src=$P/$1 dst=$ROOT$2 want
    want=$(sum "$src")
    [ "$(sum "$dst")" = "$want" ] && return 0
    cp "$src" "$dst.hmgapi-new" || fail "copy $1"
    chmod "$3" "$dst.hmgapi-new"; chown root:"$4" "$dst.hmgapi-new" 2>/dev/null
    [ "$(sum "$dst.hmgapi-new")" = "$want" ] || { rm -f "$dst.hmgapi-new"; fail "md5 mismatch after copying $1"; }
    sync   # on disk before the rename: a reset right after it never leaves an empty file (no zygote)
    mv "$dst.hmgapi-new" "$dst" || { rm -f "$dst.hmgapi-new"; fail "rename onto $2"; }
    log "installed $2"
}

# backup <path> [<from>]: the stock file, once (a later install never overwrites it); <from>
# when the stock bytes are in another file (app_process.real under NEMESIS's script)
backup() {
    local src=$ROOT${2:-$1} bak=$D/stock$1
    [ -f "$bak" ] && return 0
    mkdir -p "${bak%/*}" || fail "backup folder for $1"
    if [ -f "$src" ]; then
        # copied beside it, checked, then renamed: a copy that fails or is cut off never leaves a
        # short file under the backup's own name, which the next install would keep ("once") and
        # an uninstall could put back
        rm -f "$bak.hmgapi-new"
        cp "$src" "$bak.hmgapi-new" || { rm -f "$bak.hmgapi-new"; fail "backup $1"; }
        [ "$(sum "$bak.hmgapi-new")" = "$(sum "$src")" ] || { rm -f "$bak.hmgapi-new"; fail "backup md5 mismatch for $1"; }
        mv "$bak.hmgapi-new" "$bak" || { rm -f "$bak.hmgapi-new"; fail "backup $1"; }
    else
        : > "$bak.absent"
        : > "$bak"
    fi
}

capcheck
install_lock
log "HMG-API $VERSION install $(date)"
# the progress screen (lib.sh, progress_begin): 6 steps
if [ -f "$D/installed.txt" ]; then progress_begin update 6; else progress_begin install 6; fi
gear_gate "the install"   # only in P, before anything changes (lib.sh); a refusal shows on the progress screen
progress 1 "Checking the download and this head unit"

# NEMESIS installed: a new install stops before anything changes (lib.sh, nemesis_installed). Every
# route (USB, adb, the app, NEMESIS's own package) ends here. HMG-API already on the unit: updated
# or repaired as before (hmgapi_on_unit)
if [ "$HMGAPI_WITH_NEMESIS" != 1 ] && nemesis_installed; then
    hmgapi_on_unit || fail "$(nemesis_stop)"
    log "NEMESIS is installed too: updating the HMG-API that's already here (a new install wouldn't go ahead)"
fi

# the payload is whole
while read m f; do
    [ -n "$f" ] || continue
    [ "$(sum "$P/$f")" = "$m" ] || fail "payload file $f is damaged or missing (copy it again)"
done < "$P/MANIFEST"
# ... the hook maps too (MAPS.md5, in the MANIFEST, lists them), before anything changes
if [ -s "$P/MAPS.md5" ]; then
    [ -d "$P/maps" ] || fail "the hook maps folder (payload/maps) is missing: unzip the download again, onto the stick itself (see the README). Nothing was changed."
    while read m f; do
        [ "$(sum "$P/$f")" = "$m" ] || fail "hook map file $f is damaged or missing (copy the payload again). Nothing was changed."
    done < "$P/MAPS.md5"
fi

# a dev build from before the rename (Leafia) has its own wrapper in place: it uninstalls itself first
if [ -f "$ROOT/system/bin/app_process.leafia-stock" ]; then
    fail "an earlier dev build (Leafia) is installed. Uninstall it first, as root: sh /data/leafia/uninstall.sh (then restart). Nothing was changed."
fi

# app_process: stock (a known build), or already our wrapper. Under NEMESIS 1.17's LivePatch
# script both live in app_process.real, and app_process stays NEMESIS's; when an older HMG-API
# wrote over that script, both files get the wrapper (lib.sh, zygote_files). Z: the one checked
# and kept: a known stock build among them, else the last (.real when there is one)
ZS=$(zygote_files)
[ -n "$ZS" ] || fail "app_process is NEMESIS LivePatch's script but app_process.real, the binary it runs, is missing, so nothing was changed. Please send this line to the HMG-API maintainers."
nemesis_livepatch && log "app_process: NEMESIS LivePatch's script, which runs app_process.real: HMG-API's wrapper goes there"
Z=; ZSTOCK=
for z in $ZS; do
    Z=$z; s=$(sum "$ROOT$z")
    while read m label; do [ "$m" = "$s" ] && [ -z "$ZSTOCK" ] && ZSTOCK=$z; done < "$P/stock.txt"
done
[ -n "$ZSTOCK" ] && Z=$ZSTOCK
B=$ROOT$Z
KEEP=$ROOT/system/bin/app_process.hmgapi-stock
BAK=$D/stock/system/bin/app_process
WRAP=$(sum "$P/app_process")
HAVE=$(sum "$B")
known=
while read m label; do [ "$m" = "$HAVE" ] && known=$label; done < "$P/stock.txt"
# an update only when the stock copy is there: our wrapper (or an older one, with the backup)
# runs app_process.hmgapi-stock, and an update never makes that copy
RESCUE=
# an HMG-API wrapper, never stock: this release's (by md5, $WRAP), or any version's (each names
# app_process.hmgapi-stock): lib.sh, is_wrapper
# the stock copy must be stock: one that is itself a wrapper (a forced install over an older
# wrapper made those) runs itself, and no zygote starts. Refused whatever HMGAPI_FORCE says (#400)
if [ -f "$KEEP" ] && is_wrapper "$KEEP"; then
    fail "app_process.hmgapi-stock, the stock copy HMG-API's wrapper runs, is itself an HMG-API wrapper, so nothing was changed. Android won't start after the next restart: see https://github.com/Open-HMG/HMG-API/issues/397"
fi
# never stock: an HMG-API wrapper, NEMESIS 1.17's LivePatch script, or anything that isn't a binary
# (lib.sh, not_stock)
# a release before #396, forced (HMGAPI_FORCE) over NEMESIS 1.17's script, took the script for
# stock: app_process.hmgapi-stock and the backup are NEMESIS's script, and the stock binary is
# only in app_process.real, where NEMESIS keeps it. Taken for an update, its wrapper went over
# .real: the wrapper ran the script, the script the wrapper, and no zygote started (1.1.0-rc.9,
# #397). Installed again from .real instead, as a new install (the stock copy and the backup
# taken from it); with no stock .real, refused whatever HMGAPI_FORCE says. With no .real at all,
# NEMESIS was uninstalled since (its uninstall moves .real back to app_process): the stock binary
# is $Z then, the zygote file found above, and refusing would leave only the older release's own
# uninstall, which asks for FORCE and writes the script over app_process with NEMESIS gone
LPFIX=
if [ -f "$KEEP" ] && is_livepatch_script "$KEEP"; then
    RL=$ROOT/system/bin/app_process.real; RZ=/system/bin/app_process.real
    [ -f "$RL" ] || { RL=$B; RZ=$Z; }
    [ -f "$RL" ] && ! not_stock "$RL" \
        || fail "app_process.hmgapi-stock, the stock copy HMG-API's wrapper runs, is NEMESIS LivePatch's script (an older release installed with FORCE), and ${RZ#/system/bin/} isn't a stock binary either, so nothing was changed. Android may not start after the next restart: see https://github.com/Open-HMG/HMG-API/issues/397"
    LPFIX=1; Z=$RZ; B=$RL; HAVE=$(sum "$B")
    known=
    while read m label; do [ "$m" = "$HAVE" ] && known=$label; done < "$P/stock.txt"
    log "app_process.hmgapi-stock is NEMESIS LivePatch's script, not stock (an older release installed with FORCE, #397): installing again from ${Z#/system/bin/}, the stock binary"
fi
if [ -n "$LPFIX" ]; then
    if [ -n "$known" ]; then log "${Z#/system/bin/}: stock ($known)"
    elif [ "$HMGAPI_FORCE" = 1 ]; then log "WARNING: ${Z#/system/bin/} md5 $HAVE isn't a known stock build; HMGAPI_FORCE=1, going on at your own risk"
    else fail "${Z#/system/bin/} md5 $HAVE isn't a known stock build, so nothing was changed. $ASK_BUILD, and we'll add your build."
    fi
# an older wrapper with its stock copy there counts as an update too: after a factory reset wipes
# /data/hmgapi (backup and all) while HMG-API stays on /system, HAVE is an older wrapper and BAK is
# gone. Forcing that took the wrapper for stock and wrote it over the stock copy (#400)
elif [ -f "$KEEP" ] && { [ "$HAVE" = "$WRAP" ] || [ -f "$BAK" ] || is_wrapper "$B"; }; then
    log "app_process: HMG-API's wrapper is in place (stock kept as app_process.hmgapi-stock)"
    UPDATE=1
    # the stock copy by the md5 of the whole file, as a new install checks app_process: not_stock
    # below only sees whether it starts like a binary, and a copy cut short, zero-filled or
    # otherwise damaged would pass that, then start no zygote. One that isn't a known stock build
    # comes back from the backup when that is one (as RESCUE does for a missing copy); with
    # neither known, refused as a new install is (HMGAPI_FORCE: maintainers only)
    KS=$(sum "$KEEP"); kk=
    while read m label; do [ "$m" = "$KS" ] && kk=$label; done < "$P/stock.txt"
    RBAK=$(sum "$BAK"); rk=
    [ -n "$RBAK" ] && while read m label; do [ "$m" = "$RBAK" ] && rk=$label; done < "$P/stock.txt"
    if [ -n "$kk" ]; then
        log "app_process.hmgapi-stock: stock ($kk)"
    elif [ -n "$rk" ]; then
        log "app_process.hmgapi-stock md5 $KS isn't a known stock build (a copy cut short or damaged?): putting it back from the stock backup ($rk)"
        RESCUE=1
    elif [ "$HMGAPI_FORCE" = 1 ]; then
        log "WARNING: app_process.hmgapi-stock md5 $KS isn't a known stock build, and there's no stock backup to put back; HMGAPI_FORCE=1, going on at your own risk"
    else
        fail "app_process.hmgapi-stock, the stock copy HMG-API's wrapper runs, has md5 $KS, which isn't a known stock build (it may have been cut short or damaged), and there's no stock backup to put it back from, so nothing was changed. $ASK_BUILD, and we'll add your build."
    fi
elif [ ! -f "$KEEP" ] && { [ "$HAVE" = "$WRAP" ] || is_wrapper "$B"; }; then
    # an HMG-API wrapper (this release's, or an older one: every version names
    # app_process.hmgapi-stock) with its stock copy gone: what an older uninstall leaves on NEMESIS
    # 1.17 after a restart (#397: NEMESIS's script back at app_process, .real still the wrapper).
    # The next restart would start nothing. A plain uninstall keeps the backup: if it's a known
    # stock build, the copy comes back from it. Still an update, so the firmware-reset step below
    # keeps the backups. Before HMGAPI_FORCE: forcing over a wrapper took it for a new stock build,
    # dropped the real stock backup as an old firmware's and kept the wrapper as "stock" (#398)
    RBAK=$(sum "$BAK"); rk=
    [ -n "$RBAK" ] && while read m label; do [ "$m" = "$RBAK" ] && rk=$label; done < "$P/stock.txt"
    [ -n "$rk" ] || fail "${Z#/system/bin/} is HMG-API's wrapper but its stock copy (app_process.hmgapi-stock) is gone, and there's no stock backup to take it from, so nothing was changed. Android won't start after the next restart: see https://github.com/Open-HMG/HMG-API/issues/397"
    log "${Z#/system/bin/}: HMG-API's wrapper, but its stock copy is gone (an older uninstall, #397): putting it back from the stock backup ($rk)"
    UPDATE=1; RESCUE=1
elif [ -n "$known" ]; then
    log "app_process: stock ($known)"
elif [ "$HMGAPI_FORCE" = 1 ]; then
    log "WARNING: app_process md5 $HAVE isn't a known stock build; HMGAPI_FORCE=1, going on at your own risk"
else
    fail "app_process md5 $HAVE isn't a known stock build, so nothing was changed. $ASK_BUILD, and we'll add your build."
fi

# Before anything changes: the wrapper runs app_process.hmgapi-stock, so what that file is (an
# update) or will be made from (the backup when it's being put back, else $Z) must be a stock
# binary. Checked again below, on the file itself, right before the wrapper goes in.
if [ -n "$RESCUE" ]; then KSRC=$BAK; elif [ -n "$UPDATE" ]; then KSRC=$KEEP; else KSRC=$B; fi
if not_stock "$KSRC"; then
    fail "${KSRC#$ROOT} isn't a stock binary (an HMG-API wrapper, NEMESIS LivePatch's script, another script or an empty file), and HMG-API's wrapper would run it as the stock app_process, so nothing was changed. Please send this line to the HMG-API maintainers."
fi

# a firmware update since HMG-API was installed put /system back to stock: the wrapper and its
# stock copy are gone, but /data/hmgapi still says installed (or an uninstall afterwards left
# the firmware-reset mark, or the app_process backup isn't this stock). The backups and records
# hold the old firmware's bytes, which must never go back: they're dropped (the engine's own:
# engine firmware-reset, from the payload's jar) and this install starts from the files as they are.
if [ -z "$UPDATE" ] && [ -z "$LPFIX" ] && { [ -f "$D/installed.txt" ] || [ -f "$D/firmware-reset" ] || { [ -s "$BAK" ] && [ "$(sum "$BAK")" != "$HAVE" ]; }; }; then
    log "a firmware update replaced /system since HMG-API was installed: starting again from the new firmware's files"
    r=
    if [ -z "$ROOT" ]; then
        r=$(CLASSPATH=$P/hmgapi-hook.jar ANDROID_ROOT=/system ANDROID_DATA=/data /system/bin/app_process /system/bin hmgapi.engine.Engine firmware-reset 2>&1) \
            || fail "engine firmware-reset: $r. Nothing on /system was changed."
    elif [ -n "$HMGAPI_TEST_ENGINE" ]; then
        r=$($HMGAPI_TEST_ENGINE firmware-reset 2>&1) || fail "engine firmware-reset: $r. Nothing on /system was changed."
    fi
    [ -n "$r" ] && log "$r"
    for f in /system/bin/app_process /system/etc/install-recovery.sh /system/etc/qb_runtime.sh; do
        rm -f "$D/stock$f" "$D/stock$f.absent"
    done
    rm -f "$D/firmware-reset"
    log "the old firmware's backups of app_process and the boot scripts dropped; new ones are taken now"
fi

# this boot's boot steps are done: an install does what they would (the app, the NEMESIS
# sync). NEMESIS starts HMG-API's boot service after an install, and after each listing
# the sync makes; on a unit that started with an older hmgapid there's no marker yet, and
# boot.sh's engine recover would then undo a waiting trial in the middle of this install
echo > "$ROOT/dev/.hmgapi-boot" 2>/dev/null || true   # not ":": a failed redirect on a special builtin ends the script

progress 2 "Saving stock copies of the files HMG-API changes"
# /data/hmgapi: root only (NEMESIS runs commands with umask 0)
for d in "" /stock /state /mods /settings /hook /inbox /dalvik-cache /public; do
    mkdir -p "$D$d" && chmod 700 "$D$d" || fail "make $D$d"
done
# apps may traverse (not list) /data/hmgapi and mods, and read public/ (live state)
chmod 711 "$D" "$D/mods"; chmod 755 "$D/public"
[ -f "$D/settings/hmgapi.json" ] || echo '{"updates": false}' > "$D/settings/hmgapi.json"
chmod 600 "$D/settings/hmgapi.json"

# the backup is the stock bytes: on an update the wrapper is in $Z and the stock copy in $KEEP, so a
# missing backup (a factory reset wiped /data/hmgapi) comes from $KEEP, and one taken from a wrapper
# by an older install is taken again (#400). Otherwise from $Z, the stock binary
if [ -s "$BAK" ] && is_wrapper "$BAK" && [ -f "$KEEP" ]; then
    log "app_process backup: an HMG-API wrapper, not stock (an older install after /data was wiped): taking it again from app_process.hmgapi-stock"
    rm -f "$BAK" "$BAK.absent"
fi
if [ -s "$BAK" ] && is_livepatch_script "$BAK"; then
    log "app_process backup: NEMESIS LivePatch's script, not stock (an older release installed with FORCE): taking it again"
    rm -f "$BAK" "$BAK.absent"
fi
# ... and one that isn't the bytes it was taken from: an install that failed or was cut off while
# copying it left a short file, which "once" would keep and an uninstall could put back. On an
# update a backup that is a known stock build stays, even when it differs from the stock copy:
# this is about a short or damaged copy, and one of those never has a build's md5 from stock.txt,
# so a known build is a whole stock app_process. The stock copy may also be the one stock.txt
# doesn't know (a forced install), and then the backup is the only bytes here known to be good.
# No order of events is known to leave the two different: a firmware install takes the stock copy
# away with the wrapper, and the install after it takes both again.
if [ -n "$UPDATE" ] && [ -z "$RESCUE" ]; then BSRC=$KEEP; else BSRC=$B; fi
if [ -s "$BAK" ] && [ -z "$RESCUE" ] && [ "$(sum "$BAK")" != "$(sum "$BSRC")" ]; then
    bk=
    [ -n "$UPDATE" ] && { s=$(sum "$BAK"); while read m label; do [ "$m" = "$s" ] && bk=$label; done < "$P/stock.txt"; }
    if [ -z "$bk" ]; then
        log "app_process backup: not the bytes of ${BSRC#$ROOT} (a copy that was cut off?): taking it again"
        rm -f "$BAK" "$BAK.absent"
    fi
fi
if [ -n "$UPDATE" ] && [ -z "$RESCUE" ]; then
    backup /system/bin/app_process /system/bin/app_process.hmgapi-stock
else
    backup /system/bin/app_process "$Z"
fi
[ -s "$BAK" ] && not_stock "$BAK" && fail "the app_process backup isn't a stock binary (an HMG-API wrapper, NEMESIS LivePatch's script or not a binary), so nothing on /system was changed. Please send this line to the HMG-API maintainers."
# the zygote wrapper falls back to the backup for every app_process caller, the shell user's
# am and pm too: anyone may reach and run it (folders traversable, not listable), as on /system
[ -s "$BAK" ] && { chmod 711 "$D/stock" "$D/stock/system" "$D/stock/system/bin"; chmod 755 "$BAK"; }
backup /system/etc/install-recovery.sh
backup /system/etc/qb_runtime.sh
# the engine's HTTPS (the catalogue and updates over home Wi-Fi, Catalog): in /data, nothing on
# /system for it. Before /system changes: a failure here would otherwise stop the install with
# the wrapper and boot hook in but the maps, the app and the records after it skipped
if [ -f "$P/libhmgapi_fetch.so" ]; then
    mkdir -p "$D/lib" && cp "$P/libhmgapi_fetch.so" "$D/lib/libhmgapi_fetch.so.new" && chmod 644 "$D/lib/libhmgapi_fetch.so.new" \
        && mv "$D/lib/libhmgapi_fetch.so.new" "$D/lib/libhmgapi_fetch.so" || fail "keep the engine's HTTPS library in $D/lib, so nothing on /system was changed"
fi
# the audio effects test-load (a mod's effect library run once in a throwaway process before it
# goes in Android's effects list, AudioEffects.tryLoad): in /data too
if [ -f "$P/libhmgapi_fxprobe.so" ]; then
    mkdir -p "$D/lib" && cp "$P/libhmgapi_fxprobe.so" "$D/lib/libhmgapi_fxprobe.so.new" && chmod 644 "$D/lib/libhmgapi_fxprobe.so.new" \
        && mv "$D/lib/libhmgapi_fxprobe.so.new" "$D/lib/libhmgapi_fxprobe.so" || fail "keep the audio effects test-load library in $D/lib, so nothing on /system was changed"
fi

progress 3 "Putting HMG-API's files on /system"
# NEMESIS may take farms down before its underlying remount fails. fail()
# must restore them even when no writable remount ultimately succeeds.
REMOUNTED=1
remount rw || fail "can't remount /system rw (needs NEMESIS or a running hmgapid)"
# Check every destination before putting any runtime files on /system. A
# successful remount alone does not prove that each directory accepts writes.
for d in /system/bin /system/lib /system/framework /system/etc; do
    t=$ROOT$d/.hmgapi-write-test-$$
    rm -f "$t" 2>/dev/null
    if (set -C; : > "$t") 2>/dev/null; then
        rm -f "$t" || fail "can't remove the write check in $d; no runtime files were installed"
    else
        fail "can't write $d; no runtime files were installed on /system. See https://github.com/Open-HMG/HMG-API/issues/477"
    fi
done
put hmgapid /system/bin/hmgapid 755 shell
put lpatch /system/bin/lpatch 755 shell
put libhmgapi_hook.so /system/lib/libhmgapi_hook.so 644 root
put hmgapi-hook.jar /system/framework/hmgapi-hook.jar 644 root
rm -f "$ROOT/data/dalvik-cache/system@framework@hmgapi-hook.jar@classes.dex"
if [ -z "$UPDATE" ]; then
    not_stock "$B" && fail "${Z#/system/bin/} is an HMG-API wrapper or NEMESIS LivePatch's script, not a stock app_process, so it can't be kept as the stock copy; nothing was changed"
    cp "$B" "$KEEP.hmgapi-new" || fail "copy app_process"
    chmod 755 "$KEEP.hmgapi-new"; chown root:shell "$KEEP.hmgapi-new" 2>/dev/null
    [ "$(sum "$KEEP.hmgapi-new")" = "$HAVE" ] || { rm -f "$KEEP.hmgapi-new"; fail "app_process copy md5 mismatch"; }
    sync
    mv "$KEEP.hmgapi-new" "$KEEP" || fail "keep stock app_process"
elif [ -n "$RESCUE" ]; then
    cp "$BAK" "$KEEP.hmgapi-new" || fail "copy the app_process backup"
    chmod 755 "$KEEP.hmgapi-new"; chown root:shell "$KEEP.hmgapi-new" 2>/dev/null
    [ "$(sum "$KEEP.hmgapi-new")" = "$RBAK" ] || { rm -f "$KEEP.hmgapi-new"; fail "app_process backup copy md5 mismatch"; }
    sync
    mv "$KEEP.hmgapi-new" "$KEEP" || fail "keep stock app_process"
    log "app_process.hmgapi-stock: back from the stock backup ($RBAK)"
fi
# on storage before anything runs it: a new file's data can stay in memory for up to ~30 s
# (the kernel's writeback; a rename onto a new name doesn't force it out, a rename over an
# existing file does). The wrapper below goes over app_process (or .real) and so reaches
# storage at once; a hard reset (Reset pinhole, power loss) before this sync could then leave
# the wrapper running an empty stock copy: no zygote, and no stock app_process left on /system
sync
# the last word before the wrapper goes in: it runs app_process.hmgapi-stock, which must be a
# stock binary, or no zygote starts
[ -f "$KEEP" ] && ! not_stock "$KEEP" || fail "app_process.hmgapi-stock isn't a stock binary, so the wrapper wasn't written (HMG-API's other files are, harmless without it). Please send this line to the HMG-API maintainers."
for z in $ZS; do put app_process "$z" 755 shell; done
progress 4 "Adding HMG-API's boot step"
hook_add /system/etc/install-recovery.sh top || fail "boot hook in install-recovery.sh"
hook_add /system/etc/qb_runtime.sh end || fail "boot hook in qb_runtime.sh"
sync
remount ro || log "note: /system stays rw until the next restart (it's busy; NEMESIS also mounts it rw at boot)"
REMOUNTED=

# hooks on at the next restart (the zygote wrapper's boot guard counts from 0)
echo 0 > "$D/hook/starts"
rm -f "$D/hook/boot" "$D/hook/tripped" "$D/hook/disable"
: > "$D/hook/enable"

# what's installed, for uninstall.sh and the app
{
    echo "version $VERSION"
    echo "build $(cat "$P/BUILD" 2>/dev/null)"
    echo "date $(date)"
    for f in /system/bin/hmgapid /system/bin/lpatch /system/lib/libhmgapi_hook.so /system/framework/hmgapi-hook.jar; do
        echo "file $(sum "$ROOT$f") $f"
    done
    echo "file $(sum "$B") /system/bin/app_process"   # the wrapper, wherever it is ($Z)
} > "$D/installed.txt"
cp "$P/uninstall.sh" "$P/lib.sh" "$P/stock.txt" "$P/app-pending.sh" "$P/hook-check.sh" "$P/boot.sh" "$P/wake.sh" "$D/" && chmod 700 "$D/uninstall.sh" "$D/app-pending.sh" "$D/hook-check.sh" "$D/boot.sh" "$D/wake.sh"
# open.sh (NEMESIS Manager's Launch, adb) installs the app from this copy if it's missing, then opens it
cp "$P/app-open.sh" "$D/open.sh" && chmod 700 "$D/open.sh" || fail "keep open.sh"
# boot.sh opens the app once after the restart, so the owner sees HMG-API's status without the tile
mkdir -p "$D/state" && : > "$D/state/open-once" || log "note: the app won't open by itself after the restart (open it from its tile)"
cp "$P/HmgApi.apk" "$D/HmgApi.apk" && chmod 644 "$D/HmgApi.apk" || fail "keep a copy of the app"
# HMG-API's NEMESIS scripts and incompatible packages: engine nemesis-sync lists HMG-API and its mods in NEMESIS with them
if [ -d "$P/nemesis" ]; then
    rm -rf "$D/nemesis" && cp -r "$P/nemesis" "$D/nemesis" && chmod -R 700 "$D/nemesis" || fail "keep the NEMESIS scripts"
fi

progress 5 "Copying the hook maps"
# the hook maps (HMG-API runs only on a car with a good one): replaced as a whole
if [ -d "$P/maps" ]; then
    rm -r "$D/maps.new" 2>/dev/null
    cp -r "$P/maps" "$D/maps.new" || fail "copy the hook maps"
    while read m f; do
        [ "$(sum "$D/maps.new/${f#maps/}")" = "$m" ] || fail "hook map file $f is damaged (copy the payload again)"
    done < "$P/MAPS.md5"
    # on storage before the old maps go: the md5 check above reads the copies back from memory, so
    # it passes before they're written out, and a unit that lost power in the next half minute
    # could keep a map file of all zeros (#470: every map-car failed on it until a reinstall)
    sync
    rm -r "$D/maps" 2>/dev/null
    mv "$D/maps.new" "$D/maps" || fail "put the hook maps in place"
    chmod -R 700 "$D/maps" 2>/dev/null
    sync   # the swap too
    log "hook maps: $(grep -c car.json "$P/MAPS.md5") car(s)"
fi

# start hmgapid now if none runs. A running one (maybe an older build) is left
# alone: this script may be its child (hmgapid sh), and the restart swaps it.
if [ -z "$ROOT" ] && ! /system/bin/hmgapid ping >/dev/null 2>&1; then
    /system/bin/hmgapid daemon >/dev/null 2>&1
elif [ -z "$ROOT" ]; then
    # the running vehicle service still has the old jar loaded
    /system/bin/hmgapid service-restart hmgapi vehicle >/dev/null 2>&1 && log "restarted the vehicle service"
fi

# the app: pm only takes our signature while sys.boot_completed is 0 (OEM
# allowlist), so set it for the pm call only. Android down: app-pending.sh puts it
# in once Android is up (started now, and by the boot hook until it's in).
# Failed with Android up: kept waiting like that, so the next restart tries again (the boot
# hook), and NEMESIS Manager's Launch (or open.sh over adb) tries at once.
# pm installs from public/ (644): the package manager reads the file through a helper
# that isn't root, and $P can be root-only (the USB installer stages it with umask 077:
# INSTALL_FAILED_INVALID_URI, #187).
# HMGAPI_TEST_ANDROID: off-car tests take this branch with stand-ins for pm, getprop and am.
progress 6 "Installing the HMG-API app"
cp "$P/HmgApi.apk" "$D/public/HmgApi.apk" && chmod 644 "$D/public/HmgApi.apk" || fail "keep the app for later"
if { [ -z "$ROOT" ] || [ "$HMGAPI_TEST_ANDROID" = 1 ]; } && [ "$(getprop sys.boot_completed)" = 1 ]; then
    setprop sys.boot_completed 0
    r=$(pm install -r "$D/public/HmgApi.apk" 2>&1)
    setprop sys.boot_completed 1
    case "$r" in
        *Success*) rm -f "$D/public/HmgApi.apk"; log "installed the HMG-API app"
            progress_show ;;   # now there's an app to show it (an update's install closed the old one)
        *)
            log "WARNING: the HMG-API app didn't install: $r. It's tried again at the next restart; or NEMESIS Manager > HMG-API > Launch, or over adb: hmgapid sh 'sh /data/hmgapi/open.sh'"
            t="HMG-API: the app didn't install. Restart the head unit to try again, or use Launch in NEMESIS Manager."
            am broadcast -a com.hkmc.intent.action.TOAST -e com.hkmc.intent.extra.TOAST_MESSAGE "$t" --ez com.hkmc.intent.extra.TOAST_POPUPSHOWING true >/dev/null 2>&1 ;;
    esac
else
    [ -n "$ROOT" ] || /system/bin/hmgapid sh "sh /data/hmgapi/app-pending.sh </dev/null >/dev/null 2>&1 &" >/dev/null 2>&1
    log "Android isn't up: the HMG-API app installs by itself once it is"
fi
# the base state (#528: Wi-Fi powered, the client available) and the installed mods' changes,
# now, so they're in at the restart the install asks for anyway (new feature files are read at
# boot). HMG-API's own files are in already, so this never fails the install: a failed apply is
# rolled back by the engine itself (and a cut-off one by boot.sh's recover), and the owner's next
# Apply tries again. The base state's switch: the app's Settings > Wi-Fi, or hmgapi.json "base": false.
if [ "${HMGAPI_SUITE_MANAGED:-}" = 1 ]; then
    log "suite-managed install: deferring engine apply and hook map check until suite mods finish"
else
    r=
    if [ -z "$ROOT" ]; then
        r=$(CLASSPATH=/system/framework/hmgapi-hook.jar ANDROID_ROOT=/system ANDROID_DATA=/data /system/bin/app_process /system/bin hmgapi.engine.Engine apply 2>&1)
        rc=$?
    elif [ -n "$HMGAPI_TEST_ENGINE" ]; then
        r=$($HMGAPI_TEST_ENGINE apply 2>&1)
        rc=$?
    else
        rc=skip
    fi
    case $rc in
        0) log "engine apply (the base state and the mods' changes):"; log "$r" ;;
        skip) ;;
        *) log "WARNING: engine apply didn't finish ($rc): $r"
           log "HMG-API itself is installed; nothing the engine changed stays. Apply changes in the HMG-API app to try again." ;;
    esac
    # the hook map, checked on this car now if it isn't yet (hooks run only with a checked map, and
    # the zygote decides at the next start), and the Car Report when the map isn't verified: no app
    # needed (its tile needs the hooks), no adb, no NEMESIS. HMGAPI_FROM_USB: the report goes on the stick too.
    ICUSB=; [ "$HMGAPI_FROM_USB" = 1 ] && ICUSB=--usb
    if [ -z "$ROOT" ]; then
        log "checking this car's hook map (this can take a minute)"
        r=$(CLASSPATH=/system/framework/hmgapi-hook.jar ANDROID_ROOT=/system ANDROID_DATA=/data /system/bin/app_process /system/bin hmgapi.engine.Engine install-check $ICUSB 2>&1)
        log "$r"
    elif [ -n "$HMGAPI_TEST_ENGINE" ]; then
        r=$($HMGAPI_TEST_ENGINE install-check $ICUSB 2>&1)
        log "$r"
    fi
fi
# NEMESIS's package list: HMG-API and its mods listed there too (not when NEMESIS runs this: it's listing it already)
if [ "$HMGAPI_FROM_NEMESIS" != 1 ] && [ -x "$ROOT/system/xbin/nemesis" ]; then
    if [ -z "$ROOT" ]; then
        r=$(CLASSPATH=/system/framework/hmgapi-hook.jar ANDROID_ROOT=/system ANDROID_DATA=/data /system/bin/app_process /system/bin hmgapi.engine.Engine nemesis-sync 2>&1)
        log "$r"
    elif [ -n "$HMGAPI_TEST_ENGINE" ]; then
        r=$($HMGAPI_TEST_ENGINE nemesis-sync 2>&1)
        log "$r"
    fi
fi
log "HMG-API $VERSION installed. Restart the head unit to turn it on."
# the USB stick restarts the head unit itself; every other route leaves it to the owner
if [ "$HMGAPI_SOURCE" = usb ]; then RESTART_BY=auto; else RESTART_BY=owner; fi
if [ "$P_OP" = update ]; then progress_end done "HMG-API $VERSION updated. Your mods and settings stay." $RESTART_BY
else progress_end done "HMG-API $VERSION installed." $RESTART_BY; fi
