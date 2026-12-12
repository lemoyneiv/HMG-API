#!/system/bin/sh
# NEMESIS preuninstall (full root, a child of the nemesis process). NEMESIS runs it
# for an uninstall and also before an update: its update runs the old package's
# preuninstall with the new package already staged in
# /data/local/tmp/nemesis/stage/hmgapi (native/pkg.c cmd_install). An update keeps
# HMG-API installed: the new postinstall updates it in place, mods and all.
# Only an HMG-API package in the stage counts, and never when the nemesis command
# that runs this is an uninstall: a stage left by an interrupted install mustn't
# turn an uninstall into nothing. A failure here keeps NEMESIS's package (exit 5).
# HMG-API's NEMESIS sync (HMGAPI_NEMESIS_SYNC=1) unlists or re-lists only: HMG-API did (or
# keeps) the real work. Otherwise this uninstalls HMG-API, if it's installed
# (installed.txt: uninstall.sh stays in /data/hmgapi after an uninstall).
umask 077
if [ "$HMGAPI_NEMESIS_SYNC" = 1 ]; then echo "HMG-API's NEMESIS sync: list only, nothing uninstalled"; exit 0; fi
# NEMESIS's wipe ("Wipe NEMESIS" in NEMESIS Manager, nemesis wipe): NEMESIS goes, HMG-API stays.
# NEMESIS 1.17 runs a wipe's hooks with NEMESIS_JOB=wipe, from the wipe's own process. Its
# command line, read here, has its arguments run together (the shell drops the NULs between
# them): a wipe is "nemesis" (the program, bare or with its path, or the nemesis-d copy) followed
# at once by "wipe". An uninstall of a package whose id has "wipe" in it ("nemesis uninstall
# hmgapi.wipe") isn't: the id comes after "uninstall", and no id has a "/".
{ caller=$(cat /proc/$PPID/cmdline); } 2>/dev/null   # cmdline is NUL-separated: bash warns that it drops them (dash and mksh say nothing)
case "$NEMESIS_JOB|$caller" in
    wipe\|*|*\|nemesiswipe*|*\|*/nemesiswipe*|*\|nemesis-dwipe*|*\|*/nemesis-dwipe*) echo "NEMESIS wipe: HMG-API stays installed, only its NEMESIS listing goes"; exit 0 ;;
esac
STAGE=${ROOT:-}/data/local/tmp/nemesis/stage/hmgapi
case $caller in
    *uninstall*) ;;
    *)
        if grep -q '^id=hmgapi$' "$STAGE/NEMESIS.data" 2>/dev/null; then
            echo "update: HMG-API stays installed, the new package updates it"
            exit 0
        fi ;;
esac
export HMGAPI_FROM_NEMESIS=1   # uninstall.sh: NEMESIS is unlisting it already, no NEMESIS sync
ON_UNIT=${ROOT:-}/data/hmgapi/uninstall.sh
UNINSTALL=$ON_UNIT
# A newer installed release knows its own file list and stock builds best.
# Use package recovery for equal/newer payloads or a missing on-unit script.
if [ -f ./payload/uninstall.sh ] && [ -f ./payload/lib.sh ] && [ -s ./payload/stock.txt ]; then
    if [ ! -f "$ON_UNIT" ] || sh -c '. "$1/lib.sh"; payload_uninstaller_ok "$@"' sh ./payload "${ROOT:-}/data/hmgapi/installed.txt" "$ON_UNIT" 2>/dev/null; then
        UNINSTALL=./payload/uninstall.sh
    fi
fi
if [ -f "${ROOT:-}/data/hmgapi/installed.txt" ] && [ -f "$UNINSTALL" ]; then
    exec sh "$UNINSTALL"
fi
# #477: the hook-library copy failed after hmgapid/lpatch but before the record
# and on-unit uninstaller existed. Recovery still validates the stock binary.
# A nonzero result keeps NEMESIS's package listed for another recovery attempt.
if [ -e "${ROOT:-}/system/bin/hmgapid" ] || [ -e "${ROOT:-}/system/bin/lpatch" ] \
    || [ -e "${ROOT:-}/system/bin/app_process.hmgapi-stock" ] \
    || [ -f "${ROOT:-}/data/hmgapi/installed.txt" ]; then
    if [ -f "$UNINSTALL" ] && [ -s "${ROOT:-}/data/hmgapi/stock/system/bin/app_process" ]; then
        echo "HMG-API's install is incomplete: removing it with the recovery uninstaller"
        exec sh "$UNINSTALL"
    fi
    echo "HMG-API files remain, but the recovery uninstaller or stock backup is missing. Nothing was removed. See https://github.com/Open-HMG/HMG-API/issues/477"
    exit 1
fi
echo "HMG-API isn't installed"
exit 0
