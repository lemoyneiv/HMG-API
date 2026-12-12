#!/bin/sh
# Test of tools/catalog.py (the community mod catalogue) in a throwaway git repo:
# add, check (fields, author keys, --base rules), fetch and the wiki page. No network:
# CI's catalogue job runs `check --download` on the real links.
set -e
cd "$(dirname "$0")/.."
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
fail=0
check() { if [ "$2" = "$3" ]; then echo "ok    $1"; else echo "FAIL  $1: wanted [$2], got [$3]"; fail=1; fi; }
has() { case "$3" in *"$2"*) echo "ok    $1" ;; *) echo "FAIL  $1: wanted [$2] in [$3]"; fail=1 ;; esac; }
R=$T/repo
mkdir -p $R/tools $R/maps $R/core/runtime/java/hmgapi
cp tools/catalog.py $R/tools/
cp -r core/runtime/java/hmgapi/engine $R/core/runtime/java/hmgapi/
printf '{"about": "test", "authors": {}}\n' > $R/maps/authors.json
C() { set +e; out=$(HMGAPI_ENGINE_CLASSES=$CP python3 $R/tools/catalog.py "$@" 2>&1); rc=$?; set -e; }   # $CP: the engine, compiled below
G() { git -C $R "$@"; }
G init -q && G -c user.name=t -c user.email=t@t commit -qm base --allow-empty && G add -A && G -c user.name=t -c user.email=t@t commit -qm tools

CP=$T/engine; mkdir -p $CP
sh tools/engine-classes.sh $CP 2>/dev/null
S() { java -cp $CP hmgapi.engine.Signing "$@"; }
S keygen $T/a.key >/dev/null; UA=$(S uuid $T/a.key)
S keygen $T/b.key >/dev/null; UB=$(S uuid $T/b.key)
# pkg <dir name> <version> <key> <zip>: mods/examples/hello as <version>, signed
pkg() {
    rm -rf $T/$1; cp -r mods/examples/hello $T/$1
    python3 - $T/$1/mod.json $2 <<'P'
import json, os, sys
m = json.load(open(sys.argv[1])); m['version'] = sys.argv[2]; m['authors'] = ['Test Author']; m['repo'] = 'https://github.com/example/hello'
if os.environ.get('DESC'): m['description'] = os.environ['DESC']
json.dump(m, open(sys.argv[1], 'w'))
P
    S sign $T/$1 $3 >/dev/null
    (cd $T/$1 && rm -f $4 && zip -qr $4 .)
}
DL=https://github.com/example/hello/releases/hello.zip
J() { python3 -c "import json,sys; f=sys.argv[1]; d=json.load(open(f)); exec(sys.argv[2]); json.dump(d,open(f,'w'))" "$@"; }

pkg h1 1.0.0 $T/a.key $T/h1.zip
C add $T/h1.zip --download $DL; check "add" 0 $rc; has "says what" "hello 1.0.0, author key $UA (added to maps/authors.json as Test Author)" "$out"
check "entry's sha256" "$(sha256sum $T/h1.zip | cut -d' ' -f1)" "$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["sha256"])' $R/catalog/hello.json)"
check "repo from mod.json" "https://github.com/example/hello" "$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["repo"])' $R/catalog/hello.json)"
has "author listed" "\"$UA\"" "$(cat $R/maps/authors.json)"
C check --base HEAD; check "check a new entry" 0 $rc
G add -A && G -c user.name=t -c user.email=t@t commit -qm hello

