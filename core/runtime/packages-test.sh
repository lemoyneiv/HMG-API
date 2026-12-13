#!/bin/sh
# Off-car test of mod packages (engine install/remove): signatures, author UUIDs,
# the first-install confirmation, versions, system requirements, unsafe zips,
# and that settings and on/off survive an update.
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
pkg() {   # pkg <dir> <zip>
    (cd "$1" && rm -f "$2" && zip -q -r -X "$2" .)
}
mkdir -p $R/data/hmgapi/mods $R/data/hmgapi/settings
printf 'ro.board.platform=tcc803x\n' > $R/props.txt
sig keygen $T/author.key > /dev/null
sig keygen $T/other.key > /dev/null
U=$(sig uuid $T/author.key)
mk() {   # mk <version> [system json]
    rm -rf $T/m; mkdir -p $T/m
    printf '{"id": "demo", "version": "%s", "hmgapi": ">=1.0.0"%s}\n' "$1" "${2:+, \"system\": $2}" > $T/m/mod.json
    printf '{"changes": []}\n' > $T/m/patches.json
}

mk 1.0.0; sig sign $T/m $T/author.key > /dev/null; pkg $T/m $T/demo.zip
eng install $T/demo.zip --uuid 00000000-0000-8000-8000-000000000000
check "a given UUID that doesn't match: refused" 3 $rc
check "nothing installed yet" no "$([ -d $R/data/hmgapi/mods/demo ] && echo yes || echo no)"
eng install $T/demo.zip
check "first install: no key step" 0 $rc
has "an author not on the trusted list: warned" "WARNING: demo is by author key $U, which isn't on HMG-API's trusted author list" "$out"
has "install message" "installed demo 1.0.0 (author key $U)" "$out"
rm -r $R/data/hmgapi/mods/demo
mkdir -p $R/data/hmgapi/maps
printf '{"authors": {"%s": {"name": "Test Author"}}}\n' "$U" > $R/data/hmgapi/maps/authors.json
eng install $T/demo.zip
has "an author on the trusted list: named, no warning" "author   Test Author (author key $U, on HMG-API's trusted author list)" "$out"
hasnt "... no warning" "WARNING" "$out"

printf '{"x": 1}\n' > $R/data/hmgapi/settings/demo.json; : > $R/data/hmgapi/mods/demo/.disabled
mk 1.1.0; sig sign $T/m $T/author.key > /dev/null; pkg $T/m $T/demo2.zip
eng install $T/demo2.zip
check "update by the same author" 0 $rc
check "settings kept" '{"x": 1}' "$(cat $R/data/hmgapi/settings/demo.json)"
check "still turned off" yes "$([ -f $R/data/hmgapi/mods/demo/.disabled ] && echo yes)"
has "update is in place" '"version": "1.1.0"' "$(cat $R/data/hmgapi/mods/demo/mod.json)"

mk 1.2.0; sig sign $T/m $T/other.key > /dev/null; pkg $T/m $T/fake.zip
eng install $T/fake.zip --uuid $(sig uuid $T/other.key)
check "update signed by someone else refused" 3 $rc
has "says why" "signed by a different author" "$out"
has "installed one untouched" '"version": "1.1.0"' "$(cat $R/data/hmgapi/mods/demo/mod.json)"

mk 1.3.0; sig sign $T/m $T/author.key > /dev/null; echo tampered >> $T/m/patches.json; pkg $T/m $T/tamper.zip
eng install $T/tamper.zip; check "changed after signing: refused" 3 $rc
has "names the file" "file changed after signing: patches.json" "$out"

mk 1.0.5; sig sign $T/m $T/author.key > /dev/null; pkg $T/m $T/old.zip
eng install $T/old.zip; check "older version refused" 3 $rc
eng install $T/old.zip --force; check "older version with --force" 0 $rc

