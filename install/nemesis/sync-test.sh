#!/bin/sh
# Off-car test of engine nemesis-sync (NemesisSync.java) and the hooks it keeps in an older
# release's NEMESIS listings (install/nemesis/README.md): it never lists anything; it puts
# HMG-API's current hooks in every listing and unlists mods gone from HMG-API; an owner's
# uninstall of a listing in NEMESIS Manager still removes the mod (or HMG-API), and NEMESIS's
# wipe ("Wipe NEMESIS") keeps HMG-API and its mods, only the listings go. A fake head
# unit with hmgapid running the real engine on this JVM, and a fake NEMESIS that runs a
# package's hooks as native/pkg.c does (with the caller's env).
set -e
cd "$(dirname "$0")/../.."
SH=${UNIT_SH:-sh}
CP=$(mktemp -d); T=$(mktemp -d); trap 'rm -rf "$T" "$CP"' EXIT
sh tools/engine-classes.sh "$CP" 2>/dev/null
R=$T/root
fail=0
check() { if [ "$2" = "$3" ]; then echo "ok    $1"; else echo "FAIL  $1: wanted [$2], got [$3]"; fail=1; fi; }
has() { case "$3" in *"$2"*) echo "ok    $1" ;; *) echo "FAIL  $1: wanted [$2] in [$3]"; fail=1 ;; esac; }
hasnt() { case "$3" in *"$2"*) echo "FAIL  $1: [$2] in [$3]"; fail=1 ;; *) echo "ok    $1" ;; esac; }
sig() { java -cp "$CP" hmgapi.engine.Signing "$@"; }
listed() { ls $R/data/nemesis/apps 2>/dev/null | tr '\n' ' '; }
mods() { ls $R/data/hmgapi/mods 2>/dev/null | grep -v '^\.' | tr '\n' ' '; }

# ---- the unit: HMG-API installed (installed.txt, its NEMESIS scripts as install.sh keeps them)
mkdir -p $R/system/bin $R/system/xbin $R/system/etc/permissions $R/data/hmgapi/mods $R/data/hmgapi/settings $R/data/local/tmp/nemesis/stage $R/data/nemesis/apps
printf 'ro.build.product=CVEV.USA.0000.V015.012.260507\npersist.demo=stock\n' > $R/system/build.prop
echo 'echo "uninstall.sh ran"' > $R/data/hmgapi/uninstall.sh
V=$(sed -n 's/.*HMGAPI_VERSION = "\(.*\)";/\1/p' core/runtime/java/hmgapi/engine/Engine.java)   # HMG-API's own version
echo "version $V" > $R/data/hmgapi/installed.txt
N=$R/data/hmgapi/nemesis
mkdir -p $N/scripts $N/mod/scripts
cp install/nemesis/scripts/preuninstall.sh $N/scripts/; cp install/nemesis/mod/scripts/preuninstall.sh $N/mod/scripts/
cat > $R/system/bin/hmgapid <<EOF
#!/bin/sh
case \$1 in
    ping|daemon) exit 0 ;;
    engine) shift; echo "engine \$*" >> $T/calls
        exec env HMGAPI_ROOT=$R HMGAPI_HOST=1 HMGAPI_PRODUCT=CVEV.USA.0000.V015.012.260507 java -cp $CP hmgapi.engine.Engine "\$@" ;;