# fetch (what the release bundles): downloads served from $T/dl by file name, no network
F() { set +e; out=$(python3 - "$T/dl" $R/tools/catalog.py "$@" 2>&1 <<'P'
import io, os, runpy, sys, urllib.request
dl = sys.argv[1]
urllib.request.urlopen = lambda req, timeout=None: open(os.path.join(dl, req.full_url.rsplit('/', 1)[1]), 'rb')
sys.argv = sys.argv[2:]
runpy.run_path(sys.argv[0], run_name='__main__')
P
); rc=$?; set -e; }
mkdir -p $T/dl && cp $T/h1.zip $T/dl/hello.zip
F fetch $T/pk hello; check "fetch" 0 $rc; has "says it checked" "hello 1.0.0: downloaded, SHA-256 and signature match" "$out"
check "... the same bytes, named <id>-<version>.zip" "$(sha256sum < $T/h1.zip)" "$(sha256sum < $T/pk/hello-1.0.0.zip)"
F fetch $T/pk2 nothere; check "fetch: an id not in the catalogue refused" 1 $rc; has "says why" "nothere: not in the catalogue" "$out"
pkg h3 1.0.0 $T/a.key $T/dl/hello.zip
F fetch $T/pk3 hello; check "fetch: other bytes than the entry's refused" 1 $rc; has "says why" "the download's SHA-256 is" "$out"
check "... nothing kept" "" "$(ls $T/pk3 2>/dev/null)"
pkg h4 1.0.0 $T/b.key $T/h4.zip; cp $T/h4.zip $T/dl/hello.zip
J $R/catalog/hello.json "d['sha256']='$(sha256sum $T/h4.zip | cut -d' ' -f1)'"
F fetch $T/pk4 hello; check "fetch: signed by another key than the entry's refused" 1 $rc
G checkout -q -- .
cp $T/h1.zip $T/dl/hello.zip

# fetch --list (tools/release-mods.txt): ids, and a HMG-API pre-release's pins of mod pre-releases
PB=https://github.com/example/hello/releases/download/v1.1.0-beta.1
pkg hp 1.1.0-beta.1 $T/a.key $T/dl/hello-1.1.0-beta.1.zip
SP=$(sha256sum $T/dl/hello-1.1.0-beta.1.zip | cut -d' ' -f1)
L() { printf '# test\n%s\n' "$@" > $T/list.txt; }
core() { python3 -c "import re,sys; f=sys.argv[1]; s=open(f).read(); open(f,'w').write(re.sub(r'HMGAPI_VERSION = \"[^\"]*\"', 'HMGAPI_VERSION = \"%s\"' % sys.argv[2], s))" $R/core/runtime/java/hmgapi/engine/Engine.java "$1"; }   # not sed -i (BSD's differs)
L hello; F fetch $T/pl1 --list $T/list.txt; check "fetch --list: ids" 0 $rc
check "... the entry's download" "$(sha256sum < $T/h1.zip)" "$(sha256sum < $T/pl1/hello-1.0.0.zip)"
F fetch $T/pl1 hello --list $T/list.txt; check "fetch: ids and --list together refused" 1 $rc
core 1.0.2
L "hello 1.1.0-beta.1 $PB/hello-1.1.0-beta.1.zip $SP"
F fetch $T/pl2 --list $T/list.txt; check "pin: refused for a final HMG-API" 1 $rc; has "says why" "HMG-API 1.0.2 is a final release" "$out"
core 1.1.0-beta.1
F fetch $T/pl3 --list $T/list.txt; check "pin: a HMG-API pre-release bundles the mod pre-release" 0 $rc
has "says it's pinned outside the catalogue" "hello 1.1.0-beta.1: pinned by tools/release-mods.txt, not the catalogue (1.0.0)" "$out"
check "... the pinned bytes, named <id>-<version>.zip" "$(sha256sum < $T/dl/hello-1.1.0-beta.1.zip)" "$(sha256sum < $T/pl3/hello-1.1.0-beta.1.zip)"
check "... the catalogue unchanged" "" "$(G status --porcelain catalog)"
L "hello 1.1.0 $PB/hello-1.1.0-beta.1.zip $SP"
F fetch $T/pl4 --list $T/list.txt; check "pin: a final version refused" 1 $rc; has "says why" "a pin outside the catalogue is for a pre-release" "$out"
L "hello 1.0.0-beta.1 $PB/hello-1.1.0-beta.1.zip $SP"
F fetch $T/pl4 --list $T/list.txt; check "pin: not newer than the entry refused" 1 $rc; has "says why" "not newer than the catalogue's 1.0.0" "$out"
L "hello 1.1.0-beta.1 https://github.com/example/hello-fork/releases/download/v1/hello-1.1.0-beta.1.zip $SP"
F fetch $T/pl4 --list $T/list.txt; check "pin: a download outside the entry's repo releases refused" 1 $rc; has "says why" "a release of the mod's own repo" "$out"
L "hello 1.1.0-beta.1 $PB/hello-1.1.0-beta.1.zip $(sha256sum < $T/h1.zip | cut -d' ' -f1)"
F fetch $T/pl4 --list $T/list.txt; check "pin: other bytes than the pin's refused" 1 $rc; has "says why" "tools/release-mods.txt: hello: the download's SHA-256 is" "$out"
L "hello 1.1.0-beta.2 $PB/hello-1.1.0-beta.1.zip $SP"
F fetch $T/pl4 --list $T/list.txt; check "pin: a zip of another version refused" 1 $rc; has "says why" "the download is hello 1.1.0-beta.1" "$out"
pkg hq 1.1.0-beta.1 $T/b.key $T/dl/hello-1.1.0-beta.1.zip
L "hello 1.1.0-beta.1 $PB/hello-1.1.0-beta.1.zip $(sha256sum < $T/dl/hello-1.1.0-beta.1.zip | cut -d' ' -f1)"
F fetch $T/pl4 --list $T/list.txt; check "pin: signed by another key than the entry's refused" 1 $rc
L "nothere 1.1.0-beta.1 $PB/hello-1.1.0-beta.1.zip $SP"
F fetch $T/pl4 --list $T/list.txt; check "pin: an id not in the catalogue refused" 1 $rc; has "says why" "nothere: not in the catalogue" "$out"
L "hello 1.1.0-beta.1 $PB/hello-1.1.0-beta.1.zip"
F fetch $T/pl4 --list $T/list.txt; check "pin: a line of another shape refused" 1 $rc; has "says why" 'wanted "<id>" or "<id> <version> <url> <sha256>"' "$out"
check "... nothing kept" "" "$(ls $T/pl4 2>/dev/null)"
G checkout -q -- .

