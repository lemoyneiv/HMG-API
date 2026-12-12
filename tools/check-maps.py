#!/usr/bin/env python3
"""Check the hook point catalogue and every car's map.

usage: check-maps.py [--rebuild [--only CAR[,CAR]] [-j N]]

- point ids are unique; a member point's "of" is a class point
- "allow" (method and constructor points only) is observe or change; "safety" is a list
  of known tags (SAFETY); "needs" (an app's or a point's) is a list of system feature names
- every map (maps/<make>/<model>/<region>/<firmware>/) has every catalogue point,
  with an entry of the right kind, or lists it in car.json "missing" (with why), and
  a valid car.json
- every app's file list in car.json "app_files" is the catalogue's "files" for that app
  (core/hookpoints/<app>.json): the car's loader for the map check is built from it, so a
  file left out there makes the check fail on the car and the map stay off
- a class point mapped while every one of its (two or more) members is missing: the
  wrong class, almost always (a name borrowed from another map that a different class
  on this build has)
- --rebuild: maps with a stock tree on this machine ($HMGAPI_CARS, docs/car-trees.md)
  are made again with map-car.py and must come out identical; trees whose files aren't
  exactly the map's (tools/cars.py list) are skipped
- a field only a smali pattern finds carries the code that uses it ("access": sig@n, the n-th
  field instruction of a method of its class, by that method's code signature), if any does.
- a method only a smali pattern finds carries its code signature ("sig", tools/dexsig.py).
  One without it was mapped before code signatures (often borrowed by name from another
  map on the car): listed as unconfirmed, not a failure; a Car Report or the stock files
  confirm it
Exit 1 on any problem: a new hook point has to be mapped for every car.
"""
import glob, json, os, re, subprocess, sys, tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(HERE)
sys.path.insert(0, HERE)
import cartrees
import maplib
# the catalogue's safety tags (core/hookpoints/README.md): what a point touches that the car relies on
SAFETY = {'camera', 'call_audio', 'driving', 'power', 'telematics'}
# a "needs" entry: a system feature name, as in /system/etc/permissions (com.hkmc.hardware.ev)
FEATURE = re.compile(r'(com\.hkmc|com\.mobis|android\.hardware|android\.software|hmgapi)(\.[A-Za-z0-9_]+)+$')
problems = []
unconfirmed = {}


def check_needs(where, n):
    if not isinstance(n, list) or not n or len(set(n)) != len(n) or any(not isinstance(f, str) or not FEATURE.match(f) for f in n):
        problems.append('%s: "needs" %r (a list of system feature names, each once, e.g. com.hkmc.hardware.ev)' % (where, n))
points = {}
appfiles = {}  # app -> the files its catalogue says the app is made of
for f in sorted(glob.glob(os.path.join(REPO, 'core', 'hookpoints', '*.json'))):
    cat = json.load(open(f))
    appfiles[os.path.basename(f)[:-len('.json')]] = cat.get('files')
    if 'needs' in cat:
        check_needs(os.path.basename(f), cat['needs'])
    for p in cat['points']:
        if p['id'] in points:
            problems.append('point %s is in the catalogue twice' % p['id'])
        points[p['id']] = p
for p in points.values():
    if p['kind'] != 'class':
        o = points.get(p.get('of'))
        if o is None or o['kind'] != 'class':
            problems.append('%s: "of" %s isn\'t a class point' % (p['id'], p.get('of')))
for p in points.values():
    if 'allow' in p:
        if p['kind'] not in ('method', 'ctor'):
            problems.append('%s: "allow" is for method and constructor points (a %s can\'t be hooked)' % (p['id'], p['kind']))
        elif p['allow'] not in ('observe', 'change'):
            problems.append('%s: "allow" %r (observe or change; leave it out to allow all three)' % (p['id'], p['allow']))
    if 'needs' in p:
        check_needs(p['id'], p['needs'])
    if 'safety' in p:
        s = p['safety']
        if not isinstance(s, list) or not s or any(t not in SAFETY for t in s) or len(set(s)) != len(s):
            problems.append('%s: "safety" %r (a list of %s, each once)' % (p['id'], s, ', '.join(sorted(SAFETY))))
members = {}   # class point -> its member points
for p in points.values():
    if p['kind'] != 'class' and p.get('of') in points:
        members.setdefault(p['of'], []).append(p['id'])
