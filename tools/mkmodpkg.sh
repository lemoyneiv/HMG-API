#!/bin/sh
# Make a signed mod package: out/packages/<id>-<version>.zip from mods/<id>, signed
# with the author's key: the mod folder (but build.sh, test.sh, src, tools, native) with
# what build-mod.sh built on top (hooks.jar, the APK, and what the mod's executable
# build.sh, if it has one, wrote in build-mod.sh's out dir).
#   tools/mkmodpkg.sh mods/<id> <author key>
# New key: java -cp out/engine-host hmgapi.engine.Signing keygen <key file>
# Moving a mod to a new key: hmgapi.engine.Signing handover <mod dir> <old key> <new key.pub>
# (docs/mod-reference.md, "Moving to a new key")
# In the mod SDK (bin/mkmodpkg.sh), the mod dir is relative to where it's run, the
# package goes to $OUT/packages (default ./out), and the mod is built with
# bin/build-mod.sh, or taken as built from HMGAPI_MOD_BUILD (build-mod.sh's out dir).
# New key there: java -cp <sdk>/lib/hmgapi-engine.jar hmgapi.engine.Signing keygen <key file>
set -e
HERE=$(cd "$(dirname "$0")" && pwd)
M=${1:?usage: mkmodpkg.sh <mod dir> <key>}; KEY=${2:?usage: mkmodpkg.sh <mod dir> <key>}
M=${M%/}
if [ -f "$HERE/../lib/hmgapi-engine.jar" ]; then   # the mod SDK
    SDK=yes CP=$HERE/../lib/hmgapi-engine.jar PKGS=${OUT:-$PWD/out}/packages
    case $KEY in /*) ;; *) KEY=$PWD/$KEY ;; esac
else
    SDK=no CP=out/engine-host
    cd "$HERE/.."
    PKGS=$PWD/out/packages
    mkdir -p "$CP" && javac --release 8 -Xlint:-options -nowarn -d "$CP" core/runtime/java/hmgapi/engine/*.java 2>/dev/null
fi
# mod.json's top-level "id" and "version" (not one nested in "requires" or "apps")
field() { python3 -c 'import json,sys; j=json.load(open(sys.argv[1])); v=j.get(sys.argv[2]) if isinstance(j, dict) else None; print(v if isinstance(v, str) else "")' "$1" "$2"; }
ID=$(field "$M/mod.json" id) || { echo "mkmodpkg.sh: $M/mod.json isn't valid JSON"; exit 1; }
VER=$(field "$M/mod.json" version)
[ -n "$ID" ] && [ -n "$VER" ] || { echo "mkmodpkg.sh: $M/mod.json needs an \"id\" and a \"version\""; exit 1; }
W=$(mktemp -d); trap 'rm -rf "$W"' EXIT
mkdir -p "$W/$ID"
APPSRC=no; [ -f "$M/app/AndroidManifest.xml" ] && APPSRC=yes   # app/ is the mod's APK source: the package gets the built APK
for f in "$M"/*; do
    case "${f##*/}" in build.sh|test.sh|src|tools|native) ;; app) [ $APPSRC = yes ] || cp -r "$f" "$W/$ID/" ;; *) cp -r "$f" "$W/$ID/" ;; esac
done
if [ -d "$M/src" ] || [ $APPSRC = yes ] || [ -x "$M/build.sh" ]; then
    if [ $SDK = no ]; then ./build.sh mods >/dev/null || exit 1; B=out/mods/$ID
    elif [ -n "$HMGAPI_MOD_BUILD" ]; then B=$HMGAPI_MOD_BUILD
    else B=$W/build; sh "$HERE/build-mod.sh" "$M" "$B" "$W/work" >/dev/null || exit 1
    fi
    [ -f "$B/mod.json" ] && [ "$(field "$B/mod.json" id 2>/dev/null)" = "$ID" ] \
        || { echo "mkmodpkg.sh: $B isn't $ID as built (build-mod.sh's out dir for $M, with its mod.json)"; exit 1; }
    cp -R "$B"/. "$W/$ID/"   # what build-mod.sh built, the mod's build.sh's files too
fi
[ -d "$M/src" ] && { [ -f "$W/$ID/hooks.jar" ] || { echo "mkmodpkg.sh: no hooks.jar in $B"; exit 1; }; }
if [ $APPSRC = yes ]; then
    APK=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["apps"][0]["apk"])' "$M/mod.json")
    [ -f "$W/$ID/$APK" ] || { echo "no built $APK"; exit 1; }
fi
# Everything in the mod's folder goes into the package, which is public: a signing key
# left there (the author key itself, an app's keystore) would go out with it, signed.
LEAK=$(cd "$W/$ID" && {
    find . -type f \( -name '*.key' -o -name '*.p12' -o -name '*.pfx' -o -name '*.pem' -o -name '*.jks' -o -name '*.keystore' \)
    grep -rlE -e '-----BEGIN [A-Z ]*PRIVATE KEY-----' . 2>/dev/null || true   # none: not an error (set -e)
    find . -type f | while read -r f; do if cmp -s "$f" "$KEY"; then echo "$f"; fi; done
} | sort -u)
if [ -n "$LEAK" ]; then
    echo "mkmodpkg.sh: not packaging $ID: these look like signing keys, and the package is public:"
    echo "$LEAK" | sed 's#^\./#  #'
    echo "Keep keys outside the mod's folder."
    exit 1
fi
java -cp "$CP" hmgapi.engine.Signing sign "$W/$ID" "$KEY"
mkdir -p "$PKGS"
Z=$PKGS/$ID-$VER.zip
rm -f "$Z"
# fixed order and times: the same mod and key give the same zip on any machine
# (UTC and the C locale for all of it: zip writes local times, sort follows the locale)
(cd "$W/$ID" && export TZ=UTC LC_ALL=C && find . -type f | sort | xargs touch -d 2026-01-01T00:00:00 && find . -type f | sort | zip -q -X -D "$Z" -@)
java -cp "$CP" hmgapi.engine.Signing verify "$W/$ID"
echo "$Z"
