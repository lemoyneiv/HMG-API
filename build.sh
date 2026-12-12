#!/bin/sh
# Build HMG-API into out/.
#   ./build.sh            everything
#   ./build.sh <part>     hmgapid | zygote | loader | fetchlib | fxprobe | runtime | client | app | mods | lpatch | payload | sdk
# payload (out/payload): everything install/common/install.sh puts on the unit,
# with a MANIFEST of md5s; every installer (adb, USB stick) carries it.
# sdk (out/dist/hmgapi-mod-sdk-<version>.zip): what a mod in its own repo builds, tests and
# packages with (docs/mod-repos.md section 3); not in the default build.
# Needs clang + lld, JDK 17 and the Android SDK (build-tools, a platform android.jar).
# The app is signed with HMG-API's key (HMGAPI_KEY, a .p12 with a .pass beside it);
# without it, with a throwaway key (fine for tests, not for a release).
set -e
cd "$(dirname "$0")"
REPO=$PWD
. tools/env.sh
OUT=${OUT:-$REPO/out}
mkdir -p "$OUT"

hmgapid() { OUT="$OUT" sh core/hmgapid/build.sh; }

zygote() {
    # the known stock app_process md5s, built in for the USB rescue (a stick can't add to them)
    sums=$(grep -v '^#' install/common/stock.txt | while read -r m _; do [ -n "$m" ] && printf '%s,' "$m"; done)
    # One app_process serves every build checked so far. The rescue takes any md5 listed, so with a
    # second one a stick made on one build could rescue a car on another (and install.sh and
    # uninstall.sh would then put that file on /system): the wrapper has to check the unit's build first.
    case "${sums%,}" in *,*)
        echo "install/common/stock.txt lists more than one app_process md5: the zygote wrapper's USB rescue must check the unit's build before that (#530)" >&2
        return 1 ;;
    esac
    clang $ARM_STATIC -Wall -DSTOCKSUMS="\"${sums%,}\"" -o "$OUT/app_process" core/zygote/zygote.c
    md5sum "$OUT/app_process"
}

loader() {
    # against stand-ins for the head unit's libc/liblog/libdl (core/loader/syslib-stubs.sh: the same
    # bytes as linking the unit's own; KitKat linker: DT_HASH, no GNU hash)
    sh core/loader/syslib-stubs.sh "$OUT/syslib" >/dev/null
    clang --target=armv7a-linux-androideabi -mthumb -march=armv7-a -mfloat-abi=softfp -Os -fPIC \
      -ffreestanding -fno-builtin -nostdlib -shared -fno-stack-protector -fuse-ld=lld \
      -Wl,--hash-style=sysv -Wl,-z,defs -Wl,--build-id=none -Wl,-soname,libhmgapi_hook.so \
      -o "$OUT/libhmgapi_hook.so" core/loader/loader.c core/loader/ble.c "$OUT/syslib/libc.so" "$OUT/syslib/liblog.so" "$OUT/syslib/libdl.so"
    md5sum "$OUT/libhmgapi_hook.so"
}

fetchlib() {
    # libhmgapi_fetch.so (core/fetch/fetch.c): the engine's HTTPS through the unit's own libssl; no libc
    # or system headers, only dlopen/dlsym from the unit's libdl (the loader's stand-in)
    sh core/loader/syslib-stubs.sh "$OUT/syslib" >/dev/null
    clang --target=armv7a-linux-androideabi -mthumb -march=armv7-a -mfloat-abi=softfp -Os -fPIC \
      -ffreestanding -fno-builtin -nostdlib -shared -fno-stack-protector -fno-exceptions -fno-asynchronous-unwind-tables -fuse-ld=lld \
      -Wl,-z,now -Wl,--no-rosegment -Wl,--hash-style=sysv -Wl,-z,defs -Wl,--build-id=none -Wl,-soname,libhmgapi_fetch.so \
      -o "$OUT/libhmgapi_fetch.so" core/fetch/fetch.c "$OUT/syslib/libdl.so"
    md5sum "$OUT/libhmgapi_fetch.so"
}

