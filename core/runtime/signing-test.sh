#!/bin/sh
# Off-car test of mod signing (hmgapi.engine.Signing) on a desktop JVM.
set -e
cd "$(dirname "$0")/../.."
CP=$(mktemp -d); T=$(mktemp -d)
trap 'rm -rf "$T" "$CP"' EXIT
sh tools/engine-classes.sh "$CP"
S() { java -cp "$CP" hmgapi.engine.Signing "$@"; }
fail=0
check() { if [ "$2" = "$3" ]; then echo "ok    $1"; else echo "FAIL  $1: wanted [$2], got [$3]"; fail=1; fi; }
has() { case "$3" in *"$2"*) echo "ok    $1" ;; *) echo "FAIL  $1: wanted [$2] in [$3]"; fail=1 ;; esac; }
v() { set +e; out=$(S verify "$@" 2>&1); rc=$?; set -e; }

S keygen "$T/author.key" > "$T/kg"
U=$(S uuid "$T/author.key")
has "keygen prints the uuid" "uuid: $U" "$(cat "$T/kg")"
check "uuid from .pub is the same" "$U" "$(S uuid "$T/author.key.pub")"
case "$U" in ????????-????-8???-[89ab]???-????????????) echo "ok    uuid format" ;; *) echo "FAIL  uuid format $U"; fail=1 ;; esac
set +e; S keygen "$T/author.key" >/dev/null 2>&1; rc=$?; set -e
check "keygen won't overwrite a key" 1 $rc

cp -r mods/examples/hello "$T/hello"
has "sign" "signed hello 1.0.0" "$(S sign "$T/hello" "$T/author.key")"
v "$T/hello"; check "verify" 0 $rc; has "verify names it" "ok: hello 1.0.0 uuid $U" "$out"
v "$T/hello" "$U"; check "verify with the expected uuid" 0 $rc
v "$T/hello" "00000000-0000-8000-8000-000000000000"; check "different author refused" 1 $rc
has "says why" "signed by a different author" "$out"

cp -r "$T/hello" "$T/t1"; echo " " >> "$T/t1/settings.json"
v "$T/t1"; check "changed file refused" 1 $rc; has "names the file" "file changed after signing: settings.json" "$out"
cp -r "$T/hello" "$T/t2"; echo x > "$T/t2/extra.txt"
v "$T/t2"; check "extra file refused" 1 $rc; has "names it" "file not in the manifest: extra.txt" "$out"
cp -r "$T/hello" "$T/t3"; rm "$T/t3/settings.json"
v "$T/t3"; check "missing file refused" 1 $rc
cp -r "$T/hello" "$T/t4"; rm -r "$T/t4/META-HMGAPI"
v "$T/t4"; check "unsigned refused" 1 $rc; has "says unsigned" "not signed" "$out"

# a forger re-signs with their own key but keeps the original uuid in the manifest
S keygen "$T/forger.key" > /dev/null
cp -r "$T/hello" "$T/t5"; S sign "$T/t5" "$T/forger.key" > /dev/null
f=$T/t5/META-HMGAPI/manifest.json; sed "s/\"uuid\": \"[^\"]*\"/\"uuid\": \"$U\"/" "$f" > "$f.new" && mv "$f.new" "$f"   # no sed -i: BSD sed's differs
v "$T/t5"; check "forged uuid refused" 1 $rc
v "$T/t5" "$U"; check "forged uuid refused (expected uuid)" 1 $rc
cp -r "$T/hello" "$T/t6"; S sign "$T/t6" "$T/forger.key" > /dev/null
v "$T/t6" "$U"; check "update by another key refused" 1 $rc
cp -r "$T/hello" "$T/t7"; sed 's/"version": "1.0.0"/"version": "9.9.9"/' "$T/t7/mod.json" > "$T/t7/mod.json.new" && mv "$T/t7/mod.json.new" "$T/t7/mod.json"
v "$T/t7"; check "edited mod.json refused" 1 $rc

