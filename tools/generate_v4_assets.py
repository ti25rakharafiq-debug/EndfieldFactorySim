#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Endfield Factory Sim V4 -- procedural PBR asset generator (Akun 1/5).

Pure Python 3 standard library only (no Pillow / numpy needed, so it never fails
in Termux or GitHub Actions).  Writes into <repo>/android/assets/:
  models/machines/<type>.glb   genuine binary glTF 2.0, PBR metallic-roughness,
                               embedded albedo / normal / occlusion-roughness-metal PNGs
  models/props/{andon_ground,worker_human,worker_robot}.glb
  textures/floor_{albedo,normal,roughness}.png   (512x512 mobile output)
  audio/*.wav                                   (44.1 kHz, 16-bit, stereo)
Embedded model textures are capped at 256x256. Re-runs skip existing files;
pass --force to regenerate everything, or --models-only to rebuild GLBs only.
"""
import os, sys, math, json, struct, zlib, wave, random, re, time, subprocess
from array import array
from itertools import accumulate, repeat
from operator import add, sub, mul, rshift

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
ASSETS = os.path.join(ROOT, 'android', 'assets')
FORCE = '--force' in sys.argv
MODELS_ONLY = '--models-only' in sys.argv
TARGET_MB = 38.0
T0 = time.time()


def log(*a):
    print('[v4-assets %6.1fs]' % (time.time() - T0), *a)
    sys.stdout.flush()


def out_path(*parts):
    p = os.path.join(ASSETS, *parts)
    d = os.path.dirname(p)
    if not os.path.isdir(d):
        os.makedirs(d)
    return p


def write_bin(path, data):
    tmp = path + '.tmp'
    with open(tmp, 'wb') as f:
        f.write(data)
    os.replace(tmp, path)


def have(path, minsize=1024):
    return (not FORCE) and os.path.isfile(path) and os.path.getsize(path) >= minsize


# ----------------------------------------------------------------------------
# vector / transform helpers
# ----------------------------------------------------------------------------
def vsub(a, b): return (a[0] - b[0], a[1] - b[1], a[2] - b[2])
def vdot(a, b): return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
def vcross(a, b): return (a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])
def vneg(a): return (-a[0], -a[1], -a[2])


def vnorm(a):
    l = math.sqrt(vdot(a, a))
    if l < 1e-12:
        return (0.0, 1.0, 0.0)
    return (a[0] / l, a[1] / l, a[2] / l)


class Xf(object):
    __slots__ = ('R', 't')

    def __init__(self, R=None, t=(0.0, 0.0, 0.0)):
        self.R = R if R is not None else ((1.0, 0.0, 0.0), (0.0, 1.0, 0.0), (0.0, 0.0, 1.0))
        self.t = t

    def d(self, v):
        R = self.R
        return (R[0][0] * v[0] + R[0][1] * v[1] + R[0][2] * v[2],
                R[1][0] * v[0] + R[1][1] * v[1] + R[1][2] * v[2],
                R[2][0] * v[0] + R[2][1] * v[1] + R[2][2] * v[2])

    def p(self, v):
        d = self.d(v)
        return (d[0] + self.t[0], d[1] + self.t[1], d[2] + self.t[2])

    def n(self, v):
        return vnorm(self.d(v))

    def then(self, o):
        A, B = o.R, self.R
        R = tuple(tuple(sum(A[i][k] * B[k][j] for k in range(3)) for j in range(3)) for i in range(3))
        return Xf(R, o.p(self.t))


def rot(axis, a):
    c, s = math.cos(a), math.sin(a)
    if axis == 0:
        R = ((1.0, 0.0, 0.0), (0.0, c, -s), (0.0, s, c))
    elif axis == 1:
        R = ((c, 0.0, s), (0.0, 1.0, 0.0), (-s, 0.0, c))
    else:
        R = ((c, -s, 0.0), (s, c, 0.0), (0.0, 0.0, 1.0))
    return Xf(R)


def mv(x, y, z): return Xf(t=(float(x), float(y), float(z)))


def chain(*xs):
    r = xs[0]
    for x in xs[1:]:
        r = r.then(x)
    return r


def place(c, rot_=None, xf=None, pre=None):
    X = pre if pre is not None else Xf()
    if rot_ is not None:
        X = X.then(rot_)
    X = X.then(Xf(t=(float(c[0]), float(c[1]), float(c[2]))))
    if xf is not None:
        X = X.then(xf)
    return X


def quat_axis(axis, a):
    q = [0.0, 0.0, 0.0, math.cos(a / 2)]
    q[axis] = math.sin(a / 2)
    return tuple(q)


def quat_R(q):
    x, y, z, w = q
    return ((1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w)),
            (2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w)),
            (2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y)))


# ----------------------------------------------------------------------------
# mesh builder
# ----------------------------------------------------------------------------
class MB(object):
    def __init__(self):
        self.P, self.N, self.U, self.T, self.I = [], [], [], [], []

    def vert(self, p, n, uv, t):
        i = len(self.P) // 3
        self.P.extend(p)
        self.N.extend(n)
        self.U.extend(uv)
        self.T.extend((t[0], t[1], t[2], 1.0))
        return i


def _ortho(t, n):
    d = vdot(t, n)
    t = (t[0] - n[0] * d, t[1] - n[1] * d, t[2] - n[2] * d)
    l = math.sqrt(vdot(t, t))
    if l < 1e-6:
        t = (1.0, 0.0, 0.0) if abs(n[0]) < 0.9 else (0.0, 0.0, 1.0)
        d = vdot(t, n)
        t = (t[0] - n[0] * d, t[1] - n[1] * d, t[2] - n[2] * d)
        l = math.sqrt(vdot(t, t)) or 1.0
    return (t[0] / l, t[1] / l, t[2] / l)


def _planar(p, n, s):
    ax, ay, az = abs(n[0]), abs(n[1]), abs(n[2])
    if ax >= ay and ax >= az:
        return (p[2] * s, -p[1] * s), (0.0, 0.0, 1.0)
    if ay >= az:
        return (p[0] * s, p[2] * s), (1.0, 0.0, 0.0)
    return (p[0] * s, -p[1] * s), (1.0, 0.0, 0.0)


def emit(mb, vs, X, s=2.0):
    """vs: list of (p, n, uv|None, t|None) in local space; fan-triangulated, winding auto-fixed."""
    pts = []
    for (p, n, uv, t) in vs:
        p = X.p(p)
        n = X.n(n)
        if uv is None:
            uv, t = _planar(p, n, s)
        else:
            t = X.d(t)
        pts.append((p, n, uv, _ortho(t, n)))
    g = vcross(vsub(pts[1][0], pts[0][0]), vsub(pts[2][0], pts[0][0]))
    ns = (sum(q[1][0] for q in pts), sum(q[1][1] for q in pts), sum(q[1][2] for q in pts))
    if vdot(g, ns) < 0:
        pts.reverse()
    ids = [mb.vert(q[0], q[1], q[2], q[3]) for q in pts]
    for k in range(1, len(ids) - 1):
        mb.I.extend((ids[0], ids[k], ids[k + 1]))


def flat(mb, pts, hint, X, s=2.0):
    n = vnorm(vcross(vsub(pts[1], pts[0]), vsub(pts[2], pts[0])))
    cx = sum(p[0] for p in pts) / len(pts) - hint[0]
    cy = sum(p[1] for p in pts) / len(pts) - hint[1]
    cz = sum(p[2] for p in pts) / len(pts) - hint[2]
    if vdot(n, (cx, cy, cz)) < 0:
        n = vneg(n)
    emit(mb, [(p, n, None, None) for p in pts], X, s)


def box(mb, c, h, bevel=0.0, rot_=None, xf=None, s=2.0):
    X = place(c, rot_, xf)
    H = (h[0], h[1], h[2])
    b = min(bevel, min(H) * 0.9)
    for a in range(3):
        for sg in (-1, 1):
            n = [0.0, 0.0, 0.0]
            n[a] = float(sg)
            b1, c1 = (a + 1) % 3, (a + 2) % 3
            pts = []
            for sb, sc in ((-1, -1), (1, -1), (1, 1), (-1, 1)):
                p = [0.0, 0.0, 0.0]
                p[a] = sg * H[a]
                p[b1] = sb * (H[b1] - b)
                p[c1] = sc * (H[c1] - b)
                pts.append((tuple(p), tuple(n), None, None))
            emit(mb, pts, X, s)
    if b > 0:
        for a, b1 in ((0, 1), (1, 2), (0, 2)):
            c1 = 3 - a - b1
            for sa in (-1, 1):
                for sb in (-1, 1):
                    n = [0.0, 0.0, 0.0]
                    n[a] = float(sa)
                    n[b1] = float(sb)
                    n = vnorm(tuple(n))
                    def PA(sc):
                        p = [0.0, 0.0, 0.0]
                        p[a] = sa * H[a]; p[b1] = sb * (H[b1] - b); p[c1] = sc * (H[c1] - b)
                        return tuple(p)
                    def PB(sc):
                        p = [0.0, 0.0, 0.0]
                        p[a] = sa * (H[a] - b); p[b1] = sb * H[b1]; p[c1] = sc * (H[c1] - b)
                        return tuple(p)
                    emit(mb, [(PA(-1), n, None, None), (PB(-1), n, None, None),
                              (PB(1), n, None, None), (PA(1), n, None, None)], X, s)
        for sx in (-1, 1):
            for sy in (-1, 1):
                for sz in (-1, 1):
                    n = vnorm((sx, sy, sz))
                    pts = [(sx * H[0], sy * (H[1] - b), sz * (H[2] - b)),
                           (sx * (H[0] - b), sy * H[1], sz * (H[2] - b)),
                           (sx * (H[0] - b), sy * (H[1] - b), sz * H[2])]
                    emit(mb, [(p, n, None, None) for p in pts], X, s)


AXR = {0: ((0.0, 1.0, 0.0), (1.0, 0.0, 0.0), (0.0, 0.0, 1.0)), 1: None,
       2: ((1.0, 0.0, 0.0), (0.0, 0.0, 1.0), (0.0, 1.0, 0.0))}


def cyl(mb, c, r, h, seg=16, axis=1, r2=None, caps=(True, True), rot_=None, xf=None, s=2.0):
    r2 = r if r2 is None else r2
    pre = Xf(AXR[axis]) if AXR[axis] else None
    X = place(c, rot_, xf, pre)
    hh = h / 2.0
    slope = (r - r2) / h if h else 0.0
    for i in range(seg):
        a0 = 2 * math.pi * i / seg
        a1 = 2 * math.pi * (i + 1) / seg
        vs = []
        for (a, y, rr) in ((a0, -hh, r), (a1, -hh, r), (a1, hh, r2), (a0, hh, r2)):
            ca, sa = math.cos(a), math.sin(a)
            vs.append(((ca * rr, y, sa * rr), vnorm((ca, slope, sa)), (a * r * s, y * s), (-sa, 0.0, ca)))
        emit(mb, vs, X, s)
        if caps[0] and r > 1e-6:
            emit(mb, [((0.0, -hh, 0.0), (0.0, -1.0, 0.0), None, None),
                      ((math.cos(a0) * r, -hh, math.sin(a0) * r), (0.0, -1.0, 0.0), None, None),
                      ((math.cos(a1) * r, -hh, math.sin(a1) * r), (0.0, -1.0, 0.0), None, None)], X, s)
        if caps[1] and r2 > 1e-6:
            emit(mb, [((0.0, hh, 0.0), (0.0, 1.0, 0.0), None, None),
                      ((math.cos(a0) * r2, hh, math.sin(a0) * r2), (0.0, 1.0, 0.0), None, None),
                      ((math.cos(a1) * r2, hh, math.sin(a1) * r2), (0.0, 1.0, 0.0), None, None)], X, s)


def sphere(mb, c, r, stacks=8, slices=14, hemi=False, sc=(1.0, 1.0, 1.0), rot_=None, xf=None, s=2.0):
    X = place(c, rot_, xf)
    top = math.pi / 2 if hemi else math.pi

    def P(i, j):
        ph = top * i / stacks
        th = 2 * math.pi * j / slices
        x = math.sin(ph) * math.cos(th)
        y = math.cos(ph)
        z = math.sin(ph) * math.sin(th)
        return ((x * r * sc[0], y * r * sc[1], z * r * sc[2]), vnorm((x / sc[0], y / sc[1], z / sc[2])),
                (th * r * s, ph * r * s), (-math.sin(th), 0.0, math.cos(th)))
    for i in range(stacks):
        for j in range(slices):
            q = [P(i, j), P(i, j + 1), P(i + 1, j + 1), P(i + 1, j)]
            if i == 0:
                del q[1]
            elif (not hemi) and i == stacks - 1:
                del q[2]
            emit(mb, q, X, s)
    if hemi:
        yb = 0.0
        for j in range(slices):
            a0 = 2 * math.pi * j / slices
            a1 = 2 * math.pi * (j + 1) / slices
            emit(mb, [((0.0, yb, 0.0), (0.0, -1.0, 0.0), None, None),
                      ((math.cos(a0) * r * sc[0], yb, math.sin(a0) * r * sc[2]), (0.0, -1.0, 0.0), None, None),
                      ((math.cos(a1) * r * sc[0], yb, math.sin(a1) * r * sc[2]), (0.0, -1.0, 0.0), None, None)], X, s)


def loft(mb, y0, hx0, hz0, y1, hx1, hz1, cx=0.0, cz=0.0, caps=(True, True), rot_=None, xf=None, s=2.0):
    X = place((0, 0, 0), rot_, xf)
    B = [(cx - hx0, y0, cz - hz0), (cx + hx0, y0, cz - hz0), (cx + hx0, y0, cz + hz0), (cx - hx0, y0, cz + hz0)]
    T = [(cx - hx1, y1, cz - hz1), (cx + hx1, y1, cz - hz1), (cx + hx1, y1, cz + hz1), (cx - hx1, y1, cz + hz1)]
    hint = (cx, (y0 + y1) / 2.0, cz)
    for i in range(4):
        j = (i + 1) % 4
        flat(mb, [B[i], B[j], T[j], T[i]], hint, X, s)
    if caps[0]:
        flat(mb, B, hint, X, s)
    if caps[1]:
        flat(mb, T, hint, X, s)


def wedge(mb, c, h, rot_=None, xf=None, s=2.0):
    """Ramp: full height at -z, sloping to the floor at +z."""
    X = place(c, rot_, xf)
    hx, hy, hz = h
    A = (-hx, -hy, -hz); B = (hx, -hy, -hz); C = (hx, hy, -hz); D = (-hx, hy, -hz)
    E = (-hx, -hy, hz); F = (hx, -hy, hz)
    hint = (0.0, -hy * 0.3, -hz * 0.3)
    for pts in ([A, B, F, E], [A, B, C, D], [D, C, F, E], [A, E, D], [B, F, C]):
        flat(mb, pts, hint, X, s)


def clip_poly(poly, xmin, xmax):
    for bound, is_min in ((xmin, True), (xmax, False)):
        out = []
        for i in range(len(poly)):
            a = poly[i]
            b = poly[(i + 1) % len(poly)]
            ina = (a[0] >= bound) if is_min else (a[0] <= bound)
            inb = (b[0] >= bound) if is_min else (b[0] <= bound)
            if ina:
                out.append(a)
            if ina != inb:
                t = (bound - a[0]) / (b[0] - a[0])
                out.append((bound, a[1] + t * (b[1] - a[1])))
        poly = out
        if not poly:
            break
    return poly


# ----------------------------------------------------------------------------
# scene graph + materials
# ----------------------------------------------------------------------------
class Node(object):
    def __init__(self, name, t=None, q=None, sc=None):
        self.name, self.t, self.q, self.sc = name, t, q, sc
        self.children = []
        self.meshes = {}
        self._i = 0

    def mb(self, mat):
        b = self.meshes.get(mat)
        if b is None:
            b = self.meshes[mat] = MB()
        return b

    def add(self, n):
        self.children.append(n)
        return n


class Model(object):
    def __init__(self, name):
        self.root = Node(name)
        self.cur = self.root

    def box(self, mat, c, h, **k): box(self.cur.mb(mat), c, h, **k)
    def cyl(self, mat, c, r, h, **k): cyl(self.cur.mb(mat), c, r, h, **k)
    def sph(self, mat, c, r, **k): sphere(self.cur.mb(mat), c, r, **k)
    def loft(self, mat, *a, **k): loft(self.cur.mb(mat), *a, **k)
    def wedge(self, mat, c, h, **k): wedge(self.cur.mb(mat), c, h, **k)

    def hazard(self, x0, x1, y0, y1, z, nst=8, nz=1, xf=None):
        """Yellow/black safety stripes on a z-facing plane (normal nz = +1/-1)."""
        X = place((0, 0, 0), None, xf)
        hint = (0.5 * (x0 + x1), 0.5 * (y0 + y1), z - nz)
        flat(self.cur.mb('hazard_y'), [(x0, y0, z), (x1, y0, z), (x1, y1, z), (x0, y1, z)], hint, X)
        w = (x1 - x0) / float(nst)
        sl = (y1 - y0)
        zz = z + 0.0007 * nz
        for i in range(0, nst + 1, 2):
            xa = x0 + (i - 1) * w
            poly = clip_poly([(xa, y0), (xa + w, y0), (xa + w + sl, y1), (xa + sl, y1)], x0, x1)
            if len(poly) >= 3:
                flat(self.cur.mb('hazard_k'), [(p[0], p[1], zz) for p in poly], hint, X)


def M(base, metal=0.0, rough=0.6, emis=None, tex=False, blend=False, double=False):
    return {'base': base, 'metal': metal, 'rough': rough, 'emis': emis, 'tex': tex, 'blend': blend, 'double': double}


BASE_MATS = {
    'chassis': M((0.8, 0.8, 0.8, 1), 1.0, 1.0, tex=True),
    'accent': M((0.95, 0.72, 0.1, 1), 1.0, 1.0, tex=True),
    'steel': M((0.66, 0.68, 0.72, 1), 1.0, 1.0, tex=True),
    'dark': M((0.1, 0.105, 0.115, 1), 0.9, 1.0, tex=True),
    'rubber': M((0.03, 0.03, 0.035, 1), 0.0, 0.92),
    'hazard_y': M((0.95, 0.74, 0.07, 1), 0.0, 0.45),
    'hazard_k': M((0.025, 0.025, 0.028, 1), 0.0, 0.5),
    'glow_green': M((0.02, 0.06, 0.03, 1), 0.0, 0.3, emis=(0.15, 1.0, 0.35)),
    'glow_red': M((0.07, 0.015, 0.01, 1), 0.0, 0.3, emis=(1.0, 0.1, 0.06)),
    'glow_blue': M((0.02, 0.04, 0.08, 1), 0.0, 0.3, emis=(0.2, 0.55, 1.0)),
    'glow_amber': M((0.08, 0.04, 0.0, 1), 0.0, 0.3, emis=(1.0, 0.5, 0.04)),
    'screen': M((0.01, 0.03, 0.03, 1), 0.0, 0.2, emis=(0.1, 0.85, 0.65)),
    'glass': M((0.55, 0.75, 0.85, 0.28), 0.0, 0.05, blend=True, double=True),
    'copper': M((0.88, 0.46, 0.27, 1), 1.0, 0.33),
    'ceramic': M((0.82, 0.8, 0.73, 1), 0.0, 0.25),
    'wood': M((0.36, 0.23, 0.13, 1), 0.0, 0.88),
    'film': M((0.86, 0.89, 0.92, 1), 0.0, 0.3),
    'solar': M((0.035, 0.07, 0.2, 1), 0.7, 0.18),
    'vest': M((1.0, 0.42, 0.02, 1), 0.0, 0.6),
    'overall': M((0.1, 0.16, 0.32, 1), 0.0, 0.75),
    'skin': M((0.78, 0.58, 0.45, 1), 0.0, 0.7),
    'helmet': M((0.96, 0.8, 0.08, 1), 0.0, 0.35),
    'reflect': M((0.8, 0.82, 0.8, 1), 0.6, 0.3, emis=(0.12, 0.12, 0.1)),
    'lamp_green': M((0.02, 0.07, 0.03, 1), 0.0, 0.25, emis=(0.2, 1.0, 0.4)),
    'lamp_amber': M((0.08, 0.04, 0.0, 1), 0.0, 0.25, emis=(0.35, 0.18, 0.0)),
    'lamp_red': M((0.08, 0.01, 0.01, 1), 0.0, 0.25, emis=(0.3, 0.03, 0.02)),
}


def mats_for(tint):
    m = dict(BASE_MATS)
    m['chassis'] = dict(BASE_MATS['chassis'], base=(tint[0], tint[1], tint[2], 1))
    return m


# ----------------------------------------------------------------------------
# GLB writer
# ----------------------------------------------------------------------------
def _fb(vals, code='f'):
    a = array(code, vals)
    if sys.byteorder == 'big':
        a.byteswap()
    return a.tobytes()


class Bin(object):
    def __init__(self):
        self.b = bytearray()
        self.views = []
        self.acc = []

    def view(self, data, target=None):
        while len(self.b) % 4:
            self.b.append(0)
        v = {'buffer': 0, 'byteOffset': len(self.b), 'byteLength': len(data)}
        self.b.extend(data)
        if target:
            v['target'] = target
        self.views.append(v)
        return len(self.views) - 1

    def accessor(self, vi, ctype, count, typ, mn=None, mx=None):
        a = {'bufferView': vi, 'componentType': ctype, 'count': count, 'type': typ}
        if mn is not None:
            a['min'], a['max'] = mn, mx
        self.acc.append(a)
        return len(self.acc) - 1


def node_xf(n):
    R = quat_R(n.q) if n.q else ((1.0, 0.0, 0.0), (0.0, 1.0, 0.0), (0.0, 0.0, 1.0))
    sc = n.sc or (1.0, 1.0, 1.0)
    R = tuple(tuple(R[i][j] * sc[j] for j in range(3)) for i in range(3))
    return Xf(R, tuple(n.t) if n.t else (0.0, 0.0, 0.0))


def bounds(n, parent=None, acc=None):
    if acc is None:
        acc = [[1e9, 1e9, 1e9], [-1e9, -1e9, -1e9]]
    W = node_xf(n) if parent is None else node_xf(n).then(parent)
    for mb in n.meshes.values():
        P = mb.P
        for i in range(0, len(P), 3):
            p = W.p((P[i], P[i + 1], P[i + 2]))
            for k in range(3):
                if p[k] < acc[0][k]: acc[0][k] = p[k]
                if p[k] > acc[1][k]: acc[1][k] = p[k]
    for ch in n.children:
        bounds(ch, W, acc)
    return acc


def build_glb(root, mats, tex=None, fit_h=None):
    """tex: (albedo_png, normal_png, orm_png) bytes or None.  Returns (glb_bytes, geometry_bytes)."""
    if fit_h:
        mn, mx = bounds(root)
        s = fit_h / (mx[1] - mn[1])
        top = Node('scene_root', t=(0.0, -mn[1] * s, 0.0), sc=(s, s, s))
        top.children.append(root)
        root = top
    nodes = []

    def walk(n):
        n._i = len(nodes)
        nodes.append(n)
        for c in n.children:
            walk(c)
    walk(root)
    used = []
    for n in nodes:
        for name in sorted(n.meshes):
            if n.meshes[name].I and name not in used:
                used.append(name)
    B = Bin()
    images, textures = [], []
    if tex:
        for png in tex:
            images.append({'bufferView': B.view(png), 'mimeType': 'image/png'})
        textures = [{'sampler': 0, 'source': i} for i in range(3)]
    img_bytes = sum(len(t) for t in tex) if tex else 0
    materials = []
    for name in used:
        sp = mats[name]
        pbr = {'baseColorFactor': list(sp['base']), 'metallicFactor': sp['metal'], 'roughnessFactor': sp['rough']}
        mj = {'name': name, 'pbrMetallicRoughness': pbr}
        if sp['tex'] and tex:
            pbr['baseColorTexture'] = {'index': 0}
            pbr['metallicRoughnessTexture'] = {'index': 2}
            mj['normalTexture'] = {'index': 1, 'scale': 1.0}
            mj['occlusionTexture'] = {'index': 2, 'strength': 0.85}
        if sp['emis']:
            mj['emissiveFactor'] = list(sp['emis'])
        if sp['blend']:
            mj['alphaMode'] = 'BLEND'
        if sp['double']:
            mj['doubleSided'] = True
        materials.append(mj)
    meshes, njson = [], []
    for n in nodes:
        nj = {'name': n.name}
        prims = []
        for name in sorted(n.meshes):
            mb = n.meshes[name]
            if not mb.I:
                continue
            nv = len(mb.P) // 3
            P = mb.P
            mn = [min(P[0::3]), min(P[1::3]), min(P[2::3])]
            mx = [max(P[0::3]), max(P[1::3]), max(P[2::3])]
            at = {'POSITION': B.accessor(B.view(_fb(P), 34962), 5126, nv, 'VEC3', mn, mx),
                  'NORMAL': B.accessor(B.view(_fb(mb.N), 34962), 5126, nv, 'VEC3'),
                  'TEXCOORD_0': B.accessor(B.view(_fb(mb.U), 34962), 5126, nv, 'VEC2')}
            if mats[name]['tex'] and tex:
                at['TANGENT'] = B.accessor(B.view(_fb(mb.T), 34962), 5126, nv, 'VEC4')
            if nv < 65535:
                ia = B.accessor(B.view(_fb(mb.I, 'H'), 34963), 5123, len(mb.I), 'SCALAR')
            else:
                ia = B.accessor(B.view(_fb(mb.I, 'I'), 34963), 5125, len(mb.I), 'SCALAR')
            prims.append({'attributes': at, 'indices': ia, 'material': used.index(name), 'mode': 4})
        if prims:
            meshes.append({'name': n.name + '_mesh', 'primitives': prims})
            nj['mesh'] = len(meshes) - 1
        if n.t is not None: nj['translation'] = [float(v) for v in n.t]
        if n.q is not None: nj['rotation'] = [float(v) for v in n.q]
        if n.sc is not None: nj['scale'] = [float(v) for v in n.sc]
        if n.children: nj['children'] = [c._i for c in n.children]
        njson.append(nj)
    while len(B.b) % 4:
        B.b.append(0)
    js = {'asset': {'version': '2.0', 'generator': 'Endfield Factory Sim V4 asset generator'},
          'scene': 0, 'scenes': [{'nodes': [0]}], 'nodes': njson, 'meshes': meshes, 'materials': materials,
          'accessors': B.acc, 'bufferViews': B.views, 'buffers': [{'byteLength': len(B.b)}]}
    if tex:
        js['images'] = images
        js['textures'] = textures
        js['samplers'] = [{'magFilter': 9729, 'minFilter': 9987, 'wrapS': 10497, 'wrapT': 10497}]
    jb = json.dumps(js, separators=(',', ':')).encode('utf-8')
    jb += b' ' * ((4 - len(jb) % 4) % 4)
    bb = bytes(B.b)
    total = 12 + 8 + len(jb) + 8 + len(bb)
    out = struct.pack('<III', 0x46546C67, 2, total)
    out += struct.pack('<II', len(jb), 0x4E4F534A) + jb
    out += struct.pack('<II', len(bb), 0x004E4942) + bb
    return out, len(bb) - img_bytes, bounds(root)


# ----------------------------------------------------------------------------
# PNG writer + texture synthesis (pure python, C-speed bytes.translate tricks)
# ----------------------------------------------------------------------------
def _chunk(tag, data):
    return struct.pack('>I', len(data)) + tag + data + struct.pack('>I', zlib.crc32(tag + data) & 0xffffffff)


def png_bytes(w, h, rows, level=6):
    """8-bit RGB PNG from an iterable of w*3-byte rows."""
    co = zlib.compressobj(level)
    parts = []
    for r in rows:
        d = co.compress(b'\x00' + r)
        if d:
            parts.append(d)
    parts.append(co.flush())
    return b''.join([b'\x89PNG\r\n\x1a\n', _chunk(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 2, 0, 0, 0)),
                     _chunk(b'IDAT', b''.join(parts)), _chunk(b'IEND', b'')])


_trng = random.Random(1337)
_TT = {}


def ntable(base, amp):
    base = int(max(0, min(255, base)))
    amp = int(amp)
    k = (base, amp)
    t = _TT.get(k)
    if t is None:
        t = bytes(max(0, min(255, base + ((i * (2 * amp + 1)) >> 8) - amp)) for i in range(256))
        _TT[k] = t
    return t


def render_pass(W, H, sample, breaks_fn):
    for y in range(H):
        bs = breaks_fn(y)
        nz = _trng.getrandbits(8 * W).to_bytes(W, 'little')
        pr, pg, pb = bytearray(W), bytearray(W), bytearray(W)
        for i in range(len(bs) - 1):
            x0, x1 = bs[i], bs[i + 1]
            if x1 <= x0:
                continue
            c = sample((x0 + x1) >> 1, y)
            seg = nz[x0:x1]
            pr[x0:x1] = seg.translate(ntable(c[0], c[3]))
            pg[x0:x1] = seg.translate(ntable(c[1], c[4]))
            pb[x0:x1] = seg.translate(ntable(c[2], c[5]))
        row = bytearray(3 * W)
        row[0::3] = pr
        row[1::3] = pg
        row[2::3] = pb
        yield bytes(row)


# ---- 2048 industrial floor ---------------------------------------------------
FW, CELL, GR, BAND, PER = 2048, 256, 6, 44, 22
_lr = random.Random(99)
LAT = [[_lr.randint(-16, 16) for _ in range(16)] for _ in range(16)]
_sr = random.Random(5)
STAINS = [(_sr.randint(100, 1950), _sr.randint(100, 1950), _sr.randint(30, 90)) for _ in range(16)]
_rowst = [None, []]


def mottle(x, y):
    gx, gy = x / 128.0, y / 128.0
    ix, iy = int(gx), int(gy)
    fx, fy = gx - ix, gy - iy
    fx, fy = fx * fx * (3 - 2 * fx), fy * fy * (3 - 2 * fy)
    a, b = LAT[iy % 16][ix % 16], LAT[iy % 16][(ix + 1) % 16]
    c, d = LAT[(iy + 1) % 16][ix % 16], LAT[(iy + 1) % 16][(ix + 1) % 16]
    return a + (b - a) * fx + (c - a) * fy + (a - b - c + d) * fx * fy


def _edge(m):
    if m < 2: return 1
    if m < GR - 2: return 0
    if m < GR: return -1
    return 0


def classify(x, y):
    if x < BAND or x >= FW - BAND or y < BAND or y >= FW - BAND:
        return ('hz_y' if ((x + y) // PER) % 2 == 0 else 'hz_k'), 0
    if 1020 <= x < 1028 or 1020 <= y < 1028:
        return 'lane', 0
    dx = (x + CELL // 2) % CELL - CELL // 2
    dy = (y + CELL // 2) % CELL - CELL // 2
    if abs(dx) < 17 and abs(dy) < 17:
        return ('plate_edge' if (abs(dx) >= 14 or abs(dy) >= 14) else 'plate'), 0
    mx, my = x % CELL, y % CELL
    if mx < GR or my < GR:
        return 'grout', (_edge(mx), _edge(my))
    if _rowst[0] != y:
        _rowst[0] = y
        _rowst[1] = [s for s in STAINS if abs(y - s[1]) < s[2]]
    for cx, cy, r in _rowst[1]:
        d2 = (x - cx) ** 2 + (y - cy) ** 2
        if d2 < (r * 0.6) ** 2:
            return 'stain_in', 0
        if d2 < r * r:
            return 'stain_out', 0
    return 'tile', ((x // CELL) * 7 + (y // CELL) * 13) % 11


def floor_breaks(y):
    bs = set(range(0, FW, 16))
    for gx in range(0, FW, CELL):
        bs.update((gx, gx + 2, gx + GR - 2, gx + GR))
    ranges = [(0, FW)] if (y < BAND or y >= FW - BAND) else [(0, BAND), (FW - BAND, FW)]
    for a, b in ranges:
        k = (a + y) // PER + 1
        while k * PER - y < b:
            x = k * PER - y
            if x > a:
                bs.add(x)
            k += 1
    bs.update((1020, 1028))
    for gx in range(0, FW + 1, CELL):
        for d in (-17, -14, 14, 17):
            if 0 < gx + d < FW:
                bs.add(gx + d)
    for cx, cy, r in STAINS:
        dy = abs(y - cy)
        for rr in (r, r * 0.6):
            if dy < rr:
                h = int(math.sqrt(rr * rr - dy * dy))
                bs.add(max(0, cx - h)); bs.add(min(FW, cx + h))
    bs.add(0); bs.add(FW)
    return sorted(bs)


def floor_albedo(x, y):
    t, e = classify(x, y)
    if t == 'tile':
        g = 113 + e + mottle(x, y)
        return (g + 5, g + 3, g - 3, 8, 8, 8)
    return {'grout': (44, 43, 42, 5, 5, 5), 'hz_y': (232, 184, 22, 6, 6, 5), 'hz_k': (30, 30, 32, 5, 5, 5),
            'lane': (205, 165, 32, 16, 16, 12), 'plate': (150, 153, 158, 7, 7, 7), 'plate_edge': (78, 80, 84, 5, 5, 5),
            'stain_in': (60, 58, 56, 10, 10, 10), 'stain_out': (86, 84, 80, 9, 9, 9)}[t]


def floor_normal(x, y):
    t, e = classify(x, y)
    if t == 'grout':
        return (128 + 60 * e[0], 128 + 60 * e[1], 225, 10, 10, 12)
    return {'tile': (128, 128, 250, 10, 10, 5), 'hz_y': (128, 128, 252, 3, 3, 2), 'hz_k': (128, 128, 252, 3, 3, 2),
            'lane': (128, 128, 248, 8, 8, 4), 'plate': (128, 128, 252, 3, 3, 2), 'plate_edge': (128, 128, 240, 25, 25, 10),
            'stain_in': (128, 128, 252, 4, 4, 2), 'stain_out': (128, 128, 252, 4, 4, 2)}[t]


def floor_rough(x, y):
    t, e = classify(x, y)
    v, a = {'tile': (205, 14), 'grout': (238, 8), 'hz_y': (150, 8), 'hz_k': (150, 8), 'lane': (190, 25),
            'plate': (105, 6), 'plate_edge': (140, 10), 'stain_in': (70, 6), 'stain_out': (100, 8)}[t]
    return (v, v, v, a, a, a)


# ---- per-model panel textures (albedo / normal / occlusion-roughness-metal) ---
def panel_textures(r, seed):
    rng = random.Random(seed)
    P = max(32, r // 4)
    SEAM = max(2, r // 170)
    rs = max(2, r // 128)
    rv = max(6, P // 8)
    J = [rng.randint(-6, 6) for _ in range(r)]

    def breaks(y):
        bs = {0, r}
        for gx in range(0, r, P):
            bs.update((gx, gx + SEAM, gx + SEAM // 2))
            for c in (gx + rv, gx + P - rv):
                bs.update((max(0, c - rs), min(r, c + rs)))
        return sorted(bs)

    def kind(x, y):
        mx, my = x % P, y % P
        if mx < SEAM or my < SEAM:
            tx = 1 if mx < SEAM / 2.0 else -1
            ty = 1 if my < SEAM / 2.0 else -1
            return 'seam', (tx if mx < SEAM else 0, ty if my < SEAM else 0)
        if (abs(mx - rv) < rs or abs(mx - (P - rv)) < rs) and (abs(my - rv) < rs or abs(my - (P - rv)) < rs):
            return 'rivet', 0
        return 'panel', 0

    def alb(x, y):
        k, e = kind(x, y)
        if k == 'seam': return (120, 120, 124, 6, 6, 6)
        if k == 'rivet': return (230, 230, 235, 5, 5, 5)
        g = 205 + J[y]
        return (g, g, g + 3, 9, 9, 9)

    def nrm(x, y):
        k, e = kind(x, y)
        if k == 'seam': return (128 + 55 * e[0], 128 + 55 * e[1], 225, 8, 8, 10)
        return (128, 128, 250 if k == 'panel' else 255, 7 if k == 'panel' else 3, 7 if k == 'panel' else 3, 3)

    def orm(x, y):
        k, e = kind(x, y)
        if k == 'seam': return (140, 195, 200, 6, 8, 8)
        if k == 'rivet': return (255, 90, 255, 2, 6, 2)
        return (255, 125 + J[y] // 2, 255, 2, 10, 3)

    return tuple(png_bytes(r, r, render_pass(r, r, fn, breaks), 6) for fn in (alb, nrm, orm))


# ----------------------------------------------------------------------------
# audio synthesis (pure python, C-speed map/operator/array pipelines)
# ----------------------------------------------------------------------------
SR = 44100
_ar = random.Random(20260610)


def _wn(n):
    a = array('b')
    a.frombytes(_ar.getrandbits(8 * n).to_bytes(n, 'little'))
    return a


def igen(n): return array('i', _wn(n))
def zeros(n): return array('i', [0]) * n


def scl(x, g):
    gi = int(g * 4096)
    if gi == 4096:
        return x
    return array('i', map(rshift, map(mul, x, repeat(gi)), repeat(12)))


def peak(x): return max(max(x), -min(x)) or 1


def norm(x, amp):
    g = (int(amp) << 14) // peak(x)
    return array('i', map(rshift, map(mul, x, repeat(g)), repeat(14)))


def lp(x, k):
    w = 1 << k
    S = array('q', [0])
    S.extend(accumulate(x))
    return array('i', map(rshift, map(sub, S[w:], S), repeat(k)))


def rumble(n, k, passes, amp):
    x = igen(n + passes * ((1 << k) - 1) + 8)
    for _ in range(passes):
        x = lp(x, k)
    return norm(x[:n], amp)


def bright(n, amp, k=3):
    x = igen(n + (1 << k) + 4)
    y = lp(x, k)
    z = array('i', map(sub, x[:n], y[:n]))
    return norm(z, amp)


def pwave(P, partials, amp):
    v = [0.0] * P
    for h, a, ph in partials:
        w = 2 * math.pi * h / P
        for i in range(P):
            v[i] += a * math.sin(w * i + ph)
    m = max(abs(q) for q in v) or 1.0
    return array('i', [int(q / m * amp) for q in v])


def tile(p, n): return (p * (n // len(p) + 1))[:n]
def rotl(x, s): return x[s:] + x[:s]


def envfn(n, fn, step=64):
    e = array('i')
    for i in range(0, n, step):
        e.extend(array('i', [max(0, int(fn(i / float(SR)) * 256))]) * step)
    del e[n:]
    return e


def apply_env(x, e): return array('i', map(rshift, map(mul, x, e), repeat(8)))


def mixin(dst, src, off=0, wrap=True):
    n, m = len(dst), len(src)
    if wrap:
        off %= n
    elif off >= n:
        return
    if off + m <= n:
        dst[off:off + m] = array('i', map(add, dst[off:off + m], src))
    elif wrap:
        k = n - off
        dst[off:] = array('i', map(add, dst[off:], src[:k]))
        rem = min(m - k, n)
        dst[:rem] = array('i', map(add, dst[:rem], src[k:k + rem]))
    else:
        k = n - off
        dst[off:] = array('i', map(add, dst[off:], src[:k]))


def loopify(sig, n, x):
    up = array('i', [int(math.sin(math.pi / 2 * i / x) * 256) for i in range(x)])
    dn = array('i', [int(math.cos(math.pi / 2 * i / x) * 256) for i in range(x)])
    head = array('i', map(add, apply_env(sig[:x], up), apply_env(sig[n:n + x], dn)))
    return head + sig[x:n]


class St(object):
    def __init__(self, n, wrap=True):
        self.n, self.wrap = n, wrap
        self.L, self.R = zeros(n), zeros(n)

    def add(self, sig, pan=0.0, g=1.0, off=0):
        a = (pan + 1) * math.pi / 4
        mixin(self.L, scl(sig, math.cos(a) * g), off, self.wrap)
        mixin(self.R, scl(sig, math.sin(a) * g), off, self.wrap)


def thump(f0, f1, dur, amp, decay):
    n = int(dur * SR)
    out = [0] * n
    ph = 0.0
    for i in range(n):
        t = i / float(SR)
        ph += 2 * math.pi * (f1 + (f0 - f1) * math.exp(-t * 18)) / SR
        out[i] = int(amp * math.sin(ph) * math.exp(-t * decay))
    return array('i', out)


def ring(parts, dur, amp):
    n = int(dur * SR)
    out = [0.0] * n
    for f, a, d in parts:
        w = 2 * math.pi * f / SR
        dm = math.exp(-d / SR)
        q = a
        for i in range(n):
            out[i] += q * math.sin(w * i)
            q *= dm
    m = max(abs(v) for v in out) or 1.0
    return array('i', [int(v / m * amp) for v in out])


def sweep(f0, f1, dur, amp, parts=((1, 1.0),)):
    n = int(dur * SR)
    tot = sum(a for h, a in parts)
    out = [0] * n
    ph = 0.0
    for i in range(n):
        ph += 2 * math.pi * (f0 + (f1 - f0) * i / n) / SR
        v = 0.0
        for h, a in parts:
            v += a * math.sin(h * ph)
        out[i] = int(v / tot * amp * math.sin(math.pi * i / n))
    return array('i', out)


def burst(dur, amp, atk=0.004, decay=8.0, k=3):
    n = int(dur * SR)
    return apply_env(bright(n, amp, k), envfn(n, lambda t: min(1.0, t / atk) * math.exp(-t * decay), 16))


def write_wav(path, L, R, headroom=0.88):
    pk = max(peak(L), peak(R))
    g = int(headroom * 32767 * (1 << 14)) // pk
    st = array('h', bytes(4 * len(L)))
    st[0::2] = array('h', map(rshift, map(mul, L, repeat(g)), repeat(14)))
    st[1::2] = array('h', map(rshift, map(mul, R, repeat(g)), repeat(14)))
    if sys.byteorder == 'big':
        st.byteswap()
    tmp = path + '.tmp'
    w = wave.open(tmp, 'wb')
    w.setnchannels(2); w.setsampwidth(2); w.setframerate(SR)
    w.writeframes(st.tobytes())
    w.close()
    os.replace(tmp, path)


def make_ambient():
    N, X = 90 * SR, SR // 2
    S = St(N)
    for ch in (0, 1):
        ph = ch * 1.7
        sub_ = loopify(rumble(N + X, 9, 2, 9000), N, X)
        mid = loopify(rumble(N + X, 6, 3, 5500), N, X)
        e1 = envfn(N, lambda t: 0.8 + 0.2 * math.sin(2 * math.pi * t / 30 + ph), 512)
        e2 = envfn(N, lambda t: 0.65 + 0.35 * math.sin(2 * math.pi * t / 18 + ph + 1), 512)
        tgt = S.L if ch == 0 else S.R
        mixin(tgt, apply_env(sub_, e1))
        mixin(tgt, apply_env(mid, e2))
        log('  ambient rumble ch', ch)
    hum = tile(pwave(882, [(1, 1, 0), (2, .55, 1.1), (3, .35, .3), (4, .2, 2), (6, .12, .5)], 2600), N)
    drone = tile(pwave(1225, [(1, 1, 0), (2, .4, .8), (3, .2, 1.5)], 2200), N)
    buzz = tile(pwave(441, [(1, 1, 0), (3, .5, .7), (5, .3, 1.2)], 700), N)
    for a in (hum, drone, buzz):
        mixin(S.L, a)
    mixin(S.R, rotl(hum, 110)); mixin(S.R, rotl(drone, 300)); mixin(S.R, rotl(buzz, 57))
    ev = random.Random(7)
    thumps = [thump(95, 42, .45, 9000, 7), thump(80, 38, .5, 8500, 6.5), thump(110, 50, .4, 9000, 8)]
    for k in range(60):
        S.add(thumps[k % 3], ev.uniform(-.7, .7), ev.uniform(.45, 1.0), int((k * 1.5 + ev.uniform(-.04, .04)) * SR))
    hiss = [burst(.7, 5000, .01, 5), burst(1.1, 4500, .02, 3.5), burst(.5, 5500, .006, 7)]
    for k in range(14):
        S.add(hiss[k % 3], ev.uniform(-.9, .9), ev.uniform(.5, .9), int(ev.uniform(3, 87) * SR))
    clanks = [ring([(420, 1, 6), (1130, .6, 8), (1890, .4, 9), (3210, .25, 12)], .9, 6000),
              ring([(610, 1, 7), (1470, .55, 9), (2630, .35, 11)], .8, 6000),
              ring([(330, 1, 5), (940, .7, 7), (2210, .3, 10), (3890, .2, 13)], 1.0, 6000),
              ring([(760, 1, 8), (1710, .5, 10), (2960, .3, 12)], .7, 6000)]
    for k in range(18):
        S.add(clanks[k % 4], ev.uniform(-.9, .9), ev.uniform(.2, .45), int(ev.uniform(2, 88) * SR))
    return S.L, S.R


def make_heavy():
    N, X = 40 * SR, SR // 2
    S = St(N)
    for ch in (0, 1):
        r_ = loopify(rumble(N + X, 8, 2, 11000), N, X)
        r_ = apply_env(r_, envfn(N, lambda t: 0.8 + 0.2 * math.sin(2 * math.pi * t / 10 + ch), 256))
        mixin(S.L if ch == 0 else S.R, r_)
        log('  heavy rumble ch', ch)
    motor = tile(pwave(882, [(1, 1, 0), (2, .8, .5), (3, .6, 1.4), (4, .45, .2), (5, .3, 1), (6, .25, 2), (8, .18, .4)], 4200), N)
    engine = tile(pwave(3528, [(h, 1.0 / h ** 0.7, h * 0.37) for h in range(1, 13)], 7000), N)
    whine = tile(pwave(147, [(1, 1, 0), (2, .5, .6), (3, .3, 1.2)], 1100), N)
    for a in (motor, engine, whine):
        mixin(S.L, a)
    mixin(S.R, rotl(motor, 200)); mixin(S.R, rotl(engine, 900)); mixin(S.R, rotl(whine, 40))
    imp = []
    for v in range(3):
        base = zeros(int(.95 * SR))
        mixin(base, thump(90 + v * 8, 36, .8, 16000, 5.5), 0, False)
        mixin(base, burst(.09, 9000, .001, 40), 0, False)
        mixin(base, ring([(170 + v * 20, 1, 6), (310 + v * 15, .7, 7), (560, .5, 9), (1210, .3, 12)], .9, 6000), 0, False)
        mixin(base, burst(.5, 2500, .01, 5), int(.05 * SR), False)
        imp.append(base)
    ev = random.Random(11)
    for k in range(25):
        S.add(imp[k % 3], ev.uniform(-.25, .25), ev.uniform(.85, 1.0), int(k * 1.6 * SR))
    for k in range(8):
        S.add(sweep(400, 900, .8, 1500, ((1, 1), (2, .3))), ev.uniform(-.8, .8), ev.uniform(.5, 1), int(ev.uniform(1, 38) * SR))
    return S.L, S.R


def make_light():
    N, X = 40 * SR, SR // 2
    S = St(N)
    m1 = tile(pwave(147, [(1, 1, 0), (2, .4, .5), (3, .3, 1.1), (5, .15, 2)], 3500), N)
    m2 = tile(pwave(140, [(1, 1, 0), (2, .35, .9), (3, .25, .2)], 3000), N)
    m3 = tile(pwave(98, [(1, 1, 0), (2, .3, .3), (4, .2, 1)], 1500), N)
    clk = [0.0] * 2450
    for i in range(300):
        clk[i] = math.exp(-i / 40.0) * math.sin(i * 0.9) * 2500
    tick1 = tile(array('i', [int(v) for v in clk]), N)
    tick2 = tile(array('i', [int(v * .6) for v in clk[:1225]] + [0] * 2450), N)
    for a in (m1, m2, m3, tick1, tick2):
        mixin(S.L, a)
    for a, s_ in ((m1, 31), (m2, 77), (m3, 11), (tick1, 600), (tick2, 1000)):
        mixin(S.R, rotl(a, s_))
    for ch in (0, 1):
        hs = loopify(bright(N + X, 1800, 3), N, X)
        mixin(S.L if ch == 0 else S.R, hs)
        log('  light hiss ch', ch)
    ev = random.Random(13)
    chirps = [sweep(600, 1500, .12, 3000), sweep(1400, 700, .15, 2800), sweep(900, 1800, .1, 2600)]
    clacks = [ring([(1800, 1, 60), (2900, .6, 70)], .12, 5000), ring([(2300, 1, 55), (3600, .5, 75)], .12, 5000)]
    for k in range(40):
        S.add(chirps[k % 3], ev.uniform(-.9, .9), ev.uniform(.4, .9), int(ev.uniform(0.5, 39) * SR))
    for k in range(30):
        S.add(clacks[k % 2], ev.uniform(-.9, .9), ev.uniform(.3, .8), int(ev.uniform(0.5, 39) * SR))
    return S.L, S.R


def make_alarm():
    N = 10 * SR
    S = St(N, wrap=False)
    parts = [(1, 1, 0), (3, .33, 0), (5, .2, 0), (7, .14, 0), (9, .11, 0)]
    th, tl = pwave(50, parts, 12000), pwave(63, parts, 12000)
    beat = int(.4 * SR)
    env = envfn(beat, lambda t: min(1.0, t / .01) * min(1.0, (.4 - t) / .02), 8)
    for k in range(25):
        seg = apply_env(tile(th if k % 2 == 0 else tl, beat), env)
        pan = -.5 if k % 2 == 0 else .5
        S.add(seg, pan, 1.0, k * beat)
        S.add(seg, -pan, .35, k * beat + int(.13 * SR))
    under = apply_env(tile(pwave(441, [(1, 1, 0), (2, .4, .5), (3, .2, 1)], 3000), N),
                      envfn(N, lambda t: 0.5 + 0.5 * abs(math.sin(math.pi * t * 2.5)), 64))
    S.add(under, 0.0, 1.0, 0)
    S.add(thump(120, 45, .6, 14000, 6), 0.0, 1.0, 0)
    fade = envfn(N, lambda t: min(1.0, (10 - t) / 0.6), 256)
    S.L, S.R = apply_env(S.L, fade), apply_env(S.R, fade)
    return S.L, S.R


def make_ui():
    N = 3 * SR
    S = St(N, wrap=False)
    S.add(thump(140, 60, .3, 14000, 14), 0.0, 1.0, 0)
    S.add(burst(.05, 9000, .001, 60), 0.0, .8, 0)
    S.add(sweep(220, 880, .4, 9000, ((1, 1), (2, .4), (3, .2))), 0.0, 1.0, int(.05 * SR))
    S.add(ring([(2400, 1, 60), (3700, .6, 70)], .08, 8000), 0.2, 1.0, int(.45 * SR))
    S.add(ring([(660, 1, 3.2), (1320, .45, 4), (1980, .2, 5)], 1.4, 9000), -.3, 1.0, int(.55 * SR))
    S.add(ring([(990, 1, 3), (1980, .4, 4)], 1.4, 8000), .3, 1.0, int(.7 * SR))
    return S.L, S.R


# ----------------------------------------------------------------------------
# machine models  (Y-up, tile = 1x1 centred on origin, floor y=0, front = +Z)
# ----------------------------------------------------------------------------
def plinth(m, hx=.46, hz=.46):
    m.box('dark', (0, .025, 0), (hx, .025, hz), bevel=.012)
    for sx in (-1, 1):
        for sz in (-1, 1):
            m.cyl('steel', (sx * (hx - .045), .054, sz * (hz - .045)), .016, .01, seg=6)
    m.hazard(-hx + .1, hx - .1, .012, .038, hz + .0006, nst=14)


def belt_section(m, cx, cz, L, W, fast=False, yaw=0.0, chev=True):
    X = chain(rot(1, yaw), mv(cx, 0, cz))
    m.box('chassis', (0, .11, 0), (.02, .06, L / 2), bevel=.006, xf=chain(mv(-(W / 2 + .02), 0, 0), X))
    m.box('chassis', (0, .11, 0), (.02, .06, L / 2), bevel=.006, xf=chain(mv((W / 2 + .02), 0, 0), X))
    m.box('rubber', (0, .115, 0), (W / 2, .018, L / 2), xf=X)
    m.box('dark', (0, .08, 0), (W / 2, .03, L / 2 - .02), xf=X)
    n = max(3, int(L / .12))
    for i in range(n):
        z = -L / 2 + L * (i + .5) / n
        m.cyl('steel', (0, .125, z), .028, W, seg=10, axis=0, xf=X)
    for sz in (-1, 1):
        m.cyl('steel', (0, .125, sz * (L / 2 - .02)), .04, W + .01, seg=12, axis=0, xf=X)
    if chev:
        mat = 'glow_amber' if fast else 'hazard_y'
        rows = (-.28, -.05, .18) if L > .6 else (-.04,)
        if fast and L > .6:
            rows = (-.32, -.16, -.0, .16, .32)
        for z in rows:
            for sgn in (-1, 1):
                m.box(mat, (sgn * .05, .1355, z - .035), (.062, .002, .012), rot_=rot(1, sgn * .61), xf=X)
    for sz in (-1, 1):
        for sx in (-1, 1):
            m.box('steel', (sx * (W / 2 + .02), .075, sz * (L / 2 - .08)), (.014, .028, .014), xf=X)


def b_storage_in(m):
    plinth(m)
    m.box('chassis', (0, .25, -.04), (.40, .20, .36), bevel=.02)
    m.loft('steel', .45, .38, .34, .70, .45, .40, cz=-.04, caps=(False, False))
    m.box('dark', (0, .66, -.04), (.38, .01, .36))
    for sx in (-1, 1):
        m.box('steel', (sx * .43, .70, -.04), (.02, .02, .42))
    for sz in (-1, 1):
        m.box('steel', (0, .70, -.04 + sz * .40), (.45, .02, .02))
    m.box('steel', (0, .20, .39), (.12, .10, .06), bevel=.01)
    m.box('dark', (0, .18, .446), (.09, .07, .006))
    m.box('glow_green', (0, .40, .322), (.28, .012, .004))
    for z in (-.25, -.10, .05, .20):
        m.box('steel', (-.405, .25, z), (.01, .18, .02))
        m.box('steel', (.405, .25, z), (.01, .18, .02))
    m.hazard(-.3, .3, .07, .11, .3206 + .0, nst=12)


def b_storage_out(m):
    plinth(m)
    m.box('chassis', (0, .30, -.02), (.40, .25, .38), bevel=.02)
    m.box('dark', (0, .27, .361), (.31, .22, .004))
    for i in range(7):
        m.box('steel', (0, .08 + i * .062, .366), (.29, .009, .004))
    m.box('steel', (0, .56, -.02), (.42, .015, .40), bevel=.006)
    m.cyl('dark', (-.2, .60, -.15), .06, .06, seg=14)
    m.cyl('steel', (.2, .60, -.15), .05, .06, seg=14)
    m.box('glow_green', (0, .52, .363), (.20, .012, .004))
    m.box('glow_amber', (.34, .50, .363), (.025, .025, .004))
    m.hazard(-.38, .38, .565, .61, .386, nst=18)


def b_conveyor(m):
    belt_section(m, 0, 0, .92, .56, fast=False)
    m.box('chassis', (0, .05, 0), (.34, .02, .40), bevel=.006)


def b_fast_conveyor(m):
    belt_section(m, 0, 0, .92, .56, fast=True)
    m.box('chassis', (0, .05, 0), (.34, .02, .40), bevel=.006)
    m.box('dark', (.37, .12, -.30), (.05, .06, .08), bevel=.01)
    m.cyl('steel', (.37, .12, -.30), .035, .12, seg=12, axis=0)
    m.box('glow_red', (-.37, .20, .30), (.012, .012, .012))


def b_splitter(m):
    belt_section(m, 0, -.24, .46, .30, False)
    belt_section(m, -.2, .24, .46, .26, False)
    belt_section(m, .2, .24, .46, .26, False)
    m.box('chassis', (0, .12, 0), (.36, .055, .09), bevel=.012)
    m.wedge('steel', (0, .20, .0), (.07, .035, .09), xf=rot(1, math.pi))
    m.box('glow_green', (0, .178, .0), (.02, .002, .06))
    m.box('dark', (0, .05, 0), (.40, .02, .40))
    for x, z in ((0, -.27), (-.2, .27), (.2, .27)):
        directional_marker(m, 'glow_green', x, z)


def b_merger(m):
    belt_section(m, 0, .24, .46, .30, False)
    belt_section(m, -.2, -.24, .46, .26, False)
    belt_section(m, .2, -.24, .46, .26, False)
    m.box('chassis', (0, .12, 0), (.36, .055, .09), bevel=.012)
    m.wedge('steel', (0, .20, .0), (.07, .035, .09))
    m.box('glow_amber', (0, .178, .0), (.02, .002, .06))
    m.box('dark', (0, .05, 0), (.40, .02, .40))
    for x, z in ((-.2, -.27), (.2, -.27), (0, .27)):
        directional_marker(m, 'glow_amber', x, z)


def directional_marker(m, material, x, z):
    """Two emissive bars form an arrow aligned to the model's local +Z belt flow."""
    m.box(material, (x - .035, .169, z), (.014, .006, .075), rot_=rot(1, .52))
    m.box(material, (x + .035, .169, z), (.014, .006, .075), rot_=rot(1, -.52))


def b_underground(m):
    belt_section(m, 0, -.28, .36, .50, False)
    m.wedge('rubber', (0, .11, .02), (.25, .06, .14), rot_=None)
    m.box('chassis', (0, .26, .32), (.44, .21, .14), bevel=.015)
    m.box('dark', (0, .14, .459), (.27, .09, .004))
    m.hazard(-.32, .32, .40, .45, .4605, nst=14)
    for x in (-.3, -.15, 0, .15, .3):
        m.box('steel', (x, .475, .32), (.025, .006, .12))
    m.box('glow_amber', (.36, .30, .461), (.02, .02, .003))


def b_crusher(m):
    plinth(m)
    m.box('chassis', (0, .22, -.02), (.38, .17, .32), bevel=.02)
    m.loft('steel', .39, .36, .30, .68, .44, .40, cz=-.03, caps=(False, False))
    m.box('dark', (0, .64, -.03), (.34, .02, .34))
    for sx in (-1, 1):
        m.box('dark', (sx * .445, .68, -.03), (.015, .02, .40))
    m.box('dark', (0, .24, .30), (.24, .10, .01))
    m.box('glow_amber', (0, .24, .308), (.2, .07, .004))
    m.cyl('steel', (.42, .28, -.1), .14, .05, seg=24, axis=0)
    m.cyl('dark', (.42, .28, -.1), .04, .08, seg=12, axis=0)
    for a in (0, math.pi / 4, math.pi / 2, 3 * math.pi / 4):
        m.box('dark', (.445, .28, -.1), (.012, .125, .014), rot_=rot(0, a))
    for x in (-.3, -.2):
        m.cyl('dark', (x, .44, .2), .035, .08, seg=10)
    m.hazard(-.3, .3, .07, .11, .3206 - .02 + .02, nst=12)


def b_smelter(m):
    plinth(m)
    m.cyl('chassis', (0, .30, -.02), .30, .50, seg=24)
    for y in (.15, .30, .45):
        m.cyl('steel', (0, y, -.02), .312, .035, seg=24)
    m.sph('chassis', (0, .55, -.02), .30, stacks=6, slices=24, hemi=True, sc=(1, .95, 1))
    m.cyl('dark', (.12, .70, -.12), .06, .48, seg=14)
    m.cyl('steel', (.12, .945, -.12), .075, .03, seg=14)
    m.box('dark', (0, .22, .272), (.13, .14, .03), bevel=.01)
    m.box('glow_amber', (0, .20, .303), (.095, .10, .004))
    m.cyl('steel', (.30, .20, .12), .03, .30, seg=10, axis=2)
    m.cyl('copper', (-.26, .20, .15), .022, .3, seg=10, axis=2)
    m.box('glow_red', (.2, .46, .26), (.02, .02, .006))


def b_molding(m):
    plinth(m)
    m.box('dark', (0, .12, 0), (.18, .07, .43))
    m.cyl('steel', (0, .28, -.12), .07, .60, seg=16, axis=2)
    for z in (-.35, -.27, -.19, -.11):
        m.cyl('copper', (0, .28, z), .077, .04, seg=16, axis=2)
    m.loft('chassis', .34, .07, .07, .54, .13, .13, cz=-.33, caps=(False, False))
    m.box('chassis', (0, .30, .28), (.30, .20, .04), bevel=.01)
    m.box('chassis', (0, .30, .40), (.30, .20, .04), bevel=.01)
    for sx in (-1, 1):
        for sy in (.18, .42):
            m.cyl('steel', (sx * .24, sy, .34), .02, .22, seg=8, axis=2)
    m.box('dark', (.33, .32, -.2), (.04, .10, .12))
    m.box('screen', (.372, .34, -.2), (.003, .06, .09))
    m.box('glow_blue', (0, .30, .324), (.2, .01, .004))


def b_mixer(m):
    plinth(m)
    for sx in (-1, 1):
        for sz in (-1, 1):
            m.cyl('dark', (sx * .22, .075, sz * .22), .035, .05, seg=8)
    m.cyl('steel', (0, .38, 0), .30, .56, seg=28)
    m.sph('steel', (0, .66, 0), .30, stacks=6, slices=28, hemi=True, sc=(1, .5, 1))
    m.cyl('dark', (0, .86, 0), .07, .14, seg=14)
    m.cyl('steel', (0, .78, 0), .02, .08, seg=8)
    m.cyl('glass', (0, .42, .292), .07, .05, seg=14, axis=2)
    m.box('glow_blue', (.15, .36, .292), (.015, .20, .004))
    m.cyl('copper', (.28, .22, .1), .025, .3, seg=10, axis=2)
    m.cyl('hazard_y', (-.2, .24, .30), .04, .015, seg=12, axis=2)
    m.cyl('steel', (-.2, .24, .27), .008, .06, seg=6, axis=2)
    m.cyl('steel', (0, .60, 0), .31, .02, seg=28)


def b_assembler(m):
    plinth(m)
    for sx in (-1, 1):
        for sz in (-1, 1):
            m.box('dark', (sx * .38, .30, sz * .38), (.025, .25, .025))
    m.box('chassis', (0, .58, 0), (.40, .03, .40), bevel=.008)
    m.box('steel', (0, .18, 0), (.36, .04, .30), bevel=.006)
    m.box('dark', (0, .10, 0), (.30, .05, .25))
    m.cyl('steel', (0, .54, 0), .06, .04, seg=14)
    m.box('chassis', (.05, .44, 0), (.025, .10, .025), rot_=rot(2, -.35), bevel=.006)
    m.sph('dark', (.10, .335, 0), .03, stacks=6, slices=10)
    m.box('chassis', (.12, .27, 0), (.022, .08, .022), rot_=rot(2, .25), bevel=.006)
    m.box('steel', (.135, .185, -.015), (.006, .03, .006))
    m.box('steel', (.135, .185, .015), (.006, .03, .006))
    m.box('hazard_y', (.12, .225, .05), (.04, .03, .04), bevel=.005)
    m.box('glow_green', (0, .585, .402), (.3, .01, .004))
    m.box('glow_blue', (-.2, .225, 0), (.05, .02, .05))


def b_packager(m):
    plinth(m)
    m.box('chassis', (0, .28, -.1), (.36, .23, .30), bevel=.015)
    m.cyl('film', (0, .60, -.2), .09, .5, seg=20, axis=0)
    for sx in (-1, 1):
        m.box('dark', (sx * .27, .58, -.2), (.012, .09, .05))
    m.box('dark', (0, .30, .20), (.30, .03, .06))
    m.box('rubber', (0, .10, .33), (.2, .025, .12))
    for i, x in enumerate((-.1, 0.0, .1)):
        m.box('film', (x, .16, .33), (.04, .035, .05), bevel=.006)
        m.box('hazard_y', (x, .196, .33), (.006, .002, .05))
    m.box('glow_green', (0, .45, .206), (.24, .01, .004))
    m.hazard(-.3, .3, .06, .1, .2006, nst=12)


def b_qc(m):
    plinth(m)
    belt_section(m, 0, 0, .92, .34, False, chev=False)
    for sx in (-1, 1):
        m.box('chassis', (sx * .34, .30, 0), (.04, .25, .10), bevel=.008)
    m.box('chassis', (0, .58, 0), (.40, .05, .12), bevel=.01)
    for sx in (-1, 1):
        m.box('dark', (sx * .12, .50, .02), (.05, .04, .05), bevel=.006)
        m.cyl('glow_blue', (sx * .12, .455, .02), .025, .01, seg=12)
    m.box('glow_red', (0, .30, 0), (.30, .002, .004))
    m.cyl('glow_green', (.34, .61, 0), .03, .12, seg=10)
    m.box('dark', (-.34, .36, .12), (.03, .06, .01))
    m.box('screen', (-.34, .36, .131), (.025, .045, .002))


def b_incinerator(m):
    plinth(m)
    m.box('chassis', (0, .27, -.03), (.38, .22, .34), bevel=.02)
    m.box('dark', (0, .25, .32), (.22, .15, .03), bevel=.01)
    for i in range(5):
        m.box('glow_red', (0, .17 + i * .035, .352), (.18, .008, .003))
    m.hazard(-.22, .22, .40, .44, .3506, nst=10)
    for i in range(6):
        z = -.25 + i * .10
        m.box('steel', (-.41, .27, z), (.03, .18, .012))
        m.box('steel', (.41, .27, z), (.03, .18, .012))
    m.cyl('dark', (-.2, .68, -.15), .07, .50, seg=14)
    m.cyl('steel', (-.2, .94, -.15), .085, .03, seg=14)
    m.box('glow_amber', (.28, .46, .32), (.02, .02, .006))


def b_generator(m):
    plinth(m)
    m.box('chassis', (-.1, .25, 0), (.28, .20, .30), bevel=.015)
    m.cyl('steel', (.27, .25, 0), .15, .24, seg=24, axis=0)
    m.cyl('dark', (.40, .25, 0), .06, .04, seg=14, axis=0)
    for i in range(10):
        m.box('steel', (-.36 + i * .05, .24, .315), (.012, .16, .02))
    m.cyl('dark', (-.25, .63, -.2), .045, .45, seg=12)
    m.cyl('steel', (-.25, .43, -.2), .07, .12, seg=12)
    m.cyl('accent', (-.1, .50, .05), .09, .36, seg=16, axis=0)
    m.box('glow_green', (-.1, .30, .3205), (.2, .01, .004))
    m.box('screen', (.27, .40, .152), (.07, .035, .003))


def b_solar(m):
    plinth(m)
    m.box('dark', (0, .07, 0), (.40, .02, .40))
    a = .44
    for px in (-.22, .22):
        for pz in (-.22, .22):
            X = chain(rot(0, a), mv(px, .38, pz))
            m.box('solar', (0, 0, 0), (.19, .012, .19), xf=X)
            m.box('steel', (0, -.012, 0), (.20, .008, .20), xf=X)
            for k in (-.095, 0, .095):
                m.box('steel', (0, .0125, k), (.19, .002, .003), xf=X)
                m.box('steel', (k, .0125, 0), (.003, .002, .19), xf=X)
            m.cyl('steel', (px, .18, pz - .03), .016, .26, seg=8)


def b_pole(m):
    plinth(m)
    m.cyl('steel', (0, .09, 0), .075, .08, seg=14)
    m.cyl('wood', (0, .5, 0), .04, .90, seg=12)
    m.box('wood', (0, .88, 0), (.30, .025, .03), bevel=.006)
    for sx in (-1, 1):
        m.box('wood', (sx * .12, .78, 0), (.012, .08, .012), rot_=rot(2, sx * .7))
    for x in (-.24, 0.0, .24):
        m.cyl('ceramic', (x, .94, 0), .02, .06, seg=10)
        m.cyl('ceramic', (x, .915, 0), .03, .012, seg=10)
    m.cyl('steel', (0, .62, .1), .08, .20, seg=14)
    m.cyl('dark', (0, .73, .1), .07, .02, seg=14)
    m.box('glow_green', (0, .62, .181), (.02, .02, .004))


def b_substation(m):
    plinth(m)
    for sx in (-1, 1):
        m.box('chassis', (sx * .2, .22, -.1), (.17, .17, .22), bevel=.012)
        for i in range(5):
            m.box('steel', (sx * .2 + (i - 2) * .06, .20, .13), (.012, .13, .02))
        m.cyl('ceramic', (sx * .2, .48, -.1), .03, .20, seg=10)
        for k in range(3):
            m.cyl('ceramic', (sx * .2, .41 + k * .06, -.1), .05, .012, seg=12)
        m.cyl('copper', (sx * .2, .60, -.1), .014, .05, seg=8)
    m.cyl('steel', (0, .46, -.30), .06, .6, seg=14, axis=0)
    m.box('dark', (0, .20, .34), (.25, .15, .08), bevel=.01)
    m.box('glow_green', (0, .27, .4205), (.18, .01, .004))
    m.box('screen', (.15, .20, .4205), (.05, .04, .003))


def b_battery(m):
    plinth(m)
    m.box('chassis', (0, .33, 0), (.40, .28, .36), bevel=.015)
    for i in range(6):
        y = .12 + i * .085
        m.box('dark', (0, y, .363), (.32, .03, .004))
        n = 5 if i < 4 else (3 if i == 4 else 1)
        mat = 'glow_green' if i < 4 else ('glow_amber' if i == 4 else 'glow_red')
        m.box(mat, (-.30 + n * .03, y, .367), (n * .03, .008, .002))
    for sx in (-1, 1):
        m.cyl('dark', (sx * .18, .625, 0), .07, .02, seg=16)
        m.box('steel', (sx * .18, .636, 0), (.065, .002, .006))
        m.box('steel', (sx * .18, .636, 0), (.006, .002, .065))
        m.cyl('copper', (sx * .3, .64, .28), .02, .06, seg=8)
    m.hazard(-.38, .38, .56, .60, .3606, nst=16)


def b_generic(m):
    plinth(m)
    m.box('chassis', (0, .30, 0), (.38, .25, .38), bevel=.02)
    m.box('glow_green', (0, .45, .381), (.25, .012, .004))
    m.hazard(-.3, .3, .08, .12, .3806, nst=12)


MACHINES = [
    ('storage_in', b_storage_in, (0.20, 0.45, 0.78)), ('storage_out', b_storage_out, (0.85, 0.46, 0.14)),
    ('conveyor', b_conveyor, (0.55, 0.58, 0.62)), ('fast_conveyor', b_fast_conveyor, (0.86, 0.30, 0.12)),
    ('splitter', b_splitter, (0.15, 0.62, 0.60)), ('merger', b_merger, (0.52, 0.32, 0.72)),
    ('underground_belt', b_underground, (0.30, 0.32, 0.36)), ('crusher', b_crusher, (0.90, 0.50, 0.10)),
    ('smelter', b_smelter, (0.58, 0.20, 0.12)), ('molding_machine', b_molding, (0.30, 0.45, 0.66)),
    ('chemical_mixer', b_mixer, (0.12, 0.60, 0.62)), ('assembler', b_assembler, (0.15, 0.62, 0.80)),
    ('packager', b_packager, (0.78, 0.64, 0.40)), ('qc_station', b_qc, (0.22, 0.70, 0.36)),
    ('incinerator', b_incinerator, (0.34, 0.14, 0.12)), ('power_generator', b_generator, (0.92, 0.76, 0.10)),
    ('solar_array', b_solar, (0.12, 0.20, 0.45)), ('power_pole', b_pole, (0.50, 0.52, 0.55)),
    ('substation', b_substation, (0.35, 0.52, 0.42)), ('buffer_battery', b_battery, (0.16, 0.20, 0.24)),
]


def discover_machine_types():
    """Find extra MachineType enum constants in the Kotlin sources (guards against enum drift)."""
    found = []
    try:
        for dp, dn, fn in os.walk(ROOT):
            dn[:] = [d for d in dn if d not in ('.git', 'build', '.gradle', 'node_modules', 'assets')]
            for f in fn:
                if f.startswith('MachineType') and f.endswith('.kt'):
                    txt = open(os.path.join(dp, f), encoding='utf-8', errors='ignore').read()
                    i = txt.find('enum class MachineType')
                    if i < 0:
                        continue
                    body = txt[txt.find('{', i) + 1:]
                    for line in body.split('\n'):
                        ln = line.strip()
                        mm = re.match(r'^([A-Z][A-Z0-9_]+)\s*(\(|,|;|$)', ln)
                        if mm:
                            found.append(mm.group(1).lower())
                        if ln.endswith(';') or ln.startswith('}'):
                            break
    except Exception as e:
        log('MachineType discovery skipped:', e)
    return found


# ----------------------------------------------------------------------------
# props
# ----------------------------------------------------------------------------
def prop_andon():
    m = Model('andon_ground')
    m.cyl('steel', (0, .01, 0), .06, .02, seg=20)
    for k in range(3):
        a = k * 2.094 + .4
        m.cyl('dark', (math.cos(a) * .045, .022, math.sin(a) * .045), .007, .006, seg=6)
    m.cyl('dark', (0, .04, 0), .018, .04, seg=10)
    for i, mat in enumerate(('lamp_red', 'lamp_amber', 'lamp_green')):
        y = .06 + i * .05
        m.cyl(mat, (0, y + .025, 0), .04, .05, seg=18)
        m.cyl('dark', (0, y, 0), .043, .006, seg=18)
    m.cyl('dark', (0, .216, 0), .042, .012, seg=18)
    m.sph('steel', (0, .222, 0), .04, stacks=5, slices=18, hemi=True, sc=(1, .95, 1))
    return m, BASE_MATS


def prop_human():
    m = Model('worker_human')
    for sx in (-1, 1):
        m.box('rubber', (sx * .03, .015, .008), (.022, .015, .034), bevel=.006)
        m.cyl('overall', (sx * .03, .135, 0), .021, .21, seg=10, r2=.019)
    m.box('overall', (0, .245, 0), (.062, .012, .037), bevel=.004)
    m.box('vest', (0, .32, 0), (.06, .085, .035), bevel=.012)
    for sx in (-1, 1):
        m.box('reflect', (sx * .03, .32, .0356), (.008, .085, .002))
        m.box('reflect', (sx * .03, .32, -.0356), (.008, .085, .002))
    m.box('reflect', (0, .30, .0358), (.06, .008, .002))
    for sx in (-1, 1):
        m.cyl('overall', (sx * .082, .33, 0), .016, .13, seg=8, rot_=rot(2, -sx * .08))
        m.sph('skin', (sx * .09, .252, .004), .016, stacks=5, slices=8)
    m.cyl('skin', (0, .42, 0), .016, .03, seg=8)
    m.sph('skin', (0, .462, 0), .038, stacks=7, slices=14, sc=(.95, 1.1, 1.0))
    m.box('dark', (0, .465, .036), (.03, .008, .006))
    m.sph('helmet', (0, .47, 0), .05, stacks=6, slices=16, hemi=True, sc=(1, .9, 1.05))
    m.cyl('helmet', (0, .47, 0), .056, .006, seg=16)
    m.box('helmet', (0, .472, .052), (.04, .003, .02))
    m.box('helmet', (0, .52, 0), (.008, .016, .045), bevel=.003)
    m.box('dark', (-.075, .285, .058), (.032, .004, .042), rot_=rot(0, -.9))
    m.box('screen', (-.075, .2895 + .0, .0608), (.026, .002, .034), rot_=rot(0, -.9))
    return m, BASE_MATS


def prop_robot():
    m = Model('worker_robot')
    m.cyl('dark', (0, .02, 0), .085, .04, seg=20)
    for k in range(4):
        a = k * 1.5708 + .78
        m.cyl('steel', (math.cos(a) * .066, .044, math.sin(a) * .066), .008, .008, seg=6)
    j1 = m.root.add(Node('joint_1', t=(0, .04, 0), q=quat_axis(1, .45)))
    m.cur = j1
    m.cyl('chassis', (0, .03, 0), .065, .06, seg=20)
    m.box('chassis', (0, .12, 0), (.05, .06, .045), bevel=.012)
    m.box('glow_green', (0, .14, .0455), (.02, .008, .002))
    j2 = j1.add(Node('joint_2', t=(.055, .13, 0), q=quat_axis(0, .28)))
    m.cur = j2
    m.cyl('dark', (0, 0, 0), .04, .10, seg=14, axis=0)
    m.box('chassis', (0, .11, 0), (.028, .11, .026), bevel=.008)
    j3 = j2.add(Node('joint_3', t=(0, .22, 0), q=quat_axis(0, .85)))
    m.cur = j3
    m.cyl('dark', (0, 0, 0), .033, .08, seg=14, axis=0)
    m.box('chassis', (0, .085, 0), (.024, .085, .022), bevel=.007)
    j4 = j3.add(Node('joint_4', t=(0, .17, 0), q=quat_axis(1, .5)))
    m.cur = j4
    m.cyl('steel', (0, .025, 0), .022, .05, seg=12)
    j5 = j4.add(Node('joint_5', t=(0, .05, 0), q=quat_axis(0, -.7)))
    m.cur = j5
    m.sph('dark', (0, 0, 0), .028, stacks=6, slices=12)
    m.box('chassis', (0, .035, 0), (.02, .03, .02), bevel=.005)
    j6 = j5.add(Node('joint_6', t=(0, .07, 0), q=quat_axis(1, 1.1)))
    m.cur = j6
    m.cyl('steel', (0, .007, 0), .02, .014, seg=12)
    m.box('dark', (0, .03, 0), (.025, .012, .012))
    for sx in (-1, 1):
        m.box('steel', (sx * .02, .065, 0), (.004, .025, .008))
    m.cur = m.root
    return m, BASE_MATS


# ----------------------------------------------------------------------------
# driver
# ----------------------------------------------------------------------------
def build_model(builder, tint, r, seed, fit=None, props=False):
    if props:
        m, mats = builder()
    else:
        m = Model(builder.__name__)
        builder(m)
        mats = mats_for(tint)
    tex = panel_textures(r, seed)
    data, geom, bb = build_glb(m.root, mats, tex, fit)
    return data, geom, bb


def total_size():
    tot, parts = 0, {}
    for sub_ in ('models', 'textures', 'audio'):
        s = 0
        for dp, dn, fn in os.walk(os.path.join(ASSETS, sub_)):
            for f in fn:
                if not f.endswith('.tmp'):
                    s += os.path.getsize(os.path.join(dp, f))
        parts[sub_] = s
        tot += s
    return tot, parts


def main():
    log('assets dir:', ASSETS)
    MB_ = 1024.0 * 1024.0
    # ---- audio
    if not MODELS_ONLY:
        for name, fn, exp in (('ambient_factory', make_ambient, 15800000), ('machine_heavy', make_heavy, 7000000),
                              ('machine_light', make_light, 7000000), ('alarm_trip', make_alarm, 1700000),
                              ('ui_build', make_ui, 500000)):
            p = out_path('audio', name + '.wav')
            if have(p, exp):
                log('skip', p); continue
            L, R = fn()
            write_wav(p, L, R)
            log('wrote %s (%.1f MB)' % (name + '.wav', os.path.getsize(p) / MB_))
    # ---- floor textures
    if not MODELS_ONLY:
        for name, fn in (('floor_albedo', floor_albedo), ('floor_normal', floor_normal), ('floor_roughness', floor_rough)):
            p = out_path('textures', name + '.png')
            if have(p, 1000000):
                log('skip', p); continue
            write_bin(p, png_bytes(FW, FW, render_pass(FW, FW, fn, floor_breaks)))
            log('wrote %s (%.1f MB)' % (name + '.png', os.path.getsize(p) / MB_))
    # ---- model list
    machines = list(MACHINES)
    known = set(n for n, _, _ in machines)
    for extra in discover_machine_types():
        if extra not in known:
            log('MachineType found in sources without dedicated model, generic one generated:', extra)
            machines.append((extra, b_generic, (0.45, 0.5, 0.55)))
            known.add(extra)
    props = [('andon_ground', prop_andon, .26), ('worker_human', prop_human, .55), ('worker_robot', prop_robot, .62)]
    outs = [(out_path('models', 'machines', n + '.glb')) for n, _, _ in machines] + \
           [out_path('models', 'props', n + '.glb') for n, _, _ in props]
    if all(have(p, 2000) for p in outs) and not MODELS_ONLY:
        log('all models present, skipping')
    else:
        fixed = 0
        for sub_ in ('audio', 'textures'):
            for dp, dn, fn in os.walk(os.path.join(ASSETS, sub_)):
                fixed += sum(os.path.getsize(os.path.join(dp, f)) for f in fn if not f.endswith('.tmp'))
        sample = sum(len(t) for t in panel_textures(512, 1))
        n_m, n_p = len(machines), len(props)
        budget = TARGET_MB * MB_ - fixed - 0.12 * MB_ * (n_m + n_p)
        r = 128
        for cand in (128, 160, 192, 224, 256):
            est = sample * (cand / 512.0) ** 2 * (n_m + n_p * 0.25)
            if est <= budget:
                r = cand
        log('model texture resolution: %d px (budget %.1f MB)' % (r, budget / MB_))
        for attempt in range(2):
            geom_total, mdl_total = 0, 0
            for idx, (n, b, tint) in enumerate(machines):
                data, geom, bb = build_model(b, tint, r, 100 + idx)
                write_bin(out_path('models', 'machines', n + '.glb'), data)
                geom_total += geom; mdl_total += len(data)
                mn, mx = bb
                if max(abs(mn[0]), abs(mx[0]), abs(mn[2]), abs(mx[2])) > 0.5 or mx[1] > 1.2:
                    log('  warn footprint', n, [round(v, 2) for v in mn], [round(v, 2) for v in mx])
            for idx, (n, b, h) in enumerate(props):
                pr = max(128, r // 2)
                data, geom, bb = build_model(b, None, pr, 900 + idx, fit=h, props=True)
                write_bin(out_path('models', 'props', n + '.glb'), data)
                geom_total += geom; mdl_total += len(data)
                log('  prop %s height %.3f' % (n, bb[1][1] - bb[0][1]))
            tot, parts = total_size()
            log('assets total %.1f MB  (models %.1f / textures %.1f / audio %.1f)' %
                (tot / MB_, parts['models'] / MB_, parts['textures'] / MB_, parts['audio'] / MB_))
            if attempt == 0 and not (66 * MB_ <= tot <= 84 * MB_) and r < 1024:
                tex_now = max(1.0, mdl_total - geom_total)
                want = max(0.0, TARGET_MB * MB_ - (tot - tex_now))
                nr = int(r * math.sqrt(want / tex_now))
                nr = max(128, min(256, nr))
                if abs(nr - r) >= 16:
                    log('re-tuning model texture resolution %d -> %d' % (r, nr))
                    r = nr
                    continue
            break
    tot, parts = total_size()
    log('DONE: android/assets generated = %.1f MB' % (tot / MB_))
    if not (30 * MB_ <= tot <= 45 * MB_):
        log('note: size outside the 30-45 MB mobile target window')
    subprocess.check_call([sys.executable, os.path.join(HERE, 'optimize_v4_assets.py')])
    return 0


if __name__ == '__main__':
    sys.exit(main())