KEY = {'class': 'class', 'method': 'method', 'ctor': 'ctor', 'field': 'field'}
maps = [os.path.join(f, 'car.json') for f in maplib.folders()]
for cj in maps:
    d = os.path.dirname(cj)
    rel = os.path.relpath(d, os.path.join(REPO, 'maps'))
    car = json.load(open(cj))
    for k in ('make', 'model', 'region', 'firmware', 'products', 'status', 'files', 'apps', 'app_files'):
        if k not in car:
            problems.append('%s: car.json has no %s' % (rel, k))
    if car.get('status') not in ('mapped', 'probed', 'verified'):
        problems.append('%s: status %r (mapped, probed or verified)' % (rel, car.get('status')))
    if car.get('status') == 'verified' and not car.get('verified'):
        problems.append('%s: verified, but no verified record (who, when, report)' % rel)
    for app, want in sorted(appfiles.items()):
        got = car.get('app_files', {}).get(app, {}).get('files')
        if want is not None and got != want:
            problems.append('%s: app_files %s files %s, not the catalogue\'s %s (core/hookpoints/%s.json)'
                            % (rel, app, got, want, app))
    entries = maplib.entries(d)
    for pid in car.get('names', {}):
        if pid not in points:
            problems.append('%s: names has %s, which isn\'t in the catalogue' % (rel, pid))
    missing = car.get('missing', {})
    # a class mapped with none of its members almost always means the wrong class (a name
    # borrowed "by reference" that another class on this build has): map it from stock
    # files or a newer Car Report, or list the class as missing too
    for cid, kids in members.items():
        if cid in entries and len(kids) > 1 and all(k in missing for k in kids):
            problems.append('%s: %s is mapped (%s) but none of its %d members are: likely the wrong class'
                            % (rel, cid, entries[cid].get('class'), len(kids)))
    for pid, p in points.items():
        e = entries.get(pid)
        if e is None and pid not in missing:
            problems.append('%s: no %s (map it, or run map-car.py again to list it as missing)' % (rel, pid))
        elif e is not None and pid in missing:
            problems.append('%s: %s is both mapped and missing' % (rel, pid))
        elif e is None:
            continue
        elif KEY[p['kind']] not in e:
            problems.append('%s: %s should be a %s' % (rel, pid, p['kind']))
        elif p['kind'] == 'method' and ('pattern' in p['find'] or 'code' in p['find']):
            if 'sig' not in e:
                unconfirmed.setdefault(rel, []).append(pid)
            elif not re.fullmatch(r'[0-9a-f]{16}', str(e['sig'])):
                problems.append('%s: %s has a malformed sig %r' % (rel, pid, e['sig']))
        elif p['kind'] == 'field' and ('pattern' in p['find'] or 'code' in p['find']):
            acc = e.get('access')
            if acc is not None and not (isinstance(acc, list) and all(re.fullmatch(r'[0-9a-f]{16}@[0-9]+', str(x)) for x in acc)):
                problems.append('%s: %s has a malformed access %r' % (rel, pid, acc))
    for pid in list(entries) + list(missing):
        if pid not in points:
            problems.append('%s: %s isn\'t in the catalogue' % (rel, pid))
if '--rebuild' in sys.argv:
    import concurrent.futures
    only = sys.argv[sys.argv.index('--only') + 1] if '--only' in sys.argv[:-1] else None
    jobs = int(sys.argv[sys.argv.index('-j') + 1]) if '-j' in sys.argv[:-1] else max(1, min(6, (os.cpu_count() or 2) // 2))
    todo = []
    for t in cartrees.pick(only):
        if t.map is None:
            continue
        m = cartrees.match(t)[0]
        if m != 'exact':
            print('skip  %s: %s tree (tools/cars.py list)' % (t.id, m))
            continue
        todo.append((t.id, t.path, t.map))

    def rebuild(job):
        """map one tree into a temp dir: (its problems, its 'ok' line)"""
        folder, tree, car = job
        out = []
        with tempfile.TemporaryDirectory() as t:
            mk, mo, rg, fw = folder.split('/')
            r = subprocess.run([sys.executable, os.path.join(HERE, 'map-car.py'), tree, '--make', mk, '--model', mo,
                                '--region', rg, '--firmware', fw, '--products', ','.join(car['products']),
                                '--name', car['name'], '--maps', t, '--work', os.path.join(t, 'work')],
                               capture_output=True, text=True)
            if r.returncode:
                return ['%s: map-car.py failed: %s' % (folder, r.stderr.strip()[-200:])], None
            ca, aa = maplib.load(os.path.join(t, folder), t)
            cb, ab = maplib.load(os.path.join(REPO, 'maps', folder))
            ca = {k: v for k, v in ca.items() if k not in ('status', 'verified')}
            cb = {k: v for k, v in cb.items() if k not in ('status', 'verified')}
            # a partial tree lacks some of the car's apps: where it says "no stock <file> in the tree"
            # and the map says "newer than this map" (the car has the app; units map it themselves),
            # the map knows more than the tree, and that's no difference
            ma, mb = ca.get('missing') or {}, cb.get('missing') or {}
            for p, why in list(ma.items()):
                if why.startswith('no stock ') and why.endswith(' in the tree') and str(mb.get(p, '')).startswith('newer than'):
                    ma[p] = mb[p]
            if ca != cb:
                out.append('%s: car.json rebuilt differently from the stock tree' % folder)
            for app in sorted(set(aa) | set(ab)):
                if aa.get(app) != ab.get(app):
                    out.append('%s: %s rebuilt differently from the stock tree' % (folder, app))
            # a build in the name set form: its recorded name sets are this tree's
            recorded = json.load(open(os.path.join(REPO, 'maps', folder, 'car.json'))).get('namesets')
            if recorded:
                import nameset
                now = nameset.namesets(tree, cb.get('app_files'))
                for app in sorted(set(recorded) | set(now)):
                    if recorded.get(app) != now.get(app):
                        out.append('%s: car.json says %s has name set %s, the stock tree gives %s'
                                   % (folder, app, recorded.get(app), now.get(app)))
        return out, 'ok    rebuilt %s from %s' % (folder, tree)

    # several trees at once (-j; each map-car.py holds a tree's framework, ~1-2 GB); the
    # decompile cache (map-car.py, HMGAPI_CACHE) makes repeat runs mostly matching
    with concurrent.futures.ThreadPoolExecutor(jobs) as ex:
        for out, ok in ex.map(rebuild, todo):
            problems.extend(out)
            if ok:
                print(ok, flush=True)
for rel, ids in sorted(unconfirmed.items()):
    print('note  %s: %d smali-only method(s) mapped before code signatures, unconfirmed (a Car Report or the stock'
          ' files confirm them): %s' % (rel, len(ids), ', '.join(sorted(ids))))
for p in problems:
    print('FAIL  ' + p)
print('%d hook points, %d car map(s)%s' % (len(points), len(maps), '' if problems else ': all complete'))
sys.exit(1 if problems else 0)
