#!/usr/bin/env python3
# Copyright (c) 2026 Zagdrath
# SPDX-License-Identifier: MIT
#
# Builds the 50 ft boxcar (FMC, 5,347 cu ft, exterior posts, 10 ft sliding doors) model for Arcforge: Railroading and
# paints its sheet.
#
#   python3 tools/boxcar_50ft_model_gen.py [out_dir] [--model-sizes] [--no-previews]
#
# Writes boxcar_50ft.bbmodel (Blockbench, generic model, texture embedded), .obj + .mtl, .png (the sheet), .json
# (pivots and sizes for the entity code) and preview_*.png. Shares its framework and its coupler with the MP15DC's
# generator.
#
# The car can be walked into. Each door is a group of its own (door_r, door_l), hung outside the posts, which the mod
# slides along its tracks; behind it the side sheet has its doorway. Inside are a plank floor, a plywood lining on the
# sides and the ends, each a slab that's shut all round, so the mod makes a wall or a floor of it; and under each
# doorway hang two steps, to get in by from the ground. Its load is 144 crates, each a group of its own (goods/0 to
# goods/143, in the order the car is loaded: from each end towards the doors, three across and three high), of which
# the mod shows as many as the car is full.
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
NAME = "boxcar_50ft"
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
# Oxide red, and weathered galvanised sheet.
RED = [(14, 0x150806), (24, 0x250D08), (40, 0x3F170E), (58, 0x592014), (74, 0x6C2718), (92, 0x873624), (120, 0xA85242), (150, 0xC77A68)]
GALV = [(14, 0x1A1917), (24, 0x2B2A27), (40, 0x4A4843), (58, 0x66635C), (74, 0x777469), (92, 0x8E8B80), (120, 0xADAA9F), (150, 0xCFCCC2)]
# The car number's digits on the sides: 3 px by 5 px, set 4 px apart.
SMALL = {"0": ["###", "#.#", "#.#", "#.#", "###"], "1": [".#.", "##.", ".#.", ".#.", "###"], "2": ["###", "..#", "###", "#..", "###"],
         "3": ["###", "..#", "###", "..#", "###"], "4": ["#.#", "#.#", "###", "..#", "..#"], "5": ["###", "#..", "###", "..#", "###"],
         "6": ["###", "#..", "###", "#.#", "###"], "7": ["###", "..#", "..#", ".#.", ".#."], "8": ["###", "#.#", "###", "#.#", "###"],
         "9": ["###", "#.#", "###", "..#", "###"]}
