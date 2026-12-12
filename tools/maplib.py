#!/usr/bin/env python3
"""Hook maps as the repo keeps them: one base map plus each build's differences.

The names a hook point resolves to hardly change between system builds (docs/research/base-map.md),
so the repo keeps them once:

  maps/base/<app>.json        the entry each point has on most builds
  maps/<make>/<model>/<region>/<firmware>/car.json
      "names":       {point: entry}  where this build's entry differs from base
      "unconfirmed": [point, ...]    smali-only methods this build has no code signature for
                                     (mapped before #233): base's entry without its "sig"
      "missing":     {point: why}    as before: not in this build's map
      everything else as before (products, files, status, apps, app_files, ...)

A build's full map, the per-app files HMG-API reads on the car, is base + names - missing,
for the apps in "apps". build.sh writes those files into the payload (expand), so the unit,
the mod SDK and #232's local maps read exactly what they read before.

usage: maplib.py expand <out dir> [<maps dir>]   full per-app files for every build
       maplib.py compact [<maps dir>]            per-app files -> base + differences (in place)
       maplib.py check [<maps dir>]              compact -> expand gives the same maps
       maplib.py namesets [CAR[,CAR]]            builds with an exact stock tree -> name set form
                                                 (maps/names/<app>/<name set>.json, car.json
                                                 "namesets", "sig", "access")
"""
import collections, copy, glob, json, os, shutil, sys, tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(HERE)
MAPS = os.path.join(REPO, 'maps')
CARS = '*/*/*/*/car.json'


ALIASES = os.path.join(REPO, 'core', 'hookpoints-aliases.json')
_aliases = None


def aliases():
    """old hook point id -> current id (docs/hook-naming.md), and old app id -> current app id"""
    global _aliases
    if _aliases is None:
        a = json.load(open(ALIASES)) if os.path.exists(ALIASES) else {}
        _aliases = (a, {o.split('.')[0]: n.split('.')[0] for o, n in a.items()})
    return _aliases


def current_ids(obj):
    """something an older HMG-API wrote (a Car Report, a car.json, a unit's local map) with
    today's ids: every old point id (as a key, a value or "@" + id) and the app ids in
    "apps" and "app_files" """
    a, apps = aliases()
    ID_KEYS = ('points', 'missing', 'names')            # dicts keyed by point id
    ID_LISTS = ('by_reference', 'unconfirmed')          # lists of point ids

    def pid(v):
        """a point id: its new one, or (a point not in the catalogue, a fork's) the new app prefix"""
        if v in a:
            return a[v]
        app, dot, rest = v.partition('.')
        return apps[app] + dot + rest if dot and app in apps else v

    def walk(v, key=None):
        if isinstance(v, str):
            if v in a:
                return a[v]
            if v.startswith('@') and v[1:] in a:
                return '@' + a[v[1:]]
            if key in ID_LISTS:
                return pid(v)
            return apps.get(v, v) if key == 'apps' else v
        if isinstance(v, list):
            return [walk(x, key) for x in v]
        if isinstance(v, dict):
            out = {}
            for k, x in v.items():
                nk = apps.get(k, k) if key == 'app_files' else pid(k) if key in ID_KEYS else a.get(k, k)
                out[nk] = walk(x, k)
            return out
        return v
    return walk(obj)


def dump(obj, path):
    with open(path, 'w') as f:
        json.dump(obj, f, indent=2)
        f.write('\n')


def folders(maps=MAPS):
    """every build's map folder, sorted"""
    return sorted(os.path.dirname(p) for p in glob.glob(os.path.join(maps, CARS)) if '/base/' not in p)


def app_of(pid):
    return pid.split('.')[0]


def base(maps=MAPS):
    out = {}
    for f in glob.glob(os.path.join(maps, 'base', '*.json')):
        out[os.path.basename(f)[:-5]] = json.load(open(f))
    return out


NEW_KEYS = ('namesets', 'sig', 'access', 'changed')   # 'changed': written before 2.0's review, dropped when read
# what an entry says about this build's code rather than its names: per build (car.json "sig",
# "access" in the name set form), never in a name set file
CODE_KEYS = ('sig', 'access')
NAMESET_INDEX = 'namesets.json'   # written by expand only (never in maps/ itself)     # name set form only; not in the expanded car.json


