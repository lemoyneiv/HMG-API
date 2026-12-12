#!/bin/sh
# Off-car test of the catalogue and updates (Catalog): the catalogue fetched (index.json, or GitHub's
# folder listing; a bad index, an entry that doesn't come), what each mod would do here, dependencies
# (requires installed first, a required mod that's off turned on, requires only the zip names and
# a second OK for them, loops, conflicts either way, the result as a whole, unreadable ranges, what
# isn't in the catalogue), trust (a first install's key must be on the unit's list, or the owner's yes
# per mod), every download checked before the first install (SHA-256, the zip being what the entry
# says, the author key), the owner's any-car choice per mod, updates (mods and HMG-API's own release,
# its pre-releases, mods it would leave behind), the automatic check (every 6 hours, staging only pure
# updates aside until apply), mods outside the catalogue updated from their own GitHub releases (by
# the installed key only; SHA-256 when given; withdrawn versions; the owner's choice of source; the
# API limit), a mod that replaces another under a new id, and a removal's warning.
# GitHub is played by files (HMGAPI_TEST_WEB: NativeFetch.Web).
set -e
cd "$(dirname "$0")/../.."
CP=$(mktemp -d); T=$(mktemp -d); trap 'rm -rf "$T" "$CP"' EXIT
sh tools/engine-classes.sh "$CP" 2>/dev/null
R=$T/root D=$T/root/data/hmgapi W=$T/web
fail=0
check() { if [ "$2" = "$3" ]; then echo "ok    $1"; else echo "FAIL  $1: wanted [$2], got [$3]"; fail=1; fi; }
has() { case "$3" in *"$2"*) echo "ok    $1" ;; *) echo "FAIL  $1: wanted [$2] in [$3]"; fail=1 ;; esac; }
hasnt() { case "$3" in *"$2"*) echo "FAIL  $1: [$2] in [$3]"; fail=1 ;; *) echo "ok    $1" ;; esac; }
eng() { set +e; out=$(HMGAPI_ROOT=$R HMGAPI_HOST=1 HMGAPI_TEST_ANY_CAR=1 HMGAPI_TEST_WEB=$W HMGAPI_TEST_CHECK_GAP=${GAP-0} java -cp "$CP" hmgapi.engine.Engine "$@" 2>&1); rc=$?; set -e; }
# without the harness's HMGAPI_TEST_ANY_CAR (it only turns off the hook map here, but the owner's any-car path must not need it)
eng0() { set +e; out=$(HMGAPI_ROOT=$R HMGAPI_HOST=1 HMGAPI_TEST_WEB=$W HMGAPI_TEST_CHECK_GAP=${GAP-0} java -cp "$CP" hmgapi.engine.Engine "$@" 2>&1); rc=$?; set -e; }
offline() { set +e; out=$(HMGAPI_ROOT=$R HMGAPI_HOST=1 HMGAPI_TEST_ANY_CAR=1 java -cp "$CP" hmgapi.engine.Engine "$@" 2>&1); rc=$?; set -e; }
sig() { java -cp "$CP" hmgapi.engine.Signing "$@"; }
js() { python3 -c "import json,sys; d=json.loads(sys.stdin.read()[sys.stdin.read and 0:]); print(eval(sys.argv[1]))" "$1"; }
j() { printf '%s' "$out" | python3 -c "import json,sys; t=sys.stdin.read(); d=json.loads(t[t.index('{'):]); print(eval(sys.argv[1]))" "$1"; }
installed() { [ -f "$D/mods/$1/mod.json" ] && python3 -c "import json,sys; print(json.load(open(sys.argv[1]))['version'])" "$D/mods/$1/mod.json" || echo none; }

mkdir -p "$D/mods" "$D/settings" "$D/maps" "$W"
sig keygen $T/author.key > /dev/null
sig keygen $T/other.key > /dev/null
U=$(sig uuid $T/author.key); O=$(sig uuid $T/other.key)
printf '{"authors": {"%s": {"name": "Test Author"}}}\n' "$U" > "$D/maps/authors.json"
CAT=$W/raw.githubusercontent.com/Open-HMG/HMG-API/main/catalog
DL=$W/github.com/test/releases/download
mkdir -p "$CAT" "$DL" "$W/objects.githubusercontent.com/r"

# pkg <id> <version> <mod.json extras> [key]: a signed mod zip, served from a release (through GitHub's
# redirect to its asset host), and its catalogue entry (extras for the entry: $ENTRY; its author key: $EUUID, else the trusted one)
pkg() {
    rm -rf $T/m; mkdir -p $T/m
    printf '{"id": "%s", "name": "%s mod", "version": "%s", "hmgapi": ">=1.0.0"%s}\n' "$1" "$1" "$2" "$3" > $T/m/mod.json
    [ -n "$SETTINGS" ] && printf '%s\n' "$SETTINGS" > $T/m/settings.json
    [ -n "$PREPKG" ] && eval "$PREPKG"   # e.g. a key handover, before it's signed
    sig sign $T/m ${4:-$T/author.key} > /dev/null
    z=$W/objects.githubusercontent.com/r/$1-$2.zip
    (cd $T/m && rm -f "$z" && zip -q -r -X "$z" .)
    echo "https://objects.githubusercontent.com/r/$1-$2.zip" > "$DL/$1-$2.zip.redirect"
    sha=$(python3 -c "import hashlib,sys; print(hashlib.sha256(open(sys.argv[1],'rb').read()).hexdigest())" "$z")
    printf '{"id": "%s", "name": "%s mod", "description": "the %s mod", "authors": ["tester"], "uuid": "%s", "version": "%s", "repo": "https://github.com/test/%s", "download": "https://github.com/test/releases/download/%s-%s.zip", "sha256": "%s", "hmgapi": ">=1.0.0"%s}\n' \
        "$1" "$1" "$1" "${EUUID:-$U}" "$2" "$1" "$1" "$2" "$sha" "$ENTRY" > "$CAT/$1.json"
    ENTRY= EUUID= SETTINGS= PREPKG=
}
listing() {   # GitHub's folder listing, from the entries there
    mkdir -p $W/api.github.com/repos/Open-HMG/HMG-API/contents
    (cd "$CAT" && ls *.json | python3 -c "import json,sys; print(json.dumps([{'name': n.strip(), 'type': 'file'} for n in sys.stdin]))") \
        > "$W/api.github.com/repos/Open-HMG/HMG-API/contents/catalog_ref=main"
}
mkdir -p $W/api.github.com/repos/Open-HMG/HMG-API
echo '[]' > "$W/api.github.com/repos/Open-HMG/HMG-API/releases_per_page=15"

ENTRY=', "requires": ["base >=1.0.0"]'; pkg app 1.0.0 ', "requires": ["base >=1.0.0"]'
pkg base 1.0.0
ENTRY=', "hmgapi": ">=9.0.0"'; pkg future 1.0.0 ''
listing

# ---- before any check
eng catalog
check "no catalogue yet: an empty list" 0 "$(j 'len(d["mods"])')"
check "... online (here: the test web)" True "$(j 'd["online"]')"

# ---- home Wi-Fi off: nothing fetched
offline catalog --refresh
has "home Wi-Fi off: not fetched, said why" "Home Wi-Fi is off" "$out"
check "... nothing asked of GitHub" no "$([ -f $W/requests.log ] && echo yes || echo no)"
mkdir -p "$D/public"; echo '{"state": "searching", "rssi": 0, "freq": 0}' > "$D/public/wifi.json"
offline catalog --refresh
has "home Wi-Fi not joined yet: said so" "home Wi-Fi isn't connected (searching)" "$out"

# ---- the catalogue, from GitHub's listing (no index.json)
eng catalog --refresh
check "fetched" 0 $rc
hasnt "... no error" '"error"' "$out"
check "three entries" "app base future" "$(j '" ".join(m["id"] for m in d["mods"])')"
has "... the listing came from GitHub's API" "api.github.com/repos/Open-HMG/HMG-API/contents/catalog?ref=main" "$(cat $W/requests.log)"
check "base: new" new "$(j '[m for m in d["mods"] if m["id"]=="base"][0]["status"]')"
check "app: its requires" "['base >=1.0.0']" "$(j '[m for m in d["mods"] if m["id"]=="app"][0]["requires"]')"
check "the author on the trusted list" True "$(j '[m for m in d["mods"] if m["id"]=="app"][0]["trusted"]')"
check "future: not for this HMG-API" "needs HMG-API >=9.0.0 (this is $(j 'd["hmgapi"]'))" "$(j '[m for m in d["mods"] if m["id"]=="future"][0]["unfit"]')"
check "cached for the app" yes "$([ -s $D/catalog/catalog.json ] && echo yes)"

# ---- installing a mod takes what it requires, first
eng catalog-plan app
check "plan: base first, for app, then app" "base install app|app install None" "$(j '"|".join(s["id"]+" "+s["action"]+" "+str(s.get("for")) for s in d["steps"])')"
check "plan: ok" True "$(j 'd["ok"]')"
check "plan: nothing installed by it" none "$(installed base)"
eng catalog-install app
check "install app" 0 $rc
has "... base downloaded through the redirect, checked" "downloaded base 1.0.0" "$out"
has "... base installed first" "installing base 1.0.0 (app needs it)" "$out"
check "... both in place" "1.0.0 1.0.0" "$(installed base) $(installed app)"
has "... said to apply" "Apply changes (engine apply)" "$out"
check "... base before app" "base app" "$(printf '%s\n' "$out" | sed -n 's/^installing \([a-z]*\).*/\1/p' | tr '\n' ' ' | sed 's/ $//')"
eng catalog
check "both now the same as the catalogue" "same same" "$(j '" ".join(m["status"] for m in d["mods"] if m["id"] in ("app","base"))')"
eng catalog-install app
has "installed already: nothing to do" "nothing to install" "$out"
eng catalog-install future
check "a mod for a newer HMG-API: refused" 1 $rc
has "... why" "can't: future 1.0.0, which needs HMG-API >=9.0.0" "$out"
eng catalog-install nosuch
has "not in the catalogue" "nosuch isn't in the catalogue" "$out"