fxprobe() {
    # libhmgapi_fxprobe.so (core/fxprobe/fxprobe.c): a mod's audio effect library test-loaded in a
    # throwaway process before it goes in the effects list (AudioEffects.tryLoad); no libc, as fetchlib
    sh core/loader/syslib-stubs.sh "$OUT/syslib" >/dev/null
    clang --target=armv7a-linux-androideabi -mthumb -march=armv7-a -mfloat-abi=softfp -Os -fPIC -Wall -Werror \
      -ffreestanding -fno-builtin -nostdlib -shared -fno-stack-protector -fno-exceptions -fno-asynchronous-unwind-tables -fuse-ld=lld \
      -Wl,-z,now -Wl,--no-rosegment -Wl,--hash-style=sysv -Wl,-z,defs -Wl,--build-id=none -Wl,-soname,libhmgapi_fxprobe.so \
      -o "$OUT/libhmgapi_fxprobe.so" core/fxprobe/fxprobe.c "$OUT/syslib/libdl.so"
    md5sum "$OUT/libhmgapi_fxprobe.so"
}

runtime() {
    rm -rf "$OUT/classes" "$OUT/runtime-stubs" && mkdir -p "$OUT/classes" "$OUT/runtime-stubs"
    # stubs/: signatures of the car's own classes the runtime extends (compile only, never in the jar)
    javac --release 8 -Xlint:-options -nowarn -cp "$ANDROID_JAR" -d "$OUT/runtime-stubs" $(find core/runtime/stubs -name '*.java')
    javac --release 8 -Xlint:-options -nowarn -cp "$ANDROID_JAR:$OUT/runtime-stubs" -d "$OUT/classes" $(find core/runtime/java -name '*.java')
    "$D8" --release --min-api 19 --lib "$ANDROID_JAR" --classpath "$OUT/runtime-stubs" --output "$OUT/hmgapi-hook.jar" $(find "$OUT/classes" -name '*.class')
    md5sum "$OUT/hmgapi-hook.jar"
}

