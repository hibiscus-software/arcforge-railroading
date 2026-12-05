#!/usr/bin/env python3
# Copyright (c) 2026 Zagdrath
# SPDX-License-Identifier: MIT
#
# Builds the DOT-112 33,700 gal pressure tank car model for Arcforge: Railroading and paints its sheet.
#
#   python3 tools/dot-112_tank_car_33700_gal_model_gen.py [out_dir] [--model-sizes] [--no-previews]
#
# --model-sizes builds it with the reference model's own length and truck centres in place of the published ones.
#
# Writes dot-112_tank_car_33700_gal.bbmodel (Blockbench, generic model, texture embedded), .obj + .mtl, .png (the sheet), .json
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
# repeating: each region is its own window of one grain field), stepped ramps across round parts: round the tank one
# step a flat. Smooth plates: no rivets.

import base64
import io
import json
import math
import random
import sys
import uuid

import numpy as np
from PIL import Image

OUT = sys.argv[1] if len(sys.argv) > 1 else "."
NAME = "dot-112_tank_car_33700_gal"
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
# The car number's digits: 3 px by 5 px, set 4 px apart.
SMALL = {"0": ["###", "#.#", "#.#", "#.#", "###"], "1": [".#.", "##.", ".#.", ".#.", "###"], "2": ["###", "..#", "###", "#..", "###"],
         "3": ["###", "..#", "###", "..#", "###"], "4": ["#.#", "#.#", "###", "..#", "..#"], "5": ["###", "#..", "###", "..#", "###"],
         "6": ["###", "#..", "###", "#.#", "###"], "7": ["###", "..#", "..#", "..#", "..#"], "8": ["###", "#.#", "###", "#.#", "###"],
         "9": ["###", "#.#", "###", "..#", "###"]}
