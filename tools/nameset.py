#!/usr/bin/env python3
"""Name sets: which builds give an app's hook points the same names (docs/hook-naming.md,
maps/names/README.md).

An app's name set is a hash of the name tables of every stock file its points come from
(car.json app_files: the app's odex, plus libraries; the framework's six files). Odex
optimisation rewrites code (quickened offsets, vtable slots) but leaves these tables alone,
so two builds with the same name set resolve every point of that app to the same names, even
when the files' md5s differ. Code can still change under the same names: car.json "sig"
(each build's code signatures) covers that.

Per file, in this order, one line each (UTF-8 bytes, "\\n" after each):
  F<class type>.<field name>:<field type>       every field_ids entry, in table order
  M<class type>.<method name><return>(<params,>) every method_ids entry, in table order
  C<class type>:<access flags>:<superclass or ->  every class_defs entry, in table order
  S<string>                                       every string_ids entry, in table order
(types as dex descriptors, "Lcom/x/Y;"), hashed with SHA-256: the file's name hash. A file
that isn't there hashes as "absent". The app's name set: the first 12 hex digits of SHA-256
over "<path>=<file's name hash hex>\\n" for each of its files, in app_files order.

usage: nameset.py <stock tree> [--maps DIR]   each app's name set, and whether maps/names has it
       nameset.py <stock tree> --json          {app: name set}
       nameset.py --sample DIR                 tests: sample dex files and their name hashes
"""
import glob, hashlib, json, os, struct, sys, zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(HERE)


def dex_of(b):
    if b[:4] == b'dey\n':
        off, ln = struct.unpack_from('<II', b, 8)
        return b[off:off + ln]
    if b[:4] == b'dex\n':
        return b
    return None


def _uleb(b, o):
    r = s = 0
    while True:
        x = b[o]
        o += 1
        r |= (x & 0x7f) << s
        s += 7
        if x < 0x80:
            return r, o


def dex_names(d):
    """SHA-256 hex of a dex's name tables (see the module doc)"""
    u = lambda o: struct.unpack_from('<I', d, o)[0]
    sn, so = u(56), u(60)
    tn, to = u(64), u(68)
    pn, po = u(72), u(76)
    fn, fo = u(80), u(84)
    mn, mo = u(88), u(92)
    cn, co = u(96), u(100)
    strs = []
    for i in range(sn):
        p = u(so + 4 * i)
        _, p = _uleb(d, p)
        strs.append(d[p:d.index(b'\0', p)])
    types = [strs[u(to + 4 * i)] for i in range(tn)]
    protos = []
    for i in range(pn):
        b = po + 12 * i
        pl, ps = u(b + 8), []
        if pl:
            ps = [types[struct.unpack_from('<H', d, pl + 4 + 2 * k)[0]] for k in range(u(pl))]
        protos.append(types[u(b + 4)] + b'(' + b','.join(ps) + b')')
    h = hashlib.sha256()
    for i in range(fn):
        c, t, n = struct.unpack_from('<HHI', d, fo + 8 * i)
        h.update(b'F' + types[c] + b'.' + strs[n] + b':' + types[t] + b'\n')
    for i in range(mn):
        c, p, n = struct.unpack_from('<HHI', d, mo + 8 * i)
        h.update(b'M' + types[c] + b'.' + strs[n] + protos[p] + b'\n')
    for i in range(cn):
        b = co + 32 * i
        cls, acc, sup = u(b), u(b + 4), u(b + 8)
        h.update(b'C' + types[cls] + b':%d:' % acc + (types[sup] if sup != 0xffffffff else b'-') + b'\n')
    for s in strs:
        h.update(b'S' + s + b'\n')
    return h.hexdigest()


def file_names(path):
    """the name hash of one stock file (odex, dex, or a jar/apk's classes.dex), or 'absent'"""
    if not os.path.isfile(path):
        return 'absent'
    b = open(path, 'rb').read()
    if b[:2] == b'PK':
        with zipfile.ZipFile(path) as z:
            if 'classes.dex' not in z.namelist():
                return 'nodex'
            b = z.read('classes.dex')
    d = dex_of(b)
    return dex_names(d) if d else 'nodex'


def system_dir(tree):
    """a stock tree's /system (the tree itself, or its system/ folder)"""
    s = os.path.join(tree, 'system')
    return s if os.path.isdir(os.path.join(s, 'framework')) else tree


def nameset(tree, files):
    """an app's name set: files are its /system/... paths (car.json app_files order)"""
    sysdir = system_dir(tree)
    h = hashlib.sha256()
    for f in files:
        p = os.path.join(sysdir, f[len('/system/'):]) if f.startswith('/system/') else f
        h.update(('%s=%s\n' % (f, file_names(p))).encode())
    return h.hexdigest()[:12]


def catalogue_files(repo=REPO):
    """{app: [files]} from the catalogue (core/hookpoints)"""
    out = {}
    for p in sorted(glob.glob(os.path.join(repo, 'core', 'hookpoints', '*.json'))):
        d = json.load(open(p))
        out[d['app']] = d['files']
    return out


