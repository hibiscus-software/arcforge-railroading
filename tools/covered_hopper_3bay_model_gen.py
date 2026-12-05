#!/usr/bin/env python3
# Copyright (c) 2026 Zagdrath
# SPDX-License-Identifier: MIT
#
# Builds the 3-bay covered hopper (ACF Center Flow, 4,600 cu ft) model for Arcforge: Railroading and paints its sheet.
#
#   python3 tools/covered_hopper_3bay_model_gen.py [out_dir] [--model-sizes] [--no-previews]
#
# Writes covered_hopper_3bay.bbmodel (Blockbench, generic model, texture embedded), .obj + .mtl, .png (the sheet), .json
# (pivots and sizes for the entity code) and preview_*.png. Shares its framework and its coupler with the MP15DC's
# generator.
#
# Scale: the track's rail heads are 4 px wide with centres 34 px apart (TrackMesher), so 30 px between their inner
# faces is standard gauge, 1435 mm: 1 px = 47.83 mm, 1 block = 0.765 m. Everything is the real car at that scale,
# snapped to whole px where it reads better.
#
# Model frame, px (16 px = 1 block): x across the track (0 = track centre), y up (0 = the top of the rail head, which
# is 5 px above the track block's floor), z along the track (0 = the middle of the car; the A end points to -z, which
# is north in Blockbench, and the B end, with the handbrake, to +z).
#
# Texturing follows arcforge docs/TEXTURE_STYLE.md "Large model texturing": every face at 1 texel per px in its own
# region of the sheet, no light painted across a face, plates of 64 px or less with a 1 px lit top/left edge, a 1 px
# dark bottom/right edge and the darkest seam where two meet, the brushed material grain in every field (never
# repeating: each region is its own window of one grain field), stepped ramps across round parts. Smooth plates: no
# rivets.

import base64
import io
import json
import math
import random
import sys
import uuid

import numpy as np
from PIL import Image

OUT = ([a for a in sys.argv[1:] if not a.startswith("--")] or ["."])[0]
NAME = "covered_hopper_3bay"
MM_PER_PX = 1435.0 / 30.0

# ---------------------------------------------------------------------------------------------------------------------
# Materials: a ramp (luminance, colour) blended between stops, the grain's four field tones, the plate edges (lit,
# dark, seam) and the seven tones of a round part's ramp. The first two are Arcforge's machine and generator steels.
STEEL = [(24, 0x16181B), (47, 0x2B2F34), (60, 0x383C42), (68, 0x40454C), (75, 0x474C53), (92, 0x575D65), (120, 0x727982), (156, 0x959DA6)]
GEN = [(47, 0x2E3338), (67, 0x3E444B), (83, 0x4E545C), (105, 0x646A72), (131, 0x7E848C), (160, 0x9AA0A8)]
RED = [(30, 0x3A0E0B), (45, 0x5A1612), (70, 0x8E231C), (117, 0xE5483C), (165, 0xFF8577)]
GREEN = [(30, 0x06281A), (45, 0x0B3D27), (70, 0x135F3C), (117, 0x2BA066), (165, 0x5FCB94)]
WHITE = [(60, 0x5C605E), (110, 0x989C99), (160, 0xC6C9C5), (205, 0xE4E6E2), (235, 0xF6F7F4)]
PAINT_WHITE = (0xF2F3F0, 0xE6E8E4)
# Road number digits, 10 px by 14 px with 3 px strokes, set 12 px apart.
DIGITS = {
    "0": [".########.", "##########", "##########"] + ["###....###"] * 8 + ["##########", "##########", ".########."],
    "1": ["....###...", "...####...", "..#####..."] + ["....###..."] * 11,
    "4": [".....####.", "....#####.", "....#####.", "...######.", "..###.###.", "..###.###.", ".###..###.", "###...###.",
          "##########", "##########", "##########", "......###.", "......###.", "......###."],
}
# Mineral brown, and the grey-brown of weathered grating.
BROWN = [(14, 0x160B0A), (24, 0x2A1414), (40, 0x48211F), (58, 0x6A3230), (74, 0x823E3B), (92, 0x9A4E49), (120, 0xB56A62), (150, 0xCF8D83)]
WALK = [(40, 0x2C211D), (60, 0x47362F), (80, 0x5F493F), (100, 0x7A6052), (130, 0x9C7F6F)]
# The car number's digits on the sides: 4 px by 7 px, set 5 px apart.
# A brake wheel's face, 11 texels across: rim, hub and five spokes, one straight up.
HANDWHEEL = ["...#####...", "..#..#..#..", ".#...#...#.", "#....#....#", "####.#.####", "#...###...#", "#...#.#...#", "#..##.##..#",
             ".#.#...#.#.", "..#.....#..", "...#####..."]
MID = {"0": [".##.", "#..#", "#..#", "#..#", "#..#", "#..#", ".##."], "1": ["..#.", ".##.", "..#.", "..#.", "..#.", "..#.", ".###"],
       "2": [".##.", "#..#", "...#", "..#.", ".#..", "#...", "####"], "3": ["###.", "...#", "...#", ".##.", "...#", "...#", "###."],
       "4": ["#..#", "#..#", "#..#", "####", "...#", "...#", "...#"], "5": ["####", "#...", "###.", "...#", "...#", "#..#", ".##."],
       "6": [".##.", "#...", "#...", "###.", "#..#", "#..#", ".##."], "7": ["####", "...#", "...#", "..#.", "..#.", ".#..", ".#.."],
       "8": [".##.", "#..#", "#..#", ".##.", "#..#", "#..#", ".##."], "9": [".##.", "#..#", "#..#", ".###", "...#", "...#", ".##."]}
YELLOW = [(40, 0x2E2206), (70, 0x5A420C), (120, 0x9E7A16), (150, 0xC2961C), (172, 0xE0B020), (200, 0xF2CC54)]
BLACK = [(20, 0x141414), (26, 0x1A1A1A), (40, 0x282828), (60, 0x3C3C3C)]
MATS = {
    "steel": dict(ramp=STEEL, field=[63, 66, 69, 72], edges=(84, 54, 37), round=[50, 57, 64, 71, 78, 85, 92]),
    "shade": dict(ramp=STEEL, field=[40, 43, 46, 49], edges=(56, 34, 27), round=[32, 36, 40, 44, 48, 52, 56]),
    "red": dict(ramp=RED, field=[104, 108, 112, 116], edges=(136, 84, 62), round=[80, 88, 96, 104, 112, 120, 128]),
    "gen": dict(ramp=GEN, field=[79, 82, 85, 88], edges=(100, 70, 54), round=[70, 78, 86, 94, 102, 110, 118]),
    # The body's enamel: Burlington Northern's green, laid out as Arcforge lays out a colour (five stops, the field a
    # little under the mid tone).
    "body": dict(ramp=GREEN, field=[92, 96, 100, 104], edges=(116, 80, 60), round=[72, 80, 88, 96, 104, 112, 120]),
    # The white of numbers, stripes, patches and grab irons: a little off white, as the references' is.
    "white": dict(ramp=WHITE, field=[198, 202, 206, 210], edges=(226, 172, 142), round=[150, 164, 178, 192, 206, 218, 228]),
    # The beacons' amber: Arcforge's output orange.
    "amber": dict(ramp=[(60, 0x5A3210), (95, 0x9E5A1C), (125, 0xC8782A), (150, 0xE8913A), (185, 0xF5B574)], field=[142, 148, 154, 160], edges=(178, 120, 95),
                  round=[110, 120, 130, 140, 150, 160, 170]),
    # The car's mineral brown; the same a shade darker for the roof and the end frames, and darker still for what
    # lies in shadow under the body and under the slope sheets; the running boards' bare, rusted grating.
    "brown": dict(ramp=BROWN, field=[62, 64, 66, 68], edges=(86, 48, 34), round=[48, 54, 60, 66, 72, 78, 84]),
    "dark": dict(ramp=BROWN, field=[44, 46, 48, 50], edges=(64, 34, 24), round=[34, 38, 42, 46, 50, 54, 58]),
    "under": dict(ramp=BROWN, field=[24, 26, 28, 30], edges=(40, 19, 14), round=[18, 21, 24, 27, 30, 33, 36]),
    "walk": dict(ramp=WALK, field=[78, 81, 84, 87], edges=(102, 64, 48), round=[64, 70, 76, 82, 88, 94, 100]),
    "yellow": dict(ramp=YELLOW, field=[158, 164, 170, 176], edges=(190, 140, 118), round=[130, 140, 150, 160, 170, 180, 190]),
}
GLASS = (0x16212B, 0x1D2B36, 0x6F93A6)
LENS = (0xF4F0D0, 0x9AA0A8)


def colour(ramp, lum):
    if lum <= ramp[0][0]:
        return ramp[0][1]
    for (l0, c0), (l1, c1) in zip(ramp, ramp[1:]):
        if lum <= l1:
            t = (lum - l0) / (l1 - l0)
            return tuple(round(((c0 >> s) & 255) * (1 - t) + ((c1 >> s) & 255) * t) for s in (16, 8, 0))
    return ramp[-1][1]


def rgb(c):
    return c if isinstance(c, tuple) else ((c >> 16) & 255, (c >> 8) & 255, c & 255)


# ---------------------------------------------------------------------------------------------------------------------
# Geometry. A region is one rectangle of the sheet; a face is a polygon with a region and its vertices' texels in it.
class Region:
    def __init__(self, w, h, mat, paint, **spec):
        self.w, self.h, self.mat, self.paint, self.spec = w, h, mat, paint, spec
        # A face thinner than 3 px still spans 3 texels, so it never shows one flat tone.
        self.tw, self.th = max(3, math.ceil(w - 1e-6)), max(3, math.ceil(h - 1e-6))
        self.su, self.sv = (self.tw / w if w < 3 else 1.0), (self.th / h if h < 3 else 1.0)
        self.decals, self.x, self.y = [], 0, 0


class Face:
    def __init__(self, verts, n, region, uvl, tag):
        self.verts, self.n, self.region, self.uvl, self.tag = verts, n, region, uvl, tag
        self.frame = None
        self.tris = None

    # The face as triangles (corner numbers): a fan from its first corner unless it was cut up some other way.
    def triangles(self):
        return self.tris or [(0, i, i + 1) for i in range(1, len(self.verts) - 1)]

    def uv(self, i):
        r = self.region
        return r.x + self.uvl[i][0] * r.su, r.y + self.uvl[i][1] * r.sv


ELEMENTS = []
V = lambda *p: np.array(p, float)


def wound(verts, n):
    a = sum((np.cross(verts[i], verts[(i + 1) % len(verts)]) for i in range(len(verts))), V(0, 0, 0))
    return verts if np.dot(a, n) > 0 else verts[::-1]


def planar(verts, n, mat, tag, paint="plate", along=None, **spec):
    n = n / np.linalg.norm(n)
    # Across a face is to the right seen from outside (a block face's own way round), down it is down.
    u = V(1, 0, 0) if abs(n[1]) > 0.9999 else np.cross(V(0, 1, 0), n)
    u = u / np.linalg.norm(u)
    if along is not None and abs(n[0]) > 1e-6 and abs(along @ n) < 0.999:
        lay = along - (along @ n) * n
        u = -math.copysign(1, n[0]) * lay / np.linalg.norm(lay)
    v = np.cross(u, n)
    verts = wound(verts, n)
    us, vs = [float(p @ u) for p in verts], [float(p @ v) for p in verts]
    region = Region(max(us) - min(us), max(vs) - min(vs), mat, paint, **spec)
    face = Face(verts, n, region, [(a - min(us), b - min(vs)) for a, b in zip(us, vs)], tag)
    face.frame = (u, v, min(us), min(vs))
    return face


NAMES = {(1, 0, 0): "east", (-1, 0, 0): "west", (0, 1, 0): "up", (0, -1, 0): "down", (0, 0, 1): "south", (0, 0, -1): "north"}


