#!/usr/bin/env python3
"""The on-car mapper (hmgapi.engine.MapProbe, `engine map-car`) against tools/map-car.py,
on every stock tree in $HMGAPI_CARS (docs/car-trees.md): both must find the same points with the same
names. MapProbe reads the dex in each .odex instead of baksmali's output; points that
only a smali pattern finds, it takes "by reference" from the committed maps of other
cars (the car's own map is left out, so that path is really tested).
--fresh: as a build no map covers would be, with names no map has: no name set index, and
the maps of every build sharing a name set with the car left out too, so each point is found
by its shape or by the code other builds have (a method's "sig", a field's "access"). A point
missing there is counted, not a failure; one found as another member is.

usage: probe-test.py [--only CAR[,CAR]] [--fresh] [-j N]
"""
import argparse, concurrent.futures, glob, json, os, shutil, subprocess, sys, tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(HERE)
sys.path.insert(0, HERE)
from importlib import import_module
th = import_module('test-hooks')
import maplib  # noqa: E402


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--only')
    ap.add_argument('--fresh', action='store_true', help='no name sets: every build sharing one with the car left out too')
    ap.add_argument('-j', type=int, default=max(1, min(6, (os.cpu_count() or 2) // 2)), help='cars at once')
    a = ap.parse_args()
    cars = th.trees()
    if a.only:
        cars = [c for c in cars if c[0] in a.only.split(',')]
    if not cars:
        print('ok    no stock trees (docs/car-trees.md): the on-car mapper isn\'t compared')
        return
    problems = []
    with tempfile.TemporaryDirectory(prefix='hmgapi-probe-') as t:
        cp = os.path.join(t, 'cp')
        os.makedirs(cp)
        subprocess.run(['javac', '--release', '8', '-Xlint:-options', '-nowarn', '-d', cp]
                       + glob.glob(os.path.join(REPO, 'core', 'runtime', 'java', 'hmgapi', 'engine', '*.java')),
                       check=True, stderr=subprocess.DEVNULL)
        # the per-app files the unit reads (the repo keeps base + differences), once for all cars
        allmaps = os.path.join(t, 'maps-all')
        maplib.expand(allmaps)
        if os.path.isfile(os.path.join(allmaps, 'coverage.json')):
            os.remove(os.path.join(allmaps, 'coverage.json'))

        def one(car):
            label, tree = car
            out = []
            # map-car.py's answer: a partial map in a scratch maps dir
            ref = os.path.join(t, 'ref-' + label)
            r = subprocess.run([sys.executable, os.path.join(HERE, 'map-car.py'), tree, '--make', 'x', '--model', 'x',
                                '--region', 'x', '--firmware', 'x', '--products', 'X.', '--maps', ref],
                               capture_output=True, text=True)
            if r.returncode:
                return ['%s: map-car.py: %s' % (label, r.stderr.strip()[-200:])], None
            d = os.path.join(ref, 'x', 'x', 'x', 'x')
            want, want_missing = {}, json.load(open(os.path.join(d, 'car.json'))).get('missing', {})
            for f in glob.glob(os.path.join(d, '*.json')):
                if not f.endswith('car.json'):
                    want.update(json.load(open(f)))
            # the committed maps of other cars, as references (the car's own map left out)
            maps = os.path.join(t, 'maps-' + label)
            shutil.copytree(allmaps, maps)
            if os.path.isdir(os.path.join(maps, label)):
                shutil.rmtree(os.path.join(maps, label))
            if a.fresh:
                idx = os.path.join(maps, maplib.NAMESET_INDEX)
                if os.path.isfile(idx):
                    for builds in json.load(open(idx)).values():
                        for same in builds.values():
                            if label in same:
                                for b in same:
                                    shutil.rmtree(os.path.join(maps, b), ignore_errors=True)
                    os.remove(idx)
            r = subprocess.run(['java', '-cp', cp, 'hmgapi.engine.MapProbe', tree, os.path.join(REPO, 'core', 'hookpoints'), maps],
                               capture_output=True, text=True)
            shutil.rmtree(maps, ignore_errors=True)
            shutil.rmtree(ref, ignore_errors=True)
            if r.returncode:
                return ['%s: MapProbe: %s' % (label, r.stderr.strip()[-300:])], None
            got = json.loads(r.stdout)
            pts, miss, byref = got['points'], got['missing'], got['by_reference']
            diff = 0
            # smali-only points with no other car's map to borrow names from, or whose code several
            # methods share: missing, as expected
            noref = {pid for pid, why in miss.items() if pid in want and ('no other car' in why or why.startswith('needs ')
                                                                           or "needs this car's map" in why)}
            fresh_missed = 0
            for pid in sorted(set(want) | set(pts)):
                if pid in noref:
                    continue
                if a.fresh and pid in want and pid not in pts and pid in miss:
                    fresh_missed += 1   # with no name set, missing is the safe answer; a wrong pick isn't
                    continue
                if want.get(pid) != pts.get(pid):
                    diff += 1
                    if diff <= 8:
                        out.append('%s: %s: map-car %s, MapProbe %s' % (label, pid, want.get(pid) or 'missing (%s)' % want_missing.get(pid),
                                                                      pts.get(pid) or 'missing (%s)' % miss.get(pid)))
            return out, '%s    %s: %d points the same as map-car.py, %d from the same name set, %d by reference, %d need another car\'s map, %d missing in both%s' % (
                'ok  ' if not diff else 'FAIL', label, len(pts) - diff, len(got.get('by_name_set', [])), len(byref), len(noref),
                len(set(miss) & set(want_missing)), ', %d missing here only (no name set)' % fresh_missed if a.fresh else '')

        # several cars at once (-j), in order
        with concurrent.futures.ThreadPoolExecutor(a.j) as ex:
            for out, line in ex.map(one, cars):
                problems.extend(out)
                if line:
                    print(line, flush=True)
    for p in problems:
        print('FAIL  ' + p)
    sys.exit(1 if problems else 0)


if __name__ == '__main__':
    main()
