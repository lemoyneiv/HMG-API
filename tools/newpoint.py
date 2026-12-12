#!/usr/bin/env python3
"""Onboard a new hook point: try a draft on every stock tree, and when it misses some builds, try the
usual fixes until one finds it everywhere the app is.

usage: newpoint.py <app> <draft.json> [--trees DIR] [--only CAR[,CAR]] [--add] [-j N]
  <draft.json>  one point, or a list, as in core/hookpoints/<app>.json ("id", "kind", "of", "find",
                "about" ...). A draft's "of" may be a point of the same draft list.
  --trees DIR   stock trees ($HMGAPI_CARS, docs/car-trees.md)
  --add         append the points that map on every tree holding the app to core/hookpoints/<app>.json
                (then: tools/rename-points.py --check, map the builds, core/hookpoints/test.sh)

Evidence comes from the trees where the draft is found as written (a build that keeps the names):
a class's package, constructors and string constants; a member's own string constants. Then, until
one variant finds the point on every tree that holds the app's files:
  class   1. as written  2. package + constructors  3. package + constructors + strings  4. package + strings
  method  1. as written  2. without its name  3. without its name, by its strings  4. by name, any arguments
  field   1. as written  2. by type only
Strings are kept only when the app has them on every tree (log strings survive obfuscation).
A point no variant finds everywhere is reported with each tree's reason: write a smali pattern for it
(core/hookpoints/README.md, "patterns"). Prints ids, class and member names and reasons only.
"""
import argparse, concurrent.futures, copy, importlib.util, json, os, re, sys, tempfile
HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(HERE)
sys.path.insert(0, HERE)
spec = importlib.util.spec_from_file_location('mapcar', os.path.join(HERE, 'map-car.py'))
mapcar = importlib.util.module_from_spec(spec)
spec.loader.exec_module(mapcar)
import cartrees  # noqa: E402

STR = re.compile(r'const-string(?:/jumbo)? v\d+, "(.*)"')


def has_app(tree, cat):
    return all(os.path.isfile(os.path.join(tree, f[len('/system/'):])) for f in cat['files'] if f.startswith('/system/'))


def try_on(tree, cat, ids):
    """per id: (found entry or None, why, evidence), and every string constant the app has on this tree"""
    mapcar.Mapper.pattern.__defaults__[0].clear()   # its cache is keyed by app and pattern name only
    with tempfile.TemporaryDirectory(prefix='hmgapi-newpoint-') as work:
        m = mapcar.Mapper(tree, work)
        missing = {}
        found = m.map_catalogue(cat, missing)
        try:
            classes = m.classes_for(cat)
        except mapcar.MapError:
            classes = {}
        app_strings = set()
        for c in classes.values():
            app_strings |= c.strings
        out = {}
        for i in ids:
            if i not in found:
                out[i] = (None, missing.get(i, 'not found'), {})
                continue
            e, ev = found[i], {}
            name = e if isinstance(e, str) else e.get('class') if isinstance(e, dict) else None
            if name in classes:
                c = classes[name]
                ev = {'package': name.rsplit('.', 1)[0], 'strings': sorted(c.strings),
                      'ctors': [x['params'] for x in c.methods if x['name'] == '<init>']}
            elif isinstance(e, dict) and e.get('method'):
                owner = m.found.get(i.rsplit('.', 1)[0])
                owner = owner.get('class') if isinstance(owner, dict) else owner
                for x in (classes[owner].methods if owner in classes else []):
                    if x['name'] == e['method'] and x['params'] == e['params']:
                        ev = {'strings': STR.findall(x['code'])}
            out[i] = (e, None, ev)
        return out, app_strings


def run_all(base, drafts, ts, jobs):
    cat = copy.deepcopy(base)
    cat['points'] = [p for p in cat['points'] if p['id'] not in {d['id'] for d in drafts}] + drafts
    todo = [(c, t) for c, t in ts if has_app(t, cat)]
    with concurrent.futures.ProcessPoolExecutor(jobs) as ex:
        return dict(zip([c for c, _ in todo],
                        ex.map(try_on, [t for _, t in todo], [cat] * len(todo), [[d['id'] for d in drafts]] * len(todo))))