def element(name, group, kind, faces, decals, **extra):
    for face_tag, dkind, p0, p1 in decals or []:
        for face in faces:
            if face.tag == face_tag or (face_tag == "sides" and face.tag.startswith("side")):
                u, v, u0, v0 = face.frame
                a, b = (V(*p0) @ u - u0, V(*p0) @ v - v0), (V(*p1) @ u - u0, V(*p1) @ v - v0)
                box_ = [round(min(a[0], b[0])), round(min(a[1], b[1])), round(max(a[0], b[0])), round(max(a[1], b[1]))]
                r = face.region
                box_ = [max(0, box_[0]), max(0, box_[1]), min(r.tw, box_[2]), min(r.th, box_[3])]
                face.region.decals.append((dkind, box_))
    ELEMENTS.append(dict(name=name, group=group, kind=kind, faces=faces, **extra))


def box(name, group, mat, x0, x1, y0, y1, z0, z1, decals=None, splits=None, mats=None):
    lo, hi, faces = V(x0, y0, z0), V(x1, y1, z1), []
    for n, tag in NAMES.items():
        axis = [i for i in range(3) if n[i]][0]
        corners = []
        for a, b in ((0, 0), (1, 0), (1, 1), (0, 1)):
            p = [None] * 3
            p[axis] = hi[axis] if n[axis] > 0 else lo[axis]
            others = [i for i in range(3) if i != axis]
            p[others[0]] = (lo, hi)[a][others[0]]
            p[others[1]] = (lo, hi)[b][others[1]]
            corners.append(V(*p))
        face = planar(corners, V(*n), (mats or {}).get(tag, mat), tag)
        face.region.spec["splits"] = model_splits(face, (splits or {}).get(tag))
        faces.append(face)
    element(name, group, "cube", faces, decals, lo=lo, hi=hi)


# Plate joints given as model coordinates along an axis ({"z": [...]}) become texel positions across or down a face.
def model_splits(face, splits):
    out = {"u": [], "v": []}
    for axis, values in (splits or {}).items():
        i = "xyz".index(axis)
        u, v, u0, v0 = face.frame
        for value in values:
            if abs(u[i]) > 0.5:
                out["u"].append(round(value * u[i] - u0))
            elif abs(v[i]) > 0.5:
                out["v"].append(round(value * v[i] - v0))
    return out


# A solid from its faces' corners: convex, or with `hints` (roughly which way each face looks). Each face is tagged by the way it looks (east, up, ...) or side<i>; a
# four-cornered face that isn't flat is laid as two triangles of bare grain.
def solid(name, group, mat, polys, decals=None, splits=None, mats=None, hints=None, cast=False, along=None):
    centre = np.mean([p for poly in polys for p in poly], 0)
    faces = []
    for i, poly in enumerate(polys):
        # A corner given twice (a face that runs out to nothing at one end) is one corner.
        poly = [q for k, q in enumerate(poly) if np.linalg.norm(q - poly[k - 1]) > 1e-9]
        # And a corner on the straight line between its neighbours is no corner.
        poly = [q for k, q in enumerate(poly) if np.linalg.norm(np.cross(q - poly[k - 1], poly[(k + 1) % len(poly)] - q)) > 1e-9]
        if len(poly) < 3:
            continue
        parts = [poly]
        n = np.cross(poly[1] - poly[0], poly[2] - poly[0])
        if len(poly) == 4 and abs((poly[3] - poly[0]) @ n) > 1e-6 * np.linalg.norm(n):
            parts = [[poly[0], poly[1], poly[2]], [poly[0], poly[2], poly[3]]]
        for part in parts:
            n = np.cross(part[1] - part[0], part[2] - part[0])
            n = n / np.linalg.norm(n)
            # A face looks away from the solid's middle; a shell that isn't convex says which way each of its faces looks.
            if (n @ hints[i] if hints else n @ (np.mean(part, 0) - centre)) < 0:
                n = -n
            tag = NAMES.get(tuple(int(round(c)) for c in n) if max(abs(n)) > 0.9999 else None, "side%d" % i)
            face = planar(part, n, (mats or {}).get(tag, mat), tag, along=along)
            face.region.spec["splits"] = model_splits(face, (splits or {}).get(tag, (splits or {}).get("sides") if tag.startswith("side") else None))
            face.region.spec["edges"] = len(parts) == 1 and not cast
            if cast and len(part) > 4:
                face.region.spec["outline"] = [(a * face.region.su, b * face.region.sv) for a, b in face.uvl]
                face.tris = earclip(face.uvl)
            faces.append(face)
    element(name, group, "mesh", faces, decals)


# A flat polygon of any shape (its corners across and down) cut into triangles, an ear at a time: corner numbers, each
# triangle the same way round as the polygon.
def earclip(p):
    k = len(p)
    turn = lambda a, b, c: (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0])
    ccw = sum(p[i][0] * p[(i + 1) % k][1] - p[(i + 1) % k][0] * p[i][1] for i in range(k)) > 0
    left, out = list(range(k)) if ccw else list(range(k))[::-1], []
    while len(left) > 3:
        for slack in (1e-9, -1e-9):
            for at in range(len(left)):
                i, j, l = left[at - 1], left[at], left[(at + 1) % len(left)]
                if turn(p[i], p[j], p[l]) <= 1e-9:
                    continue
                if any(m not in (i, j, l) and min(turn(p[i], p[j], p[m]), turn(p[j], p[l], p[m]), turn(p[l], p[i], p[m])) > -slack for m in left):
                    continue
                out.append((i, j, l) if ccw else (l, j, i))
                del left[at]
                break
            else:
                continue
            break
        else:
            raise ValueError("an outline that crosses itself")
    out.append(tuple(left) if ccw else tuple(left[::-1]))
    return out


# A casting: a flat part cut to an outline of any shape (its corners z, y) and t0 to t1 thick across x. Nothing is
# edged as a plate; its two faces are edged along the outline itself, lit where it looks up or left and dark where it
# looks down or right.
def casting(name, group, mat, outline, t0, t1, decals=None, splits=None):
    k = len(outline)
    ccw = sum(outline[i][0] * outline[(i + 1) % k][1] - outline[(i + 1) % k][0] * outline[i][1] for i in range(k)) > 0
    polys, hints = [], []
    for i in range(k):
        (a0, b0), (a1, b1) = outline[i], outline[(i + 1) % k]
        polys.append([V(t0, b0, a0), V(t0, b1, a1), V(t1, b1, a1), V(t1, b0, a0)])
        dz, dy = (a1 - a0, b1 - b0) if ccw else (a0 - a1, b0 - b1)
        hints.append(V(0, -dz, dy))
    polys += [[V(t0, b, a) for a, b in outline], [V(t1, b, a) for a, b in outline]]
    hints += [V(-1, 0, 0), V(1, 0, 0)]
    solid(name, group, mat, polys, decals=decals, splits=splits, hints=hints, cast=True)


# A polygon extruded along z (its corners x, y), along x (its corners z, y) or up y (its corners x, z).
def prism(name, group, mat, profile, t0, t1, axis="z", **kw):
    at = {"z": lambda a, b, t: V(a, b, t), "x": lambda a, b, t: V(t, b, a), "y": lambda a, b, t: V(a, t, b)}[axis]
    k = len(profile)
    polys = [[at(*profile[i], t0), at(*profile[(i + 1) % k], t0), at(*profile[(i + 1) % k], t1), at(*profile[i], t1)] for i in range(k)]
    polys += [[at(a, b, t0) for a, b in profile], [at(a, b, t1) for a, b in profile]]
    solid(name, group, mat, polys, **kw)


# A pipe `thick` across bent along the points given, in the x-y plane (and t0 to t1 along z) or the z-y plane (t0 to
# t1 across x): one four-cornered piece per leg, mitred where two legs meet so no two faces lie in one plane.
def pipe(name, group, mat, points, plane, t0, t1, thick=1.0):
    p = [np.array(q, float) for q in points]
    normal = []
    for a, b in zip(p, p[1:]):
        d = (b - a) / np.linalg.norm(b - a)
        normal.append(np.array([-d[1], d[0]]))
    left, right = [], []
    for i, q in enumerate(p):
        if i == 0 or i == len(p) - 1:
            off = normal[min(i, len(normal) - 1)] * thick / 2
        else:
            m = normal[i - 1] + normal[i]
            m /= np.linalg.norm(m)
            off = m * thick / 2 / (m @ normal[i])
        left.append(q + off)
        right.append(q - off)
    for i in range(len(p) - 1):
        quad = [tuple(left[i]), tuple(left[i + 1]), tuple(right[i + 1]), tuple(right[i])]
        prism("%s_%d" % (name, i), group, mat, quad, t0, t1, axis="z" if plane == "xy" else "x")


# One polygon in x, y at z0 joined to another with as many corners at z1.
def loft(name, group, mat, a, z0, b, z1, **kw):
    k = len(a)
    polys = [[V(*a[i], z0), V(*a[(i + 1) % k], z0), V(*b[(i + 1) % k], z1), V(*b[i], z1)] for i in range(k)]
    polys += [[V(x, y, z0) for x, y in a], [V(x, y, z1) for x, y in b]]
    solid(name, group, mat, polys, **kw)


# A round part: `sides` facets about an axis from `start` (the middle of one end), radius to the flats, so a wheel
# stands on a flat. Its side is one unrolled region, its ends one region each.
def cylinder(name, group, mat, axis, start, length, radius, sides=8, caps=("plain", "plain"), cap_mat=None, radius_end=None):
    d, e1, e2 = {"x": (V(1, 0, 0), V(0, 1, 0), V(0, 0, 1)), "y": (V(0, 1, 0), V(0, 0, 1), V(1, 0, 0)),
                 "z": (V(0, 0, 1), V(1, 0, 0), V(0, 1, 0))}[axis]
    start = V(*start)
    r = radius / math.cos(math.pi / sides)
    width = 2 * r * math.sin(math.pi / sides)
    ring = [start + r * (math.cos(a) * e1 + math.sin(a) * e2) for a in (math.pi / sides + 2 * math.pi * i / sides for i in range(sides))]
    radius_end = radius if radius_end is None else radius_end
    far = [start + d * length + (q - start) * radius_end / radius for q in ring]
    around = sides * width
    side = Region(around, length, mat, "round", facet=width, band=around > length * 1.5 and length <= 14)
    faces = []
    for i in range(sides):
        a, b = ring[i], ring[(i + 1) % sides]
        n = (a + b) / 2 - start
        verts, uvl = [a, b, far[(i + 1) % sides], far[i]], [(i * width, 0), ((i + 1) * width, 0), ((i + 1) * width, length), (i * width, length)]
        if np.dot(np.cross(b - a, d), n) < 0:
            verts, uvl = verts[::-1], uvl[::-1]
        faces.append(Face(verts, n / np.linalg.norm(n), side, uvl, "side"))
    for end, style, sign, rim, across in ((start, caps[0], -1, ring, radius), (start + d * length, caps[1], 1, far, radius_end)):
        if style is None:
            continue
        r = across / math.cos(math.pi / sides)
        cap = Region(2 * r, 2 * r, cap_mat or mat, "cap", style=style, radius=across)
        centre = end + d * 0
        for i in range(sides):
            a, b = rim[i], rim[(i + 1) % sides]
            tri = [centre, a, b] if sign > 0 else [centre, b, a]
            uvl = [(r + float((p - end) @ e1) * sign, r - float((p - end) @ e2)) for p in tri]
            faces.append(Face(tri, d * sign, cap, uvl, "cap"))
    element(name, group, "mesh", faces, None)


