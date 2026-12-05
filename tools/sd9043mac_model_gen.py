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
# Modelled from, for shape, layout and paint, a reference model of Canadian Pacific 9100 (CP_SD9043MAC.obj), measured
# by script: no mesh or texture of it is in this model. Cross-checked, by measuring only, against
#   "Union Pacific SD9043MAC #3451" by LB&SCR E2, Sketchfab, licensed CC-BY-4.0.
# Three things are set to the published figures instead: 54 ft 2 in between truck centres, 13 ft 7 in truck wheelbase
# and 45 in wheels.
#
# Scale: the track's rail heads are 4 px wide with centres 34 px apart (TrackMesher), so 30 px between their inner
# faces is standard gauge, 1435 mm: 1 px = 47.83 mm, 1 block = 0.765 m. Everything is the real locomotive at that scale,
# snapped to whole px where it reads better.
#
# Model frame, px (16 px = 1 block): x across the track (0 = track centre, +x = the engineer's right), y up (0 = the
# top of the rail head, which is 5 px above the track block's floor), z along the track (0 = midway between the
# trucks; the cab end, the front, points to -z, which is north in Blockbench).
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
YELLOW = [(40, 0x2E2206), (70, 0x5A420C), (120, 0x9E7A16), (150, 0xC2961C), (172, 0xE0B020), (200, 0xF2CC54)]
BLACK = [(20, 0x141414), (26, 0x1A1A1A), (40, 0x282828), (60, 0x3C3C3C)]
LINING = [(70, 0x4E5246), (110, 0x767B69), (150, 0x9A9F8A), (175, 0xB3B8A2), (205, 0xD0D4C0)]
FLOOR = [(20, 0x161616), (40, 0x2A2B2C), (60, 0x3D3E40), (80, 0x515356), (110, 0x6E7074)]
CLOTH = [(15, 0x101012), (30, 0x1C1C1F), (45, 0x2A2A2E), (65, 0x3E3E44), (90, 0x58585F)]
BRASS = [(50, 0x3A2A10), (80, 0x6B5020), (110, 0x94742E), (140, 0xB8943E), (170, 0xD6B45A), (200, 0xEAD08A)]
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
    # A fan's blades, lighter than the grille over them and the well under them.
    "blade": dict(ramp=GEN, field=[104, 108, 112, 116], edges=(134, 90, 72), round=[86, 94, 102, 110, 118, 126, 134]),
    # On the control stand: the horn lever's bright metal ball, and the bell knob's brass.
    "bright": dict(ramp=GEN, field=[132, 138, 144, 150], edges=(160, 112, 92), round=[104, 114, 124, 134, 144, 152, 160]),
    "brass": dict(ramp=BRASS, field=[124, 130, 136, 142], edges=(164, 104, 84), round=[98, 108, 118, 128, 138, 148, 158]),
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


# A flat ring about an upright through `centre` (x, z): `sides` facets, its radii to the flats (which look along x and
# along z), from y0 up to y1. Its two walls are an unrolled strip of the sheet each; its top and its underside show one
# strip between them.
def ring(name, group, mat, centre, y0, y1, inner, outer, sides=12, top_mat=None):
    cx, cz = centre
    reach = 1 / math.cos(math.pi / sides)
    corner = lambda r, i, y: V(cx + r * reach * math.sin(math.pi / sides + 2 * math.pi * i / sides), y, cz + r * reach * math.cos(math.pi / sides + 2 * math.pi * i / sides))
    out = lambda i: (corner(1, i, 0) + corner(1, i + 1, 0)) / 2 - V(cx, 0, cz)
    facet = lambda r: 2 * r * math.tan(math.pi / sides)
    faces = []

    def strip(region, wide, tall, corners, n):
        for i in range(sides):
            verts, uvl = corners(i), [(i * wide, 0), ((i + 1) * wide, 0), ((i + 1) * wide, tall), (i * wide, tall)]
            way = n(i) / np.linalg.norm(n(i))
            if sum((np.cross(verts[k], verts[(k + 1) % 4]) for k in range(4)), V(0, 0, 0)) @ way < 0:
                verts, uvl = verts[::-1], uvl[::-1]
            faces.append(Face(verts, way, region, uvl, "ring"))

    for r, sign in ((outer, 1), (inner, -1)):
        wall = Region(sides * facet(r), y1 - y0, mat, "round", facet=facet(r), band=True)
        strip(wall, facet(r), y1 - y0, lambda i: [corner(r, i, y1), corner(r, i + 1, y1), corner(r, i + 1, y0), corner(r, i, y0)], lambda i: out(i) * sign)
    middle = facet((inner + outer) / 2)
    flat = Region(sides * middle, outer - inner, top_mat or mat, "plate", edges=False, whole=True)
    for y, sign in ((y1, 1), (y0, -1)):
        strip(flat, middle, outer - inner, lambda i: [corner(outer, i, y), corner(outer, i + 1, y), corner(inner, i + 1, y), corner(inner, i, y)], lambda i: V(0, sign, 0))
    element(name, group, "mesh", faces, None)


# A fan's rotor about an upright through `centre` (x, z), a group of its own that turns about it: a hub, and so many
# blades evenly round it, each a thin plate from the hub out to `reach`, wider at its tip than at its root and pitched
# (one edge higher than the other), so that it's the same every so-manieth of a turn. As it stands in the model the
# blades are half a place round from the axes, between a grille's four spokes.
def rotor(group, centre, y0, y1, reach, blades=8, hub=2.4, chords=(2.4, 4.4), thick=0.35):
    cx, cz = centre
    PIVOTS[group] = (cx, y0, cz)
    FANS.append(dict(group=group, pivot=[round(cx, 3), round(cz, 3)]))
    cylinder("hub", group, "gen", "y", (cx, y0, cz), y1 - y0, hub, blades)
    middle, rise = (y0 + y1) / 2, ((y1 - y0) - thick) / 2 - 0.05
    for k in range(blades):
        a = 2 * math.pi * (k + 0.5) / blades
        along, square = V(math.sin(a), 0, math.cos(a)), V(math.cos(a), 0, -math.sin(a))
        at = lambda r, w, chord, y: V(cx, middle + y + rise * w * chord / chords[1], cz) + along * r + square * (w * chord / 2)
        top = [at(hub - 0.4, -1, chords[0], thick / 2), at(hub - 0.4, 1, chords[0], thick / 2), at(reach, 1, chords[1], thick / 2), at(reach, -1, chords[1], thick / 2)]
        under = [p - V(0, thick, 0) for p in top]
        solid(f"blade_{k}", group, "blade", [top, under] + [[top[i], top[(i + 1) % 4], under[(i + 1) % 4], under[i]] for i in range(4)])


# ---------------------------------------------------------------------------------------------------------------------
# The locomotive: an EMD SD9043MAC, Canadian Pacific 9100. Its shapes are the reference model's sent for it, measured
# off that model: its outlines cut by planes, its flat faces read as planes, its rails' and grab irons' centre lines
# traced, and maps of how far each surface here stands from the same surface there. Three things are set to the
# published figures instead: 54 ft 2 in between truck centres, 13 ft 7 in truck wheelbase and 45 in wheels.
#
# The cab end is the front, at -z. From the front: the plow, a curved sheet on the pilot; the pointed platform over
# the coupler with a ditch light each side on it; the nose, tapered in plan to a shallow V, its top edges cut off in
# two slopes, a door in its right face (and a way through from it, up two steps, into the cab) and four rungs up its
# left; the wide cab, a room, its windshield in two panes set in a V and leaning back, the roof sloped down to each
# side, a door at the right of its back wall; the tall equipment hood behind it with its air intake
# grilles, a raised walk along each side of it (low on the right over a long box, high on the left on a deck reached by
# steps, a tall box between it and the cab); the lower engine hood with its row of doors; the radiators, standing out
# over the walkways under a sloped top, three fans in it; the dynamic brake at the back with its fan, the corners of
# the end cut off under an overhanging top. Each fan is a ring with an open grille across it and its rotor under that. The front deck, which the nose and the cab stand on, is lower than the
# walkway behind the cab. Under it the long fuel tank between two three-axle HTCR-II radial trucks.
#
# Paint: Canadian Pacific's red all over, underframe and trucks black, red and white tape along the sill, white grabs
# at the steps; 9100 in white under the cab windows. The nose's two number boards are too small for digits at this
# scale and carry plain strokes. The railroad's name, its initials and its emblem are not painted: blank white stands
# where they go, at the places and sizes they have on the reference (BLANKS below). The tops of the nose, cab and
# hoods are dark grey; a red strip of hatches runs along each side of the engine hood's top.
RAIL_HEAD = (15, 19)            # a rail head, across from the track centre: the wheel tread sits on exactly this
WHEEL_R = 12                    # 45 in wheels
BOLSTER_Z = 172.5               # 54 ft 2 in between truck centres
AXLES = (-43.25, 1.0, 43.25)    # a truck's axles from its centre, towards the locomotive's end: 13 ft 7 in over them, the inner gap the longer
AXLE_Z = 43.25
HALF = 32.06                    # half the width over the sills
CAB_W = 32.05
DECK = 38.6                     # the walkway behind the cab
FRONT_DECK = 37.0               # the front deck, which the nose and the cab stand on
SILL = 35.4                     # the sill's lower edge under the walkway
FRONT_SILL = 33.8               # and under the front deck
CAB_BACK = -148.8               # the cab's back wall, where the deck steps up
END = {-1: 242.4, 1: 242.9}     # the end plates' faces, where the couplers' shanks come out
TRUCK_ROOM = 28.5               # nothing of the underframe hangs lower than this over a truck
TANK = (-92, 92)
COUPLER_Y = 18.3                # the coupler's centre line, 34 1/2 in above the rail
COUPLER_REACH = 13              # from an end plate's face to the coupler's pulling face
ROAD_NUMBER = "9100"
# Where the blank white stands: on each side a disc for the emblem and a box for each line of the name, on the nose a
# box for the initials (it runs across the ridge and on over the door), and a small disc low on the nose's door.
BLANKS = {"emblem_right": dict(shape="disc", wall="+x", z=[46.5, 84.5], y=[41.5, 79.5]),
          "name_upper_right": dict(shape="box", wall="+x", z=[-54.5, 42.5], y=[61.5, 72.5]),
          "name_lower_right": dict(shape="box", wall="+x", z=[-26.5, 40.0], y=[45.0, 55.5]),
          "emblem_left": dict(shape="disc", wall="-x", z=[-12.5, 25.5], y=[41.5, 79.5]),
          "name_upper_left": dict(shape="box", wall="-x", z=[28.5, 124.5], y=[61.5, 72.5]),
          "name_lower_left": dict(shape="box", wall="-x", z=[30.5, 97.5], y=[45.0, 55.5]),
          "initials_nose": dict(shape="box", wall="nose front", x=[-11.0, 12.0], y=[53.5, 63.8]),
          "sign_nose_door": dict(shape="disc", wall="nose front", x=[7.0, 13.5], y=[45.0, 51.5])}


