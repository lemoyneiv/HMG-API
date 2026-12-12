#!/bin/sh
# Off-car test of the audio effects test-load (core/fxprobe/fxprobe.c, hmgapi.engine.FxProbe):
# the library built for this computer (-DHOST) runs test effect libraries (core/runtime/test/fx)
# that crash in each step, hang, or answer wrongly, through FxProbe.main (the process FxProbe.run
# starts; audio-effects-test.sh covers run's wait and how it reads "ready" and "done"). Needs cc
# and the JDK's jni.h; skipped otherwise.
set -e
cd "$(dirname "$0")/../.."
CP=$(mktemp -d); trap 'rm -rf "$CP"' EXIT
JH=$(java -XshowSettings:properties -version 2>&1 | sed -n 's/^ *java.home = //p')
# the test libraries call no libc; macOS's linker still wants libSystem in every dylib
case $(uname) in Darwin) OS=darwin EXT=dylib NOSTD= ;; *) OS=linux EXT=so NOSTD=-nostdlib ;; esac
if ! command -v cc >/dev/null || [ ! -f "$JH/include/jni.h" ]; then
    echo "skip  the test-load library on this computer: needs cc and the JDK's jni.h"
    exit 0
fi
sh tools/engine-classes.sh "$CP" 2>/dev/null
cc -DHOST -shared -fPIC -Wall -Werror -I"$JH/include" -I"$JH/include/$OS" -o "$CP/libhmgapi_fxprobe.$EXT" core/fxprobe/fxprobe.c
for m in 0 1 2 3 4 5 6; do cc -DMODE=$m -shared -fPIC -Wall -Werror $NOSTD -o "$CP/libfx$m.$EXT" core/runtime/test/fx/fxcrash.c; done
fail=0
U=c0ffee00-0000-1111-2222-333344445555
U2=c0ffee01-0000-1111-2222-333344445555
run() {   # run <mode> <uuids>: exit code and output of the test-load
    set +e
    out=$(java -cp "$CP" hmgapi.engine.FxProbe "$CP/libhmgapi_fxprobe.$EXT" libc "$CP/libfx$1.$EXT" "$2" 3 2>/dev/null); rc=$?
    set -e
}
check() { if [ "$2" = "$3" ]; then echo "ok    $1"; else echo "FAIL  $1: wanted [$2], got [$3]"; fail=1; fi; }
run 0 "$U $U2"
check "a working library: 0" 0 $rc
check "... ready, one line per effect, created, with its name, done" "ready
ok $U created HMG-API test effect
ok $U2 created HMG-API test effect
done 0" "$out"
run 1 $U; check "crash when loaded (a constructor): 3, the signal and the step" "3 ready
crash 11 load" "$rc $out"
run 2 $U; check "crash in get_descriptor: the effect named" "3 ready
crash 11 get_descriptor $U" "$rc $out"
run 3 $U; check "crash in create_effect" "3 ready
crash 11 create_effect $U" "$rc $out"
run 6 $U; check "crash on EFFECT_CMD_INIT" "3 ready
crash 11 EFFECT_CMD_INIT $U" "$rc $out"
run 4 $U; check "a hang: 4 after the timeout" "4 ready
hang create_effect $U" "$rc $out"
run 5 $U; check "an answer for another uuid: 2 (Android skips it, no crash)" "2 ready
fail get_descriptor $U: answered for another uuid
done 2" "$rc $out"
set +e; out=$(java -cp "$CP" hmgapi.engine.FxProbe "$CP/libhmgapi_fxprobe.$EXT" libc "$CP/nothere.$EXT" "$U" 3 2>/dev/null); rc=$?; set -e
case "$rc $out" in "1 ready
fail load: "*"
done 1") echo "ok    a library that won't load: 1, dlerror's words" ;; *) echo "FAIL  won't load: [$rc $out]"; fail=1 ;; esac
run 0 "not-a-uuid"; check "a malformed uuid: 2" "2 ready
fail uuid: not-a-uuid
done 2" "$rc $out"
exit $fail
