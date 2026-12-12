#!/system/bin/sh
# HMG-API at boot, once hmgapid is up. Run by `hmgapid boot` (the zygote wrapper at every
# zygote start, the boot hook's one line in install-recovery.sh and qb_runtime.sh, and
# HMG-API's NEMESIS service), detached from its caller, and once per boot: the first call
# runs this, the others stop there. The zygote wrapper's call keeps these steps running
# when a boot script lost the hook (NEMESIS's wipe deletes install-recovery.sh), and
# hook-check.sh below puts the hook back. So nothing here holds a boot script or NEMESIS's start.
# Output: /data/hmgapi/boot.log.
#
# The app's installer if the app is still waiting; hook-check.sh, which puts the boot
# hook back in a boot script something else rewrote; with NEMESIS, two minutes later,
# engine nemesis-sync, so NEMESIS lists what HMG-API has installed. If an engine apply
# was cut off (or a trial is waiting), roll it back, and restart once if anything was
# rolled back (apps may already have loaded the files): in the background, once the car
# is parked (restart_when_parked), never right after power-on.
# ROOT prefixes every path, for off-car tests only (HMGAPI_PARK_POLL, _TRIES and _HOLD too).
umask 077
ROOT=${ROOT:-}
if [ -z "$ROOT" ]; then
    # what hmgapid gives its commands (the caller's environment is init's or NEMESIS's)
    export PATH=/sbin:/vendor/bin:/system/sbin:/system/bin:/system/xbin
    export LD_LIBRARY_PATH=/vendor/lib:/system/lib
    unset LD_PRELOAD
fi
D=$ROOT/data/hmgapi
H=$ROOT/system/bin/hmgapid
echo "$(date) boot"
rm -f $D/public/restart-needed   # a restart the last boot was waiting for: this start is it

# An install, update or uninstall cut off (a power cut, a restart) leaves the progress file at
# "running" until the next one rewrites it, and the app's progress screen would show it as still
# going. Nothing can be running at this point unless it holds the install lock (lib.sh
# install_lock: a live install.sh, or one just taking it, with no pid yet): otherwise it's
# marked failed, saying it was cut off. Power cuts at every step left a unit that starts and a
# second run that finishes (2026-12-10, an emulated US EV6), so the advice is to run it again.
PG=$D/public/progress
if [ -f "$PG" ] && grep -q '^state=running$' "$PG"; then
    lp=$(cat $ROOT/dev/.hmgapi-install/pid 2>/dev/null)
    # the same live test as lib.sh's lock_live (keep the two alike): lib.sh isn't sourced here
    if [ -n "$lp" ] && grep -q install.sh /proc/$lp/cmdline 2>/dev/null; then
        :   # running now
    elif [ -d $ROOT/dev/.hmgapi-install ] && [ -z "$lp" ]; then
        :   # being taken right now
    else
        # every other line copied as it is (grep, not echo: the unit's mksh expands backslashes in
        # echo's arguments), then the three that change; the app reads key=value lines in any order
        if { grep -v -e '^state=' -e '^result=' -e '^restart=' "$PG"
             echo "state=failed"
             echo "result=It was cut off before it finished (the head unit lost power or restarted). Run it again to finish."
             echo "restart=no"; } > "$PG.new" && chmod 644 "$PG.new" && mv "$PG.new" "$PG"; then
            echo "$(date) progress: an install or uninstall was cut off, marked failed for the app"
        else
            rm -f "$PG.new"
        fi
    fi
fi

