#!/usr/bin/env python3
"""Write docs/hook-points.md: every hook point, by app, and the cars that have it.

usage: mkhookdoc.py [--check]

Made from the catalogue (core/hookpoints/*.json) and the car maps (maps/), so it
says only what they say. --check: exit 1 if docs/hook-points.md isn't what this
would write (core/hookpoints/test.sh runs it: change a point, run this again).
"""
import glob, json, os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import maplib  # noqa: E402

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(HERE)
OUT = os.path.join(REPO, 'docs', 'hook-points.md')
STATUS = {'verified': 'checked on a car', 'mapped': 'mapped from stock files', 'probed': 'mapped on cars by HMG-API\'s own mapper'}


CARS = os.path.join(REPO, 'maps', 'cars.json')


def car_folders():
    """build folder -> {car folder: [catalogue apps it leaves out]} (tools/carcounts.py), {} without the file"""
    return json.load(open(CARS)) if os.path.isfile(CARS) else {}


def folders_with(p, cs, cf):
    """(car folders whose build maps the point and that install its app, car folders counted)"""
    app = maplib.app_of(p['id'])
    have = total = 0
    for _, _, mapped, rel in cs:
        for removed in cf.get(rel, {}).values():
            total += 1
            if p['id'] in mapped and app not in removed:
                have += 1
    return have, total


def cars():
    """[(label, status, set of mapped point ids, build folder)], in maps/ order"""
    out = []
    for d in maplib.folders():
        car = json.load(open(os.path.join(d, 'car.json')))
        mapped = set(maplib.entries(d))
        name = car.get('name') or car['model']
        if not name.lower().startswith(car['make'].lower()):
            name = car['make'].capitalize() + ' ' + name
        label = '%s %s %s' % (name, car['region'].upper(), car['firmware'])
        out.append((label, car['status'], mapped, os.path.relpath(d, os.path.join(REPO, 'maps'))))
    return out


def jtype(t):
    return t[1:] if t.startswith('@') else t.rsplit('.', 1)[-1] if t.startswith('java.lang.') else t


def shape(p, usual=None):
    """usual: the point's entry on most builds (maps/base), for a member with no fixed name:
    its name there, so a mod author sees which stock member it is (names move between builds)"""
    f = dict(p.get('find', {}))
    if usual and 'name' not in f and p['kind'] in ('field', 'method') and usual.get(p['kind']):
        f['name'] = usual[p['kind']] + '*'
    if p['kind'] == 'class':
        if 'name' in f:
            return '`%s`' % f['name']
        return 'a class in `%s` (no fixed name)' % f['package'] if 'package' in f else 'a class (no fixed name)'
    if p['kind'] == 'field':
        return '`%s%s`: %s' % ('static ' if f.get('static') else '', f.get('name', '?'), jtype(f.get('type', '?')))
    params = ', '.join(jtype(t) for t in f.get('params', []))
    if p['kind'] == 'ctor':
        return '`new (%s)`' % params
    ret = jtype(f['ret']) if 'ret' in f else '?'
    return '`%s%s(%s)` → %s' % ('static ' if f.get('static') else '', f.get('name', '?'), params, ret)


ALLOW = {'observe': 'mods: observe only', 'change': 'mods: observe or change, not replace'}


def limits(p):
    """the point's "allow" and "safety", for its About cell"""
    out = []
    if 'allow' in p:
        out.append('**%s**' % ALLOW[p['allow']])
    if 'safety' in p:
        out.append('safety: %s' % ', '.join(p['safety']))
    return ' · '.join(out)


def cell(s):
    return s.replace('|', '\\|').replace('\n', ' ')