def names_file(maps, app, ns):
    return os.path.join(maps, 'names', app, ns + '.json')


def nameset_form(folder):
    """True when the build takes its names from maps/names (car.json "namesets")"""
    return 'namesets' in json.load(open(os.path.join(folder, 'car.json')))


def compact_form(folder):
    """True when the folder keeps only car.json (base + names), not per-app files"""
    car = json.load(open(os.path.join(folder, 'car.json')))
    return 'names' in car or 'namesets' in car or not any(os.path.isfile(os.path.join(folder, a + '.json')) for a in car.get('apps', []))


def load(folder, maps=MAPS, b=None):
    """(car.json without names/unconfirmed, {app: {point: entry}}): a build's full map, either form"""
    car = json.load(open(os.path.join(folder, 'car.json')))
    car.pop('reported_namesets', None)   # a Car Report's name sets: for `namesets` below, never the unit's
    apps = {}
    if 'namesets' in car:
        # name set form: each app's names from maps/names, this build's code signatures from car.json
        sets, sigs, accs = car.pop('namesets'), car.pop('sig', {}), car.pop('access', {})
        car.pop('changed', None)
        missing = car.get('missing', {})
        for a in car.get('apps', []):
            pts = json.load(open(names_file(maps, a, sets[a])))['points']
            entries = {}
            for pid, e in pts.items():
                if pid in missing:
                    continue
                e = copy.deepcopy(e)
                if pid in sigs:
                    e['sig'] = sigs[pid]
                if pid in accs:
                    e['access'] = accs[pid]
                entries[pid] = e
            apps[a] = dict(sorted(entries.items()))
        return car, apps
    if not compact_form(folder):
        for a in car.get('apps', []):
            p = os.path.join(folder, a + '.json')
            apps[a] = json.load(open(p)) if os.path.isfile(p) else {}
        return car, apps
    b = base(maps) if b is None else b
    names, unconfirmed = car.pop('names', {}), set(car.pop('unconfirmed', []))
    missing = car.get('missing', {})
    for a in car.get('apps', []):
        entries = {}
        for pid, e in b.get(a, {}).items():
            if pid in missing:
                continue
            e = copy.deepcopy(names.get(pid, e))
            if pid in unconfirmed:
                e.pop('sig', None)
            entries[pid] = e
        for pid, e in names.items():
            if app_of(pid) == a and pid not in entries and pid not in missing:
                entries[pid] = copy.deepcopy(e)
        apps[a] = dict(sorted(entries.items()))
    return car, apps


def entries(folder, maps=MAPS):
    """{point: entry} over all of a build's apps"""
    out = {}
    for e in load(folder, maps)[1].values():
        out.update(e)
    return out


def expand(out, maps=MAPS):
    """every build as today's per-app files under out/ (plus maps/ files that aren't builds)"""
    b = base(maps)
    for folder in folders(maps):
        car, apps = load(folder, maps, b)
        d = os.path.join(out, os.path.relpath(folder, maps))
        os.makedirs(d, exist_ok=True)
        for a, e in apps.items():
            dump(e, os.path.join(d, a + '.json'))
        dump(car, os.path.join(d, 'car.json'))
    for f in glob.glob(os.path.join(maps, '*.json')):   # authors.json, coverage.json
        shutil.copyfile(f, os.path.join(out, os.path.basename(f)))
    # the name set index the unit's mapper reads (MapProbe): app -> name set -> the builds that have
    # it, so a car whose app has a name set already mapped takes its names from one of them
    idx = {}
    for folder in folders(maps):
        for a, n in sorted((json.load(open(os.path.join(folder, 'car.json'))).get('namesets') or {}).items()):
            idx.setdefault(a, {}).setdefault(n, []).append(os.path.relpath(folder, maps))
    if idx:
        dump(idx, os.path.join(out, NAMESET_INDEX))


def strip(e):
    return {k: v for k, v in e.items() if k not in CODE_KEYS}


