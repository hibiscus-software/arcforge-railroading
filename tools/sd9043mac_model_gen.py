#!/usr/bin/env python3
# Copyright (c) 2026 Zagdrath
# SPDX-License-Identifier: MIT
#
# Builds the EMD SD9043MAC locomotive model for Arcforge: Railroading and paints its sheet.
#
#   python3 tools/sd9043mac_model_gen.py [out_dir]
#
# Writes sd9043mac.bbmodel (Blockbench, generic model, texture embedded), sd9043mac.obj + sd9043mac.mtl, sd9043mac.png
# (the sheet), sd9043mac.json (pivots, the doors, handles, lights and sizes for the entity code) and preview_*.png.
# Shares its framework, its coupler and its cab's fittings with the MP15DC's generator; the three-axle HTCR-II trucks
# are its own.
#
# Scale: the track's rail heads are 4 px wide with centres 34 px apart (TrackMesher), so 30 px between their inner
# faces is standard gauge, 1435 mm: 1 px = 47.83 mm, 1 block = 0.765 m. Everything is the real locomotive at that scale,
# snapped to whole px where it reads better.
#
# Model frame, px (16 px = 1 block): x across the track (0 = track centre), y up (0 = the top of the rail head, which
# is 5 px above the track block's floor), z along the track (0 = the middle between the trucks; the cab end, the
# front, points to -z, which is north in Blockbench).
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

OUT = sys.argv[1] if len(sys.argv) > 1 else "."
NAME = "sd9043mac"
MM_PER_PX = 1435.0 / 30.0

# ---------------------------------------------------------------------------------------------------------------------
# Materials: a ramp (luminance, colour) blended between stops, the grain's four field tones, the plate edges (lit,
# dark, seam) and the seven tones of a round part's ramp. The first two are Arcforge's machine and generator steels.
STEEL = [(24, 0x16181B), (47, 0x2B2F34), (60, 0x383C42), (68, 0x40454C), (75, 0x474C53), (92, 0x575D65), (120, 0x727982), (156, 0x959DA6)]
GEN = [(47, 0x2E3338), (67, 0x3E444B), (83, 0x4E545C), (105, 0x646A72), (131, 0x7E848C), (160, 0x9AA0A8)]
RED = [(30, 0x3A0E0B), (45, 0x5A1612), (70, 0x8E231C), (117, 0xE5483C), (165, 0xFF8577)]
CPRED = [(34, 0x4A090D), (56, 0x780E14), (80, 0xA5131B), (102, 0xC81822), (128, 0xE5343A), (165, 0xF57C7C)]
ENAMEL = [(14, 0x0C0D0E), (30, 0x17181A), (44, 0x212325), (58, 0x2C2E31), (76, 0x3A3D41), (100, 0x505459), (135, 0x6E7379)]
WHITE = [(60, 0x5C605E), (110, 0x989C99), (160, 0xC6C9C5), (205, 0xE4E6E2), (235, 0xF6F7F4)]
PAINT_WHITE = (0xF2F3F0, 0xE6E8E4)
# Road number digits: 5 px by 7 px set 6 px apart for the hood, 3 px by 5 px set 4 px apart for the number boards.
DIGITS = {
    "0": [".###.", "#...#", "#...#", "#...#", "#...#", "#...#", ".###."],
    "1": ["..#..", ".##..", "..#..", "..#..", "..#..", "..#..", ".###."],
    "2": [".###.", "#...#", "....#", "...#.", "..#..", ".#...", "#####"],
    "3": [".###.", "#...#", "....#", "..##.", "....#", "#...#", ".###."],
    "4": ["...#.", "..##.", ".#.#.", "#..#.", "#####", "...#.", "...#."],
    "5": ["#####", "#....", "####.", "....#", "....#", "#...#", ".###."],
    "6": [".###.", "#....", "#....", "####.", "#...#", "#...#", ".###."],
    "7": ["#####", "....#", "...#.", "..#..", "..#..", "..#..", "..#.."],
    "8": [".###.", "#...#", "#...#", ".###.", "#...#", "#...#", ".###."],
    "9": [".###.", "#...#", "#...#", ".####", "....#", "....#", ".###."],
}
SMALL = {"0": ["###", "#.#", "#.#", "#.#", "###"], "1": [".#.", "##.", ".#.", ".#.", "###"], "2": ["###", "..#", "###", "#..", "###"],
         "3": ["###", "..#", "###", "..#", "###"], "4": ["#.#", "#.#", "###", "..#", "..#"], "5": ["###", "#..", "###", "..#", "###"],
         "6": ["###", "#..", "###", "#.#", "###"], "7": ["###", "..#", "..#", "..#", "..#"], "8": ["###", "#.#", "###", "#.#", "###"],
         "9": ["###", "#.#", "###", "..#", "###"]}