# ---------------------------------------------------------------------------------------------------------------------
# The car: an ACF Center Flow covered hopper of 4,600 cu ft with three bays and three long trough hatches, as built in
# the early 1970s: dry bulk only (grain and the like), loaded through the hatches along the roof and emptied by
# gravity through a gate under each bay. The body is its own frame: a rounded tube with no centre sill through it,
# a slope sheet closing each end over the truck, a stub sill and a deck under each slope, and an end frame with the
# ladders standing beyond it. A running board each side of the hatches with a platform across each end. On the B end
# the handbrake, the air reservoir, the brake cylinder and the valve under the slope. 100 ton trucks on 36 in
# wheels: the DOT-111's trucks and coupler. Sizes in px.
#
# Everything is measured off the reference model (ATSF ACF Centerflow 3 Bay long hatch, an OBJ in metres: 20.906 px
# per metre). Its own stencils say built 1-73, 4600 cu ft, 10 ft 8 in wide, 15 ft 2 in high, 36 in wheels, and its
# thirteen running board supports a side are those of cars built before 1975.
#
# Its length is not kept. The model is 52 ft 7 in over its strikers and 55 ft 0 in over its own couplers' pulling
# faces; real ACF 4,600 cu ft cars stand in the Equipment Register at 58 ft 1 in outside length (and the builder's
# shorter 4,650 cu ft car at 53 ft 11 in over the pulling faces, which the Register calls 54 ft). As on the other
# models the published length wins: everything along the car is made LONG times the model's (2.66 % more), which puts
# the mod's couplers' pulling faces 58 ft 1 in apart. Trucks and couplers are moved, not stretched. No truck centres
# were found published; they follow the same stretch (42 ft 5 in). --model-sizes builds the car at the model's own
# length and truck centres (52 ft 7 in over the strikers, 41 ft 4 in) instead.
# The B end, with the handbrake, points to +z.
# Paint: the model's mineral brown all over, the roof and the end frames a shade darker, everything under the body
# and under the slopes darker still, the running boards bare grating. The owner's name and reporting mark are not
# painted: white strokes stand where they go. The model leaves the car number blank; one is painted.
RAIL_HEAD = (15, 19)            # a rail head, across from the track centre: the wheel tread sits on exactly this
WHEEL_R = 9.56                  # 36 in wheels
TRUCK_Z = 131.62                # the model's: 41 ft 4 in between truck centres (before LONG)
AXLE_Z = 18.6                   # 5 ft 10 in truck wheelbase
E = 167.6                       # the model's: a striker, where the coupler's shank comes out: 52 ft 7 in over the strikers (before LONG)
END = {-1: E, 1: E}
COUPLER_Y = 18.3                # the coupler's centre line, 34 1/2 in above the rail
COUPLER_REACH = 13              # from a striker to the coupler's pulling face
BELLY = 136.8                   # from the middle to the wall under each slope sheet: the body's full section ends there
                                # (the model's wall is at 136.4 and its side sheets run 0.75 px past it: this is between)
SHELL = 164.1                   # from the middle to the body's end
# The body's section, right half, going up: the belly from the floor to the top chord, then the top chord and roof.
LOWER = [(30.0, 22.2), (32.6, 37.1), (33.7, 46.3), (33.6, 56.7), (33.0, 64.4), (30.7, 76.7)]
UPPER = [(30.7, 76.7), (30.7, 84.1), (24.8, 87.9), (17.3, 91.2), (8.3, 93.4), (0.0, 93.9)]
SLOPE = 1.0255                  # a slope sheet's rise for each px out: 45.7 degrees
SLOPE_TOP = (163.5, 76.7)       # where it meets the end sheet (z, y): 0.4 px out from the model's, for the same reason
SEAMS = [-121.0, -80.7, -40.3, 0.0, 40.3, 80.7, 121.0]      # the side sheets' joints
BAYS = ((-87.9, 1), (0.2, -1), (87.45, -1))                 # each bay's middle, and which way its gate's frame runs on
HATCHES = ((-143.5, -54.4), (-44.8, 44.3), (53.2, 142.3))  # the three trough hatches: their coamings, end to end
ROUND = ((0.0, 0.0), (1.8, 0.3), (3.5, 1.1), (4.8, 2.3), (5.8, 3.8), (6.3, 5.5))    # a coaming's rounded end: across, and how far in from the end
BARS = (-130.6, -98.9, -66.8, -31.9, -0.2, 31.85, 66.0, 97.8, 129.8)     # their hold-down bars
BOARD = (11.4, 25.6)            # a running board, across
BOARD_Y = 94.1                  # its top
BOARD_END = 152.1               # where the platform across each end starts
SUPPORTS = (-150.4, -125.6, -100.9, -76.25, -52.5, -27.4, 0.1, 27.4, 52.5, 76.25, 100.9, 125.6, 150.4)     # every other one is a heavier bracket
FRAME = (164.1, 165.8)          # the end frame, along the car
STILE = {True: 20.45, False: 20.85}                     # the end ladders' inner stiles, across: the tall ladder's, the short one's
STRAP = {True: 30.1, False: 30.55}                      # the end frame's corner straps, across: on the tall ladder's side, on the other
RUNGS = (24.1, 34.2, 43.8, 53.0, 63.1, 73.1, 82.1)         # the tall end ladder's rungs; the short one has the first three
SIDE_POST = 157.6               # the post each side ladder's inner ends stand on
SIDE_RUNGS = (32.9, 43.1, 52.3)   # the side ladders' rungs: their bars; each bar's ends rise 1.4 px to where they are fixed
CAR_NUMBER = "314275"
SIZES = "model" if "--model-sizes" in sys.argv else "published"
PULLING = 370.12                # 58 ft 1 in over the couplers' pulling faces, as published
LONG = 1.0 if SIZES == "model" else (PULLING / 2 - COUPLER_REACH) / E     # how much longer than the model's everything along the car is
TZ, EZ = round(TRUCK_Z * LONG, 2), round(E * LONG, 2)                    # where a truck's centre and a striker come to
CARGO = dict(kind="dry bulk", commodity="grain and other free-flowing dry bulk", capacity_cu_ft=4600, capacity_m3=130.3,
             blocks_at_model_scale=291, bays=3,
             load="through the three trough hatches along the roof", unload="by gravity through the gate under each bay",
             load_at=[[0, 95.3, round((a + b) / 2 * LONG, 2)] for a, b in HATCHES],     # the middle of each hatch cover
             unload_at=[[0, 5.9, round(z * LONG, 2)] for z, way in BAYS])               # under the middle of each gate
PIVOTS = {}


# Every part of the car is made of boxes, solids and cylinders. Each takes its place along the car times STRETCH[0]:
# LONG for the car's own parts, 1 while a truck or a coupler is being built (rigid()), which are only moved. What
# is said about a part along the car (its decals, its sheet joints, which way its faces look) is stretched with it.
STRETCH = [LONG]
_box, _solid, _cylinder = box, solid, cylinder


def _along(p):
    return (p[0], p[1], p[2] * STRETCH[0])


def _marks(decals, splits):
    k = STRETCH[0]
    decals = decals and [(tag, kind, _along(p0), _along(p1)) for tag, kind, p0, p1 in decals]
    splits = splits and {tag: per and {axis: [v * k for v in values] if axis == "z" else values for axis, values in per.items()}
                         for tag, per in splits.items()}
    return decals, splits


def box(name, group, mat, x0, x1, y0, y1, z0, z1, decals=None, splits=None, mats=None):
    decals, splits = _marks(decals, splits)
    _box(name, group, mat, x0, x1, y0, y1, z0 * STRETCH[0], z1 * STRETCH[0], decals=decals, splits=splits, mats=mats)


def solid(name, group, mat, polys, decals=None, splits=None, mats=None, hints=None, cast=False, along=None):
    decals, splits = _marks(decals, splits)
    polys = [[V(*_along(q)) for q in poly] for poly in polys]
    hints = hints and [V(h[0], h[1], h[2] / STRETCH[0]) for h in hints]
    along = None if along is None else V(*_along(along))
    _solid(name, group, mat, polys, decals=decals, splits=splits, mats=mats, hints=hints, cast=cast, along=along)


def cylinder(name, group, mat, axis, start, length, radius, *more, **kw):
    _cylinder(name, group, mat, axis, _along(start), length * (STRETCH[0] if axis == "z" else 1.0), radius, *more, **kw)


def rigid(build, group, z, *more):
    k, STRETCH[0] = STRETCH[0], 1.0
    try:
        build(group, z, *more)
    finally:
        STRETCH[0] = k


# An AAR Type E knuckle coupler, for any stock: built looking out from an end, along `out` (-1 towards -z, 1 towards
# +z) from where its shank leaves the striker at z0, its centre line at height yc. Sizes are across to the right (r,
# seen from behind it), up from the centre line, and out (u). The shank; the head with its horn on top; on the left the
# guard arm, set further out than the knuckle is so the other coupler's knuckle comes in beside it; on the right the
# knuckle on its pin, its nose turned in across the throat. The nose's inner face is the pulling face, COUPLER_REACH
# out: two couplers meet there, each nose hooked behind the other's. Either end's coupler is the other's turned half
# way round, so the knuckle is always on the right.
def coupler(group, z0, out, yc):
    xs, zs = (lambda r: -out * r), (lambda u: z0 + out * u)

    def part(name, mat, r0, r1, y0, y1, u0, u1, **kw):
        box(name, group, mat, *sorted((xs(r0), xs(r1))), yc + y0, yc + y1, *sorted((zs(u0), zs(u1))), **kw)

    def plan(name, mat, points, y0, y1):
        prism(name, group, mat, [(xs(r), zs(u)) for r, u in points], yc + y0, yc + y1, axis="y")

    part("shank", "steel", -1.7, 1.7, -1.4, 1.4, 0, 7.5)
    plan("head", "steel", [(-2.6, 7.5), (2.6, 7.5), (3.7, 8.6), (3.7, 10.5), (-5.8, 10.5), (-5.8, 9.6)], -2.9, 2.9)
    part("horn", "steel", -1.5, 1.5, 2.9, 4.1, 7.8, 9.8)
    plan("guard_arm", "steel", [(-5.8, 10.5), (-4.2, 10.5), (-4.3, 13.5), (-5.6, 14.1), (-6.1, 12.4)], -2.6, 2.6)
    plan("knuckle", "steel", [(1.9, 10.5), (3.7, 10.5), (3.9, 12.6), (3.3, 14.6), (2.0, 14.8)], -2.9, 2.9)
    part("knuckle_nose", "steel", 0.2, 2.0, -2.9, 2.9, COUPLER_REACH, 14.8)
    part("lock", "steel", -0.6, 1.9, -2.0, 2.0, 10.5, 11.1)
    cylinder("knuckle_pin", group, "gen", "y", (xs(2.8), yc - 3.5, zs(11.5)), 7.2, 0.7, 6)