pkg h2 1.1.0 $T/a.key $T/h2.zip
C add $T/h2.zip --download $DL --repo https://github.com/example/hello/sub; check "update" 0 $rc
check "author's repo not repeated under its root" 1 "$(grep -c github.com/example $R/maps/authors.json)"
C check --base HEAD; check "check an update" 0 $rc
G checkout -q -- .

pkg hb 1.2.0 $T/b.key $T/hb.zip
C add $T/hb.zip --download $DL; check "another key refused" 1 $rc; has "says why" "Only the same key updates a mod" "$out"
pkg h0 0.9.0 $T/a.key $T/h0.zip
C add $T/h0.zip --download $DL; check "older version refused" 1 $rc
pkg hp 1.2.0-rc.1 $T/a.key $T/hp.zip
C add $T/hp.zip --download $DL; check "a pre-release refused (finals only)" 1 $rc; has "says why" "the catalogue lists final releases only" "$out"
C add $T/h1.zip --download http://example.org/x.zip; check "plain http refused" 1 $rc
echo x > $T/h1/extra.txt; (cd $T/h1 && zip -qr $T/bad.zip .)
C add $T/bad.zip --download $DL; check "unsigned package refused" 1 $rc; has "says why" "file not in the manifest: extra.txt" "$out"
python3 -c "import zipfile; z = zipfile.ZipFile('$T/evil.zip', 'w'); z.writestr('../x', 'x'); z.close()"
C add $T/evil.zip --download $DL; check "path out of the folder refused" 1 $rc; has "says why" "refused entry '../x'" "$out"