LINING = [(70, 0x4E5246), (110, 0x767B69), (150, 0x9A9F8A), (175, 0xB3B8A2), (205, 0xD0D4C0)]
FLOOR = [(20, 0x161616), (40, 0x2A2B2C), (60, 0x3D3E40), (80, 0x515356), (110, 0x6E7074)]
CLOTH = [(15, 0x101012), (30, 0x1C1C1F), (45, 0x2A2A2E), (65, 0x3E3E44), (90, 0x58585F)]
YELLOW = [(40, 0x2E2206), (70, 0x5A420C), (120, 0x9E7A16), (150, 0xC2961C), (172, 0xE0B020), (200, 0xF2CC54)]
BLACK = [(20, 0x141414), (26, 0x1A1A1A), (40, 0x282828), (60, 0x3C3C3C)]
MATS = {
    "steel": dict(ramp=STEEL, field=[63, 66, 69, 72], edges=(84, 54, 37), round=[50, 57, 64, 71, 78, 85, 92]),
    "shade": dict(ramp=STEEL, field=[40, 43, 46, 49], edges=(56, 34, 27), round=[32, 36, 40, 44, 48, 52, 56]),
    "red": dict(ramp=RED, field=[104, 108, 112, 116], edges=(136, 84, 62), round=[80, 88, 96, 104, 112, 120, 128]),
    "gen": dict(ramp=GEN, field=[79, 82, 85, 88], edges=(100, 70, 54), round=[70, 78, 86, 94, 102, 110, 118]),
    # The body's enamels, laid out as Arcforge lays out a colour: the red, and a neutral black with range enough
    # for plate edges and seams to read in it.
    "red": dict(ramp=CPRED, field=[96, 99, 102, 105], edges=(122, 78, 58), round=[74, 82, 90, 98, 106, 114, 122]),
    "black": dict(ramp=ENAMEL, field=[45, 47, 49, 51], edges=(66, 36, 24), round=[30, 36, 42, 48, 55, 62, 70]),
    "grey": dict(ramp=ENAMEL, field=[76, 79, 82, 85], edges=(104, 60, 44), round=[58, 64, 70, 76, 82, 88, 94]),
    "white": dict(ramp=WHITE, field=[198, 202, 206, 210], edges=(226, 172, 142), round=[150, 164, 178, 192, 206, 218, 228]),
    # The beacons' amber: Arcforge's output orange.
    "amber": dict(ramp=[(60, 0x5A3210), (95, 0x9E5A1C), (125, 0xC8782A), (150, 0xE8913A), (185, 0xF5B574)], field=[142, 148, 154, 160], edges=(178, 120, 95),
                  round=[110, 120, 130, 140, 150, 160, 170]),
    "yellow": dict(ramp=YELLOW, field=[158, 164, 170, 176], edges=(190, 140, 118), round=[130, 140, 150, 160, 170, 180, 190]),
    # Inside the cab: the walls' and ceiling's paint, a light grey leaning to a beige green; the floor's dark grey; and
    # the black cloth of the seat.
    "lining": dict(ramp=LINING, field=[160, 164, 168, 172], edges=(188, 140, 114), round=[136, 144, 152, 160, 168, 176, 184]),
    "floor": dict(ramp=FLOOR, field=[50, 53, 56, 59], edges=(70, 42, 32), round=[38, 43, 48, 53, 58, 63, 68]),
    "seat": dict(ramp=CLOTH, field=[30, 33, 36, 39], edges=(52, 24, 17), round=[22, 26, 30, 34, 38, 42, 46]),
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
                if dkind.startswith("coat:"):
                    # A coat of paint goes right to where it's given: a texel it only partly covers is coated.
                    box_ = [math.floor(min(a[0], b[0]) + 1e-6), math.floor(min(a[1], b[1]) + 1e-6), math.ceil(max(a[0], b[0]) - 1e-6), math.ceil(max(a[1], b[1]) - 1e-6)]
                r = face.region
                box_ = [max(0, box_[0]), max(0, box_[1]), min(r.tw, box_[2]), min(r.th, box_[3])]
                if dkind.startswith("tri:"):
                    dkind += ":" + ("L" if a[0] < b[0] else "R") + ("T" if a[1] < b[1] else "B")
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


# A flat rectangle of the model painted as one region of the sheet, which any number of faces lying in it show their own
# parts of: a wall's outside, cut up round its windows and shared with its door and its panes of glass, is still one
# painting. Decals are (kind, corner, corner), as a box's are.
class Skin:
    def __init__(self, corners, n, mat, decals=None, splits=None):
        whole = planar(corners, V(*n), mat, "skin")
        self.region, self.frame, self.n = whole.region, whole.frame, whole.n
        self.region.spec["splits"] = model_splits(whole, splits)
        u, v, u0, v0 = self.frame
        for kind, p0, p1 in decals or []:
            a, b = (V(*p0) @ u - u0, V(*p0) @ v - v0), (V(*p1) @ u - u0, V(*p1) @ v - v0)
            at = [round(min(a[0], b[0])), round(min(a[1], b[1])), round(max(a[0], b[0])), round(max(a[1], b[1]))]
            if kind.startswith("coat:"):
                at = [math.floor(min(a[0], b[0]) + 1e-6), math.floor(min(a[1], b[1]) + 1e-6), math.ceil(max(a[0], b[0]) - 1e-6), math.ceil(max(a[1], b[1]) - 1e-6)]
            self.region.decals.append((kind, [max(0, at[0]), max(0, at[1]), min(self.region.tw, at[2]), min(self.region.th, at[3])]))

    def face(self, verts, tag):
        u, v, u0, v0 = self.frame
        verts = wound(verts, self.n)
        face = Face(verts, self.n, self.region, [(float(q @ u) - u0, float(q @ v) - v0) for q in verts], tag)
        face.frame = self.frame
        return face


# A wall of a shell, `thick` through, standing across z (its corners x, y) or across x (its corners z, y): its outside
# at `at`, its inside `inward` (-1 or 1) of that. It's made in pieces, each an object of its own (so a door is one, and
# what's left of the wall beside a doorway another): a rectangle (a0, a1, b0, b1) with windows cut through it, each
# (a0, a1, b0, b1, style): "square", or "round" for one whose corners are rounded, the wall left standing in the corner
# pixels of its rectangle. Every piece shows its part of the wall's two skins, `outer` and `inner`. The edges through
# its thickness are painted `rim`, except an end of the whole wall that `ends` gives a skin for (the next wall's
# outside, which it carries on round the corner). Each window gets a pane across its outside, an object of its own
# showing the outer skin there: the window painted on it, clear between its frame and its glints.
def shell_wall(axis, at, inward, outer, inner, pieces, ends=None, thick=1.0, rim="lining"):
    point = (lambda a, b, t: V(a, b, t)) if axis == "z" else (lambda a, b, t: V(t, b, a))
    along = (lambda sign: (sign, 0, 0)) if axis == "z" else (lambda sign: (0, 0, sign))
    back = at + inward * thick
    for piece in pieces:
        a0, a1, b0, b1 = piece["rect"]
        holes = piece.get("holes", [])
        rounded = [h for h in holes if h[4] == "round"]
        A = sorted({a0, a1} | {a for h in holes for a in h[:2]} | {a for h in rounded for a in (h[0] + 1, h[1] - 1)})
        B = sorted({b0, b1} | {b for h in holes for b in h[2:4]} | {b for h in rounded for b in (h[2] + 1, h[3] - 1)})
        # Whether a point is in a window's opening: in its rectangle, and for a rounded one not in a corner pixel of it.
        opening = lambda h, a, b: (h[0] < a < h[1] and h[2] < b < h[3]
                                   and not (h[4] == "round" and (a < h[0] + 1 or a > h[1] - 1) and (b < h[2] + 1 or b > h[3] - 1)))
        filled = lambda i, j: (0 <= i < len(A) - 1 and 0 <= j < len(B) - 1
                               and not any(opening(h, (A[i] + A[i + 1]) / 2, (B[j] + B[j + 1]) / 2) for h in holes))
        faces = []
        for i in range(len(A) - 1):
            for j in range(len(B) - 1):
                if filled(i, j):
                    for t, skin in ((at, outer), (back, inner)):
                        faces.append(skin.face([point(A[i], B[j], t), point(A[i + 1], B[j], t), point(A[i + 1], B[j + 1], t), point(A[i], B[j + 1], t)], "wall"))

        # The edges through it: each run of them along one line, looking one way, is one strip of the sheet.
        def strip(run, n, corners):
            if not run:
                return
            lo, hi = corners(run[0])[0], corners(run[-1])[1]
            at_end = ends and axis_of(n) == "a" and line in ends
            skin = ends[line] if at_end else Skin([lo(at), hi(at), hi(back), lo(back)], n, rim)
            for k in run:
                c0, c1 = corners(k)
                faces.append(skin.face([c0(at), c1(at), c1(back), c0(back)], "edge"))

        axis_of = lambda n: "b" if n[1] else "a"
        for i, line in enumerate(A):
            for sign in (-1, 1):
                # Looking the way of sign: the cell behind it is filled and the one ahead isn't.
                run = []
                for j in range(len(B)):
                    behind, ahead = (i - 1, i) if sign > 0 else (i, i - 1)
                    if j < len(B) - 1 and filled(behind, j) and not filled(ahead, j):
                        run.append(j)
                    else:
                        strip(run, along(sign), lambda k: ((lambda t: point(line, B[k], t)), (lambda t: point(line, B[k + 1], t))))
                        run = []
        for j, line in enumerate(B):
            for sign in (-1, 1):
                run = []
                for i in range(len(A)):
                    behind, ahead = (j - 1, j) if sign > 0 else (j, j - 1)
                    if i < len(A) - 1 and filled(i, behind) and not filled(i, ahead):
                        run.append(i)
                    else:
                        strip(run, (0, sign, 0), lambda k: ((lambda t: point(A[k], line, t)), (lambda t: point(A[k + 1], line, t))))
                        run = []
        element(piece["name"], piece["group"], "mesh", faces, None)
        for k, h in enumerate(holes):
            # A rounded window's pane is its opening's shape: the middle the whole height, and a strip each side.
            parts = [h[:4]] if h[4] != "round" else [(h[0] + 1, h[1] - 1, h[2], h[3]), (h[0], h[0] + 1, h[2] + 1, h[3] - 1), (h[1] - 1, h[1], h[2] + 1, h[3] - 1)]
            panes = [outer.face([point(q[0], q[2], at), point(q[1], q[2], at), point(q[1], q[3], at), point(q[0], q[3], at)], "glass") for q in parts]
            element(f"{piece['name']}_glass_{k}", piece["group"], "mesh", panes, None)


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


# A convex solid as its faces, to be cut up: each a dict of its key (a name), its corners (poly), the way it looks (n)
# and the skin it shows its part of, or the material it's painted (mat) when it has none. cut() gives what of the solid
# lies where n . p <= d, and the face the cut leaves, painted `mat`; carved() makes an object of the faces.
def cut(faces, n, d, mat, key="cut"):
    n = V(*n)
    out, rim = [], []
    for face in faces:
        poly, kept = face["poly"], []
        for i in range(len(poly)):
            a, b = poly[i], poly[(i + 1) % len(poly)]
            da, db = float(n @ a) - d, float(n @ b) - d
            if da <= 1e-9:
                kept.append(a)
                if da >= -1e-9:
                    rim.append(a)
            if (da < -1e-9 and db > 1e-9) or (da > 1e-9 and db < -1e-9):
                q = a + (b - a) * (da / (da - db))
                kept.append(q)
                rim.append(q)
        if len(kept) >= 3:
            out.append(dict(face, poly=kept))
    corners = []
    for q in rim:
        if not any(np.linalg.norm(q - c) < 1e-6 for c in corners):
            corners.append(q)
    if len(corners) >= 3:
        middle = np.mean(corners, 0)
        u = np.cross(n, V(0, 1, 0) if abs(n[1]) < 0.9 else V(1, 0, 0))
        u = u / np.linalg.norm(u)
        v = np.cross(n, u)
        corners.sort(key=lambda q: math.atan2((q - middle) @ v, (q - middle) @ u))
        out.append(dict(key=key, poly=corners, n=n, mat=mat, skin=None))
    return out


def carved(name, group, faces, decals=None):
    made = []
    for face in faces:
        if face.get("skin"):
            made.append(face["skin"].face(face["poly"], face["key"]))
        else:
            made.append(planar(face["poly"], face["n"], face["mat"], face["key"]))
            made[-1].region.spec["splits"] = {"u": [], "v": []}
    element(name, group, "mesh", made, decals)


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
# t1 across x): one four-cornered piece per leg, mitred where two legs meet so no two faces lie in one plane. One
# material for all of it, or one for each leg.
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
        prism("%s_%d" % (name, i), group, mat if isinstance(mat, str) else mat[i], quad, t0, t1, axis="z" if plane == "xy" else "x")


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
# The locomotive: an EMD SD9043MAC, Canadian Pacific 9100, laid out from the reference model sent for it with the key
# lengths set to the published ones: 80 ft 2 in over the couplers' pulling faces, 54 ft 2 in between truck centres,
# 13 ft 7 in truck wheelbase, 45 in wheels, 15 ft 7 in to the cab roof.
#
# The cab end is the front, at -z. From the front: the pointed anticlimber over the pilot and its plow; the nose,
# tapered in plan to a shallow V, its top edges cut off; the wide cab with its windshield in two panes set in a V and
# leaning back, the roof sloped down to each side; the tall equipment hood behind it with its air intake grilles, a
# raised walk along each side of it (low on the right over a long box, high on the left on a deck reached by steps,
# a tall box between it and the cab); the lower engine hood with its row of doors; the radiators flared out over the
# walkways, three fans in their top; the dynamic brake at the back with its fan, the corners of the end cut off under an
# overhanging top. Under it the long fuel tank between two three-axle HTCR-II radial trucks.
#
# Paint: Canadian Pacific's red all over, underframe and trucks black, red and
# white tape along the sill, white grabs at the steps; 9100 in white under the cab windows and across the rear end,
# and on the nose's two number boards. The railroad's name, its initials and its emblem are not painted: blank white
# stands where they go (a box for each line of the name and a disc for the emblem on each side, a box on the nose). The tops of the nose,
# cab and hoods are dark grey; a red strip of hatches runs along each side of the engine hood's top.
RAIL_HEAD = (15, 19)            # a rail head, across from the track centre: the wheel tread sits on exactly this
WHEEL_R = 12                    # 45 in wheels
BOLSTER_Z = 172.5               # 54 ft 2 in between truck centres
AXLES = (-43.25, 1.0, 43.25)    # a truck's axles from its centre, towards the locomotive's end: 13 ft 7 in over them, the inner gap the longer
AXLE_Z = 43.25
HALF = 32.5                     # half the width over the sills
CAB_W = 32
HOOD_W = 19
DECK = 38.5                     # the walkway
SLAB = 34.5                     # the walkway slab's underside (its edge is the sill)
SILL = 29.5                     # the centre sill's underside
END = {-1: 242.5, 1: 242.5}     # the pilot plates' faces, where the couplers' shanks come out: 80 ft 2 in over the pulling faces
WELL = 229                      # the step wells run from here to the pilot plates
NOSE = (-235, -225.5, -206.5)   # the nose's point, its front corners, and where it meets the cab
NOSE_W = (28.5, 32)             # half its width at the front corners and at the cab
NOSE_TOP = 79
CAB = (-206.5, -148.5)
EAVE = 91.5
CAB_ROOF = 99.5
COWL = 70                       # the windshield's faces start here, at the top of the nose's walls
TALL = (-148.5, -14.5)          # the equipment hood
TALL_TOP = 99
ENGINE = (-14.5, 85.5)          # the engine hood
ENGINE_TOP = 93.5
RADIATOR = (85.5, 191.5)
WING = 72.5                      # the radiators flare out from here up
RADIATOR_TOP = 98
REAR = (191.5, 214, 222, 229)   # the dynamic brake hood: its start, where its corners are cut, where the cut ends, its end (where the step wells start: behind it is the platform)
REAR_TOP = 100
FANS = (104.5, 136.5, 168.5)    # the radiator's three fans, 32 px apart as on both reference models
TANK = (-92, 92)
RAIL_Y = DECK + 20.5
COUPLER_Y = 18.3                # the coupler's centre line, 34 1/2 in above the rail
COUPLER_REACH = 13              # from a pilot plate's face to the coupler's pulling face
ROAD_NUMBER = "9100"
CAB_FLOOR = 60                  # the cab's floor, at the height of the raised walks behind it
SEAT = 73.5                     # the top of the engineer's seat, where they sit: their eyes are level with the windows' middle
CHAIR = (20, -187.5)            # its post, across and along
STAND = (-9, 2, -205.5, -184.5) # the control stand's foot on the cab floor: across, and along from the front wall back
PASSAGE = (6, 16)               # the way through the nose from its door to the cab, across: right of the middle
STAIRWELL = CAB[0] + 8.5        # and how far back into the cab's floor its stairs come up

PIVOTS = {}
LIGHTS = []
# The cab's doors (the group each is, where it's hinged across and along, and how far it swings, in degrees), the
# control stand's handles (see build) and the mouth of the exhaust stack, for the entity code.
DOORS = {}
LEVERS = {}
EXHAUSTS = []


# An HTCR-II radial truck, taken piece by piece from the reference model's (lifted 1 px for the larger wheels) and
# checked against photographs of the real one. `out` is the way to the locomotive's end; sizes along it are from the
# middle of the wheelbase. Each side frame is one beam, shallow between the axles and humped over each of them, its
# underside arched over each journal; at the inner end it runs on as a slim nose to a cross beam, at the outer end it
# stops just past the journal. No pedestals: the journal boxes hang under it on a coil spring either side and are held
# along the truck by traction rods. A round bearing cap on each journal box; an upright damper beside the two end
# axles' boxes; a brake cylinder on the beam over the middle and outer axles, its rod running in to a cross shaft.
# Between the axles under the beam, a bracket with a yaw damper lying along it, a plate and two hangers, and inside
# them at the wheels the brake rigging's bars. On the beam's low parts the rubber springs, a plate across the truck
# on each pair. Between the side frames the motors and their ducts as one dark shape with the model's outline: two
# blocks standing up (at the inner end and behind the middle axle), open under its thin parts beside the wheels.
def truck(group, zc, out):
    hump, dip, low, arch = 25.5, 23, 15.5, 17
    u = lambda a: zc + out * a
    span = lambda a, b: tuple(sorted((u(a), u(b))))
    inner, mid, outer = AXLES
    under = lambda ua: [(ua + 7, low), (ua + 4, arch), (ua - 4, arch), (ua - 7, low)]
    outline = [(-67, low), (-67, 22.5), (-53, 22.5), (-51, hump), (-35, hump), (-33, dip), (-9, dip), (-7, hump), (9, hump), (11, dip), (32, dip), (34.5, hump), (50, hump),
               (52, 22), (52, low)] + under(outer) + under(mid) + under(inner)
    shape = [(-60, 28), (-47, 28), (-47, 18.5), (-17, 18.5), (-17, 28), (-4, 28), (-4, 18.5), (50.5, 18.5), (50.5, 10.5), (44, 4), (33, 6.5), (22, 5.5), (14, 8), (13.5, 16),
             (8, 16), (5, 5.5), (-17, 6), (-18.5, 8.5), (-27, 9), (-28.5, 16.5), (-33, 16.5), (-37, 7.5), (-40, 5.5), (-60, 6)]
    for side in (-1, 1):
        s = "l" if side < 0 else "r"
        x = lambda a, b: (min(side * a, side * b), max(side * a, side * b))
        face = "east" if side > 0 else "west"
        outer_caps = lambda *caps: caps if side > 0 else caps[::-1]
        casting(f"side_frame_{s}", group, "steel", [(u(a), b) for a, b in outline], *x(20.5, 25.5))
        for k, ua in enumerate(AXLES):
            za = u(ua)
            box(f"journal_{s}{k}", group, "gen", *x(20, 26.6), 8.8, 15.9, za - 4.85, za + 4.85)
            box(f"journal_foot_{s}{k}", group, "steel", *x(20.3, 23.8), 7.6, 8.8, za - 4.7, za + 4.7)
            cylinder(f"bearing_cap_{s}{k}", group, "gen", "x", (x(26.6, 27.2)[0], WHEEL_R, za), 0.6, 2.8, caps=outer_caps(None, "bearing"))
            for e in (-1, 1):
                box(f"coil_spring_{s}{k}{e}", group, "gen", *x(20.6, 23.5), 12, low, *sorted((za + e * 4.85, za + e * 7.4)),
                    decals=[(face, "coils", (0, 12, za + e * 4.85), (0, low, za + e * 7.4))])
            if k != 1:
                zd = u(ua + (-5.2 if k == 0 else 5.2))
                cylinder(f"damper_{s}{k}", group, "gen", "y", (side * 27.8, 11.8, zd), 11.6, 1.1, 6)
                box(f"damper_top_{s}{k}", group, "steel", *x(25.5, 29), 22, 23.6, zd - 1.2, zd + 1.2)
                box(f"damper_foot_{s}{k}", group, "steel", *x(26.6, 29), 11.4, 12.6, zd - 1.2, zd + 1.2)
            if k:
                c0 = ua - 7.2                           # its brake cylinder lies over the axle; the rod runs in from it to the cross shaft
                cylinder(f"brake_cylinder_{s}{k}", group, "gen", "z", (side * 28.3, 23.3, span(c0, c0 + 9.6)[0]), 9.6, 2.7)
                box(f"brake_rod_{s}{k}", group, "steel", *x(27.9, 28.7), 22.9, 23.7, *span(c0 - 4.3, c0))
                box(f"brake_shaft_{s}{k}", group, "steel", *x(20.5, 28.9), dip, dip + 1.2, *span(c0 - 6.3, c0 - 4.3))
        for i, (a0, a1) in enumerate(((-31.5, -28.2), (-14.1, -10.9), (28.4, 31.6))):
            box(f"brake_shoe_{s}{i}", group, "steel", *x(15.3, 18.7), 8.3, 18, *span(a0, a1))
        # The inner bay: one traction rod from journal to journal; the outer bay: a rod in from the outer journal.
        box(f"traction_rod_{s}0", group, "gen", *x(20.8, 21.8), 11.7, 13.6, *span(inner + 7.4, mid - 7.4))
        box(f"traction_rod_{s}1", group, "gen", *x(20.8, 21.8), 11.9, 13.8, *span(23.3, outer - 7.4))
        for i, (c, y0) in enumerate(((-30.5, 10.7), (-11.4, 10.6), (30.2, 10.9))):
            box(f"hanger_{s}{i}", group, "steel", *x(20.6, 22), y0, low, *span(c - 0.95, c + 0.95))
        for i, (a0, a1, y0, y1, d0, d1, yc, p0, p1) in enumerate(((-27.3, -21.5, 10.4, 14.8, -21.5, -13.7, 12.3, -14.9, -10.6), (14.6, 18.8, 11.2, 14.6, 18.8, 29.1, 13, 28.1, 32.4))):
            box(f"link_bracket_{s}{i}", group, "steel", *x(21, 25.4), y0, y1, *span(a0, a1))
            cylinder(f"yaw_damper_{s}{i}", group, "gen", "z", (side * 23.7, yc, span(d0, d1)[0]), d1 - d0, 1.4, 6)
            box(f"link_plate_{s}{i}", group, "steel", *x(25.5, 26), 9.3, 17.4, *span(p0, p1))
        for i, (a0, a1, b0, b1, y0, y1, legs) in enumerate(((-28.8, -12.2, -28.2, -14.1, 5.4, 8.6, ((-28.8, -26.5), (-14.3, -12.2))), (15.1, 29.6, 13.4, 28.4, 5.5, 9, ((15.8, 18.2), (26.5, 28.4))))):
            box(f"rigging_low_{s}{i}", group, "gen", *x(15.9, 17), y0, y0 + 1.3, *span(a0, a1))
            box(f"rigging_high_{s}{i}", group, "gen", *x(15.9, 17), y1, y1 + 1.4, *span(b0, b1))
            for j, (l0, l1) in enumerate(legs):
                box(f"rigging_leg_{s}{i}{j}", group, "gen", *x(15.9, 17), y0 + 1.3, y1, *span(l0, l1))
        for i, b0 in enumerate((-22.3, 21.8)):
            cylinder(f"rubber_spring_{s}{i}", group, "shade", "y", (side * 22, dip, u(b0)), 4.2, 3.4, 8)
    for i, b0 in enumerate((-22.3, 21.8)):
        box(f"spring_plate_{i}", group, "steel", -24.9, 24.9, dip + 4.2, dip + 5.2, *span(b0 - 4.8, b0 + 4.8))
    box("end_beam", group, "steel", -20.5, 20.5, low, 22.5, *span(-67, -62))
    casting("motors", group, "shade", [(u(a), b) for a, b in shape], -13, 13)
    order = sorted(range(3), key=lambda k: u(AXLES[k]))
    for n, k in zip(("front", "middle", "rear"), order):
        za = u(AXLES[k])
        wheelset = f"{group}/wheelset_{n}"
        PIVOTS[wheelset] = (0, WHEEL_R, za)
        cylinder("axle", wheelset, "gen", "x", (-14, WHEEL_R, za), 28, 1.75, caps=(None, None))
        for side in (-1, 1):
            s = "l" if side < 0 else "r"
            # The tread is the rail head's width and stands on it; the flange hangs 1 px inside it, in the flangeway.
            cylinder(f"wheel_{s}", wheelset, "gen", "x", (min(side * RAIL_HEAD[0], side * RAIL_HEAD[1]), WHEEL_R, za), 4, WHEEL_R, 16,
                     caps=("wheel", "wheel"), cap_mat="steel")
            cylinder(f"flange_{s}", wheelset, "gen", "x", (min(side * 14, side * 15), WHEEL_R, za), 1, WHEEL_R + 1, 16,
                     caps=("wheel", "wheel"), cap_mat="steel")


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


# The faces just made that are to be painted in one piece, not cut into plates: their doors and panels do that.
def whole(*tags):
    for face in ELEMENTS[-1]["faces"]:
        if face.tag in tags:
            face.region.spec["whole"] = True


def build():
    frame, hood, cab, nose, rails = "body/frame", "body/hood", "body/cab", "body/nose", "body/handrails"
    E, w1 = END[1], END[1] - 1
    doors = lambda wall, z0, z1, n, y0, y1: [(wall, "panel", (0, y0, z0 + (z1 - z0) * i / n), (0, y1, z0 + (z1 - z0) * (i + 1) / n)) for i in range(n)]

    # Underframe: the walkway slab, its edge the sill with red and white tape along its top, on the centre sill. Each
    # end: a platform between two step wells, the anticlimber on its end coming to a blunt point over the coupler, the
    # pilot plate under it (lower corners cut back), four treads in each well climbed from the side, each higher and
    # further in, their outer edges white. The front pilot carries a plow: a lip across its foot raked forward, and a sheet each side of the
    # coupler over it. A ditch light each side of both ends.
    tape = [(wall, "dashes", (0, DECK - 2, -WELL), (0, DECK, WELL)) for wall in ("east", "west")]
    box("deck", frame, "steel", -HALF, HALF, SLAB, DECK, -WELL, WELL, decals=tape)
    whole("east", "west")
    box("centre_sill", frame, "steel", -17.5, 17.5, SILL, SLAB, -w1, w1)
    for end, e in ((-1, "front"), (1, "rear")):
        z = lambda a, b: (min(end * a, end * b), max(end * a, end * b))
        out = "north" if end < 0 else "south"
        box(f"platform_{e}", frame, "steel", -17.5, 17.5, SLAB, DECK, *z(WELL, E))
        prism(f"anticlimber_{e}", frame, "steel", [(-21, end * E), (21, end * E), (21, end * (E + 4.5)), (16, end * (E + 7)), (0, end * (E + 11)), (-16, end * (E + 7)),
                                                    (-21, end * (E + 4.5))], SLAB - 1, DECK, axis="y")
        prism(f"pilot_{e}", frame, "steel", [(-31, SLAB), (-31, 12.5), (-21, 4.5), (21, 4.5), (31, 12.5), (31, SLAB)], *z(w1, E))
        box(f"draft_gear_{e}", frame, "shade", -6, 6, 12.5, SILL, *z(E - 14, w1))
        for side in (-1, 1):
            s = "l" if side < 0 else "r"
            x = lambda a, b: (min(side * a, side * b), max(side * a, side * b))
            box(f"well_back_{e}_{s}", frame, "steel", *x(19.5, HALF), 5.5, SLAB, *z(WELL - 0.5, WELL))
            box(f"well_side_{e}_{s}", frame, "steel", *x(16.5, 17.5), 23.5, SILL, *z(WELL, w1))
            # (The bottom tread is 12.5 px above the track's floor: a player steps 13.6.)
            for i, (top, inner, outer) in enumerate(((7.5, 25, 32), (15.5, 22.5, 29.5), (23, 20, 26.5), (30.5, 17.5, 23.5))):
                box(f"step_{e}_{s}{i}", frame, "steel", *x(inner, outer), top - 1.2, top, *z(WELL, w1), mats={"east" if side > 0 else "west": "white"})
            box(f"ditch_light_{e}_{s}", frame, "steel", *x(18.5, 22.5), 28.5, 32.5, *z(E, E + 1.5), decals=[(out, "lamp", (side * 18.5, 28.5, 0), (side * 22.5, 32.5, 0))])
            LIGHTS.append(dict(name=f"ditch_light_{e}_{s}", at=[side * 20.5, 30.5, end * (E + 1.5)], facing="-z" if end < 0 else "+z", size=[3, 3]))
        box(f"striker_{e}", frame, "steel", -5.5, 5.5, 13.5, 23.5, *z(E, E + 2.5), decals=[(out, "dot", (-3, 16, 0), (3, 20.6, 0))])
        box(f"coupler_carrier_{e}", frame, "steel", -4, 4, 12.5, 13.5, *z(E, E + 4))
        PIVOTS[f"coupler_{e}"] = (0, COUPLER_Y, end * E)
        coupler(f"coupler_{e}", end * E, end, COUPLER_Y)
    # The plow, on the front pilot only (as the reference has it). Its folds: how high, and how far ahead of the plate
    # at the middle; it sweeps back a little to each side. The lip is the pilot's width at its top and narrower at its
    # foot; the sheets over it stand each side of the coupler.
    folds, sweep = ((3.5, 7.7), (12.5, 3.2), (26, 2.0)), 0.05
    fore = lambda b: float(np.interp(b, [f[0] for f in folds], [f[1] for f in folds]))
    at = lambda a, b, back=False: V(a, b, -(E + (0 if back else fore(b) - sweep * abs(a))))
    polys, hints = [], []
    for side in (-1, 1):
        polys += [[at(0, 3.5), at(side * 21, 3.5), at(side * 31, 12.5), at(0, 12.5)], [at(side * 21, 3.5), at(side * 31, 12.5), at(side * 31, 12.5, True), at(side * 21, 3.5, True)]]
        hints += [V(0, 0, -1), V(side, -0.5, 0)]
    polys += [[at(-21, 3.5, True), at(21, 3.5, True), at(31, 12.5, True), at(-31, 12.5, True)], [at(-21, 3.5), at(0, 3.5), at(21, 3.5), at(21, 3.5, True), at(-21, 3.5, True)],
              [at(-31, 12.5), at(0, 12.5), at(31, 12.5), at(31, 12.5, True), at(-31, 12.5, True)]]
    hints += [V(0, 0, 1), V(0, -1, 0), V(0, 1, 0)]
    solid("plow", frame, "steel", polys, hints=hints)
    for side in (-1, 1):
        front = [at(side * 7, 12.5), at(side * 31, 12.5), at(side * 31, 26), at(side * 7, 26)]
        rear = [V(q[0], q[1], -E) for q in front]
        solid(f"plow_upper_{'l' if side < 0 else 'r'}", frame, "steel", [front, rear] + [[front[k], front[(k + 1) % 4], rear[(k + 1) % 4], rear[k]] for k in range(4)])
    # Over each truck's rubber springs, a bearer under the walkway each side.
    for end, e in ((-1, "front"), (1, "rear")):
        for side in (-1, 1):
            box(f"bearer_{e}_{'l' if side < 0 else 'r'}", frame, "steel", *sorted((side * 19, side * 28)), 31.5, SLAB, *sorted((end * (BOLSTER_Z - 30), end * (BOLSTER_Z + 30))))
    # Between the trucks: the fuel tank, round at its lower corners and flat against the centre sill (nothing is seen
    # through between them), and on the right two air reservoirs under the walkway.
    prism("fuel_tank", frame, "steel", [(-31, SILL), (-31, 13), (-28, 8), (-22, 5), (22, 5), (28, 8), (31, 13), (31, SILL)], *TANK)
    for i, (z0, z1) in enumerate(((-85, -42), (8, 86))):
        cylinder(f"reservoir_{i}", frame, "steel", "z", (29.3, 31.6, z0), z1 - z0, 2.3, 8)

    # The nose. In plan it tapers from the cab to its front corners and comes to a shallow point; its top is flat down
    # the middle and cut off along each side, and dark grey against glare. On the point the twin headlight, one lamp
    # over the other, let into it; on each front face a number board; across the point the white box where the
    # railroad's initials go.
    # There's a way through it, right of the middle, from a door in its right front face to the cab: the door, a group
    # of its own, hung at its outer edge and swinging in against the passage's right wall; inside it the walkway's own
    # floor for as far as the door swings, then two steps up, the second running on under the nose's back into a
    # stairwell in the cab's floor, where a last step up is the floor. So the nose is made as what's left of it: all of
    # it left of the passage, all of it right, and over the passage the head of the doorway and a roof.
    tip, corner, back = NOSE
    w0, w1n = NOSE_W
    # A front face runs from (w0, corner) to (0, tip): on it x = w0 * (z - tip) / (corner - tip). (xt, zt) is where the
    # flat top's edge meets it.
    k = (w0 - w1n) / (corner - back)
    zt = (w1n - 14 - k * back + w0 * tip / (corner - tip)) / (w0 / (corner - tip) - k)
    xt = w0 * (zt - tip) / (corner - tip)
    fz = lambda a: tip + (corner - tip) * abs(a) / w0                               # a front face's place along the locomotive, this far across
    on = lambda a, b: (a, b, fz(a))
    shape = {}
    for side in (-1, 1):
        t = "l" if side < 0 else "r"
        shape["wall_" + t] = ([V(side * w1n, DECK, back), V(side * w0, DECK, corner), V(side * w0, 70, corner), V(side * w1n, 70, back)], (side, 0, 0), "red", [])
        shape["cut_" + t] = ([V(side * w1n, 70, back), V(side * w0, 70, corner), V(side * xt, NOSE_TOP, zt), V(side * (w1n - 14), NOSE_TOP, back)], (side, 1, 0), "grey", [])
        marks = [(f"board_num:{ROAD_NUMBER}", on(side * 11, 65), on(side * 27.2, 58)), ("white", on(0, 54), on(side * 9.5, 46))]
        if side > 0:
            # The door, its outline under the board that runs on across its edge, and its window.
            marks = [("panel", on(PASSAGE[0], 76), on(PASSAGE[1], DECK))] + marks + [("window", on(8, 75), on(14, 67))]
        shape["front_" + t] = ([V(0, DECK, tip), V(side * w0, DECK, corner), V(side * w0, 70, corner), V(side * xt, NOSE_TOP, zt), V(0, NOSE_TOP, tip)], (side * 0.3, 0, -1),
                               "red", marks)
    shape["top"] = ([V(-(w1n - 14), NOSE_TOP, back), V(-xt, NOSE_TOP, zt), V(0, NOSE_TOP, tip), V(xt, NOSE_TOP, zt), V(w1n - 14, NOSE_TOP, back)], (0, 1, 0), "grey", [])
    shape["back"] = ([V(-w1n, DECK, back), V(-w1n, 70, back), V(-(w1n - 14), NOSE_TOP, back), V(w1n - 14, NOSE_TOP, back), V(w1n, 70, back), V(w1n, DECK, back)], (0, 0, 1),
                     "lining", [])
    shape["foot"] = ([V(-w1n, DECK, back), V(-w0, DECK, corner), V(0, DECK, tip), V(w0, DECK, corner), V(w1n, DECK, back)], (0, -1, 0), "steel", [])
    # Each of its faces is one painting, which every piece that's left of it shows its own part of.
    whole_nose = []
    for key, (poly, hint, mat, marks) in shape.items():
        n = np.cross(poly[1] - poly[0], poly[2] - poly[0])
        n = n / np.linalg.norm(n) * (1 if n @ V(*hint) > 0 else -1)
        whole_nose.append(dict(key=key, poly=poly, n=n, skin=Skin(poly, n, mat, decals=marks)))
    front = [face for face in whole_nose if face["key"] == "front_r"][0]
    p0, p1 = PASSAGE
    head, ceiling, deep = 76, 78, -224          # the doorway's head (as the door's outline has it); the passage's ceiling behind it; how far back the head is that low
    carved("nose_l", nose, cut(whole_nose, (1, 0, 0), p0, "lining"))
    carved("nose_r", nose, cut(whole_nose, (-1, 0, 0), -p1, "lining"))
    over = cut(cut(whole_nose, (-1, 0, 0), -p0, "lining"), (1, 0, 0), p1, "lining")
    carved("nose_door_head", nose, cut(cut(over, (0, -1, 0), -head, "lining"), (0, 0, 1), deep, "lining"))
    carved("nose_roof", nose, cut(cut(over, (0, -1, 0), -ceiling, "lining"), (0, 0, -1), -deep, "lining"))
    box("headlight_front", nose, "red", -3, 3, 66, 78, tip - 0.5, tip + 3, decals=[("north", "lensv", (-2, 67, 0), (2, 77, 0))])
    LIGHTS.append(dict(name="headlight_front", at=[0, 72, tip - 0.5], facing="-z", size=[4, 10]))
    # The door: the front face from the passage's one side to its other, a pixel through, its window clear in both
    # its faces. It turns on its inner corner at the outer edge, a little off the wall it comes to lie along.
    lean = (corner - tip) / w0
    through = math.hypot(1, lean)               # a pixel through, measured along the locomotive
    outer = [V(p0, DECK, fz(p0)), V(p1, DECK, fz(p1)), V(p1, head, fz(p1)), V(p0, head, fz(p0))]
    inner = [q + V(0, 0, through) for q in outer]
    leaf = [front["skin"].face(outer, "outer"), planar(inner, -front["n"], "lining", "inner")]
    middle = np.mean(outer + inner, 0)
    for i in range(4):
        edge = [outer[i], outer[(i + 1) % 4], inner[(i + 1) % 4], inner[i]]
        n = np.cross(edge[1] - edge[0], edge[2] - edge[0])
        leaf.append(planar(edge, n if n @ (np.mean(edge, 0) - middle) > 0 else -n, "lining", "edge%d" % i))
    for face in leaf[1:]:
        face.region.spec["splits"] = {"u": [], "v": []}
    element("leaf", "door_nose", "mesh", leaf, [("inner", "panel", tuple(inner[0]), tuple(inner[2])),
                                                   ("inner", "window", (8, 75, fz(8) + through), (14, 67, fz(14) + through))])
    hinge = (p1 - 0.25, fz(p1) + through)
    PIVOTS["door_nose"] = (hinge[0], DECK, hinge[1])
    NOSE_DOOR = dict(group="door_nose", hinge=[hinge[0], round(hinge[1], 3)], swing=round(90 + math.degrees(math.atan(lean)), 2))
    # The steps, 5 px each: the first where the door's swing ends, the second on into the cab's stairwell.
    box("nose_step_0", nose, "lining", p0, p1, DECK, DECK + 5, -218, -211, mats={"up": "floor"})
    box("nose_step_1", nose, "lining", p0, p1, DECK, DECK + 10, -211, STAIRWELL, mats={"up": "floor"})

    # The cab, a room on its raised floor (along its foot outside, a row of low doors on the right and louvres on the
    # left). Its side and back walls are upright and a pixel through, with their windows cut in them and glass in the
    # windows: in each side wall two wide ones between two narrow ones, the number under them, and one each side in the
    # back wall, the right one in the door. The door is the back wall from the equipment hood to the cab's right corner,
    # a group of its own that swings in on its hinge at the corner: outside it is the raised walk along the hood, a
    # short step down. The front is a V in plan from the side walls to a point on the middle line, leaning back from the
    # top of the nose to the eave: a slab each side, a pane of glass in each. Under them, inside, the nose's back is the
    # front wall, the way through the nose a gap in it, and the nose's stairs come up through the floor behind the gap.
    # The roof slopes down to each side from a flat, dark grey top; inside the ceiling is flat at the eaves. The walls
    # and ceiling are lined a light grey green, the floor dark.
    c0, c1, y0, y1 = CAB[0], CAB[1], CAB_FLOOR, EAVE
    vee = 13
    ws = lambda y: c0 + (max(y, COWL) - COWL) * 0.2875            # the windshield's side edge at this height: it leans back 2 in 7
    base = doors("east", -198.5, -150.5, 4, 40.5, 52.5)
    base += [("west", "louvres", (0, 51.5, z0), (0, 42.5, z1)) for z0, z1 in ((-196.5, -184.5), (-180.5, -169.5), (-163.5, -152.5))]
    # The floor is in three: left of the stairwell, right of it, and behind it between them. One floor to look at.
    box("cab_base_l", cab, "red", -CAB_W, PASSAGE[0], DECK, y0, c0, c1, decals=[d for d in base if d[0] == "west"], mats={"up": "floor", "east": "lining"})
    whole("west")
    box("cab_base_r", cab, "red", PASSAGE[1], CAB_W, DECK, y0, c0, c1, decals=[d for d in base if d[0] == "east"], mats={"up": "floor", "west": "lining"})
    whole("east")
    box("cab_base_m", cab, "red", PASSAGE[0], PASSAGE[1], DECK, y0, STAIRWELL, c1, mats={"up": "floor", "north": "lining"})
    for part in ELEMENTS[-3:]:
        for face in part["faces"]:
            if face.tag == "up":
                face.region.spec["edges"] = False
    # The openings, each (from, to, foot, head): along the cab on the side walls, across it on the back wall.
    side_windows = [(z0, z1, 77.5, 89.5) for z0, z1 in ((-194, -187), (-186, -177), (-176, -167), (-166, -159))]
    rear_door, rear_door_window, rear_window = (20, CAB_W, y0, y1), (21.5, 30.5, 76.5, 89.5), (-30.5, -21.5, 76.5, 89.5)
    across = lambda h, z: ((h[0], h[2], z), (h[1], h[3], z))        # an opening's corners on an end wall
    lengthways = lambda h, x: ((x, h[2], h[0]), (x, h[3], h[1]))    # and on a side wall
    upright = c0 + 6.5                                              # the side walls are upright boxes from here back; before it, the piece that leans with the windshield

    def end_corners(z):
        return [V(-CAB_W, y0, z), V(CAB_W, y0, z), V(CAB_W, y1, z), V(-CAB_W, y1, z)]

    def side_corners(x, z0, z1):
        return [V(x, y0, z0), V(x, y0, z1), V(x, y1, z1), V(x, y1, z0)]

    side_skins = {}
    for side, facing in ((-1, "west"), (1, "east")):
        x = side * CAB_W
        paint_out = [("sash",) + lengthways(h, x) for h in side_windows] + [(f"num:white:{ROAD_NUMBER}", (x, 61.5, -188.5), (x, 68.5, -165.5))]
        side_skins[x] = Skin(side_corners(x, c0, c1), (side, 0, 0), "red", decals=paint_out)
        side_skins[x].region.spec["whole"] = True
        inside = Skin(side_corners(x - side, upright, c1 - 1), (-side, 0, 0), "lining")
        shell_wall("x", x, -side, side_skins[x], inside,
                   [dict(name=f"cab_wall_{facing}", group=cab, rect=(upright, c1 - 1, y0, y1), holes=[tuple(h) + ("square",) for h in side_windows])])
        # Before it, up to the windshield's edge, which leans back: a piece of the wall with that edge.
        prism(f"cab_wall_{facing}_front", cab, "red", [(c0, y0), (upright, y0), (upright, y1), (ws(y1), y1), (c0, COWL)], *sorted((x, x - side)), axis="x",
              mats={"west" if side > 0 else "east": "lining"})
    # The back wall: the wall from the left corner to the door, and the door, hung at the right corner.
    paint_out = [("panel",) + across(rear_door, c1)] + [("window",) + across(h, c1) for h in (rear_window, rear_door_window)]
    shell_wall("z", c1, -1, Skin(end_corners(c1), (0, 0, 1), "red", decals=paint_out),
               Skin(end_corners(c1 - 1), (0, 0, -1), "lining", decals=[("panel",) + across(rear_door, c1 - 1)]),
               [dict(name="cab_wall_rear", group=cab, rect=(-CAB_W, rear_door[0], y0, y1), holes=[rear_window + ("round",)]),
                dict(name="leaf", group="door_rear", rect=rear_door, holes=[rear_door_window + ("round",)])], ends=side_skins)
    PIVOTS["door_rear"] = (rear_door[1] - 1, y0, c1 - 1)
    DOORS.update(rear_cab_door=dict(group="door_rear", hinge=[rear_door[1] - 1, c1 - 1], swing=-90), nose_door=NOSE_DOOR)
    # The windshield: a slab each side of the middle line, a pixel through, its pane clear in both its faces. Each is
    # in two pieces of one painting: the outer one stands on the nose's walls, the inner one starts at the nose's top,
    # so that nothing of it hangs down into the way through the nose.
    pane = lambda a, y, back=0.0: (a, y, ws(y) - vee * (1 - abs(a) / CAB_W) + back)
    for side, s in ((-1, "l"), (1, "r")):
        sheet = lambda a0, a1, foot, back=0.0: [V(*pane(side * a0, foot, back)), V(*pane(side * a1, foot, back)), V(*pane(side * a1, y1, back)), V(*pane(side * a0, y1, back))]
        n = np.cross(sheet(0, CAB_W, COWL)[1] - sheet(0, CAB_W, COWL)[0], sheet(0, CAB_W, COWL)[2] - sheet(0, CAB_W, COWL)[0])
        n = n / np.linalg.norm(n) * (-1 if n[2] > 0 else 1)
        outside = Skin(sheet(0, CAB_W, COWL), n, "red", decals=[("window", pane(side * 2.5, 90.5), pane(side * 29.5, 78.5))])
        inside = Skin(sheet(0, CAB_W, COWL, 1), -n, "lining", decals=[("window", pane(side * 2.5, 90.5, 1), pane(side * 29.5, 78.5, 1))])
        for part, a0, a1, foot in (("inner", 0, PASSAGE[1] + 0.5, NOSE_TOP - 0.5), ("outer", PASSAGE[1] + 0.5, CAB_W, COWL)):
            outer, inner = sheet(a0, a1, foot), sheet(a0, a1, foot, 1)
            faces = [outside.face(outer, "outer"), inside.face(inner, "inner")]
            middle = np.mean(outer + inner, 0)
            for i in range(4):
                edge = [outer[i], outer[(i + 1) % 4], inner[(i + 1) % 4], inner[i]]
                m = np.cross(edge[1] - edge[0], edge[2] - edge[0])
                faces.append(planar(edge, m if m @ (np.mean(edge, 0) - middle) > 0 else -m, "red", "edge%d" % i))
                faces[-1].region.spec["splits"] = {"u": [], "v": []}
            element(f"windshield_{s}_{part}", cab, "mesh", faces, None)

    # The engineer's chair, on the floor by the right side windows and facing the front: a plate on the floor, a post,
    # the seat on it with a low back and a headrest, and an arm each side, fixed to the back's side and carried on a
    # bracket off the seat's. All of it turns on the post.
    stand = y0
    cx, cz = CHAIR
    chair = "chair_engineer"
    PIVOTS[chair] = (cx, stand, cz)
    box("base", chair, "gen", cx - 3, cx + 3, stand, stand + 0.8, cz - 3, cz + 3)
    cylinder("post", chair, "gen", "y", (cx, stand + 0.8, cz), SEAT - 4 - (stand + 0.8), 1.2, 8, caps=(None, None))
    box("seat", chair, "seat", cx - 4.5, cx + 4.5, SEAT - 4, SEAT, cz - 5, cz + 4)
    box("back", chair, "seat", cx - 4, cx + 4, SEAT, SEAT + 9, cz + 3.5, cz + 5.5)
    box("headrest_post", chair, "gen", cx - 0.5, cx + 0.5, SEAT + 9, SEAT + 9.8, cz + 4.1, cz + 4.9)
    box("headrest", chair, "seat", cx - 2.5, cx + 2.5, SEAT + 9.8, SEAT + 12.8, cz + 3.8, cz + 5.4)
    for side, s in ((-1, "l"), (1, "r")):
        box(f"arm_{s}", chair, "seat", *sorted((cx + side * 4, cx + side * 5.5)), SEAT + 3.6, SEAT + 5, cz - 3, cz + 5.5)
        box(f"arm_bracket_{s}", chair, "gen", *sorted((cx + side * 4.5, cx + side * 5.3)), SEAT - 1.5, SEAT + 3.6, cz + 1.5, cz + 3.5)

    # The control stand, the MP15DC's: on the floor across the cab's middle, the nose's stairwell between it and the
    # engineer's chair, its end a pixel off the front wall. It stands side on to the cab, its
    # face looking across at the engineer, who sits beside its back end. It's in two halves of one width. Along the
    # face, a pedestal the stand's whole length. On it at the back end, by the engineer, a tall box (its gauges still
    # to come). On it at the front end the wing, the controller: a lower box whose face is turned a little to the
    # engineer, standing further out over the pedestal the nearer the front wall, with the three handles on it, at the
    # engineer's left hand as they sit; and on the wing the gauge panel, set back a little from its face and leaning
    # back from there up to the tall box's height, solid behind. And behind them all, against the pedestal's back, a
    # box higher than the pedestal (and than a player steps up) that stands out a little past the tall box's end.
    # Black, as most of them are.
    sx0, sx1, sz0, sz1 = STAND
    deck, face, behind, split = y0 + 8.5, sx1, sx1 - 6, (sz0 + sz1) / 2     # the pedestal's top, the stand's face and its back, and where the tall box starts
    top, low = deck + 17, deck + 13                                     # the tall box's top, and the wing's
    out, shelf, lean = 3, 2, 2                                          # how far out the wing's face is at the front wall; how far back from it the panel's foot is, and its top from its foot
    box("stand_pedestal", cab, "shade", behind, face, y0, deck, sz0, sz1)
    box("stand_tall", cab, "shade", behind, face, deck, top, split, sz1)
    prism("stand_controller", cab, "shade", [(behind, sz0), (face + out, sz0), (face, split), (behind, split)], deck, low, axis="y")
    box("stand_back", cab, "shade", sx0, behind, y0, deck + 5.5, sz0, sz1 + 1.5)
    box("stand_panel_foot", cab, "shade", sx0, behind, deck + 5.5, low, sz0, split)
    solid("stand_gauge_panel", cab, "shade", [
        [V(face + out - shelf, low, sz0), V(face - shelf, low, split), V(face - shelf - lean, top, split), V(face + out - shelf - lean, top, sz0)],
        [V(face + out - shelf - lean, top, sz0), V(face - shelf - lean, top, split), V(sx0, top, split), V(sx0, top, sz0)],
        [V(sx0, top, sz0), V(sx0, top, split), V(sx0, low, split), V(sx0, low, sz0)],
        [V(face + out - shelf, low, sz0), V(face - shelf, low, split), V(sx0, low, split), V(sx0, low, sz0)],
        [V(face + out - shelf, low, sz0), V(face + out - shelf - lean, top, sz0), V(sx0, top, sz0), V(sx0, low, sz0)],
        [V(face - shelf, low, split), V(face - shelf - lean, top, split), V(sx0, top, split), V(sx0, low, split)]])
    # The controller's face, as EMD made it: three units one above the other, each a plate with a slot across it that
    # its handle swings in. Top, the brake, its slot towards the engineer's end of the face; middle, the throttle, its
    # slot towards the far end; bottom, the reverser, smaller, in the middle. The face is the wing's, which isn't
    # square to the stand: places on it are so far along it from its middle (towards the engineer) and so far out
    # from it.
    length = math.hypot(out, split - sz0)
    run, square = ((-out) / length, (split - sz0) / length), ((split - sz0) / length, out / length)
    on = lambda far, off: (face + out / 2 + run[0] * far + square[0] * off, (sz0 + split) / 2 + run[1] * far + square[1] * off)
    units = dict(brake=(deck + 10.5, 1.2, 7, 1.5), throttle=(deck + 6.5, -1.2, 7, 1.5), reverser=(deck + 2.5, 0, 6, 1.4))
    for name, (y, far, wide, half) in units.items():
        prism(f"stand_plate_{name}", cab, "gen", [on(far - wide / 2, 0), on(far + wide / 2, 0), on(far + wide / 2, 0.3), on(far - wide / 2, 0.3)], y - half, y + half, axis="y")
        prism(f"stand_slot_{name}", cab, "seat", [on(far - wide / 2 + 0.7, 0.3), on(far + wide / 2 - 0.7, 0.3), on(far + wide / 2 - 0.7, 0.45), on(far - wide / 2 + 0.7, 0.45)],
              y - 0.5, y + 0.5, axis="y")

    # The three handles, each a group of its own that turns about an upright through its shaft, which stands inside
    # the wing behind the middle of its slot. As it stands in the model each points straight out of the face, the
    # middle of its swing: a flat arm out through the slot, a collar, and the grip, a round black handle thin at the
    # arm and thick at its end. (It's made pointing across the cab and then turned to the face.)
    def handle(group, y, far, reach, grip, thick):
        shaft, z = on(far, -3)
        PIVOTS[group] = (shaft, y, z)
        first = len(ELEMENTS)
        prism("arm", group, "gen", [(shaft, z - 0.5), (shaft + 3 + reach, z - 0.5), (shaft + 3 + reach, z + 0.5), (shaft, z + 0.5)], y - 0.3, y + 0.3, axis="y")
        cylinder("collar", group, "gen", "x", (shaft + 3 + reach - 0.5, y, z), 0.6, thick * 0.8, 8)
        cylinder("grip", group, "seat", "x", (shaft + 3 + reach, y, z), grip, thick * 0.62, 8, caps=(None, "plain"), radius_end=thick)
        # Turned about the shaft so that what pointed along x points square out of the face.
        cos, sin = square
        turned = set()
        for part in ELEMENTS[first:]:
            for part_face in part["faces"]:
                for corner in part_face.verts:
                    if id(corner) not in turned:
                        turned.add(id(corner))
                        a, c = corner[0] - shaft, corner[2] - z
                        corner[0], corner[2] = shaft + a * cos - c * sin, z + a * sin + c * cos
                n = part_face.n
                part_face.n = V(n[0] * cos - n[2] * sin, n[1], n[0] * sin + n[2] * cos)
        return [round(shaft, 3), round(z, 3)]

    # The brake swings from the engineer's end of its slot (released) to the far end (full on); the throttle from the
    # far end (idle) back towards the engineer (the last notch); the reverser from the engineer's end (reverse) through
    # the middle (neutral) to the far end (forward), the way the locomotive goes.
    LEVERS.update(throttle=dict(group="lever_throttle", pivot=handle("lever_throttle", units["throttle"][0], units["throttle"][1], 1.3, 4.6, 0.95), swing=[38, -38]),
                  reverser=dict(group="lever_reverser", pivot=handle("lever_reverser", units["reverser"][0], units["reverser"][1], 1.0, 2.8, 0.75), swing=[-30, 30]),
                  brake=dict(group="lever_brake", pivot=handle("lever_brake", units["brake"][0], units["brake"][1], 1.3, 4.6, 0.95), swing=[-38, 38]))

    rf = lambda a: ws(EAVE) - vee * (1 - abs(a) / CAB_W) - 0.5               # the roof's front edge, this far across
    flat = 23.5
    roof = []
    for side in (-1, 1):
        roof += [[V(side * CAB_W, EAVE, c1), V(side * CAB_W, EAVE, rf(CAB_W)), V(side * flat, CAB_ROOF, rf(flat)), V(side * flat, CAB_ROOF, c1)],
                 [V(0, EAVE, rf(0)), V(side * CAB_W, EAVE, rf(CAB_W)), V(side * flat, CAB_ROOF, rf(flat)), V(0, CAB_ROOF, rf(0))]]
    roof += [[V(-flat, CAB_ROOF, c1), V(-flat, CAB_ROOF, rf(flat)), V(0, CAB_ROOF, rf(0)), V(flat, CAB_ROOF, rf(flat)), V(flat, CAB_ROOF, c1)],
             [V(-CAB_W, EAVE, c1), V(-CAB_W, EAVE, rf(CAB_W)), V(0, EAVE, rf(0)), V(CAB_W, EAVE, rf(CAB_W)), V(CAB_W, EAVE, c1)],
             [V(-CAB_W, EAVE, c1), V(-flat, CAB_ROOF, c1), V(flat, CAB_ROOF, c1), V(CAB_W, EAVE, c1)]]
    solid("cab_roof", cab, "red", roof, hints=[V(-1, 1, 0), V(-0.3, 0, -1), V(1, 1, 0), V(0.3, 0, -1), V(0, 1, 0), V(0, -1, 0), V(0, 0, 1)], mats={"up": "grey", "down": "lining"})

    # The equipment hood behind the cab, the tallest part: an air intake grille high on each side, a screened opening
    # on the left, tall cabinet doors on the right. From the engine hood forward to the grilles' front its lower part
    # stands out a little: the doors. On its top the exhaust.
    t0, t1 = TALL
    marks = [("east", "panel", (0, 98, z0), (0, y0, z1)) for z0, z1, y0 in ((-146.5, -129.5, 56), (-128.5, -113.5, 76), (-112.5, -93.5, 76))]
    marks += [("east", "panel", (0, 75, -128.5), (0, 56, -88.5)), ("west", "mesh", (0, 98, -125.5), (0, 81, -111.5)), ("west", "panel", (0, 98, -100.5), (0, 76, -88.5))]
    box("equipment_hood", hood, "red", -HOOD_W, HOOD_W, DECK, TALL_TOP, t0, t1, mats={"up": "grey"}, decals=marks)
    whole("east", "west")
    for side, wall in ((-1, "west"), (1, "east")):
        s = "l" if side < 0 else "r"
        x = lambda a, b: (min(side * a, side * b), max(side * a, side * b))
        panels = doors(wall, -38.5, -14.5, 4, 42.5, 80.5) + [(wall, "panel", (0, 80.5, -78.5), (0, 42.5, -65.5)), (wall, "panel", (0, 56.5, -50.5), (0, 42.5, -42.5))]
        if side > 0:
            panels += [(wall, "white", (0, 72.5, -54.5), (0, 61.5, t1)), (wall, "white", (0, 57.5, -26.5), (0, 46.5, t1))]
        box(f"hood_doors_{s}", hood, "red", *x(HOOD_W, 21.5), DECK, 81.5, -86.5, t1, decals=panels)
        whole(wall)
        box(f"intake_grille_{s}", hood, "red", *x(HOOD_W, 20.5), 81.5, TALL_TOP - 0.5, -80.5, -38.5, decals=[(wall, "louvres", (0, 97.5, -79.5), (0, 82.5, -39.5))])
        whole(wall)
    box("exhaust", hood, "black", -10, 8, TALL_TOP, TALL_TOP + 1.5, -30, -22, decals=[("up", "dot", (-9, 0, -29), (7, 0, -23))])
    EXHAUSTS.append([-1, TALL_TOP + 1.9, -26])
    # Beside it on the right a long low box under a raised walk, a step at its back end. On the left a tall box against
    # the cab, a deck on from it at the cab floor's height, a box under the deck's back end, and three steps down from
    # that to the walkway.
    box("walk_box_r", hood, "red", HOOD_W, CAB_W, DECK, 53.5, t0, -86.5, mats={"up": "steel"}, decals=doors("east", -146.5, -89.5, 3, 40.5, 52.5))
    box("walk_step_r", hood, "red", 21.5, CAB_W, DECK, 46, -86.5, -79.5, mats={"up": "steel"})
    box("tall_box_l", hood, "red", -CAB_W, -HOOD_W, DECK, 75.5, t0, -126.5, mats={"up": "grey"}, decals=[("west", "panel", (0, 73.5, -146.5), (0, 40.5, -128.5))])
    box("high_walk_l", hood, "steel", -CAB_W, -HOOD_W, 59, 60, -126.5, -86.5)
    box("walk_box_l", hood, "red", -CAB_W, -21.5, DECK, 60, -86.5, -56.5, mats={"up": "steel"}, decals=[("west", "panel", (0, 58, -84.5), (0, 40, -58.5))])
    for i, top in enumerate((45.5, 52.5)):
        box(f"walk_step_l{i}", hood, "red", -CAB_W, -21.5, DECK, top, -46.5 - 5 * i, -41.5 - 5 * i, mats={"up": "steel"})
    box("walk_step_l2", hood, "red", -CAB_W, -21.5, DECK, 60, -56.5, -51.5, mats={"up": "steel"})
    # The guard: a sheet along the raised walk's outer edge from the tall box back, standing on the walk, and on down
    # beside the stairs to the walkway, its top edge falling with the handrail over it and its foot cut to the steps.
    casting("walk_guard_l", hood, "red", [(-126.5, 60), (-126.5, 73), (-58, 73), (-39, 54), (-39, DECK), (-41.5, DECK), (-41.5, 45.5), (-46.5, 45.5), (-46.5, 52.5),
                                           (-51.5, 52.5), (-51.5, 60)], -CAB_W, -CAB_W + 0.5)

    # The engine hood: lower, a row of tall doors along each side, and along each side of its dark grey top a red strip
    # of hatches from its front end most of the way back. Blank white where the railroad's name and emblem go:
    # on the right the emblem's disc towards the back and the name's two lines forward of it, running on over the
    # equipment hood's doors; on the left the disc at the front and the lines back from it, on over the radiators' doors.
    e0, e1 = ENGINE
    marks = []
    for wall in ("east", "west"):
        marks += [(wall, "panel", (0, 87.5, e0 + 1), (0, 42.5, -4.5))] + doors(wall, -4.5, e1, 9, 42.5, 87.5)
    marks += [("east", "disc", (0, 83.5, 45.5), (0, 43.5, 85.5)), ("east", "white", (0, 72.5, e0), (0, 61.5, 42.5)), ("east", "white", (0, 57.5, e0), (0, 46.5, 42.5))]
    marks += [("west", "disc", (0, 83.5, -13.5), (0, 43.5, 26.5)), ("west", "white", (0, 72.5, 28.5), (0, 61.5, e1)), ("west", "white", (0, 57.5, 28.5), (0, 46.5, e1))]
    box("engine_hood", hood, "red", -HOOD_W, HOOD_W, DECK, ENGINE_TOP, e0, e1, mats={"up": "grey"}, decals=marks)
    whole("east", "west")
    for side in (-1, 1):
        a0, a1 = sorted((side * 6.5, side * HOOD_W))
        box(f"hatch_{'l' if side < 0 else 'r'}", hood, "red", a0, a1, ENGINE_TOP, ENGINE_TOP + 0.5, e0, 67.5,
            decals=[("up", "panel", (a0, 0, e0), (a1, 0, 27.5)), ("up", "panel", (a0, 0, 27.5), (a1, 0, 67.5))])
        whole("up")
    box("horn_post", hood, "black", -1, 1, ENGINE_TOP, ENGINE_TOP + 5, 38.2, 39.8)
    for i, (a, z0, z1) in enumerate(((-2.6, 39, 32), (2.6, 39, 33), (0, 39, 45))):
        wide = ("hole", None) if z1 < z0 else (None, "hole")
        cylinder(f"horn_{i}", hood, "black", "z", (a, ENGINE_TOP + 5.6, min(z0, z1)), abs(z1 - z0), 1.6 if z1 < z0 else 0.7, 8, caps=wide, radius_end=0.7 if z1 < z0 else 1.6)

    # The radiators: the hood's walls up to the wings, which flare out over the walkways and close in again to a flat
    # top; the intake grilles on the wings' slanted undersides, three to a side; three fans in the top.
    r0, r1 = RADIATOR
    marks = doors("east", r0 + 3, r1 - 3, 10, 40.5, 71.5) + doors("west", r0 + 3, r1 - 3, 10, 40.5, 71.5)
    marks += [("west", "white", (0, WING, r0), (0, 61.5, 124.5)), ("west", "white", (0, 57.5, r0), (0, 46.5, 97.5))]      # the name's lines run on, the upper one just under the wing
    box("radiator_hood", hood, "red", -HOOD_W, HOOD_W, DECK, WING, r0, r1, decals=marks)
    whole("east", "west")
    wing = [(-21, WING), (-31.5, 92), (-31.5, 94), (-26, RADIATOR_TOP), (26, RADIATOR_TOP), (31.5, 94), (31.5, 92), (21, WING)]
    slope = lambda side, y: side * (21 + (y - WING) * 10.5 / 19)
    grilles = [(tag, "louvres", (slope(side, 90.5), 90.5, r0 + 1.5 + 35 * i), (slope(side, 74.5), 74.5, r0 + 34.5 + 35 * i)) for tag, side in (("side0", -1), ("side6", 1)) for i in range(3)]
    prism("radiator_wings", hood, "red", wing, r0, r1, decals=grilles)
    whole("side0", "side6")
    for i, zc in enumerate(FANS):
        cylinder(f"fan_{i}", hood, "black", "y", (0, RADIATOR_TOP - 0.5, zc), 4, 13.5, 12, caps=(None, "fan"), cap_mat="steel")

    # The dynamic brake hood at the back, ending where the step wells start (the platform is behind it): screens low in
    # its sides, a slot under them, louvres above; its end's corners cut off below an overhanging top, a louvre on each
    # cut face; on the end the twin headlight, the number, and the rungs of a ladder left of the middle. In its top the
    # brake's fan.
    d0, d1, d2, d3 = REAR
    foot = [(-HOOD_W, d0), (HOOD_W, d0), (HOOD_W, d1), (12, d2), (-12, d2), (-HOOD_W, d1)]
    marks = []
    for wall in ("east", "west"):
        marks += [(wall, "mesh", (0, 73, d0 + 2), (0, 55, d0 + 11.5)), (wall, "mesh", (0, 73, d0 + 12.5), (0, 55, d1 - 1)), (wall, "dot", (0, 53, d0 + 2), (0, 47, d1 - 2)),
                  (wall, "louvres", (0, 97, d0 + 4), (0, 82, d1 - 4))]
    slanted = lambda a: d1 + (d2 - d1) * (HOOD_W - abs(a)) / (HOOD_W - 12)
    marks += [(tag, "louvres", (side * 17.5, 73, slanted(17.5)), (side * 13.5, 58, slanted(13.5))) for tag, side in (("side2", 1), ("side4", -1))]
    prism("brake_hood", hood, "red", foot, DECK, REAR_TOP, axis="y", decals=marks)
    whole("east", "west")
    box("brake_hood_end", hood, "red", -12, 12, DECK, REAR_TOP, d2, d3,
        decals=[("south", "lensv", (-2, 81, 0), (2, 91, 0)), ("south", f"num:white:{ROAD_NUMBER}", (-11, 63, 0), (12, 70, 0))])
    LIGHTS.append(dict(name="headlight_rear", at=[0, 86, d3], facing="+z", size=[4, 10]))
    for side in (-1, 1):
        prism(f"brake_hood_overhang_{'l' if side < 0 else 'r'}", hood, "red", [(side * HOOD_W, d1), (side * HOOD_W, d3 - 3.75), (side * 12, d3), (side * 12, d2)], 90, REAR_TOP, axis="y")
    box("brake_fan_base", hood, "black", -15.5, 15.5, REAR_TOP, REAR_TOP + 1, 194, 222)
    cylinder("brake_fan", hood, "black", "y", (0, REAR_TOP + 1, 208), 1.5, 13, 12, caps=(None, "fan"), cap_mat="steel")
    for i, y in enumerate((52, 62, 72, 82, 92)):
        box(f"rung_{i}", rails, "white", -10, -3, y - 0.5, y + 0.5, d3 + 1.4, d3 + 2.2)
        for a in (-10, -3.8):
            box(f"rung_leg_{i}_{a}", rails, "white", a, a + 0.8, y - 0.5, y + 0.5, d3, d3 + 1.4)

    # Handrails, red, all of a piece. Along each side on stanchions off the sill, from the white post at the rear step
    # well's inner end forward, rising over the raised walks (the left one higher, and climbing once more) and running
    # 3 px on along the cab's side, which carries it. At each step well a white post either end of it, from the walkway
    # at the inner end and from the bottom tread at the outer, over the pilot plate; from the outer post a rail in over
    # the well's end to the platform's corner, out along the platform's side to its end and across the end, on posts.
    # And from each front well's inner post a rail back along the nose to the cab's corner.
    def level(run, z):
        # A rail's height at z, between the corners of its run.
        for (z0, y0), (z1, y1) in zip(run, run[1:]):
            if min(z0, z1) <= z <= max(z0, z1):
                return y0 + (y1 - y0) * (z - z0) / (z1 - z0)
    rail = (RAIL_Y - 0.5, RAIL_Y + 0.5)
    for side, run, posts, high in ((1, [(WELL - 1.5, RAIL_Y), (-70, RAIL_Y), (-88, 75), (CAB[1] - 3, 75)], (-90, -113, -143), 53.5),
                                   (-1, [(WELL - 1.5, RAIL_Y), (-36, RAIL_Y), (-58, 81), (-117, 81), (-128, 91), (CAB[1] - 3, 91)], (-60, -81, -106, -138), 60)):
        s = "l" if side < 0 else "r"
        x = (min(side * 32, side * 33), max(side * 32, side * 33))
        pipe(f"handrail_{s}", rails, "red", run, "zy", *x)
        for i, zc in enumerate((216, 191, 166, 141, 114, 87, 61, 36, 10, -15) + ((-41, -62) if side > 0 else (-31,))):
            box(f"stanchion_{s}{i}", rails, "red", *x, DECK, RAIL_Y - 0.5, zc - 0.5, zc + 0.5)
        for i, zc in enumerate(posts):
            box(f"stanchion_high_{s}{i}", rails, "red", *x, DECK, level(run, zc) - 0.5, zc - 0.5, zc + 0.5)
        for end in (-1, 1):
            z = lambda a, b: (min(end * a, end * b), max(end * a, end * b))
            box(f"step_post_{s}{end}0", rails, "white", *x, DECK, RAIL_Y + 0.5, *z(WELL - 1.5, WELL - 0.5))
            box(f"step_post_{s}{end}1", rails, "white", *x, 6.3, RAIL_Y + 0.5, *z(E - 1, E))
            box(f"corner_rail_{s}{end}", rails, "red", *sorted((side * 20.5, side * 32)), *rail, *z(E - 1, E))
            box(f"corner_rail_side_{s}{end}", rails, "red", *sorted((side * 19.5, side * 20.5)), *rail, *z(E - 1, E + 3.5))
        box(f"nose_rail_{s}", rails, "red", *x, *rail, -(WELL - 1.5), CAB[0] + 3)
    for end, e in ((-1, "front"), (1, "rear")):
        z = sorted((end * (E + 3.5), end * (E + 4.5)))
        box(f"end_rail_{e}", rails, "red", -20.5, 20.5, *rail, *z)
        for i, a in enumerate((-20.5, -7.5, 6.5, 19.5)):
            box(f"end_post_{e}{i}", rails, "red", a, a + 1, DECK, RAIL_Y - 0.5, *z)

    truck("truck_front", -BOLSTER_Z, -1)
    truck("truck_rear", BOLSTER_Z, 1)
    PIVOTS["truck_front"], PIVOTS["truck_rear"] = (0, 21, -BOLSTER_Z), (0, 21, BOLSTER_Z)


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
    paint_region(sheet, grain, region)
    # A face that ends less than half way across its last texel (a slanted face's length is seldom whole) shows only a
    # sliver of that texel: the texel before it over again, not a thin line of an edge's or another paint's tone.
    x0, y0, w, h = region.x, region.y, region.tw, region.th
    if region.su == 1.0 and w > 3 and w - region.w > 0.5:
        sheet[y0:y0 + h, x0 + w - 1] = sheet[y0:y0 + h, x0 + w - 2]
    if region.sv == 1.0 and h > 3 and h - region.h > 0.5:
        sheet[y0 + h - 1, x0:x0 + w] = sheet[y0 + h - 2, x0:x0 + w]


def paint_region(sheet, grain, region):
    m = MATS[region.mat]
    x0, y0, w, h = region.x, region.y, region.tw, region.th
    g = grain[y0:y0 + h, x0:x0 + w]

    def put(x, y, ramp, lum):
        if 0 <= x < w and 0 <= y < h:
            sheet[y0 + y, x0 + x] = rgb(colour(ramp, lum) if ramp else lum)

    def grained(x, y, lum, step=1.5, ramp=None):
        if 0 <= x < w and 0 <= y < h:
            put(x, y, ramp or m["ramp"], lum + round((g[y, x] - 1.5) * step))

    worn = None
    if region.paint == "plate":
        # Paint laid over part of the face, a band (coat) or a three-cornered piece (tri: its square corner is the
        # one named, Left or Right and Top or Bottom of its box): which paint each texel wears. The plates' edges
        # and seams, and whatever is painted on later, take that paint's tones.
        for kind, (a, c, b, d) in region.decals:
            if kind.startswith(("coat:", "tri:")) and b > a and d > c:
                worn = worn or [[m] * w for _ in range(h)]
                part = kind.split(":")
                for y in range(c, min(d, h)):
                    for x in range(a, min(b, w)):
                        if part[0] == "tri":
                            fx, fy = (x + 0.5 - a) / (b - a), (y + 0.5 - c) / (d - c)
                            if (1 - fx if "R" in part[2] else fx) + (1 - fy if "B" in part[2] else fy) > 1:
                                continue
                        worn[y][x] = MATS[part[1]]
        at = lambda x, y: worn[y][x] if worn else m
        for y in range(h):
            for x in range(w):
                put(x, y, at(x, y)["ramp"], at(x, y)["field"][g[y, x]])

        # A plate's edge texel: lit (0), dark (1), a seam (2) or a corner between lit and dark (3).
        def edge(x, y, k, step=1.5):
            if 0 <= x < w and 0 <= y < h:
                grained(x, y, at(x, y)["edges"][k] if k < 3 else at(x, y)["field"][1], step, at(x, y)["ramp"])

        lit, dark, seam = m["edges"]
        us = [0] + sorted(u for u in region.spec.get("splits", {}).get("u", []) if 2 < u < w - 2) + [w]
        vs = [0] + sorted(v for v in region.spec.get("splits", {}).get("v", []) if 2 < v < h - 2) + [h]
        if len(us) == 2 and w > 64 and not region.spec.get("whole"):
            us = [round(w * i / math.ceil(w / 64)) for i in range(math.ceil(w / 64) + 1)]
        if len(vs) == 2 and h > 64:
            vs = [round(h * i / math.ceil(h / 64)) for i in range(math.ceil(h / 64) + 1)]
        for a, b in zip(us, us[1:]):
            for c, d in zip(vs, vs[1:]):
                right, bottom = b - (1 if b < w else 0), d - (1 if d < h else 0)
                if bottom - c >= 5 and region.spec.get("edges", True):
                    for x in range(a, right):
                        edge(x, c, 0)
                        edge(x, bottom - 1, 1)
                if right - a >= 5 and region.spec.get("edges", True):
                    for y in range(c, bottom):
                        edge(a, y, 0)
                        edge(right - 1, y, 1)
                if bottom - c >= 5 and right - a >= 5 and region.spec.get("edges", True):
                    edge(right - 1, c, 3)
                    edge(a, bottom - 1, 3)
                if b < w:
                    for y in range(c, d):
                        edge(b - 1, y, 2, 1)
                if d < h:
                    for x in range(a, b):
                        edge(x, d - 1, 2, 1)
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
                elif style == "hole":
                    put(x, y, STEEL, 84 if dist > r - 1.1 else 24 + 3 * (g[y, x] % 2))
                else:
                    put(x, y, m["ramp"], m["field"][g[y, x]])

    lit, dark, seam = m["edges"]
    base = m
    for kind, (a, c, b, d) in region.decals:
        if kind.startswith(("coat:", "tri:")):
            continue
        for y in range(c, d):
            for x in range(a, b):
                # Whatever is painted here takes the tones of the paint it lies on.
                m = worn[y][x] if worn and y < h and x < w else base
                lit, dark, seam = m["edges"]
                edge_tl, edge_br = x == a or y == c, x == b - 1 or y == d - 1
                if kind.startswith("num:"):
                    # A road number, in the paint named.
                    _, tint, text = kind.split(":")
                    place, col, row = (x - a) // 6, (x - a) % 6, y - c
                    glyph = DIGITS.get(text[place]) if place < len(text) else None
                    if glyph and col < 5 and row < 7 and glyph[row][col] == "#":
                        put(x, y, MATS[tint]["ramp"], MATS[tint]["field"][g[y, x]] if y < h and x < w else MATS[tint]["field"][1])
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
                elif kind == "lensv":
                    # A twin headlight, one lamp over the other.
                    mx, my = (a + b) / 2 - 0.5, (c + d) / 2 - 0.5
                    if x in (a, b - 1) or y in (c, d - 1):
                        grained(x, y, 47, 1, STEEL)
                    else:
                        put(x, y, STEEL, 30)
                    for ly in (my - 2.5, my + 2.5):
                        dist = math.hypot(x - mx, y - ly)
                        if dist < 1.9:
                            put(x, y, None, LENS[0])
                        elif dist < 2.4:
                            put(x, y, None, LENS[1])
                elif kind.startswith("board_num:"):
                    # A number board: black, its number white in the small digits, set in its middle.
                    text = kind[10:]
                    ox, oy = a + (b - a - 4 * len(text) + 1) // 2, c + (d - c - 5) // 2
                    place, col, row = (x - ox) // 4, (x - ox) % 4, y - oy
                    glyph = SMALL.get(text[place]) if 0 <= place < len(text) else None
                    put(x, y, None, PAINT_WHITE[g[y, x] // 2] if glyph and col < 3 and 0 <= row < 5 and glyph[row][col] == "#" else 0x16181B)
                elif kind.startswith("tilt:"):
                    # A blank white plate set at a slant, drawn on whole texels so its four corners come to points:
                    # its long sides fall 1 px in every 3 to the right, `long` such steps; its short sides run back
                    # 1 px in every 3 down, `short` steps. It fills its box: 3 long + short wide, long + 3 short high.
                    long, short = (int(n) for n in kind.split(":")[1:])
                    ring = [(short, 0), (short + 3 * long, long), (3 * long, long + 3 * short), (0, 3 * short)]
                    px, py = x + 0.5 - a, y + 0.5 - c
                    if all((q[0] - p[0]) * (py - p[1]) - (q[1] - p[1]) * (px - p[0]) > 0 for p, q in zip(ring, ring[1:] + ring[:1])):
                        put(x, y, None, PAINT_WHITE[g[y, x] // 2])
                elif kind == "class":
                    # A class light: a round white lens in a grey rim.
                    dist = math.hypot(x - (a + b) / 2 + 0.5, y - (c + d) / 2 + 0.5)
                    if dist < 2.7:
                        put(x, y, None, LENS[0] if dist < 1.9 else LENS[1])
                elif kind == "dashes":
                    # Reflective tape along a sill: red and white by turns, 4 px of each.
                    put(x, y, None, PAINT_WHITE[g[y, x] // 2]) if (x - a) // 4 % 2 == 0 else put(x, y, MATS["red"]["ramp"], MATS["red"]["field"][g[y, x]] + 14)
                elif kind == "sash":
                    # A square window: a light frame right to its corners, glass inside it.
                    if edge_tl or edge_br:
                        put(x, y, GEN, 160 if edge_tl and not edge_br else 118 if edge_br and not edge_tl else 140)
                    else:
                        i, j = x - a, y - c
                        glint = (i + j == 4 and 1 <= i <= 3) or (i + j == 7 and 3 <= i <= 4)
                        put(x, y, None, GLASS[2] if glint else GLASS[g[y, x] // 2])
                        # The glass itself is clear: only its glints show.
                        if not glint:
                            CLEAR.append((y0 + y, x0 + x))
                elif kind == "disc":
                    # A blank white disc filling its box.
                    if math.hypot(x + 0.5 - (a + b) / 2, y + 0.5 - (c + d) / 2) <= min(b - a, d - c) / 2:
                        put(x, y, None, PAINT_WHITE[g[y, x] // 2])
                elif kind == "hole":
                    # An opening cut through a sheet: dark right to its edges.
                    put(x, y, STEEL, 24 + 3 * (g[y, x] % 2))
                elif kind == "mesh":
                    # A screen over an opening in a dark body: its frame, upright bars, and the wire between them.
                    if edge_tl or edge_br:
                        grained(x, y, 104 if edge_tl and not edge_br else 62 if edge_br and not edge_tl else 83, 1, GEN)
                    elif (x - a) % 8 == 0 and x - a > 1:
                        put(x, y, GEN, 100)
                    else:
                        put(x, y, GEN if (y - c) % 2 else STEEL, 76 if (y - c) % 2 else 40)
                elif kind == "window":
                    if b - a >= 6 and d - c >= 6 and x in (a, b - 1) and y in (c, d - 1):
                        continue
                    if edge_tl or edge_br:
                        grained(x, y, 108 if edge_tl and not edge_br else 62 if edge_br and not edge_tl else 83, 1, GEN)
                    else:
                        i, j = x - a, y - c
                        glint = b - a >= 6 and d - c >= 8 and ((i + j == 4 and 1 <= i <= 3) or (i + j == 7 and 3 <= i <= 4))
                        put(x, y, None, GLASS[2] if glint else GLASS[g[y, x] // 2])
                        # The glass itself is clear: only its glints show.
                        if not glint:
                            CLEAR.append((y0 + y, x0 + x))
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


# The sheet's texels that are painted but clear (window glass).
CLEAR = []


def make_sheet():
    del CLEAR[:]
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
    alpha = np.where(used, 255, 0).astype(np.uint8)
    for y, x in CLEAR:
        alpha[y, x] = 0
    rgba = np.dstack([sheet, alpha])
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
    spec = dict(units="px, 16 per block; x across (0 = track centre), y up (0 = rail head top, 5 px above the track block's floor), z along (front = -z)",
                mm_per_px=round(MM_PER_PX, 3), bounds=dict(min=[float(c) for c in lo], max=[float(c) for c in hi]),
                size_blocks=[round(float(c) / 16, 3) for c in hi - lo], texture=list(size),
                wheel=dict(tread_x=list(RAIL_HEAD), flange_x=[14, 15], radius=WHEEL_R, flange_radius=WHEEL_R + 1, back_to_back=28),
                truck=dict(centres_z=[-BOLSTER_Z, BOLSTER_Z], axles_from_centre_towards_the_end=list(AXLES)),
                pivots={k: list(v) for k, v in PIVOTS.items()},
                coupler=dict(pulling_faces_z=[-END[-1] - COUPLER_REACH, END[1] + COUPLER_REACH], centre_height=COUPLER_Y, pivots_z=[-END[-1], END[1]]),
                doors=DOORS, levers=LEVERS, seat=[CHAIR[0], SEAT, CHAIR[1]], cab_floor=CAB_FLOOR, exhausts=EXHAUSTS,
                deck_height=DECK, lights=LIGHTS, road_number=ROAD_NUMBER,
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
            flat(*sorted((side * a, side * b)), y0, y1, -292, 292, c)
    for z in range(-288, 289, 12):
        flat(-24, 24, -5, -3.1, z - 2, z + 2, 0x4A3520)
    flat(-48, 72, -6, -5, -292, 292, 0x5E7F45)
    # A player: 0.6 x 1.8 blocks.
    flat(46, 55.6, -5, 23.8, -60, -50.4, 0x3C8DBC)
    return faces


def render(name, sheet, yaw, pitch, scale=4, context=True):
    tex = np.asarray(sheet.convert("RGBA"))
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
            texel = tex[np.clip(v.astype(int), 0, tex.shape[0] - 1), np.clip(u.astype(int), 0, tex.shape[1] - 1)]
            col, mask = texel[..., :3], mask & (texel[..., 3] > 0)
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
