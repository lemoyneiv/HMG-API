#!/bin/sh
# tools/env.sh's javac choice and check, with fake javacs and d8s: JAVAC=javac (the program on
# PATH, not env.sh's own javac function), JAVAC as a path, JAVA17_HOME; no javac, JDK 8 and 9;
# javac 21+ refused with build-tools 34's d8 or none, let through with a newer d8; and build.sh
# checks even with JDK_OK=1 in the environment.
# Each case under every shell here (sh, bash, dash), with a time limit: a javac that calls itself
# never ends.
cd "$(dirname "$0")/.."
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
fail=0
check() { if [ "$2" = "$3" ]; then echo "ok    $1"; else echo "FAIL  $1: wanted [$2], got [$3]"; fail=1; fi; }
fake() {   # dir, version: a javac that says its version and, when compiling, "compiled"
    mkdir -p "$1/bin"
    printf '#!/bin/sh\n[ "$1" = -version ] && { echo "javac %s" >&2; exit 0; }\necho compiled\n' "$2" > "$1/bin/javac"
    chmod 755 "$1/bin/javac"
}
fake "$T/j17" 17.0.9
fake "$T/j25" 25.0.1
fake "$T/j9" 9.0.4
fake "$T/j8" 1.8.0_392
fake_d8() {   # SDK dir, d8 version
    mkdir -p "$1/build-tools/99.0.0"
    printf '#!/bin/sh\necho "D8 %s-dev (build 0)"\n' "$2" > "$1/build-tools/99.0.0/d8"
    chmod 755 "$1/build-tools/99.0.0/d8"
}
fake_d8 "$T/sdk-old" 8.2.2
fake_d8 "$T/sdk-new" 8.5.35
FIX="Install JDK 17 (CI uses it), or point JAVAC (or JAVA17_HOME) at one"
ENV=$PWD/tools/env.sh
TO=; command -v timeout > /dev/null && TO="timeout 20"   # none on macOS: a loop there ends in a stack overflow
# run: shell, PATH dir, extra env..., -- script
run() {
    s=$1 p=$2; shift 2
    out=$(env -i HOME="$T" PATH="$p:/usr/bin:/bin" "$@" $TO "$s" -c '. "$0"; '"$SCRIPT" "$ENV" 2>&1); rc=$?
}
for s in sh bash dash; do
    command -v $s > /dev/null || { echo "skip  $s (not here)"; continue; }
    SCRIPT='jdk_check && javac -d x A.java'
    run $s "$T/j17/bin" JAVAC=javac
    check "$s: JAVAC=javac runs the javac on PATH" "0 compiled" "$rc $out"
    run $s "$T/j17/bin" JAVAC="$T/j17/bin/javac"
    check "$s: JAVAC as a path" "0 compiled" "$rc $out"
    run $s /nonexistent JAVA17_HOME="$T/j17" JAVA_HOME=/nonexistent
    check "$s: JAVA17_HOME's javac 17" "0 compiled" "$rc $out"
    run $s /nonexistent JAVAC="$T/j9/bin/javac"
    check "$s: javac 9 is fine" "0 compiled" "$rc $out"
    SCRIPT='jdk_check'
    run $s /nonexistent JAVAC="$T/none/javac"
    check "$s: no javac" "1 no javac found ($T/none/javac). $FIX." "$rc $out"
    run $s /nonexistent JAVAC="$T/j8/bin/javac"
    check "$s: JDK 8 is too old" "1 javac 8 is too old (--release 8 needs JDK 9 or later). $FIX." "$rc $out"
    D8MSG="d8 8.2 and older (build-tools 34 and older) can't read what javac 21 and later write. $FIX, or use newer build-tools."
    run $s "$T/j25/bin" JAVAC=javac ANDROID_HOME="$T/sdk-old"
    check "$s: javac 25 with d8 8.2.2 refused" "1 javac 25 with d8 8.2.2: $D8MSG" "$rc $out"
    run $s "$T/j25/bin" JAVAC=javac ANDROID_HOME="$T/nosdk"
    check "$s: javac 25 with no d8 refused" "1 javac 25 with d8 (not found): $D8MSG" "$rc $out"
    run $s "$T/j25/bin" JAVAC=javac ANDROID_HOME="$T/sdk-new"
    check "$s: javac 25 with d8 8.5.35 let through" "0 " "$rc $out"
done
# build.sh's own flag, not one from the environment, says the check passed
out=$(env -i HOME="$T" PATH="/usr/bin:/bin" JDK_OK=1 jdk_ok=1 JAVAC="$T/j25/bin/javac" ANDROID_HOME="$T/sdk-old" $TO sh ./build.sh runtime 2>&1); rc=$?
check "build.sh checks with JDK_OK=1 exported" "1 javac 25 with d8 8.2.2: $D8MSG" "$rc $out"
exit $fail