# hand edits a pull request could make
J $R/catalog/hello.json "d['uuid']='$UB'"
C check; check "key not listed refused" 1 $rc; has "says why" "author key $UB isn't in maps/authors.json" "$out"
J $R/maps/authors.json "d['authors']['$UB']={'name':'B'}"
C check; check "listed: fields fine" 0 $rc
C check --base HEAD; check "key change refused (base)" 1 $rc; has "says why" "the author key changed" "$out"
G checkout -q -- .
J $R/catalog/hello.json "d['version']='0.1.0'"
C check --base HEAD; check "version back refused (base)" 1 $rc
G checkout -q -- .
J $R/catalog/hello.json "d['version']='1.1.0-beta.1'"
C check; check "a pre-release entry refused" 1 $rc; has "says why" "is a pre-release: the catalogue lists final releases only" "$out"
G checkout -q -- .
J $R/maps/authors.json "d['authors']['$UA']['name']='Someone else'"
C check --base HEAD; check "someone else's author entry refused (base)" 1 $rc; has "says why" "$UA changed, but no catalogue entry" "$out"
G checkout -q -- .
J $R/catalog/hello.json "d['extra']=1; d['repo']='javascript:alert(1)'; d['description']='a\nb'"
C check; check "bad fields refused" 1 $rc; has "unknown field" 'unknown field "extra"' "$out"; has "repo https" '"repo" isn'"'"'t an https:// link' "$out"; has "one line" '"description" is one line' "$out"
G checkout -q -- .
cp $R/catalog/hello.json $R/catalog/other.json
C check; check "file name is the id" 1 $rc
rm $R/catalog/other.json

# what the head unit couldn't use: a download off GitHub (Http only goes there), a range it can't read
C add $T/h1.zip --download https://example.org/hello/releases/hello.zip; check "add: a download off GitHub refused" 1 $rc
has "says why" "the head unit only downloads from GitHub" "$out"
J $R/catalog/hello.json "d['download']='https://example.org/hello.zip'"
C check; check "check: a download off GitHub refused" 1 $rc; has "says why" '"download" is on example.org' "$out"
G checkout -q -- .
J $R/catalog/hello.json "d['requires']=['lib ^x.y', {'id': 'other', 'version': '>=1 <two'}, 'Bad Id']"
C check; check "check: unreadable requires refused" 1 $rc
has "... a bad range" '"requires": "^x.y" isn'"'"'t a version range (^x.y)' "$out"
has "... in the object form too" '">=1 <two" isn'"'"'t a version range (<two)' "$out"
has "... a bad id" "'Bad' isn't a mod id" "$out"
J $R/catalog/hello.json "d['requires']=['lib ^1.2', 'other >=1.0.0 <2', {'id': 'x', 'version': '~1.1.0-rc.1'}, 'plain']; d['conflicts']=['z *']; d['hmgapi']='>=1.1.0-rc.1'"
C check; check "check: readable ranges" 0 $rc
J $R/catalog/hello.json "d['hmgapi']='newest'"
C check; check "check: an unreadable hmgapi range refused" 1 $rc; has "says why" '"hmgapi": "newest" isn'"'"'t a version range' "$out"
G checkout -q -- .
# "replaces": the mods it takes over from (ids or "id range", as requires), never itself
J $R/catalog/hello.json "d['replaces']=['old-hello <2.0.0', {'id': 'older-hello'}]"
C check; check "check: replaces read as requires" 0 $rc
J $R/catalog/hello.json "d['replaces']=['hello']"
C check; check "check: a mod replacing itself refused" 1 $rc; has "says why" '"replaces" names the mod itself' "$out"
J $R/catalog/hello.json "d['replaces']=['Old ^x']"
C check; check "check: an unreadable replaces refused" 1 $rc; has "says why" "'Old' isn't a mod id" "$out"
J $R/catalog/hello.json "d['replaces']='old-hello'"
C check; check "check: replaces not a list refused" 1 $rc
G checkout -q -- .