def choose_base(full):
    """{app: {point: entry}} from {folder: (car, apps)}: per point, the entry most builds have,
    preferring builds made from stock files (status mapped/verified with md5s from a tree) and
    entries with a code signature"""
    votes = collections.defaultdict(collections.Counter)
    best = {}
    for folder, (car, apps) in sorted(full.items()):
        for a, es in apps.items():
            for pid, e in es.items():
                k = json.dumps(strip(e), sort_keys=True)
                votes[(a, pid)][k] += 1
                if 'sig' in e or (a, pid, k) not in best:
                    best[(a, pid, k)] = e
    out = collections.defaultdict(dict)
    for (a, pid), c in votes.items():
        k = sorted(c.items(), key=lambda kv: (-kv[1], kv[0]))[0][0]
        out[a][pid] = best[(a, pid, k)]
    return {a: dict(sorted(es.items())) for a, es in out.items()}


def differences(apps, b):
    """(names, unconfirmed) of a build's full map against base"""
    names, unconfirmed = {}, []
    for a, es in apps.items():
        for pid, e in es.items():
            be = b.get(a, {}).get(pid)
            if be is None or strip(be) != strip(e):
                names[pid] = e
            elif 'sig' in be and 'sig' not in e:
                unconfirmed.append(pid)
            elif 'sig' in e and e.get('sig') != be.get('sig'):
                names[pid] = e
            elif e.get('access') != be.get('access'):
                names[pid] = e
    return dict(sorted(names.items())), sorted(unconfirmed)


def write_compact(folder, car, apps, b):
    """a build's map in the compact form: car.json with names/unconfirmed, no per-app files"""
    names, unconfirmed = differences(apps, b)
    car = {k: v for k, v in car.items() if k not in ('names', 'unconfirmed')}
    if names:
        car['names'] = names
    if unconfirmed:
        car['unconfirmed'] = unconfirmed
    for a in apps:
        p = os.path.join(folder, a + '.json')
        if os.path.isfile(p):
            os.remove(p)
    dump(car, os.path.join(folder, 'car.json'))


def compact(maps=MAPS):
    full = {f: load(f, maps) for f in folders(maps)}
    b = choose_base(full)
    os.makedirs(os.path.join(maps, 'base'), exist_ok=True)
    for a, es in b.items():
        dump(es, os.path.join(maps, 'base', a + '.json'))
    for folder, (car, apps) in full.items():
        if not nameset_form(folder):     # name set builds keep their form (to_namesets)
            write_compact(folder, car, apps, b)
    return full


def to_namesets(sets_of, maps=MAPS):
    """Move builds to the name set form. sets_of: {folder: {app: name set}} (tools/nameset.py
    on each build's stock tree). Builds that share an app's name set must already have the same
    names for it (code signatures may differ): any disagreement is returned, and nothing is
    written. Returns (written folders, problems).

    A name set file is shared: builds already in the name set form that share a name set with
    one of these are taken in too (and the builds they share with, and so on), so the file is
    rewritten from every build that reads it, never from the selected ones alone. A point one
    build of a name set has and another doesn't becomes the other's "missing", so no build
    gains or loses a point."""
    named = {}
    for f in folders(maps):
        car = json.load(open(os.path.join(f, 'car.json')))
        if 'namesets' in car:
            named[os.path.normpath(f)] = car['namesets']
    sets_of = {os.path.normpath(f): s for f, s in sets_of.items()}
    grew = True
    while grew:
        grew = False
        wanted = {(a, ns) for s in sets_of.values() for a, ns in s.items()}
        for f, s in named.items():
            if f not in sets_of and any((a, ns) in wanted for a, ns in s.items()):
                sets_of[f] = s
                grew = True
    full = {f: load(f, maps) for f in sets_of}
    groups = collections.defaultdict(dict)        # (app, ns) -> {folder: {pid: entry without sig}}
    for f, (car, apps) in full.items():
        for a, es in apps.items():
            groups[(a, sets_of[f][a])][f] = {pid: strip(e) for pid, e in es.items()}
    problems = []
    union = {}
    for (a, ns), byf in sorted(groups.items()):
        merged = {}
        for f, es in sorted(byf.items()):
            for pid, e in es.items():
                if pid in merged and merged[pid][1] != e:
                    problems.append('%s %s: %s is %s on %s but %s on %s' % (a, ns, pid, json.dumps(e), os.path.relpath(f, maps),
                                                                          json.dumps(merged[pid][1]), merged[pid][0]))
                merged.setdefault(pid, (os.path.relpath(f, maps), e))
        union[(a, ns)] = {pid: v[1] for pid, v in sorted(merged.items())}
    if problems:
        return [], problems
    for f, (car, apps) in full.items():
        for a, es in apps.items():
            gone = [pid for pid in union[(a, sets_of[f][a])] if pid not in es and pid not in car.get('missing', {})]
            if gone:
                car['missing'] = dict(sorted(dict(car.get('missing', {}), **{
                    pid: 'not on this build: another build with the same names has it' for pid in gone}).items()))
    for (a, ns), pts in union.items():
        car0 = next(full[f][0] for f in full if sets_of[f].get(a) == ns)
        files = (car0.get('app_files', {}).get(a) or {}).get('files', [])
        d = {'app': a, 'name_set': ns, 'files': files, 'points': pts}
        os.makedirs(os.path.join(maps, 'names', a), exist_ok=True)
        dump(d, names_file(maps, a, ns))
    written = []
    for f, (car, apps) in full.items():
        car = {k: v for k, v in car.items() if k not in ('names', 'unconfirmed') + NEW_KEYS}
        sigs, accs = {}, {}
        for a, es in apps.items():
            for pid, e in es.items():
                if 'access' in e:
                    accs[pid] = e['access']
                if 'sig' in e:
                    sigs[pid] = e['sig']
        car['namesets'] = dict(sorted(sets_of[f].items()))
        car['sig'] = dict(sorted(sigs.items()))
        if accs:
            car['access'] = dict(sorted(accs.items()))
        for a in apps:
            p = os.path.join(f, a + '.json')
            if os.path.isfile(p):
                os.remove(p)
        dump(car, os.path.join(f, 'car.json'))
        written.append(f)
    return written, []


