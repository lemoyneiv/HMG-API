#!/usr/bin/env python3
"""A mod's "hmgapi" floor and hook points, against the HMG-API it's built with
(docs/mod-repos.md section 4). In the mod SDK it's bin/check-points.py; the mod
workflow runs it on every mod before building.

    check-points.py <mod dir>... [--repo Open-HMG/HMG-API]

For each mod: the floor (the lower bound of "hmgapi": ">=1.0.2", "^1.0.2", "~1.0.2",
"=1.0.2" or "1.0.2"; a mod's pre-release may name a core pre-release, ">=1.1.0-rc.1")
is at or below this SDK's VERSION (semver precedence: an rc.2 SDK meets an rc.1 floor),
a mod's final release has a final floor (docs/releasing.md), and every point in hooks.points is in the floor release's list of points. That list is the release's SDK
points.txt (its hmgapi-mod-sdk zip, checked against the release's SHA256SUMS); a
release before 1.1.0-beta.1 has no SDK, so it's the core/hookpoints/*.json at its tag.
A final floor is met by a pre-release SDK of that release, as the engine takes it
(Version.meetsHmgapi): ">=1.1.0" on a 1.1.0-rc.2 SDK, its points this SDK's own (the final
is the last rc's code), so a mod's final can be released before core's. A floor that is
this SDK's own version uses its own points too, so a mod and the core release it needs
can be built before that release is tagged.
An optional point ({"mode": ..., "optional": true}, from HMG-API 2.0.0: an older one
refuses the mod) the floor release doesn't have is a warning, not a failure, as long as this
SDK has it: the mod loads without that hook where the HMG-API it runs on lacks it.
HMGAPI_FLOOR_POINTS=<file> uses that list instead of fetching one (tests, offline).
"""
import glob, hashlib, io, json, os, re, subprocess, sys, tempfile, urllib.error, urllib.request, zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
FIRST_SDK = (1, 1, 0, "beta.1")   # the first release with hmgapi-mod-sdk-<version>.zip
OPTIONAL_POINTS = (2, 0, 0)   # the first release that reads {"mode": ..., "optional": true} (its pre-releases too)


def ver(s):
    m = re.fullmatch(r"v?(\d+)(?:\.(\d+))?(?:\.(\d+))?(?:-([0-9A-Za-z.-]+))?", s.strip())
    if not m:
        raise ValueError("not a version: %r" % s)
    return (int(m.group(1)), int(m.group(2) or 0), int(m.group(3) or 0), m.group(4) or "")


def key(v):
    """semver precedence, as hmgapi.engine.Version: a "-tag" before the plain release, its
    dot-separated parts one at a time, numbers as numbers and before words (rc.9 < rc.10)"""
    if not v[3]:
        return v[:3] + ((1,),)
    return v[:3] + ((0, tuple((0, int(i), "") if re.fullmatch(r"0|[1-9]\d*", i) else (1, 0, i) for i in v[3].split("."))),)


def text(v):
    return "%d.%d.%d" % v[:3] + ("-" + v[3] if v[3] else "")


def floor(rng):
    """the lowest release a "hmgapi" range takes, or None when it has no lower bound"""
    for part in (rng or "").split():
        m = re.fullmatch(r"(>=|\^|~|=)?(v?\d[0-9A-Za-z.-]*)", part)
        if m:
            return ver(m.group(2))
    return None


def sdk_version():
    f = os.path.join(HERE, "..", "VERSION")
    if os.path.isfile(f):
        return ver(open(f).read())
    src = open(os.path.join(HERE, "..", "core/runtime/java/hmgapi/engine/Engine.java")).read()
    return ver(re.search(r'HMGAPI_VERSION = "(.*?)";', src).group(1))


def own_points():
    f = os.path.join(HERE, "..", "points.txt")
    if os.path.isfile(f):
        return set(open(f).read().split())
    return points_of(sorted(glob.glob(os.path.join(HERE, "..", "core/hookpoints/*.json"))))


def aliases():
    """old hook point id -> new (docs/hook-naming.md): the SDK's aliases.json, or the repo's"""
    for f in (os.path.join(HERE, "..", "aliases.json"), os.path.join(HERE, "..", "core", "hookpoints-aliases.json")):
        if os.path.isfile(f):
            return json.load(open(f))
    return {}


def points_of(cat_files):
    return {p["id"] for f in cat_files for p in json.load(open(f))["points"]}


def fetch_points(v, repo):
    if os.environ.get("HMGAPI_FLOOR_POINTS"):
        return set(open(os.environ["HMGAPI_FLOOR_POINTS"]).read().split())
    tag = "v" + text(v)
    if key(v) < key(FIRST_SDK):   # no SDK in that release: its catalogue, at its tag
        with tempfile.TemporaryDirectory() as d:
            subprocess.run(["git", "clone", "-q", "--depth", "1", "--branch", tag, "https://github.com/%s" % repo, d], check=True)
            return points_of(sorted(glob.glob(os.path.join(d, "core/hookpoints/*.json"))))
    base = "https://github.com/%s/releases/download/%s/" % (repo, tag)
    name = "hmgapi-mod-sdk-%s.zip" % text(v)
    sums = urllib.request.urlopen(base + "SHA256SUMS").read().decode()
    want = [l.split()[0] for l in sums.splitlines() if l.split()[1:] == [name]]
    z = urllib.request.urlopen(base + name).read()
    if not want or hashlib.sha256(z).hexdigest() != want[0]:
        sys.exit("%s: sha256 isn't the one in %s's SHA256SUMS" % (name, tag))
    return set(zipfile.ZipFile(io.BytesIO(z)).read("points.txt").decode().split())