# "wifi": {"hotspot": true} copied, so the head unit judges "system" as the install will
python3 - $T/h1/mod.json <<'P'
import json, sys
m = json.load(open(sys.argv[1])); m['wifi'] = {'hotspot': True}; json.dump(m, open(sys.argv[1], 'w'))
P
rm -f $T/h1/extra.txt; S sign $T/h1 $T/a.key >/dev/null; (cd $T/h1 && rm -f $T/hw.zip && zip -qr $T/hw.zip .)
C add $T/hw.zip --download $DL; check "add: a hotspot mod" 0 $rc
check "... its wifi.hotspot in the entry" "{'hotspot': True}" "$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1])).get("wifi"))' $R/catalog/hello.json)"
J $R/catalog/hello.json "d['wifi']={'hotspot': 'yes'}"
C check; check "check: another wifi shape refused" 1 $rc
G checkout -q -- .

# index.json, once the repo keeps one: add writes it again, check refuses a stale one
C index; check "index" 0 $rc
G add -A && G -c user.name=t -c user.email=t@t commit -qm index
C check; check "check: the index is the entries" 0 $rc
J $R/catalog/hello.json "d['description']='changed'"
C check; check "check: an index that isn't the entries refused" 1 $rc; has "says why" "catalog/index.json isn't the entries" "$out"
G checkout -q -- .
C add $T/h2.zip --download $DL; check "add with an index" 0 $rc; has "... written again" "catalog/index.json: written again" "$out"
check "... it has the new version" 1.1.0 "$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["mods"][0]["version"])' $R/catalog/index.json)"
C check; check "... and check passes" 0 $rc
G checkout -q -- .
G rm -q catalog/index.json && G -c user.name=t -c user.email=t@t commit -qm "no index"

# bump (the auto-merge workflow): head against base, downloads served from $T/dl
BD=https://github.com/example/hello/releases/download/v1.1.0/hello.zip
B() { G -c user.name=t -c user.email=t@t commit -qam "$1"; F bump --base main --head HEAD; }
G branch -q -M main
bump_entry() {   # <zip> [python edit]: the entry pointing at that zip as $BD
    cp $1 $T/dl/hello.zip
    J $R/catalog/hello.json "d['version']='1.1.0'; d['download']='$BD'; d['sha256']='$(sha256sum $1 | cut -d' ' -f1)'; $2"
}
G checkout -qb pr1; bump_entry $T/h2.zip
B bump; check "bump: a version bump" 0 $rc; has "says what" "hello 1.0.0 to 1.1.0: a version bump by the same author key ($UA)" "$out"
G checkout -q main; G checkout -qb pr2; bump_entry $T/h2.zip "d['description']=d['description']"
J $R/catalog/hello.json "d['name']='Hi'"
B name; check "bump: another field changed refused" 1 $rc; has "says why" "changes name" "$out"
G checkout -q main; G checkout -qb pr3; bump_entry $T/h2.zip "d['description']='Something else'"
B desc; check "bump: a description not the package's refused" 1 $rc; has "says why" "the description isn't the zip's" "$out"
G checkout -q main; G checkout -qb pr4; DESC='Says hi, louder' pkg hd 1.1.0 $T/a.key $T/hd.zip; bump_entry $T/hd.zip "d['description']='Says hi, louder'"
B desc-ok; check "bump: the package's description" 0 $rc
G checkout -q main; G checkout -qb pr5; bump_entry $T/h2.zip "d['download']='https://github.com/example/fork/releases/download/v1.1.0/hello.zip'"
B fork; check "bump: a download outside the repo's releases refused" 1 $rc; has "says why" "a release of the mod's own repo" "$out"
G checkout -q main; G checkout -qb pr6; pkg hb2 1.1.0 $T/b.key $T/hb2.zip; bump_entry $T/hb2.zip
B otherkey; check "bump: signed by another key refused" 1 $rc
G checkout -q main; G checkout -qb pr7; bump_entry $T/h2.zip; echo x > $R/extra.txt; G add extra.txt
B twofiles; check "bump: other files changed refused" 1 $rc; has "says why" "changes 2 files" "$out"
G checkout -q main; G checkout -qb pr8; bump_entry $T/h2.zip "d['uuid']='$UB'"
B key; check "bump: an author key change refused" 1 $rc; has "says why" "changes uuid" "$out"
G checkout -q main; G checkout -qb pr9; cp $R/catalog/hello.json $R/catalog/hi.json; J $R/catalog/hi.json "d['id']='hi'"; G add catalog/hi.json
B new; check "bump: a new entry refused" 1 $rc; has "says why" "a new or removed entry" "$out"
G checkout -q main; G checkout -qb pr10; J $R/catalog/hello.json "d['description']='x'"
B onlydesc; check "bump: no new release refused" 1 $rc; has "says why" "not a new release" "$out"
G checkout -q main; cp $T/h1.zip $T/dl/hello.zip