# ---- a required mod that's turned off is turned on
: > "$D/mods/base/.disabled"
ENTRY=', "requires": ["base"]'; pkg tool 1.0.0 ', "requires": ["base"]'; listing
eng catalog --refresh
eng catalog-install tool
check "install tool" 0 $rc
has "... base turned on for it" "turned on base 1.0.0 (tool needs it)" "$out"
check "... base on" no "$([ -f $D/mods/base/.disabled ] && echo yes || echo no)"

# ---- turning a mod on turns on what it requires too (review #423: B on, C left off)
pkg chainc 1.0.0
ENTRY=', "requires": ["chainc"]'; pkg chainb 1.0.0 ', "requires": ["chainc"]'
ENTRY=', "requires": ["chainb"]'; pkg chaina 1.0.0 ', "requires": ["chainb"]'; listing
eng catalog --refresh
eng catalog-install chainb
: > "$D/mods/chainb/.disabled"; : > "$D/mods/chainc/.disabled"
eng catalog-install chaina
check "a requirement that's off and needs another that's off: installed" 0 $rc
has "... chainc turned on for chainb" "turned on chainc 1.0.0 (chainb needs it)" "$out"
check "... chainb and chainc on" "no no" "$([ -f $D/mods/chainb/.disabled ] && echo yes || echo no) $([ -f $D/mods/chainc/.disabled ] && echo yes || echo no)"

# ---- an update asked for by name isn't lost to an earlier "turn it on" step for the same mod
pkg bumpb 1.0.0; listing; eng catalog --refresh; eng catalog-install bumpb
: > "$D/mods/bumpb/.disabled"
pkg bumpb 2.0.0
ENTRY=', "requires": ["bumpb"]'; pkg bumpa 1.0.0 ', "requires": ["bumpb"]'; listing
eng catalog --refresh
eng catalog-install bumpa bumpb
check "install bumpa and bumpb (bumpb 1.0.0 off, 2.0.0 listed)" 0 $rc
check "... bumpb updated to the catalogue's, not only turned on" "2.0.0 no" "$(installed bumpb) $([ -f $D/mods/bumpb/.disabled ] && echo yes || echo no)"

# ---- an update leaves a mod that's off, off (review #423), by name or with --all, and one that's off
# can be updated though its new version conflicts with a mod that's on
pkg offmod 1.0.0; pkg offc 1.0.0; listing; eng catalog --refresh; eng catalog-install offmod offc
: > "$D/mods/offmod/.disabled"; : > "$D/mods/offc/.disabled"
pkg offmod 1.1.0; ENTRY=', "conflicts": ["base"]'; pkg offc 1.1.0 ', "conflicts": ["base"]'; listing
eng catalog --refresh
eng update offmod offc
check "update two mods that are off (one now conflicting with base, which is on)" 0 $rc
check "... both updated, both still off" "1.1.0 yes 1.1.0 yes" "$(installed offmod) $([ -f $D/mods/offmod/.disabled ] && echo yes || echo no) $(installed offc) $([ -f $D/mods/offc/.disabled ] && echo yes || echo no)"
hasnt "... nothing said turned on" "turned on" "$out"
pkg offmod 1.2.0; listing; eng catalog --refresh
eng update --all
check "... update --all: offmod updated, still off" "1.2.0 yes" "$(installed offmod) $([ -f $D/mods/offmod/.disabled ] && echo yes || echo no)"
eng catalog-install offmod
check "... install <id> of a mod that's off, at the catalogue's version: turned on" "1.2.0 no" "$(installed offmod) $([ -f $D/mods/offmod/.disabled ] && echo yes || echo no)"
rm -rf "$D/mods/offmod" "$D/mods/offc"

# ---- an update a mod needs, of a requirement that's off, in either order (review #423 P2: update upapp
# uplib planned uplib's "turn it on" first, then its update replaced that step without turning it on)
pkg uplib 1.0.0; pkg upapp 1.0.0; listing; eng catalog --refresh; eng catalog-install uplib upapp
: > "$D/mods/uplib/.disabled"
pkg uplib 2.0.0; ENTRY=', "requires": ["uplib >=1.0.0"]'; pkg upapp 1.1.0 ', "requires": ["uplib >=1.0.0"]'; listing
eng catalog --refresh
eng update upapp uplib
check "update upapp uplib (uplib off, upapp's update needs it)" 0 $rc
check "... both updated, uplib turned on" "1.1.0 2.0.0 no" "$(installed upapp) $(installed uplib) $([ -f $D/mods/uplib/.disabled ] && echo yes || echo no)"
rm -rf "$D/mods/uplib" "$D/mods/upapp"
pkg uplib 1.0.0; pkg upapp 1.0.0; listing; eng catalog --refresh; eng catalog-install uplib upapp
: > "$D/mods/uplib/.disabled"
pkg uplib 2.0.0; ENTRY=', "requires": ["uplib >=1.0.0"]'; pkg upapp 1.1.0 ', "requires": ["uplib >=1.0.0"]'; listing
eng catalog --refresh
eng update uplib upapp
check "... the other order, update uplib upapp: the same" "0 1.1.0 2.0.0 no" "$rc $(installed upapp) $(installed uplib) $([ -f $D/mods/uplib/.disabled ] && echo yes || echo no)"
rm -rf "$D/mods/uplib" "$D/mods/upapp"

# ---- a requirement range with a part that can't be read is refused, not thrown on later
ENTRY=', "requires": ["base >=1.0.0 ^x.y"]'; pkg oddrange 1.0.0 ''; listing
eng catalog --refresh
eng catalog-install oddrange
has "a compound range with an unreadable part: said" "can't be read" "$out"
check "... not installed" none "$(installed oddrange)"

# ---- an apply cut off before its journal (staged-swap.json): catalogue changes wait for recover
mkdir -p "$D/state"; echo '{"staged": []}' > "$D/state/staged-swap.json"
eng catalog-install oddrange
check "staged updates not settled: refused" 1 $rc
has "... why" "staged updates aren't settled: run \`engine recover\` first" "$out"
rm -f "$D/state/staged-swap.json"

# ---- the zip requires more than its entry says (an older entry): learned, installed first
pkg helper 1.0.0
pkg extra 1.0.0 ', "requires": ["helper"]'; listing
eng catalog --refresh
eng catalog-install extra
check "install extra: the plan the owner saw missed a step, so stopped for a second OK" 5 $rc
has "... said why" "the mod zips require more than the catalogue says" "$out"
check "... the new plan handed back" "helper install extra|extra install None" "$(j '"|".join(s["id"]+" "+s["action"]+" "+str(s.get("for")) for s in d["steps"])')"
check "... nothing installed" "none none" "$(installed helper) $(installed extra)"
eng catalog-plan extra
check "... the next plan has it (learned from the zip)" "helper extra" "$(j '" ".join(s["id"] for s in d["steps"])')"
eng catalog-install extra
check "install extra again" 0 $rc
has "... helper, which only the zip names, installed" "installing helper 1.0.0 (extra needs it)" "$out"
check "... both" "1.0.0 1.0.0" "$(installed helper) $(installed extra)"

# ---- what can't be met: nothing installed
ENTRY=', "requires": ["missing >=1.0.0"]'; pkg lonely 1.0.0 ', "requires": ["missing >=1.0.0"]'
ENTRY=', "requires": ["base >=5.0.0"]'; pkg greedy 1.0.0 ', "requires": ["base >=5.0.0"]'
ENTRY=', "requires": ["loopb"]'; pkg loopa 1.0.0 ', "requires": ["loopb"]'
ENTRY=', "requires": ["loopa"]'; pkg loopb 1.0.0 ', "requires": ["loopa"]'
ENTRY=', "conflicts": ["app"]'; pkg rival 1.0.0 ', "conflicts": ["app"]'
ENTRY=', "requires": [{"id": "base"}, {"id": "nowhere", "optional": true}]'; pkg relaxed 1.0.0 ''
listing; eng catalog --refresh
eng catalog-install lonely
has "a requirement not in the catalogue" "lonely needs missing >=1.0.0, which isn't in the catalogue" "$out"
eng catalog-install greedy
has "a requirement newer than the catalogue's" "greedy needs base >=5.0.0, but the catalogue has base 1.0.0 (1.0.0 is installed)" "$out"
eng catalog-install loopa
has "a requires loop" "a requires loop" "$out"
check "... none of them installed" "none none none" "$(installed lonely) $(installed greedy) $(installed loopa)"
eng catalog-install rival
has "a conflict with an installed mod" "rival 1.0.0 conflicts with app 1.0.0 (installed)" "$out"
check "... not installed" none "$(installed rival)"
eng catalog-install relaxed
check "an optional requirement (NEMESIS's): not needed here" 0 $rc

# ---- downloads that aren't what the entry says
pkg tampered 1.0.0
python3 - "$CAT/tampered.json" <<'P'
import json,sys; d=json.load(open(sys.argv[1])); d["sha256"]="0"*64; json.dump(d,open(sys.argv[1],"w"))
P
pkg wrongkey 1.0.0 '' $T/other.key
listing; eng catalog --refresh
eng catalog-install tampered
has "another SHA-256: refused" "refused tampered 1.0.0: the download's SHA-256 is" "$out"
check "... not installed" none "$(installed tampered)"
check "... nothing left behind" no "$([ -d $D/catalog/downloads ] && echo yes || echo no)"
eng catalog-install wrongkey
has "signed by another key than the entry's: refused" "refused wrongkey 1.0.0: wrongkey is signed by author key $O, not the expected $U" "$out"
check "... not installed" none "$(installed wrongkey)"

# ---- updates: base 2.0.0 and an app 2.0.0 that needs it
ENTRY=', "requires": ["base >=2.0.0"]'; pkg app 2.0.0 ', "requires": ["base >=2.0.0"]'
pkg base 2.0.0; listing
eng updates --refresh
check "updates: app and base" "app base" "$(j '" ".join(m["id"] for m in d["mods"])')"
check "... in public/ for the app" "$(j 'd["count"]')" "$(python3 -c "import json; print(json.load(open('$D/public/updates.json'))['count'])")"
eng update app
check "update app" 0 $rc
has "... base updated first, for it" "updating base 1.0.0 -> 2.0.0 (app needs it)" "$out"
check "... both 2.0.0" "2.0.0 2.0.0" "$(installed base) $(installed app)"
eng updates
check "... none left" 0 "$(j 'd["count"]')"
check "... public/ says so too" 0 "$(python3 -c "import json; print(json.load(open('$D/public/updates.json'))['count'])")"
eng update base
has "update of an up-to-date mod: nothing" "nothing to install" "$out"
eng update rival
has "update of a mod that isn't installed: install it instead" "rival isn't installed" "$out"