YELLOW = [(40, 0x2E2206), (70, 0x5A420C), (120, 0x9E7A16), (150, 0xC2961C), (172, 0xE0B020), (200, 0xF2CC54)]
BLACK = [(20, 0x141414), (26, 0x1A1A1A), (40, 0x282828), (60, 0x3C3C3C)]
# The tank's black enamel: a neutral black, with range enough for the steps round the tank to read.
TANK = [(14, 0x0C0D0E), (30, 0x17181A), (44, 0x212325), (58, 0x2C2E31), (76, 0x3A3D41), (100, 0x505459), (135, 0x6E7379)]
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
    "tank": dict(ramp=TANK, field=[45, 47, 49, 51], edges=(66, 36, 24), round=[30, 36, 42, 48, 55, 62, 70]),
    # Bare steel plate: the end sills' tops.
    "plate": dict(ramp=STEEL, field=[128, 132, 136, 140], edges=(152, 108, 88), round=[104, 112, 120, 128, 136, 144, 152]),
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
# The car: a DOT-112 pressure tank car for liquefied petroleum gas, 33,700 gal: gas only. A straight cylinder with a
# dished head on each end, no bottom outlet and no manway: everything goes in and out through the valves under the
# protective housing on top, near the middle of the car. Two running boards along the top from the ladders to the
# housing with a rail round them, a ladder up each side, a rod low along each side on straps from the tank. A stub
# sill at each end with a saddle plate over the truck, side sills from it out to the end sill, and on the end sill a
# hooped handrail with two braces; on the B end the handbrake hangs from the hoop and the air reservoir lies along
# the left side. 100 ton trucks on 36 in wheels: the DOT-111's trucks and coupler. Sizes in px.
#
# Everything is measured off the reference model (ACF 33100 Gallon LPG Tank Car, a SketchUp model exported as
# COLLADA, in inches: 0.53102 px per inch) except two things, which are a builder's published figures for a
# 33,700 gal DOT-112J340W LPG car: 65 ft 6 1/2 in over the pulling faces and 52 ft between truck centres. The model
# itself is 62 ft 6 in over its strikers (66 ft 7 in over the pulling faces with this coupler) and 47 ft 7 in
# between truck centres. Run with --model-sizes to build it with the model's own two figures instead; nothing else
# changes but the air reservoir, which is the model's full length then.
# The B end, with the handbrake and the air reservoir, points to +z.
# Paint, as the model's: the tank and everything on it one black, the end sills' top plates bare steel, yellow
# reflective strips up each side, and the car number in white at the left end of each side. The owner's reporting
# mark, which goes before the number, is not painted: white strokes stand in for it.
SIZES = "model" if "--model-sizes" in sys.argv else "published"
RAIL_HEAD = (15, 19)            # a rail head, across from the track centre: the wheel tread sits on exactly this
WHEEL_R = 9.56                  # 36 in wheels
TRUCK_Z = {"published": 165.68, "model": 151.56}[SIZES]     # 52 ft between truck centres (the model's own: 47 ft 7 in)
AXLE_Z = 18.6                   # 5 ft 10 in truck wheelbase
E = {"published": 195.82, "model": 199.13}[SIZES]           # 65 ft 6 1/2 in over the pulling faces (the model's own strikers: 62 ft 6 in apart)
END = {-1: E, 1: E}             # the strikers, where the couplers' shanks come out
COUPLER_Y = 18.3                # the coupler's centre line, 34 1/2 in above the rail
COUPLER_REACH = 13              # from a striker to the coupler's pulling face
TANK_SIDES = 16
TANK_R = 30.0                   # the tank, out to its flats: sixteen flats with the area of the model's 9 ft 6 in circle
TANK_Y = 51.2                   # its centre line's height: a straight cylinder, level from end to end
BARREL = 177.0                  # from the middle to where a head starts
HEAD = [(1.9, 0.964), (7.0, 0.686), (10.5, 0.349), (11.6, 0.03)]    # a head's rings: how far out, and the radius there
TIP = BARREL + 11.7             # a head's tip: 59 ft 3 in over the heads
HOOP = TIP + 0.2                # the end handrail stands just clear of it
CREST = 81.5                    # the tank's top, where the running boards lie
BOARD = (8.4, 15.7)             # a running board, across
BOARDS = (-113.4, 43.4)         # the boards, along the car
RAIL = (15.7, 94.7)             # the rail round them: its centre line, across and up
POSTS = (-112.8, -73.9, -41.8, -11.8, 27.05)       # its stanchions
LADDER = (-94.6, -82.05)        # a ladder's two stiles, along the car
HOUSING_Z = 2.6                 # the protective housing over the valves, along the car
STRAPS = (-66.8, -4.45, 57.9, 120.2)               # the side rods' straps
SILL_TOP = 21.7                 # the stub sills' top, and the side sills' underside
CAR_NUMBER = "701984"
CARGO = dict(kind="gas", commodity="liquefied petroleum gas", capacity_us_gal=33700, capacity_m3=127.6,
             connections="top only, inside the protective housing near the middle of the car; no bottom outlet",
             port_at=[0, 93.5, HOUSING_Z])          # the middle of the housing's lid
PIVOTS = {}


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


# One of the tank's rings: its corners, going round from the top by way of the right (+x) side. Facet k runs from
# corner k to corner k + 1 and looks out at k sixteenths of a turn from straight up.
def tank_ring(y, r, z):
    rv, step = r / math.cos(math.pi / TANK_SIDES), 2 * math.pi / TANK_SIDES
    return [V(rv * math.sin((k - 0.5) * step), y + rv * math.cos((k - 0.5) * step), z) for k in range(TANK_SIDES)]