CAB_FLOOR = 54.8                # the cab's floor, at the foot of its back door: a short step up from the raised walk behind it
SEAT = 68.3                     # the top of the engineer's seat, where they sit: their eyes are level with the windows' middle
CHAIR = (20, -187.5)            # its post, across and along
STAND = (-9, 2, -205.9, -184.9) # the control stand's foot on the cab floor: across, and along from the front wall back
PASSAGE = (5.4, 17.4)           # the way through the nose from its door to the cab, across: right of the middle, where the nose's door is
STAIRWELL = -196.0              # and how far back into the cab's floor its stairs come up


PIVOTS = {}
LIGHTS = []
# Doors, each a group that turns about an upright hinge: its name, and for the entity code the hinge and how far it
# swings (degrees seen from above, front at the top, anticlockwise positive). The control stand's handles likewise
# (one that's pushed has a slide instead, how far its model moves from its first place to its last); where the engine's
# exhaust comes out; and the roof fans' rotors, each a group that turns about an upright through its hub.
DOORS = {}
LEVERS = {}
EXHAUSTS = []
FANS = []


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


# Leaves out faces of the part just made that stand against another part and are never seen: they would only take
# room on the sheet. (A box that loses a face is written as a mesh.)
def hide(*tags):
    part = ELEMENTS[-1]
    part["faces"] = [face for face in part["faces"] if face.tag not in tags]
    part["kind"] = "mesh"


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


# A hull as cut() takes it: each face one painting (a Skin) with the decals given for its tag, painted as solid()
# would paint it, so every piece that's left of the hull shows its own part of the same paint. A face named in `bare`
# has no painting of its own (it's never seen whole): what's left of it in a piece is painted the material given.
# Each face is also known by its name among the hull's planes.
def skinned(polys, hints, tags, mat, decals=(), mats=None, bare=None, plain=()):
    faces = []
    for poly, n, name in zip(polys, hints, tags):
        tag = tags[name]
        if name in (bare or {}):
            faces.append(dict(key=tag, name=name, poly=poly, n=n, mat=bare[name], skin=None))
            continue
        skin = Skin(poly, n, (mats or {}).get(tag, mat), decals=[(kind, p0, p1) for face_tag, kind, p0, p1 in decals if face_tag == tag])
        skin.region.spec["whole"] = tag in plain
        faces.append(dict(key=tag, name=name, poly=poly, n=n, skin=skin))
    return faces


# Where a decal given by two corners is painted on a skin, which is on whole texels: its two corners in the model.
def painted(skin, p0, p1):
    u, v, u0, v0 = skin.frame
    p0, p1 = V(*p0), V(*p1)
    a, b = (p0 @ u - u0, p0 @ v - v0), (p1 @ u - u0, p1 @ v - v0)
    on = skin.n * float(skin.n @ p0)
    return (on + u * (round(min(a[0], b[0])) + u0) + v * (round(min(a[1], b[1])) + v0),
            on + u * (round(max(a[0], b[0])) + u0) + v * (round(max(a[1], b[1])) + v0))


# Coats of paint on an upright face of a hull, right across it: each a paint and the two heights it lies between.
def across(polys, tags, key, *coats):
    poly = [q for q, t in zip(polys, hull_order(polys, tags)) if t == key][0]
    n = np.cross(poly[1] - poly[0], poly[2] - poly[0])
    u = np.cross(V(0, 1, 0), n); u /= np.linalg.norm(u)
    lo, hi = min(poly, key=lambda p: p @ u), max(poly, key=lambda p: p @ u)
    return [(tags[key], "coat:" + paint, (lo[0], y1, lo[2]), (hi[0], y0, hi[2])) for paint, y0, y1 in coats]


# The names of a hull's faces in the order of its list of them.
def hull_order(polys, tags):
    return list(tags)


# A rail: a square bar `thick` across bent along the points given (x, y, z), one four-sided piece a leg, mitred where
# two legs meet so no two faces lie in one plane. One material for all of it, or one for each leg. An end is closed
# unless it is said to stand against something.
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
        solid("%s_%d" % (name, i) if len(d) > 1 else name, group, mat if isinstance(mat, str) else mat[i], polys, hints=hints)
        ring = nxt


# A thin sheet: the outline given (its corners in order, all in one plane) and the same again `back` behind it.
# Its front is tagged side0 unless it faces straight along an axis.
def sheet(name, group, mat, outline, back, decals=None):
    front = [V(*q) for q in outline]
    rear = [q + V(*back) for q in front]
    n = len(front)
    solid(name, group, mat, [front, rear] + [[front[k], front[(k + 1) % n], rear[(k + 1) % n], rear[k]] for k in range(n)], decals=decals)