def variants(d, ev):
    f, k = d['find'], d['kind']
    out = [('as written', f)]
    if 'pattern' in f:
        return out
    strings = ev.get('strings_everywhere', [])[:2]
    if k == 'class' and ev.get('package'):
        base = {'package': ev['package']}
        if ev.get('ctors'):
            out.append(('package and constructors', dict(base, ctors=ev['ctors'])))
            if strings:
                out.append(('package, constructors and strings', dict(base, ctors=ev['ctors'], strings=strings)))
        if strings:
            out.append(('package and strings', dict(base, strings=strings)))
    elif k == 'method':
        bare = {x: v for x, v in f.items() if x != 'name'}
        out.append(('without its name', bare))
        if strings:
            out.append(('by its strings', dict(bare, strings=strings)))
        if 'name' in f and 'params' in f:
            out.append(('by name, any arguments', {x: v for x, v in f.items() if x != 'params'}))
    elif k == 'field' and 'name' in f:
        out.append(('by type', {x: v for x, v in f.items() if x != 'name'}))
    return out


def main():
    ap = argparse.ArgumentParser(description=__doc__.split('\n')[0])
    ap.add_argument('app'); ap.add_argument('draft')
    ap.add_argument('--trees'); ap.add_argument('--only'); ap.add_argument('--add', action='store_true')
    ap.add_argument('-j', type=int, default=max(1, min(6, (os.cpu_count() or 2) // 2)))
    a = ap.parse_args()
    if a.trees:
        os.environ['HMGAPI_CARS'] = a.trees
    path = os.path.join(REPO, 'core', 'hookpoints', a.app + '.json')
    base = json.load(open(path))
    drafts = json.load(open(a.draft))
    drafts = drafts if isinstance(drafts, list) else [drafts]
    ts = [(t.id, t.path) for t in cartrees.pick(a.only)]
    evidence = {d['id']: {} for d in drafts}
    step = {d['id']: 0 for d in drafts}
    current = {d['id']: d for d in drafts}
    chosen, failed = {}, {}
    while True:
        res = run_all(base, [current[i] for i in [d['id'] for d in drafts]], ts, a.j)
        if not res:
            sys.exit("no stock tree holds %s's files" % a.app)
        changed = False
        for d in drafts:
            i = d['id']
            if i in chosen or i in failed:
                continue
            hits = {car: r[0][i] for car, r in res.items()}
            for car, h in hits.items():   # evidence from where it's found, kept across attempts
                if h[0] is not None and not evidence[i].get('_from'):
                    evidence[i] = dict(h[2], _from=car)
            if evidence[i].get('strings') and 'strings_everywhere' not in evidence[i]:
                evidence[i]['strings_everywhere'] = [s for s in evidence[i]['strings']
                                                     if len(s) > 6 and all(s in r[1] for r in res.values())]
            miss = {car: h[1] for car, h in hits.items() if h[0] is None}
            vs = variants(d, evidence[i])
            label = vs[step[i]][0]
            if not miss:
                chosen[i] = (current[i], len(hits), label)
                continue
            print('%-52s %-34s found on %2d of %2d trees; %s' % (i, label, len(hits) - len(miss), len(hits),
                  '; '.join(sorted(set(miss.values())))[:120]))
            if step[i] + 1 < len(vs):
                step[i] += 1
                current[i] = dict(d, find=vs[step[i]][1])
                changed = True
            else:
                failed[i] = miss
        if not changed:
            break
    print()
    for i, (d, n, label) in chosen.items():
        print('ok    %-50s on all %d trees with the app (%s): find %s' % (i, n, label, json.dumps(d['find'])))
    for i, miss in failed.items():
        print('none  %-50s no variant maps everywhere: write a smali pattern for it (core/hookpoints/README.md)' % i)
    if a.add and chosen:
        cat = json.load(open(path))
        have = {p['id'] for p in cat['points']}
        cat['points'] += [d for i, (d, _, _) in chosen.items() if i not in have]
        json.dump(cat, open(path, 'w'), indent=2)
        open(path, 'a').write('\n')
        print('added to core/hookpoints/%s.json' % a.app)


if __name__ == '__main__':
    main()