J $R/catalog/hello.json "d['description']='Says <b>hi</b> [x](https://evil)'"
C wiki $T/page.md; check "wiki" 0 $rc
P=$(cat $T/page.md)
has "page names the mod" "## Hello" "$P"
has "page escapes text" 'Says \<b\>hi\</b\> \[x\]\(https://evil\)' "$P"
has "page links the download" "(<$DL>)" "$P"
has "page shows the key" "\`$UA\`" "$P"

# catalog/withdrawn.json: not an entry; its form checked
echo '{"withdrawn": [{"id": "hello", "versions": ">=1.0.0", "why": "breaks things"}]}' > $R/catalog/withdrawn.json
C check
check "withdrawn.json: not taken for an entry, and fine" 0 $rc
echo '{"withdrawn": [{"id": "hello"}, {"id": "Bad"}, {"id": "x", "why": "y", "versions": ">>1"}]}' > $R/catalog/withdrawn.json
C check
has "withdrawn.json: a why is needed" 'hello: say "why"' "$out"
has "... an id" 'entry 2 has no mod "id"' "$out"
has "... a readable range" 'x: "versions"' "$out"
rm $R/catalog/withdrawn.json

# updates (the Catalogue updates workflow): GitHub's releases API from $T/api, downloads from $T/dl
G checkout -q -- .
U() { set +e; out=$(python3 - "$T" $R/tools/catalog.py "$@" 2>&1 <<'P'
import os, runpy, sys, urllib.request
t = sys.argv[1]
def get(req, timeout=None):
    u = req.full_url
    if u.startswith('https://api.github.com/repos/'):
        p = u.split('?')[0].split('/')
        return open(os.path.join(t, 'api', p[4] + '_' + p[5] + '.json'), 'rb')
    return open(os.path.join(t, 'dl', u.rsplit('/', 1)[1]), 'rb')
urllib.request.urlopen = get
sys.argv = sys.argv[2:]
runpy.run_path(sys.argv[0], run_name='__main__')
P
); rc=$?; set -e; }
UD=https://github.com/example/hello/releases/download/v1.1.0/hello-1.1.0.zip
rels() {   # <asset name for v1.1.0>: the repo's releases, newest first (a pre-release, 1.1.0, 1.0.0)
    mkdir -p $T/api; cat > $T/api/example_hello.json <<J
[{"tag_name": "v1.2.0-rc.1", "prerelease": true, "assets": [{"name": "hello-1.2.0-rc.1.zip", "browser_download_url": "https://github.com/example/hello/releases/download/v1.2.0-rc.1/hello-1.2.0-rc.1.zip"}]},
 {"tag_name": "v1.1.0", "prerelease": false, "assets": [{"name": "$1", "browser_download_url": "https://github.com/example/hello/releases/download/v1.1.0/$1"}]},
 {"tag_name": "v1.0.0", "prerelease": false, "assets": []}]
J
}
rels hello-1.1.0.zip
U updates; check "updates" 0 $rc; check "... the newer final release, not the pre-release" "hello 1.0.0 1.1.0 $UD" "$out"
echo '{"withdrawn": [{"id": "hello", "versions": ">=1.1.0 <1.2.0", "why": "breaks things"}]}' > $R/catalog/withdrawn.json
U updates; check "updates: a withdrawn version skipped" "" "$out"
rm $R/catalog/withdrawn.json
rels other.zip
U updates; check "updates: no zip of the mod in the release" 0 $rc; has "... says so" "hello 1.1.0: the release has no zip named hello-1.1.0.zip or hello-v1.1.0.zip" "$out"
rels hello-1.1.0.zip
G checkout -qb up1; cp $T/h2.zip $T/dl/hello-1.1.0.zip
U updates --apply hello; check "updates --apply" 0 $rc
check "... the entry is the release" "1.1.0 $UD $(sha256sum $T/h2.zip | cut -d' ' -f1)" "$(python3 -c 'import json,sys; e=json.load(open(sys.argv[1])); print(e["version"], e["download"], e["sha256"])' $R/catalog/hello.json)"
B update; check "... and is a version bump (the auto-merge takes it)" 0 $rc
G checkout -q main; cp $T/hb2.zip $T/dl/hello-1.1.0.zip
U updates --apply hello; check "updates --apply: a zip by another key refused" 1 $rc; has "... says why" "signed with $UB" "$out"
G checkout -q -- .
echo '[{"tag_name": "v1.0.0", "assets": []}]' > $T/api/example_hello.json
U updates --apply hello; check "updates --apply: nothing newer" 1 $rc; has "... says so" "hello: no newer release to write" "$out"
python3 - $R/tools/catalog.py <<'P' && echo "ok    updates: version ranges as the engine reads them" || { echo "FAIL  updates: version ranges"; fail=1; }
import runpy, sys
s = runpy.run_path(sys.argv[1])['satisfies']
for v, r, want in [('1.1.0', '^1.0.0', True), ('2.0.0', '^1.0.0', False), ('0.3.1', '^0.3', True), ('0.4.0', '^0.3', False),
                   ('1.2.5', '~1.2.0', True), ('1.3.0', '~1.2.0', False), ('1.1.0', '>=1.0.0 <1.1.0', False),
                   ('1.0.5', '>=1.0.0 <1.1.0', True), ('1.1.0', '1.1.0', True), ('1.1.1', '=1.1.0', False), ('1.1.0', '*', True),
                   ('1.1.0', 'v1.1', True), ('1.0.9', '>1.0', True), ('1.0.0', '<=1', True)]:
    assert s(v, r) == want, (v, r, want)