# ---- the automatic check (wifi.sh, when home Wi-Fi comes up), and staging if the owner allowed it
pkg helper 1.1.0; listing
eng update-check
check "update-check" 0 $rc
has "... logged" "checked: 1 update(s)" "$(cat $D/logs/hmgapi/updates.log)"
check "... nothing staged without the owner's switch" 1.0.0 "$(installed helper)"
mkdir -p "$D/settings/allow"; : > "$D/settings/allow/auto_stage_updates"
eng update-check
check "update-check, staging allowed" 0 $rc
has "... logged" "staged: helper 1.0.0 -> 1.1.0 (it goes in when you apply)" "$(cat $D/logs/hmgapi/updates.log)"
check "... staged aside, not installed: nothing loads it before an apply" "1.0.0 1.1.0" "$(installed helper) $(python3 -c "import json; print(json.load(open('$D/pending/helper/mod.json'))['version'])")"
eng updates
check "... the update says it's staged" True "$(j '[m for m in d["mods"] if m["id"]=="helper"][0].get("staged")')"
eng plan
has "... the plan names it" "update   helper 1.0.0 -> 1.1.0 (staged by the automatic check" "$out"
check "... still not installed" 1.0.0 "$(installed helper)"
eng update-check
hasnt "... checked again: not staged twice" "not staged: helper" "$(cat $D/logs/hmgapi/updates.log)"
# an apply that's refused leaves it staged
mkdir -p "$D/mods/broken"; echo '{"id": "notbroken", "version": "1.0.0"}' > "$D/mods/broken/mod.json"; echo '{"changes": []}' > "$D/mods/broken/patches.json"
eng apply
check "an apply with a problem" 3 $rc
check "... the staged update back to staged" "1.0.0 yes" "$(installed helper) $([ -d $D/pending/helper ] && echo yes)"
has "... said so" "the staged updates (helper) stay staged" "$out"
rm -r "$D/mods/broken"
eng apply
check "apply" 0 $rc
has "... the staged update put in place first" "update   helper 1.0.0 -> 1.1.0 (staged by the automatic check; 1.0.0 kept in /data/hmgapi/previous/helper until the apply is final)" "$out"
check "... installed, and the apply is final: the version before goes (review #423)" "1.1.0 no" "$(installed helper) $([ -d $D/previous/helper ] && echo yes || echo no)"
check "... nothing left staged" no "$([ -d $D/pending/helper ] && echo yes || echo no)"
check "... its record gone: the apply is final" no "$([ -f $D/state/staged-swap.json ] && echo yes || echo no)"

# staged updates are part of the apply: a cut-off apply or an undone trial puts them back, like the /system files
pkg helper 1.2.0; listing; eng catalog --refresh
GAP=0 eng update-check
check "helper 1.2.0 staged" 1.2.0 "$(python3 -c "import json; print(json.load(open('$D/pending/helper/mod.json'))['version'])")"
# cut off between moving 1.1.0 aside and putting 1.2.0 in: only the record and previous/ are there
rm -rf "$D/previous/helper"; mv "$D/mods/helper" "$D/previous/helper"; echo '{"ids": ["helper"]}' > "$D/state/staged-swap.json"
eng apply
check "an apply cut off in its staged updates: the next one waits for recover" 1 $rc
eng recover
check "... recover: the old version back, the update staged again" "1.1.0 1.2.0" "$(installed helper) $(python3 -c "import json; print(json.load(open('$D/pending/helper/mod.json'))['version'])")"
check "... its record gone" no "$([ -f $D/state/staged-swap.json ] && echo yes || echo no)"
# the second move of a put-back failed: the staged copy (it took the switch of a mod that's off) is in pending/,
# the old one still in previous/. The retry puts the old one back and the staged copy loses the switch, or
# the next apply would carry it into mods/ and turn the mod off again (review #423)
mv "$D/mods/helper" "$D/previous/helper"; : > "$D/pending/helper/.disabled"; echo '{"ids": ["helper"]}' > "$D/state/staged-swap.json"
eng recover
check "a put-back's retry: the old version back, the staged copy without the switch" "1.1.0 no" "$(installed helper) $([ -f $D/pending/helper/.disabled ] && echo yes || echo no)"
# cut off after both moves, before the journal was written (the apply was still planning)
rm -rf "$D/previous/helper"; mv "$D/mods/helper" "$D/previous/helper"; mv "$D/pending/helper" "$D/mods/helper"; echo '{"ids": ["helper"]}' > "$D/state/staged-swap.json"
eng recover
check "cut off before its journal: recover puts the old version back" "1.1.0 1.2.0" "$(installed helper) $(python3 -c "import json; print(json.load(open('$D/pending/helper/mod.json'))['version'])")"
has "... and says so (boot.sh restarts on it)" "rolled back the staged update of helper" "$out"
# a trial that's undone: its journal and the staged update's record go back together
# (from the journal on, it carries them: their own record is gone)
rm -rf "$D/previous/helper"; mv "$D/mods/helper" "$D/previous/helper"; mv "$D/pending/helper" "$D/mods/helper"
rm -rf "$T/helper-before"; cp -R "$D/previous/helper" "$T/helper-before"
python3 - "$D/state" <<'J'
import json, os, sys
d = sys.argv[1]; st = json.load(open(os.path.join(d, "files.json"))) if os.path.exists(os.path.join(d, "files.json")) else {"files": {}, "settings": {}}
json.dump({"trial": True, "committed": True, "entries": [], "state": st, "staged": ["helper"]}, open(os.path.join(d, "journal.json"), "w"))
J
eng keep
check "a trial kept: the staged update stays in" "0 1.2.0 no" "$rc $(installed helper) $([ -f $D/state/staged-swap.json ] && echo yes || echo no)"
check "... and the version before goes (review #423)" no "$([ -d $D/previous/helper ] && echo yes || echo no)"
rm -rf "$D/mods/helper"; mv "$T/helper-before" "$D/mods/helper"; pkg helper 1.2.0; listing; eng catalog --refresh; GAP=0 eng update-check
rm -rf "$D/previous/helper"; mv "$D/mods/helper" "$D/previous/helper"; mv "$D/pending/helper" "$D/mods/helper"; echo '{"ids": ["helper"]}' > "$D/state/staged-swap.json"
python3 - "$D/state" <<'J'
import json, os, sys
d = sys.argv[1]; st = json.load(open(os.path.join(d, "files.json"))) if os.path.exists(os.path.join(d, "files.json")) else {"files": {}, "settings": {}}
json.dump({"trial": True, "committed": True, "entries": [], "state": st}, open(os.path.join(d, "journal.json"), "w"))
J
eng recover
check "a trial undone: the staged update goes back with it" "1.1.0 1.2.0 no" "$(installed helper) $(python3 -c "import json; print(json.load(open('$D/pending/helper/mod.json'))['version'])") $([ -f $D/state/staged-swap.json ] && echo yes || echo no)"
has "... trial undone" "trial undone" "$out"
# from the journal on, it carries the staged updates (no record of their own): cut off mid-apply
rm -rf "$D/previous/helper"; mv "$D/mods/helper" "$D/previous/helper"; mv "$D/pending/helper" "$D/mods/helper"
python3 - "$D/state" <<'J'
import json, os, sys
d = sys.argv[1]; st = json.load(open(os.path.join(d, "files.json"))) if os.path.exists(os.path.join(d, "files.json")) else {"files": {}, "settings": {}}
json.dump({"trial": False, "committed": False, "entries": [], "state": st, "staged": ["helper"]}, open(os.path.join(d, "journal.json"), "w"))
J
eng recover
check "cut off mid-apply, the staged update only on the journal: recover puts it back" "1.1.0 1.2.0" "$(installed helper) $(python3 -c "import json; print(json.load(open('$D/pending/helper/mod.json'))['version'])")"
has "... says so" "rolled back the staged update of helper" "$out"
# the journal deleted (the apply is final): nothing left to put back, even before the run's own clean-up
rm -rf "$D/previous/helper"; mv "$D/mods/helper" "$D/previous/helper"; mv "$D/pending/helper" "$D/mods/helper"
eng recover
check "an apply that finished (no journal, no record): recover leaves the update in" "nothing to recover 1.2.0" "$out $(installed helper)"
mv "$D/mods/helper" "$D/pending/helper"; mv "$D/previous/helper" "$D/mods/helper"

# withdrawn after it was staged: dropped at the apply, not put in
echo '{"withdrawn": [{"id": "helper", "versions": "1.2.0", "why": "breaks the cluster"}]}' > "$CAT/withdrawn.json"
eng catalog --refresh
eng apply
check "a staged update withdrawn since: not put in" "0 1.1.0 no" "$rc $(installed helper) $([ -d $D/pending/helper ] && echo yes || echo no)"
has "... said why" "dropped the staged helper 1.2.0: HMG-API's maintainers withdrew it since (breaks the cluster)" "$out"
rm "$CAT/withdrawn.json"; pkg helper 1.1.0; listing; eng catalog --refresh
rm "$D/settings/allow/auto_stage_updates"

# ---- HMG-API's own release (8.0.0: newer than any version this engine will carry; the 9.0.0 draft must be skipped)
cat > "$W/api.github.com/repos/Open-HMG/HMG-API/releases_per_page=15" <<'J'
[{"tag_name": "v9.0.0", "draft": true, "prerelease": false, "assets": []},
 {"tag_name": "v8.0.0", "draft": false, "prerelease": false, "html_url": "https://github.com/Open-HMG/HMG-API/releases/tag/v8.0.0", "body": "What's new in 8.0.0",
  "assets": [{"name": "hmgapi-8.0.0-update.zip", "browser_download_url": "https://github.com/Open-HMG/HMG-API/releases/download/v8.0.0/hmgapi-8.0.0-update.zip"},
             {"name": "SHA256SUMS", "browser_download_url": "https://github.com/Open-HMG/HMG-API/releases/download/v8.0.0/SHA256SUMS"}]},
 {"tag_name": "v1.0.2", "draft": false, "prerelease": false, "assets": []}]
