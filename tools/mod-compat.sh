#!/bin/sh
# Every catalogue mod's listed release against this tree's engine: what a mod that never
# updates gets from this HMG-API (#468, mods keep working on 2.0). Per mod, on a made-up
# head unit:
#   - its download (the catalogue's "download"), checked against the catalogue's "sha256"
#   - engine install --any-car (which car doesn't matter here), plan, remove
#   - every point in its hooks.points is in this tree's catalogue (core/hookpoints)
# A mod fails on: a download that isn't the catalogue's sha256, an install the engine refuses
# (needs another HMG-API, a mod.json this engine can't read, its signature), an engine error,
# a hook point this tree doesn't have, or a remove that fails. Problems in the plan about the
# made-up unit's files (a file it doesn't have, not the stock bytes a mod expects) belong to
# the made-up unit, not the mod: shown, never a failure.
#   tools/mod-compat.sh [--version <v>] [catalog/<id>.json ...]   default: every catalog/*.json
# --version <v>: test against HMG-API <v> (the release being made: release.yml passes the tag's),
# built from this tree with its HMGAPI_VERSION set to <v>. Without it, the tree's own version.
# A download is tried 3 times. One that still fails is "couldn't download": a warning, not a
# failure, since the mod's host being down says nothing about the mod (its sha256 not matching
# the catalogue's is a failure). Not cached: the catalogue's sha256 pins what owners get.
# MODCOMPAT_DL=<dir>: keep the downloads there (else a temporary folder).
# MODCOMPAT_WAIT=<s>: seconds between download tries (default 10).
# Needs: java, javac, curl, python3. Downloads are only data for the engine, which checks them.
set -e
cd "$(dirname "$0")/.."
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
DL=${MODCOMPAT_DL:-$T/dl}; mkdir -p "$DL"
VERSION=
if [ "$1" = --version ]; then VERSION=${2#v}; shift 2; fi
CP=$T/cp; mkdir -p "$CP"
if [ -n "$VERSION" ]; then
    case $VERSION in [0-9]*.[0-9]*.[0-9]*) ;; *) echo "mod-compat: --version wants x.y.z[-...], not $VERSION" >&2; exit 2 ;; esac
    mkdir -p "$T/src"; cp core/runtime/java/hmgapi/engine/*.java "$T/src/"
    python3 -I - "$T/src/Engine.java" "$VERSION" <<'PY'
import re, sys
p, v = sys.argv[1], sys.argv[2]
s = open(p).read()
s, n = re.subn(r'(HMGAPI_VERSION = ")[^"]*(")', lambda m: m.group(1) + v + m.group(2), s, count=1)
assert n == 1, "HMGAPI_VERSION not found in Engine.java"
open(p, "w").write(s)
PY
    javac --release 8 -Xlint:-options -nowarn -d "$CP" "$T"/src/*.java
else
    sh tools/engine-classes.sh "$CP" 2>/dev/null
    VERSION=$(sed -n 's/.*HMGAPI_VERSION = "\([^"]*\)".*/\1/p' core/runtime/java/hmgapi/engine/Engine.java)