# A convex solid from the planes that bound it ({name: (normal, how far out along it)}), with some of its edges
# rounded off: for each of `rounds` (one face, the other, how far back from the edge the rounding starts on each)
# three flats in place of the edge, as chords of the arc. Gives the faces' corners, which way each looks, and the tag
# solid() will give each named face (a rounding's three flats are named (one face, the other, 0 to 2)). Faces named
# in `skip` are left out: those that stand against another part.
def hull(planes, rounds=(), flats=3, skip=()):
    names, N, D = [], [], []
    for key, (n, d) in planes.items():
        n = V(*n)
        names.append(key); N.append(n / np.linalg.norm(n)); D.append(d / np.linalg.norm(n))
    for a, b, back in rounds:
        (na, da), (nb, db) = [(N[names.index(k)], D[names.index(k)]) for k in (a, b)]
        phi = math.acos(float(na @ nb))
        r = back / math.tan(phi / 2)
        for i in range(flats):
            th = phi * (i + 0.5) / flats
            al, be = math.sin(phi - th) / math.sin(phi), math.sin(th) / math.sin(phi)
            names.append((a, b, i)); N.append(al * na + be * nb); D.append(al * (da - r) + be * (db - r) + r * math.cos(phi / flats / 2))
    N, D = np.array(N), np.array(D)
    corners = []
    for i in range(len(N)):
        for j in range(i + 1, len(N)):
            for k in range(j + 1, len(N)):
                A = N[[i, j, k]]
                if abs(np.linalg.det(A)) < 1e-6:
                    continue
                p = np.linalg.solve(A, D[[i, j, k]])
                if (N @ p <= D + 1e-6).all() and not any(np.linalg.norm(p - q) < 1e-5 for q in corners):
                    corners.append(p)
    polys, hints, tags = [], [], {}
    for i, key in enumerate(names):
        on = [p for p in corners if abs(N[i] @ p - D[i]) < 1e-5]
        if len(on) < 3 or key in skip:
            continue
        mid = np.mean(on, 0)
        u = np.cross(N[i], V(0, 1, 0) if abs(N[i][1]) < 0.9 else V(1, 0, 0)); u /= np.linalg.norm(u)
        v = np.cross(N[i], u)
        on.sort(key=lambda p: math.atan2((p - mid) @ v, (p - mid) @ u))
        area = abs(sum(float(np.cross(on[k] - mid, on[(k + 1) % len(on)] - mid) @ N[i]) for k in range(len(on)))) / 2
        if area < 1e-3:
            continue
        tags[key] = NAMES.get(tuple(int(round(c)) for c in N[i]) if max(abs(N[i])) > 0.9999 else None, "side%d" % len(polys))
        polys.append(on); hints.append(N[i])
    return polys, hints, tags


# Where the belly's side is at a height: its distance out from the middle of the car.
def belly_x(y):
    for (x0, y0), (x1, y1) in zip(LOWER, LOWER[1:]):
        if y0 <= y <= y1:
            return x0 + (x1 - x0) * (y - y0) / (y1 - y0)
    raise ValueError(y)


# The faces just made that are flats of one curved sheet: no edge is painted along them where one flat meets the
# next, and each is a step lighter or darker by the way it faces (given for each face's tag).
def curved(tones, joints=()):
    for face in ELEMENTS[-1]["faces"]:
        if face.tag in tones:
            region = face.region
            region.spec.update(sheet=True, tone=tones[face.tag])
            if joints:
                # The sheet's joints (at these z) on the same px of the car's length on every flat, whichever way the
                # flat's texels run (a texel is 1 px, counted from the flat's end), so that a joint is one line across
                # the ridge: the joint's dark texel is the one before the mark, or the one after it going against z.
                zs = [p[2] for p in face.verts]
                against = face.frame[0][2] < -0.5
                marks = [round(z * STRETCH[0] - min(zs)) for z in joints]
                region.spec.update(against=against, splits={"u": [round(max(zs) - min(zs) - b) + 1 for b in marks] if against else marks, "v": []})


# Leaves out faces of the part just made that stand against another part and are never seen: they would only take
# room on the sheet. (A box that loses a face is written as a mesh.)
def hide(*tags):
    part = ELEMENTS[-1]
    part["faces"] = [face for face in part["faces"] if face.tag not in tags]
    part["kind"] = "mesh"


# A rail: a square bar `thick` across bent along the points given (x, y, z), one four-sided piece a leg, mitred where
# two legs meet so no two faces lie in one plane. An end is closed unless it is said to stand against something.
def tube(name, group, mat, points, thick=1.0, caps=(True, True)):
    p = [V(*q) for q in points]
    d = [(b - a) / np.linalg.norm(b - a) for a, b in zip(p, p[1:])]
    # Two of its sides lie in the plane of its first bend (or, if it is straight, square to the axes).
    a = np.cross(d[0], d[1]) if len(d) > 1 and np.linalg.norm(np.cross(d[0], d[1])) > 1e-6 else np.cross(V(0, 1, 0) if abs(d[0][1]) < 0.9 else V(1, 0, 0), d[0])
    a = a / np.linalg.norm(a)
    b = np.cross(d[0], a)
    ring = [p[0] + (i * a + j * b) * thick / 2 for i, j in ((1, 1), (-1, 1), (-1, -1), (1, -1))]
    for i in range(len(d)):
        m = d[i] + d[i + 1] if i + 1 < len(d) else d[i]
        m = m / np.linalg.norm(m)
        nxt = [q + d[i] * (((p[i + 1] - q) @ m) / (d[i] @ m)) for q in ring]
        polys = [[ring[k], ring[(k + 1) % 4], nxt[(k + 1) % 4], nxt[k]] for k in range(4)]
        hints = [(ring[k] + ring[(k + 1) % 4]) / 2 - p[i] for k in range(4)]
        if i == 0 and caps[0]:
            polys.append(ring); hints.append(-d[0])
        if i == len(d) - 1 and caps[1]:
            polys.append(nxt); hints.append(d[-1])
        solid("%s_%d" % (name, i) if len(d) > 1 else name, group, mat, polys, hints=hints)
        ring = nxt


# A 100 ton three-piece truck (a Barber S-2 by its shape), measured off the reference model's. Each side frame is one
# casting: a level top from pedestal to pedestal, a pedestal's two legs down either side of each journal, and the
# bottom member sloping in from each inner leg to the spring seat under the middle. Its three windows are painted:
# the middle one behind the bolster's end and the springs under it, a three-cornered one each side. A roller bearing
# on each axle end, turning with the axle. Between the frames the bolster, a brake beam each side of it, and a shoe
# on the inner side of every wheel.
def truck(group, zc):
    top = [(18, 16), (22, 15), (24, 12.5), (23.5, 8), (21.5, 8), (21.5, 12.5), (16, 12.5), (16, 7), (14.5, 7), (14, 9.5), (7, 4), (5.5, 3)]
    outline = top + [(-a, b) for a, b in reversed(top)]
    for side in (-1, 1):
        s = "l" if side < 0 else "r"
        x = lambda a, b: (min(side * a, side * b), max(side * a, side * b))
        out = "east" if side > 0 else "west"
        outer = lambda *caps: caps if side > 0 else caps[::-1]
        windows = [(out, "dot", (0, 5, zc - 5), (0, 15, zc + 5))]
        for e in (-1, 1):
            for row, far in enumerate((13, 13, 12, 11, 10, 9, 8)):
                windows.append((out, "dot", (0, 14 - row, zc + e * 7), (0, 15 - row, zc + e * far)))
        casting(f"side_frame_{s}", group, "steel", [(zc + a, b) for a, b in outline], *x(19.6, 23.4), decals=windows)
        box(f"bolster_end_{s}", group, "steel", *x(19.4, 24), 10, 14.6, zc - 4.4, zc + 4.4)
        box(f"springs_{s}", group, "gen", *x(20.2, 23.8), 5, 10, zc - 4.4, zc + 4.4, decals=[(out, "coils", (0, 5, zc - 4.4), (0, 10, zc + 4.4))])
        for end in (-1, 1):
            za = zc + end * AXLE_Z
            box(f"brake_shoe_{s}{end}", group, "steel", *x(15.3, 18.7), 6.6, 12.6, *sorted((za - end * (WHEEL_R + 0.2), za - end * (WHEEL_R + 1.7))))
    box("bolster", group, "shade", -19.6, 19.6, 9.6, 14.6, zc - 4.4, zc + 4.4)
    for end in (-1, 1):
        za = zc + end * AXLE_Z
        box(f"brake_beam_{end}", group, "shade", -15.3, 15.3, 8.4, 10.2, *sorted((za - end * (WHEEL_R + 1.7), za - end * (WHEEL_R + 3.2))))
        wheelset = f"{group}/wheelset_{'front' if end < 0 else 'rear'}"
        PIVOTS[wheelset] = (0, WHEEL_R, za)
        cylinder("axle", wheelset, "gen", "x", (-19.6, WHEEL_R, za), 39.2, 1.6, caps=(None, None))
        for side in (-1, 1):
            s = "l" if side < 0 else "r"
            outer = lambda *caps: caps if side > 0 else caps[::-1]
            # The tread is the rail head's width and stands on it; the flange hangs 1 px inside it, in the flangeway.
            cylinder(f"wheel_{s}", wheelset, "gen", "x", (min(side * RAIL_HEAD[0], side * RAIL_HEAD[1]), WHEEL_R, za), 4, WHEEL_R, 16,
                     caps=("wheel", "wheel"), cap_mat="steel")
            cylinder(f"flange_{s}", wheelset, "gen", "x", (min(side * 14, side * 15), WHEEL_R, za), 1, WHEEL_R + 1, 16,
                     caps=("wheel", "wheel"), cap_mat="steel")
            cylinder(f"bearing_{s}", wheelset, "gen", "x", (min(side * 19.4, side * 24.2), WHEEL_R, za), 4.8, 2.4, 12, caps=outer("plain", "bearing"))


