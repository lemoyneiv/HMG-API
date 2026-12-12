# Shared build settings, sourced by build.sh and the tests.
SDK=${ANDROID_HOME:-$HOME/Android}
BT=$(ls -d "$SDK"/build-tools/* 2>/dev/null | tail -1)
D8="$BT/d8"
ANDROID_JAR=$(ls "$SDK"/platforms/android-*/android.jar 2>/dev/null | tail -1)   # compile only; code uses API 19
# freestanding static ARM (no libc): hmgapid, the zygote wrapper, lpatch
ARM_STATIC="--target=armv7a-linux-gnueabi -mthumb -march=armv7-a -mfloat-abi=soft -Os \
  -ffreestanding -fno-builtin -nostdlib -static -fno-stack-protector -fuse-ld=lld \
  -Wl,-e,_start -Wl,--build-id=none"
APP_KEY=${HMGAPI_KEY:-$HOME/hmg-private/keys/leafia-app.p12}
# javac: JDK 17, as CI. javac 21 and later write a MethodParameters entry with no names for an
# inner class's constructor (even with --release 8), and d8 8.2 (build-tools 34) crashes on it
# ("String.length()" ... is null). The code targets Android 4.4 through --release 8 and
# --min-api 19 either way. JAVAC overrides; otherwise the first JDK 17 found, else plain javac
# (jdk_check says so before a build).
# "command": JAVAC=javac (or a second source of this file) names the program on PATH, never the
# javac function below, which would call itself
javac_major() {   # 17 for "javac 17.0.9", 8 for JDK 8's "javac 1.8.0_392"; nothing when there's no javac
    command "$1" -version 2>&1 | while read -r n v; do
        [ "$n" = javac ] || continue
        case $v in 1.*) v=${v#1.} ;; esac
        echo "${v%%.*}"
    done
}
if [ -z "${JAVAC:-}" ]; then
    # Homebrew's openjdk@17 is keg-only: not on PATH and not in java_home
    for j in "${JAVA17_HOME:-}" "${JAVA_HOME:-}" /usr/lib/jvm/temurin-17-jdk /usr/lib/jvm/java-17-openjdk \
        /usr/lib/jvm/java-17-openjdk-amd64 /usr/lib/jvm/java-17 \
        "$( [ -x /usr/libexec/java_home ] && /usr/libexec/java_home -v 17 2>/dev/null)" \
        /opt/homebrew/opt/openjdk@17 /usr/local/opt/openjdk@17; do
        [ -n "$j" ] && [ -x "$j/bin/javac" ] && [ "$(javac_major "$j/bin/javac")" = 17 ] && { JAVAC=$j/bin/javac; break; }
    done
    JAVAC=${JAVAC:-$(command -v javac || echo javac)}
fi
javac() { command "$JAVAC" "$@"; }   # every javac below (build.sh, build-mod.sh, the tests) is this one
d8_version() { "$D8" --version 2>/dev/null | while read -r n v rest; do [ "$n" = D8 ] && echo "${v%%-*}"; done; }   # 8.2.2 for "D8 8.2.2-dev ..."
jdk_check() {   # before a build that runs d8
    fix="Install JDK 17 (CI uses it), or point JAVAC (or JAVA17_HOME) at one"
    m=$(javac_major "$JAVAC")
    case $m in
        '') echo "no javac found ($JAVAC). $fix."; return 1 ;;
        [0-8]) echo "javac $m is too old (--release 8 needs JDK 9 or later). $fix."; return 1 ;;
        9|1[0-9]|20) return 0 ;;
    esac
    # javac 21 and later: only d8 8.2 and older crash on its classes
    v=$(d8_version)
    case $v in
        [0-9]*.[0-9]*)
            a=${v%%.*}; b=${v#*.}; b=${b%%.*}
            case $a$b in *[!0-9]*) ;; *) { [ "$a" -gt 8 ] || { [ "$a" -eq 8 ] && [ "$b" -gt 2 ]; }; } && return 0 ;; esac ;;
    esac
    echo "javac $m with d8 ${v:-(not found)}: d8 8.2 and older (build-tools 34 and older) can't read what javac 21 and later write. $fix, or use newer build-tools."
    return 1
}