def build():
    frame, hood, cab, nose, rails = "body/frame", "body/hood", "body/cab", "body/nose", "body/handrails"
    lr = lambda side: "l" if side < 0 else "r"
    span = lambda side, a, b: (min(side * a, side * b), max(side * a, side * b))
    doors = lambda wall, z0, z1, n, y0, y1: [(wall, "panel", (0, y0, z0 + (z1 - z0) * i / n), (0, y1, z0 + (z1 - z0) * (i + 1) / n)) for i in range(n)]
    tape = lambda top, z0, z1: [(wall, "dashes", (0, top - 2, z0), (0, top, z1)) for wall in ("east", "west")]

    # ---- the underframe. The walkway slab, its edge the sill with red and white tape along its top: lower and
    # deeper under the nose and the cab, stepping up at the cab's back, its underside sloping up behind that. On the
    # walkway each side of the hoods a raised tread plate, ramping down at its back end. Under it two sills, cut
    # shallower over the trucks to stand clear of them, and a box under the left walkway.
    f_end, r_end = END[-1] - 16.4, END[1] - 16.4           # where the sill ends at each step well
    for name, z0, z1 in (("deck_mid", -97.7, -40.4), ("deck", -40.4, 174.1), ("deck_rear", 174.1, r_end)):
        box(name, frame, "steel", -HALF, HALF, SILL, DECK, z0, z1, decals=tape(DECK, z0, z1))
        whole("east", "west")
        if name == "deck":
            hide("up")                  # under the hoods and the tread plates
    prism("deck_step", frame, "steel", [(CAB_BACK, FRONT_SILL), (-136, FRONT_SILL), (-97.7, SILL), (-97.7, DECK), (CAB_BACK, DECK)], -HALF, HALF, axis="x",
          decals=tape(DECK, CAB_BACK, -97.7))
    whole("east", "west")
    box("deck_front", frame, "steel", -HALF, HALF, FRONT_SILL, FRONT_DECK, -f_end, CAB_BACK, decals=tape(FRONT_DECK, -f_end, CAB_BACK))
    whole("east", "west")
    for side, start in ((-1, -40.4), (1, -87.24)):
        s = lr(side)
        box(f"tread_front_{s}", frame, "steel", *span(side, 21.6, 31.8), DECK, 39.9, start, -14.9)            # beside the equipment hood's doors
        box(f"tread_{s}", frame, "steel", *span(side, 19.3, HALF), DECK, 39.9, -14.9, 174.1)
        prism(f"tread_ramp_{s}", frame, "steel", [(174.1, DECK), (209.6, DECK), (174.1, 39.9)], *span(side, 19.3, HALF), axis="x")
        # A sill: its web, and past the trucks at each end a flange along its foot.
        box(f"sill_beam_{s}", frame, "steel", *span(side, 16.2, 16.9), TRUCK_ROOM, SILL, -(END[-1] - 16), END[1] - 16)
        hide("up", "west" if side > 0 else "east")
        for end in (-1, 1):
            z0, z1 = sorted((end * (END[end] - 16), end * (END[end] - 0.55)))
            box(f"sill_beam_end_{s}{end}", frame, "steel", *span(side, 16.2, 16.9), 27.3, SILL, z0, z1)
            box(f"sill_flange_{s}{end}", frame, "steel", *span(side, 11.0, 19.1), 26.3, 27.3, z0, z1)
    box("underframe_box_l", frame, "black", -31.0, -24.6, 27.3, 33.7, -65.3, -38.4)

    # Each end: the deck runs on between two step wells as a platform and past the end plate to a point over the
    # coupler. The end plate: its lower corners cut back, narrower above the wells, a slot up its middle under the
    # coupler. A step well: three treads climbed from the side, each higher and further in, each with a kick plate
    # along its inner edge, open between; its back a plate leaning away at the top, set further out behind the
    # inner treads; the sill's web closes it under the platform. The treads are the reference's but for their
    # heights: the lowest is 1 px lower and the highest a little higher (2 px at the back, where the deck is), so that
    # from the ground, 5 px under the rail top, to the deck no rise is more than a player steps up.
    for end, e in ((-1, "front"), (1, "rear")):
        E = END[end]
        top, low = (FRONT_DECK, FRONT_SILL) if end < 0 else (DECK, SILL)
        z = lambda a, b: (min(end * a, end * b), max(end * a, end * b))
        zz = lambda pts: [(a, end * b) for a, b in pts]
        out = "north" if end < 0 else "south"
        plate = E - 0.55                                    # the end plate's inner face
        # The deck's edge round a well, in plan: the sill's corner cut off, a short run across, then a diagonal in to the platform.
        prism(f"deck_end_{e}", frame, "steel", zz([(-HALF, E - 16.4), (-30.5, E - 14.8), (30.5, E - 14.8), (HALF, E - 16.4)]), low, top, axis="y")
        prism(f"deck_neck_{e}", frame, "steel", zz([(-27.3, E - 14.8), (-21.5, E - 11.6), (21.5, E - 11.6), (27.3, E - 14.8)]), SILL, top, axis="y")
        box(f"platform_{e}", frame, "steel", -21.5, 21.5, SILL, top, *z(E - 11.6, plate))
        point = [(21.35, E), (21.35, E + 4.3), (20.85, E + 5.0), (0, E + 11.05)]
        prism(f"anticlimber_{e}", frame, "steel", zz([(-a, b) for a, b in point[:-1]] + point[::-1]), top - 3.2, top, axis="y")
        for side in (-1, 1):
            s = lr(side)
            x = lambda a, b: span(side, a, b)
            prism(f"end_plate_{e}_{s}", frame, "steel", [(side * a, b) for a, b in ((4.3, 3.2), (25.7, 3.2), (29, 6.4), (29, 30), (28.3, 30.65), (4.3, 30.65))], *z(plate, E))
            # The well's back: the plate behind the outer treads, a diagonal, and the plate further out behind the inner ones.
            prism(f"well_back_{e}_{s}", frame, "steel", [(end * a, b) for a, b in ((E - 13.2, 7.8), (E - 14.8, 7.8), (E - 15.4, SILL), (E - 14.8, SILL), (E - 13.2, 15.8))], *x(26.5, 30.5), axis="x")
            prism(f"well_diagonal_{e}_{s}", frame, "steel", [(side * a, end * b) for a, b in ((26.5, E - 14.0), (26.5, E - 14.8), (23.0, E - 12.4), (23.0, E - 11.6))], 19, SILL, axis="y")
            box(f"well_inner_back_{e}_{s}", frame, "steel", *x(16.9, 23.0), 19, SILL, *z(E - 12.4, E - 11.6))
            for i, (y1, inner, outer, kick, back) in enumerate(((8.4, 24.1, 30.5, 3.2, 13.2), (16.3, 20.2, 26.6, 1.6, 13.2), (top - 13.4, 17.5, 23.9, 1.6, 11.6))):
                box(f"step_{e}_{s}{i}", frame, "steel", *x(inner, outer), y1 - 0.6, y1, *z(E - back, plate), mats={"east" if side > 0 else "west": "white"})
                box(f"step_kick_{e}_{s}{i}", frame, "steel", *x(inner, inner + 0.5), y1, y1 + kick, *z(E - back, plate))
        box(f"end_plate_mid_{e}", frame, "steel", -4.3, 4.3, 21.4, 30.65, *z(plate, E))
        box(f"end_plate_top_{e}", frame, "steel", -24, 24, 30.65, top, *z(plate, E))
        if end > 0:                 # at the back, where no plow hides it, the slot's foot is closed
            box("end_plate_low_rear", frame, "steel", -4.3, 4.3, 3.2, 10.3, *z(plate, E))
        box(f"draft_gear_{e}", frame, "shade", -4.8, 4.8, 12.1, 21.4, *z(E - 6.4, plate))
        box(f"striker_{e}", frame, "steel", -5.5, 5.5, 13.5, 23.5, *z(E, E + 2.5), decals=[(out, "dot", (-3, 16, 0), (3, 20.6, 0))])
        box(f"coupler_carrier_{e}", frame, "steel", -4, 4, 12.5, 13.5, *z(E, E + 4))
        PIVOTS[f"coupler_{e}"] = (0, COUPLER_Y, end * E)
        coupler(f"coupler_{e}", end * E, end, COUPLER_Y)

    # The plow, on the front end plate only (as the reference has it): a thin sheet standing ahead of the plate,
    # raked forward at its foot and swept back a little to each side, its lower corners cut off. It is open over
    # the coupler and has a hole each side where the hoses hang. Along its top each side of the coupler it curls
    # forward, taller towards the side, to a lip.
    E = END[-1]
    ahead = lambda y: float(np.interp(y, [1.5, 3.7, 5.6, 8.5, 10.1, 12.3, 17.8], [8.7, 7.0, 5.9, 4.5, 4.2, 3.9, 3.5]))
    on = lambda a, y, more=0.0: (a, y, -(E + ahead(y) + more) + 0.1 * abs(a))
    thick = (0, 0, 0.45)
    inner = lambda y: 4.6 + (y - 10.1) * 0.817              # the sloping inner edge over the coupler
    for side in (-1, 1):
        s = lr(side)
        rows = ((1.5, 21.0), (3.7, 23.5), (5.6, 29.0), (8.5, 30.9), (10.1, 31.1))            # a height, and how far out the sheet reaches there
        for i, ((y0, a0), (y1, a1)) in enumerate(zip(rows, rows[1:])):
            sheet(f"plow_{s}{i}", frame, "steel", [on(0, y0), on(side * a0, y0), on(side * a1, y1), on(0, y1)], thick)
        sheet(f"plow_{s}4", frame, "steel", [on(side * inner(10.1), 10.1), on(side * 31.1, 10.1), on(side * 31.1, 12.3), on(side * inner(12.3), 12.3)], thick)
        sheet(f"plow_{s}5", frame, "steel", [on(side * inner(12.3), 12.3), on(side * 12.4, 12.3), on(side * 12.4, 16.1), on(side * 9.5, 16.1)], thick)
        sheet(f"plow_{s}7", frame, "steel", [on(side * 9.5, 16.1), on(side * 12.4, 16.1), on(side * 12.4, 17.8), on(side * 9.5, 17.8)], thick)
        sheet(f"plow_{s}6", frame, "steel", [on(side * 21.5, 12.3), on(side * 31.1, 12.3), on(side * 31.1, 17.8), on(side * 21.5, 17.8)], thick)
        # The curl. Its height grows towards the side and so does how far it comes forward: at each share of its
        # height, how much further ahead it stands where it is shortest. The lip on its top is longer there.
        tall = lambda a: 3.4 + 0.194 * (a - 12)
        deep = lambda a: 1 + 0.6 * (a - 12) / 17
        curl = lambda a, t, more: (side * a, 17.8 + t * tall(a), -(E + 3.5 + more) + 0.1 * a)
        steps = ((0, 0), (0.4, 0.35), (0.7, 1.0), (0.9, 2.0), (1.0, 3.1))
        for i, ((t0, m0), (t1, m1)) in enumerate(zip(steps, steps[1:])):
            sheet(f"plow_curl_{s}{i}", frame, "steel", [curl(9.5, t0, m0 * deep(9.5)), curl(31.1, t0, m0 * deep(31.1)), curl(31.1, t1, m1 * deep(31.1)), curl(9.5, t1, m1 * deep(9.5))], thick)
        lip = lambda a: 4.8 + (a - 12) * 1.2 / 17
        sheet(f"plow_lip_{s}", frame, "steel", [curl(9.5, 1, 3.1 * deep(9.5)), curl(31.1, 1, 3.1 * deep(31.1)), curl(31.1, 1, lip(31.1)), curl(9.5, 1, lip(9.5))], (0, -0.45, 0))
        # A ditch light on the front deck's edge each side: a lamp on a plate.
        box(f"ditch_light_plate_{s}", frame, "steel", *span(side, 12.9, 18.4), FRONT_DECK, 43, -(E + 6.0), -(E + 5.0))
        box(f"ditch_light_{s}", frame, "steel", *span(side, 13.1, 18.2), 37.8, 42.8, -(E + 7.8), -(E + 6.0), decals=[("north", "lamp", (side * 13.1, 37.8, 0), (side * 18.2, 42.8, 0))])
        LIGHTS.append(dict(name=f"ditch_light_front_{s}", at=[side * 15.65, 40.3, round(-(E + 7.8), 2)], facing="-z", size=[5, 5]))
    # On the front deck left of the middle a small round fitting under a hood, on a plate; a marker lamp in a housing
    # on the rear platform's right.
    box("deck_fitting_plate", frame, "black", -12.3, -8.6, FRONT_DECK, 43.4, -(E + 7.4), -(E + 5.8))
    cylinder("deck_fitting", frame, "black", "z", (-10.35, 41.55, -(E + 9.7)), 2.3, 1.65, 8, caps=("plain", None), cap_mat="steel")
    box("deck_fitting_hood", frame, "black", -12.1, -8.7, 42.9, 43.5, -(E + 11.4), -(E + 7.4))
    box("marker_lamp_rear", frame, "red", 8.5, 12.1, DECK, 45.0, END[1] + 5.7, END[1] + 8.3, decals=[("south", "lamp", (8.5, 41.3, 0), (12.1, 44.9, 0))])
    LIGHTS.append(dict(name="marker_rear", at=[10.3, 43.1, round(END[1] + 8.3, 2)], facing="+z", size=[3, 3]))

    # Between the trucks: the fuel tank, round at its lower corners, its top sloping up to the middle; on the right
    # two air reservoirs under the sill.
    tank = [(29.4, 24.7), (31.1, 23.7), (31.5, 22.6), (31.5, 17.1), (31.2, 14.2), (30.2, 11.5), (28.7, 9.1), (26.8, 7.2), (24.4, 5.6), (21.7, 4.7), (18.8, 4.3)]
    prism("fuel_tank", frame, "steel", [(0, 29.2)] + tank + [(-a, b) for a, b in tank[::-1]], *TANK)
    for i, (z0, z1) in enumerate(((-86.5, -41.8), (5.5, 86.0))):
        cylinder(f"reservoir_{i}", frame, "steel", "z", (29.15, 30.75, z0), z1 - z0, 3.9, 8)
    # The bell hangs mouth down under the right walkway between the reservoirs, its valve box behind it. A plate
    # hangs from the sill each side over each truck.
    cylinder("bell", frame, "black", "y", (27.4, 30.6, -29.5), SILL - 30.6, 2.8, 8, caps=("plain", None), radius_end=1.2)
    box("bell_valve", frame, "black", 28.5, 31.7, 32.6, SILL, -25.7, -18.3)
    hide("up")
    for end, e in ((-1, "front"), (1, "rear")):
        for side in (-1, 1):
            a0, a1 = (30.9, 31.6) if side > 0 else (-HALF, -31.4)
            box(f"sill_plate_{e}_{lr(side)}", frame, "black", a0, a1, 29.2, FRONT_SILL if end < 0 else SILL, *sorted((end * 138.65, end * 147.85)))
            hide("up")


    # ---- the nose, on the front deck. In plan two faces run back from a ridge on the middle line to rounded
    # corners and two walls run on from there, spreading, to the cab. Each wall's top is cut off twice: a steep
    # narrow slope, then a shallow wide one up to the flat top, both falling a little towards the front. Built in
    # bands one over another so the headlight can stand in a recess across the ridge. Top and shallow slopes dark
    # grey against glare.
    # There's a way through it, right of the middle, from the door in its right front face to the cab: the door, a
    # group of its own, hung at its outer edge and swinging in against the passage's right wall; inside it a sill at
    # the door's foot for as far as the door swings, then two steps up, the second running on under the windshield
    # into a stairwell in the cab's floor, where a last step up is the floor. So each band is made as what's left of
    # it: all of it left of the passage and all of it right; of the lowest the sill between them; and of the top one
    # the passage's roof as far back as the windshield (behind that the stairs are open to the cab over them).
    n_front = lambda side: ((side * 0.325, 0, -0.946), 222.81)
    n_wall = lambda side: ((side * 0.976, 0, -0.217), 76.3)
    n_steep = lambda side: ((side * 0.886, 0.420, -0.196), 97.4)
    n_cut = lambda side: ((side * 0.498, 0.860, -0.111), 100.0)
    NOSE_TOP, NOSE_BACK = 78.83, -206.9
    fz = lambda a: -(222.81 - 0.325 * abs(a)) / 0.946                 # a front face's place along, this far across
    on = lambda a, b, out=0.0: V(a, b, fz(a)) + V(math.copysign(0.325, a), 0, -0.946) * out            # a point on a front face, or this far off it
    unit = lambda plane: (V(*plane[0]) / np.linalg.norm(plane[0]), plane[1] / np.linalg.norm(plane[0]))
    p0, p1 = PASSAGE
    between = lambda faces: cut(cut(faces, (-1, 0, 0), -p0, "lining"), (1, 0, 0), p1, "lining")         # what of a solid is in the passage's width
    # A band as cut() takes it, every face of it there so that each piece cut from it is a whole solid: its back is
    # the cab's front wall inside; where it stands on the band under it (and the faces named in `inside`, which stand
    # against the band's other pieces) it's painted plainly.
    def nose_band(foot, top, more=(), marks=lambda names: [], inside=()):
        planes = {"down": ((0, -1, 0), -foot), "up": ((0, 1, 0), top), "back": ((0, 0, 1), NOSE_BACK)}
        rounds = []
        for side in (-1, 1):
            planes["front", side], planes["wall", side], planes["steep", side], planes["cut", side] = n_front(side), n_wall(side), n_steep(side), n_cut(side)
            rounds += [(("front", side), ("wall", side), 1.0), (("steep", side), ("cut", side), 0.6), (("front", side), ("cut", side), 0.7), (("front", side), ("steep", side), 0.7)]
            if top == NOSE_TOP:
                rounds += [(("front", side), "up", 0.7)]
        planes.update(more)
        polys, hints, names = hull(planes, rounds, flats=2)
        grey = {names[key]: "grey" for key in (("cut", -1), ("cut", 1), "up") if key in names and names[key] != "up"}
        bare = {"down": "shade" if foot == FRONT_DECK else "red", "back": "lining", **{key: "red" for key in inside}}
        if top != NOSE_TOP:
            bare["up"] = "red"
        return skinned(polys, hints, names, "red", marks(names), mats={"up": "grey", **grey}, bare=bare)
    lamp = (66.1, 76.2, 3.1, 233.46)            # the headlight's recess: its foot and top, half its width, and its back
    sill = 38.8                                 # the door's foot, and the passage's floor inside it
    band = nose_band(FRONT_DECK, lamp[0], marks=lambda names: [(names["front", side], "white", on(0, 63.8), on(a, 53.5)) for side, a in ((-1, -11.0), (1, 12.0))])
    carved("nose_l", nose, cut(band, (1, 0, 0), p0, "lining"))
    carved("nose_r", nose, cut(band, (-1, 0, 0), -p1, "lining"))
    # (The sill in two, the piece under the door's slant on its own: a player on the platform doesn't stand on its corner.)
    low = cut(between(band), (0, 1, 0), sill, "floor", key="floor")
    carved("nose_sill_front", nose, cut(low, (0, 0, 1), fz(p1), "lining"))
    carved("nose_sill", nose, cut(low, (0, 0, -1), -fz(p1), "lining"))
    carved("nose_beside_lamp_l", nose, nose_band(lamp[0], lamp[1], more={"in": ((1, 0, 0), -lamp[2])}))
    band = nose_band(lamp[0], lamp[1], more={"in": ((-1, 0, 0), -lamp[2])})
    carved("nose_beside_lamp_m", nose, cut(band, (1, 0, 0), p0, "lining"))
    carved("nose_beside_lamp_r", nose, cut(band, (-1, 0, 0), -p1, "lining"))
    carved("nose_behind_lamp", nose, nose_band(lamp[0], lamp[1], more={"left": ((-1, 0, 0), lamp[2]), "right": ((1, 0, 0), lamp[2]), "face": ((0, 0, -1), lamp[3])},
                                               marks=lambda names: [("north", "lensv", (-2.2, lamp[0] + 0.4, 0), (2.2, lamp[1] - 0.4, 0))], inside=("left", "right")))
    band = nose_band(lamp[1], NOSE_TOP)
    carved("nose_top_l", nose, cut(band, (1, 0, 0), p0, "lining"))
    carved("nose_top_r", nose, cut(band, (-1, 0, 0), -p1, "lining"))
    LIGHTS.append(dict(name="headlight_front", at=[0, 71.1, -lamp[3]], facing="-z", size=[4, 10]))
    # On the right face the nose's door, a plate standing a little proud, its window high in it and clear in both its
    # faces; the blank white box (where the railroad's initials go, between the number boards) runs on across it, a
    # blank white disc low on it. It turns on its outer edge, where it meets the face, and comes to lie along the
    # passage's right wall. On each face a small number board, too small for its digits, and a grab iron under it.
    door = [on(3.5, sill, 0.9), on(p1, sill, 0.9), on(p1, 77.4, 0.9), on(3.5, 77.4, 0.9)]
    inner = [q - V(0.325, 0, -0.946) * 0.9 for q in door]
    marks = [("side0", kind, tuple(on(a0, b0, 0.9)), tuple(on(a1, b1, 0.9))) for kind, a0, b0, a1, b1 in (("sash", 6.6, 73.7, 13.8, 66.4), ("white", 3.5, 63.8, 12.0, 53.5), ("disc", 7.0, 51.5, 13.5, 45.0))]
    marks += [("side1", "sash", tuple(on(6.6, 73.7)), tuple(on(13.8, 66.4)))]
    solid("leaf", "door_nose", "red", [door, inner] + [[door[k], door[(k + 1) % 4], inner[(k + 1) % 4], inner[k]] for k in range(4)], decals=marks, mats={"side1": "lining"})
    whole("side0")
    hinge = on(p1 - 0.25, sill)
    PIVOTS["door_nose"] = (round(float(hinge[0]), 3), sill, round(float(hinge[2]), 3))
    NOSE_DOOR = dict(group="door_nose", hinge=[round(float(hinge[0]), 3), round(float(hinge[2]), 3)], swing=round(90 + math.degrees(math.atan2(0.325, 0.946)), 2))
    # The steps: the first where the door's swing ends, the second on into the cab's stairwell. The second starts
    # far enough behind the passage's roof for a player to stand up on it.
    box("nose_step_0", nose, "lining", p0, p1, sill, sill + 5.2, -215.0, -202.0, mats={"up": "floor"})
    box("nose_step_1", nose, "lining", p0, p1, sill, sill + 10.4, -202.0, STAIRWELL, mats={"up": "floor"})
    for side in (-1, 1):
        s = lr(side)
        board = [on(side * 18.0, 61.1, 0.8), on(side * 26.4, 61.1, 0.8), on(side * 26.4, 65.2, 0.8), on(side * 18.0, 65.2, 0.8)]
        sheet(f"number_board_{s}", nose, "black", board, V(-side * 0.325, 0, 0.946) * 0.8, decals=[("side0", "board", tuple(board[0]), tuple(board[2]))])
        tube(f"board_grab_{s}", rails, "white", [(side * 26.4, 57.3, fz(26.4)), (side * 26.7, 57.3, -228.4), (side * 19.5, 57.3, -230.9), (side * 18.8, 57.3, fz(18.8))], 0.7, caps=(False, False))
        # A grab iron on each steep slope by the cab, and a sand filler standing on each shallow one.
        tube(f"nose_side_grab_{s}", rails, "red", [(side * 27.5, 73.8, -207.9), (side * 29.0, 74.8, -208.4), (side * 27.2, 74.65, -217.3), (side * 25.3, 73.9, -217.0)], 0.7, caps=(False, False))
        cylinder(f"sand_filler_{s}", nose, "grey", "y", (side * 17.85, 73.7, -221.65), 6.1, 1.5, 8)
    # Four rungs up the left face, a grab iron on the top by them and one on the right slope.
    for i, y in enumerate((46.2, 54.6, 63.2, 71.6)):
        r0, r1 = on(-14.2, y), on(-5.3, y)
        drop = V(-0.325, 0, -0.946) * 1.8 + V(0, -1.0, 0)
        tube(f"nose_rung_{i}", rails, "white", [r0, r0 + drop, r1 + drop, r1], 0.7, caps=(False, False))
    tube("nose_top_grab", rails, "grey", [(-2.8, NOSE_TOP, -224.0), (-2.9, 80.55, -224.3), (-11.8, 80.55, -221.7), (-11.7, NOSE_TOP, -221.2)], 0.7, caps=(False, False))
    tube("nose_slope_grab", rails, "grey", [(23.6, 74.1, -222.9), (24.5, 75.4, -224.0), (17.0, 79.4, -227.0), (15.7, 78.3, -225.7)], 0.7, caps=(False, False))

    # ---- the cab, a room on its raised floor (along its foot outside, a row of low doors on the right and louvres
    # on the left). Its side and back walls are upright and a pixel through, with their windows cut in them and glass
    # in the windows: in each side wall a small pane, two sliding ones and another small one, a ledge under them
    # outside, the number under that; in the back wall a window on the left, and on the right the door, a group of its
    # own, which stands a little proud of the wall over its doorway and swings in on a hinge at the corner: outside it
    # is the raised walk along the hood, a short step down. The front is a V in plan, each half leaning back from the
    # nose up to the eave (the windshield, a pane in each half, its lower edge dropping towards the side): a slab each
    # side, a pixel through, its pane clear in both its faces. Under them, inside, the nose's back is the front wall,
    # the way through the nose a gap in it, and the nose's stairs come up through the floor behind the gap. Over the
    # eave the front is upright to the roof, which slopes up from each eave to a flat, dark grey top; inside the
    # ceiling is flat at the eaves. The walls and ceiling are lined a light grey green, the floor dark.
    EAVE, CAB_ROOF = 93.15, 99.52
    n_wind = lambda side: ((side * 0.366, 0.251, -0.896), 214.0)
    n_upright = lambda side: ((side * 0.379, 0, -0.926), 197.0)
    pane = lambda a, y: (a, y, (0.366 * abs(a) + 0.251 * y - 214.0) / 0.896)
    y0, c1 = CAB_FLOOR, CAB_BACK
    planes = {"down": ((0, -1, 0), -FRONT_DECK), "up": ((0, 1, 0), EAVE), "back": ((0, 0, 1), CAB_BACK)}
    for side in (-1, 1):
        planes["wall", side], planes["nose", side], planes["wind", side] = ((side, 0, 0), CAB_W), n_wall(side), n_wind(side)
    polys, hints, names = hull(planes)
    # The windows, each as it's painted (two corners): along the cab on the side walls, across it on the back wall.
    side_windows = [((0, 89.2, a), (0, 75.6, b)) for a, b in ((-197.4, -189.6), (-186.6, -176.1), (-176.1, -165.6), (-162.7, -154.9))]
    rear_window, door_window = ((-30.0, 89.1, 0), (-21.3, 75.7, 0)), ((21.4, 89.1, 0), (30.0, 75.7, 0))
    glass = []
    for side in (-1, 1):
        wall = names["wall", side]
        glass += [(names["wind", side], f"windshield:5:0.56:{lr(-side)}", pane(side * 1.6, 90.5), pane(side * 30.4, 75.3))]
        glass += [(wall, "sash") + h for h in side_windows]
        glass += [(wall, f"num:white:{ROAD_NUMBER}", (0, 61.5, -188.5), (0, 68.5, -165.5))]
    glass += doors("east", -198.5, -150.5, 4, 40.5, 52.5)
    glass += [("west", "louvres", (0, 51.5, z0), (0, 42.5, z1)) for z0, z1 in ((-196.5, -184.5), (-180.5, -169.5), (-163.5, -152.5))]
    glass += [("south", "sash") + rear_window]
    # Each of its faces is one painting; its foot and its top, which are never seen, and what of it stands in the
    # nose, are painted as they're cut.
    whole_cab = skinned(polys, hints, names, "red", glass, bare={"down": "shade", "up": "shade", ("nose", -1): "red", ("nose", 1): "red"}, plain=("east", "west"))
    skin = {face["name"]: face["skin"] for face in whole_cab}
    behind_nose = lambda faces: cut(faces, (0, 0, -1), -NOSE_BACK, "lining")            # what of a solid is behind the nose's back
    # Up to the floor it's solid, but for the stairwell: left of it, right of it, behind it between them, and under
    # the stairs the sill's height. One floor to look at.
    base = behind_nose(cut(whole_cab, (0, 1, 0), y0, "floor", key="floor"))
    carved("cab_base_l", cab, cut(base, (1, 0, 0), p0, "lining"))
    carved("cab_base_r", cab, cut(base, (-1, 0, 0), -p1, "lining"))
    carved("cab_base_m", cab, cut(between(base), (0, 0, -1), -STAIRWELL, "lining"))
    carved("cab_base_well", cab, cut(cut(between(base), (0, 0, 1), STAIRWELL, "lining"), (0, 1, 0), sill, "floor", key="floor"))
    for part in ELEMENTS[-4:] + [e for e in ELEMENTS if e["name"].startswith("nose_sill")]:
        for face in part["faces"]:
            if face.tag == "floor":
                face.region.spec["edges"] = False
    # The side walls, upright boxes from behind the windshield's top back; an opening is where its window is painted.
    # Before each, up to the windshield, which leans back: a piece of the wall with that edge.
    opening = lambda painting, h, way: tuple(sorted(q[way] for q in painted(painting, *h))) + tuple(sorted(q[1] for q in painted(painting, *h))) + ("square",)
    upright = -199.0
    room = cut(whole_cab, (0, -1, 0), -y0, "lining")
    side_skins = {}
    for side, facing in ((-1, "west"), (1, "east")):
        x = side * CAB_W
        side_skins[x] = skin["wall", side]
        inside = Skin([V(x - side, y0, upright), V(x - side, y0, c1 - 1), V(x - side, EAVE, c1 - 1), V(x - side, EAVE, upright)], (-side, 0, 0), "lining")
        shell_wall("x", x, -side, skin["wall", side], inside,
                   [dict(name=f"cab_wall_{facing}", group=cab, rect=(upright, c1 - 1, y0, EAVE), holes=[opening(skin["wall", side], h, 2) for h in side_windows])])
        carved(f"cab_wall_{facing}_front", cab, behind_nose(cut(cut(room, (-side, 0, 0), -(CAB_W - 1), "lining"), (0, 0, 1), upright, "lining")))
    # The back wall: the wall from the left corner to the doorway, and what's left of it over the doorway and at the
    # corner beside it.
    doorway = (20.4, CAB_W - 1, y0, 91.1)
    end_corners = lambda z: [V(-CAB_W, y0, z), V(CAB_W, y0, z), V(CAB_W, EAVE, z), V(-CAB_W, EAVE, z)]
    shell_wall("z", c1, -1, skin["back"], Skin(end_corners(c1 - 1), (0, 0, -1), "lining"),
               [dict(name="cab_wall_rear", group=cab, rect=(-CAB_W, doorway[0], y0, EAVE), holes=[opening(skin["back"], rear_window, 0)]),
                dict(name="cab_wall_rear_head", group=cab, rect=(doorway[0], CAB_W, doorway[3], EAVE)),
                dict(name="cab_wall_rear_jamb", group=cab, rect=(doorway[1], CAB_W, y0, doorway[3]))], ends=side_skins)
    # The door, standing proud of the wall: a leaf with its window, and over it the door's top, its outer corner cut
    # off. It turns about the wall's inner corner and comes to lie along the right wall inside.
    proud = 1.1
    leaf = (20.4, 31.5, y0, 91.1, 94.8, 23.6)       # its two edges, its foot, its outer edge's top, its top, and where the top's cut starts
    door_corners = lambda z: [V(leaf[0], y0, z), V(leaf[1], y0, z), V(leaf[1], leaf[4], z), V(leaf[0], leaf[4], z)]
    outside = Skin(door_corners(c1 + proud), (0, 0, 1), "red", decals=[("sash",) + door_window])
    inside = Skin(door_corners(c1), (0, 0, -1), "lining")
    shell_wall("z", c1 + proud, -1, outside, inside, [dict(name="leaf", group="door_rear", rect=leaf[:4], holes=[opening(outside, door_window, 0)])], thick=proud, rim="red")
    top = [(leaf[0], leaf[3]), (leaf[1], leaf[3]), (leaf[5], leaf[4]), (leaf[0], leaf[4])]
    faces = [outside.face([V(a, b, c1 + proud) for a, b in top], "outer"), inside.face([V(a, b, c1) for a, b in top], "inner")]
    for k in range(4):
        (a0, b0), (a1, b1) = top[k], top[(k + 1) % 4]
        faces.append(planar([V(a0, b0, c1), V(a1, b1, c1), V(a1, b1, c1 + proud), V(a0, b0, c1 + proud)], V(b1 - b0, a0 - a1, 0), "red", "edge%d" % k))
        faces[-1].region.spec["splits"] = {"u": [], "v": []}
    element("leaf_top", "door_rear", "mesh", faces, None)
    hinge = (CAB_W - 0.25, c1 - 1)
    PIVOTS["door_rear"] = (hinge[0], y0, hinge[1])
    DOORS.update(rear_cab_door=dict(group="door_rear", hinge=[round(hinge[0], 3), round(hinge[1], 3)], swing=-90), nose_door=NOSE_DOOR)
    # The windshield: what of the cab's shape is within a pixel of each leaning face, a slab each side of the middle
    # line, its pane painted clear inside as it is outside. Each is in two pieces of one painting: the outer one
    # stands in the nose's shoulders, the inner one starts just under the nose's top, so that nothing of it hangs down
    # into the way through the nose. The passage's roof ends in the right one.
    for side in (-1, 1):
        s = lr(side)
        n, d = unit(n_wind(side))
        slab = cut(cut(cut(cut(whole_cab, -n, -(d - 1), "lining", key="inner"), (side, 0, 0), CAB_W - 1, "lining"), (-side, 0, 0), 0, "lining"), (0, -1, 0), -66.0, "lining")
        for face in slab:
            if face["key"] == "inner":
                face["skin"] = Skin(face["poly"], face["n"], "lining", decals=[(f"windshield:5:0.56:{lr(side)}", tuple(V(*pane(side * 1.6, 90.5)) - n), tuple(V(*pane(side * 30.4, 75.3)) - n))])
        carved(f"windshield_{s}_inner", cab, cut(cut(slab, (side, 0, 0), 17.9, "lining"), (0, -1, 0), -(NOSE_TOP - 0.5), "lining"))
        carved(f"windshield_{s}_outer", cab, cut(slab, (-side, 0, 0), -17.9, "lining"))
    n, d = unit(n_wind(1))
    carved("nose_roof", nose, cut([dict(face, mat="lining") if face.get("name") == "down" else face for face in between(band)], -n, -(d - 0.5), "lining"))
    planes = {"down": ((0, -1, 0), -EAVE), "up": ((0, 1, 0), CAB_ROOF), "back": ((0, 0, 1), CAB_BACK)}
    for side in (-1, 1):
        planes["wall", side], planes["eave", side], planes["upright", side] = ((side, 0, 0), CAB_W), ((side * 0.442, 0.897, 0), 97.74), n_upright(side)
    polys, hints, names = hull(planes)
    solid("cab_roof", cab, "red", polys, hints=hints, mats={"up": "grey", "down": "lining"})
    whole("down")
    for side in (-1, 1):
        s = lr(side)
        box(f"cab_ledge_{s}", cab, "red", *span(side, CAB_W, CAB_W + 1.0), 72.8, 74.4, -198, -154.3)
        # A grab iron along the roof's front edge each side, standing off the cab's front and dropping to the eave at its outer end.
        tube(f"roof_grab_{s}", rails, "red", [(side * 4.2, 98.9, -210.8), (side * 4.9, 98.9, -212.5), (side * 19.2, 98.9, -206.85), (side * 27.6, 94.5, -203.1), (side * 27.2, 94.4, -201.3)], 0.7,
             caps=(False, False))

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
    # face looking across at the engineer, who sits beside its back end. It's in two parts of one width, the
    # controller two thirds of its length and the tall box the rest. Along the face, a pedestal the stand's whole
    # length. On it at the back end, by the engineer, a tall box (its gauges still to come), the horn's lever and the
    # bell's knob on its face. On it at the front end the wing, the controller: a lower box whose face is turned a little to the
    # engineer, standing further out over the pedestal the nearer the front wall, with the three handles on it, at the
    # engineer's left hand as they sit; and on the wing the gauge panel, set back a little from its face and leaning
    # back from there up to the tall box's height, solid behind. And behind them all, against the pedestal's back, a
    # box higher than the pedestal (and than a player steps up) that stands out a little past the tall box's end.
    # Black, as most of them are.
    sx0, sx1, sz0, sz1 = STAND
    deck, face, behind, split = y0 + 8.5, sx1, sx1 - 6, sz0 + 14     # the pedestal's top, the stand's face and its back, and where the tall box starts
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
    # The controller's face, as EMD made it: three units, each a plate with a slot across it that its handle swings
    # in. Top, the dynamic brake, well towards the engineer's end of the face (the left, as they look at it); under
    # it and to the right, towards the far end, the power throttle; under the throttle the reverser, smaller. The
    # face is the wing's, which isn't square to the stand: places on it are so far along it from its middle (towards
    # the engineer) and so far out from it.
    length = math.hypot(out, split - sz0)
    run, square = ((-out) / length, (split - sz0) / length), ((split - sz0) / length, out / length)
    place = lambda far, off: (face + out / 2 + run[0] * far + square[0] * off, (sz0 + split) / 2 + run[1] * far + square[1] * off)
    units = dict(brake=(deck + 10.5, 2.9, 7, 1.5), throttle=(deck + 6.5, -2.9, 7, 1.5), reverser=(deck + 2.5, -2.9, 6, 1.4))
    for name, (y, far, wide, half) in units.items():
        prism(f"stand_plate_{name}", cab, "gen", [place(far - wide / 2, 0), place(far + wide / 2, 0), place(far + wide / 2, 0.3), place(far - wide / 2, 0.3)], y - half, y + half, axis="y")
        prism(f"stand_slot_{name}", cab, "seat", [place(far - wide / 2 + 0.7, 0.3), place(far + wide / 2 - 0.7, 0.3), place(far + wide / 2 - 0.7, 0.45), place(far - wide / 2 + 0.7, 0.45)],
              y - 0.5, y + 0.5, axis="y")

    # The three handles, each a group of its own that turns about an upright through its shaft, which stands inside
    # the wing behind the middle of its slot. As it stands in the model each points straight out of the face, the
    # middle of its swing: a flat arm out through the slot, a collar, and the grip, a round black handle thin at the
    # arm and thick at its end. (It's made pointing across the cab and then turned to the face.)
    def handle(group, y, far, reach, grip, thick):
        shaft, z = place(far, -3)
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

    # The dynamic brake swings from the engineer's end of its slot (off) to the far end (full on); the throttle from
    # the far end (idle) back towards the engineer (the last notch); the reverser from the engineer's end (reverse)
    # through the middle (neutral) to the far end (forward), the way the locomotive goes. Each swings as far as its arm
    # has room along its slot: the shaft is 3 px behind the face.
    LEVERS.update(throttle=dict(group="lever_throttle", pivot=handle("lever_throttle", units["throttle"][0], units["throttle"][1], 1.3, 4.6, 0.95), swing=[38, -38]),
                  reverser=dict(group="lever_reverser", pivot=handle("lever_reverser", units["reverser"][0], units["reverser"][1], 1.0, 2.8, 0.75), swing=[-30, 30]),
                  brake=dict(group="lever_brake", pivot=handle("lever_brake", units["brake"][0], units["brake"][1], 1.3, 4.6, 0.95), swing=[-38, 38]))

    # On the tall box's face, by the engineer, in its middle: the horn's lever near its top, a thin arm straight out of the face with
    # a bright ball on its end, on an upright shaft just inside the face, pulled towards the engineer to sound it; and
    # the bell's knob near its bottom, brass, on a stem, pushed in to ring it. A small plate behind each.
    along = split + 3.5
    box("stand_plate_horn", cab, "gen", face, face + 0.3, deck + 13.2, deck + 15.8, along - 1.3, along + 1.3)
    PIVOTS["lever_horn"] = (face - 0.5, deck + 14.5, along)
    box("arm", "lever_horn", "gen", face - 0.5, face + 2.2, deck + 14.2, deck + 14.8, along - 0.3, along + 0.3)
    cylinder("ball_near", "lever_horn", "bright", "x", (face + 1.9, deck + 14.5, along), 0.7, 0.4, 8, radius_end=0.7)
    cylinder("ball_far", "lever_horn", "bright", "x", (face + 2.6, deck + 14.5, along), 0.7, 0.7, 8, radius_end=0.4)
    box("stand_plate_bell", cab, "gen", face, face + 0.3, deck + 1.8, deck + 4.2, along - 1.2, along + 1.2)
    PIVOTS["lever_bell"] = (face, deck + 3, along)
    cylinder("stem", "lever_bell", "gen", "x", (face - 0.4, deck + 3, along), 2.0, 0.3, 8)
    cylinder("knob", "lever_bell", "brass", "x", (face + 1.6, deck + 3, along), 0.9, 0.65, 8)
    LEVERS.update(horn=dict(group="lever_horn", pivot=[round(face - 0.5, 3), round(along, 3)], swing=[0, -35]),
                  bell=dict(group="lever_bell", pivot=[round(face, 3), round(along, 3)], swing=[0, 0], slide=[-1, 0, 0]))

    # Between them, one under another, the three light switches: the front headlight's, the rear headlight's and the
    # ditch lights'. Each a small paddle straight out of the face on an upright shaft in it, a bright tip on its end,
    # a group of its own as the handles are: turned to the far side it's off, straight out dim, towards the engineer
    # bright. A small plate behind each.
    for k, name in enumerate(("front_light", "rear_light", "ditch_lights")):
        y = deck + 11.2 - 2.5 * k
        box(f"stand_plate_{name}", cab, "gen", face, face + 0.3, y - 1.0, y + 1.0, along - 1.2, along + 1.2)
        PIVOTS[f"lever_{name}"] = (face, y, along)
        box("paddle", f"lever_{name}", "gen", face, face + 1.5, y - 0.6, y + 0.6, along - 0.25, along + 0.25)
        cylinder("tip", f"lever_{name}", "bright", "x", (face + 1.5, y, along), 0.5, 0.45, 8)
        LEVERS[name] = dict(group=f"lever_{name}", pivot=[round(face, 3), round(along, 3)], swing=[35, -35])


    # ---- the equipment hood behind the cab, the tallest part: an air intake grille high on each side, a screened
    # opening on the left, tall cabinet doors on the right. From the engine hood forward to the grilles' front its
    # lower part stands out a little: the doors. Its back length has its top edges cut off a little and the
    # exhaust's well let into its top; its front length has a foothold let into the top's left edge.
    HOOD_W = 19.1
    t0, t_mid, t1, TALL_TOP = CAB_BACK, -86.6, -14.9, 99.21
    marks = [("east", "panel", (0, 98, z0), (0, y0, z1)) for z0, z1, y0 in ((-146.5, -129.5, 56), (-128.5, -113.5, 76), (-112.5, -93.5, 76))]
    marks += [("east", "panel", (0, 75, -128.5), (0, 56, -88.5)), ("west", "mesh", (0, 98, -125.5), (0, 81, -111.5)), ("west", "panel", (0, 98, -100.5), (0, 76, -88.5))]
    step = (-12.7, -138.6, -128.5, 97.1)            # a foothold let into the top's left edge: its inner side, its two ends, its floor
    box("equipment_hood", hood, "red", step[0], HOOD_W, DECK, TALL_TOP, t0, t_mid, mats={"up": "grey"}, decals=[m for m in marks if m[0] == "east"])
    whole("east")
    hide("down", "north", "south")
    for i, (z0, z1, top) in enumerate(((t0, step[1], TALL_TOP), (step[1], step[2], step[3]), (step[2], t_mid, TALL_TOP))):
        box(f"equipment_hood_l{i}", hood, "red", -HOOD_W, step[0], DECK, top, z0, z1, mats={"up": "grey"}, decals=[m for m in marks if m[0] == "west"] if i == 2 else None)
        whole("west")
        hide("down", "east", *(("north",), ("north", "south"), ("south",))[i])
    well = (-29.5, -22.6, 9.0, 93.9)            # the exhaust's well in the top: its two ends, half its width, its floor
    EXHAUSTS.append([0, round(well[3] + 0.4, 2), round((well[0] + well[1]) / 2, 2)])
    def hood_back(name, z0, z1, x0=-HOOD_W, x1=HOOD_W, top=TALL_TOP, skip=()):
        planes = {"down": ((0, -1, 0), -DECK), "up": ((0, 1, 0), top), "front": ((0, 0, -1), -z0), "back": ((0, 0, 1), z1), ("wall", -1): ((-1, 0, 0), -x0), ("wall", 1): ((1, 0, 0), x1)}
        rounds = [(("wall", side), "up", 0.6) for side in (-1, 1) if abs((x0, x1)[side > 0]) == HOOD_W and top == TALL_TOP]
        polys, hints, names = hull(planes, rounds, flats=1, skip=("down",) + tuple(skip))
        solid(name, hood, "red", polys, hints=hints, mats={"up": "grey" if top == TALL_TOP else "black"})
    hood_back("equipment_hood_back", t_mid, well[0], skip=("front",))
    hood_back("equipment_hood_end", well[1], t1)
    hood_back("equipment_hood_well_l", well[0], well[1], x1=-well[2], skip=("front", "back"))
    hood_back("equipment_hood_well_r", well[0], well[1], x0=well[2], skip=("front", "back"))
    hood_back("equipment_hood_well", well[0], well[1], x0=-well[2], x1=well[2], top=well[3], skip=("front", "back", ("wall", -1), ("wall", 1)))
    for side, wall in ((-1, "west"), (1, "east")):
        s = lr(side)
        x = lambda a, b: span(side, a, b)
        panels = doors(wall, -40.5, -15.5, 3, 42.5, 80.5) + [(wall, "panel", (0, 80.5, -78.5), (0, 42.5, -65.5)), (wall, "panel", (0, 56.5, -50.5), (0, 42.5, -42.5))]
        if side > 0:
            panels += [(wall, "white", (0, 72.5, -54.5), (0, 61.5, t1)), (wall, "white", (0, 55.5, -26.5), (0, 45.0, t1))]
        box(f"hood_doors_{s}", hood, "red", *x(HOOD_W, 21.6), DECK, 81.7, -86.0, t1, decals=panels)
        whole(wall)
        hide("down", "west" if side > 0 else "east")
        box(f"intake_grille_{s}", hood, "red", *x(HOOD_W, 21.2), 82.7, 98.6, -78.6, -38.6, decals=[(wall, "louvres", (0, 97.6, -77.6), (0, 83.7, -39.6))])
        whole(wall)
    # On the left doors a barred screen standing off them; on the left of the radiators' hood four doors standing a little proud.
    box("door_screen_l", hood, "red", -23.7, -21.6, 65.1, 80.2, -81.4, -42.2, decals=[("west", "mesh", (0, 79.2, -80.4), (0, 66.1, -43.2))])
    whole("west")
    # Beside it on the right a long low box under a raised walk, two open steps at its back end between it and a
    # cheek plate on the sill. On the left a tall box against the cab (cut away low at its front, a smaller box in
    # the gap), a deck on from it at the cab floor's height, a low rounded cover under the deck's front, a box under
    # its back end, and steps down from that to the walkway behind a plate on the sill.
    box("walk_box_r", hood, "red", HOOD_W, HALF, DECK, 53.72, t0, -87.24, mats={"up": "steel"}, decals=doors("east", -146.5, -89.5, 3, 40.5, 52.5))
    hide("down", "west", "north")
    for i, (top, z1) in enumerate(((49.61, -81.3), (42.81, -79.1))):
        box(f"walk_step_r{i}", hood, "steel", 21.6, 31.8, top - 1, top, -87.24, z1)
    prism("walk_cheek_r", hood, "red", [(-87.24, DECK), (-78.8, DECK), (-78.8, 47.0), (-82.5, 53.72), (-87.24, 53.72)], 31.8, HALF, axis="x")
    box("tall_box_l", hood, "red", -HALF, -HOOD_W, DECK, 75.32, -141.85, -126.45, mats={"up": "grey"}, decals=[("west", "panel", (0, 73.5, -140.5), (0, 40.5, -128.5))])
    hide("down", "east")
    box("tall_box_front_l", hood, "red", -HALF, -HOOD_W, 53.1, 75.32, t0, -141.85, mats={"up": "grey"})
    hide("east", "north", "south")
    box("tall_box_foot_l", hood, "red", -30.2, -22.2, DECK, 50.4, t0, -142.4)
    box("high_walk_l", hood, "steel", -HALF, -20.9, 58.94, 60.0, -125.9, -86.0)
    box("walk_guard_l", hood, "red", -HALF, -31.7, 62.7, 69.0, -125.9, -60.1)
    cover = [(-HOOD_W, DECK), (-30.8, DECK), (-30.8, 40.6), (-30.3, 42.0), (-29.2, 43.3), (-27.9, 44.1), (-HOOD_W, 45.7)]
    prism("walk_cover_l", hood, "red", cover, -126.45, -98.8)
    box("walk_box_l", hood, "red", -HALF, -21.6, DECK, 60.0, -86.0, -55.2, mats={"up": "steel"}, decals=[("west", "panel", (0, 58, -83.5), (0, 40, -57.5))])
    for i, (top, z0, z1) in enumerate(((52.57, -55.2, -48.84), (45.67, -48.84, -42.47))):
        box(f"walk_step_l{i}", hood, "red", -31.5, -21.6, DECK, top, z0, z1, mats={"up": "steel"})
    prism("walk_cheek_l", hood, "red", [(-55.2, DECK), (-40.4, DECK), (-40.4, 56.2), (-55.2, 68.5)], -HALF, -31.5, axis="x")
    prism("walk_cheek_top_l", hood, "red", [(-60.1, 60.0), (-55.2, 60.0), (-55.2, 68.5), (-55.8, 69.0), (-60.1, 69.0)], -HALF, -31.5, axis="x")

    # The engine hood: lower, a row of tall doors along each side, and along each side of its dark grey top a red strip
    # of hatches from its front end most of the way back. Blank white where the railroad's name and emblem go:
    # on the right the emblem's disc towards the back and the name's two lines forward of it, running on over the
    # equipment hood's doors; on the left the disc at the front and the lines back from it, on over the radiators' doors.
    ENGINE_W, ENGINE_TOP = 19.3, 93.2
    e0, e1 = t1, 84.9
    marks = []
    for wall in ("east", "west"):
        marks += [(wall, "panel", (0, 87.5, e0 + 1), (0, 42.5, -4.5))] + doors(wall, -4.5, e1, 9, 42.5, 87.5)
    marks += [("east", "disc", (0, 79.5, 46.5), (0, 41.5, 84.5)), ("east", "white", (0, 72.5, e0), (0, 61.5, 42.5)), ("east", "white", (0, 55.5, e0), (0, 45.0, 40.0))]
    marks += [("west", "disc", (0, 79.5, -12.5), (0, 41.5, 25.5)), ("west", "white", (0, 72.5, 28.5), (0, 61.5, e1)), ("west", "white", (0, 55.5, 30.5), (0, 45.0, e1))]
    box("engine_hood", hood, "red", -ENGINE_W, ENGINE_W, DECK, ENGINE_TOP, e0, e1, mats={"up": "grey"}, decals=marks)
    whole("east", "west")
    hide("down", "north")
    for side in (-1, 1):
        a0, a1 = span(side, 6.3, 16.9)
        box(f"hatch_{lr(side)}", hood, "red", a0, a1, ENGINE_TOP, 93.73, -12.1, 66.8,
            decals=[("up", "panel", (a0, 0, -12.1), (a1, 0, 27.5)), ("up", "panel", (a0, 0, 27.5), (a1, 0, 66.8))])
        whole("up")
    box("horn_post", hood, "black", -1, 1, ENGINE_TOP, ENGINE_TOP + 6.6, 38.2, 39.8)
    for i, (a, z0, z1) in enumerate(((-2.6, 39, 32), (2.6, 39, 33), (0, 39, 45))):
        wide = ("hole", None) if z1 < z0 else (None, "hole")
        cylinder(f"horn_{i}", hood, "black", "z", (a, ENGINE_TOP + 7.2, min(z0, z1)), abs(z1 - z0), 1.6 if z1 < z0 else 0.7, 8, caps=wide, radius_end=0.7 if z1 < z0 else 1.6)

    # A roof fan about the upright through (0, zc): a ring from `foot` up to `top`, the well inside it going down to
    # `floor`; in the ring's top an open grille (a cap over the hub, four spokes out to the ring, and three thin rings,
    # each a little higher or lower than the next, so no two faces lie in one plane); and under the grille the rotor, a group of
    # its own named for the fan, that the entity turns when the engine runs.
    def fan(name, group, zc, floor, foot, top, inner, outer):
        ring(f"{name}_ring", hood, "black", (0, zc), foot, top, inner, outer, top_mat="steel")
        cylinder(f"{name}_well", hood, "seat", "y", (0, floor, zc), 0.15, inner, 12)
        grille = top - 0.6
        cylinder(f"{name}_cap", hood, "steel", "y", (0, grille - 0.1, zc), 0.9, 2.6, 8)
        for k, r in enumerate((inner * 0.4, inner * 0.6, inner * 0.8)):
            ring(f"{name}_grille_{k}", hood, "steel", (0, zc), grille + 0.1, top - 0.15, r - 0.3, r + 0.3)
        for k, (a, c) in enumerate(((1, 0), (0, 1), (-1, 0), (0, -1))):
            box(f"{name}_spoke_{k}", hood, "steel", *sorted((a * 2.2 - c * 0.4, a * inner + c * 0.4)), grille, top, *sorted((zc + c * 2.2 - a * 0.4, zc + c * inner + a * 0.4)))
        rotor(group, (0, zc), floor + min(0.7, (grille - floor) * 0.2), grille - 0.15, inner - 0.5)

    # The radiators: the hood's walls, a narrow neck, and over it the radiator cores standing out over the walkways:
    # on each side a slanted underside carrying the intake grilles, three to a side between ribs, an upright edge,
    # and a slope in to the flat top. Along each side of the top a raised strip, and between them three fans.
    r0, r1, WING, RADIATOR_TOP = e1, 191.7, 72.5, 97.98
    marks = doors("east", r0 + 3, r1 - 3, 10, 40.5, 71.5) + doors("west", r0 + 3, r1 - 3, 10, 40.5, 71.5)
    marks += [("west", "white", (0, WING, r0), (0, 61.5, 124.5)), ("west", "white", (0, 55.5, r0), (0, 45.0, 97.5))]      # the name's lines run on, the upper one just under the neck
    box("radiator_hood", hood, "red", -ENGINE_W, ENGINE_W, DECK, WING, r0, r1, decals=marks)
    whole("east", "west")
    hide("down", "north", "south")
    box("radiator_neck", hood, "red", -18.3, 18.3, WING, 74.3, r0, r1)
    hide("up", "down", "north", "south")
    box("radiator_doors_l", hood, "red", -20.32, -ENGINE_W, 41.1, 67.0, 145.6, 190.8, decals=doors("west", 145.6, 190.8, 4, 41.1, 67.0))
    whole("west")
    FAN_DECK = 96.94                # the top is let down this far between the strips, where the fans stand
    wing = [(-18.9, 74.3), (18.9, 74.3), (31.1, 90.0), (31.1, 94.8), (27.0, FAN_DECK), (-27.0, FAN_DECK), (-31.1, 94.8), (-31.1, 90.0)]
    slope = lambda side, y: side * (18.9 + (y - 74.3) * 12.2 / 15.7)
    grilles = [(tag, "louvres", (slope(side, 89.0), 89.0, z0), (slope(side, 75.3), 75.3, z1)) for tag, side in (("side7", -1), ("side1", 1)) for z0, z1 in ((85.6, 119.3), (121.4, 155.1), (157.3, 191.0))]
    prism("radiator_wings", hood, "red", wing, r0, r1, decals=grilles, mats={"up": "grey"})
    whole("side7", "side1")
    for side in (-1, 1):
        prism(f"radiator_shoulder_{lr(side)}", hood, "red", [(side * 16, FAN_DECK), (side * 27.0, FAN_DECK), (side * 25.0, RADIATOR_TOP), (side * 16, RADIATOR_TOP)], r0, r1, mats={"up": "grey"})
        box(f"radiator_strip_{lr(side)}", hood, "grey", *span(side, 16, 19.3), RADIATOR_TOP, 99.57, 89.0, 187.5)
    for i, (z0, z1) in enumerate(((r0, 88.9), (187.5, r1))):
        box(f"radiator_top_end_{i}", hood, "grey", -16, 16, FAN_DECK, RADIATOR_TOP, z0, z1)
    for i, zc in enumerate((105.85, 138.45, 170.9)):
        fan(f"radiator_fan_{i}", f"fan_radiator_{i}", zc, FAN_DECK, FAN_DECK, FAN_DECK + 3.86, 12.4, 14.0)

    # The dynamic brake hood at the back: screens low in its sides, a slot under them, louvres above; its end's corners
    # cut off below an overhanging top, a louvre on each cut face; on the end the twin headlight (right of the middle,
    # beside the ladder) and a ladder of rungs left of the middle, the end itself plain red as the reference's is.
    # On its top a plate carrying the brake's fan.
    d0, d1, d2, d3, REAR_TOP, OVERHANG = r1, 225.7, 234.4, 241.59, 98.51, 88.95
    foot = [(-ENGINE_W, d0), (ENGINE_W, d0), (ENGINE_W, d1), (12.03, d2), (-12.03, d2), (-ENGINE_W, d1)]
    marks = []
    for wall in ("east", "west"):
        marks += [(wall, "mesh", (0, 73, d0 + 2), (0, 55, d0 + 17)), (wall, "mesh", (0, 73, d0 + 18), (0, 55, d1 - 1)), (wall, "dot", (0, 53, d0 + 2), (0, 47, d1 - 2)),
                  (wall, "louvres", (0, 97, d0 + 4), (0, 82, d1 - 4))]
    slant = lambda a: d1 + (d2 - d1) * (ENGINE_W - abs(a)) / (ENGINE_W - 12.03)
    marks += [(tag, "louvres", (side * 17.5, 73, slant(17.5)), (side * 13.5, 58, slant(13.5))) for tag, side in (("side2", 1), ("side4", -1))]
    prism("brake_hood", hood, "red", foot, DECK, REAR_TOP, axis="y", decals=marks, mats={"up": "grey"})
    whole("east", "west")
    hide("down", "north")
    box("brake_hood_end", hood, "red", -12.03, 12.03, DECK, REAR_TOP, d2, d3, mats={"up": "grey"})
    box("headlight_rear", hood, "red", -1.3, 4.3, 78.3, 87.6, d3, d3 + 0.5, decals=[("south", "lensv", (-0.5, 78.8, 0), (3.5, 87.1, 0))])
    LIGHTS.append(dict(name="headlight_rear", at=[1.5, 83, d3 + 0.5], facing="+z", size=[4, 9]))
    for side in (-1, 1):
        prism(f"brake_hood_overhang_{lr(side)}", hood, "red", [(side * ENGINE_W, d1), (side * ENGINE_W, 237.8), (side * 12.03, d3), (side * 12.03, d2)], OVERHANG, REAR_TOP, axis="y", mats={"up": "grey"})
    # The plate has the fan's well through it, down to the hood's top: its outline runs in from its front edge's
    # middle, round the well and out again.
    well = [(13.4 / math.cos(math.pi / 12) * math.sin(a), 212.2 + 13.4 / math.cos(math.pi / 12) * math.cos(a)) for a in (math.pi / 12 + math.pi / 6 * i for i in range(12))]
    plate = [(0, 192.4), (18, 192.4), (18, 225.8), (10.8, 233.0), (-10.8, 233.0), (-18, 225.8), (-18, 192.4), (0, 192.4), (0, 212.2 - 13.4)] + well[6:] + well[:6] + [(0, 212.2 - 13.4)]
    polys, hints = [], []
    for (a0, b0), (a1, b1) in zip(plate, plate[1:] + plate[:1]):
        if (a0, a1) != (0, 0):
            polys.append([V(a0, REAR_TOP, b0), V(a1, REAR_TOP, b1), V(a1, 100.0, b1), V(a0, 100.0, b0)])
            hints.append(V(b1 - b0, 0, a0 - a1))
    solid("brake_fan_base", hood, "black", polys + [[V(a, y, b) for a, b in plate] for y in (REAR_TOP, 100.0)], hints=hints + [V(0, -1, 0), V(0, 1, 0)], cast=True)
    fan("brake_fan", "fan_dynamic_brake", 212.2, REAR_TOP, 100.0, 100.8, 13.4, 15.0)


    # ---- handrails, grab irons and rungs: bars 0.8 px across (grab irons a little thinner). Along each side a rail
    # just outside the sill on stanchions bolted to the sill's face (a thin rod, a thicker head the rail runs
    # through); it climbs at the front over the raised walks, the left one in two steps to run on to the cab's
    # back. At its back end each turns in over the walkway and comes down the step well's corner, white, leaning
    # out to the sill. Red, as the reference has them; whatever is climbed by is white.
    rx = 32.6
    lines = {1: [(-147.6, 74.95), (-88.6, 74.95), (-70.6, 58.8)],
             -1: [(-147.6, 91.8), (-128.2, 91.8), (-116.4, 80.85), (-58.9, 80.85), (-34.5, 58.8)]}
    posts = {1: [(-143.75, 51.2, 74.95), (-113.85, 53.72, 74.95), (-90.45, 53.72, 74.95)] + [(zc, 35.8, 58.8) for zc in (-62.85, -41.5)],
             -1: [(-145.85, 75.32, 91.8), (-106.75, 35.8, 80.85), (-81.5, 60.0, 80.85), (-60.55, 60.0, 80.85), (-31.95, 35.8, 58.8)]}
    both = [(zc, 35.8, 58.8) for zc in (-16.0, 9.45, 34.95, 60.45, 85.95, 112.55, 139.55, 164.75, 189.75, 223.55)]
    zr = END[1] - 14.1                  # the plane the rail comes down the rear well's corner in
    for side in (-1, 1):
        s = lr(side)
        run = [(side * rx, y, z) for z, y in lines[side]] + [(side * rx, 58.8, END[1] - 18.6)]
        drop = [(side * 28.6, 58.8, zr - 0.2), (side * 28.45, 43.3, zr), (side * 31.4, 38.3, zr), (side * 31.5, 22.3, zr), (side * 30.8, 21.3, zr)]
        tube(f"handrail_{s}", rails, ["red"] * (len(run) - 1) + ["white"] * len(drop), run + drop, 0.8, caps=(False, True))
        for i, (zc, foot, rail) in enumerate(posts[side] + both):
            box(f"stanchion_{s}{i}", rails, "red", *span(side, HALF, HALF + 0.65), foot, rail - 1.2, zc - 0.4, zc + 0.4)
            box(f"stanchion_head_{s}{i}", rails, "red", *span(side, HALF, HALF + 1.05), rail - 1.2, rail + 0.5, zc - 0.75, zc + 0.75)
        # Each end: a rail from a gap in the middle out along the pointed platform's edge on two posts, turning
        # back and down to the end plate's corner and on down, white, leaning out, as the grab beside the steps.
        for end, e in ((-1, "front"), (1, "rear")):
            E, top = END[end], (FRONT_DECK if end < 0 else DECK)
            path = [(5.8, top + 20.1, E + 8.2), (19.2, top + 20.1, E + 3.95), (20.1, top + 17.5, E + 1.6), (21.0, top + 14.0, E + 0.3), (30.5, top - 0.3, E + 0.3), (30.8, top - 2.1, E + 0.3),
                    (30.8, top - 14.6, E + 0.3), (28.4, top - 15.5, E + 0.3)]
            tube(f"end_handrail_{e}_{s}", rails, ["red", "red", "white", "white", "white", "white", "white"], [(side * a, b, end * c) for a, b, c in path], 0.7)
            for i, (a0, a1, c0, c1) in enumerate(((5.7, 7.8, E + 7.0, E + 8.3), (16.9, 18.9, E + 3.6, E + 4.9))):            # two flat posts
                box(f"end_post_{e}_{s}{i}", rails, "red", *span(side, a0, a1), top, top + 20.5, *sorted((end * c0, end * c1)))
        # Beside the nose a white grab comes up from each front step and leans in to the nose's face.
        grab = [(30.7, 15.8, -228.7), (31.3, 16.6, -228.7), (31.3, 34.5, -228.6), (30.4, 37.2, -228.6), (21.3, 50.2, -229.6), (20.7, 53.0, -229.7), (20.2, 54.4, fz(20.2))]
        tube(f"nose_handrail_{s}", rails, "white", [(side * a, b, c) for a, b, c in grab], 0.7, caps=(True, False))
        # A grab iron standing off each side of the hood's end.
        tube(f"rear_side_grab_{s}", rails, "white", [(side * 12.03, 66.2, 237.9), (side * 13.65, 66.1, 237.9), (side * 13.65, 47.7, 237.9), (side * 12.03, 47.6, 237.9)], 0.7, caps=(False, False))
    # A ladder of rungs up the hood's end left of the middle, a grab on the top over it; two grabs on the equipment
    # hood's left wall under the foothold in its top, a grab round the foothold and one beyond it on the top.
    for i, y in enumerate((47.1, 56.1, 65.2, 74.3, 83.3, 92.4)):
        tube(f"rear_rung_{i}", rails, "white", [(-10.3, y, d3), (-10.1, y - 1.2, d3 + 1.9), (-2.2, y - 1.2, d3 + 1.9), (-2.1, y, d3)], 0.7, caps=(False, False))
    tube("rear_top_grab", rails, "grey", [(-11.5, REAR_TOP, 238.1), (-11.4, 100.3, 239.2), (-3.4, 100.3, 239.2), (-3.3, REAR_TOP, 238.1)], 0.7, caps=(False, False))
    for i, y in enumerate((81.3, 90.5)):
        tube(f"hood_grab_l{i}", rails, "white", [(-HOOD_W, y, -138.4), (-21.05, y - 1.0, -138.2), (-21.05, y - 1.0, -129.2), (-HOOD_W, y, -129.0)], 0.7, caps=(False, False))
    tube("hood_step_grab", rails, "grey", [(-16.1, step[3], -130.0), (-15.0, 98.9, -130.1), (-15.0, 98.9, -137.0), (-16.1, step[3], -137.2)], 0.7, caps=(False, False))
    tube("hood_top_grab", rails, "grey", [(-8.2, TALL_TOP, -127.6), (-7.0, 101.0, -127.8), (-7.0, 101.0, -134.7), (-8.2, TALL_TOP, -134.8)], 0.7, caps=(False, False))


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
                elif kind.startswith("windshield:"):
                    # A windshield pane: a window whose lower edge is level from its inner end to a share of its
                    # width and falls from there to its outer end (the l or r end of its box) by so many px.
                    fall, share, outer = int(kind.split(":")[1]), float(kind.split(":")[2]), kind.split(":")[3]
                    def foot(col):
                        t = (col - a) / max(1, b - a - 1)
                        t = 1 - t if outer == "l" else t
                        return d - fall + (0 if t <= share else int(round(fall * (t - share) / (1 - share))))
                    if y >= foot(x):
                        continue
                    rim = x in (a, b - 1) or y == c or y >= min(foot(x), foot(max(a, x - 1)), foot(min(b - 1, x + 1))) - 1
                    if rim:
                        grained(x, y, 83, 1, GEN)
                    else:
                        i, j = x - a, y - c
                        glint = (i + j == 5 and 1 <= i <= 4) or (i + j == 9 and 3 <= i <= 6)
                        put(x, y, None, GLASS[2] if glint else GLASS[g[y, x] // 2])
                        # The glass itself is clear: only its glints show.
                        if not glint:
                            CLEAR.append((y0 + y, x0 + x))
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
    # A skyline: tallest regions first, each (with its 1 px gutter all round) set down where it comes to rest lowest,
    # leftmost of those. Fills the sheet far better than shelves when long strips and tall panels are mixed.
    for width, height in ((512, 512), (1024, 512), (1024, 1024), (2048, 1024), (2048, 2048)):
        sky, ok = [[0, 0, width]], True                    # runs of the skyline: where each starts, how high it is, how long
        for r in sorted(regions, key=lambda r: (-r.th, -r.tw)):
            w, h = r.tw + 2, r.th + 2
            best = None
            for i, (x, _, _) in enumerate(sky):
                if x + w > width:
                    break
                y, j, cover = 0, i, 0
                while cover < w:
                    y, cover, j = max(y, sky[j][1]), cover + sky[j][2], j + 1
                if y + h <= height and (best is None or y < best[0]):
                    best = (y, x, i)
            if best is None:
                ok = False
                break
            y, x, i = best
            r.x, r.y = x + 1, y + 1
            rest = []
            for sx, sy, sw in sky[i:]:
                if sx + sw > x + w:
                    rest.append([max(sx, x + w), sy, sx + sw - max(sx, x + w)])
            sky = sky[:i] + [[x, y + h, w]] + rest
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
    open(f"{OUT}/{NAME}.obj", "w", newline="\n").write("\n".join(lines) + "\n")
    open(f"{OUT}/{NAME}.mtl", "w", newline="\n").write(f"newmtl {NAME}\nKa 1 1 1\nKd 1 1 1\nd 1\nillum 1\nmap_Kd {NAME}.png\n")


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
    json.dump(model, open(f"{OUT}/{NAME}.bbmodel", "w", newline="\n"), separators=(",", ":"))


def write_spec(size):
    lo = np.min([p for e in ELEMENTS for f in e["faces"] for p in f.verts], 0)
    hi = np.max([p for e in ELEMENTS for f in e["faces"] for p in f.verts], 0)
    spec = dict(units="px, 16 per block; x across (0 = track centre), y up (0 = rail head top, 5 px above the track block's floor), z along (front = -z)",
                mm_per_px=round(MM_PER_PX, 3), bounds=dict(min=[round(float(c), 2) for c in lo], max=[round(float(c), 2) for c in hi]),
                size_blocks=[round(float(c) / 16, 3) for c in hi - lo], texture=list(size),
                wheel=dict(tread_x=list(RAIL_HEAD), flange_x=[14, 15], radius=WHEEL_R, flange_radius=WHEEL_R + 1, back_to_back=28),
                truck=dict(centres_z=[-BOLSTER_Z, BOLSTER_Z], axles_from_centre_towards_the_end=list(AXLES)),
                pivots={k: [round(float(c), 3) for c in v] for k, v in PIVOTS.items()},
                doors=DOORS, levers=LEVERS, seat=[CHAIR[0], SEAT, CHAIR[1]], cab_floor=CAB_FLOOR, exhausts=EXHAUSTS, fans=FANS,
                coupler=dict(pulling_faces_z=[round(-END[-1] - COUPLER_REACH, 2), round(END[1] + COUPLER_REACH, 2)], centre_height=COUPLER_Y, pivots_z=[-END[-1], END[1]]),
                deck_height=DECK, front_deck_height=FRONT_DECK,
                lights=[dict(light, at=[round(float(c), 2) for c in light["at"]]) for light in LIGHTS], road_number=ROAD_NUMBER, blank_boxes=BLANKS,
                faces=sum(len(e["faces"]) for e in ELEMENTS), elements=len(ELEMENTS))
    json.dump(spec, open(f"{OUT}/{NAME}.json", "w", newline="\n"), indent=2)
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