def build():
    shell, frame, fit, rails = "body/shell", "body/frame", "body/fittings", "body/rails"
    T, S = TRUCK_Z, SLOPE
    seams = {"z": SEAMS}
    cut = S * SLOPE_TOP[0] - SLOPE_TOP[1]           # a slope sheet's plane: S * |z| - y = cut

    # The belly: the body's full section from wall to wall, five flats up each side. Its floor shows between the
    # bays; its ends are the walls under the slope sheets. On each side, as you face it: at the left white strokes
    # for the reporting mark with the car number after them and three lines of weights under them; in the middle a
    # white stroke for each letter of the owner's name; at the right the small print.
    lower = LOWER + [(-a, b) for a, b in reversed(LOWER)]
    paint = []
    for s, (a0, a, b, c) in ((1, ("side0", "side1", "east", "side3")), (-1, ("side10", "side9", "west", "side7"))):
        at = lambda y, z: (s * belly_x(y), y, s * z)
        paint += [(b, "streaks:4444", at(53.6, 116), at(46.6, 97)), (b, "midnum:" + CAR_NUMBER, at(53.6, 94), at(46.6, 94 - 5 * len(CAR_NUMBER) + 1)),
                  (a, "print", at(44.5, 116), at(37.5, 85)), (a, "print", at(46.0, -111), at(38.2, -135)), (a0, "print", at(36.8, -111), at(30.0, -129.6))]
        paint += [(tag, "strokes:13,12,13,9,12,13,12", at(62.5, 48), at(43.5, -48)) for tag in (a, b, c)]
    # In each wall, low in the middle, a round opening.
    paint += [(wall, "hole", (-4.3, 33.9, 0), (4.3, 25.1, 0)) for wall in ("north", "south")]
    prism("belly", shell, "brown", lower, -BELLY, BELLY, decals=paint, splits={"sides": seams, "east": seams, "west": seams, "down": seams},
          mats={"north": "under", "south": "under", "down": "under"})
    hide("up")
    step = {"side0": -5, "side1": -3, "east": 0, "side3": 3, "side4": 5, "side6": 5, "side7": 3, "west": 0, "side9": -3, "side10": -5}
    curved(step, SEAMS)

    # The top chord and the roof over it, from end to end: a flat strip up each side, four flats up each side of the
    # roof to its ridge, and an end sheet across each end. (Its underside is inside the body but for 1 px at each
    # end, which a lip closes.)
    upper = UPPER + [(-a, b) for a, b in reversed(UPPER[:-1])]
    prism("roof", shell, "brown", upper, -SHELL, SHELL, splits={"sides": seams, "east": seams, "west": seams},
          mats={"side%d" % i: "dark" for i in range(1, 9)})
    hide("down")
    curved({"east": 7, "west": 7, "side1": -4, "side2": -1, "side3": 2, "side4": 4, "side5": 4, "side6": 2, "side7": -1, "side8": -4}, SEAMS)

    for end, e in ((-1, "front"), (1, "rear")):
        z = lambda a, b: (min(end * a, end * b), max(end * a, end * b))
        face, back = ("north", "south") if end < 0 else ("south", "north")
        box(f"end_sheet_lip_{e}", shell, "brown", -30.7, 30.7, 76.4, 76.7, *z(SLOPE_TOP[0], SHELL))
        hide("up")

        # Over each truck the body's sides run on above the slope sheet, which closes the end: from the wall's
        # top up and out to the foot of the end sheet. A small stencil on the sheet.
        planes = {"back": ((0, 0, -end), -BELLY), "top": ((0, 1, 0), LOWER[-1][1]), "slope": ((0, -1, end * S), cut)}
        for i, ((x0, y0), (x1, y1)) in enumerate(zip(LOWER[1:], LOWER[2:])):
            planes["r%d" % i] = ((y1 - y0, x0 - x1, 0), (y1 - y0) * x0 + (x0 - x1) * y0)
            planes["l%d" % i] = ((y0 - y1, x0 - x1, 0), (y1 - y0) * x0 + (x0 - x1) * y0)
        polys, hints, tags = hull(planes, skip=("back", "top"))
        solid(f"slope_{e}", shell, "brown", polys, hints=hints, mats={tags["slope"]: "under"},
              decals=[(tags["slope"], "print", (-11, 74.96, end * 161.4), (11, 66.86, end * 153.5))])
        curved({tags[k + str(i)]: tone for k in "rl" for i, tone in enumerate((-3, 0, 3, 5)) if k + str(i) in tags})
        # The sheet's foot is rolled in to the wall: two more flats under the slope's last 7 px.
        planes = {"back": ((0, 0, -end), -BELLY), "main": ((0, 1, -end * S), -cut), "roll": ((0, -1, end * 1.2131), 1.2131 * (BELLY + 1.0) - 49.2),
                  "foot": ((0, -1, end * 2.9), 2.9 * BELLY - 46.3)}
        for i, ((x0, y0), (x1, y1)) in enumerate(zip(LOWER[1:4], LOWER[2:5])):
            planes["r%d" % i] = ((y1 - y0, x0 - x1, 0), (y1 - y0) * x0 + (x0 - x1) * y0)
            planes["l%d" % i] = ((y0 - y1, x0 - x1, 0), (y1 - y0) * x0 + (x0 - x1) * y0)
        polys, hints, tags = hull(planes, skip=("back", "main"))
        solid(f"slope_foot_{e}", shell, "brown", polys, hints=hints, mats={tags["roll"]: "under", tags["foot"]: "under"})
        # Under each slope two ribs, one each side, from the wall's foot by the middle up and out to the top
        # corners: a V across the end. Each fills from the slope sheet out to the line from the wall's foot to the
        # end sheet's.
        for side in (-1, 1):
            s = "l" if side < 0 else "r"
            edge = (SHELL - 136.4) / (LOWER[-1][1] - 24.8)
            planes = {"in": ((-side, 0.468, 0), 8.36), "out": ((side, -0.468, 0), -5.96), "back": ((0, 0, -end), -BELLY),
                      "slope": ((0, 1, -end * S), -cut), "edge": ((0, -edge, end), 136.4 - edge * 24.8), "side": ((side, 0, 0), 30.0),
                      "floor": ((0, -1, 0), -24.8)}
            polys, hints, tags = hull(planes, skip=("back", "slope", "floor"))
            solid(f"slope_rib_{e}_{s}", frame, "under", polys, hints=hints)

        # The end's underframe: a deck from the wall to the end with a lip across its end, the stub sill under it
        # from inboard of the truck out to the striker, the centre plate on the truck's bolster.
        box(f"end_deck_{e}", frame, "under", -30.0, 30.0, 22.2, 24.8, *z(BELLY, SHELL))
        hide(back, "east", "west")
        box(f"end_sill_{e}", frame, "dark", -30.0, 30.0, 24.8, 27.6, *z(SHELL - 1.1, SHELL))
        hide("down", "east", "west")
        prism(f"stub_sill_{e}", frame, "under", [(end * 113.2, 22.2), (end * SHELL, 22.2), (end * SHELL, 15.1), (end * 118.8, 15.1)], -4.25, 4.25, axis="x")
        hide("up", face)
        box(f"striker_{e}", frame, "under", -4.25, 4.25, 15.1, 22.2, *z(SHELL, E), decals=[(face, "dot", (-2.9, 16.5, 0), (2.9, 19.9, 0))])
        hide(back)
        cylinder(f"centre_plate_{e}", frame, "shade", "y", (0, 14.6, end * TZ / LONG), 0.5, 4.2, 12, caps=(None, None))

        # The end frame: a strap up each corner, bent in over the roof's shoulders and across the top. The end
        # ladders stand in it: the tall one on the left as you face the end, a short one on the right, each between
        # its own stile and the corner strap; a hand rail across at mid height; a grating to stand on at the foot.
        a, b = -end * STRAP[True], end * STRAP[False]
        arch = [(a, 18.8), (a, 84.05), (a + end * 5.5, 93.3), (b - end * 5.5, 93.3), (b, 84.05), (b, 18.8)]
        pipe(f"end_frame_{e}", rails, "dark", arch, "xy", *z(*FRAME), thick=0.75)
        for tall, sx in ((True, -end), (False, end)):
            n = "tall" if tall else "short"
            xs = lambda a, b: (min(sx * a, sx * b), max(sx * a, sx * b))
            box(f"end_ladder_stile_{e}_{n}", rails, "dark", *xs(STILE[tall] - 0.7, STILE[tall] + 0.7), 26.0, 92.9 if tall else 51.1, *z(FRAME[0], FRAME[0] + 1.2))
            for i, at in enumerate(RUNGS if tall else RUNGS[:3]):
                box(f"end_ladder_rung_{e}_{n}{i}", rails, "dark", *xs(STILE[tall] - 0.7, STRAP[tall] + 0.375), at - 0.35, at + 0.35, *z(FRAME[1] + 0.05, FRAME[1] + 0.75))
        box(f"end_hand_rail_{e}", rails, "dark", *sorted((a + end * 0.375, b - end * 0.375)), 50.3, 50.9, *z(FRAME[0] + 0.1, FRAME[0] + 0.7))
        hide("east", "west")
        box(f"end_platform_{e}", rails, "walk", -19.1, 19.1, 26.5, 27.2, *z(SHELL, SHELL + 4.6),
            decals=[("up", "grate", (-19.1, 0, end * SHELL), (19.1, 0, end * (SHELL + 4.6)))])
        hide(back)

        # At each corner a side ladder between the corner strap and a post under the slope's edge: three rungs and
        # a grab iron on the side sill, each standing out from the side; a sill step under the corner, a strap
        # stirrup; and a jacking pad on the side sill by the truck.
        for side in (-1, 1):
            s = "l" if side < 0 else "r"
            x = lambda a, b: (min(side * a, side * b), max(side * a, side * b))
            box(f"side_ladder_post_{e}_{s}", rails, "dark", *x(29.9, 31.1), 27.6, 71.0, *z(SIDE_POST - 0.6, SIDE_POST + 0.6))
            hide("down")
            for i, at in enumerate(SIDE_RUNGS):
                loop = [(side * 30.6, at + 1.4, end * 165.0), (side * 32.55, at, end * 165.0), (side * 32.55, at, end * SIDE_POST), (side * 30.6, at + 1.4, end * SIDE_POST)]
                tube(f"side_ladder_rung_{e}_{s}{i}", rails, "dark", loop, 0.65, caps=(False, False))
            loop = [(side * 32.0, 25.4, end * 163.7), (side * 33.7, 24.1, end * 163.7), (side * 33.7, 24.1, end * 155.4), (side * 32.0, 25.4, end * 155.4)]
            tube(f"sill_grab_{e}_{s}", rails, "dark", loop, 0.65, caps=(False, False))
            for i, at in enumerate((SHELL - 0.15, 157.05)):
                box(f"sill_step_{e}_{s}_leg{i}", rails, "dark", *x(30.3, 31.7), 10.9, 20.4, *z(at, at + 0.5))
                hide("up")
            box(f"sill_step_{e}_{s}_tread", rails, "dark", *x(30.3, 31.7), 10.9, 11.4, *z(157.55, SHELL - 0.15))
            hide("north", "south")
            slot = [("east" if side > 0 else "west", "dot", (0, 19.8, end * 123.0), (0, 18.3, end * 126.2))]
            box(f"jacking_pad_{e}_{s}", frame, "brown", *x(31.8, 32.5), 17.7, 23.3, *z(122.5, 126.7), decals=slot)

        # On the roof at each end the running boards join in a platform across the car, stepped up over the ridge,
        # with a short length standing out beyond the end sheet.
        box(f"roof_platform_{e}", rails, "walk", -7.3, 7.3, 94.5, 95.2, *z(BOARD_END, FRAME[1] - 0.2),
            decals=[("up", "grate", (-7.3, 0, end * BOARD_END), (7.3, 0, end * (FRAME[1] - 0.2)))])
        hide("east", "west")
        for side in (-1, 1):
            s = "l" if side < 0 else "r"
            ramp = [(side * 7.3, 94.5), (side * 7.3, 95.2), (side * BOARD[0], BOARD_Y), (side * BOARD[0], BOARD_Y - 0.7)]
            prism(f"roof_platform_ramp_{e}_{s}", rails, "walk", ramp, *z(BOARD_END, FRAME[1] - 0.2),
                  decals=[("side1", "grate", (side * 7.3, 95.2, end * BOARD_END), (side * BOARD[0], BOARD_Y, end * (FRAME[1] - 0.2)))])
            hide("east", "west")
        box(f"roof_platform_end_{e}", rails, "walk", -6.0, 6.0, 94.5, 95.2, *z(FRAME[1] - 0.2, 170.8),
            decals=[("up", "grate", (-6.0, 0, end * (FRAME[1] - 0.2)), (6.0, 0, end * 170.8))])
        hide(back)
        for side in (-1, 1):
            s = "l" if side < 0 else "r"
            bracket = [(end * FRAME[1], 92.8), (end * 170.8, 93.8), (end * 170.8, 94.5), (end * FRAME[1], 94.5)]
            prism(f"roof_platform_bracket_{e}_{s}", rails, "dark", bracket, *sorted((side * 5.43, side * 5.88)), axis="x")
            hide("up", back)
        PIVOTS[f"coupler_{e}"] = (0, COUPLER_Y, end * EZ)
        rigid(coupler, f"coupler_{e}", end * EZ, end, COUPLER_Y)

    # The side sills: a rolled section along the foot of each side from end to end.
    for side in (-1, 1):
        s = "l" if side < 0 else "r"
        x = lambda a, b: (min(side * a, side * b), max(side * a, side * b))
        sill = [(side * 30.0, 20.4), (side * 32.1, 20.4), (side * 32.1, 25.8), (side * 30.7, 27.6), (side * 30.0, 27.6)]
        prism(f"side_sill_{s}", frame, "brown", sill, -SHELL, SHELL, splits={"sides": seams, "east": seams, "west": seams, "down": seams})

        # A running board each side of the hatches, a grating, on thirteen supports from the roof.
        z0, z1 = -(FRAME[1] - 0.2), FRAME[1] - 0.2
        box(f"running_board_{s}", rails, "walk", *x(*BOARD), BOARD_Y - 0.7, BOARD_Y, z0, z1,
            decals=[("up", "grate", (side * BOARD[0], 0, z0), (side * BOARD[1], 0, z1))])
        for i, at in enumerate(SUPPORTS):
            half = 0.75 if i % 2 == 0 else 0.3
            box(f"running_board_support_{s}{i}", rails, "dark", *x(24.1, 25.2), 87.3, BOARD_Y - 0.7, at - half, at + half)
            hide("up", "down")

    # The three bays: under the floor each narrows to its outlet; under that the gate's frame; a gate box on each
    # side slope.
    for i, (zc, way) in enumerate(BAYS):
        half = lambda y: (12.1 + (y - 8.5) * 18.0 / 17.6, 4.85 + (y - 8.5) * 16.55 / 17.6)
        (xa, za), (xb, zb) = half(22.2), half(8.5)
        top = [V(-xa, 22.2, zc - za), V(xa, 22.2, zc - za), V(xa, 22.2, zc + za), V(-xa, 22.2, zc + za)]
        low = [V(-xb, 8.5, zc - zb), V(xb, 8.5, zc - zb), V(xb, 8.5, zc + zb), V(-xb, 8.5, zc + zb)]
        solid(f"bay_{i}", shell, "under", [[top[k], top[(k + 1) % 4], low[(k + 1) % 4], low[k]] for k in range(4)] + [low])
        # The gate's frame: a rail down each side of the outlet, running on 2.9 px to one side where a plate
        # closes its end; open at the other end and underneath, the outlet's own bottom showing between the rails.
        ext = (zc - zb - 2.9, zc + zb) if way < 0 else (zc - zb, zc + zb + 2.9)
        for side in (-1, 1):
            s = "l" if side < 0 else "r"
            box(f"gate_rail_{i}_{s}", fit, "under", *sorted((side * 11.35, side * 12.1)), 5.9, 8.5, *ext)
        zp = ext[0] if way < 0 else ext[1] - 0.5
        box(f"gate_end_{i}", fit, "under", -11.35, 11.35, 5.9, 8.5, zp, zp + 0.5)
        hide("east", "west")
        for side in (-1, 1):
            s = "l" if side < 0 else "r"
            zg = (zc - 3.3, zc + 2.6) if way < 0 else (zc - 2.6, zc + 3.3)
            box(f"gate_box_{i}_{s}", fit, "under", *sorted((side * 17.6, side * 20.4)), 13.7, 16.4, *zg)

    # The three trough hatch covers along the ridge, each held down by three bars across it.
    for i, (a, b) in enumerate(HATCHES):
        mid = {"z": [(a + b) / 2]}
        for name, k, grow, y0, y1 in (("coaming", 1.0, 0.0, 93.2, 94.3), ("cover", 5.7 / 6.3, -0.6, 94.3, 95.3)):
            near = [(x * k, a - grow + dz * k) for x, dz in ROUND]
            far = [(x * k, b + grow - dz * k) for x, dz in ROUND]
            plan = near[::-1] + [(-x, zz) for x, zz in near[1:]] + [(-x, zz) for x, zz in far[::-1]] + far[1:]
            prism(f"hatch_{name}_{i}", fit, "dark", plan, y0, y1, axis="y", splits={"up": mid, "east": mid, "west": mid})
            hide("down")
    for i, at in enumerate(BARS):
        pipe(f"hatch_bar_{i}", fit, "dark", [(-10.6, 93.55), (-7.85, 94.15), (-6.2, 95.7), (7.6, 95.7), (7.75, 93.7)], "xy", at - 0.8, at + 0.8, thick=0.8)

    # On the B end: the handbrake left of the middle on the end frame (its housing, the plate that ties it to the
    # ladder, its wheel facing out); under the slope the air reservoir across the car on the wall, the brake
    # cylinder along the deck on the left, and the valve on the deck at the right-hand corner.
    brake = [(-10.1, 40.4), (-4.8, 40.4), (-4.8, 51.0), (-5.5, 52.6), (-6.1, 52.9), (-8.8, 52.9), (-9.4, 52.6), (-10.1, 51.0)]
    prism("brake_housing", fit, "dark", brake, FRAME[0], FRAME[1] + 0.1)
    box("brake_plate", fit, "dark", -(STILE[True] - 0.7), -10.1, 40.6, 47.8, FRAME[0] + 1.1, FRAME[0] + 1.7)
    hide("east", "west")
    cylinder("brake_hub", fit, "dark", "z", (-7.3, 50.2, FRAME[1] + 0.1), 0.8, 1.0, 8, caps=(None, None))
    cylinder("brake_wheel", fit, "dark", "z", (-7.3, 50.2, FRAME[1] + 0.9), 0.8, 5.2, 12, caps=("handwheel", "handwheel"))
    cylinder("air_reservoir", fit, "under", "x", (-8.0, 44.7, 141.2), 15.8, 3.4, 10)
    cylinder("brake_cylinder", fit, "under", "z", (-12.8, 28.4, 137.0), 9.0, 3.2, 10, caps=("plain", None))
    cylinder("brake_cylinder_head", fit, "under", "z", (-12.8, 28.4, 146.0), 3.5, 3.2, 10, caps=(None, "plain"), radius_end=0.8)
    box("brake_valve", fit, "under", 17.0, 21.8, 24.8, 32.4, 155.4, 162.3)
    hide("down")
    box("brake_valve_bracket", fit, "under", 12.0, 17.0, 25.8, 31.6, 156.6, 161.0)
    hide("east")
    box("brake_valve_cover", fit, "under", 21.8, 27.7, 24.8, 29.1, 156.4, 161.3)
    hide("west", "down")

    PIVOTS["truck_front"], PIVOTS["truck_rear"] = (0, 14.6, -TZ), (0, 14.6, TZ)
    rigid(truck, "truck_front", -TZ)
    rigid(truck, "truck_rear", TZ)