P

# a new author key the old one hands over to (key-handover.json, Signing handover)
G checkout -q main 2>/dev/null; G checkout -q -- .
S keygen $T/n.key > /dev/null; UN=$(S uuid $T/n.key)
HD=https://github.com/example/hello/releases/download/v1.2.0/hello-1.2.0.zip
pkgn() {   # pkgn <version> <handover: yes|no> <zip>: hello signed with the new key
    rm -rf $T/hn; cp -r mods/examples/hello $T/hn; rm -rf $T/hn/META-HMGAPI
    python3 - $T/hn/mod.json $1 <<'P'
import json, sys
m = json.load(open(sys.argv[1])); m['version'] = sys.argv[2]; m['authors'] = ['Test Author']; m['repo'] = 'https://github.com/example/hello'
json.dump(m, open(sys.argv[1], 'w'))
P
    [ $2 = yes ] && S handover $T/hn $T/a.key $T/n.key.pub > /dev/null
    S sign $T/hn $T/n.key > /dev/null
    (cd $T/hn && rm -f $3 && zip -qr $3 .)
}
pkgn 1.2.0 no $T/hn0.zip
C add $T/hn0.zip --download $HD; check "add: a new key without a handover refused" 1 $rc; has "... says how" "unless the old key hands it over" "$out"
pkgn 1.2.0 yes $T/hn1.zip
C add $T/hn1.zip --download $HD; check "add: a new key the old one hands over to" 0 $rc; has "... says so" "hello: author key $UA hands over to $UN" "$out"
check "... the entry has the new key and where it came from" "$UN ['$UA']" "$(python3 -c 'import json,sys; e=json.load(open(sys.argv[1])); print(e["uuid"], e["key_from"])' $R/catalog/hello.json)"
has "... the new key is listed" "\"$UN\"" "$(cat $R/maps/authors.json)"
C check --base main; check "check --base: the key change with key_from" 0 $rc
cp $T/hn1.zip $T/dl/hello-1.2.0.zip
F check --download --base main; check "check --download: the zip's handover checked" 0 $rc; has "... says so" "handed over from $UA" "$out"
cp $T/hn0.zip $T/dl/hello-1.2.0.zip; J $R/catalog/hello.json "d['sha256']='$(sha256sum $T/hn0.zip | cut -d' ' -f1)'"
F check --download --base main; check "check --download: key_from but no handover in the zip refused" 1 $rc; has "... says why" "\"key_from\" names $UA" "$out"
J $R/catalog/hello.json "del d['key_from']"
C check --base main; check "check --base: a key change without key_from refused" 1 $rc; has "... says why" "unless its zip hands the old key over" "$out"
G checkout -q -- .