J
mkdir -p $W/github.com/Open-HMG/HMG-API/releases/download/v8.0.0
echo "not a release" > $W/github.com/Open-HMG/HMG-API/releases/download/v8.0.0/hmgapi-8.0.0-update.zip
printf '%s  hmgapi-8.0.0-update.zip\n' "$(printf '%064d' 0)" > $W/github.com/Open-HMG/HMG-API/releases/download/v8.0.0/SHA256SUMS
eng updates --refresh
check "HMG-API's newer release offered (not the draft)" 8.0.0 "$(j 'd["hmgapi"]["version"]')"
check "... counted" 1 "$(j 'd["count"]')"
check "... with its release notes, for the app" "What's new in 8.0.0" "$(j 'd["hmgapi"]["notes"]')"
eng update hmgapi
has "a release that isn't its SHA256SUMS: refused" "refused HMG-API 8.0.0: the download's SHA-256 is" "$out"
echo '[{"tag_name": "v1.0.2", "draft": false, "prerelease": false, "assets": []}]' > "$W/api.github.com/repos/Open-HMG/HMG-API/releases_per_page=15"
eng updates --refresh
check "only older releases: nothing offered" None "$(j 'd.get("hmgapi")')"

# ---- HMG-API's pre-releases: a unit on 1.1.0-rc.10 is offered 1.1.0 and 1.1.0's next rcs, never 1.2.0's
REL=$W/api.github.com/repos/Open-HMG/HMG-API/releases_per_page=15
rel() {   # rel <tag> <prerelease>: a release JSON object with its assets, and its SHA256SUMS served
    v=${1#v}; d=$W/github.com/Open-HMG/HMG-API/releases/download/$1; mkdir -p $d
    echo "not a release" > $d/hmgapi-$v-update.zip
    printf '%s  hmgapi-%s-update.zip\n' "$(printf '%064d' 0)" "$v" > $d/SHA256SUMS
    printf '{"tag_name": "%s", "draft": false, "prerelease": %s, "html_url": "https://github.com/Open-HMG/HMG-API/releases/tag/%s", "assets": [{"name": "hmgapi-%s-update.zip", "browser_download_url": "https://github.com/Open-HMG/HMG-API/releases/download/%s/hmgapi-%s-update.zip"}, {"name": "SHA256SUMS", "browser_download_url": "https://github.com/Open-HMG/HMG-API/releases/download/%s/SHA256SUMS"}]}' \
        "$1" "$2" "$1" "$v" "$1" "$v" "$1"
}
echo "version 1.1.0-rc.10" > "$D/installed.txt"
echo "[$(rel v1.2.0-alpha.1 true), $(rel v1.1.0 false), $(rel v1.1.0-rc.11 true)]" > "$REL"
eng updates --refresh
check "on rc.10: 1.1.0 offered, not 1.2.0-alpha.1" 1.1.0 "$(j 'd["hmgapi"]["version"]')"
echo "[$(rel v1.2.0-alpha.1 true), $(rel v1.1.0-rc.11 true)]" > "$REL"
eng updates --refresh
check "... with no 1.1.0 yet: the next rc" 1.1.0-rc.11 "$(j 'd["hmgapi"]["version"]')"
python3 - "$D/settings/hmgapi.json" <<'P'
import json, os, sys
f = sys.argv[1]; d = json.load(open(f)) if os.path.exists(f) else {}; d["catalog"] = {"prereleases": True}; json.dump(d, open(f, "w"))
P
eng updates --refresh
check "... the owner's opt-in: every pre-release" 1.2.0-alpha.1 "$(j 'd["hmgapi"]["version"]')"
python3 - "$D/settings/hmgapi.json" <<'P'
import json, sys
f = sys.argv[1]; d = json.load(open(f)); del d["catalog"]; json.dump(d, open(f, "w"))
P
# ---- updating HMG-API when an installed mod's "hmgapi" range wouldn't take the new version
echo "[$(rel v1.1.0 false)]" > "$REL"
eng updates --refresh
mkdir -p "$D/mods/oldapi"; echo '{"id": "oldapi", "version": "1.0.0", "hmgapi": "<=1.1.0-rc.10"}' > "$D/mods/oldapi/mod.json"
eng update hmgapi
check "a mod that wouldn't take the new HMG-API: not yet" 1 $rc
has "... names it" "these mods wouldn't load, and applying stops until they're updated or turned off: oldapi 1.0.0 (needs HMG-API <=1.1.0-rc.10)" "$out"
hasnt "... nothing downloaded" "downloaded HMG-API" "$out"
eng update hmgapi --force
has "... the owner's override: a warning" "WARNING: with HMG-API 1.1.0 these mods won't load" "$out"
has "... then the usual checks" "refused HMG-API 1.1.0: the download's SHA-256 is" "$out"
: > "$D/mods/oldapi/.disabled"
eng update hmgapi
hasnt "... a mod that's off doesn't count" "not yet" "$out"
rm -r "$D/mods/oldapi" "$D/installed.txt"
echo '[]' > "$REL"

# ---- trust: a first install's author key must already be on this unit's list (the catalogue isn't signed)
cp "$D/maps/authors.json" $T/authors.json
EUUID=$O; pkg stranger 1.0.0 '' $T/other.key
EUUID=$O; pkg strangedep 1.0.0 '' $T/other.key
ENTRY=', "requires": ["strangedep"]'; pkg needsstranger 1.0.0 ', "requires": ["strangedep"]'
listing; eng catalog --refresh
check "an unknown author: not trusted" False "$(j '[m for m in d["mods"] if m["id"]=="stranger"][0]["trusted"]')"
eng catalog-plan stranger
check "... the plan isn't ok" False "$(j 'd["ok"]')"
has "... why" "stranger 1.0.0 is by author key $O, which isn't on this head unit's trusted author list" "$out"
check "... the owner may say yes, for this mod" "stranger author" "$(j '" ".join(o["id"]+" "+o["kind"] for o in d["overrides"])')"
eng catalog-install stranger
check "... refused" 1 $rc
check "... not installed" none "$(installed stranger)"
eng catalog-install needsstranger
has "... a dependency by an unknown author too" "strangedep 1.0.0 is by author key $O" "$out"
check "... nothing installed" "none none" "$(installed strangedep) $(installed needsstranger)"
eng catalog-install needsstranger --any-author=needsstranger
check "... a yes for one mod isn't one for another" 1 $rc
eng catalog-install stranger --any-author=stranger
check "... the owner's yes, for that mod" 0 $rc
has "... with a warning" "WARNING: stranger is by author key $O" "$out"
check "... installed" 1.0.0 "$(installed stranger)"
EUUID=$O; pkg stranger 1.1.0 '' $T/other.key; listing; eng catalog --refresh
eng update stranger
check "... its update: the installed key, no yes needed" 0 $rc
check "... updated" 1.1.0 "$(installed stranger)"
check "... maps/authors.json never changed by the catalogue" "$(cat $T/authors.json)" "$(cat $D/maps/authors.json)"

# ---- the result as a whole: what everything that will be on requires, and conflicts either way
pkg lib 1.0.0
ENTRY=', "requires": ["lib ^1.0.0"]'; pkg user 1.0.0 ', "requires": ["lib ^1.0.0"]'
listing; eng catalog --refresh; eng catalog-install user
check "user and lib 1.0.0" "1.0.0 1.0.0" "$(installed user) $(installed lib)"
pkg lib 2.0.0; listing; eng catalog --refresh
eng update lib
check "an update that breaks what an installed mod requires: refused" 1 $rc
has "... why" "the installed user 1.0.0 needs lib ^1.0.0, but lib 2.0.0 would be the one installed" "$out"
eng update --all
has "... update --all leaves it out, says why" "not updated: lib: the installed user 1.0.0 needs lib ^1.0.0" "$out"
check "... lib unchanged" 1.0.0 "$(installed lib)"
pkg c 1.0.0
ENTRY=', "requires": ["c ^1.0.0"]'; pkg a 1.0.0 ', "requires": ["c ^1.0.0"]'
listing; eng catalog --refresh; eng catalog-install a
pkg c 2.0.0
ENTRY=', "requires": ["c >=2.0.0"]'; pkg b 1.0.0 ', "requires": ["c >=2.0.0"]'
listing; eng catalog --refresh
eng catalog-plan b
check "diamond: b needs c >=2, the installed a needs c ^1: not ok" False "$(j 'd["ok"]')"
has "... why" "the installed a 1.0.0 needs c ^1.0.0, but c 2.0.0 would be the one installed" "$out"
eng catalog-install b
check "... nothing installed" "none 1.0.0" "$(installed b) $(installed c)"
ENTRY=', "conflicts": ["peace"]'; pkg hawk 1.0.0 ', "conflicts": ["peace"]'
pkg peace 1.0.0
listing; eng catalog --refresh; eng catalog-install hawk
eng catalog-plan peace
check "an installed mod's conflicts naming the new one: not ok" False "$(j 'd["ok"]')"
has "... why" "the installed hawk 1.0.0 conflicts with peace 1.0.0 (its conflicts list: peace): remove or update hawk first" "$out"
: > "$D/mods/hawk/.disabled"
eng catalog-plan peace
check "... with hawk off: ok" True "$(j 'd["ok"]')"
ENTRY=', "conflicts": ["peace"]'; pkg dove 1.0.0 ''
listing; eng catalog --refresh
eng catalog-plan dove peace
has "... and between two mods being installed" "dove 1.0.0 conflicts with peace 1.0.0 (being installed)" "$out"
mkdir -p "$D/previous/hawk"; echo '{"id": "hawk", "version": "0.9.0"}' > "$D/previous/hawk/mod.json"
eng remove hawk
check "a removed mod's staged-update leftover goes with it (review #423)" no "$([ -d $D/previous/hawk ] && echo yes || echo no)"

# ---- a range that can't be read: a plan problem, never a crash
ENTRY=', "requires": ["lib ^x.y"]'; pkg badrange 1.0.0 ''
listing; eng catalog --refresh
eng catalog-plan badrange
check "a bad range in an entry: a plan" 0 $rc
has "... with the problem" 'badrange 1.0.0: its requires \"lib ^x.y\" can'"'"'t be read' "$out"
hasnt "... no exception" "Exception" "$out"
eng catalog-install badrange
check "... not installed" "1 none" "$rc $(installed badrange)"
mkdir -p "$D/mods/oddrange"; echo '{"id": "oddrange", "version": "1.0.0", "requires": ["lib ^x.y"], "conflicts": ["c ~q"]}' > "$D/mods/oddrange/mod.json"
eng catalog-plan peace
check "... an installed mod's bad range doesn't stop other installs" True "$(j 'd["ok"]')"
rm -r "$D/mods/oddrange"

# ---- every mod zip checked before the first one goes in
pkg dep 1.0.0
ENTRY=', "requires": ["dep"]'; pkg top 1.0.0 ', "requires": ["dep"]' $T/other.key
listing; eng catalog --refresh
eng catalog-install top
check "top signed with another key than its entry's: refused" 3 $rc
has "... before anything went in" "refused top 1.0.0: top is signed by author key $O, not the expected $U (nothing was installed)" "$out"
check "... its dependency not installed on its own" none "$(installed dep)"

# ---- the owner's any-car choice: per mod, and kept (without the harness's HMGAPI_TEST_ANY_CAR)
ENTRY=', "system": {"model": ["ZZEV"]}'; pkg othercar 1.0.0 ', "system": {"model": ["ZZEV"]}'
pkg plain 1.0.0
listing; eng0 catalog --refresh
has "othercar: not for this head unit" "car: " "$(j '[m for m in d["mods"] if m["id"]=="othercar"][0]["unfit"]')"
eng0 catalog-plan othercar plain
check "... the plan isn't ok" False "$(j 'd["ok"]')"
check "... the owner may say yes, for that mod" "othercar car" "$(j '" ".join(o["id"]+" "+o["kind"] for o in d["overrides"])')"
eng0 catalog-install othercar plain --any-car=othercar
check "... installed with a yes for othercar only" 0 $rc
check "... both" "1.0.0 1.0.0" "$(installed othercar) $(installed plain)"
has "... the choice noted" "noted: othercar runs on this head unit at your own risk" "$out"
eng0 catalog
check "... and shown" True "$(j '[m for m in d["mods"] if m["id"]=="othercar"][0].get("any_car")')"
ENTRY=', "system": {"model": ["ZZEV"]}'; pkg othercar 1.1.0 ', "system": {"model": ["ZZEV"]}'
pkg plain 1.1.0; listing; eng0 catalog --refresh
eng0 update --all
check "update --all with an any-car mod installed: the others aren't held back" "1.1.0 1.1.0" "$(installed othercar) $(installed plain)"
hasnt "... nothing refused for the car" "isn't for this head unit:" "$out"

# ---- a hotspot mod on a unit whose Wi-Fi chip is never powered: for this head unit (SystemCheck's unpowered chip)
mkdir -p "$R/system/wifi" "$R/system/etc/permissions"; : > "$R/system/wifi/bcmdhd.ko"; : > "$R/system/wifi/fw_bcmdhd.bin"
printf '<permissions><feature name="com.hkmc.software.wifi.module"/></permissions>\n' > "$R/system/etc/permissions/wifi.xml"
ENTRY=', "system": {"features": ["hmgapi.wifi"]}, "wifi": {"hotspot": true}'; pkg hotspot 1.0.0 ', "system": {"features": ["hmgapi.wifi"]}, "wifi": {"hotspot": true}'
ENTRY=', "system": {"features": ["hmgapi.wifi"]}'; pkg wifionly 1.0.0 ', "system": {"features": ["hmgapi.wifi"]}'
listing; eng0 catalog --refresh
check "a hotspot mod, unpowered chip: for this head unit" None "$(j '[m for m in d["mods"] if m["id"]=="hotspot"][0].get("unfit")')"
has "... a mod that doesn't power it: not" "never powers it" "$(j '[m for m in d["mods"] if m["id"]=="wifionly"][0].get("unfit")')"
rm -r "$R/system/wifi" "$R/system/etc/permissions/wifi.xml"

# ---- the automatic check stages only pure updates: nothing new installed, nothing turned on
: > "$D/settings/allow/auto_stage_updates"
pkg newdep 1.0.0
ENTRY=', "requires": ["newdep"]'; pkg plain 1.2.0 ', "requires": ["newdep"]'
: > "$D/mods/helper/.disabled"
ENTRY=', "requires": ["helper"]'; pkg extra 1.1.0 ', "requires": ["helper"]'
listing
: > $T/before.log; [ -f $D/logs/hmgapi/updates.log ] && cp $D/logs/hmgapi/updates.log $T/before.log
eng update-check
L=$(diff $T/before.log $D/logs/hmgapi/updates.log || true)
has "an update that needs a new mod: not staged" "not staged: plain: it takes installing newdep 1.0.0 too" "$L"
has "an update that needs a mod turned on: not staged" "not staged: extra: it takes turning on helper too" "$L"
check "... neither staged, newdep not installed, helper still off" "no no none yes" "$([ -d $D/pending/plain ] && echo yes || echo no) $([ -d $D/pending/extra ] && echo yes || echo no) $(installed newdep) $([ -f $D/mods/helper/.disabled ] && echo yes)"
rm "$D/mods/helper/.disabled" "$D/settings/allow/auto_stage_updates"

# ---- update-check at most every 6 hours (2 GitHub API calls of 60 an hour each)
: > $W/requests.log
GAP=21600 eng update-check
has "a check within 6 hours of the last: not made" "not checked: the last check was 0 min ago" "$(cat $D/logs/hmgapi/updates.log)"
check "... nothing asked of GitHub" "" "$(cat $W/requests.log)"

# ---- a plan refreshes a catalogue that's old, when it can
pkg fresh 1.0.0; listing; eng catalog --refresh
pkg fresh 1.1.0; listing
eng catalog-plan fresh
check "a fresh catalogue: as checked" 1.0.0 "$(j 'd["steps"][0]["version"]')"
python3 - "$D/catalog/catalog.json" <<'P'
import json, sys
f = sys.argv[1]; d = json.load(open(f)); d["checked"] = 0; json.dump(d, open(f, "w"))
P
eng catalog-plan fresh
check "... an old one: checked again first" 1.1.0 "$(j 'd["steps"][0]["version"]')"

# ---- one entry that doesn't come: the last check's stays
mv "$CAT/fresh.json" $T/fresh.json
eng catalog --refresh
has "an entry that didn't come: still there" "fresh" "$(j '" ".join(m["id"] for m in d["mods"])')"
has "... noted" "fresh.json: HTTP 404 (the last check's entry kept)" "$(j '" ".join(d.get("notes", []))')"
mv $T/fresh.json "$CAT/fresh.json"
check "no temporary files left" "" "$(ls -a $D/catalog $D/public | grep '\.tmp$' || true)"

# ---- an index.json, when the repo has one, instead of the listing
python3 - "$CAT" <<'P'
import json,os,sys; c=sys.argv[1]; json.dump({"mods": [json.load(open(os.path.join(c,"base.json")))]}, open(os.path.join(c,"index.json"),"w"))
P
: > $W/requests.log
eng catalog --refresh
check "index.json: its mods" base "$(j '" ".join(m["id"] for m in d["mods"])')"
hasnt "... no API call" "api.github.com/repos/Open-HMG/HMG-API/contents" "$(cat $W/requests.log)"
echo '{"mods": [{"id": "Bad Id"}, {"id": "nohttps", "version": "1.0.0", "download": "http://x/y.zip", "sha256": "'"$(printf '%064d' 0)"'", "uuid": "x"}]}' > "$CAT/index.json"
eng catalog --refresh
check "bad entries left out" 0 "$(j 'len(d["mods"])')"
has "... with a note" "nohttps: left out (download isn't https)" "$out"
echo '{"mods": [' > "$CAT/index.json"
eng catalog --refresh
has "an index.json that isn't JSON: said" "the catalogue's index.json isn't JSON" "$out"
check "... the old catalogue kept" 0 "$(j 'len(d["mods"])')"
touch "$W/raw.githubusercontent.com.down"
eng catalog --refresh
has "GitHub not answering: said, the old catalogue kept" "no connection" "$out"
rm "$W/raw.githubusercontent.com.down"

# ---- mods outside the catalogue: updates from their own GitHub releases (mod.json "repo")
rm -f "$CAT/index.json"; listing
# rpkg <owner/repo> <id> <version> <mod.json extras> [key]: a signed mod zip as a release asset; sets $ZSHA, $ZSIZE
rpkg() {
    rm -rf $T/m; mkdir -p $T/m
    printf '{"id": "%s", "name": "%s mod", "version": "%s", "hmgapi": ">=1.0.0", "repo": "https://github.com/%s"%s}\n' "$2" "$2" "$3" "$1" "$4" > $T/m/mod.json
    sig sign $T/m ${5:-$T/author.key} > /dev/null
    z=$W/objects.githubusercontent.com/r/$1/$2-$3.zip; mkdir -p "$(dirname "$z")" "$W/github.com/$1/releases/download/v$3"
    (cd $T/m && rm -f "$z" && zip -q -r -X "$z" .)
    echo "https://objects.githubusercontent.com/r/$1/$2-$3.zip" > "$W/github.com/$1/releases/download/v$3/$2-$3.zip.redirect"
    ZSHA=$(python3 -c "import hashlib,sys; print(hashlib.sha256(open(sys.argv[1],'rb').read()).hexdigest())" "$z")
    ZSIZE=$(wc -c < "$z" | tr -d ' ')
}
# rel <owner/repo> <tag> <prerelease> <assets json>: one release's JSON
rel() { printf '{"tag_name": "%s", "draft": false, "prerelease": %s, "html_url": "https://github.com/%s/releases/tag/%s", "body": "notes for %s", "assets": [%s]}' "$2" "$3" "$1" "$2" "$2" "$4"; }
asset() { printf '{"name": "%s", "browser_download_url": "https://github.com/%s/releases/download/%s/%s", "size": %s%s}' "$3" "$1" "$2" "$3" "$4" "$5"; }
releases() { r=$1; shift; mkdir -p "$W/api.github.com/repos/$r"; (IFS=,; echo "[$*]") > "$W/api.github.com/repos/$r/releases_per_page=10"; }
u() { printf '%s' "$out" | python3 -c "import json,sys; t=sys.stdin.read(); d=json.loads(t[t.index('{'):]); m=[x for x in d['mods'] if x['id']==sys.argv[1]]; print(eval(sys.argv[2]) if m else None)" "$1" "$2"; }

rpkg dev/side side 1.0.0 ''
eng install $W/objects.githubusercontent.com/r/dev/side/side-1.0.0.zip
check "an unlisted mod with a repo, installed by hand" 1.0.0 "$(installed side)"
rpkg dev/side side 1.1.0 ''; S11=$ZSHA; A11=$(asset dev/side v1.1.0 side-1.1.0.zip $ZSIZE ", \"digest\": \"sha256:$ZSHA\"")
rpkg dev/side side 1.2.0-beta.1 ''; A12=$(asset dev/side v1.2.0-beta.1 side-1.2.0-beta.1.zip $ZSIZE '')
releases dev/side "$(printf '{"tag_name": "v2.0.0", "draft": true, "prerelease": false, "assets": []}')" "$(rel dev/side v1.2.0-beta.1 true "$A12")" \
    "$(rel dev/side v1.1.0 false "$A11,$(asset dev/side v1.1.0 other-1.1.0.zip 10 '')")" "$(rel dev/side v0.9.0 false '')"
: > $W/requests.log
eng updates --refresh
check "its releases: the newest final, not the draft or the beta" 1.1.0 "$(u side 'm[0]["version"]')"
check "... said where from" "release https://github.com/dev/side" "$(u side 'm[0]["source"]+" "+m[0]["repo"]')"
check "... with the release's notes" "notes for v1.1.0" "$(u side 'm[0]["notes"]')"
check "... its source: releases" releases "$(j 'd["sources"]["side"]["source"]')"
check "... one API call for its repo" 1 "$(grep -c 'api.github.com/repos/dev/side/releases?per_page=10' $W/requests.log)"
hasnt "... none for mods with no repo" "repos/test/" "$(cat $W/requests.log)"
check "... the release's SHA-256 kept (its digest)" "$S11" "$(python3 -c "import json,sys; print([m for m in json.load(open(sys.argv[1]))['mods'] if m['id']=='side'][0]['sha256'])" $D/catalog/releases.json)"
eng catalog
hasnt "... not in the Catalogue tab" '"side"' "$out"
eng update side
check "update from its release" 0 $rc
has "... checked against the release's SHA-256" "downloaded side 1.1.0 from its release (SHA-256 as the release's)" "$out"
check "... installed" 1.1.0 "$(installed side)"

# a release whose zip isn't what its digest says; one with no SHA-256 at all (the signature decides)
rpkg dev/side side 1.3.0 ''
releases dev/side "$(rel dev/side v1.3.0 false "$(asset dev/side v1.3.0 side-1.3.0.zip $ZSIZE ", \"digest\": \"sha256:$(printf '%064d' 0)\"")")"
eng updates --refresh
eng update side
check "a digest that doesn't match: refused" 1 $rc
has "... why" "the download's SHA-256 is $ZSHA, its release says" "$out"
releases dev/side "$(rel dev/side v1.3.0 false "$(asset dev/side v1.3.0 side-1.3.0.zip $ZSIZE '')")"
eng updates --refresh
eng update side
check "no SHA-256 given: the signature decides" "0 1.3.0" "$rc $(installed side)"
has "... said so" "no SHA-256 given: its signature decides" "$out"

# SHA256SUMS in the release, a zip by another key (as a key change), a zip that isn't the tag's version
rpkg dev/side side 1.4.0 '' $T/other.key
printf '%s  side-1.4.0.zip\n' "$ZSHA" > "$W/github.com/dev/side/releases/download/v1.4.0/SHA256SUMS"
releases dev/side "$(rel dev/side v1.4.0 false "$(asset dev/side v1.4.0 side-1.4.0.zip $ZSIZE ''),$(asset dev/side v1.4.0 SHA256SUMS 80 '')")"
eng updates --refresh
check "SHA256SUMS: its SHA-256 used" "$ZSHA" "$(python3 -c "import json,sys; print([m for m in json.load(open(sys.argv[1]))['mods'] if m['id']=='side'][0]['sha256'])" $D/catalog/releases.json)"
eng update side
check "a release by another author key (a key change): refused" "3 1.3.0" "$rc $(installed side)"
has "... why" "signed by a different author (uuid $O, installed mod has $U)" "$out"
rpkg dev/side side 1.6.0 ''
mkdir -p $W/github.com/dev/side/releases/download/v1.5.0; mv $W/github.com/dev/side/releases/download/v1.6.0/side-1.6.0.zip.redirect $W/github.com/dev/side/releases/download/v1.5.0/side-1.5.0.zip.redirect
releases dev/side "$(rel dev/side v1.5.0 false "$(asset dev/side v1.5.0 side-1.5.0.zip $ZSIZE '')")"
eng updates --refresh
eng update side
check "a zip that isn't the release's version: refused" 1 $rc
has "... why" "the zip is side 1.6.0" "$out"

# too large, no matching zip, a download from elsewhere: not offered, with a note
releases dev/side "$(rel dev/side v1.7.0 false "$(asset dev/side v1.7.0 side-1.7.0.zip 99999999999 '')")"
eng catalog --refresh
has "a zip larger than HMG-API takes: noted" "side 1.7.0: its zip is 99999999999 bytes" "$(j '" ".join(d.get("notes", []))')"
releases dev/side "$(rel dev/side v1.7.0 false "$(asset dev/side v1.7.0 notes.txt 10 '')")"
eng catalog --refresh
has "no zip for it: noted" "side 1.7.0: its release has no side-....zip asset" "$(j '" ".join(d.get("notes", []))')"
releases dev/side "$(rel dev/side v1.7.0 false '{"name": "side-1.7.0.zip", "browser_download_url": "https://example.com/side-1.7.0.zip", "size": 10}')"
eng updates --refresh
check "a zip from outside its repo's releases: not offered" None "$(u side 'm[0]["version"]')"

# withdrawn by a maintainer: skipped for the newest one that isn't
rpkg dev/side side 1.7.0 ''; A17=$(asset dev/side v1.7.0 side-1.7.0.zip $ZSIZE '')
rpkg dev/side side 1.8.0 ''; A18=$(asset dev/side v1.8.0 side-1.8.0.zip $ZSIZE '')
releases dev/side "$(rel dev/side v1.8.0 false "$A18")" "$(rel dev/side v1.7.0 false "$A17")"
echo '{"withdrawn": [{"id": "side", "versions": ">=1.8.0", "why": "breaks the camera"}, {"id": "base", "versions": "2.0.0", "why": "test"}]}' > "$CAT/withdrawn.json"
listing
eng catalog --refresh
hasnt "withdrawn.json isn't taken for an entry" "withdrawn: left out" "$out"
eng updates
check "a withdrawn release: the one before it offered" 1.7.0 "$(u side 'm[0]["version"]')"
check "... an installed version that's withdrawn: said" "base 2.0.0 test" "$(j '" ".join(w["id"]+" "+w["version"]+" "+w["why"] for w in d.get("withdrawn", []))')"
eng catalog
check "... and in the Catalogue tab" test "$(j '[m for m in d["mods"] if m["id"]=="base"][0].get("withdrawn")')"
rm "$CAT/withdrawn.json"; listing

# staged by the automatic check, like a catalogue update
: > "$D/settings/allow/auto_stage_updates"
GAP=0 eng update-check
has "staged from its release" "staged: side 1.3.0 -> 1.8.0" "$(cat $D/logs/hmgapi/updates.log)"
check "... in pending/" 1.8.0 "$(python3 -c "import json,sys; print(json.load(open(sys.argv[1]))['version'])" $D/pending/side/mod.json)"
rm -rf "$D/pending/side" "$D/settings/allow/auto_stage_updates"

# the owner's choice: off, then back; a listed mod from its releases instead
eng update-source side off
has "updates off" "side: updates from nowhere" "$out"
eng updates
check "... not offered" None "$(u side 'm[0]["version"]')"
eng update side
has "... updating it says why not" "side's updates are turned off" "$out"
eng update-source side default
has "... default again: its releases" "side: updates from dev/side's releases" "$out"
eng update-source base releases
check "releases for a mod with no repo: refused" 1 $rc
has "... why" "names no GitHub repo" "$out"
eng update-source side catalogue
has "the catalogue for a mod it doesn't list: refused" "side isn't in the catalogue" "$out"
eng update-source nosuch off
has "a mod that isn't installed: refused" "nosuch isn't installed" "$out"
ENTRY=; pkg both 1.0.0 ', "repo": "https://github.com/dev/both"'; listing
eng catalog --refresh
eng catalog-install both
check "a listed mod with a repo" 1.0.0 "$(installed both)"
rpkg dev/both both 1.1.0 ''; releases dev/both "$(rel dev/both v1.1.0 false "$(asset dev/both v1.1.0 both-1.1.0.zip $ZSIZE '')")"
: > $W/requests.log
eng updates --refresh
check "... from the catalogue: no update, its releases not asked" "None 0" "$(u both 'm[0]["version"]') $(grep -c 'repos/dev/both' $W/requests.log || true)"
eng update-source both releases
eng updates --refresh
check "... its releases, chosen: offered" "1.1.0 release" "$(u both 'm[0]["version"]+" "+m[0]["source"]')"
eng update-source both default
# ... off for a mod the catalogue lists: an explicit update refuses it too, as for an unlisted one,
# and so does another mod that needs the newer version (review #423)
ENTRY=; pkg both 1.2.0 ', "repo": "https://github.com/dev/both"'; listing
eng catalog --refresh
eng update-source both off
eng update both
check "a listed mod with updates off: update refused" "1 1.0.0" "$rc $(installed both)"
has "... says why" "both's updates are turned off" "$out"
ENTRY=', "requires": ["both >=1.2.0"]'; pkg needsboth 1.0.0 ', "requires": ["both >=1.2.0"]'; listing
eng catalog --refresh
eng catalog-install needsboth
check "... a mod needing its newer version: refused" "1 1.0.0 none" "$rc $(installed both) $(installed needsboth)"
has "... says why" "both's updates are turned off" "$out"
eng update-source both default
eng update both
check "... default again: updated" "0 1.2.0" "$rc $(installed both)"
rm -f "$CAT/needsboth.json"; ENTRY=; listing; eng catalog --refresh

# a beta tester stays on that mod's betas
rpkg dev/beta beta 2.0.0-beta.1 ''
eng install $W/objects.githubusercontent.com/r/dev/beta/beta-2.0.0-beta.1.zip
rpkg dev/beta beta 2.0.0-beta.2 ''; releases dev/beta "$(rel dev/beta v2.0.0-beta.2 true "$(asset dev/beta v2.0.0-beta.2 beta-2.0.0-beta.2.zip $ZSIZE '')")"
eng updates --refresh
check "a beta installed: its next beta offered" 2.0.0-beta.2 "$(u beta 'm[0]["version"]')"

# a repo moved to another owner (GitHub's API follows it): its downloads are the new repo's
rm -rf "$W/objects.githubusercontent.com/r/org"; mkdir -p "$W/objects.githubusercontent.com/r/org/beta" "$W/github.com/org/beta/releases/download/v2.0.0-beta.3"
rpkg dev/beta beta 2.0.0-beta.3 ''
mv $W/github.com/dev/beta/releases/download/v2.0.0-beta.3/beta-2.0.0-beta.3.zip.redirect $W/github.com/org/beta/releases/download/v2.0.0-beta.3/
releases dev/beta "$(rel org/beta v2.0.0-beta.3 true "$(asset org/beta v2.0.0-beta.3 beta-2.0.0-beta.3.zip $ZSIZE '')")"
eng updates --refresh
check "a moved repo: offered, from where it is now" "2.0.0-beta.3 https://github.com/org/beta" "$(u beta 'm[0]["version"]+" "+m[0]["repo"]')"
releases dev/beta "$(rel dev/beta v2.0.0-beta.3 true "$(asset org/beta v2.0.0-beta.3 beta-2.0.0-beta.3.zip $ZSIZE '')")"
eng updates --refresh
check "... a download from another repo than its release's: not offered" None "$(u beta 'm[0]["version"]')"
releases dev/beta "$(rel dev/beta v2.0.0-beta.2 true "$(asset dev/beta v2.0.0-beta.2 beta-2.0.0-beta.2.zip 100 '')")"
eng updates --refresh

# GitHub's API limit: said, the last answer kept
echo 403 > "$W/api.github.com/repos/dev/beta/releases_per_page=10.status"
echo 403 > "$W/api.github.com/repos/dev/side/releases_per_page=10.status"
eng catalog --refresh
has "the API limit: said" "GitHub's API limit (60 an hour) is reached" "$(j '" ".join(d.get("notes", []))')"
eng updates
check "... the last answers kept" "2.0.0-beta.2 1.8.0" "$(u beta 'm[0]["version"]') $(u side 'm[0]["version"]')"
rm "$W/api.github.com/repos/dev/beta/releases_per_page=10.status" "$W/api.github.com/repos/dev/side/releases_per_page=10.status"
eng remove beta; eng remove side; eng remove both

# ---- a mod replacing another under a new id ("replaces"): offered to its owners, the old one removed in the same
# install, its settings carried where the new mod has the key (the EV routing mods: CarPlay's folded into one)
mkdir -p "$D/mods/cpev" "$D/mods/needscp"
echo '{"id": "cpev", "name": "CarPlay EV", "version": "0.5.2"}' > "$D/mods/cpev/mod.json"
sig sign "$D/mods/cpev" $T/other.key > /dev/null   # another author's mod
echo '{"id": "needscp", "version": "1.0.0", "requires": ["cpev"]}' > "$D/mods/needscp/mod.json"
echo '{"precond": false, "units": "km", "speed": "warp", "level": "high", "gone": 1}' > "$D/settings/cpev.json"
CPSET='{"settings": [{"key": "precond", "type": "toggle", "default": true}, {"key": "units", "type": "choice", "default": "mi", "options": [{"value": "mi"}, {"value": "km"}]}, {"key": "speed", "type": "choice", "default": "slow", "options": [{"value": "slow"}, {"value": "fast"}]}, {"key": "level", "type": "number", "default": 3}]}'
# without the old mod's author agreeing (review #543): not offered in its place, and installed it leaves cpev alone
SETTINGS=$CPSET ENTRY=', "replaces": ["cpev <1.0.0", "elsewhere"]'; pkg unified 1.0.0 ', "replaces": ["cpev <1.0.0"]'
listing
eng updates --refresh
check "replaces by another author's key: not offered" "" "$(j '" ".join(m["id"] for m in d["mods"] if m.get("replaces"))')"
eng catalog-plan unified
check "... installing it doesn't remove cpev" "install" "$(j '" ".join(s["action"] for s in d["steps"])')"
# the catalogue says cpev's key agreed, but the zip has no handover from it: offered, refused before anything goes in
SETTINGS=$CPSET ENTRY=', "replaces": ["cpev <1.0.0", "elsewhere"], "replaces_keys": {"cpev": ["'$O'"]}'; pkg unified 1.0.0 ', "replaces": ["cpev <1.0.0"]'
listing
eng updates --refresh
check "replaces_keys names cpev's key: offered" "unified" "$(j '" ".join(m["id"] for m in d["mods"] if m.get("replaces"))')"
rm -r "$D/mods/needscp"
eng catalog-install unified
check "... the zip without cpev's handover: refused" 3 $rc
has "... why" "refused unified: it can't replace cpev (cpev's author (key $O) hasn't handed it over" "$out"
check "... nothing installed, nothing removed" "none 0.5.2" "$(installed unified) $(installed cpev)"
# cpev's key signs a step for cpev in the new mod's key-handover.json: it takes over
mkdir -p "$D/mods/needscp"; echo '{"id": "needscp", "version": "1.0.0", "requires": ["cpev"]}' > "$D/mods/needscp/mod.json"
PREPKG='sig handover $T/m $T/other.key $T/author.key.pub cpev > /dev/null'
SETTINGS=$CPSET ENTRY=', "replaces": ["cpev <1.0.0", "elsewhere"], "replaces_keys": {"cpev": ["'$O'"]}'; pkg unified 1.0.0 ', "replaces": ["cpev <1.0.0"]'
listing
eng updates --refresh
check "replaces, handed over: offered to the old mod's owners" "unified" "$(j '" ".join(m["id"] for m in d["mods"] if m.get("replaces"))')"
check "... in place of what, and the version installed" "cpev 0.5.2 CarPlay EV" "$(j '[m for m in d["mods"] if m["id"]=="unified"][0]["replaces"]["id"]') $(j '[m for m in d["mods"] if m["id"]=="unified"][0]["installed"]') $(j '[m for m in d["mods"] if m["id"]=="unified"][0]["replaces"]["name"]')"
mkdir -p "$D/settings/allow"; : > "$D/settings/allow/auto_stage_updates"
eng update-check
has "... never staged by the automatic check" "not staged: unified replaces cpev: install it yourself" "$(cat $D/logs/hmgapi/updates.log)"
check "... nothing put aside" no "$([ -d "$D/pending/unified" ] && echo yes || echo no)"
rm "$D/settings/allow/auto_stage_updates"
eng catalog-plan unified
check "the plan: install it, then remove what it replaces" "install remove" "$(j '" ".join(s["action"] for s in d["steps"])')"
check "... the removal says by what" "unified" "$(j '[s for s in d["steps"] if s["action"]=="remove"][0]["replaced_by"]')"
check "... with both names, as the Updates row has them (review #424)" "CarPlay EV|unified mod" "$(j '[s["name"]+"|"+s["replaced_by_name"] for s in d["steps"] if s["action"]=="remove"][0]')"
check "... a mod that requires the old one: not ok" False "$(j 'd["ok"]')"
has "... why" "the installed needscp 1.0.0 needs cpev, but cpev would be removed (unified replaces it)" "$out"
rm -r "$D/mods/needscp"
eng catalog-plan cpev --update
check "updating the old mod (out of the catalogue): its replacement" "unified:install cpev:remove" "$(j '" ".join(s["id"] + ":" + s["action"] for s in d["steps"])')"
has "... said so" "cpev is replaced by unified 1.0.0: installing it removes cpev" "$out"
# the removal failing: the new mod stays off, so no apply runs both
export HMGAPI_TEST_FAIL="remove:cpev"
eng catalog-install unified
unset HMGAPI_TEST_FAIL
check "the old mod's removal fails" 1 $rc
has "... said, with what to do" "turned off; remove cpev yourself (engine remove cpev), then turn unified on" "$out"
check "... both installed, the new one off" "1.0.0 yes 0.5.2" "$(installed unified) $([ -f $D/mods/unified/.disabled ] && echo yes || echo no) $(installed cpev)"
eng remove unified; rm -f "$D/settings/unified.json"
eng catalog-install unified
check "installed" 0 $rc
check "... the new mod in and on, the old one out" "1.0.0 no none" "$(installed unified) $([ -f $D/mods/unified/.disabled ] && echo yes || echo no) $(installed cpev)"
has "... said" "replacing cpev 0.5.2 with unified: its settings carried over (precond, units)" "$out"
check "... the settings the new mod has, of the same kind, a choice only if it's one of the new mod's" "{'precond': False, 'units': 'km'}" "$(python3 -c "import json; print(json.load(open('$D/settings/unified.json')))")"
check "... the old mod's own settings stay where they were" 1 "$(python3 -c "import json; print(json.load(open('$D/settings/cpev.json'))['gone'])")"
eng updates
check "... no longer offered" "" "$(j '" ".join(m["id"] for m in d["mods"] if m.get("replaces"))')"
eng remove unified

# ---- an update to a replacement keeps the owner's choice: the old mod off, the new one goes in off too,
# by name or with --all; the old mod on, the new one on (review #423)
cpev() { rm -rf "$D/mods/cpev"; mkdir -p "$D/mods/cpev"; echo '{"id": "cpev", "name": "CarPlay EV", "version": "0.5.2"}' > "$D/mods/cpev/mod.json"
         sig sign "$D/mods/cpev" $T/other.key > /dev/null; [ "$1" = off ] && : > "$D/mods/cpev/.disabled"; true; }
onoff() { echo "$(installed unified) $([ -f $D/mods/unified/.disabled ] && echo off || echo on) $(installed cpev)"; }
cpev off
eng catalog-plan cpev --update
check "updating an old mod that's off: its replacement planned off" True "$(j '[s for s in d["steps"] if s["id"]=="unified"][0].get("stays_off")')"
eng update cpev
check "update cpev (off): the replacement in and off, cpev out" "1.0.0 off none" "$(onoff)"
has "... said" "left unified off, as what it replaces was" "$out"
eng remove unified; cpev off
eng update --all
check "update --all with cpev off: the replacement in and off" "1.0.0 off none" "$(onoff)"
eng remove unified; cpev on
eng update cpev
check "update cpev (on): the replacement in and on" "1.0.0 on none" "$(onoff)"
eng remove unified
# ... but a mod updated with it that needs the replacement turns it on, whichever of the two is planned
# first (review #423: otherwise the replacement went in off and the plan refused its own batch)
needsuni() { rm -rf "$D/mods/needsuni"; mkdir -p "$D/mods/needsuni"; echo '{"id": "needsuni", "version": "1.0.0"}' > "$D/mods/needsuni/mod.json"
             sig sign "$D/mods/needsuni" $T/author.key > /dev/null; }
PREPKG=''; ENTRY=', "requires": ["unified >=1.0.0"]'; pkg needsuni 1.1.0 ', "requires": ["unified >=1.0.0"]'
listing; eng catalog --refresh
needsuni; cpev off
eng catalog-plan needsuni cpev --update
check "cpev off, needsuni (needs unified) updated with it: unified planned on" "True False" \
    "$(j '[s for s in d["steps"] if s["id"]=="unified"][0].get("turn_on")') $(j '[s for s in d["steps"] if s["id"]=="unified"][0].get("stays_off", False)')"
check "... the plan ok" True "$(j 'd["ok"]')"
eng catalog-plan cpev needsuni --update
check "... planned the other way round: on too, ok" "True True" "$(j '[s for s in d["steps"] if s["id"]=="unified"][0].get("turn_on")') $(j 'd["ok"]')"
eng update cpev needsuni
check "update cpev needsuni: unified in and on, cpev out, needsuni updated" "0 1.0.0 on none 1.1.0" "$rc $(onoff) $(installed needsuni)"
eng remove unified; needsuni; cpev off
eng update needsuni cpev
check "update needsuni cpev: the same" "0 1.0.0 on none 1.1.0" "$rc $(onoff) $(installed needsuni)"
eng remove unified; needsuni; cpev off
eng update --all
check "update --all: the same" "0 1.0.0 on none 1.1.0" "$rc $(onoff) $(installed needsuni)"
eng remove unified; eng remove needsuni; rm -f "$CAT/needsuni.json"; listing; eng catalog --refresh

# ---- HMG-API's own update waits for staged mod updates to be settled, as the rest does (review #423)
echo '{"ids": ["stg"]}' > "$D/state/staged-swap.json"
eng update hmgapi
check "update hmgapi with a staged updates' record: refused" 1 $rc
has "... why" "staged mod updates aren't settled: run \`engine recover\` first" "$out"
rm "$D/state/staged-swap.json"

# ---- the catalogue's "replaces" isn't signed: the package's own mod.json must name the old mod, with the
# installed version in its range, even where both are by the same author key (review #423)
mkdir -p "$D/mods/samekey"; echo '{"id": "samekey", "version": "0.5.2"}' > "$D/mods/samekey/mod.json"
sig sign "$D/mods/samekey" $T/author.key > /dev/null
ENTRY=', "replaces": ["samekey"]'; pkg taker 1.0.0 ''
listing; eng catalog --refresh
eng catalog-install taker
check "the catalogue says it replaces samekey (same key), its package doesn't: refused" 3 $rc
has "... why" "its signed mod.json doesn't name samekey 0.5.2" "$out"
check "... nothing installed, nothing removed" "none 0.5.2" "$(installed taker) $(installed samekey)"
ENTRY=', "replaces": ["samekey"]'; pkg taker 1.0.0 ', "replaces": ["samekey <0.5.0"]'
listing; eng catalog --refresh
eng catalog-install taker
check "... its package names samekey, but not the installed 0.5.2: refused" 3 $rc
ENTRY=', "replaces": ["samekey"]'; pkg taker 1.0.0 ', "replaces": ["samekey <1.0.0"]'
listing; eng catalog --refresh
eng catalog-install taker
check "... its package names it: replaced" "0 1.0.0 none" "$rc $(installed taker) $(installed samekey)"
eng remove taker

# ---- removing a mod others require: warned
eng remove base
has "a removal others need: warned" "app requires base: it won't load until base is installed again" "$out"

# ---- a failed apply: the staged update's code is back before the apps it held start again (review #423),
# so no restarted app loads the new mod code on the old /system files
pkg stg 1.0.0; listing; eng catalog --refresh; eng catalog-install stg
pkg stg 1.1.0; listing; eng catalog --refresh
mkdir -p "$D/settings/allow"; : > "$D/settings/allow/auto_stage_updates"
GAP=0 eng update-check
check "stg 1.1.0 staged" "1.0.0 1.1.0" "$(installed stg) $(python3 -c "import json; print(json.load(open('$D/pending/stg/mod.json'))['version'])")"
mkdir -p "$R/system/app" "$R/data/system" "$D/mods/sysapp"
echo stock > "$R/system/app/Held.apk"; echo changed > "$D/mods/sysapp/Held.apk.new"
echo '{"id": "sysapp", "version": "1.0.0"}' > "$D/mods/sysapp/mod.json"
echo '{"changes": [{"type": "add", "path": "/system/app/Held.apk", "src": "Held.apk.new", "stock": "any"}]}' > "$D/mods/sysapp/patches.json"
printf '<packages>\n<package name="com.test.held" codePath="/system/app/Held.apk" flags="572997" ft="1" version="1" userId="10010">\n</packages>\n' > "$R/data/system/packages.xml"
cat > $T/pm <<EOF
#!/bin/sh
case "\$1 \$2" in
    "list packages") [ "\$3" = -f ] && echo package:/system/app/Held.apk=com.test.held; true ;;
    "disable "*) echo "Package \$2 new state: disabled" ;;
    "enable "*) python3 -c "import json; print(json.load(open('$D/mods/stg/mod.json'))['version'])" > $T/saw; echo "Package \$2 new state: enabled" ;;