# ---------------------------------------------------------------------------------------------------------------------
# The sheet.
def brushed(w, h, seed, runs=(1, 2)):
    rnd = random.Random(seed)
    g = np.zeros((h, w), int)
    for y in range(h):
        tone, run = 1 + rnd.randrange(2), 0
        for x in range(w):
            if run <= 0:
                tone = max(0, min(3, tone + (1 if rnd.random() < 0.5 else -1)))
                run = rnd.choice(runs)
            g[y, x] = tone
            run -= 1
    for y in range(h):
        g[y] = np.clip(g[y], g[y - 1] - 2, g[y - 1] + 2)
    # No pixel lighter or darker than all four neighbours (in place, as tools/StandTextureGen.java does it), then no
    # 2x2 checkers: one pixel of each takes the tone beside it, and the pass is run again where that changed anything.
    g = g.tolist()
    for _ in range(3):
        for y in range(h):
            row, above, below = g[y], g[y - 1], g[(y + 1) % h]
            for x in range(w):
                a, b, c, d = above[x], below[x], row[x - 1], row[(x + 1) % w]
                lo, hi = min(a, b, c, d), max(a, b, c, d)
                if row[x] < lo:
                    row[x] = lo
                elif row[x] > hi:
                    row[x] = hi
    g = np.array(g)
    for _ in range(8):
        a, b, c, d = g, np.roll(g, -1, 1), np.roll(g, -1, 0), np.roll(np.roll(g, -1, 0), -1, 1)
        ys, xs = np.nonzero((a == d) & (b == c) & (a != b))
        if not len(ys):
            break
        g[(ys + 1) % h, (xs + 1) % w] = g[ys, (xs + 1) % w]
        n = np.stack([np.roll(g, 1, 0), np.roll(g, -1, 0), np.roll(g, 1, 1), np.roll(g, -1, 1)])
        g = np.clip(g, n.min(0), n.max(0))
    return g


def ramp_tone(tones, p, i):
    t = (i + 0.5) / p
    return tones[max(0, min(6, round((1 - abs(t - 0.42) / 0.58) * 6)))]