fi
echo "Against HMG-API $VERSION"
POINTS=$T/points.txt
# the catalogue's ids, and the old ids it still takes (core/hookpoints-aliases.json, docs/hook-naming.md)
python3 -I - core/hookpoints/*.json > "$POINTS" <<'PY'
import json, os, sys
ids = {p["id"] for f in sys.argv[1:] for p in json.load(open(f))["points"]}
if os.path.exists("core/hookpoints-aliases.json"):
    ids |= set(json.load(open("core/hookpoints-aliases.json")))
print("\n".join(sorted(ids)))
PY
[ $# -gt 0 ] || set -- catalog/*.json
field() { python3 -I -c 'import json, sys; print(json.load(open(sys.argv[1])).get(sys.argv[2], ""))' "$1" "$2"; }
sha256() { if command -v sha256sum >/dev/null; then sha256sum "$1"; else shasum -a 256 "$1"; fi | cut -d' ' -f1; }   # macOS: shasum
WAIT=${MODCOMPAT_WAIT:-10}
fetch() {   # fetch <url> <file>: 3 tries
    for try in 1 2 3; do
        curl -fsSL -o "$2.part" "$1" 2>/dev/null && mv "$2.part" "$2" && return 0
        [ $try = 3 ] || sleep "$WAIT"
    done
    rm -f "$2.part"; return 1
}
bad=0; n=0; skipped=0
for c in "$@"; do
    id=$(field "$c" id); url=$(field "$c" download); sha=$(field "$c" sha256); ver=$(field "$c" version)
    n=$((n + 1)); why=
    z=$DL/$id-$ver.zip
    if [ ! -f "$z" ] && ! fetch "$url" "$z"; then
        echo "SKIP  $id $ver: couldn't download $url (3 tries): not tested"
        [ -z "$GITHUB_ACTIONS" ] || echo "::warning::$id $ver: couldn't download $url (3 tries): not tested"
        skipped=$((skipped + 1)); continue
    else
        have=$(sha256 "$z")
        [ "$have" = "$sha" ] || why="download's sha256 is $have, the catalogue says $sha"
    fi
    if [ -z "$why" ]; then
        R=$T/root-$id; rm -rf "$R"
        mkdir -p "$R/system/lib" "$R/system/app" "$R/system/onebin/cvev_us" "$R/system/etc/permissions" "$R/data/hmgapi/mods" "$R/data/hmgapi/settings"
        printf '#-/system/etc/permissions/com.hkmc.software.wifihotspot.xml\n' > "$R/system/onebin/cvev_us/featurexml.cfg"
        eng() { set +e; out=$(HMGAPI_ROOT=$R HMGAPI_HOST=1 HMGAPI_TEST_ANY_CAR=1 HMGAPI_PRODUCT=CVEV.USA.0000.V015.012.260507 \
                HMGAPI_ONEBIN=cvev_us java -cp "$CP" hmgapi.engine.Engine "$@" 2>&1); rc=$?; set -e; }
        eng install "$z" --any-car
        if [ $rc != 0 ]; then
            why="engine install refused it (exit $rc): $(echo "$out" | grep -v '^WARNING' | grep . | head -1)"
        else
            eng plan
            case "$out" in *"engine error"*) why="engine plan: $(echo "$out" | grep 'engine error' | head -1)" ;; esac
            [ $rc = 0 ] || [ $rc = 3 ] || why="${why:-engine plan exit $rc}"
            mock=$(echo "$out" | grep -E "^(problem|  )" | grep -v -E "^  safety" || true)
            unknown=$(unzip -p "$z" mod.json | python3 -I -c '
import json, sys
pts = set(open(sys.argv[1]).read().split())
m = json.load(sys.stdin)
# an optional point ({"mode": ..., "optional": true}) this tree lacks is no problem: the engine loads the mod without it
decl = (m.get("hooks") or {}).get("points") or {}
print(" ".join(sorted(p for p, v in decl.items() if p not in pts and not (isinstance(v, dict) and v.get("optional") is True))))' "$POINTS")
            [ -z "$unknown" ] || why="${why:+$why; }hook points this HMG-API doesn't have: $unknown"
            eng remove "$id"
            [ $rc = 0 ] || why="${why:+$why; }engine remove failed (exit $rc)"
        fi
    fi
    if [ -n "$why" ]; then
        echo "FAIL  $id $ver: $why"; bad=$((bad + 1))
    else
        echo "ok    $id $ver: installs, plans and removes on HMG-API $VERSION$( [ -n "$mock" ] && echo ' (the made-up unit lacks some of its files: not the mod'"'"'s problem)')"
    fi
done
echo "$((n - bad - skipped)) of $n catalogue mods work on HMG-API $VERSION$( [ $bad = 0 ] || echo ", $bad don't")$( [ $skipped = 0 ] || echo ", $skipped couldn't be downloaded (not tested)")"
[ $bad = 0 ]