mods() {
    [ -d "$OUT/classes" ] || runtime
    [ -f "$OUT/hmgapi-client.jar" ] || client
    rm -rf "$OUT/mods" "$OUT/mod-build" && mkdir -p "$OUT/mods"
    for m in mods/examples/*/; do   # the mods HMG-API ships live in their own repos (docs/mod-repos.md)
        id=$(basename "$m")
        # mods built before this one are on the classpath: a mod compiles against the API of mods it requires
        deps=$(find "$OUT/mod-build" -mindepth 2 -maxdepth 2 -type d -name classes 2>/dev/null | tr '\n' ':')
        HMGAPI_CP="$OUT/classes" HMGAPI_CLIENT="$OUT/hmgapi-client.jar" HMGAPI_MOD_CP="${deps%:}" HMGAPI_APP_KEY="$OUT/example-app.p12" \
            sh tools/build-mod.sh "$m" "$OUT/mods/$id" "$OUT/mod-build/$id"
    done
}

app() {
    W="$OUT/app-build"
    rm -rf "$W" && mkdir -p "$W/classes"
    "$BT/aapt2" compile --dir core/app/res -o "$W/res.zip"
    "$BT/aapt2" link -I "$ANDROID_JAR" --manifest core/app/AndroidManifest.xml --min-sdk-version 19 --target-sdk-version 19 \
        -o "$W/base.apk" "$W/res.zip"
    javac --release 8 -Xlint:-options -nowarn -cp "$ANDROID_JAR" -d "$W/classes" $(find core/app/java -name '*.java')
    "$D8" --release --min-api 19 --lib "$ANDROID_JAR" --output "$W" $(find "$W/classes" -name '*.class')
    cp "$W/base.apk" "$W/unsigned.apk"
    (cd "$W" && zip -q -X unsigned.apk classes.dex)
    "$BT/zipalign" -f 4 "$W/unsigned.apk" "$W/aligned.apk"
    # v1 (JAR) signing only: plenty for API 19 (the head unit's install allowlist,
    # not the digest, is what refuses unknown signers while booted; see core/app/install.sh)
    if [ ! -f "$APP_KEY" ]; then   # no HMG-API key here (CI, a contributor): a throwaway one
        APP_KEY="$OUT/throwaway-app.p12"
        [ -f "$APP_KEY" ] || keytool -genkeypair -keystore "$APP_KEY" -storetype pkcs12 -storepass throwaway -keypass throwaway \
            -alias app -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=HMG-API test build" >/dev/null 2>&1
        echo throwaway > "${APP_KEY%.p12}.pass"
        echo "app: signed with a throwaway key (set HMGAPI_KEY for a release)" >&2
    fi
    "$BT/apksigner" sign --ks "$APP_KEY" --ks-pass "file:${APP_KEY%.p12}.pass" --min-sdk-version 9 \
        --v2-signing-enabled false --v3-signing-enabled false --out "$OUT/HmgApi.apk" "$W/aligned.apk" 2>/dev/null
    md5sum "$OUT/HmgApi.apk"
}

# hmgapi-client.jar: for mods' own apps and services to compile against and bundle (plain classes; their build dexes it)
client() {
    W="$OUT/client-build"
    rm -rf "$W" && mkdir -p "$W/classes"
    javac --release 8 -Xlint:-options -nowarn -cp "$ANDROID_JAR" -d "$W/classes" $(find core/client/java -name '*.java')
    (cd "$W/classes" && jar cf "$OUT/hmgapi-client.jar" hmgapi)
    md5sum "$OUT/hmgapi-client.jar"
}

lpatch() { OUT="$OUT" sh tools/lpatch/build.sh; }

payload() {
    P="$OUT/payload"
    rm -rf "$P" && mkdir -p "$P"
    for f in hmgapid lpatch app_process libhmgapi_hook.so libhmgapi_fetch.so libhmgapi_fxprobe.so hmgapi-hook.jar HmgApi.apk; do
        [ -f "$OUT/$f" ] || { echo "payload: no out/$f (build it first)"; exit 1; }
        cp "$OUT/$f" "$P/"
    done
    cp install/common/install.sh install/common/uninstall.sh install/common/lib.sh install/common/stock.txt install/common/app-pending.sh install/common/app-open.sh install/common/hook-check.sh install/common/after-nemesis.sh install/common/boot.sh "$P/"
    # the hooks engine nemesis-sync keeps in an older release's NEMESIS listings (install/nemesis/README.md)
    mkdir -p "$P/nemesis/scripts" "$P/nemesis/mod/scripts"
    cp install/nemesis/scripts/preuninstall.sh "$P/nemesis/scripts/"
    cp install/nemesis/mod/scripts/preuninstall.sh "$P/nemesis/mod/scripts/"
    # the hook maps, with every point id in the catalogue (a map missing one isn't used)
    # the repo keeps one base map plus each build's differences (tools/maplib.py); the unit
    # reads every build's full per-app files, as before
    python3 tools/maplib.py expand "$P/maps" || exit 1
    rm -f "$P/maps/coverage.json"   # tools/test-hooks.py's baseline, for the repo only
    rm -f "$P/maps/cars.json"       # tools/carcounts.py's car folders, for the docs only
    # the catalogue itself: the on-car mapper (engine map-car) finds points by their shapes
    mkdir -p "$P/maps/catalogue" && cp core/hookpoints/*.json "$P/maps/catalogue/"
    python3 -c 'import glob,json; [print(p["id"]) for f in sorted(glob.glob("core/hookpoints/*.json")) for p in json.load(open(f))["points"]]' > "$P/maps/points.txt"
    # the catalogue's "allow": the highest mode a mod may hook each listed point with (CarMap.allow)
    python3 -c 'import glob,json; [print(p["id"], p["allow"]) for f in sorted(glob.glob("core/hookpoints/*.json")) for p in json.load(open(f))["points"] if "allow" in p]' > "$P/maps/point-allow.txt"
    # MAPS.md5, not MAPS: next to the maps folder, names differing only in case are the same
    # name on FAT/exFAT sticks, Windows and macOS (one of the two was lost when unzipped there).
    # LC_ALL=C here and in MANIFEST: the same order, so the same bytes, in any locale
    (cd "$P" && find maps -type f | LC_ALL=C sort | xargs md5sum > MAPS.md5)
    sed -n 's/.*HMGAPI_VERSION = "\(.*\)";/\1/p' core/runtime/java/hmgapi/engine/Engine.java > "$P/VERSION"
    echo "$(git rev-parse --short HEAD 2>/dev/null || echo local)$(git diff --quiet HEAD 2>/dev/null || echo +) $(date -u +%Y-%m-%d)" > "$P/BUILD"
    (cd "$P" && md5sum hmgapid lpatch app_process libhmgapi_hook.so libhmgapi_fetch.so libhmgapi_fxprobe.so hmgapi-hook.jar HmgApi.apk install.sh uninstall.sh lib.sh stock.txt app-pending.sh app-open.sh hook-check.sh after-nemesis.sh boot.sh MAPS.md5 $(find nemesis -type f | LC_ALL=C sort) > MANIFEST)
    echo "payload $(cat "$P/VERSION") ($(cat "$P/BUILD")): $P"
}

sdk() {
    [ -d "$OUT/classes" ] && [ -d "$OUT/runtime-stubs" ] || runtime
    [ -f "$OUT/hmgapi-client.jar" ] || client
    [ -x "$OUT/lpatch-host" ] || lpatch
    S="$OUT/sdk"
    rm -rf "$S" "$OUT/sdk-build" && mkdir -p "$S/lib" "$S/bin" "$S/src/lpatch" "$S/test" "$S/catalogue" "$OUT/sdk-build/engine"
    V=$(sed -n 's/.*HMGAPI_VERSION = "\(.*\)";/\1/p' core/runtime/java/hmgapi/engine/Engine.java)
    # fixed order and times, as tools/mkmodpkg.sh: the same classes give the same jar on any machine
    # (UTC and the C locale for all of it: zip writes local times, sort follows the locale)
    jarof() { (cd "$1" && export TZ=UTC LC_ALL=C && find . -type f | sort | xargs touch -d 2026-01-01T00:00:00 && find . -type f | sed 's#^\./##' | sort | zip -q -X -D "$2" -@); }
    jarof "$OUT/classes" "$S/lib/hmgapi-runtime.jar"            # compile only, never in a mod
    jarof "$OUT/runtime-stubs" "$S/lib/hmgapi-runtime-stubs.jar"
    cp "$OUT/hmgapi-client.jar" "$S/lib/"
    # the engine on its own (no Android classes): host tests, Signing, ScriptCheck
    javac --release 8 -Xlint:-options -nowarn -d "$OUT/sdk-build/engine" core/runtime/java/hmgapi/engine/*.java
    jarof "$OUT/sdk-build/engine" "$S/lib/hmgapi-engine.jar"
    # MemRecipeTest: a mod's native recipes on real libraries (<stock> <patched> <recipe> triples);
    # RecipeCheck: without them, against the recipes of the mods it requires (test/lib.sh plan_test);
    # Requires: a mod's "requires" read and matched as the engine does (bin/mod-deps.py);
    # SiteFindTest: its relocatable ones (--same, --fuzz)
    mkdir -p "$OUT/sdk-build/engine-test"
    javac --release 8 -Xlint:-options -nowarn -cp "$OUT/sdk-build/engine" -d "$OUT/sdk-build/engine-test" \
        core/runtime/test/hmgapi/engine/MemRecipeTest.java core/runtime/test/hmgapi/engine/RecipeCheck.java \
        core/runtime/test/hmgapi/engine/Requires.java core/runtime/test/hmgapi/engine/SiteFindTest.java
    jarof "$OUT/sdk-build/engine-test" "$S/test/hmgapi-engine-test.jar"
    cp "$OUT/lpatch-host" "$S/bin/"
    cp tools/lpatch/lpatch.c tools/lpatch/build.sh "$S/src/lpatch/"
    cp tools/build-mod.sh tools/env.sh tools/mkmodpkg.sh \
        tools/check-scripts.sh tools/check-points.py tools/mkrecipe.py tools/mkdelta.py tools/mkmemrecipe.py tools/sitefind.py tools/mkicon.sh tools/mod-draft.py "$S/bin/"
    cp tools/requirements.txt core/runtime/unit-commands.txt "$S/"
    cp tools/sdk/hmgapi-mod tools/sdk/mod-deps.py "$S/bin/"   # the mod's loop, wrapping the tools above
    cp tools/sdk/lib.sh "$S/test/lib.sh"
    cp tools/sdk/plan.py "$S/test/plan.py"
    # the hook maps (public: point names and md5s), for test/lib.sh's plan test: expanded,
    # every build's full per-app files, as the unit reads them (tools/maplib.py)
    python3 tools/maplib.py expand "$S/maps" || exit 1
    rm -f "$S/maps/coverage.json"   # tools/test-hooks.py's baseline, for the repo only
    rm -f "$S/maps/cars.json"       # tools/carcounts.py's car folders, for the docs only
    cp tools/sdk/README.txt LICENSE "$S/"
    cp core/hookpoints/*.json "$S/catalogue/"
    cp core/hookpoints-aliases.json "$S/aliases.json"
    python3 -c 'import glob,json; [print(p["id"]) for f in sorted(glob.glob("core/hookpoints/*.json")) for p in json.load(open(f))["points"]]' > "$S/points.txt"
    python3 -c 'import glob,json; [print(p["id"], p["allow"]) for f in sorted(glob.glob("core/hookpoints/*.json")) for p in json.load(open(f))["points"] if "allow" in p]' > "$S/point-allow.txt"
    echo "$V" > "$S/VERSION"
    echo "$(git rev-parse HEAD 2>/dev/null || echo local)$(git diff --quiet HEAD 2>/dev/null || echo +)" > "$S/BUILD"
    chmod 755 "$S"/bin/*
    mkdir -p "$OUT/dist"
    Z="$OUT/dist/hmgapi-mod-sdk-$V.zip"
    rm -f "$Z"
    (cd "$S" && export TZ=UTC LC_ALL=C && find . -type f | sort | xargs touch -d 2026-01-01T00:00:00 && find . -type f | sed 's#^\./##' | sort | zip -q -X "$Z" -@)
    echo "sdk $V: $Z"
}

if [ $# -eq 0 ]; then
    set -- hmgapid zygote loader fetchlib fxprobe runtime client mods app lpatch payload
fi
jdk_ok=   # set once jdk_check passed (never from the environment)
for part in "$@"; do
    case $part in
        # only the parts that compile Java need JDK 17 (d8 can't read javac 21+ output);
        # hmgapid, zygote, loader, fetchlib, fxprobe, lpatch and payload build without any JDK
        runtime|client|mods|app|sdk) [ -n "$jdk_ok" ] || { jdk_check || exit 1; jdk_ok=1; }; $part ;;
        hmgapid|zygote|loader|fetchlib|fxprobe|lpatch|payload) $part ;;
        *) echo "unknown part: $part"; exit 2 ;;
    esac
done