# a mod replacing another under a new id (review #543): the old mod's key hands its id over in key-handover.json,
# add records it in "replaces_keys", check --download checks it in the zip
G checkout -q main 2>/dev/null; G checkout -q -- .
pkgr() {   # pkgr <handover: yes|no> <zip>: hello 1.3.0 replacing old-hello (whose key is b.key), signed with a.key
    rm -rf $T/hr; cp -r mods/examples/hello $T/hr; rm -rf $T/hr/META-HMGAPI
    python3 - $T/hr/mod.json <<'P'
import json, sys
m = json.load(open(sys.argv[1])); m['version'] = '1.3.0'; m['authors'] = ['Test Author']; m['repo'] = 'https://github.com/example/hello'
m['replaces'] = ['old-hello <2.0.0']
json.dump(m, open(sys.argv[1], 'w'))
P
    [ $1 = yes ] && S handover $T/hr $T/b.key $T/a.key.pub old-hello > /dev/null
    S sign $T/hr $T/a.key > /dev/null
    (cd $T/hr && rm -f $2 && zip -qr $2 .)
}
RD=https://github.com/example/hello/releases/download/v1.3.0/hello-1.3.0.zip
rk() { python3 -c 'import json,sys; print(json.load(open(sys.argv[1])).get("replaces_keys"))' $R/catalog/hello.json; }
pkgr no $T/hr0.zip
C add $T/hr0.zip --download $RD; check "add: replaces, no handover from the old mod's key" 0 $rc
has "... says it's offered only where the old mod has this key" "no key hands old-hello over" "$out"
check "... no replaces_keys" None "$(rk)"
G checkout -q -- .
pkgr yes $T/hr1.zip
C add $T/hr1.zip --download $RD; check "add: replaces, handed over by the old mod's key" 0 $rc
check "... replaces_keys names that key for old-hello" "{'old-hello': ['$UB']}" "$(rk)"
C check; check "check: replaces_keys" 0 $rc
cp $T/hr1.zip $T/dl/hello-1.3.0.zip
F check --download --base main; check "check --download: the replaced id's handover checked" 0 $rc
cp $T/hr0.zip $T/dl/hello-1.3.0.zip; J $R/catalog/hello.json "d['sha256']='$(sha256sum $T/hr0.zip | cut -d' ' -f1)'"
F check --download --base main; check "check --download: replaces_keys but no such step in the zip refused" 1 $rc
has "... says why" "\"replaces_keys\" names $UB for old-hello" "$out"
J $R/catalog/hello.json "d['replaces_keys']={'other-mod': ['$UB']}"
C check; check "check: replaces_keys for an id it doesn't replace refused" 1 $rc; has "... says why" '"replaces_keys" is {' "$out"
G checkout -q -- .

[ $fail = 0 ] && echo "catalog: all ok" || { echo "catalog: FAILED"; exit 1; }
