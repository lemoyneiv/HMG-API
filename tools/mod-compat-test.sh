#!/bin/sh
# Off-car test of tools/mod-compat.sh: catalogue entries pointing at local signed mods (file://),
# one that works and one for each way a mod can fail on this HMG-API.
set -e
cd "$(dirname "$0")/.."
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
CP=$T/cp; mkdir -p "$CP"; sh tools/engine-classes.sh "$CP" 2>/dev/null
sha256() { if command -v sha256sum >/dev/null; then sha256sum "$1"; else shasum -a 256 "$1"; fi | cut -d' ' -f1; }   # macOS: shasum
fail=0
check() { if [ "$2" = "$3" ]; then echo "ok    $1"; else echo "FAIL  $1: wanted [$2], got [$3]"; fail=1; fi; }
has() { case "$3" in *"$2"*) echo "ok    $1" ;; *) echo "FAIL  $1: wanted [$2] in [$3]"; fail=1 ;; esac; }
hasnt() { case "$3" in *"$2"*) echo "FAIL  $1: [$2] in [$3]"; fail=1 ;; *) echo "ok    $1" ;; esac; }
java -cp "$CP" hmgapi.engine.Signing keygen "$T/author.key" > /dev/null
POINT=$(python3 -I -c 'import json, glob; print(sorted(p["id"] for f in glob.glob("core/hookpoints/*.json") for p in json.load(open(f))["points"])[0])')
mk() {   # mk <id> <"hmgapi"> [hooks.points json]: a signed mod zip and its catalogue entry
    rm -rf "$T/m"; mkdir -p "$T/m"
    pts=$3; [ -n "$pts" ] || pts='{}'   # not ${3:-{\}}: shells parse that differently (bash 3.2 on macOS)
    printf '{"id": "%s", "name": "%s", "version": "1.0.0", "hmgapi": "%s", "description": "test", "hooks": {"points": %s}}\n' \
        "$1" "$1" "$2" "$pts" > "$T/m/mod.json"
    java -cp "$CP" hmgapi.engine.Signing sign "$T/m" "$T/author.key" > /dev/null
    (cd "$T/m" && zip -q -r -X "$T/$1.zip" .)
    printf '{"id": "%s", "version": "1.0.0", "download": "file://%s", "sha256": "%s"}\n' \
        "$1" "$T/$1.zip" "$(sha256 "$T/$1.zip")" > "$T/$1.json"
}
run() { set +e; out=$(MODCOMPAT_WAIT=0 sh tools/mod-compat.sh "$@" 2>&1); rc=$?; set -e; }

mk good ">=1.0.0" "{\"$POINT\": \"before\"}"
run "$T/good.json"
check "a mod that works: exit 0" 0 $rc
has "... says so" "ok    good 1.0.0: installs, plans and removes" "$out"
has "... and counts it" "1 of 1 catalogue mods work on HMG-API" "$out"
has "... naming the version it tested against (the tree's)" "Against HMG-API $(sed -n 's/.*HMGAPI_VERSION = "\([^"]*\)".*/\1/p' core/runtime/java/hmgapi/engine/Engine.java)" "$out"

mk wrongsum ">=1.0.0"
sed 's/"sha256": "[0-9a-f]*"/"sha256": "0000"/' "$T/wrongsum.json" > "$T/x" && mv "$T/x" "$T/wrongsum.json"
run "$T/wrongsum.json"
has "download isn't the catalogue's sha256: fails" "FAIL  wrongsum 1.0.0: download's sha256 is" "$out"

mk future ">=99.0.0"
run "$T/future.json"
has "needs a newer HMG-API: fails, saying why" "FAIL  future 1.0.0: engine install refused it" "$out"
has "... the engine's reason" "needs HMG-API >=99.0.0" "$out"

mk gone ">=1.0.0" '{"framework.no_such_point": "before"}'
run "$T/gone.json"
has "a hook point this HMG-API doesn't have: fails, naming it" "hook points this HMG-API doesn't have: framework.no_such_point" "$out"
mk soon ">=1.0.0" "{\"$POINT\": \"before\", \"framework.no_such_point\": {\"mode\": \"observe\", \"optional\": true}}"
run "$T/soon.json"
check "an optional point this HMG-API doesn't have: works (the engine loads the mod without it)" 0 $rc
hasnt "... not named as missing" "doesn't have" "$out"

run "$T/good.json" "$T/future.json"
check "one bad mod among others: exit 1" 1 $rc
has "... the count" "1 of 2 catalogue mods work" "$out"
has "... and how many don't" ", 1 don't" "$out"

# --version: tested against the release being made, not the tree's own version
mk later ">=7.5.0"
run "$T/later.json"
check "a mod needing a later HMG-API than the tree's: fails" 1 $rc
run --version 7.5.0 "$T/later.json"
check "... with --version 7.5.0: works" 0 $rc
has "... against that version" "Against HMG-API 7.5.0" "$out"
has "... and says so per mod" "ok    later 1.0.0: installs, plans and removes on HMG-API 7.5.0" "$out"
run --version v7.5.0-beta.1 "$T/good.json"
has "a tag's leading v is dropped" "Against HMG-API 7.5.0-beta.1" "$out"
run --version banana "$T/good.json"
check "--version that isn't a version: refused" 2 $rc

# a download that never arrives: not tested, a warning, not a failure
mk away ">=1.0.0"; rm "$T/away.zip"
run "$T/away.json"
check "can't download: exit 0 (the host, not the mod)" 0 $rc
has "... shown as not tested" "SKIP  away 1.0.0: couldn't download file://$T/away.zip (3 tries): not tested" "$out"
has "... in the count" "0 of 1 catalogue mods work on HMG-API" "$out"
has "... as not downloaded" "1 couldn't be downloaded (not tested)" "$out"
run "$T/away.json" "$T/future.json"
check "can't download one, another fails: still exit 1" 1 $rc
exit $fail