# A length of shell between two rings: one region laid out flat, along the car across it and round the tank down
# it, a facet a band. `seams` are the sheets' joints, in px from the first ring.
def tank_shell(name, group, a, b, seams=()):
    k = TANK_SIDES
    wa, wb = float(np.linalg.norm(a[1] - a[0])), float(np.linalg.norm(b[1] - b[0]))
    length = float(np.linalg.norm((b[0] + b[1]) / 2 - (a[0] + a[1]) / 2))
    tones = MATS["tank"]["round"]
    lums = [tones[round(3 + 3 * math.cos(2 * math.pi * i / k))] for i in range(k)]
    region = Region(length, k * wa, "tank", "barrel", facet=wa, lums=lums, seams=list(seams))
    faces, middle = [], (sum(a) + sum(b)) / (2 * k)
    for i in range(k):
        verts = [a[i], a[(i + 1) % k], b[(i + 1) % k], b[i]]
        inset = (wa - wb) / 2
        uvl = [(0, i * wa), (0, (i + 1) * wa), (length, (i + 1) * wa - inset), (length, i * wa + inset)]
        n = np.cross(verts[1] - verts[0], verts[2] - verts[0])
        n = n / np.linalg.norm(n)
        if n @ (sum(verts) / 4 - middle) < 0:
            n, verts, uvl = -n, verts[::-1], uvl[::-1]
        faces.append(Face(verts, n, region, uvl, "side"))
    return region, faces