mk 2.0.0; pkg $T/m $T/unsigned.zip
eng install $T/unsigned.zip; check "unsigned refused" 3 $rc
mk 2.0.0 '{"platform": ["tcc897x"]}'; sig sign $T/m $T/author.key > /dev/null; pkg $T/m $T/kr.zip
eng install $T/kr.zip; check "wrong head unit refused" 3 $rc
has "with the reason" "isn't for this head unit: needs platform tcc897x" "$out"
has "and how to install it anyway" "Install anyway" "$out"

python3 - $T/evil.zip <<'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1], "w") as z:
    z.writestr("mod.json", '{"id": "evil", "version": "1.0.0"}')
    z.writestr("../../escape.txt", "x")
PY
eng install $T/evil.zip; check "path escape in a zip refused" 1 $rc
check "nothing written outside" no "$([ -e $R/data/escape.txt ] || [ -e $R/escape.txt ] && echo yes || echo no)"

mkdir -p $R/data/hmgapi/dalvik-cache/demo $R/data/hmgapi/dalvik-cache/other-mod
echo old > $R/data/hmgapi/dalvik-cache/hooks.dex
echo demo > $R/data/hmgapi/dalvik-cache/demo/hooks.dex
echo other > $R/data/hmgapi/dalvik-cache/other-mod/hooks.dex
mkdir -p $R/data/hmgapi/logs/demo $R/data/hmgapi/run/demo/svc/dalvik-cache $R/data/hmgapi/logs/hmgapi $R/data/hmgapi/run/other-mod
echo out > $R/data/hmgapi/logs/demo/svc.log; echo data > $R/data/hmgapi/run/demo/svc/state
echo own > $R/data/hmgapi/logs/hmgapi/log.log; echo theirs > $R/data/hmgapi/run/other-mod/x
eng remove demo; check "remove" 0 $rc
check "... its service logs and data gone" "no no" "$([ -e $R/data/hmgapi/logs/demo ] && echo yes || echo no) $([ -e $R/data/hmgapi/run/demo ] && echo yes || echo no)"
check "... HMG-API's and another mod's stay" "own theirs" "$(cat $R/data/hmgapi/logs/hmgapi/log.log) $(cat $R/data/hmgapi/run/other-mod/x)"
check "removed" no "$([ -d $R/data/hmgapi/mods/demo ] && echo yes || echo no)"
check "settings stay after remove" '{"x": 1}' "$(cat $R/data/hmgapi/settings/demo.json)"
check "obsolete shared DEX removed" no "$([ -e $R/data/hmgapi/dalvik-cache/hooks.dex ] && echo yes || echo no)"
check "removed mod's central DEX directory removed" no "$([ -e $R/data/hmgapi/dalvik-cache/demo ] && echo yes || echo no)"
check "another mod's central DEX directory preserved" other "$(cat $R/data/hmgapi/dalvik-cache/other-mod/hooks.dex)"

# "Install anyway": a mod for another head unit, at the owner's risk
ign() { python3 -c "import json,sys; print(json.load(open(sys.argv[1])).get('overrides', {}).get('ignore_system'))" $R/data/hmgapi/settings/hmgapi.json 2>/dev/null; }
eng install $T/kr.zip --any-car; check "install anyway" 0 $rc
has "with a warning" "WARNING: demo isn't for this head unit (needs platform tcc897x (this unit: tcc803x)); installing it anyway" "$out"
check "recorded for the loader and the engine" "['demo']" "$(ign)"
eng plan; has "the engine goes on with it" "WARNING: demo: needs platform tcc897x (this unit: tcc803x); overrides.ignore_system is set" "$out"
eng remove demo; check "remove it" 0 $rc
check "the override goes with it" "[]" "$(ign)"
eng install $T/demo.zip --any-car; check "--any-car on a mod for this unit: plain install" 0 $rc
check "... nothing recorded" "[]" "$(ign)"