def check(maps=MAPS):
    """expand(compact(maps)) == maps, on a copy: True or the first difference"""
    with tempfile.TemporaryDirectory() as t:
        src = os.path.join(t, 'maps')
        shutil.copytree(maps, src)
        before = {os.path.relpath(f, src): load(f, src) for f in folders(src)}
        compact(src)
        out = os.path.join(t, 'out')
        expand(out, src)
        for rel, (car, apps) in before.items():
            c2, a2 = load(os.path.join(out, rel), out)
            if c2 != car:
                return '%s: car.json differs' % rel
            if a2 != apps:
                for a in set(apps) | set(a2):
                    if apps.get(a) != a2.get(a):
                        return '%s: %s.json differs' % (rel, a)
    return True


if __name__ == '__main__':
    a = sys.argv[1:]
    if a[:1] == ['expand'] and len(a) in (2, 3):
        expand(a[1], a[2] if len(a) > 2 else MAPS)
    elif a[:1] == ['compact']:
        compact(a[1] if len(a) > 1 else MAPS)
    elif a[:1] == ['check']:
        r = check(a[1] if len(a) > 1 else MAPS)
        print('ok    compact + expand gives the same maps' if r is True else 'FAIL  ' + r)
        sys.exit(0 if r is True else 1)
    elif a[:1] == ['namesets']:
        # every build with an exact stock tree ($HMGAPI_CARS) to the name set form
        import cartrees, nameset
        sets_of = {}
        for t in cartrees.pick(a[1] if len(a) > 1 else None):
            if t.map is None or cartrees.match(t)[0] != 'exact':
                continue
            folder = os.path.join(MAPS, t.id)
            car = json.load(open(os.path.join(folder, 'car.json')))
            sets_of[folder] = nameset.namesets(t.path, car.get('app_files'))
        # builds with no stock tree: the name sets their Car Report gave (the unit computes them
        # the same way, NameSet.java), when it gave one for every app
        for cj in sorted(glob.glob(os.path.join(MAPS, CARS))):
            folder = os.path.dirname(cj)
            if folder in sets_of or (a[1:] and os.path.relpath(folder, MAPS) not in a[1].split(',')):
                continue
            car = json.load(open(cj))
            rep = car.get('reported_namesets') or {}
            if 'namesets' not in car and rep and all(x in rep for x in car.get('apps', [])):
                sets_of[folder] = {x: rep[x] for x in car.get('apps', [])}
        done, problems = to_namesets(sets_of)
        for pr in problems:
            print('FAIL  ' + pr)
        print('%d build(s) to the name set form' % len(done))
        sys.exit(1 if problems else 0)
    else:
        sys.exit(__doc__)