esac
echo "hmgapid stub: \$*"; exit 2
EOF
chmod 755 $R/system/bin/hmgapid
mkdir -p $T/bin
printf '#!/bin/sh\necho 0\n' > $T/bin/getprop
printf '#!/bin/sh\nexit 0\n' > $T/bin/am
chmod 755 $T/bin/*
eng() { set +e; out=$(env PATH="$T/bin:$PATH" $R/system/bin/hmgapid engine "$@" 2>&1); rc=$?; set -e; }

# NEMESIS: version, uninstall <id> and wipe; hooks as native/pkg.c runs them (cwd the package, the
# caller's environment); every call goes to nemesis.log. Nothing here ever installs a package.
cat > $T/nemesis <<EOF
#!/bin/sh
echo "nemesis \$* sync=\${HMGAPI_NEMESIS_SYNC:-}" >> $T/nemesis.log
[ "\$1" = version ] && { echo 1.17.2; exit 0; }
A=$R/data/nemesis/apps
export ROOT=$R PATH=$T/bin:\$PATH
hook() { [ -f "\$2/\$1" ] || return 0; (cd "\$2" && $SH "\$1"); }
case \$1 in
    uninstall)
        [ -n "\$2" ] && [ -d "\$A/\$2" ] || { echo "not installed: \$2"; exit 3; }
        for o in \$A/*/NEMESIS.data; do   # another package depends on it: exit 4
            case ",\$(sed -n 's/^depends="\(.*\)"\$/\1/p' "\$o")," in *",\$2,"*|*",\$2@"*) echo "dependent \${o%/NEMESIS.data}"; exit 4 ;; esac
        done
        hook scripts/preuninstall.sh "\$A/\$2" || { echo "preuninstall failed: package stays"; exit 5; }
        rm -r "\${A:?}/\${2:?}" ;;
    wipe)   # every package's preuninstall, then the listings go; "wipe job" sets NEMESIS_JOB as 1.17 does
        [ "\$2" = job ] && { NEMESIS_JOB=wipe; export NEMESIS_JOB; }
        for d in \$A/*; do
            [ -d "\$d" ] || continue
            hook scripts/preuninstall.sh "\$d" || { echo "wipe blocked \$d"; exit 5; }
        done
        rm -rf "\${A:?}"/*; echo "ok wiped" ;;
    *) echo "this test's NEMESIS does no \$1"; exit 9 ;;
esac
EOF
chmod 755 $T/nemesis
nlog() { cat $T/nemesis.log 2>/dev/null; : > $T/nemesis.log; }
ecalls() { cat $T/calls 2>/dev/null; : > $T/calls; }
# listing <id> [depends]: what an older HMG-API listed in NEMESIS (its hooks as they were then)
listing() {
    d=$R/data/nemesis/apps/$1; mkdir -p $d/scripts
    { printf '[nemesis]\nid=%s\npackage-version=1.0.0\n' $1; [ -z "$2" ] || printf 'depends="%s"\n' "$2"; } > $d/NEMESIS.data
    printf '#!/system/bin/sh\necho "old hook"\nexit 1\n' > $d/scripts/preuninstall.sh
    case $1 in hmgapi.*) mkdir -p $d/mod; echo ${1#hmgapi.} > $d/mod/id ;; esac
}

# a signed mod
sig keygen $T/author.key > /dev/null
mk() {   # mk <id>: $T/<id>.zip
    rm -rf "${T:?}/m"; mkdir -p $T/m/files
    printf '{"id": "%s", "name": "Demo mod", "version": "1.0.0", "hmgapi": ">=0.1.0", "system": [{"model": ["CVEV"], "region": "USA", "firmware": "260507"}]}\n' "$1" > $T/m/mod.json
    printf '{"changes": [{"type": "props", "path": "/system/build.prop", "set": {"persist.%s": "on"}, "stock": "any"}]}\n' "$1" > $T/m/patches.json
    sig sign $T/m $T/author.key > /dev/null
    rm -f "${T:?}/${1:?}.zip"; (cd $T/m && zip -q -r -X $T/$1.zip .)
}

# ---- no NEMESIS: nothing
eng nemesis-sync
check "no NEMESIS on the unit: nothing to do" "0 " "$rc $(listed)"
ln -s $T/nemesis $R/system/xbin/nemesis

# ---- NEMESIS there, nothing listed: HMG-API and its mods are never listed
eng nemesis-sync
check "NEMESIS, no listings: the sync lists nothing" "0 " "$rc $(listed)"
mk demo; eng install $T/demo.zip
check "engine install: the mod in HMG-API" "demo " "$(mods)"
check "... and not listed in NEMESIS" "" "$(listed)"
check "... NEMESIS never asked to install anything" "" "$(nlog | grep -v ' version ' || true)"
hasnt "... nor does the output say it listed something" "listed" "$out"
ecalls > /dev/null

# ---- a mod's NEMESIS package (made for 1.x) installing it: refused, pointing to its own zip
eng remove demo; eng apply > /dev/null 2>&1 || true
mk other; eng install $T/other.zip --from-nemesis
check "engine install --from-nemesis: refused" "1 " "$rc $(mods)"
has "... saying 2.0 doesn't install through NEMESIS" "doesn't install mods through NEMESIS, so nothing was installed" "$out"
has "... and where the mod's own zip is" "mod/package.zip): put it in HMGAPI/updates" "$out"
mk demo; eng install $T/demo.zip
ecalls > /dev/null

# ---- an older release's listings: their hooks become HMG-API's current ones, nothing re-listed
listing hmgapi; listing hmgapi.demo 'hmgapi@>=1.0'
eng nemesis-sync
check "older listings: kept" "0 hmgapi hmgapi.demo " "$rc $(listed)"
check "... HMG-API's hook is the current one" "$(md5sum < install/nemesis/scripts/preuninstall.sh)" "$(md5sum < $R/data/nemesis/apps/hmgapi/scripts/preuninstall.sh)"
check "... the mod's too" "$(md5sum < install/nemesis/mod/scripts/preuninstall.sh)" "$(md5sum < $R/data/nemesis/apps/hmgapi.demo/scripts/preuninstall.sh)"
check "... NEMESIS not asked to install or uninstall anything" "" "$(nlog | grep -v ' version ' || true)"

# ---- removed in HMG-API: its listing goes (list only: the hook does nothing else)
ecalls > /dev/null; eng remove demo
check "engine remove: unlisted from NEMESIS too" "hmgapi " "$(listed)"
has "... with the hook in list-only mode" "nemesis uninstall hmgapi.demo sync=1" "$(nlog)"
check "... and the hook called no engine (no second remove)" "remove demo" "$(ecalls | sed 's/^engine //')"

# ---- stale listings where one depends on the other: the dependent first, then the other
listing hmgapi.base 'hmgapi@>=1.0'; listing hmgapi.user 'hmgapi@>=1.0,hmgapi.base@>=1.0.0'
eng nemesis-sync
check "stale listings, one needing the other: both unlisted" "0 hmgapi " "$rc $(listed)"
has "... saying so" "unlisted it from NEMESIS" "$out"
nlog > /dev/null

# ---- the owner uninstalls a mod's listing in NEMESIS Manager: HMG-API removes the mod
mk demo; eng install $T/demo.zip; listing hmgapi.demo 'hmgapi@>=1.0'
eng nemesis-sync; ecalls > /dev/null
set +e; o=$(env -u HMGAPI_NEMESIS_SYNC PATH="$T/bin:$PATH" $R/system/xbin/nemesis uninstall hmgapi.demo 2>&1); r=$?; set -e
check "an owner's uninstall of the listing: done" "0 hmgapi " "$r $(listed)"
check "... the mod removed from HMG-API" "" "$(mods)"
check "... through engine remove --from-nemesis and apply" "remove demo --from-nemesis|apply --gear-unknown-ok" "$(ecalls | sed 's/^engine //' | tr '\n' '|' | sed 's/|$//')"

# ---- the owner's uninstall with a stage left by an interrupted install: still uninstalls
# (the hook tells an uninstall from an update by /proc/$PPID/cmdline, as on the unit)
if [ -f /proc/self/cmdline ]; then
    mk demo; eng install $T/demo.zip; listing hmgapi.demo 'hmgapi@>=1.0'; eng nemesis-sync
    mkdir -p $R/data/local/tmp/nemesis/stage/hmgapi.demo; cp $R/data/nemesis/apps/hmgapi.demo/NEMESIS.data $R/data/local/tmp/nemesis/stage/hmgapi.demo/
    set +e; o=$(env -u HMGAPI_NEMESIS_SYNC PATH="$T/bin:$PATH" $R/system/xbin/nemesis uninstall hmgapi.demo 2>&1); r=$?; set -e
    check "an owner's uninstall with a leftover stage: the mod still removed" "0 " "$r $(mods)"
    rm -r "${R:?}/data/local/tmp/nemesis/stage/hmgapi.demo"
else
    echo "skip  an owner's uninstall with a leftover stage (no /proc here)"
fi

# ---- HMG-API uninstalled first (it restores /system and keeps /data/hmgapi): the mod's folder goes
mk demo; eng install $T/demo.zip; listing hmgapi.demo 'hmgapi@>=1.0'; eng nemesis-sync
mv $R/system/bin/hmgapid $T/hmgapid.keep
set +e; o=$(env -u HMGAPI_NEMESIS_SYNC PATH="$T/bin:$PATH" $R/system/xbin/nemesis uninstall hmgapi.demo 2>&1); r=$?; set -e
check "HMG-API gone, the listing uninstalled: the mod's folder goes too" "0 " "$r $(mods)"
has "... saying why" "HMG-API isn't installed: removed demo" "$o"
mv $T/hmgapid.keep $R/system/bin/hmgapid

# ---- NEMESIS's wipe ("Wipe NEMESIS"): NEMESIS goes, HMG-API and its mods stay, only the listings go.
# NEMESIS 1.17 runs a wipe's hooks with NEMESIS_JOB=wipe; the hooks also know a wipe by its own
# command line (read from /proc: not on macOS). The job case runs NEMESIS under another name, so
# its command line doesn't say "nemesis wipe" and only NEMESIS_JOB tells the hooks.
ln -s $T/nemesis $T/bin/nm
hows=job; [ -f /proc/self/cmdline ] && hows="job cmdline"
for how in $hows; do
    mk demo; eng install $T/demo.zip; eng apply --gear-unknown-ok; listing hmgapi; listing hmgapi.demo 'hmgapi@>=1.0'; eng nemesis-sync; ecalls > /dev/null
    if [ $how = job ]; then n=$T/bin/nm; a=job; else n=$R/system/xbin/nemesis; a=; fi
    set +e; o=$(env -u HMGAPI_NEMESIS_SYNC -u NEMESIS_JOB PATH="$T/bin:$PATH" $n wipe $a 2>&1); r=$?; set -e
    check "NEMESIS wipe ($how): goes through, every listing gone" "0 " "$r $(listed)"
    has "... HMG-API's hook keeps HMG-API" "NEMESIS wipe: HMG-API stays installed" "$o"
    hasnt "... and doesn't uninstall it" "uninstall.sh ran" "$o"
    has "... the mod's hook keeps the mod" "NEMESIS wipe: demo stays installed in HMG-API" "$o"
    check "... the mod still in HMG-API, its change still in /system, no engine call" "demo |persist.demo=on|" \
        "$(mods)|$(grep '^persist.demo=' $R/system/build.prop)|$(ecalls)"
done
[ -f /proc/self/cmdline ] || echo "skip  NEMESIS wipe by its command line only (no /proc here)"
eng remove demo; eng apply > /dev/null 2>&1 || true

# ---- an uninstall of a package whose id has "wipe" in it ("nemesis uninstall hmgapi.wipe") isn't a wipe
listing hmgapi; mk wipe; eng install $T/wipe.zip; listing hmgapi.wipe 'hmgapi@>=1.0'; eng nemesis-sync; ecalls > /dev/null
set +e; o=$(env -u HMGAPI_NEMESIS_SYNC -u NEMESIS_JOB PATH="$T/bin:$PATH" $R/system/xbin/nemesis uninstall hmgapi.wipe 2>&1); r=$?; set -e
check "uninstall of hmgapi.wipe: done, the mod removed from HMG-API" "0 hmgapi |" "$r $(listed)|$(mods)"
hasnt "... not taken for a wipe" "NEMESIS wipe" "$o"
# HMG-API's own hook with "nemesis uninstall hmgapi.wipe" as its caller: an uninstall
o=$(cd $R/data/nemesis/apps/hmgapi && env -u HMGAPI_NEMESIS_SYNC -u NEMESIS_JOB ROOT=$R sh -c "$SH scripts/preuninstall.sh; :" $R/system/xbin/nemesis uninstall hmgapi.wipe 2>&1)
has "HMG-API's hook called by \"nemesis uninstall hmgapi.wipe\": uninstalls" "uninstall.sh ran" "$o"
hasnt "... not taken for a wipe" "NEMESIS wipe" "$o"

# ---- HMG-API's own listing: the sync never unlists it; its hook only drops it in a sync
D=$R/data/nemesis/apps/hmgapi
o=$(cd $D && env HMGAPI_NEMESIS_SYNC=1 ROOT=$R $SH scripts/preuninstall.sh 2>&1)
has "HMG-API's hook, list-only: does nothing" "list only, nothing uninstalled" "$o"
mv $R/data/hmgapi/installed.txt $T/installed.keep
# #491: the daemon still there with no installed.txt and no recovery payload: refuse to unlist
set +e; o=$(cd $D && env ROOT=$R $SH scripts/preuninstall.sh uninstall 2>&1); r=$?; set -e
check "... daemon without installed.txt or recovery payload: refuses to unlist" 1 $r
has "... explains that recovery is needed" "HMG-API files remain" "$o"
mv $R/system/bin/hmgapid $T/hmgapid.keep
o=$(cd $D && env ROOT=$R $SH scripts/preuninstall.sh uninstall 2>&1)
has "... uninstalled already (uninstall.sh left in /data/hmgapi): nothing to do" "HMG-API isn't installed" "$o"
mv $T/hmgapid.keep $R/system/bin/hmgapid
mv $T/installed.keep $R/data/hmgapi/installed.txt

# ---- no hooks kept in /data/hmgapi (an install from before this release): says so, does nothing
mv $N $N.off
eng nemesis-sync
check "no hooks in /data/hmgapi/nemesis: fails, saying to install HMG-API again" "1 yes" "$rc $(echo "$out" | grep -q 'install HMG-API again' && echo yes)"
mv $N.off $N
exit $fail