# "Install anyway" also covers a patches.json with no set for this unit (a K5 on a mod made for
# other cars: before, every apply refused it while its hooks loaded): the changes that need no set apply
eng remove demo
mk 2.1.0 '{"platform": ["tcc897x"]}'
printf '{"cars": {"ZZEV.KOR.": "kr"}, "changes": [{"type": "prop", "key": "persist.demo.on", "value": "1"}]}\n' > $T/m/patches.json
sig sign $T/m $T/author.key > /dev/null; pkg $T/m $T/noset.zip
eng install $T/noset.zip --any-car; check "no set: install anyway" 0 $rc
eng plan; check "no set: plan goes on" 0 $rc
has "... with a warning" "WARNING: demo: its patches.json has no set for this head unit" "$out"
eng apply; check "no set: apply" 0 $rc
has "... its prop is live" "prop/persist.demo.on=1" "$(cat $R/settings.txt 2>/dev/null)"
# a change that needs the set's stock list (no "stock" of its own) still finds none: refused for that file
mkdir -p $R/system/etc; printf 'keep\nx\n' > $R/system/etc/demo.cfg
printf '{"cars": {"ZZEV.KOR.": "kr"}, "changes": [{"type": "prop", "key": "persist.demo.on", "value": "1"}, {"type": "lines", "path": "/system/etc/demo.cfg", "remove": ["x"]}]}\n' > $R/data/hmgapi/mods/demo/patches.json
eng plan; check "no set, a change that needs one: refused" 3 $rc
has "... says the set is missing" "/system/etc/demo.cfg: demo has no patch set for this head unit" "$out"
hasnt "... not blamed on NEMESIS" "NEMESIS package" "$out"
check "... file untouched" "keep x" "$(cat $R/system/etc/demo.cfg | tr '\n' ' ' | sed 's/ $//')"
printf '{"cars": {"ZZEV.KOR.": "kr"}, "changes": [{"type": "prop", "key": "persist.demo.on", "value": "1"}]}\n' > $R/data/hmgapi/mods/demo/patches.json
python3 -c "import json,sys; p=sys.argv[1]; d=json.load(open(p)); d['overrides']['ignore_system']=[]; json.dump(d, open(p, 'w'))" $R/data/hmgapi/settings/hmgapi.json
eng plan; check "no set, no override: refused" 3 $rc
has "... at the supported-car check, as before" "demo: needs platform tcc897x" "$out"
eng remove demo; eng apply
eng install $T/demo.zip; check "back to the plain demo" 0 $rc

# a symlink in a mod's folder (one of its scripts made it: to a USB stick, to another place
# under /data) goes as the link it is: what it points at stays
mkdir -p $T/victim/sub; echo keep > $T/victim/sub/file; echo keep > $T/victim/top
ln -s $T/victim $R/data/hmgapi/mods/demo/link
ln -s $T/victim/top $R/data/hmgapi/mods/demo/filelink
eng remove demo; check "remove a mod with symlinks in its folder" 0 $rc
check "... the mod's folder is gone" no "$([ -e $R/data/hmgapi/mods/demo ] && echo yes || echo no)"
check "... what the links pointed at is all still there" "keep keep" "$(cat $T/victim/sub/file $T/victim/top 2>/dev/null | tr '\n' ' ' | sed 's/ $//')"

# optional "requires": a note, not an "install it first"
mk 1.0.0; printf '{"id": "demo", "version": "1.0.0", "hmgapi": ">=1.0.0", "requires": [{"id": "wire", "version": ">=2", "optional": true, "adds": "preconditioning"}, "base"]}\n' > $T/m/mod.json
sig sign $T/m $T/author.key > /dev/null; pkg $T/m $T/opt.zip
eng install $T/opt.zip; check "a mod with an optional requirement installs" 0 $rc
has "... an optional one missing: it runs without it" "demo works with wire >=2 (it adds: preconditioning), which isn't installed: it runs without it" "$out"
has "... a plain one missing: install it first" "demo requires base, which isn't installed: install it before applying" "$out"
exit $fail