# Paint on a barrel half's region: on facet `facet`, `down` px below that facet's upper edge and `height` px high,
# from z0 to z1 px out from the middle of the car.
def stencil(region, kind, facet, down, height, z0, z1):
    w = region.spec["facet"]
    v = facet * w + down if facet < TANK_SIDES // 2 else (facet + 1) * w - down - height
    region.decals.append((kind, [round(min(z0, z1)), round(v), round(max(z0, z1)), round(v + height)]))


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
    tank, frame, fit, rails = "body/tank", "body/frame", "body/fittings", "body/rails"
    T = TRUCK_Z

    # The tank. Two barrel halves, each a straight length from the middle to its end; a head on each end, dished in
    # four rings to its tip. Sixteen flats round it, one on top, each a step of the black's ramp: lightest on top,
    # darkest under the belly. One sheet from head to head: the only joint is where a head is welded on.
    mid = tank_ring(TANK_Y, TANK_R, 0)
    halves = {}
    for end, e in ((-1, "front"), (1, "rear")):
        far = tank_ring(TANK_Y, TANK_R, end * BARREL)
        halves[end], faces = tank_shell(f"barrel_{e}", tank, mid, far)
        element(f"barrel_{e}", tank, "mesh", faces, None)
        rings = [far] + [tank_ring(TANK_Y, TANK_R * f, end * (BARREL + d)) for d, f in HEAD]
        faces = []
        for i in range(len(HEAD)):
            faces += tank_shell(f"head_{e}", tank, rings[i], rings[i + 1], [1] if i == 0 else [])[1]
        crown = planar(rings[-1], V(0, 0, end), "tank", "south" if end > 0 else "north")
        crown.region.spec.update(edges=False, splits={})
        faces.append(crown)
        element(f"head_{e}", tank, "mesh", faces, None)

    # Paint on the tank, each side the same way round. At the left end of the side as you face it, white strokes
    # where the owner's reporting mark goes and the car number after them. Seven yellow reflective strips up each
    # side: one at the middle, one every 9 ft 2 in from it, and a longer one at each end of the barrel.
    for side in (1, -1):
        wall, below = (4, 5) if side > 0 else (12, 11)
        near = halves[side]
        stencil(near, "streaks:4444", wall, 6.5, 5, 151, 170)
        stencil(near, "carnum:%s:%s" % (CAR_NUMBER, "1:0" if side > 0 else "1:1"), wall, 6.5, 5, 124, 124 + 4 * len(CAR_NUMBER) - 1)
        for half in halves.values():
            for z0, z1, more in ((0, 1, 2), (58, 60, 2), (116, 118, 2), (175, 177, 9)):
                stencil(half, "yellow", wall, 2, 10, z0, z1)
                stencil(half, "yellow", below, 0, more, z0, z1)

    # The running gear's frame at each end. A stub sill from the striker in under the tank, tapered off inboard of
    # the truck, deeper where the draft gear is; over the truck's middle a saddle plate across the car, the tank in
    # its lap, with a flange up each of its outer edges; a side sill each side from the saddle out to the end sill;
    # the end sill across the end, a bare steel plate on top.
    for end, e in ((-1, "front"), (1, "rear")):
        z = lambda a, b: (min(end * a, end * b), max(end * a, end * b))
        face, back = ("north", "south") if end < 0 else ("south", "north")
        E = END[end]
        zd = max(T + 5.9, E - 27.43)
        prism(f"stub_sill_{e}", frame, "tank", [(end * zd, SILL_TOP), (end * zd, 16.0), (end * (T - 6.26), 16.0), (end * (T - 27.16), SILL_TOP)], -5, 5, axis="x")
        hide(face)
        box(f"draft_gear_{e}", frame, "tank", -5, 5, 14.0, SILL_TOP, *z(zd, E), decals=[(face, "dot", (-2.9, 16.5, 0), (2.9, 19.9, 0))])
        cylinder(f"centre_plate_{e}", frame, "shade", "y", (0, 14.6, end * T), 16.0 - 14.6, 4.6, 12, caps=(None, None))
        saddle = [(-15.93, 16.3), (15.93, 16.3), (29.7, SILL_TOP), (29.7, 25.0), (27.1, 37.3), (-27.1, 37.3), (-29.7, 25.0), (-29.7, SILL_TOP)]
        prism(f"saddle_{e}", frame, "tank", saddle, *z(T, T + 1.05))
        box(f"end_sill_{e}", frame, "tank", -29.3, 29.3, SILL_TOP, 23.8, *z(E - 1.03, E))
        hide("up")
        box(f"end_plate_{e}", frame, "plate", -29.3, 29.3, 23.8, 24.8, *z(E - 7.84, E))
        for side in (-1, 1):
            s = "l" if side < 0 else "r"
            x = lambda a, b: (min(side * a, side * b), max(side * a, side * b))
            # A pad on the saddle's outer edge at its foot and another at its top, each wider than the plate.
            box(f"saddle_foot_{e}_{s}", frame, "tank", *x(29.4, 29.8), SILL_TOP, 25.8, *z(T - 1.56, T + 2.64))
            pipe(f"saddle_pad_{e}_{s}", frame, "tank", [(side * 27.68, 34.1), (side * 27.0, 37.3)], "xy", *z(T - 2.66, T + 3.64), thick=0.4)
            box(f"side_sill_{e}_{s}", frame, "tank", *x(28.2, 29.3), SILL_TOP, 23.8, *z(T + 1.05, E - 1.03))
            hide("north", "south")
            # At each corner of the end sill: a post on its face with a grab iron on the post's outer side, and a
            # sill step under the side sill in line with the car's side, a strap stirrup with two treads.
            box(f"corner_post_{e}_{s}", rails, "tank", *x(28.6, 29.3), SILL_TOP, 40.5, *z(E, E + 0.7))
            zc = end * (E + 0.35)
            tube(f"corner_grab_{e}_{s}", rails, "tank", [(side * 29.3, 22.75, zc), (side * 30.3, 22.75, zc), (side * 30.3, 39.45, zc), (side * 29.3, 39.45, zc)], 0.5, caps=(False, False))
            for i, at in enumerate((E - 10.73, E - 0.25)):
                box(f"sill_step_{e}_{s}_leg{i}", rails, "tank", *x(28.4, 29.3), 13.05, SILL_TOP, *z(at - 0.25, at + 0.25))
                hide("up")
            for i, at in enumerate((13.3, 19.0)):
                box(f"sill_step_{e}_{s}_tread{i}", rails, "tank", *x(28.4, 29.3), at - 0.25, at + 0.25, *z(E - 10.48, E - 0.5))
                hide("north", "south")
            # A brace from each foot of the end handrail up to its top bar near the middle.
            tube(f"end_brace_{e}_{s}", rails, "tank", [(side * 28.7, 22.3, end * HOOP), (side * 3.0, 46.0, end * HOOP)], 0.5, caps=(False, False))
        # The end handrail: a hoop across the end just clear of the head's tip, its feet on the side sills (or on
        # the end sill's plate, where that reaches in as far as the hoop).
        foot = 24.8 if HOOP - 0.45 > E - 7.84 else 23.8
        hoop = [(-28.7, foot), (-28.7, 41.8), (-27.47, 44.77), (-24.5, 46.0), (24.5, 46.0), (27.47, 44.77), (28.7, 41.8), (28.7, foot)]
        tube(f"end_rail_{e}", rails, "tank", [(a, b, end * HOOP) for a, b in hoop], 0.9, caps=(False, False))
        # A placard holder on the saddle at the right-hand end of each side as you face it.
        cz, cy, h, sx = end * (T + 0.52), 29.35, 4.4, -end
        prism(f"placard_{e}", rails, "tank", [(cz, cy - h), (cz + h, cy), (cz, cy + h), (cz - h, cy)], *sorted((sx * 29.7, sx * 30.1)), axis="x")
        hide("west" if sx > 0 else "east")
        PIVOTS[f"coupler_{e}"] = (0, COUPLER_Y, end * E)
        coupler(f"coupler_{e}", end * E, end, COUPLER_Y)

    # On the B end: the handbrake hangs from the middle of the end handrail's top bar, its wheel facing out; the
    # air reservoir lies along the left side between the saddle and the end sill, a hanger from the side sill at
    # each end of it. It is the model's 22 px long where there is room for that, shorter where the published truck
    # centres leave less; and it rides 1.9 px higher than the model's and is 0.3 px slimmer, so that this truck's
    # wheel, wider than the model's, passes under it.
    prism("brake_housing", fit, "tank", [(-1.6, 33.7), (1.6, 33.7), (3.2, 38.1), (3.2, 41.3), (1.6, 42.9), (-1.6, 42.9), (-3.2, 41.3), (-3.2, 38.1)], HOOP - 1.0, HOOP + 0.9)
    box("brake_hanger", fit, "tank", -0.5, 0.5, 42.9, 45.55, HOOP - 0.3, HOOP + 0.3)
    hide("up", "down")
    cylinder("brake_hub", fit, "tank", "z", (0, 39.65, HOOP + 0.9), 1.4, 1.0, 8, caps=(None, None))
    cylinder("brake_wheel", fit, "tank", "z", (0, 39.65, HOOP + 2.3), 1.0, 5.2, 12, caps=("handwheel", "handwheel"))
    zr0 = T + 4.44
    zr1 = min(zr0 + 22.0, END[1] - 9.34)
    cylinder("air_reservoir", fit, "tank", "z", (-22.35, 25.6, zr0), zr1 - zr0, 5.4, 12)
    for i, (za, zb) in enumerate(((zr0 - 2.1, zr0), (zr1, zr1 + 2.1))):
        box(f"air_reservoir_hanger_{i}", fit, "tank", -29.3, -22.3, 19.6, SILL_TOP, za, zb)

    # On top: a running board each side of the middle from beyond the ladders to past the housing, gratings; the
    # rail round them in four lengths (a U across each end, a straight length each side between the ladder and the
    # housing), every leg down into the tank, on five stanchions a side.
    rx, ry = RAIL
    for side in (-1, 1):
        s = "l" if side < 0 else "r"
        x = lambda a, b: (min(side * a, side * b), max(side * a, side * b))
        grate = [("up", "grille", (side * BOARD[0], 0, BOARDS[0]), (side * BOARD[1], 0, BOARDS[1]))]
        box(f"running_board_{s}", fit, "tank", *x(*BOARD), CREST - 1.0, CREST, *BOARDS, decals=grate)
        for i, at in enumerate(POSTS):
            box(f"rail_post_{s}{i}", rails, "tank", *x(rx - 0.5, rx + 0.5), 76.6, ry - 0.5, at - 0.5, at + 0.5)
            hide("up", "down")
        run = [(side * rx, 76.6, -80.0), (side * rx, ry - 2.1, -80.0), (side * rx, ry, -77.9), (side * rx, ry, -7.9), (side * rx, ry - 2.1, -5.8), (side * rx, 76.6, -5.8)]
        tube(f"top_rail_side_{s}", rails, "tank", run, 1.0, caps=(False, False))

        # A ladder up each side: two stiles from below the tank's side up and in over its shoulder to the running
        # board's edge, eight rungs, and a brace from each stile's foot in to the tank's belly.
        stile = [(28.3, 18.0), (31.6, 53.1), (31.1, 61.6), (28.1, 69.5), (22.9, 76.2), (15.9, 81.0), (15.0, 81.0)]
        rungs = [(28.3, 18.0), (29.12, 26.75), (29.95, 35.55), (30.78, 44.35), (31.6, 53.15), (31.1, 61.6), (28.1, 69.55), (22.9, 76.2)]
        for i, at in enumerate(LADDER):
            tube(f"ladder_stile_{s}{i}", rails, "tank", [(side * a, b, at) for a, b in stile], 0.9, caps=(True, False))
            zb = at + (0.25 if i == 0 else -0.25)
            tube(f"ladder_brace_{s}{i}", rails, "tank", [(side * 28.3, 18.0, zb), (side * 18.3, 29.6, zb)], 0.6, caps=(False, False))
        for i, (a, b) in enumerate(rungs):
            box(f"ladder_rung_{s}{i}", rails, "tank", *x(a - 0.45, a + 0.45), b - 0.45, b + 0.45, LADDER[0] + 0.45, LADDER[1] - 0.45)
            hide("north", "south")

        # Low along each side a rod from saddle to saddle, broken at the ladder, on four straps from the tank.
        box(f"side_rod_{s}0", rails, "tank", *x(28.45, 29.25), 22.3, 23.1, -T, LADDER[0])
        hide("north", "south")
        box(f"side_rod_{s}1", rails, "tank", *x(28.45, 29.25), 22.3, 23.1, LADDER[1], T)
        hide("north", "south")
        for i, at in enumerate(STRAPS):
            tube(f"rod_strap_{s}{i}", rails, "tank", [(side * 28.85, 22.7, at), (side * 20.8, 30.75, at)], 0.6, caps=(False, False))
    for name, legs, far in (("a", -96.7, -115.7), ("b", 11.0, 30.0)):
        d = 1 if far > legs else -1
        loop = [(rx, 76.6, legs), (rx, ry - 1.1, legs), (rx, ry, legs + 1.1 * d), (rx, ry, far - 1.1 * d), (rx - 1.1, ry, far)]
        loop += [(-a, b, c) for a, b, c in reversed(loop)]
        tube(f"top_rail_{name}", rails, "tank", loop, 1.0, caps=(False, False))

    # The protective housing over the valves, on its nozzle: everything is loaded and unloaded through it. There is
    # nothing under the tank.
    cylinder("housing_nozzle", fit, "tank", "y", (0, 80.8, HOUSING_Z), 1.8, 7.05, 12, caps=(None, None))
    cylinder("protective_housing", fit, "tank", "y", (0, 82.6, HOUSING_Z), 10.4, 8.11, 12, caps=("plain", None))
    cylinder("housing_lid", fit, "tank", "y", (0, 93.0, HOUSING_Z), 0.5, 9.08, 12, caps=("plain", "plain"))

    PIVOTS["truck_front"], PIVOTS["truck_rear"] = (0, 14.6, -TRUCK_Z), (0, 14.6, TRUCK_Z)
    truck("truck_front", -TRUCK_Z)
    truck("truck_rear", TRUCK_Z)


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
                put(x, y, m["ramp"], m["field"][g[y, x]])
        lit, dark, seam = m["edges"]
        us = [0] + sorted(u for u in region.spec.get("splits", {}).get("u", []) if 2 < u < w - 2) + [w]
        vs = [0] + sorted(v for v in region.spec.get("splits", {}).get("v", []) if 2 < v < h - 2) + [h]
        if len(us) == 2 and w > 64:
            us = [round(w * i / math.ceil(w / 64)) for i in range(math.ceil(w / 64) + 1)]
        if len(vs) == 2 and h > 64:
            vs = [round(h * i / math.ceil(h / 64)) for i in range(math.ceil(h / 64) + 1)]
        for a, b in zip(us, us[1:]):
            for c, d in zip(vs, vs[1:]):
                right, bottom = b - (1 if b < w else 0), d - (1 if d < h else 0)
                if bottom - c >= 5 and region.spec.get("edges", True):
                    for x in range(a, right):
                        grained(x, c, lit)
                        grained(x, bottom - 1, dark)
                if right - a >= 5 and region.spec.get("edges", True):
                    for y in range(c, bottom):
                        grained(a, y, lit)
                        grained(right - 1, y, dark)
                if bottom - c >= 5 and right - a >= 5 and region.spec.get("edges", True):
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
    elif region.paint == "barrel":
        # A tank's shell laid out flat: along the car across the region, round the tank down it, a band a facet. Each
        # band is one tone of the round ramp under the grain; the sheets' joints run round it, a dark seam with the
        # next sheet's lit edge after it.
        facet, lums, seams = region.spec["facet"], region.spec["lums"], region.spec.get("seams", [])
        for y in range(h):
            base = lums[min(len(lums) - 1, int((y + 0.5) / facet))]
            for x in range(w):
                step = -14 if x + 1 in seams else 7 if x in seams else -5 if x + 2 in seams else 0
                put(x, y, m["ramp"], base + step + round((g[y, x] - 1.5) * 1.5))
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
                    # A brake wheel: its rim, its hub and four spokes, dark between them.
                    if dist > r - 1.4 or dist < 1.5 or min(abs(dx), abs(dy)) < 0.6:
                        grained(x, y, 88)
                    else:
                        put(x, y, STEEL, 24 + 3 * (g[y, x] % 2))
                elif style == "manway":
                    # A bolted manway cover: its rim, the ring of bolts inside it, the dished middle.
                    turn = math.degrees(math.atan2(dy, dx)) % 45
                    if dist > r - 1.2:
                        grained(x, y, m["edges"][0])
                    elif dist > r - 2.8:
                        put(x, y, GEN, 118) if min(turn, 45 - turn) < 7 else grained(x, y, m["edges"][1])
                    elif dist > r - 3.8:
                        grained(x, y, m["edges"][2])
                    else:
                        put(x, y, m["ramp"], m["field"][g[y, x]] + 6)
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
                elif kind == "yellow":
                    put(x, y, YELLOW, 150 if edge_br and not edge_tl else 172)
                elif kind == "frame":
                    # A stencil panel: white round its edge and down its middle, black inside.
                    line = edge_tl or edge_br or x == (a + b) // 2
                    put(x, y, None, PAINT_WHITE[g[y, x] // 2] if line else 0x0E0F10)
                elif kind.startswith("carnum:"):
                    # The car number in the small digits. A barrel half's region runs out from the middle of the car
                    # and round the tank from its top by way of the right side, so on some halves it is laid on
                    # turned: flipped across (1 after the number) and, on the left side, upside down as well.
                    _, text, across, down = kind.split(":")
                    px, py = (b - 1 - x if across == "1" else x - a), (d - 1 - y if down == "1" else y - c)
                    glyph = SMALL.get(text[px // 4]) if px // 4 < len(text) else None
                    if glyph and px % 4 < 3 and py < 5 and glyph[py][px % 4] == "#":
                        put(x, y, None, PAINT_WHITE[g[y, x] // 2])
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
    for width, height in ((512, 512), (1024, 512), (1024, 1024), (2048, 1024), (2048, 2048)):
        x = y = shelf = 1
        ok = True
        for r in sorted(regions, key=lambda r: (-r.th, -r.tw)):
            if x + r.tw + 1 > width:
                x, y, shelf = 1, y + shelf + 2, 0
            if y + r.th + 1 > height:
                ok = False
                break
            r.x, r.y = x, y
            x, shelf = x + r.tw + 2, max(shelf, r.th)
        if ok:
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
                truck=dict(centres_z=[-TRUCK_Z, TRUCK_Z], axles_from_centre=[-AXLE_Z, AXLE_Z]),
                pivots={k: list(v) for k, v in PIVOTS.items()},
                coupler=dict(pulling_faces_z=[round(-END[-1] - COUPLER_REACH, 2), round(END[1] + COUPLER_REACH, 2)], centre_height=COUPLER_Y, pivots_z=[-END[-1], END[1]]),
                cargo=CARGO, main_sizes=SIZES,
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