def render():
    cs = cars()
    cf = car_folders()
    usual = {pid: e for es in maplib.base().values() for pid, e in es.items()}
    n = sum(len(json.load(open(f))['points']) for f in glob.glob(os.path.join(REPO, 'core', 'hookpoints', '*.json')))
    L = ['# Hook points', '',
         '<!-- Made by tools/mkhookdoc.py from core/hookpoints/*.json and maps/. Don\'t edit by hand: change',
         '     the catalogue, then run tools/mkhookdoc.py. -->', '',
         'A hook point is a stable name for a class, method, constructor or field in the car\'s',
         'own software. A mod uses the name, never the app\'s own (often obfuscated, per-build)',
         'one, and each car\'s map says what the name is on that car. In a mod\'s hooks:',
         '`ctx.hook(cl, "<point>", new MethodHook() {...})` to hook a method, and',
         '`hmgapi.hook.Points` (`call`, `get`, `cls`, `method`, `field`, `newInstance`, `has`) to',
         'use one. A point a car\'s map lacks is off on that car, and the HMG-API app says so: a mod',
         'that declares it doesn\'t load its hooks there, unless it declared the point optional',
         '([mod-reference.md](mod-reference.md#optional-hook-points)).', '',
         'Some points limit what a mod may do with them (**mods: observe only**): other parts of the',
         'car act on what they return. A mod that declares more for one doesn\'t hook it, and its',
         'other hooks load as usual. **safety** says what a point touches that the car relies on.', '',
         'A name with `*` is the member\'s usual name (the one most builds give it), for a point with no',
         'fixed name: HMG-API finds it by its shape or its code, because the name changes between',
         'builds (obfuscated ones, for example). A mod uses the point, never that name.', '',
         'How points are described and found: [core/hookpoints/README.md](../core/hookpoints/README.md).',
         'Need one that isn\'t here? Open a "New hook point" issue.', '',
         'Every point and map lives here, in HMG-API, including the ones only a mod in its own repo',
         'uses (the wireless mod\'s, for one): a mod gets new points through an HMG-API release and its',
         'mod SDK ([mod-repos.md](mod-repos.md), section 4).', '',
         '%d hook points. **Cars** (`maps/`):' % n, '',
         '| Car | Map | Points | Car folders |', '|---|---|---|---|']
    for label, status, mapped, rel in cs:
        L.append('| %s | %s | %d of %d | %s |' % (label, STATUS.get(status, status), len(mapped), n, len(cf[rel]) if rel in cf else '-'))
    L += ['', 'In the tables, **Cars** is "all" when every car above has the point, otherwise the cars without it.',
          'Then how many car folders it runs on: one system build serves many cars, each with its own',
          'folder in `/system/onebin`, and a car\'s `pkg.cfg` can leave an app out, so a point mapped on a',
          'build still never runs on the cars without its app (`maps/cars.json`, `tools/carcounts.py`; a',
          'folder in a build isn\'t proof a car runs that build). Builds with no stock tree here have no',
          'folder count ("-").', '']
    for f in sorted(glob.glob(os.path.join(REPO, 'core', 'hookpoints', '*.json')), key=lambda f: (os.path.basename(f) != 'framework.json', f)):
        cat = json.load(open(f))
        L += ['## %s' % cat['app'], '']
        L.append('Android framework and the car\'s service interfaces (any process).' if cat['package'] is None
                 else 'App `%s`.' % cat['package'])
        L += ['', '| Point | Kind | Looks for | About | Cars |', '|---|---|---|---|---|']
        for p in cat['points']:
            without = [label for label, _, mapped, _ in cs if p['id'] not in mapped]
            where = 'all' if not without else 'not on ' + ', '.join(without)
            have, total = folders_with(p, cs, cf)
            if total:
                where += ' · %d of %d car folders' % (have, total)
            about = ' · '.join(x for x in (p.get('about', ''), limits(p)) if x)
            L.append('| `%s` | %s | %s | %s | %s |' % (p['id'], p['kind'], cell(shape(p, usual.get(p['id']))), cell(about), where))
        L.append('')
    return '\n'.join(L)


def main():
    text = render()
    if '--check' in sys.argv[1:]:
        if not os.path.isfile(OUT) or open(OUT, encoding='utf-8').read() != text:
            print('FAIL  docs/hook-points.md is out of date: run tools/mkhookdoc.py')
            sys.exit(1)
        print('ok    docs/hook-points.md matches the catalogue and maps')
        return
    open(OUT, 'w', encoding='utf-8').write(text)
    print('wrote docs/hook-points.md')


if __name__ == '__main__':
    main()