def main(argv):
    repo = "Open-HMG/HMG-API"
    if "--repo" in argv:
        i = argv.index("--repo")
        repo = argv[i + 1]
        argv = argv[:i] + argv[i + 2:]
    if not argv:
        sys.exit(__doc__)
    sdk = sdk_version()
    cache, bad = {}, 0
    for d in argv:
        m = json.load(open(os.path.join(d, "mod.json")))
        mid, rng = m.get("id", d), m.get("hmgapi", "")
        decl = (m.get("hooks") or {}).get("points") or {}
        points = sorted(decl)
        optional = {p for p, v in decl.items() if isinstance(v, dict) and v.get("optional") is True}
        objects = sorted(p for p, v in decl.items() if isinstance(v, dict))
        try:
            f = floor(rng)
        except ValueError as e:
            print("FAIL  %s: \"hmgapi\": %s" % (mid, e)); bad = 1; continue
        try:
            final = not ver(str(m.get("version", "0")))[3]
        except ValueError as e:
            print("FAIL  %s: \"version\": %s" % (mid, e)); bad = 1; continue
        if f is not None and f[3] and final:
            print("FAIL  %s %s: \"hmgapi\": %r names a HMG-API pre-release; a mod's final release needs a final one (\">=%s\")"
                  % (mid, m.get("version"), rng, "%d.%d.%d" % f[:3]))
            bad = 1; continue
        ahead = f is not None and not f[3] and sdk[3] and f[:3] == sdk[:3]   # ">=1.1.0" on a 1.1.0-rc SDK
        # the floor is this SDK's own version (a mod and the core it needs released together,
        # ">=1.1.0-rc.3" on the rc.3 SDK before its tag): its points are this SDK's own
        ahead = ahead or (f is not None and key(f) == key(sdk))
        if f is not None and key(f) > key(sdk) and not ahead:
            print("FAIL  %s: \"hmgapi\": %r needs HMG-API %s, but the SDK is %s (pin a newer SDK in hmgapi-sdk.json)"
                  % (mid, rng, text(f), text(sdk)))
            bad = 1; continue
        if not points:
            print("ok    %s: \"hmgapi\" %r, SDK %s, no hook points" % (mid, rng, text(sdk))); continue
        if f is None:
            print("FAIL  %s: uses hook points, so \"hmgapi\" needs a floor (\">=1.0.2\"), not %r" % (mid, rng))
            bad = 1; continue
        if objects and f[:3] < OPTIONAL_POINTS:
            print("FAIL  %s: hook points in the object form (%s) need \"hmgapi\" >=%d.%d.%d: an older HMG-API doesn't load the mod"
                  % (mid, ", ".join(objects), *OPTIONAL_POINTS))
            bad = 1; continue
        if text(f) not in cache:
            try:
                cache[text(f)] = own_points() if ahead and not os.environ.get("HMGAPI_FLOOR_POINTS") else fetch_points(f, repo)
            except (subprocess.CalledProcessError, urllib.error.URLError, OSError, KeyError, zipfile.BadZipFile) as e:
                # a floor that isn't a release (">=1.0.3": there never was one), or no network
                print("FAIL  %s: \"hmgapi\": %r: can't get HMG-API %s's hook points (%s). Is %s a HMG-API release? "
                      "Its floor is the release that first has the mod's hook points." % (mid, rng, text(f), e, text(f)))
                bad = 1; continue
        old = aliases()
        for p in points:
            if p in old:
                print("warn  %s: hook point %s is now %s: the old name still works for now, but will be removed later"
                      % (mid, p, old[p]))
        # an old id counts where its release has it under either name (a release after the
        # rename lists only new ids, and accepts the old ones)
        missing = [p for p in points if p not in cache[text(f)] and old.get(p) not in cache[text(f)]]
        mine = own_points() if any(p in optional for p in missing) else set()
        later = [p for p in missing if p in optional and (p in mine or old.get(p) in mine)]
        missing = [p for p in missing if p not in later]
        for p in later:
            print("warn  %s: optional hook point %s isn't in HMG-API %s: the mod loads without that hook there" % (mid, p, text(f)))
        if missing:
            print("FAIL  %s: not in HMG-API %s's hook points: %s (raise \"hmgapi\" to the release that has them)"
                  % (mid, text(f), ", ".join(missing)))
            bad = 1; continue
        print("ok    %s: \"hmgapi\" %r, SDK %s, %d hook points all in %s" % (mid, rng, text(sdk), len(points), text(f)))
    return bad


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