def paint(sheet, grain, region):
    m = MATS[region.mat]
    x0, y0, w, h = region.x, region.y, region.tw, region.th
    g = grain[y0:y0 + h, x0:x0 + w]

    def put(x, y, ramp, lum):
        if 0 <= x < w and 0 <= y < h:
            sheet[y0 + y, x0 + x] = rgb(colour(ramp, lum) if ramp else lum)

    def grained(x, y, lum, step=1.5, ramp=None):
        if 0 <= x < w and 0 <= y < h:
            put(x, y, ramp or m["ramp"], lum + round((g[y, x] - 1.5) * step))

    if region.paint == "plate":
        for y in range(h):
            for x in range(w):
                put(x, y, m["ramp"], m["field"][g[y, x]] + region.spec.get("tone", 0))
        lit, dark, seam = m["edges"]
        against = region.spec.get("against", False)
        us = [0] + sorted(u for u in region.spec.get("splits", {}).get("u", []) if 2 < u < w - 2) + [w]
        vs = [0] + sorted(v for v in region.spec.get("splits", {}).get("v", []) if 2 < v < h - 2) + [h]
        if len(us) == 2 and w > 64:
            us = [round(w * i / math.ceil(w / 64)) for i in range(math.ceil(w / 64) + 1)]
        if len(vs) == 2 and h > 64:
            vs = [round(h * i / math.ceil(h / 64)) for i in range(math.ceil(h / 64) + 1)]
        for a, b in zip(us, us[1:]):
            for c, d in zip(vs, vs[1:]):
                right, bottom = b - (1 if b < w else 0), d - (1 if d < h else 0)
                if bottom - c >= 5 and region.spec.get("edges", True) and not region.spec.get("sheet"):
                    for x in range(a, right):
                        grained(x, c, lit)
                        grained(x, bottom - 1, dark)
                if right - a >= 5 and region.spec.get("edges", True):
                    for y in range(c, bottom):
                        grained(a, y, dark if against else lit)
                        grained(right - 1, y, lit if against else dark)
                if bottom - c >= 5 and right - a >= 5 and region.spec.get("edges", True) and not region.spec.get("sheet"):
                    grained(right - 1, c, m["field"][1])
                    grained(a, bottom - 1, m["field"][1])
                if b < w:
                    for y in range(c, d):
                        grained(b - 1, y, seam, 1)
                if d < h:
                    for x in range(a, b):
                        grained(x, d - 1, seam, 1)
        # A casting's face: edged along its own outline (a texel is in if its middle is).
        outline = region.spec.get("outline")
        if outline:
            def within(px, py):
                hit = False
                for (ax, ay), (bx, by) in zip(outline, outline[1:] + outline[:1]):
                    if (ay > py) != (by > py) and px < ax + (py - ay) * (bx - ax) / (by - ay):
                        hit = not hit
                return hit
            inside = np.array([[within(x + 0.5, y + 0.5) for x in range(w)] for y in range(h)])
            for y in range(h):
                for x in range(w):
                    if inside[y, x]:
                        tl = y == 0 or x == 0 or not inside[y - 1, x] or not inside[y, x - 1]
                        br = y == h - 1 or x == w - 1 or not inside[y + 1, x] or not inside[y, x + 1]
                        if tl or br:
                            grained(x, y, lit if tl and not br else dark if br and not tl else m["field"][1])
    elif region.paint == "round":
        facet, tones = region.spec["facet"], m["round"]
        for y in range(h):
            for x in range(w):
                if region.spec["band"]:
                    lum = ramp_tone(tones, h, y)
                elif facet >= 3:
                    lum = ramp_tone(tones, facet, x % facet - 0.5 + 0.5)
                else:
                    period = facet * max(1, int(14 // facet))
                    lum = ramp_tone(tones, period, x % period)
                put(x, y, m["ramp"], lum)
    elif region.paint == "cap":
        style, r = region.spec["style"], region.spec["radius"]
        cx, cy = region.w / 2 - 0.5, region.h / 2 - 0.5
        for y in range(h):
            for x in range(w):
                dx, dy = x - cx, y - cy
                dist = math.hypot(dx, dy)
                if style == "wheel":
                    if dist > r - 2.2:
                        grained(x, y, 98, 2, GEN)
                    elif dist > r - 3.2:
                        put(x, y, STEEL, 47)
                    elif dist < 1.3:
                        put(x, y, GEN, 120)
                    elif dist < 3.3:
                        grained(x, y, 86, 2, GEN)
                    else:
                        put(x, y, STEEL, MATS["steel"]["field"][g[y, x]])
                elif style == "fan":
                    if dist > r - 1.6:
                        grained(x, y, 84)
                    elif dist < 2.6:
                        grained(x, y, 75)
                    elif abs(dx) < 0.8 or abs(dy) < 0.8:
                        put(x, y, STEEL, 72)
                    else:
                        put(x, y, STEEL, 60 if int(dist) % 2 == 0 else 30)
                elif style == "bearing":
                    # A roller bearing's end cap: its rim, the ring of bolts dark inside it, the hub.
                    if dist < 1.2:
                        put(x, y, GEN, 118)
                    elif dist > r - 1.1:
                        grained(x, y, 94, 2, GEN)
                    else:
                        put(x, y, STEEL, 47 + 3 * (g[y, x] % 2))
                elif style == "handwheel":
                    # A brake wheel: its rim, its hub and five spokes (one straight up), dark between them.
                    if HANDWHEEL[min(10, y * 11 // h)][min(10, x * 11 // w)] == "#":
                        grained(x, y, 88)
                    else:
                        put(x, y, STEEL, 24 + 3 * (g[y, x] % 2))
                elif style == "hole":
                    put(x, y, STEEL, 84 if dist > r - 1.1 else 24 + 3 * (g[y, x] % 2))
                else:
                    put(x, y, m["ramp"], m["field"][g[y, x]])

    lit, dark, seam = m["edges"]
    base, coats = m, []
    for kind, (a, c, b, d) in region.decals:
        if kind.startswith("coat:"):
            coats.append((a, c, b, d, MATS[kind[5:]]))
        for y in range(c, d):
            for x in range(a, b):
                # Whatever is painted here takes the tones of the coat it lies on, if it lies on one.
                m = next((cm for ca, cc, cb, cd, cm in reversed(coats) if ca <= x < cb and cc <= y < cd), base)
                lit, dark, seam = m["edges"]
                edge_tl, edge_br = x == a or y == c, x == b - 1 or y == d - 1
                if kind.startswith("coat:"):
                    # Another paint over part of the face: its field, and the face's own lit and dark edges in it.
                    rim_tl, rim_br = x == 0 or y == 0, x == w - 1 or y == h - 1
                    put(x, y, m["ramp"], m["field"][g[y, x]])
                    if rim_tl != rim_br:
                        grained(x, y, lit if rim_tl else dark)
                elif kind.startswith("digits:"):
                    # A road number. Where it crosses a seam between doors the white is greyed, so the seam still shows.
                    text, col, row = kind[7:], (x - a) % 12, y - c
                    glyph = DIGITS.get(text[(x - a) // 12]) if (x - a) // 12 < len(text) else None
                    if glyph and col < 10 and row < 14 and glyph[row][col] == "#":
                        under = sheet[y0 + y, x0 + x].astype(int)
                        mark = rgb(colour(m["ramp"], (seam + dark) / 2))
                        put(x, y, None, 0xC2C6C1 if under.sum() < sum(mark) else PAINT_WHITE[g[y, x] // 2])
                elif kind == "stripes":
                    # Wide white bands slanting up to the right.
                    if ((x - a) + (y - c) + 3) % 14 < 7:
                        put(x, y, None, PAINT_WHITE[g[y, x] // 2])
                elif kind == "white":
                    put(x, y, None, PAINT_WHITE[g[y, x] // 2])
                elif kind.startswith("streaks:"):
                    # Lettering too small to read: a white stroke for each letter (their widths given), 1 px apart.
                    marks, at = set(), 0
                    for wide in kind[8:]:
                        marks.update(range(at, at + int(wide)))
                        at += int(wide) + 1
                    if x - a in marks:
                        put(x, y, None, PAINT_WHITE[g[y, x] // 2])
                elif kind.startswith("midnum:"):
                    # The car number in the 4 px by 7 px digits.
                    text, px, py = kind[7:], x - a, y - c
                    glyph = MID.get(text[px // 5]) if px // 5 < len(text) else None
                    if glyph and px % 5 < 4 and py < 7 and glyph[py][px % 5] == "#":
                        put(x, y, None, PAINT_WHITE[g[y, x] // 2])
                elif kind.startswith("strokes:"):
                    # Large lettering that is not painted: a white stroke for each letter (their widths given), 2 px apart.
                    at, on = a, False
                    for wide in kind[8:].split(","):
                        on = on or at <= x < at + int(wide)
                        at += int(wide) + 2
                    if on:
                        put(x, y, None, PAINT_WHITE[g[y, x] // 2])
                elif kind == "hole":
                    # A round opening: dark, in the box's middle.
                    if math.hypot(x + 0.5 - (a + b) / 2, y + 0.5 - (c + d) / 2) <= (b - a) / 2:
                        put(x, y, STEEL, 24 + 3 * (g[y, x] % 2))
                elif kind == "grate":
                    # A grating in the face's own paint: its frame, the bearing bars across it, and between them every
                    # other row open.
                    if edge_tl or edge_br:
                        grained(x, y, lit if edge_tl and not edge_br else dark if edge_br and not edge_tl else m["field"][1], 1)
                    elif (x - a) % 8 == 0 and x - a > 1:
                        put(x, y, m["ramp"], m["field"][3])
                    else:
                        put(x, y, m["ramp"], (m["field"][0] - 14, m["field"][0] - 36)[(y - c) % 2])
                elif kind == "print":
                    # Small print: every other row a line of words, each a short white dash.
                    if (y - c) % 2 == 0 and (x - a) % 5 != 4 and ((x - a) // 5 + (y - c)) % 4 != 3:
                        put(x, y, None, 0xB4B8B3)
                elif kind == "window":
                    if b - a >= 6 and d - c >= 6 and x in (a, b - 1) and y in (c, d - 1):
                        continue
                    if edge_tl or edge_br:
                        grained(x, y, 108 if edge_tl and not edge_br else 62 if edge_br and not edge_tl else 83, 1, GEN)
                    else:
                        i, j = x - a, y - c
                        glint = b - a >= 6 and d - c >= 8 and ((i + j == 4 and 1 <= i <= 3) or (i + j == 7 and 3 <= i <= 4))
                        put(x, y, None, GLASS[2] if glint else GLASS[g[y, x] // 2])
                elif kind in ("louvres", "leaves"):
                    if edge_tl or edge_br:
                        grained(x, y, seam if edge_tl and not edge_br else lit if edge_br and not edge_tl else m["field"][1], 1)
                    else:
                        grained(x, y, (lit, seam)[(y - c - 1) % 2] if kind == "louvres" else (m["field"][3] + 6, dark, seam)[(y - c - 1) % 3], 1)
                elif kind == "stack":
                    # A pack of leaf springs end on: every other row a leaf's lit edge, the rows between in shadow.
                    grained(x, y, (lit + 8, seam)[(y - c) % 2], 1)
                elif kind == "coils":
                    # Two coil springs side by side, seen from the side: their turns light, the gaps between dark.
                    gap = x in (a, b - 1) or abs(x - (a + b - 1) / 2) < 0.6
                    grained(x, y, seam - 12 if gap else (lit + 8, seam)[(y - c) % 2], 1)
                elif kind == "grille":
                    if edge_tl or edge_br:
                        grained(x, y, 37 if edge_tl and not edge_br else 84 if edge_br and not edge_tl else 60, 1, STEEL)
                    else:
                        bar = (x - a) % 8 == 0 and x - a > 1
                        put(x, y, STEEL, 66 if bar else (50, 27)[(y - c) % 2])
                elif kind == "hazard":
                    if edge_tl or edge_br:
                        grained(x, y, 84 if edge_tl and not edge_br else 37 if edge_br and not edge_tl else 60, 1, STEEL)
                    elif (x + y) // 4 % 2 == 0:
                        grained(x, y, 170, 4, YELLOW)
                    else:
                        put(x, y, BLACK, 26 + 4 * (g[y, x] % 2))
                elif kind == "dot":
                    if not (b - a >= 3 and d - c >= 3 and x in (a, b - 1) and y in (c, d - 1)):
                        put(x, y, STEEL, 24 + 3 * (g[y, x] % 2))
                elif kind == "recess":
                    # A square opening: its top and left lips in shadow, its bottom and right lit, a cap in its floor.
                    if edge_tl or edge_br:
                        grained(x, y, seam - 10 if edge_tl and not edge_br else lit if edge_br and not edge_tl else dark, 1)
                    elif abs(x - (a + b - 1) / 2) < 1.2 and abs(y - (c + d - 1) / 2 - 0.5) < 1.2:
                        put(x, y, GEN, 96)
                    else:
                        grained(x, y, seam - 4, 1)
                elif kind == "latch":
                    put(x, y, m["ramp"], seam - 14 if y == c else seam)
                elif kind == "panel":
                    if edge_tl or edge_br:
                        grained(x, y, seam, 1)
                    elif x == a + 1 or y == c + 1:
                        grained(x, y, lit)
                elif kind == "board":
                    # A number board: black, its number white (too small to read: a stroke for each digit).
                    digit = not (edge_tl or edge_br) and (x - a) % 2 == 1
                    put(x, y, None, PAINT_WHITE[g[y, x] // 2] if digit else 0x16181B)
                elif kind == "lamp":
                    mx, my = (a + b) / 2 - 0.5, (c + d) / 2 - 0.5
                    dist = math.hypot(x - mx, y - my)
                    if dist < 1.3:
                        put(x, y, None, LENS[0])
                    elif dist < 2.3:
                        put(x, y, None, LENS[1])
                elif kind == "lens":
                    mx, my = (a + b) / 2 - 0.5, (c + d) / 2 - 0.5
                    if x in (a, b - 1) or y in (c, d - 1):
                        grained(x, y, 47, 1, STEEL)
                    else:
                        put(x, y, STEEL, 30)
                    for lx in (mx - 2.5, mx + 2.5):
                        dist = math.hypot(x - lx, y - my)
                        if dist < 1.7:
                            put(x, y, None, LENS[0])
                        elif dist < 2.2:
                            put(x, y, None, LENS[1])


def pack(regions):
    def shelves(some, width, height):
        x = y = shelf = 1
        for r in sorted(some, key=lambda r: (-r.th, -r.tw)):
            if x + r.tw + 1 > width:
                x, y, shelf = 1, y + shelf + 2, 0
            if y + r.th + 1 > height:
                return False
            r.x, r.y = x, y
            x, shelf = x + r.tw + 2, max(shelf, r.th)
        return True

    for width, height in ((512, 512), (1024, 512), (1024, 1024), (2048, 1024), (2048, 2048)):
        if shelves(regions, width, height):
            return width, height
        # The long narrow strips (running boards, the belly's floor) side by side at the right, the rest in shelves.
        strips = [r for r in regions if r.th > 100 and r.th > 2 * r.tw]
        rest = [r for r in regions if not (r.th > 100 and r.th > 2 * r.tw)]
        band = sum(r.tw + 2 for r in strips)
        if strips and band + 2 < width and max(r.th for r in strips) + 2 <= height and shelves(rest, width - band, height):
            x = width - band + 1
            for r in strips:
                r.x, r.y, x = x, 1, x + r.tw + 2
            return width, height


def make_sheet():
    regions = list({id(f.region): f.region for e in ELEMENTS for f in e["faces"]}.values())
    width, height = pack(regions)
    grain = brushed(width, height, 31)
    sheet = np.zeros((height, width, 3), np.uint8)
    used = np.zeros((height, width), bool)
    for r in regions:
        paint(sheet, grain, r)
        used[r.y:r.y + r.th, r.x:r.x + r.tw] = True
        # Each region's edge texels again in the 1 px gutter round it, so nothing bleeds in at a face's edge.
        sheet[r.y - 1, r.x:r.x + r.tw], sheet[r.y + r.th, r.x:r.x + r.tw] = sheet[r.y, r.x:r.x + r.tw], sheet[r.y + r.th - 1, r.x:r.x + r.tw]
        sheet[r.y - 1:r.y + r.th + 1, r.x - 1], sheet[r.y - 1:r.y + r.th + 1, r.x + r.tw] = sheet[r.y - 1:r.y + r.th + 1, r.x], sheet[r.y - 1:r.y + r.th + 1, r.x + r.tw - 1]
        used[r.y - 1:r.y + r.th + 1, r.x - 1:r.x + r.tw + 1] = True
    rgba = np.dstack([sheet, np.where(used, 255, 0).astype(np.uint8)])
    return Image.fromarray(rgba, "RGBA"), grain, regions


# ---------------------------------------------------------------------------------------------------------------------
# Output.
def write_obj(size):
    lines, vt, vi = ["# %s, Arcforge: Railroading. Units: px (16 = 1 block)." % NAME, "mtllib %s.mtl" % NAME, "usemtl %s" % NAME], 1, 1
    for e in ELEMENTS:
        lines.append(f"o {e['group'].replace('/', '.')}.{e['name']}")
        for f in e["faces"]:
            idx = []
            for i, p in enumerate(f.verts):
                u, v = f.uv(i)
                lines.append("v %.4f %.4f %.4f" % tuple(p))
                lines.append("vt %.6f %.6f" % (u / size[0], 1 - v / size[1]))
                idx.append(f"{vi}/{vt}")
                vi, vt = vi + 1, vt + 1
            for part in f.tris or [range(len(idx))]:
                lines.append("f " + " ".join(idx[i] for i in part))
    open(f"{OUT}/{NAME}.obj", "w").write("\n".join(lines) + "\n")
    open(f"{OUT}/{NAME}.mtl", "w").write(f"newmtl {NAME}\nKa 1 1 1\nKd 1 1 1\nd 1\nillum 1\nmap_Kd {NAME}.png\n")


def write_bbmodel(image, size):
    uid = lambda: str(uuid.uuid5(uuid.NAMESPACE_OID, "%s%d" % (NAME, next(counter))))
    counter = iter(range(10 ** 9))
    elements, groups = [], {}

    def group(path):
        if path not in groups:
            node = dict(name=path.split("/")[-1], origin=list(PIVOTS.get(path, PIVOTS.get(path.split("/")[-1], (0, 0, 0)))), rotation=[0, 0, 0],
                        uuid=uid(), export=True, isOpen=False, visibility=True, autouv=0, children=[])
            groups[path] = node
            if "/" in path:
                group(path.rsplit("/", 1)[0])["children"].append(node)
        return groups[path]

    for e in ELEMENTS:
        node = dict(name=e["name"], uuid=uid(), origin=[0, 0, 0], rotation=[0, 0, 0], color=0, locked=False, visibility=True, export=True)
        if e["kind"] == "cube":
            faces = {}
            for f in e["faces"]:
                r = f.region
                faces[f.tag] = dict(uv=[r.x, r.y, r.x + r.tw, r.y + r.th], texture=0)
            node.update(type="cube", box_uv=False, rescale=False, autouv=0, inflate=0, to=[float(c) for c in e["hi"]], faces=faces)
            node["from"] = [float(c) for c in e["lo"]]
        else:
            verts, faces = {}, {}
            for k, f in enumerate(e["faces"]):
                keys = []
                for p in f.verts:
                    key = "v" + "_".join("%d" % round(c * 1000) for c in p)
                    verts[key] = [round(float(c), 4) for c in p]
                    keys.append(key)
                # Blockbench faces are triangles or quads: longer polygons are cut into a fan.
                parts = [range(len(keys))] if len(keys) <= 4 else f.triangles()
                for j, part in enumerate(parts):
                    faces["f%d_%d" % (k, j)] = dict(uv={keys[i]: [round(c, 4) for c in f.uv(i)] for i in part}, vertices=[keys[i] for i in part], texture=0)
            node.update(type="mesh", vertices=verts, faces=faces)
        elements.append(node)
        group(e["group"])["children"].append(node["uuid"])
    buffer = io.BytesIO()
    image.save(buffer, "PNG")
    texture = dict(name=NAME + ".png", folder="", namespace="", id="0", width=size[0], height=size[1], uv_width=size[0], uv_height=size[1], particle=False,
                   render_mode="default", visible=True, mode="bitmap", saved=False, uuid=uid(),
                   source="data:image/png;base64," + base64.b64encode(buffer.getvalue()).decode())
    model = dict(meta=dict(format_version="4.10", model_format="free", box_uv=False), name=NAME, model_identifier=NAME,
                 visible_box=[22, 8, 3], resolution=dict(width=size[0], height=size[1]), elements=elements,
                 outliner=[g for path, g in groups.items() if "/" not in path], textures=[texture])
    json.dump(model, open(f"{OUT}/{NAME}.bbmodel", "w"), separators=(",", ":"))


def write_spec(size):
    lo = np.min([p for e in ELEMENTS for f in e["faces"] for p in f.verts], 0)
    hi = np.max([p for e in ELEMENTS for f in e["faces"] for p in f.verts], 0)
    spec = dict(units="px, 16 per block; x across (0 = track centre), y up (0 = rail head top, 5 px above the track block's floor), z along (A end = -z, B end with the handbrake = +z)",
                mm_per_px=round(MM_PER_PX, 3), bounds=dict(min=[round(float(c), 2) for c in lo], max=[round(float(c), 2) for c in hi]),
                size_blocks=[round(float(c) / 16, 3) for c in hi - lo], texture=list(size),
                wheel=dict(tread_x=list(RAIL_HEAD), flange_x=[14, 15], radius=WHEEL_R, flange_radius=WHEEL_R + 1, back_to_back=28),
                truck=dict(centres_z=[-TZ, TZ], axles_from_centre=[-AXLE_Z, AXLE_Z]),
                pivots={k: list(v) for k, v in PIVOTS.items()},
                coupler=dict(pulling_faces_z=[round(-EZ - COUPLER_REACH, 2), round(EZ + COUPLER_REACH, 2)], centre_height=COUPLER_Y, pivots_z=[-EZ, EZ]),
                length=dict(sizes=SIZES, stretch_along=round(LONG, 5)),
                cargo=CARGO,
                faces=sum(len(e["faces"]) for e in ELEMENTS), elements=len(ELEMENTS))
    json.dump(spec, open(f"{OUT}/{NAME}.json", "w"), indent=2)
    return spec


# ---------------------------------------------------------------------------------------------------------------------
# Previews: an orthographic software render with the game's face shading, on the mod's track beside a player-sized box.
def scene():
    faces = []

    def flat(x0, x1, y0, y1, z0, z1, c):
        lo, hi = V(x0, y0, z0), V(x1, y1, z1)
        for n in NAMES:
            axis = [i for i in range(3) if n[i]][0]
            o = [i for i in range(3) if i != axis]
            quad = []
            for a, b in ((0, 0), (1, 0), (1, 1), (0, 1)):
                p = [0.0] * 3
                p[axis] = hi[axis] if n[axis] > 0 else lo[axis]
                p[o[0]], p[o[1]] = (lo, hi)[a][o[0]], (lo, hi)[b][o[1]]
                quad.append(V(*p))
            faces.append((wound(quad, V(*n)), V(*n), c))

    for side in (-1, 1):
        for a, b, y0, y1, c in ((15, 19, -4, -3, 0x6A5544), (16, 18, -3, -1, 0x6A5544), (15, 19, -1, 0, 0x8A8F96)):
            flat(*sorted((side * a, side * b)), y0, y1, -248, 248, c)
    for z in range(-240, 241, 12):
        flat(-24, 24, -5, -3.1, z - 2, z + 2, 0x4A3520)
    flat(-48, 72, -6, -5, -248, 248, 0x5E7F45)
    # A player: 0.6 x 1.8 blocks.
    flat(46, 55.6, -5, 23.8, -60, -50.4, 0x3C8DBC)
    return faces


def render(name, sheet, yaw, pitch, scale=4, context=True):
    tex = np.asarray(sheet.convert("RGB"))
    cy, sy, cp, sp = math.cos(math.radians(yaw)), math.sin(math.radians(yaw)), math.cos(math.radians(pitch)), math.sin(math.radians(pitch))
    right, fwd = V(cy, 0, -sy), V(-sy * cp, -sp, -cy * cp)
    up = np.cross(right, fwd)
    tris = []
    for e in ELEMENTS:
        for f in e["faces"]:
            for a, b, c in f.triangles():
                tris.append(([f.verts[a], f.verts[b], f.verts[c]], [f.uv(a), f.uv(b), f.uv(c)], f.n, None))
    if context:
        for verts, n, c in scene():
            for i in (1, 2):
                tris.append(([verts[0], verts[i], verts[i + 1]], None, n, rgb(c)))
    pts = np.array([p for t in tris for p in t[0]])
    xs, ys = pts @ right, pts @ up
    w, h = int((xs.max() - xs.min()) * scale) + 40, int((ys.max() - ys.min()) * scale) + 40
    img = np.full((h, w, 3), (196, 214, 230), np.uint8)
    depth = np.full((h, w), np.inf)
    for verts, uvs, n, c in tris:
        if n @ fwd >= 0:
            continue
        p = np.array([[(v @ right - xs.min()) * scale + 20, (ys.max() - v @ up) * scale + 20, v @ fwd] for v in verts])
        x0, x1 = max(0, int(p[:, 0].min())), min(w - 1, int(p[:, 0].max()) + 1)
        y0, y1 = max(0, int(p[:, 1].min())), min(h - 1, int(p[:, 1].max()) + 1)
        if x1 < x0 or y1 < y0:
            continue
        gx, gy = np.meshgrid(np.arange(x0, x1 + 1) + 0.5, np.arange(y0, y1 + 1) + 0.5)
        den = (p[1, 1] - p[2, 1]) * (p[0, 0] - p[2, 0]) + (p[2, 0] - p[1, 0]) * (p[0, 1] - p[2, 1])
        if abs(den) < 1e-9:
            continue
        a = ((p[1, 1] - p[2, 1]) * (gx - p[2, 0]) + (p[2, 0] - p[1, 0]) * (gy - p[2, 1])) / den
        b = ((p[2, 1] - p[0, 1]) * (gx - p[2, 0]) + (p[0, 0] - p[2, 0]) * (gy - p[2, 1])) / den
        cc = 1 - a - b
        z = a * p[0, 2] + b * p[1, 2] + cc * p[2, 2]
        sub = depth[y0:y1 + 1, x0:x1 + 1]
        mask = (a >= -1e-6) & (b >= -1e-6) & (cc >= -1e-6) & (z < sub - 1e-6)
        if not mask.any():
            continue
        shade = n[0] ** 2 * 0.6 + n[1] ** 2 * (1.0 if n[1] > 0 else 0.5) + n[2] ** 2 * 0.8
        if uvs is None:
            col = np.broadcast_to(np.array(c), gx.shape + (3,))
        else:
            u = a * uvs[0][0] + b * uvs[1][0] + cc * uvs[2][0]
            v = a * uvs[0][1] + b * uvs[1][1] + cc * uvs[2][1]
            col = tex[np.clip(v.astype(int), 0, tex.shape[0] - 1), np.clip(u.astype(int), 0, tex.shape[1] - 1)]
        sub[mask] = z[mask]
        img[y0:y1 + 1, x0:x1 + 1][mask] = (col[mask] * shade).astype(np.uint8)
    Image.fromarray(img).save(f"{OUT}/preview_{name}.png")


if __name__ == "__main__":
    build()
    sheet, grain, regions = make_sheet()
    size = sheet.size
    sheet.save(f"{OUT}/{NAME}.png")
    write_obj(size)
    write_bbmodel(sheet, size)
    spec = write_spec(size)
    print(json.dumps(spec, indent=1))
    differ = ((grain != np.roll(grain, -1, 1)).mean() + (grain != np.roll(grain, -1, 0)).mean()) / 2
    print("grain: neighbours differing %.0f%%" % (differ * 100), "regions", len(regions))
    if "--no-previews" not in sys.argv:
        render("front_left", sheet, 215, 24)
        render("rear_right", sheet, 40, 24)
        render("side", sheet, 270, 0)
        render("side_right", sheet, 90, 0)
        render("front", sheet, 180, 0, scale=8)
        render("top", sheet, 270, 89.9)