# The restart after a rollback, once the car is parked. A restart takes the reverse camera's
# picture away for about a minute (Android shows it on these units), and right after power-on,
# when this runs, the driver may be about to reverse: in P isn't enough then. So it waits, in
# the background, for HMG-API's parked state (the owner's rule: off, in P, the driver got out),
# or in P with the car off; on a car whose power status can't be read, in P for two minutes in
# a row. hmgapid's reboot checks P again. Meanwhile public/restart-needed tells the app (its
# Restart needed pill). With no gear reading for 10 minutes (the vehicle service never came up,
# or the car didn't answer), no restart: the notice stays, and the app's Restart asks
# the owner (the warning plus override). A QuickBoot suspend doesn't end the wait. While the
# car reads as not in P there's no time limit, on purpose: the restart happens the next time
# the car is parked, however long that takes (don't "fix" it with a timeout).
restart_when_parked() {
    local poll=${HMGAPI_PARK_POLL:-10} tries=${HMGAPI_PARK_TRIES:-60} hold=${HMGAPI_PARK_HOLD:-120} unread=0 inp=0 g p k
    echo "rolled back at $(date): restart once the car is parked" > $D/public/restart-needed
    chmod 644 $D/public/restart-needed
    while :; do
        g=-; p=-; k=-
        set -- $($H vehicle gear.park power parked 2>/dev/null)
        while [ $# -ge 2 ]; do
            case $1 in gear.park) g=$2 ;; power) p=$2 ;; parked) k=$2 ;; esac
            shift 2
        done
        case $g in
            1) unread=0; inp=$((inp + 1)) ;;
            0) unread=0; inp=0 ;;
            *) unread=$((unread + 1)); inp=0
               if [ $unread -ge $tries ]; then
                   echo "$(date) no gear reading: not restarting (the app asks the owner)"
                   echo "rolled back at boot; the gear can't be read, so the restart was left to the owner" > $D/public/restart-needed
                   return 0
               fi ;;
        esac
        if [ "$k" = 1 ] || { [ "$g" = 1 ] && [ "$p" != on ] && [ "$p" != - ]; } \
            || { [ "$g" = 1 ] && [ "$p" = - ] && [ $((inp * poll)) -ge $hold ]; }; then
            echo "$(date) parked (gear.park $g, power $p, parked $k): restarting"
            $H reboot && return 0
            echo "$(date) hmgapid didn't restart: waiting again"
        fi
        sleep $poll
    done
}
# Already detached (own session, output to boot.log), so the background jobs start from
# here: through `hmgapid sh` they'd hold its output pipe (mksh's saved fds), and this with it.
if [ -s $D/state/binds.txt ]; then $H binds > $D/binds.log 2>&1 & fi
if [ -f $D/public/HmgApi.apk ]; then sh $D/app-pending.sh </dev/null >/dev/null 2>&1 & fi
# then, after NEMESIS was removed, HMG-API checks its own state once (after-nemesis.sh), with the
# boot line already back
if [ -f $D/hook-check.sh ]; then (sh $D/hook-check.sh; [ ! -f $D/after-nemesis.sh ] || sh $D/after-nemesis.sh) </dev/null >/dev/null 2>&1 & fi
if [ -x $ROOT/system/xbin/nemesis ]; then (sleep 120; $H engine nemesis-sync) </dev/null >$D/nemesis-sync.log 2>&1 & fi
# mods' relocatable native recipes, for this unit's libraries: a library that changed since (a
# firmware update, another package's build of it) gets its sites found once, kept by its md5
if grep -qs '"native_sites"' $D/mods/*/mod.json; then (sleep 60; $H engine sites) </dev/null >$D/sites.log 2>&1 & fi
# the points HMG-API's map lacks only because it's older than them, mapped and checked on this
# car (state/local-map.json): only when the map, the catalogue or the stock files changed since,
# so after an HMG-API install or update. Used from the next start. The owner's switch skips it.
if [ -d $D/maps ] && [ ! -f $D/settings/allow/no_local_points ]; then (sleep 90; $H engine map-car --local --if-needed) </dev/null >$D/map-local.log 2>&1 & fi
# Once after an install or update (install.sh leaves state/open-once): open the HMG-API app
# so the owner sees its status (hooks on or off and why, the map, the Car Report) with no
# tile, NEMESIS or adb, since the tile needs the hooks. Waits for Android and for the app's own
# install (app-pending.sh), gives the launcher and projection apps 20 s, then opens it only on an
# explicit "in P", checked right before opening (a shift out of P during the 20 s is seen):
# HMG-API's vehicle service, else the car's own system service (lib.sh stock_gear_park, no map
# needed). No reading is never taken for P. The flag goes only once open.sh succeeded. Given up
# after an hour: tried again at the next start.
if [ -f $D/state/open-once ]; then (
    step=${HMGAPI_TEST_STEP:-10}; tries=${HMGAPI_TEST_TRIES:-360}; n=0; settled=
    in_p() {
        g=$($H vehicle gear.park 2>/dev/null)
        [ "$g" = "gear.park 1" ] && return 0
        # no reading from the vehicle service (not "not in P"): the car's own service
        [ "$g" != "gear.park 0" ] && [ "$(. $D/lib.sh 2>/dev/null; command -v stock_gear_park >/dev/null 2>&1 && stock_gear_park)" = 1 ]
    }
    while [ $n -lt $tries ]; do
        if [ "$(getprop sys.boot_completed)" = 1 ] && [ ! -f $D/public/HmgApi.apk ]; then
            [ -n "$settled" ] || { sleep ${HMGAPI_TEST_SETTLE:-20}; settled=1; }
            in_p && break
        fi
        sleep $step; n=$((n + 1))
    done
    [ $n -lt $tries ] || { echo "$(date) open-once: Android, the app or P not there within the hour: next start"; exit 0; }
    echo "$(date) open-once: opening the app"
    if sh $D/open.sh; then
        rm -f $D/state/open-once
        echo "$(date) open-once: opened"
    else
        rc=$?
        echo "$(date) open-once: open.sh failed (exit $rc): next start"
    fi
) </dev/null >$D/open-once.log 2>&1 & fi
# a journal, or staged updates an apply put in mods/ (state/staged-swap.json) before it was cut off
if [ -f $D/state/journal.json ] || [ -f $D/state/staged-swap.json ]; then
    # Restart only after a recover that finished (it takes the journal away). One that
    # failed part-way has "rolled back" in its log too and keeps the journal: restarting
    # on that would come straight back here, at every start. It's tried again at the
    # next start instead, and `hmgapid engine recover` says what's wrong.
    if $H engine recover > $D/recover.log 2>&1; then
        if grep -q "rolled back" $D/recover.log || grep -q "trial undone" $D/recover.log; then
            echo "$(date) recover rolled something back: restarting once the car is parked"
            restart_when_parked </dev/null &   # its lines go to boot.log too (this script's output, a file)
        fi
    else
        echo "$(date) recover didn't finish (see $D/recover.log): not restarting, tried again at the next start"
    fi
fi
# Apps an apply stopped (pm disable) while their files changed and never started again: a power
# cut or a killed engine in the middle. Android keeps them off across restarts (GPM, DiPO, iAP2,
# navigation...). pm needs Android up, so once it is, and only with the files put back (the
# engine keeps them off while an unfinished apply's journal is there).
if [ -s $D/state/held.txt ]; then
    (n=0; while [ "$(getprop sys.boot_completed)" != 1 ] && [ $n -lt 300 ]; do sleep 2; n=$((n + 1)); done
     $H engine release-held) </dev/null >$D/held.log 2>&1 &
fi
echo "$(date) boot done"