esac
EOF
chmod +x $T/pm; rm -f $T/saw
export HMGAPI_PM=$T/pm HMGAPI_PROPS="sys.boot_completed=1" HMGAPI_TEST_FAIL="swap:/system/app/Held.apk"
eng apply
unset HMGAPI_PM HMGAPI_PROPS HMGAPI_TEST_FAIL
check "an apply that fails with a staged update and a held app" 1 $rc
has "... rolled back" "rolled back: every file is as it was before this apply" "$out"
check "... the held app started again with the old mod code in place" 1.0.0 "$(cat $T/saw 2>/dev/null)"
check "... the update staged again" "1.0.0 1.1.0" "$(installed stg) $(python3 -c "import json; print(json.load(open('$D/pending/stg/mod.json'))['version'])")"
# ... and a power cut while it puts the staged update back: the journal is still there (their only
# record by then), so the next start's recover finishes it (review #423)
rm -f $T/saw
export HMGAPI_PM=$T/pm HMGAPI_PROPS="sys.boot_completed=1" HMGAPI_TEST_FAIL="swap:/system/app/Held.apk halt-stage-back:stg"
eng apply
unset HMGAPI_TEST_FAIL
check "a power cut before the staged update is back: the journal kept" yes "$([ -f $D/state/journal.json ] && echo yes || echo no)"
check "... the staged code still in mods/" 1.1.0 "$(installed stg)"
eng recover
check "... recover puts it back" "0 1.0.0 1.1.0" "$rc $(installed stg) $(python3 -c "import json; print(json.load(open('$D/pending/stg/mod.json'))['version'])")"
check "... and lets the journal go" no "$([ -f $D/state/journal.json ] && echo yes || echo no)"
check "... the held app started, on the old code" 1.0.0 "$(cat $T/saw 2>/dev/null)"
# ... and when the staged update can't be put back: its record stays, the held app stays off, and
# recover tries again until it can (review #423)
rm -f $T/saw
export HMGAPI_PM=$T/pm HMGAPI_PROPS="sys.boot_completed=1" HMGAPI_TEST_FAIL="swap:/system/app/Held.apk stage-back:stg"
eng apply
check "an apply that fails and can't put the staged update back" 1 $rc
has "... says so, the record kept" "not put back yet: stg" "$out"
check "... the record is there" yes "$([ -f $D/state/staged-swap.json ] && echo yes || echo no)"
check "... the held app isn't started on that mix" "" "$(cat $T/saw 2>/dev/null)"
eng plan
check "... other engine commands wait for recover" 1 $rc
export HMGAPI_TEST_FAIL="stage-back:stg"
eng recover
check "recover while it still can't: not done" 1 $rc
has "... says so" "recover didn't finish" "$out"
check "... the record still there" yes "$([ -f $D/state/staged-swap.json ] && echo yes || echo no)"
unset HMGAPI_TEST_FAIL
eng recover
check "recover once it can: done" 0 $rc
check "... the old version back, the update staged again" "1.0.0 1.1.0" "$(installed stg) $(python3 -c "import json; print(json.load(open('$D/pending/stg/mod.json'))['version'])")"
check "... the record gone" no "$([ -f $D/state/staged-swap.json ] && echo yes || echo no)"
check "... the held app started, on the old code" 1.0.0 "$(cat $T/saw 2>/dev/null)"
unset HMGAPI_PM HMGAPI_PROPS
rm -rf "$D/mods/sysapp" "$D/pending/stg" "$R/data/system/packages.xml" "$D/settings/allow/auto_stage_updates"
eng apply

[ $fail = 0 ] && echo "all catalogue checks passed"
exit $fail