def namesets(tree, app_files=None):
    """{app: name set} for a tree; app_files: car.json "app_files" (else the catalogue's)"""
    if app_files:
        files = {a: v.get('files', []) for a, v in app_files.items()}
    else:
        files = catalogue_files()
    return {a: nameset(tree, fs) for a, fs in sorted(files.items())}


def _uleb_bytes(n):
    out = bytearray()
    while True:
        b = n & 0x7f
        n >>= 7
        out.append(b | (0x80 if n else 0))
        if not n:
            return bytes(out)


def sample_dex(cls='La/B;', extra='hello'):
    """a minimal dex with every name table filled (tests: NameSet.java and MapProbe off the car):
    class <cls> extends Object, a field f:I, methods go(I)V and <init>()V, a string <extra>"""
    strs = sorted({'<init>', cls, 'Ljava/lang/Object;', 'V', 'I', 'f', 'go', extra})
    si = {x: i for i, x in enumerate(strs)}
    types = sorted({cls, 'Ljava/lang/Object;', 'V', 'I'})
    ti = {x: i for i, x in enumerate(types)}
    protos = [('V', []), ('V', ['I'])]
    fields = [(cls, 'I', 'f')]
    methods = [(cls, 0, '<init>'), (cls, 1, 'go')]
    hdr = 0x70
    so = hdr
    to = so + 4 * len(strs)
    po = to + 4 * len(types)
    fo = po + 12 * len(protos)
    mo = fo + 8 * len(fields)
    co = mo + 8 * len(methods)
    data = co + 32
    body = bytearray()
    soffs = []
    for x in strs:
        soffs.append(data + len(body))
        body += _uleb_bytes(len(x)) + x.encode() + b'\0'
    while (data + len(body)) % 4:
        body += b'\0'
    tl = data + len(body)
    body += struct.pack('<IH', 1, ti['I']) + b'\0\0'
    d = bytearray(co + 32)
    d[0:8] = b'dex\n035\0'
    struct.pack_into('<II', d, 56, len(strs), so)
    struct.pack_into('<II', d, 64, len(types), to)
    struct.pack_into('<II', d, 72, len(protos), po)
    struct.pack_into('<II', d, 80, len(fields), fo)
    struct.pack_into('<II', d, 88, len(methods), mo)
    struct.pack_into('<II', d, 96, 1, co)
    for i, o in enumerate(soffs):
        struct.pack_into('<I', d, so + 4 * i, o)
    for i, t in enumerate(types):
        struct.pack_into('<I', d, to + 4 * i, si[t])
    for i, (ret, ps) in enumerate(protos):
        struct.pack_into('<III', d, po + 12 * i, si[ret], ti[ret], tl if ps else 0)
    for i, (c, t, n) in enumerate(fields):
        struct.pack_into('<HHI', d, fo + 8 * i, ti[c], ti[t], si[n])
    for i, (c, pi, n) in enumerate(methods):
        struct.pack_into('<HHI', d, mo + 8 * i, ti[c], pi, si[n])
    struct.pack_into('<IIIIIIII', d, co, ti[cls], 1, ti['Ljava/lang/Object;'], 0, 0xffffffff, 0, 0, 0)
    return bytes(d) + bytes(body)


def write_samples(d):
    """sample.dex, sample.odex (dey header), sample.jar (classes.dex), other.odex (another name set)"""
    os.makedirs(d, exist_ok=True)
    dex = sample_dex()
    open(os.path.join(d, 'sample.dex'), 'wb').write(dex)
    dey = bytearray(40)
    dey[0:8] = b'dey\n036\0'
    struct.pack_into('<II', dey, 8, 40, len(dex))
    open(os.path.join(d, 'sample.odex'), 'wb').write(bytes(dey) + dex)
    with zipfile.ZipFile(os.path.join(d, 'sample.jar'), 'w') as z:
        z.writestr('classes.dex', dex)
    open(os.path.join(d, 'other.odex'), 'wb').write(bytes(dey[:12]) + struct.pack('<I', len(sample_dex(extra='bye')))
                                                     + bytes(dey[16:]) + sample_dex(extra='bye'))


def main():
    if len(sys.argv) >= 3 and sys.argv[1] == '--sample':   # tests: write the samples, print their name hashes
        write_samples(sys.argv[2])
        for n in ('sample.dex', 'sample.odex', 'sample.jar', 'other.odex', 'absent.odex'):
            print('%s %s' % (file_names(os.path.join(sys.argv[2], n)), n))
        return
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    tree = sys.argv[1]
    if not os.path.isdir(os.path.join(system_dir(tree), 'framework')):
        sys.exit('nameset.py: %s is not a stock tree (no framework/)' % tree)
    maps = sys.argv[sys.argv.index('--maps') + 1] if '--maps' in sys.argv[:-1] else os.path.join(REPO, 'maps')
    ns = namesets(tree)
    if '--json' in sys.argv:
        print(json.dumps(ns, indent=2))
        return
    for app, n in ns.items():
        known = os.path.isfile(os.path.join(maps, 'names', app, n + '.json'))
        print('%-18s %s  %s' % (app, n, 'known' if known else 'NEW: map-car.py, then review'))


if __name__ == '__main__':
    main()