WOOD = [(14, 0x130D08), (24, 0x231910), (40, 0x3B2B1B), (58, 0x554128), (74, 0x695234), (92, 0x826946), (120, 0xA48A62), (150, 0xC5AE87)]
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
    # The car's oxide red; the same in the shadow under the floor; the roof's bare galvanised sheet; the crossover
    # platforms' steel grating.
    "red": dict(ramp=RED, field=[62, 64, 66, 68], edges=(86, 48, 34), round=[48, 54, 60, 66, 72, 78, 84]),
    "under": dict(ramp=RED, field=[26, 28, 30, 32], edges=(42, 20, 15), round=[19, 22, 25, 28, 31, 34, 37]),
    "galv": dict(ramp=GALV, field=[62, 64, 66, 68], edges=(86, 50, 38), round=[48, 54, 60, 66, 72, 78, 84]),
    "walk": dict(ramp=GALV, field=[50, 53, 56, 59], edges=(78, 38, 28), round=[40, 45, 50, 55, 60, 65, 70]),
    # Inside: the floor's planks, and the plywood that lines the sides and the ends.
    "wood": dict(ramp=WOOD, field=[60, 63, 66, 69], edges=(84, 46, 32), round=[48, 54, 60, 66, 72, 78, 84]),
    "lining": dict(ramp=WOOD, field=[88, 91, 94, 97], edges=(112, 70, 52), round=[70, 78, 86, 94, 102, 110, 118]),
    # The crates' boards.
    "crate": dict(ramp=WOOD, field=[100, 104, 108, 112], edges=(128, 80, 58), round=[80, 88, 96, 104, 112, 120, 128]),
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
# ---------------------------------------------------------------------------------------------------------------------
# The car: a 50 ft exterior post boxcar with a 10 ft sliding door each side (FMC, 5,347 cu ft, Plate C, 70 ton).
# ---------------------------------------------------------------------------------------------------------------------
# Everything is measured off the reference model (BKTY (GATX) 50ft Boxcar FMC, an OBJ in metres: 20.906 px per metre).
# Its own stencils say IL 50-6, IW 9-6, 5347 cu ft, Plate C, load limit 158,000 lb; it has seven panels either side of
# the door, non-terminating ends with six corrugations, a peaked roof of pressed panels and a side sill notched back to
# the bolsters, and it rides on 33 in wheels.
#
# Its length is not kept. The model is 52 ft 8 in over its strikers and about 57 ft 0 in over its own couplers' pulling
# faces; FMC 5,347 cu ft cars with their cushioned couplers stand in the Equipment Register at 57 ft 3 in outside
# length, and the model's body and truck centres are short by the same 1 % (50 ft 3 in over the end sheets against a
# real car's 50 ft 8 in or so). As on the other models the published length wins: everything along the car is made
# LONG times the model's (0.95 % more), which puts the mod's couplers' pulling faces 57 ft 3 in apart. Trucks and
# couplers are moved, not stretched. No truck centres were found published for this car; they follow the same stretch
# (40 ft 11 3/4 in). --model-sizes builds the car at the model's own length and truck centres instead.
#
# The B end, with the handbrake, points to +z. The left side is the right side turned half round: each door slides
# towards the end at the viewer's right as he faces it.
RAIL_HEAD = (15, 19)            # a rail head, across: the wheel treads stand on it
WHEEL_R = 8.76                  # 33 in wheels
TRUCK_Z = 129.3                 # the model's: 40 ft 7 in between truck centres (before LONG)
AXLE_Z = 18.6                   # an axle from its truck's centre: a 5 ft 10 in wheelbase
E = 167.8                       # the model's: a striker, where the coupler's shank comes out: 52 ft 8 in over the strikers (before LONG)
END = {-1: E, 1: E}
COUPLER_Y = 18.3                # the coupler's centre line, 34 1/2 in above the rail
COUPLER_REACH = 13              # the pulling face from the striker
SIDE = 30.27                    # a side sheet's outer face, across; the sheet is 0.27 thick
EAVE = 92.97                    # where a side sheet meets the roof
ROOF = [(30.27, 92.97), (30.0, 93.18), (29.72, 93.25), (0.0, 96.39)]   # the roof's right half, eave to ridge
SHELL = 160.08                  # an end sheet's flat, along the car; the roof and the floor end there
CORNER = 163.55                 # the side sheets, top chords and corner posts run on to here, as far out as the end's corrugations
FLOOR = 22.16                   # the floor's underside
SILL = (13.91, 15.8)            # a side sheet's bottom edge between the bolsters, and from there to each end
NOTCH = 123.73                  # where it steps
POSTS = (52.836, 71.953, 91.069, 110.185, 129.302, 148.418)      # the side posts each side of the door: their middles
POST_W = 0.9325                 # half a post's width
POST_X = 31.99                  # their outer faces
POST_Y = (19.92, 89.88)
DOOR = 31.6                     # half the door's width: a 10 ft opening
SLIDE = 63.8                    # how far a door slides to stand open, clear of its doorway (before LONG)
INSIDE = 29.6                   # the lining's inner face, across: the sides' plywood is 0.4 thick
DECK = FLOOR + 0.5              # the floor's top, which is walked on
DOOR_POST = 35.31               # the door posts run from the door's edge to here
CHORD = (89.88, 91.73, 32.13)   # the top chord: bottom, top, outer face
CORR = (27.9, 38.9, 49.9, 60.9, 71.9, 82.9)            # the end's six corrugations: where each one's flat top starts
CAPS = (15.15, 45.4, 75.65, 105.95, 136.2)             # the roof's seams, either side of the middle
RIBS = (11.15, 19.1, 41.45, 49.35, 71.7, 79.65, 101.95, 109.9, 132.25)      # its pressed ribs, either side of the middle
XPANELS = (-121.35, -91.05, -60.8, -30.55, -0.25, 30.05, 60.25, 90.55, 120.85)      # the middles of its pressed crosses
STRINGERS = ((9.7, 10.75), (16.2, 17.26), (23.0, 24.0))                # the floor stringers, each side of the centre sill
BOLSTER = 5.7                   # half a body bolster's width, along the car
CROSS = ((29.7, 32.9), (74.9, 78.1))                   # the cross-bearers, either side of the middle
RUNGS = (24.03, 33.75, 43.8, 53.31)                    # the ladder rungs' middles; the end ladders have the first three and a hand rail across at the fourth
CAR_NUMBER = "153467"
SIZES = "model" if "--model-sizes" in sys.argv else "published"
PULLING = 364.81                # 57 ft 3 in over the couplers' pulling faces, as published
LONG = 1.0 if SIZES == "model" else (PULLING / 2 - COUPLER_REACH) / E     # how much longer than the model's everything along the car is
TZ, EZ = round(TRUCK_Z * LONG, 2), round(E * LONG, 2)                    # where a truck's centre and a striker come to
CARGO = dict(kind="general freight", commodity="boxed, bagged and palletised goods: anything that goes through a 10 ft door",
             capacity_cu_ft=5347, capacity_m3=151.4, blocks_at_model_scale=338, load_limit_lb=158000,
             load="through the sliding door in either side", unload="through the sliding door in either side",
             doors=[dict(side="right", group="door_r", sill_at=[33.0, 22.1, 0.0], opening=[round(2 * DOOR * LONG, 2), 67.8], slides_towards_z=-1,
                         slide=[0, 0, round(-SLIDE * LONG, 2)]),
                    dict(side="left", group="door_l", sill_at=[-33.0, 22.1, 0.0], opening=[round(2 * DOOR * LONG, 2), 67.8], slides_towards_z=1,
                         slide=[0, 0, round(SLIDE * LONG, 2)])],
             inside=dict(min=[-INSIDE, DECK, round(-(SHELL - 0.5) * LONG, 2)], max=[INSIDE, EAVE, round((SHELL - 0.5) * LONG, 2)]),
             load_at=[[33.0, 22.1, 0.0], [-33.0, 22.1, 0.0]], unload_at=[[33.0, 22.1, 0.0], [-33.0, 22.1, 0.0]])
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