# key handover: the installed key says which key the mod moves to (key-handover.json)
S keygen "$T/new.key" > /dev/null; S keygen "$T/newer.key" > /dev/null; N=$(S uuid "$T/new.key")
hc() { set +e; out=$(S handover-check "$@" 2>&1); rc=$?; set -e; }
cp -r mods/examples/hello "$T/h"; rm -rf "$T/h/META-HMGAPI"
has "handover" "key-handover hello: $U to $N (1 step)" "$(S handover "$T/h" "$T/author.key" "$T/new.key.pub")"
S sign "$T/h" "$T/new.key" > /dev/null
v "$T/h"; check "... the handover file is signed with the mod" 0 $rc
hc "$T/h" "$U"; check "handover-check: the old key to the new one" 0 $rc; has "says so" "ok: hello 1.0.0 key $U to $N" "$out"
hc "$T/h" "00000000-0000-8000-8000-000000000000"; check "... from a key it doesn't name: refused" 1 $rc
has "... says why" "has no step from key 00000000-0000-8000-8000-000000000000" "$out"
set +e; S handover "$T/h" "$T/author.key" "$T/newer.key" > /dev/null 2>&1; rc=$?; set -e
check "... the same old key can't hand over twice" 1 $rc
has "a second step" "(2 steps)" "$(S handover "$T/h" "$T/new.key" "$T/newer.key")"
S sign "$T/h" "$T/newer.key" > /dev/null
hc "$T/h" "$U"; check "a chain: old to new to newer" 0 $rc
hc "$T/h" "$N"; check "... and from the middle" 0 $rc
# a forger's step: their own signature, claiming to leave the real key
cp -r mods/examples/hello "$T/f"; rm -rf "$T/f/META-HMGAPI"; S handover "$T/f" "$T/forger.key" "$T/new.key.pub" > /dev/null
python3 - "$T/f/key-handover.json" "$U" "$(cat "$T/author.key.pub")" <<'P'
import json, sys
d = json.load(open(sys.argv[1])); d['steps'][0]['from'] = sys.argv[2]; d['steps'][0]['from_key'] = sys.argv[3].strip()
json.dump(d, open(sys.argv[1], 'w'))
P
S sign "$T/f" "$T/new.key" > /dev/null
hc "$T/f" "$U"; check "a step not signed by the key it leaves: refused" 1 $rc; has "... says why" "isn't signed by that key" "$out"
# another mod's handover doesn't move this one
cp -r "$T/h" "$T/o"; sed 's/"id": "hello"/"id": "other"/' "$T/o/mod.json" > "$T/o/mod.json.new" && mv "$T/o/mod.json.new" "$T/o/mod.json"
S sign "$T/o" "$T/newer.key" > /dev/null
hc "$T/o" "$U"; check "another mod's handover: refused" 1 $rc; has "... says why" "is for hello, not other" "$out"
# a mod taking over another under a new id (review #543): the old mod's key signs a step for the old id
cp -r mods/examples/hello "$T/r"; rm -rf "$T/r/META-HMGAPI"
set +e; out=$(S handover "$T/r" "$T/forger.key" "$T/new.key.pub" old-hello 2>&1); rc=$?; set -e
check "a step for an id the mod doesn't replace: refused" 1 $rc; has "... says why" "doesn't list old-hello in \"replaces\"" "$out"
python3 - "$T/r/mod.json" <<'P'
import json, sys
d = json.load(open(sys.argv[1])); d['replaces'] = ['old-hello <2.0.0']; json.dump(d, open(sys.argv[1], 'w'))
P
F=$(S uuid "$T/forger.key")
has "a step for the mod it replaces" "key-handover old-hello: $F to $N (1 step)" "$(S handover "$T/r" "$T/forger.key" "$T/new.key.pub" old-hello)"
has "... and one for itself from the same key" "key-handover hello: $F to $N (2 steps)" "$(S handover "$T/r" "$T/forger.key" "$T/new.key.pub")"
S sign "$T/r" "$T/new.key" > /dev/null
hc "$T/r" "$F" old-hello; check "handover-check for the replaced id" 0 $rc; has "... says so" "key $F to $N (for old-hello)" "$out"
hc "$T/r" "$F"; check "... the mod's own step still checks" 0 $rc
hc "$T/r" "$U" old-hello; check "... from a key with no step for it: refused" 1 $rc
exit $fail