# The tank cars' three-piece truck (a Barber S-2 by its shape) with 33 in wheels, as a 70 ton car has: the same side
# frames, bolster, springs, brake beams and shoes, all lower by the difference in wheel radius (0.8 px), and the same
# 5 ft 10 in wheelbase. Each side frame is one casting; its three windows are painted. A roller bearing on each axle
# end, turning with the axle.
def truck(group, zc):
    dy = WHEEL_R - 9.56          # how much lower than the tank cars' truck, which has 36 in wheels
    top = [(18, 16), (22, 15), (24, 12.5), (23.5, 8), (21.5, 8), (21.5, 12.5), (16, 12.5), (16, 7), (14.5, 7), (14, 9.5), (7, 4), (5.5, 3)]
    top = [(a, b + dy) for a, b in top]
    outline = top + [(-a, b) for a, b in reversed(top)]
    for side in (-1, 1):
        s = "l" if side < 0 else "r"
        x = lambda a, b: (min(side * a, side * b), max(side * a, side * b))
        out = "east" if side > 0 else "west"
        outer = lambda *caps: caps if side > 0 else caps[::-1]
        windows = [(out, "dot", (0, 5 + dy, zc - 5), (0, 15 + dy, zc + 5))]
        for e in (-1, 1):
            for row, far in enumerate((13, 13, 12, 11, 10, 9, 8)):
                windows.append((out, "dot", (0, 14 - row + dy, zc + e * 7), (0, 15 - row + dy, zc + e * far)))
        casting(f"side_frame_{s}", group, "steel", [(zc + a, b) for a, b in outline], *x(19.6, 23.4), decals=windows)
        box(f"bolster_end_{s}", group, "steel", *x(19.4, 24), 10 + dy, 14.6 + dy, zc - 4.4, zc + 4.4)
        box(f"springs_{s}", group, "gen", *x(20.2, 23.8), 5 + dy, 10 + dy, zc - 4.4, zc + 4.4, decals=[(out, "coils", (0, 5 + dy, zc - 4.4), (0, 10 + dy, zc + 4.4))])
        for end in (-1, 1):
            za = zc + end * AXLE_Z
            box(f"brake_shoe_{s}{end}", group, "steel", *x(15.3, 18.7), 6.6 + dy, 12.6 + dy, *sorted((za - end * (WHEEL_R + 0.2), za - end * (WHEEL_R + 1.7))))
    box("bolster", group, "shade", -19.6, 19.6, 9.6 + dy, 14.6 + dy, zc - 4.4, zc + 4.4)
    for end in (-1, 1):
        za = zc + end * AXLE_Z
        box(f"brake_beam_{end}", group, "shade", -15.3, 15.3, 8.4 + dy, 10.2 + dy, *sorted((za - end * (WHEEL_R + 1.7), za - end * (WHEEL_R + 3.2))))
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


# The car's load: wooden crates stood on the floor in sixteen rows of three across and three high, the rows from each
# end in turn towards the doors, each row from the floor up. A crate is boards with a frame round each face; there are
# four sorts, by the tone of their wood and which way their boards run, and all of a sort share their faces' places on
# the sheet. None stands quite square in its row.
def crates(group):
    chance = random.Random(53)
    rows, pitch = 16, 2 * (SHELL - 0.5) / 16
    order = [r for pair in zip(range(rows // 2), range(rows - 1, rows // 2 - 1, -1)) for r in pair]
    sorts, count = {}, 0
    for row in order:
        zc = -(SHELL - 0.5) + pitch * (row + 0.5)
        for layer in range(3):
            for across in (-1, 1, 0):
                sort = chance.randrange(4)
                x = across * 19.2 + (chance.random() - 0.5) * 0.6
                z = zc + (chance.random() - 0.5) * 0.6
                x0, x1, y0, y1, z0, z1 = x - 9.2, x + 9.2, DECK + layer * 18.4, DECK + (layer + 1) * 18.4, z - 9.6, z + 9.6
                boards = [y0 + 4.6 * k for k in range(1, 4)] if sort % 2 == 0 else None
                splits = {tag: ({"y": boards} if boards else {"z" if tag in ("east", "west") else "x": [(z0 if tag in ("east", "west") else x0) + 4.7 * k for k in range(1, 4)]})
                          for tag in ("east", "west", "north", "south")}
                splits["up"] = splits["down"] = {"z": [z0 + 4.8 * k for k in range(1, 4)]}
                frames = [("east", "panel", (x1, y0 + 2, z0 + 2), (x1, y1 - 2, z1 - 2)), ("west", "panel", (x0, y0 + 2, z0 + 2), (x0, y1 - 2, z1 - 2)),
                          ("north", "panel", (x0 + 2, y0 + 2, z0), (x1 - 2, y1 - 2, z0)), ("south", "panel", (x0 + 2, y0 + 2, z1), (x1 - 2, y1 - 2, z1)),
                          ("up", "panel", (x0 + 2, y1, z0 + 2), (x1 - 2, y1, z1 - 2))]
                box("crate", f"{group}/{count}", "crate", x0, x1, y0, y1, z0, z1, decals=frames, splits=splits)
                faces = {face.tag: face for face in ELEMENTS[-1]["faces"]}
                if sort in sorts:
                    for tag, face in faces.items():
                        face.region = sorts[sort][tag]
                else:
                    for face in faces.values():
                        face.region.spec["tone"] = (-8, -3, 3, 8)[sort]
                    sorts[sort] = {tag: face.region for tag, face in faces.items()}
                count += 1
    CARGO["goods"] = dict(group=group, count=count)


def build():
    shell, frame, fit, rails = "body/shell", "body/frame", "body/fittings", "body/rails"
    seams = [s * c for c in CAPS for s in (-1, 1)]

    # The roof: a low peak, each side one flat from the eave's two small flats up to the ridge, galvanised. Its sheets
    # are joined at ten seams; between the seams each sheet has a cross pressed into it (painted) and a raised rib
    # either side of each seam. Its ends are the tops of the end sheets, in the body's paint.
    roof = ROOF + [(-a, b) for a, b in reversed(ROOF[:-1])]
    crosses = []
    for c in XPANELS:
        crosses += [("side2", "xpanel", (ROOF[2][0], ROOF[2][1], c - 7.35), (0, ROOF[3][1], c + 7.35)),
                    ("side3", "xpanel", (-ROOF[2][0], ROOF[2][1], c - 7.35), (0, ROOF[3][1], c + 7.35))]
    # (With its underside, so it is shut all round: a ceiling to whoever is in the car, and a roof to stand on.)
    prism("roof", shell, "galv", roof, -SHELL, SHELL, decals=crosses, mats={"north": "red", "south": "red"})
    curved({"side0": -8, "side1": -4, "side2": 0, "side3": 0, "side4": -4, "side5": -8}, seams)
    for face in ELEMENTS[-1]["faces"]:
        if face.tag in ("side2", "side3"):
            # which way the ridge lies on the face's own rows, for the crosses
            face.region.spec["ridge_high"] = bool(face.frame[1][1] > 0)
    # A standing seam at each joint, 0.5 px high at the ridge.
    fin = [(-29.6, 93.2), (29.6, 93.2), (29.6, 93.45), (0.0, 96.9), (-29.6, 93.45)]
    for i, c in enumerate(sorted(seams)):
        prism(f"roof_seam_{i}", shell, "galv", fin, c - 0.15, c + 0.15)
        hide("down")
    # A rib: 1 px high at the ridge, dying away towards each eave, 2.8 wide at its foot and 1.5 across its top.
    ridge, foot = ROOF[3][1], ROOF[3][1] - 29.2 * (ROOF[3][1] - ROOF[2][1]) / ROOF[2][0]
    for i, c in enumerate(sorted(s * c for c in RIBS for s in (-1, 1))):
        planes = {"down": ((0, -1, 0), -93.2), "r_top": ((3.4, 27.3, 0), 27.3 * 97.4), "l_top": ((-3.4, 27.3, 0), 27.3 * 97.4),
                  "r_eave": ((0.63, 1.9, 0), 0.63 * 27.3 + 1.9 * 94.0), "l_eave": ((-0.63, 1.9, 0), 0.63 * 27.3 + 1.9 * 94.0),
                  "r_end": ((1, 0, 0), 29.2), "l_end": ((-1, 0, 0), 29.2)}
        for e in (-1, 1):
            b0, b1, t0 = V(0, ridge, c + e * 1.4), V(29.2, foot, c + e * 1.4), V(0, 97.4, c + e * 0.75)
            n = np.cross(b1 - b0, t0 - b0) * e
            planes[f"r_side{e}"] = (tuple(n), float(n @ b0))
            planes[f"l_side{e}"] = ((-n[0], n[1], n[2]), float(n @ b0))
        polys, hints, tags = hull(planes, skip=("down",))
        solid(f"roof_rib_{i}", shell, "galv", polys, hints=hints)

    # The floor, between the side sheets and the end sheets: its underside, and on top its planks, laid across the car.
    box("floor", shell, "under", -30.0, 30.0, FLOOR, DECK, -(SHELL - 0.5), SHELL - 0.5, mats={"up": "wood"},
        splits={"up": {"z": [k * 4.0 for k in range(-39, 40)]}})

    crates("goods")

    for s, side in ((1, "r"), (-1, "l")):
        # The left side is the right side turned half round: what is said here of the right side's +z is its -z.
        P = lambda x, y, z: V(s * x, y, s * z)
        bx = lambda a, b: (min(s * a, s * b), max(s * a, s * b))
        bz = bx
        out, inn = ("east", "west") if s > 0 else ("west", "east")

        # A side sheet, 0.3 thick, from end to end and from the eave down past the floor to the side sill's edge, which
        # is notched back to the bolsters. Lettering as you face the side: at the left a white stroke for each letter
        # of the reporting mark over the car number, and the weights; at the right, high up, a white block for each
        # letter of the lessor's name, and low down the dimensions, a lubrication stencil and small print; a yellow
        # reflective strip at six places along the sill.
        sill, low, N = SILL[1], SILL[0], NOTCH
        # It is in four pieces round the doorway: one each side of it, the sill under it and the strip over it.
        at = lambda y, z: P(SIDE, y, z)
        marks = [(out, "strokes:3,3", at(44.6, 141.0), at(38.8, 133.0)), (out, "strokes:3,3", at(44.6, 125.6), at(38.8, 117.6)),
                 (out, "smallnum:" + CAR_NUMBER[:3], at(36.5, 144.35), at(31.5, 133.35)), (out, "smallnum:" + CAR_NUMBER[3:], at(36.5, 125.25), at(31.5, 114.25)),
                 (out, "print", at(29.4, 142.5), at(23.5, 134.3)), (out, "print", at(29.1, 122.7), at(24.4, 115.6)),
                 (out, "frame", at(40.4, 103.7), at(33.9, 96.6)),
                 (out, "print", at(33.2, -132.4), at(23.1, -145.1)), (out, "lube", at(33.5, -114.1), at(25.9, -125.3)), (out, "print", at(34.1, -93.6), at(26.1, -107.8))]
        marks += [(out, "white", at(85.3, a), at(70.1, b)) for a, b in ((-132.6, -144.9), (-115.1, -125.1), (-94.2, -107.1), (-76.1, -87.5))]
        marks += [(out, "yellow", at(20.9, a), at(19.7, b)) for a, b in ((145.6, 137.6), (95.8, 88.2), (44.0, 36.5), (-36.5, -44.0), (-88.2, -95.8), (-137.6, -145.6))]
        # ... and the shadow at the foot of each post.
        feet = [e * c for e in (-1, 1) for c in POSTS] + [e * (DOOR_POST - 0.95) for e in (-1, 1)] + [e * (160.37 + 0.95) for e in (-1, 1)]
        marks += [(out, "shadow", at(POST_Y[1], c - 1.95), at(POST_Y[0], c + 1.95)) for c in feet]
        for e, part in ((-1, "a"), (1, "b")):
            d = e * DOOR
            outline = [(e * CORNER, sill), (e * N, sill), (e * N, low), (d, low), (d, EAVE), (e * SHELL, EAVE), (e * CORNER, CHORD[1])]
            under = [(e * SHELL, sill), (e * N, sill), (e * N, low), (d, low), (d, FLOOR), (e * SHELL, FLOOR)]
            polys = [[P(SIDE, y, z) for z, y in outline], [P(30.0, y, z) for z, y in under],
                     [P(30.0, low, e * N), P(SIDE, low, e * N), P(SIDE, low, d), P(30.0, low, d)],
                     [P(30.0, sill, e * N), P(SIDE, sill, e * N), P(SIDE, sill, e * CORNER), P(30.0, sill, e * CORNER)],
                     [P(30.0, low, e * N), P(SIDE, low, e * N), P(SIDE, sill, e * N), P(30.0, sill, e * N)],
                     [P(30.0, sill, e * CORNER), P(SIDE, sill, e * CORNER), P(SIDE, CHORD[1], e * CORNER), P(30.0, CHORD[1], e * CORNER)],
                     [P(30.0, EAVE, e * SHELL), P(SIDE, EAVE, e * SHELL), P(SIDE, CHORD[1], e * CORNER), P(30.0, CHORD[1], e * CORNER)],
                     # ... and its edge in the doorway.
                     [P(30.0, DECK, d), P(SIDE, DECK, d), P(SIDE, CHORD[0], d), P(30.0, CHORD[0], d)]]
            hints = [V(s, 0, 0), V(-s, 0, 0), V(0, -1, 0), V(0, -1, 0), V(0, 0, s * e), V(0, 0, s * e), V(0, 1, s * e * 0.4), V(0, 0, -s * e)]
            solid(f"side_sheet_{side}_{part}", shell, "red", polys, hints=hints, decals=[m for m in marks if s * e * m[2][2] > 0],
                  mats={inn: "under", "down": "under"}, cast=True)
        solid(f"side_sheet_{side}_sill", shell, "red",
              [[P(SIDE, low, -DOOR), P(SIDE, low, DOOR), P(SIDE, DECK, DOOR), P(SIDE, DECK, -DOOR)],
               [P(30.0, low, -DOOR), P(30.0, low, DOOR), P(30.0, FLOOR, DOOR), P(30.0, FLOOR, -DOOR)],
               [P(30.0, low, -DOOR), P(SIDE, low, -DOOR), P(SIDE, low, DOOR), P(30.0, low, DOOR)],
               [P(30.0, DECK, -DOOR), P(SIDE, DECK, -DOOR), P(SIDE, DECK, DOOR), P(30.0, DECK, DOOR)]],
              hints=[V(s, 0, 0), V(-s, 0, 0), V(0, -1, 0), V(0, 1, 0)], mats={inn: "under", "down": "under"}, cast=True)
        solid(f"side_sheet_{side}_head", shell, "red",
              [[P(SIDE, CHORD[0], -DOOR), P(SIDE, CHORD[0], DOOR), P(SIDE, EAVE, DOOR), P(SIDE, EAVE, -DOOR)],
               [P(30.0, CHORD[0], -DOOR), P(SIDE, CHORD[0], -DOOR), P(SIDE, CHORD[0], DOOR), P(30.0, CHORD[0], DOOR)]],
              hints=[V(s, 0, 0), V(0, -1, 0)], cast=True)
        # Inside it the plywood lining, in sheets 4 ft wide from the doorway to each end and over the doorway: slabs,
        # shut all round, which are the car's walls to whoever is in it.
        for e, part in ((-1, "a"), (1, "b")):
            box(f"lining_{side}_{part}", shell, "lining", *bx(INSIDE, 30.0), DECK, EAVE, *bz(*sorted((e * DOOR, e * (SHELL - 0.5)))),
                splits={inn: {"z": [s * e * (DOOR + 25.6 * k) for k in range(1, 6)]}})
        box(f"lining_{side}_head", shell, "lining", *bx(INSIDE, 30.0), CHORD[0], EAVE, -DOOR, DOOR)
        for e in (-1, 1):
            # Past each end sheet the side sheet's inner face shows, beside the corrugations.
            solid(f"end_cheek_{side}_{'front' if s * e < 0 else 'rear'}", shell, "red",
                  [[P(30.0, sill, e * SHELL), P(30.0, sill, e * CORNER), P(30.0, CHORD[1], e * CORNER), P(30.0, EAVE, e * SHELL)]], hints=[V(-s, 0, 0)])

        # The top chord, the posts under it (six each side of the door, the door posts, the corner posts), all standing
        # on the sheet.
        box(f"top_chord_{side}", shell, "red", *bx(SIDE, CHORD[2]), CHORD[0], CHORD[1], -CORNER, CORNER)
        hide(inn)
        stand = [(f"post_{side}_{i}", e * c - POST_W, e * c + POST_W) for i, (e, c) in enumerate((e, c) for e in (-1, 1) for c in POSTS)]
        stand += [(f"door_post_{side}_{i}", *sorted((e * DOOR, e * DOOR_POST))) for i, e in enumerate((-1, 1))]
        stand += [(f"corner_post_{side}_{i}", *sorted((e * 160.37, e * CORNER))) for i, e in enumerate((-1, 1))]
        for name, z0, z1 in stand:
            box(name, shell, "red", *bx(SIDE, POST_X), POST_Y[0], POST_Y[1], *bz(z0, z1))
            hide(inn, "up")
            curved({out: 8, "north": -7, "south": -7})      # a post's face catches the light, its sides are in its own shadow

        # The door: a 10 ft sliding door hung outside the posts. A slab with a raised frame round it and two bands
        # across it; its fifteen pressed ribs are painted, five to a panel. It slides towards -z on the lower track,
        # which is a ledge along the sill, and under the upper track, which lies against the top chord; a stop bar on
        # the post it closes against, a stop at the tracks' far end and two latch bars across its closing edge.
        ribs = [(out, "ridge", P(32.4, y + 0.5, -27.4), P(32.4, y - 1.5, 27.4)) for y in
                (29.05, 32.55, 36.05, 39.45, 42.95, 49.85, 53.3, 56.75, 60.25, 63.7, 70.35, 73.85, 77.25, 80.75, 84.25)]
        ribs.append((out, "print", P(32.4, 49.4, -9.6), P(32.4, 47.4, 10.0)))
        # The door and what's on it are a group of their own, which slides: its slab stands just outside the posts, so
        # it passes them, and is shut all round, so it is in the way where it stands.
        hung = f"door_{side}"
        box("slab", hung, "red", *bx(POST_X + 0.01, 32.4), 22.1, CHORD[0], -DOOR, DOOR, decals=ribs)
        for i, e in enumerate((-1, 1)):
            box(f"stile_{i}", hung, "red", *bx(32.4, 33.0), 22.1, CHORD[0], *bz(*sorted((e * 27.4, e * DOOR))))
            hide(inn, "up", "down")
        for name, y0, y1 in (("bottom", 22.1, 26.4), ("band_0", 45.7, 46.9), ("band_1", 66.7, 67.9), ("top", 86.7, CHORD[0])):
            box(name, hung, "red", *bx(32.4, 33.0), y0, y1, -27.4, 27.4)
            hide(inn, "north", "south", *(("down",) if name == "bottom" else ("up",) if name == "top" else ()))
        box(f"door_stop_bar_{side}", fit, "red", *bx(POST_X, 33.0), 22.1, CHORD[0], *bz(DOOR, 32.6))
        hide(inn, "up", "down", "north" if s > 0 else "south")
        box(f"door_track_lower_{side}", fit, "red", *bx(SIDE, 33.0), 20.7, 22.1, *bz(-104.9, 32.6))
        hide(inn)
        box(f"door_track_stop_{side}", fit, "red", *bx(32.1, 33.2), 22.1, 23.4, *bz(-99.0, -96.3))
        hide("down")
        box(f"door_track_upper_{side}", fit, "red", *bx(CHORD[2], 33.0), CHORD[0], 90.9, *bz(-96.2, 34.4))
        hide(inn)
        solid(f"door_track_upper_end_{side}", fit, "red",
              [[P(x, y, z) for z, y in ((-96.2, 88.7), (-98.7, 90.3), (-98.7, 91.0), (-96.2, 90.9))] for x in (CHORD[2], 33.0)]
              + [[P(CHORD[2], y0, z0), P(33.0, y0, z0), P(33.0, y1, z1), P(CHORD[2], y1, z1)]
                 for (z0, y0), (z1, y1) in (((-96.2, 88.7), (-98.7, 90.3)), ((-98.7, 90.3), (-98.7, 91.0)), ((-98.7, 91.0), (-96.2, 90.9)))],
              hints=[V(-s, 0, 0), V(s, 0, 0), V(0, -1, -s), V(0, 0, -s), V(0, 1, 0)])
        for i, y in enumerate((36.05, 62.0)):
            box(f"latch_{i}", hung, "red", *bx(33.0, 33.5), y - 0.4, y + 0.4, *bz(27.4, 34.2))
            hide(inn)
        # Two steps under the doorway, to get in by from the ground: a ledge on the sill and a tread hung below it on
        # a strap at each end.
        # (Each stands out a little past the one above, and the ledge past the door's lower track, as stairs do:
        # someone walking in is stopped by the lowest first, and steps up it.)
        box(f"door_step_{side}", rails, "red", *bx(SIDE, 33.25), 14.9, 15.5, -9.0, 9.0)
        hide(inn)
        box(f"door_stirrup_{side}", rails, "red", *bx(30.0, 33.5), 7.8, 8.4, -9.0, 9.0)
        for i, e in enumerate((-1, 1)):
            box(f"door_stirrup_strap_{side}_{i}", rails, "red", *bx(30.0, 33.0), 8.4, low, *sorted((e * 8.4, e * 9.0)))
            hide("up", "down")

        # A tack board and a placard holder beside the door.
        box(f"tack_board_{side}", fit, "shade", *bx(SIDE, 30.8), 29.7, 37.9, *bz(37.4, 49.3))
        hide(inn)
        box(f"placard_{side}", fit, "shade", *bx(SIDE, 30.8), 29.7, 33.5, *bz(59.2, 65.4))
        hide(inn)

        # At each corner four rungs from the last side post to the corner post, and a sill step under them.
        for e, ename in ((-1, "front"), (1, "rear")):
            for i, y in enumerate(RUNGS):
                box(f"side_rung_{side}_{ename}_{i}", rails, "red", *bx(32.2, 32.6), y - 0.2, y + 0.2, *sorted((e * 148.9, e * 160.8)))
            box(f"sill_step_{side}_{ename}", rails, "red", *bx(29.9, 30.9), 10.8, 11.3, *sorted((e * 151.1, e * 159.2)))
            for j, (z0, z1) in enumerate(((151.1, 151.7), (158.6, 159.2))):
                box(f"sill_step_leg_{side}_{ename}_{j}", rails, "red", *bx(29.9, 30.9), 11.3, sill, *sorted((e * z0, e * z1)))
                hide("down")

    for end, e in ((-1, "front"), (1, "rear")):
        z = lambda a, b: (min(end * a, end * b), max(end * a, end * b))
        face, back = ("north", "south") if end < 0 else ("south", "north")

        # The end sheet's flat, with the car's mark and number in small print across its top, and its six corrugations,
        # each a flat top with a steep underside and a sloping upper side, from side sheet to side sheet.
        # (A slab, shut all round and lined inside: the car's end wall to whoever is in it.)
        box(f"end_sheet_{e}", shell, "red", -30.0, 30.0, FLOOR, EAVE, *z(SHELL - 0.5, SHELL),
            decals=[(face, "print", (end * 6.0, 92.6, end * SHELL), (end * 27.0, 90.6, end * SHELL))], mats={back: "lining"},
            splits={back: {"x": [-12.8, 12.8]}})
        for k, t in enumerate(CORR):
            low = t - (0.3 if k == 0 else 0.75)
            prism(f"corrugation_{e}_{k}", shell, "red",
                  [(end * SHELL, low), (end * 163.5, t), (end * 163.5, t + 5.3), (end * 163.2, t + 5.6), (end * 160.6, t + 6.7), (end * SHELL, t + 7.2)], -30.0, 30.0, axis="x")
            hide("east", "west", back)

        # The centre sill runs out past the end sheet to the striker; a striker block on it, the coupler carrier under
        # it.
        box(f"draft_sill_{e}", frame, "under", -3.8, 3.8, 14.2, FLOOR, *z(SHELL, 167.7),
            decals=[(face, "dot", (-2.9, COUPLER_Y - 2.9, end * 167.7), (2.9, COUPLER_Y + 2.9, end * 167.7))])
        hide(back, "down")
        box(f"draft_sill_plate_{e}", frame, "under", -4.7, 4.7, 13.9, 14.2, *z(151.6, 167.7))
        box(f"striker_{e}", frame, "under", -4.2, 4.2, FLOOR, 24.3, *z(166.5, 167.8))
        hide("down", "up")
        box(f"coupler_carrier_{e}", frame, "under", -1.9, 1.9, 10.9, 13.9, *z(SHELL, 165.0))
        hide("up", face)
        box(f"coupler_carrier_plate_{e}", frame, "under", -4.1, 4.1, 10.9, 13.9, *z(165.0, 165.6))
        hide("up")

        # The crossover platform on its four brackets, and over it a ladder at each side of the end: two stiles, three
        # rungs, and a hand rail across the whole end at the fourth rung's height.
        box(f"crossover_{e}", rails, "walk", -14.3, 14.3, 24.3, 24.8, *z(163.1, 167.8), decals=[("up", "grate", (-14.3, 24.8, end * 163.1), (14.3, 24.8, end * 167.8))])
        for i, (a, b) in enumerate(((-14.2, -13.4), (-4.6, -3.8), (3.8, 4.6), (13.4, 14.2))):
            prism(f"crossover_bracket_{e}_{i}", rails, "red", [(end * SHELL, 22.4), (end * 163.1, 24.3), (end * SHELL, 24.3)], a, b, axis="x")
            hide(back)
            prism(f"crossover_strap_{e}_{i}", rails, "red", [(end * 162.7, 24.8), (end * 163.1, 24.8), (end * 163.6, 27.9), (end * 163.5, 27.9)], a, b, axis="x")
        for t, tn in ((-1, "l"), (1, "r")):
            x = lambda a, b: (min(t * a, t * b), max(t * a, t * b))
            # Each stile is an angle: a flange facing out from the end and a web back towards the end sheet, along the
            # outer stile's inner edge and along the inner stile's outer edge.
            box(f"end_stile_outer_{e}_{tn}", rails, "red", *x(28.7, 29.7), 23.2, 54.7, *z(164.4, 164.7))
            box(f"end_stile_outer_web_{e}_{tn}", rails, "red", *x(28.7, 29.0), 23.2, 54.7, *z(163.8, 164.4))
            hide(face)
            box(f"end_stile_inner_{e}_{tn}", rails, "red", *x(20.3, 21.3), 23.2, 44.2, *z(164.4, 164.7))
            box(f"end_stile_inner_web_{e}_{tn}", rails, "red", *x(21.0, 21.3), 23.2, 44.2, *z(163.8, 164.4))
            hide(face)
            for i, y in enumerate(RUNGS[:3]):
                box(f"end_rung_{e}_{tn}_{i}", rails, "red", *x(21.1, 28.9), y - 0.2, y + 0.2, *z(164.8, 165.2))
        box(f"end_hand_rail_{e}", rails, "red", -28.9, 28.9, RUNGS[3] - 0.2, RUNGS[3] + 0.2, *z(164.8, 165.2))

        # A tack board on the corrugations, to the right of the middle as you face the end.
        box(f"end_tack_board_{e}", fit, "shade", *sorted((end * 5.4, end * 19.0)), 31.9, 40.2, *z(163.5, 163.8))
        hide(back)

    # The handbrake on the B end, left of the middle: its housing on the corrugations and its wheel, a disc with its
    # rim, its wide hub and the eight openings between them painted.
    prism("brake_housing", fit, "red", [(-12.0, 38.4), (-7.4, 38.4), (-7.4, 45.7), (-8.2, 46.8), (-9.7, 47.2), (-11.1, 46.8), (-12.0, 45.7)], 163.5, 165.8)
    hide("north")
    box("brake_plate", fit, "red", -13.2, -6.1, 37.4, 45.3, 163.4, 163.7)
    hide("north")
    cylinder("brake_wheel", fit, "red", "z", (-9.67, 43.79, 166.1), 0.7, 5.7, 12, caps=("handwheel8", "handwheel8"))

    # Under the floor: the centre sill, three stringers each side of it, a body bolster over each truck with its centre
    # plate, four cross-bearers, and the air brake's reservoir, cylinder and valve.
    box("centre_sill", frame, "under", -3.8, 3.8, 14.4, FLOOR, -SHELL, SHELL)
    hide("up", "down", "north", "south")
    box("centre_sill_flange", frame, "under", -4.8, 4.8, 14.1, 14.4, -SHELL, SHELL)
    for i, (a, b) in enumerate([(-b, -a) for a, b in reversed(STRINGERS)] + list(STRINGERS)):
        box(f"stringer_{i}", frame, "under", a, b, 20.8, FLOOR, -SHELL, SHELL)
        hide("up")
    for end, e in ((-1, "front"), (1, "rear")):
        prism(f"bolster_{e}", frame, "under", [(-30.0, FLOOR), (-5.9, 14.4), (5.9, 14.4), (30.0, FLOOR)], end * TRUCK_Z - BOLSTER, end * TRUCK_Z + BOLSTER)
        hide("up")
        cylinder(f"centre_plate_{e}", frame, "shade", "y", (0, 14.6 + WHEEL_R - 9.56, end * TZ / LONG), 14.1 - (14.6 + WHEEL_R - 9.56), 4.2, 12, caps=(None, None))
    for i, (a, b) in enumerate([(-b, -a) for a, b in reversed(CROSS)] + list(CROSS)):
        box(f"cross_bearer_{i}", frame, "under", -30.0, 30.0, 18.9, FLOOR, a, b)
        hide("up", "east", "west")
    # The reservoir is a barrel with a band round its middle and a shallow cone on each end.
    cylinder("air_reservoir_0", fit, "under", "x", (7.4, 14.8, -60.2), 1.1, 0.8, 12, caps=("plain", None), radius_end=4.0)
    cylinder("air_reservoir_1", fit, "under", "x", (8.5, 14.8, -60.2), 8.0, 4.0, 12, caps=(None, None), radius_end=4.7)
    cylinder("air_reservoir_band", fit, "under", "x", (16.5, 14.8, -60.2), 0.9, 5.1, 12, caps=("plain", "plain"))
    cylinder("air_reservoir_2", fit, "under", "x", (17.4, 14.8, -60.2), 8.0, 4.7, 12, caps=(None, None), radius_end=4.0)
    cylinder("air_reservoir_3", fit, "under", "x", (25.4, 14.8, -60.2), 1.1, 4.0, 12, caps=(None, "plain"), radius_end=0.8)
    cylinder("brake_cylinder", fit, "under", "z", (-11.6, 13.7, -21.3), 7.2, 3.0, 12, caps=("plain", None))
    cylinder("brake_cylinder_head", fit, "under", "z", (-11.6, 13.7, -14.1), 4.8, 3.0, 12, caps=(None, "plain"), radius_end=1.15)
    box("brake_valve", fit, "under", 21.0, 25.0, 10.7, 16.4, -17.9, -14.4)
    box("brake_valve_bracket", fit, "under", 21.4, 24.9, 11.6, 16.1, -20.5, -17.9)
    hide("south")
    box("brake_valve_front", fit, "under", 21.0, 25.0, 12.9, 15.4, -14.4, -11.5)
    hide("north")

    for end, e in ((-1, "front"), (1, "rear")):
        PIVOTS[f"coupler_{e}"] = (0, COUPLER_Y, end * EZ)
        rigid(coupler, f"coupler_{e}", end * EZ, end, COUPLER_Y)
    PIVOTS["truck_front"], PIVOTS["truck_rear"] = (0, round(14.6 + WHEEL_R - 9.56, 2), -TZ), (0, round(14.6 + WHEEL_R - 9.56, 2), TZ)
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
        if len(us) == 2 and w > 64 and region.spec.get("panels"):
            us = [round(w * i / math.ceil(w / 64)) for i in range(math.ceil(w / 64) + 1)]
        if len(vs) == 2 and h > 64 and region.spec.get("panels"):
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
                elif style == "handwheel8":
                    # A brake wheel with a wide hub: its rim, its hub and the eight openings between them.
                    turn = (math.degrees(math.atan2(dy, dx)) - 5) % 45
                    if dist > r - 1.2 or dist < r * 0.6 or min(turn, 45 - turn) < 9:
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
                elif kind.startswith("smallnum:"):
                    # The car number in the 3 px by 5 px digits.
                    text, px, py = kind[9:], x - a, y - c
                    glyph = SMALL.get(text[px // 4]) if px // 4 < len(text) else None
                    if glyph and px % 4 < 3 and py < 5 and glyph[py][px % 4] == "#":
                        put(x, y, None, PAINT_WHITE[g[y, x] // 2])
                elif kind == "yellow":
                    # A reflective strip.
                    put(x, y, None, (0xD9B53B, 0xCBA732)[g[y, x] % 2])
                elif kind == "lube":
                    # A lubrication stencil: a black panel in a white frame, a white line down its middle.
                    put(x, y, None, PAINT_WHITE[g[y, x] // 2] if edge_tl or edge_br or x == (a + b) // 2 else 0x16181B)
                elif kind == "frame":
                    # A boxed stencil: a white frame with a line of small print in it.
                    if edge_tl or edge_br or (y == (c + d) // 2 and a + 1 < x < b - 2 and (x - a) % 3 != 0):
                        put(x, y, None, PAINT_WHITE[g[y, x] // 2])
                elif kind == "shadow":
                    # The shadow at the foot of something that stands on the face.
                    grained(x, y, seam, 1)
                elif kind == "ridge":
                    # A rib pressed across a door: its upper face lit, its underside in shadow.
                    grained(x, y, lit if y == c else dark)
                elif kind == "xpanel":
                    # A cross pressed into a roof sheet: from the sheet's two corners at the eave a crease runs in
                    # towards the middle of its ridge edge; the two meet short of it and go on to it side by side.
                    t = (y - c + 0.5) / (d - c)
                    t = t if region.spec.get("ridge_high") else 1 - t
                    off = max(1.0, (b - a) / 2 * (1 - t / 0.7))
                    pos = abs(x + 0.5 - (a + b) / 2)
                    if abs(pos - off) <= 0.5:
                        grained(x, y, lit)
                    elif abs(pos - off - 1) <= 0.5:
                        grained(x, y, dark)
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
        # The long narrow strips side by side at the right, the rest in shelves.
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
