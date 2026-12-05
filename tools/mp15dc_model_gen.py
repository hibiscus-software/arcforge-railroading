#!/usr/bin/env python3
# Copyright (c) 2026 Zagdrath
# SPDX-License-Identifier: MIT
#
# Builds the EMD MP15DC locomotive model for Arcforge: Railroading and paints its sheet.
#
#   python3 tools/mp15dc_model_gen.py [out_dir]
#
# Writes mp15dc.bbmodel (Blockbench, generic model, texture embedded), mp15dc.obj + mp15dc.mtl, mp15dc.png (the sheet),
# mp15dc.json (pivots and sizes for the entity code) and preview_*.png.
#
# Scale: the track's rail heads are 4 px wide with centres 34 px apart (TrackMesher), so 30 px between their inner
# faces is standard gauge, 1435 mm: 1 px = 47.83 mm, 1 block = 0.765 m. Everything is the real locomotive at that scale,
# snapped to whole px where it reads better.
#
# Model frame, px (16 px = 1 block): x across the track (0 = track centre), y up (0 = the top of the rail head, which
# is 5 px above the track block's floor), z along the track (0 = the middle of the frame; the long hood, the front,
# points to -z, which is north in Blockbench).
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
NAME = "mp15dc"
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
YELLOW = [(40, 0x2E2206), (70, 0x5A420C), (120, 0x9E7A16), (150, 0xC2961C), (172, 0xE0B020), (200, 0xF2CC54)]
BLACK = [(20, 0x141414), (26, 0x1A1A1A), (40, 0x282828), (60, 0x3C3C3C)]
LINING = [(70, 0x4E5246), (110, 0x767B69), (150, 0x9A9F8A), (175, 0xB3B8A2), (205, 0xD0D4C0)]
FLOOR = [(20, 0x161616), (40, 0x2A2B2C), (60, 0x3D3E40), (80, 0x515356), (110, 0x6E7074)]
CLOTH = [(15, 0x101012), (30, 0x1C1C1F), (45, 0x2A2A2E), (65, 0x3E3E44), (90, 0x58585F)]
BRIGHT = [(60, 0x4A5058), (100, 0x767D86), (140, 0xA2A9B2), (180, 0xC8CED6), (215, 0xE6EAEE)]
BRASS = [(40, 0x2E2208), (70, 0x5E4716), (105, 0x8F6E28), (135, 0xB48E3A), (165, 0xD2AE58), (200, 0xECD08A)]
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
    "yellow": dict(ramp=YELLOW, field=[158, 164, 170, 176], edges=(190, 140, 118), round=[130, 140, 150, 160, 170, 180, 190]),
    # Inside the cab: the walls' and ceiling's paint, a light grey leaning to a beige green; the floor's dark grey; and
    # the black cloth of the seat.
    "lining": dict(ramp=LINING, field=[160, 164, 168, 172], edges=(188, 140, 114), round=[136, 144, 152, 160, 168, 176, 184]),
    "floor": dict(ramp=FLOOR, field=[50, 53, 56, 59], edges=(70, 42, 32), round=[38, 43, 48, 53, 58, 63, 68]),
    "seat": dict(ramp=CLOTH, field=[30, 33, 36, 39], edges=(52, 24, 17), round=[22, 26, 30, 34, 38, 42, 46]),
    # On the control stand: the bright metal of the horn's ball, and the brass of the bell's knob.
    "bright": dict(ramp=BRIGHT, field=[166, 172, 178, 184], edges=(206, 140, 112), round=[120, 134, 148, 162, 176, 190, 204]),
    "brass": dict(ramp=BRASS, field=[128, 133, 138, 143], edges=(166, 104, 80), round=[96, 108, 120, 132, 144, 156, 168]),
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


ASKEW = 0.3                     # how far off square a lengthwise face's rows may be laid to its columns (the sine of the angle)


def planar(verts, n, mat, tag, paint="plate", along=None, **spec):
    n = n / np.linalg.norm(n)
    # Across a face is to the right seen from outside (a block face's own way round), down it is down.
    u = V(1, 0, 0) if abs(n[1]) > 0.9999 else np.cross(V(0, 1, 0), n)
    u = u / np.linalg.norm(u)
    v = np.cross(u, n)
    if along is not None and abs(n[0]) > 1e-6 and abs(along @ n) < 0.999:
        # A face of a part that runs along the locomotive (`along`: a roof, seen from above with both its sides at
        # once) is laid so the texels of all the part's faces make one grid seen from above. Across it is the way of
        # `along` on both sides of the ridge, not to the right on each, so the side that looks right is laid
        # mirrored; and each column is at one place along. Down it is away from the ridge, each row at one place
        # across: on a face that climbs along the part that's a little off square to its columns, and it's done only
        # up to ASKEW off. So a line painted across one side of a roof meets its other half across the ridge, and
        # one painted along an edge stays on that edge.
        lay = along - (along @ n) * n
        u = lay / np.linalg.norm(lay)
        v = np.cross(-math.copysign(1, n[0]) * u, n)
        out = np.cross(V(0, 1, 0), along)
        out = math.copysign(1, n[0]) * (out - (out @ n) * n)
        if np.linalg.norm(out) > 1e-6 and abs(out @ u) < ASKEW * np.linalg.norm(out):
            v = out / np.linalg.norm(out)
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
# The locomotive: an EMD MP15DC. Sizes in px. Heights and the cab, underframe and end plates are from the reference
# model (CSX EMD MP15T.glb, 20.906 px per metre) and the published figures; everything along the locomotive, and
# everything the DC has that the model's MP15T doesn't, is measured off the photographs: a true side view (UPY 1338)
# for positions, the others (NREX 1363, CRANDIC 115, Nos. 8, 11, 20 and 212, BNSF 3702) for what is common to MP15DCs.
# It is Burlington Northern 1004 as photographed in service: green body, black roof band, cab window band, radiator
# and everything under the walkway, white road number, end stripes, sill patches and step grabs; where that engine
# differs from the others (no sand boxes on the hood, no ditch lights, one beacon, the light housing's shape) it wins.
# On the cab sides the railroad's name is stood in for by white strokes, a stroke a letter; its emblem is not painted.
RAIL_HEAD = (15, 19)            # a rail head, across from the track centre: the wheel tread sits on exactly this
WHEEL_R = 10.625                # 40 in wheels
BOLSTER_Z = 77                  # 24 ft 2 in between bolsters
AXLE_Z = 28.5                   # 9 ft truck wheelbase
HALF = 32.5                     # half the width over the walkways and cab
DECK = 33                       # the walkway, 1.59 m above the rail
SLAB = 29.5                     # the walkway slab's underside (its edge is the sill)
SILL = 24                       # the centre sill's underside
# Each end (-1 the front, 1 the rear), out from the middle: the end plate's face, where the sill's corner starts to
# slant in, and the step well (from where the slant ends to the end plate). Laid out as the second reference model's.
END = {-1: 140, 1: 142}
CUT = {-1: 123.5, 1: 126}
WELL = {-1: (128.5, 138), 1: (131, 140.5)}
CUT_X = 22                      # the slant runs in from the sill's edge to this far out from the middle
HOOD_W = 19                     # half the hood's width
SEAM = 68.5                     # the top of the hood doors: above it the roof's dark band
HOOD_ROOF = 77                  # the hood roof, 12 ft 1 in (laid over the UPY 1338 side view)
RADIATOR = -64                  # the radiator section, from the light housing back to here
RADIATOR_TOP = HOOD_ROOF        # its mesh top: flush with the hood roof behind it (BN 1000)
ROOF_RAISE = 2.2                # the roof's ridge stands this much over its edges: its top is a shallow peak
HOUSING = 72                    # the front light housing's underside
APRON = 52                      # the top of the boxes each side of the rear door's steps
APRON_EDGE = 46.5               # the foot of the bevel along the boxes' back edge
BAND = 70                       # the cab's walls are black from here up (the foot of the side windows), body colour below
ROAD_NUMBER = "1004"
HOOD = (-120, 73)               # the long hood, front to cab
NOSE = -116.5                   # where the roof band starts behind the light housing
# The hood roof's height along the hood behind the radiator: level, an eased slope down, and level again to the cab.
ROOF_LINE = [(RADIATOR, HOOD_ROOF), (35, HOOD_ROOF), (41, 76.5), (52, 74), (58, 73.5), (HOOD[1], 73.5)]
ROOF_AT_CAB = 73.5
CAB = (73, 116)
CAB_FLOOR = 51
CAB_EAVE = 88
CAB_TOP = 96.4
RAIL_Y = DECK + 19              # handrails, 0.91 m over the walkway
RESERVOIR_Y = 24.4              # an air reservoir's centre line: its underside just on the fuel tank's top
COUPLER_Y = 18.3                # the coupler's centre line, 34 1/2 in above the rail
COUPLER_REACH = 13              # from an end plate's face to the coupler's pulling face

PLATFORM = (13.5, 54)           # the raised floor along the cab's right side, under the engineer: its edge, and its top
SEAT = 66                       # the top of the engineer's seat, where they sit: their eyes are level with the windows' middle
CHAIR = (24, 93)                # its post, across and along

PIVOTS = {}
LIGHTS = []
DOORS = {}
LEVERS = {}
STAND = (0, 11, 75, 96)         # the control stand's foot on the cab floor: across, and along from the front wall back
CONTROLLER = 14                 # how much of the stand's length, from its front end back, is the controller: the tall box is the rest
HANDLE_SWING = 38               # how far the brake's and the throttle's handles swing either side of square to the controller's face, in degrees
REVERSER_SWING = 30             # and the reverser's, whose plate is narrower
HORN_SWING = 35                 # how far round the horn's handle is pulled to sound it
BELL_PUSH = 1                   # how far in the bell's knob is pushed


# A Blomberg B, measured off three side-on photographs of the truck (9 ft between the axles gives their scale).
# Each side frame is one casting: a deep beam from journal to journal, its top humped over each journal and dipping
# between the humps, a horn sloping down past each journal and on beyond the wheel, and two pedestal legs down either side of each journal box (the inner leg swept
# into the beam's underside), a tie bar across their feet. Its edges sit on whole texels of its own faces. Between
# the legs the journal box in its guides under two coil springs, the roller bearing's housing and round cap on its
# face. On the frame's face at the centre the swing hanger, a loop hung from a bracket either side (each standing a
# little over the beam's top) and tied by a rod,
# carrying the spring seat and the leaf springs under the beam. A brake cylinder on the frame over each journal, its
# piston and rod running in to a lever by the frame's small hole; a brake shoe either side of every wheel, the outer
# one's hanger down from the horn, the inner one's lever down from the beam to a link along the window under it. The
# windows are closed behind by the truck's own cross-members, in a darker steel than the frames in front of them.
FRAME_TOP, FRAME_BOTTOM, FRAME_FOOT = 23.4, 15.4, 5.4
FRAME_END = 42.5
FRAME_DIP = 2                   # the beam's top between the humps over the journals, this much under them


def truck(group, zc):
    top, low, foot = FRAME_TOP, FRAME_BOTTOM, FRAME_FOOT
    # Three corners at each end are eased by a cut half a px back: the hump's outer shoulder and the horn's two end corners.
    half = [(33, top), (33.85, top - 0.35), (36.5, top - 3), (FRAME_END - 0.5, top - 4 + 0.5 / 6), (FRAME_END, top - 4.5), (FRAME_END, top - 6.5),
            (FRAME_END - 0.5, top - 7),
            (36.5, top - 7), (36.5, foot), (33.5, foot), (33.5, top - 6),
            (23.5, top - 6), (23.5, foot), (20.5, foot), (20.5, 10.4), (19.5, 13.4), (18, 14.9), (16, low)]
    dip = [(-22.5, top), (-18.5, top - FRAME_DIP), (18.5, top - FRAME_DIP), (22.5, top)]
    outline = half + [(-a, b) for a, b in reversed(half)] + dip
    for side in (-1, 1):
        s = "l" if side < 0 else "r"
        x = lambda a, b: (min(side * a, side * b), max(side * a, side * b))
        out = "east" if side > 0 else "west"
        outer = lambda *caps: caps if side > 0 else caps[::-1]
        holes = [(out, "dot", (0, top - 6, zc + e * 9.5), (0, top - 4, zc + e * 11.5)) for e in (-1, 1)]
        holes += [(out, "dot", (0, top - 5, zc + e * 14.5), (0, top - 4, zc + e * 15.5)) for e in (-1, 1)]
        casting(f"side_frame_{s}", group, "steel", [(zc + a, b) for a, b in outline], *x(20, 23.5), decals=holes,
                splits={"east": {"z": [zc - 0.5]}, "west": {"z": [zc + 0.5]}})
        for e in (-1, 1):
            box(f"hanger_bracket_{s}{e}", group, "steel", *x(23.5, 25.2), 19.4, top - FRAME_DIP + 1, *sorted((zc + e * 5, zc + e * 8.2)))
        pipe(f"swing_hanger_{s}", group, "gen", [(zc - 6.6, 20.4), (zc - 6.6, 6.2), (zc - 5, 4.6), (zc + 5, 4.6), (zc + 6.6, 6.2), (zc + 6.6, 20.4)],
             "zy", *x(23.5, 24.6), thick=1.6)
        box(f"hanger_rod_{s}", group, "gen", *x(23.5, 24.3), 20.2, 20.8, zc - 5, zc + 5)
        box(f"leaf_springs_{s}", group, "gen", *x(20.6, 25.2), 8.4, 13.4, zc - 5, zc + 5, decals=[(out, "stack", (0, 8.4, zc - 5), (0, 13.4, zc + 5))])
        box(f"spring_seat_{s}", group, "steel", *x(19.6, 25.4), foot, 8.4, zc - 4.5, zc + 4.5)
        # The step hung on the truck's middle (the second reference model has it, and so does BN 1004): a strap down
        # from each hanger bracket to a bar across their feet, and two treads between them.
        for e in (-1, 1):
            strap = sorted((zc + e * 6.4, zc + e * 7.2))
            box(f"step_arm_{s}{e}", group, "gen", *x(25.2, 27.4), 20.2, 21, *strap)
            box(f"step_strap_{s}{e}", group, "gen", *x(26.6, 27.4), 5, 20.2, *strap)
        box(f"step_bar_{s}", group, "gen", *x(26.6, 27.4), 4.2, 5, zc - 7.2, zc + 7.2)
        for i, tread in enumerate((7.6, 12.5)):
            box(f"step_tread_{s}{i}", group, "steel", *x(25.4, 29), tread - 1, tread, zc - 6.4, zc + 6.4)
        for end in (-1, 1):
            za, inward = zc + end * AXLE_Z, -end
            z = lambda a, b: (min(za + inward * a, za + inward * b), max(za + inward * a, za + inward * b))
            box(f"journal_{s}{end}", group, "gen", *x(20.2, 24.2), 7.1, 14.4, za - 5, za + 5)
            box(f"bearing_{s}{end}", group, "steel", *x(24.2, 25), 7.6, 13.6, za - 3, za + 3)
            cylinder(f"bearing_cap_{s}{end}", group, "gen", "x", (x(25, 25.6)[0], WHEEL_R, za), 0.6, 2.77, caps=outer(None, "bearing"))
            box(f"coil_springs_{s}{end}", group, "gen", *x(20.6, 23.2), 14.4, top - 6, za - 5, za + 5,
                decals=[(out, "coils", (0, 14.4, za - 5), (0, top - 6, za + 5))])
            box(f"tie_bar_{s}{end}", group, "steel", *x(20.4, 23.1), foot - 1, foot, za - 8.5, za + 8.5)
            cylinder(f"brake_cylinder_{s}{end}", group, "gen", "z", (side * 26.4, 21.6, z(-0.5, 6)[0]), 6.5, 2.6)
            cylinder(f"brake_piston_{s}{end}", group, "steel", "z", (side * 26.4, 21.6, z(6, 8.2)[0]), 2.2, 1.2, 6, caps=(None, None))
            box(f"brake_rod_{s}{end}", group, "gen", *x(26, 26.8), 21.2, 22, *z(8.2, 13.3))
            box(f"brake_lever_{s}{end}", group, "steel", *x(23.5, 27.1), 20.4, 22.8, *z(13.3, 14.5))
            for jaw in (-1, 1):
                box(f"brake_shoe_{s}{end}{jaw}", group, "steel", *x(15.3, 18.7), 6.5, 14.5, *sorted((za + jaw * 10.8, za + jaw * 12.6)))
            box(f"brake_hanger_{s}{end}", group, "gen", *x(20.6, 22.9), 7.5, top - 6.8, *z(-10.6, -11.8))
            box(f"brake_lever_in_{s}{end}", group, "gen", *x(20.4, 21.6), 7.8, low + 0.2, *z(11, 12.2))
            box(f"brake_link_{s}{end}", group, "gen", *x(20.4, 21.2), 6.8, 7.8, *z(7.6, 21.1))
    # Between the side frames, all of it in shadow: the bolster over the spring plank, a transom either side of them
    # out to the motors (so nothing shows through the frames' windows), the motors hung on the axles.
    box("bolster", group, "shade", -20, 20, 8.4, top - FRAME_DIP, zc - 7, zc + 7)
    box("spring_plank", group, "shade", -19.6, 19.6, foot, 8.4, zc - 7, zc + 7)
    for end in (-1, 1):
        za = zc + end * AXLE_Z
        box(f"transom_{end}", group, "shade", -20, 20, 12.4, FRAME_TOP - 4, *sorted((zc + end * 37.3, zc + end * 39.3)))
        box(f"transom_inner_{end}", group, "shade", -20, 20, 6.4, 17.4, *sorted((zc + end * 7, zc + end * 14.5)))
        box(f"motor_{end}", group, "shade", -11, 11, 4, 16.5, min(za + end * 6, za - end * 14), max(za + end * 6, za - end * 14))
        wheelset = f"{group}/wheelset_{'front' if end < 0 else 'rear'}"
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


# The hood roof's section over the door seam: a dark band up each side, its edges rounded in two cuts, and the top
# rising from each edge to a ridge down the middle.
def roof_profile(top):
    w = HOOD_W
    return [(-w, SEAM), (w, SEAM), (w, top - 2.2), (w - 0.6, top - 0.8), (w - 2, top), (0, top + ROOF_RAISE), (2 - w, top), (0.6 - w, top - 0.8), (-w, top - 2.2)]


# A polygon (its corners a, b, going round either way) moved in by a distance of its own along each edge.
def inset(poly, by):
    k = len(poly)
    turn = 1 if sum(poly[i][0] * poly[(i + 1) % k][1] - poly[(i + 1) % k][0] * poly[i][1] for i in range(k)) > 0 else -1
    lines = []
    for i in range(k):
        (a0, b0), (a1, b1) = poly[i], poly[(i + 1) % k]
        length = math.hypot(a1 - a0, b1 - b0)
        na, nb = -(b1 - b0) / length * turn, (a1 - a0) / length * turn
        lines.append((a0 + na * by[i], b0 + nb * by[i], a1 - a0, b1 - b0))
    out = []
    for i in range(k):
        (pa, pb, da, db), (qa, qb, ea, eb) = lines[i - 1], lines[i]
        t = ((qa - pa) * eb - (qb - pb) * ea) / (da * eb - db * ea)
        out.append((pa + da * t, pb + db * t))
    return out


def build():
    frame, hood, cab, rails = "body/frame", "body/hood", "body/cab", "body/handrails"

    # Underframe: the walkway slab (its edge the sill, in the body's colour with white patches along it) on the centre
    # sill. Each end as on the second reference model: the slab's corners cut back on a slant to a narrow platform, a
    # step well in each corner behind an end plate narrower than the body (lower at its shoulders, its bottom corners
    # cut back), and behind each well a sheet standing on the slant and on across to the well's inner wall. Three
    # treads in each well, climbed from the side, each higher and further in than the last, their outer edges white.
    # On the end plate the deck's lip, the drop step over the striker and coupler, and the coupler lift bars.
    patches = [(wall, "white", (0, DECK - 3, z - 2), (0, DECK - 1, z + 2)) for wall in ("east", "west") for z in (112, 78, 40, -8, -56, -112)]
    box("deck", frame, "steel", -HALF, HALF, SLAB, DECK, -CUT[-1], CUT[1], mats={"east": "body", "west": "body"}, decals=patches)
    box("centre_sill", frame, "steel", -13, 13, SILL, SLAB, -WELL[-1][1], WELL[1][1])
    for end, e in ((-1, "front"), (1, "rear")):
        z = lambda a, b: (min(end * a, end * b), max(end * a, end * b))
        face = "north" if end < 0 else "south"
        E, c0, (w0, w1) = END[end], CUT[end], WELL[end]
        slant = lambda a: w0 - (w0 - c0) * (a - CUT_X) / (HALF - CUT_X) if a > CUT_X else w0      # the slant's place along the locomotive, this far out
        prism(f"deck_corners_{e}", frame, "steel", [(-CUT_X, end * w0), (-HALF, end * c0), (HALF, end * c0), (CUT_X, end * w0)], SLAB, DECK, axis="y",
              mats={"side0": "body", "side2": "body"})
        box(f"platform_{e}", frame, "steel", -15.5, 15.5, SLAB, DECK, *z(w0, w1))
        prism(f"end_plate_{e}", frame, "steel", [(-27, 28), (-27, 10), (-21.5, 3.5), (21.5, 3.5), (27, 10), (27, 28)], *z(w1, E))
        box(f"end_plate_top_{e}", frame, "steel", -21.5, 21.5, 28, DECK, *z(w1, E))
        if end < 0:
            # A ditch light each side of the coupler, on the plate's face.
            for side in (-1, 1):
                x0, x1 = sorted((side * 13.0, side * 17.6))
                box(f"ditch_light_{'l' if side < 0 else 'r'}", frame, "steel", x0, x1, 20.6, 25.2, -(E + 1.8), -E,
                    decals=[("north", "lamp", (x0, 20.6, 0), (x1, 25.2, 0))])
                LIGHTS.append(dict(name=f"ditch_light_front_{'l' if side < 0 else 'r'}", at=[side * 15.3, 22.9, -(E + 1.8)], facing="-z", size=[4, 4]))
        box(f"deck_lip_{e}", frame, "steel", -21.5, 21.5, DECK - 1.5, DECK, *z(E, E + 2))
        box(f"deck_lip_inner_{e}", frame, "steel", -17, 17, DECK - 1.5, DECK, *z(E + 2, E + 4))
        box(f"drop_step_{e}", frame, "steel", -7, 7, DECK - 1, DECK, *z(E + 4, E + 8))
        for side in (-1, 1):
            s = "l" if side < 0 else "r"
            x = lambda a, b: (min(side * a, side * b), max(side * a, side * b))
            sheet = [(side * CUT_X, end * w0), (side * HALF, end * c0), (side * HALF, end * (c0 - 1.5)), (side * CUT_X, end * (w0 - 1.5))]
            prism(f"well_sheet_{e}_{s}", frame, "steel", sheet, 6.7, SLAB, axis="y")
            box(f"well_sheet_inner_{e}_{s}", frame, "steel", *x(14.5, CUT_X), 9, SLAB, *z(w0 - 1.5, w0))
            box(f"well_wall_{e}_{s}", frame, "steel", *x(14.5, 15.5), 9, SLAB, *z(w0, w1))
            for i, (top, inner, outer) in enumerate(((8, 24.5, 31.5), (16.5, 20.5, 26.5), (25, 15.5, 21))):
                plan = [(side * inner, end * slant(inner)), (side * outer, end * slant(outer)), (side * outer, end * w1), (side * inner, end * w1)]
                prism(f"step_{e}_{s}{i}", frame, "steel", plan, top - 1.3, top, axis="y", mats={"east" if side > 0 else "west": "white"})
            box(f"coupler_lift_{e}_{s}", frame, "steel", *x(5.5, 26), 25, 26, *z(E, E + 1))
        # The striker casting the coupler's shank comes out of, and the carrier under it.
        box(f"striker_{e}", frame, "steel", -5.5, 5.5, 13.5, 23.5, *z(E, E + 2.5), decals=[(face, "dot", (-3, 16, 0), (3, 20.6, 0))])
        box(f"coupler_carrier_{e}", frame, "steel", -4, 4, 12.5, 13.5, *z(E, E + 4))
        PIVOTS[f"coupler_{e}"] = (0, COUPLER_Y, end * E)
        coupler(f"coupler_{e}", end * E, end, COUPLER_Y)
    # Under it: the fuel tank between the trucks, round at its lower corners, and an air reservoir along each side on
    # top of it, the centre sill dark behind the gap between it and the walkway. Two red caps a side: the gauge's on
    # the tank's side, and the filler's on a short neck at the tank's rear shoulder, under the reservoir.
    tank = [(-20, 4), (20, 4), (27, 7.5), (30, 13), (30, 17), (27.5, 21), (-27.5, 21), (-30, 17), (-30, 13), (-27, 7.5)]
    prism("fuel_tank", frame, "steel", tank, -27, 21)
    box("tank_top", frame, "steel", -20, 20, 21, SILL, -27, 21)
    for side in (-1, 1):
        s = "l" if side < 0 else "r"
        along = lambda a, b: min(side * a, side * b)
        outer = lambda *caps: caps if side > 0 else caps[::-1]
        cylinder(f"air_reservoir_{s}", frame, "steel", "z", (side * 28.4, RESERVOIR_Y, -42), 78, 3.3)
        cylinder(f"fuel_gauge_cap_{s}", frame, "red", "x", (along(30, 30.8), 15, -5), 0.8, 1.5, caps=outer(None, "plain"))
        cylinder(f"fuel_filler_neck_{s}", frame, "steel", "x", (along(28.4, 30.6), 18.8, 18.2), 2.2, 1.1, 6, caps=(None, None))
        cylinder(f"fuel_filler_cap_{s}", frame, "red", "x", (along(30.6, 31.6), 18.8, 18.2), 1, 1.6, caps=outer("plain", "plain"))
        # The emergency fuel cut-off, red: under the sill below the cab's front on the right, on the tab of the cab
        # steps' cover plate on the left.
        if side > 0:
            box(f"fuel_cutoff_{s}", frame, "red", *sorted((side * 30.5, side * HALF)), SLAB - 2.5, SLAB, CAB[0] - 4.5, CAB[0] - 2)
        else:
            box(f"fuel_cutoff_{s}", frame, "red", -HALF - 1.2, -HALF - 0.8, 27.5, 29.5, CAB[0] - 7.5, CAB[0] - 5.5)
    # Over each truck's middle the centre plate the truck turns under, down from the centre sill to the truck's bolster
    # and the dips in its frames: round, and small enough that nothing standing higher on the truck (the frames' humps,
    # the hanger brackets, the brake cylinders) can reach it however far the truck swings. It closes the gap over the dips.
    for end, e in ((-1, "front"), (1, "rear")):
        cylinder(f"centre_plate_{e}", frame, "shade", "y", (0, FRAME_TOP - FRAME_DIP, end * BOLSTER_Z), SILL - FRAME_TOP + FRAME_DIP, 23.4, 16)

    # The long hood. Its sides to the door seam: the sand filler hatch high at the front, eleven tall doors (a latch at
    # the top and bottom of each), four louvred doors in two pairs. By the cab the two sides differ: on the left the
    # steps up to the cab's front door behind their cover plate, on the right four ladder rungs on the hood and no door.
    # The road number in white across four doors of the front half, each side.
    seams = [8 - 10.2 * k for k in range(12)]
    walls = []
    for wall in ("east", "west"):
        for z0, z1 in ((11.4, 19.6), (21.2, 29.3), (34.9, 42.7), (44.7, 52.5)):
            walls += [(wall, "louvres", (0, 39, z0), (0, 51, z1)), (wall, "louvres", (0, 52.5, z0), (0, 64.5, z1))]
        for seam in seams[:-1]:
            walls += [(wall, "latch", (0, 63.5, seam - 2.5), (0, 66, seam - 1.5)), (wall, "latch", (0, 36, seam - 2.5), (0, 38.5, seam - 1.5))]
        walls.append((wall, "recess", (0, 60, -114), (0, 67.5, -106.5)))
        walls.append((wall, "digits:" + ROAD_NUMBER, (0, 49, -96), (0, 63, -50)))
    doors = {"z": seams + [31.5, 54]}
    box("hood", hood, "body", -HOOD_W, HOOD_W, DECK, SEAM, *HOOD, decals=walls, splits={"east": doors, "west": doors})
    for side in (-1, 1):
        s = "l" if side < 0 else "r"
        x = lambda a, b: (min(side * a, side * b), max(side * a, side * b))
        if side < 0:
            # The cab's front door is on the left only (second reference model): two steps up to it from the walkway,
            # hidden from the side by a cover plate bolted on the sill's face. The plate: its front top corner cut on a
            # slant, a tab hanging below the sill, and two hand slots, one high by the cab and one lower at the front.
            c = CAB[0]
            box("cab_step_0", hood, "body", *x(HOOD_W, HALF), DECK, 39, c - 11, c)
            box("cab_step_1", hood, "body", *x(HOOD_W, HALF), 39, 44.5, c - 5.5, c)
            plate = [(c - 11.5, 31.5), (c - 11.5, 39.5), (c - 6, 48.5), (c, 48.5), (c, 31.5), (c - 3, 26.5), (c - 10, 26.5)]
            slots = [("west", "dot", (0, 38.5, c - 10.5), (0, 39.5, c - 6)), ("west", "dot", (0, 44.5, c - 5.5), (0, 45.5, c - 1))]
            prism("cab_step_cover", hood, "body", plate, -HALF - 0.8, -HALF, axis="x", decals=slots)
    for i, y in enumerate((40, 47.5, 55, 62.5)):
        box(f"rung_{i}", hood, "body", HOOD_W, HOOD_W + 2, y, y + 1, CAB[0] - 11.5, CAB[0] - 2.5)
    # The radiator's screen: a black box of bars standing 5 px off the hood's front between its corner posts, up to
    # the light housing's underside.
    screen = [("north", "grille", (-15, 36, 0), (15, HOUSING, 0))] + [(wall, "grille", (0, 36, HOOD[0] - 5), (0, HOUSING, HOOD[0])) for wall in ("east", "west")]
    box("radiator_screen", hood, "steel", -15, 15, 36, HOUSING, HOOD[0] - 5, HOOD[0], decals=screen)

    # The hood's roof, dark down to the door seam, its edges rounded and its top a shallow peak: a ridge down the
    # middle from the light housing to the cab. From the front: the radiator's mesh top, the same section as the roof
    # behind it; the level run with the bell and the two exhaust stacks; an eased slope down; and a low level run to
    # the cab with a grab iron on it.
    rad = [(wall, "grille", (0, SEAM + 1, NOSE + 0.5), (0, RADIATOR_TOP - 2.7, RADIATOR - 0.5)) for wall in ("east", "west")]
    rad += [("sides", "grille", (-HOOD_W, SEAM, NOSE + 0.5), (HOOD_W, RADIATOR_TOP + 2, RADIATOR - 0.5))]
    lengthwise = V(0, 0, 1)
    prism("radiator_top", hood, "steel", roof_profile(RADIATOR_TOP), NOSE, RADIATOR, decals=rad, along=lengthwise)
    # One plate seam round the long level run, at the same place on every face of it (a face's seam is the last texel
    # before the cut, and both sides of the roof count their texels from the front).
    cut = {"z": [-29]}
    seam = {"east": cut, "sides": cut, "west": cut}
    for i, ((z0, y0), (z1, y1)) in enumerate(zip(ROOF_LINE, ROOF_LINE[1:])):
        loft(f"hood_roof_{i}", hood, "steel", roof_profile(y0), z0, roof_profile(y1), z1, splits=seam if i == 0 else None, along=lengthwise)
    box("roof_grab", hood, "steel", 11.5, 12.5, ROOF_AT_CAB + 2.2, ROOF_AT_CAB + 3.2, 60, 70)
    for i, z in enumerate((60, 69)):
        box(f"roof_grab_post_{i}", hood, "steel", 11.5, 12.5, ROOF_AT_CAB, ROOF_AT_CAB + 2.2, z, z + 1)
    # The exhaust stacks: a flange, a straight shaft, and a slight cone in to the top.
    top = HOOD_ROOF + ROOF_RAISE
    for i, z in enumerate((-38.5, 2.7)):
        cylinder(f"exhaust_stack_{i}_flange", hood, "steel", "y", (0, top - 0.6, z), 1.8, 3.7, caps=(None, "plain"))
        cylinder(f"exhaust_stack_{i}", hood, "steel", "y", (0, top + 1.2, z), 8, 3.1, caps=(None, None))
        cylinder(f"exhaust_stack_{i}_cone", hood, "steel", "y", (0, top + 9.2, z), 4.5, 3.1, caps=(None, "hole"), radius_end=2.6)
    # The bell in its yoke, ahead of the front stack.
    zb = -50
    for side in (-1, 1):
        box(f"bell_post_{'l' if side < 0 else 'r'}", hood, "gen", *sorted((side * 2.8, side * 3.6)), top - 0.6, top + 6.6, zb - 0.4, zb + 0.4)
    box("bell_yoke", hood, "gen", -3.6, 3.6, top + 6.6, top + 7.4, zb - 0.4, zb + 0.4)
    cylinder("bell_rim", hood, "gen", "y", (0, top + 1, zb), 1, 2.4, caps=("plain", None))
    cylinder("bell", hood, "gen", "y", (0, top + 2, zb), 3.6, 2.2, caps=(None, "plain"), radius_end=1.3)
    box("bell_crown", hood, "gen", -0.5, 0.5, top + 5.6, top + 6.6, zb - 0.4, zb + 0.4)
    # The light housing across the top of the hood's front, taken from the second reference model (SK_SFJ_CT_MP15DC):
    # a black box the roof's own section runs out into, 6 px out past the hood's front (1 px over the radiator's
    # screen) with its two front corners cut back at about 40 degrees to the hood's corners. On its flat front the
    # twin headlight in a pod standing 2 px proud, and a number board each side of that. Under it, back at the hood's
    # front, the roof band carries on down to the door seam.
    w, ridge = HOOD_W, HOOD_ROOF + ROOF_RAISE
    z0, z1, z2 = NOSE, HOOD[0] - 1.5, HOOD[0] - 6
    section = [(-w, HOUSING)] + roof_profile(HOOD_ROOF)[1:]
    section[1] = (w, HOUSING)
    back, mid = [V(a, b, z0) for a, b in section], [V(a, b, z1) for a, b in section]
    half, eave = 13.5, HOOD_ROOF + ROOF_RAISE * (1 - 13.5 / (w - 2))
    face = [V(-half, HOUSING, z2), V(half, HOUSING, z2), V(half, eave, z2), V(0, ridge, z2), V(-half, eave, z2)]
    k = len(section)
    polys = [[back[i], back[(i + 1) % k], mid[(i + 1) % k], mid[i]] for i in range(k)] + [back]
    polys += [[mid[0], mid[1], face[1], face[0]], face]                                             # underneath, and the front
    polys += [[mid[1], mid[2], face[2], face[1]], [mid[2], mid[3], face[2]], [mid[3], mid[4], face[2]]]    # the right corner
    polys += [[mid[4], mid[5], face[3], face[2]], [mid[5], mid[6], face[4], face[3]]]                      # the top, each side of the ridge
    polys += [[mid[6], mid[7], face[4]], [mid[7], mid[8], face[4]], [mid[8], mid[0], face[0], face[4]]]    # the left corner
    boards = [("north", "board", (side * 6.5, HOUSING + 1, 0), (side * 13.5, HOUSING + 5, 0)) for side in (-1, 1)]
    solid("light_housing", hood, "steel", polys, decals=boards, along=V(0, 0, 1))
    box("light_housing_base", hood, "steel", -w, w, SEAM, HOUSING, HOOD[0], NOSE)
    box("headlight_front", hood, "steel", -5.5, 5.5, HOUSING + 0.4, HOUSING + 6.4, z2 - 2, z2, decals=[("north", "lens", (-5.5, HOUSING + 0.4, 0), (5.5, HOUSING + 6.4, 0))])
    LIGHTS.append(dict(name="headlight_front", at=[0, HOUSING + 3.4, z2 - 2], facing="-z", size=[8, 4]))

    # The cab, on its raised floor (the battery box doors under it on each side): a room, its walls a pixel through with
    # its windows and doorways cut in them, glass in the windows, and its two doors hung on their own (each a group that
    # swings on its hinge). Front: a door from the hood to the cab's corner on the left with a tall window, two wide
    # windows over the hood, and one to match the door's on the right. Sides: a fixed window, a framed pair of sliding
    # ones under a sunshade, another fixed one. Every window's corners are rounded but the sliding ones'. Back: the centre door with its window and a small one below, two windows
    # one over the other each side; steps up to the door between two sloped aprons as wide as the cab, a grab rail each
    # side. Outside paint: black from the foot of the side windows up, all round, and wide white stripes slanting
    # across the back wall below that (the windows and doors go on over both). Inside: the walls and ceiling a light
    # grey green, the floor dark.
    base = []
    for side_wall in ("east", "west"):
        base += [(side_wall, "panel", (0, 36.5, z0), (0, 49.5, z1)) for z0, z1 in ((75, 93.5), (94.5, 113))]
        base += [(side_wall, "latch", (0, 46.5, z0), (0, 48.5, z0 + 1)) for z0 in (78, 84, 90, 97.5, 103.5, 109.5)]
        # Where the railroad's name goes, in two lines on the battery box doors: a white stroke for each letter for now.
        base += [(side_wall, "streaks:1211211211", (0, 42, 83.5), (0, 45, 105.5)), (side_wall, "streaks:21121121", (0, 38, 83.5), (0, 41, 105.5))]
    box("cab_base", cab, "body", -HALF, HALF, DECK, CAB_FLOOR, *CAB, decals=base, mats={"up": "floor"})
    c0, c1, y0, y1 = CAB[0], CAB[1], CAB_FLOOR, CAB_EAVE
    # The openings, each (from, to, foot, head): across the cab on the end walls, along it on the side walls.
    front_door, rear_door = (-HALF, -18.5, y0, y1), (-7.5, 7.5, y0, 87)
    front_door_window, front_windows = (-29.5, -21.5, 74, 86), [(-17.5, -1.5, 76, 86), (1.5, 17.5, 76, 86), (21.5, 29.5, 74, 86)]
    rear_door_windows = [(-3.5, 3.5, 69, 84), (-3.5, 3.5, 61, 65)]
    rear_windows = [(side * 11.5, side * 29.5, foot, foot + 13) for side in (-1, 1) for foot in (57, 73)]
    side_windows = [(75, 83, 72, 86), (86, 94, 72, 86), (95, 103, 72, 86), (106, 114, 72, 86)]
    glazed = lambda holes, style="round": [tuple(sorted(h[:2])) + tuple(h[2:]) + (style,) for h in holes]
    sliding = side_windows[1:3]                                     # the framed pairs in the side walls: square cornered
    side_glass = glazed(h for h in side_windows if h not in sliding) + glazed(sliding, "square")
    across = lambda h, z: ((h[0], h[2], z), (h[1], h[3], z))        # an opening's corners on an end wall
    lengthways = lambda h, x: ((x, h[2], h[0]), (x, h[3], h[1]))    # and on a side wall

    def end_corners(z):
        return [V(-HALF, y0, z), V(HALF, y0, z), V(HALF, y1, z), V(-HALF, y1, z)]

    def side_corners(x, z0, z1):
        return [V(x, y0, z0), V(x, y0, z1), V(x, y1, z1), V(x, y1, z0)]

    # The side walls stand between the end walls, whose own ends carry the sides' paint on round the corners.
    side_skins = {}
    for side, facing in ((-1, "west"), (1, "east")):
        x = side * HALF
        paint_out = [("coat:steel", (x, BAND, c0), (x, y1, c1)), ("panel", (x, 70, 85), (x, 87, 104))]
        paint_out += [("window:square" if h in sliding else "window",) + lengthways(h, x) for h in side_windows]
        side_skins[x] = Skin(side_corners(x, c0, c1), (side, 0, 0), "body", decals=paint_out)
        inside = Skin(side_corners(x - side, c0 + 1, c1 - 1), (-side, 0, 0), "lining")
        shell_wall("x", x, -side, side_skins[x], inside, [dict(name=f"cab_wall_{facing}", group=cab, rect=(c0 + 1, c1 - 1, y0, y1), holes=side_glass)])
    # The front wall: the door, hung at the cab's corner, and the wall from the door to the other corner.
    paint_out = [("coat:steel", (-HALF, BAND, c0), (HALF, y1, c0)), ("panel",) + across(front_door, c0)]
    paint_out += [("window",) + across(h, c0) for h in [front_door_window] + front_windows]
    shell_wall("z", c0, 1, Skin(end_corners(c0), (0, 0, -1), "body", decals=paint_out),
         Skin(end_corners(c0 + 1), (0, 0, 1), "lining", decals=[("panel",) + across(front_door, c0 + 1)]),
         [dict(name="leaf", group="door_front", rect=front_door, holes=glazed([front_door_window])),
          dict(name="cab_wall_front", group=cab, rect=(front_door[1], HALF, y0, y1), holes=glazed(front_windows))], ends=side_skins)
    # The back wall: the door in the middle, hung on its left as it's seen from inside, the wall each side of it and
    # the strip over it.
    paint_out = [("coat:steel", (-HALF, BAND, c1), (HALF, y1, c1)), ("stripes", (-HALF, y0, c1), (HALF, BAND, c1)), ("panel",) + across(rear_door, c1)]
    paint_out += [("window",) + across(tuple(sorted(h[:2])) + tuple(h[2:]), c1) for h in rear_door_windows + rear_windows]
    shell_wall("z", c1, -1, Skin(end_corners(c1), (0, 0, 1), "body", decals=paint_out),
         Skin(end_corners(c1 - 1), (0, 0, -1), "lining", decals=[("panel",) + across(rear_door, c1 - 1)]),
         [dict(name="leaf", group="door_rear", rect=rear_door, holes=glazed(rear_door_windows)),
          dict(name="cab_wall_rear_l", group=cab, rect=(-HALF, rear_door[0], y0, y1), holes=glazed(h for h in rear_windows if h[0] < 0)),
          dict(name="cab_wall_rear_r", group=cab, rect=(rear_door[1], HALF, y0, y1), holes=glazed(h for h in rear_windows if h[0] > 0)),
          dict(name="cab_wall_rear_top", group=cab, rect=(rear_door[0], rear_door[1], rear_door[3], y1))], ends=side_skins)
    # Where each door hangs: the corner of its leaf that stays put, inside the wall.
    PIVOTS["door_front"], PIVOTS["door_rear"] = (front_door[0] + 1, y0, c0 + 1), (rear_door[0], y0, c1 - 1)
    DOORS.update(front_cab_door=dict(group="door_front", hinge=[front_door[0] + 1, c0 + 1], swing=-90),
                 rear_cab_door=dict(group="door_rear", hinge=[rear_door[0], c1 - 1], swing=90))

    # The engineer's side of the cab, the right, is a step up: a platform along it from the front wall to the back, its
    # top the floor's own dark grey and its sides the walls' paint.
    stand = PLATFORM[1]
    box("cab_platform", cab, "floor", PLATFORM[0], HALF - 1, y0, stand, c0 + 1, c1 - 1, mats={"west": "lining", "north": "lining", "south": "lining"})
    # The engineer's chair, on the platform by the side windows and facing the front: a plate on the platform, a post,
    # the seat on it with a low back and a headrest, and an arm each side, fixed to the back's side and carried on a
    # bracket off the seat's. All of it turns on the post.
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

    # The control stand, an AAR one, its shape laid out as a block model: on the floor right of the cab's middle,
    # between it and the engineer's platform, its end a pixel off the front wall. It stands side on to the cab, its face
    # looking across at the engineer, who sits beside its back end. It's in two parts of one width, the front one twice
    # the other's length. Along the face, a pedestal the stand's whole length. On it at the back end, by the engineer, a
    # tall box (its gauges still to come). On it at the front end the wing, the controller: a lower box whose face is
    # turned a little to the engineer, standing further out over the pedestal the nearer the front wall, with the three
    # handles on it, at the engineer's left hand as they sit; and on the wing the gauge panel, set back a little from
    # its face and leaning back from there up to the tall box's height, solid behind. On the tall box's face the horn's
    # handle near its top and the bell's knob near its foot. And behind them all, against the pedestal's back, a box
    # higher than the pedestal (and than a player steps up) that stands out a little past the tall box's end. Black, as
    # most of them are.
    sx0, sx1, sz0, sz1 = STAND
    deck, face, behind, split = y0 + 8.5, sx1, sx1 - 6, sz0 + CONTROLLER    # the pedestal's top, the stand's face and its back, and where the tall box starts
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
    # in. Top, the dynamic brake, well towards the engineer's end of the face (the left, as they look at it); under it
    # and to the right, towards the far end, the power throttle; under the throttle the reverser, smaller. The face is
    # the wing's, which isn't square to the stand: places on it are so far along it from its middle (towards the
    # engineer) and so far out from it.
    length = math.hypot(out, split - sz0)
    run, square = ((-out) / length, (split - sz0) / length), ((split - sz0) / length, out / length)
    on = lambda far, off: (face + out / 2 + run[0] * far + square[0] * off, (sz0 + split) / 2 + run[1] * far + square[1] * off)
    units = dict(brake=(deck + 10.5, 2.9, 7, 1.5), throttle=(deck + 6.5, -2.9, 7, 1.5), reverser=(deck + 2.5, -2.9, 6, 1.4))
    for name, (y, far, wide, half) in units.items():
        prism(f"stand_plate_{name}", cab, "gen", [on(far - wide / 2, 0), on(far + wide / 2, 0), on(far + wide / 2, 0.3), on(far - wide / 2, 0.3)], y - half, y + half, axis="y")
        prism(f"stand_slot_{name}", cab, "seat", [on(far - wide / 2 + 0.7, 0.3), on(far + wide / 2 - 0.7, 0.3), on(far + wide / 2 - 0.7, 0.45), on(far - wide / 2 + 0.7, 0.45)],
              y - 0.5, y + 0.5, axis="y")

    # Their three handles, each a group of its own that turns about an upright through its shaft, which stands inside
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
    # the middle (neutral) to the far end (forward), the way the locomotive goes. The brake and the throttle swing
    # HANDLE_SWING either way and the reverser REVERSER_SWING, which takes each one's arm to the end of its slot.
    swing = HANDLE_SWING
    LEVERS.update(throttle=dict(group="lever_throttle", pivot=handle("lever_throttle", units["throttle"][0], units["throttle"][1], 1.3, 4.6, 0.95), swing=[swing, -swing]),
                  reverser=dict(group="lever_reverser", pivot=handle("lever_reverser", units["reverser"][0], units["reverser"][1], 1.0, 2.8, 0.75), swing=[-REVERSER_SWING, REVERSER_SWING]),
                  brake=dict(group="lever_brake", pivot=handle("lever_brake", units["brake"][0], units["brake"][1], 1.3, 4.6, 0.95), swing=[-swing, swing]))

    # On the middle of the tall box's face, by the engineer, a group each as the handles are. Near its top the horn: a
    # thin arm straight out of the face from an upright shaft just inside it, a ball of bright metal on its end; it's
    # pulled towards the engineer to sound, HORN_SWING round its shaft. Near its foot the bell: a brass knob on a stem,
    # pushed in BELL_PUSH to ring it. Behind each a small plate, as the units have.
    along, horn, bell = split + 3.5, deck + 14.5, deck + 3
    box("stand_plate_horn", cab, "gen", face, face + 0.3, horn - 1.5, horn + 1.5, along - 1.5, along + 1.5)
    box("stand_plate_bell", cab, "gen", face, face + 0.3, bell - 1.3, bell + 1.3, along - 1.3, along + 1.3)
    PIVOTS["lever_horn"], PIVOTS["lever_bell"] = (face - 0.5, horn, along), (face, bell, along)
    box("arm", "lever_horn", "gen", face - 0.5, face + 2.5, horn - 0.3, horn + 0.3, along - 0.3, along + 0.3)
    cylinder("ball", "lever_horn", "bright", "x", (face + 1.8, horn, along), 1.4, 0.7, 8)
    box("stem", "lever_bell", "gen", face, face + 1.6, bell - 0.3, bell + 0.3, along - 0.3, along + 0.3)
    cylinder("knob", "lever_bell", "brass", "x", (face + 1.6, bell, along), 0.9, 0.65, 8)
    LEVERS.update(horn=dict(group="lever_horn", pivot=[face - 0.5, along], swing=[0, -HORN_SWING]),
                  bell=dict(group="lever_bell", pivot=[face, along], swing=[0, 0], slide=[-BELL_PUSH, 0, 0]))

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

    # The roof: arched across from eave to eave over the cab, whose end walls run up under it as gables (the back
    # one carries the twin lights and a number board each side of them). Past each end wall the roof carries on as a
    # thin sheet, 1.2 px thick: seen from above its edge is one curve from corner to corner, nothing past the wall at
    # the corners and bowing out to its furthest in the middle (9 px over the front windows, 6 px at the back).
    arch = [(32.6, CAB_EAVE), (27.6, 90.7), (22.4, 92.6), (16.9, 94.3), (11.3, 95.3), (5.6, 96.1), (0, CAB_TOP)]

    def arch_at(a):
        a = abs(a)
        for (x1, y1), (x0, y0) in zip(arch, arch[1:]):
            if x0 <= a <= x1:
                return y0 + (y1 - y0) * (a - x0) / (x1 - x0)
        return CAB_EAVE

    prism("cab_roof", cab, "steel", arch + [(-a, b) for a, b in arch[-2::-1]], *CAB, mats={"down": "lining"}, along=lengthwise)
    # The rear light housing, taken from the second reference model: a black box on the back gable, tucked up under the
    # roof's overhang, 5 px out in the middle with its ends cut back to the wall. On its face the twin headlight and a
    # number board each side of it. Its top follows the underside of the roof sheet.
    r0, r1, r2 = CAB[1], CAB[1] + 1.5, CAB[1] + 5
    lo, e0, e1, e2 = CAB_EAVE + 1, 92.5, 93.7, 95.1                      # underside; top at its ends, at the face's ends, in the middle
    under = [V(-18.5, lo, r0), V(18.5, lo, r0), V(18.5, lo, r1), V(13, lo, r2), V(-13, lo, r2), V(-18.5, lo, r1)]
    tl0, tl1, tr0, tr1 = V(-18.5, e0, r0), V(-18.5, e0, r1), V(18.5, e0, r0), V(18.5, e0, r1)
    fl0, fl1, fr0, fr1, c0, c1 = V(-13, e1, r0), V(-13, e1, r2), V(13, e1, r0), V(13, e1, r2), V(0, e2, r0), V(0, e2, r2)
    polys = [under, [under[4], under[3], fr1, c1, fl1], [under[3], under[2], tr1, fr1], [under[5], under[4], fl1, tl1],
             [under[2], under[1], tr0, tr1], [under[0], under[5], tl1, tl0], [under[1], under[0], tl0, fl0, c0, fr0, tr0],
             [fr0, tr0, tr1, fr1], [c0, fr0, fr1, c1], [fl0, c0, c1, fl1], [tl0, fl0, fl1, tl1]]
    lamps = [("south", "lens", (-5.5, e2 - 6, 0), (5.5, e2, 0))] + [("south", "board", (side * 6.2, e2 - 5.5, 0), (side * 12.6, e2 - 1.7, 0)) for side in (-1, 1)]
    solid("light_housing_rear", cab, "steel", polys, decals=lamps)
    LIGHTS.append(dict(name="headlight_rear", at=[0, e2 - 3, r2], facing="+z", size=[8, 4]))
    across = [a / 32.6 for a, _ in arch] + [-a / 32.6 for a, _ in arch[-2::-1]]
    thin, widths = V(0, 1.2, 0), [32.6, 27, 19, 10, 4.5]
    for end, e, reach in ((-1, "front", 9), (1, "rear", 6)):
        wall = CAB[0] if end < 0 else CAB[1]
        top = [[V(f * w, arch_at(f * w), wall + end * reach * (1 - (w / 32.6) ** 2)) for f in across] for w in widths]
        polys, hints = [], []
        for k in range(len(widths) - 1):
            for j in range(len(across) - 1):
                quad = [top[k][j], top[k][j + 1], top[k + 1][j + 1], top[k + 1][j]]
                polys += [quad, [q - thin for q in quad]]
                hints += [V(0, 1, 0), V(0, -1, 0)]
            # The sheet's edge along the curve, each side.
            for j, side in ((0, 1), (len(across) - 1, -1)):
                polys.append([top[k][j], top[k + 1][j], top[k + 1][j] - thin, top[k][j] - thin])
                hints.append(V(side, 0, end * 0.3))
        # And across its tip.
        mid = len(across) // 2
        for j0, j1 in ((0, mid), (mid, len(across) - 1)):
            row = top[-1][j0:j1 + 1]
            polys.append(row + [q - thin for q in reversed(row)])
            hints.append(V(0, 0, end))
        solid(f"cab_roof_{e}", cab, "steel", polys, hints=hints)
    front = CAB[0] - 9
    # One amber beacon on the roof's ridge, towards the front.
    box("beacon", cab, "amber", -1.2, 1.2, CAB_TOP - 0.3, CAB_TOP + 2.4, CAB[0] + 6, CAB[0] + 8.4)
    LIGHTS.append(dict(name="beacon", at=[0, CAB_TOP + 2.4, CAB[0] + 7.2], facing="+y", size=[2, 2]))
    for side in (-1, 1):
        s = "l" if side < 0 else "r"
        # The sunshade over the sliding windows: a sheet sloping out and down from the eave, narrower at its outer edge
        # so both its ends slant.
        shade = [V(side * HALF, CAB_EAVE, 79), V(side * HALF, CAB_EAVE, 110), V(side * (HALF + 9), 83.5, 104.5), V(side * (HALF + 9), 83.5, 84.5)]
        under = [q - V(0, 0.8, 0) for q in shade]
        solid(f"sunshade_{s}", cab, "steel", [shade, under] + [[shade[k], shade[(k + 1) % 4], under[(k + 1) % 4], under[k]] for k in range(4)])
        # The box each side of the door steps, measured off the second reference model: 15 px out from the cab, its
        # top level for 10 px and then bevelled down to its back, and its outer back corner cut away on a slant from
        # the body's side at the bevel's start (the same slant the sill's corner and the sheet behind the step well
        # stand on, so the way up from the well is clear). White stripes across its back and its slanted face. On
        # its top the sand filler's cap.
        xi, xo, z0, zb, z1 = side * 6.3, side * HALF, CAB[1], CUT[1], WELL[1][0]
        xc = side * CUT_X
        low = [V(xi, DECK, z0), V(xo, DECK, z0), V(xo, DECK, zb), V(xc, DECK, z1), V(xi, DECK, z1)]
        top = [V(xi, APRON, z0), V(xo, APRON, z0), V(xo, APRON, zb), V(xi, APRON, zb)]
        edge = [V(xc, APRON_EDGE, z1), V(xi, APRON_EDGE, z1)]
        polys = [low, top, [low[0], low[1], top[1], top[0]], [low[1], low[2], top[2], top[1]],
                 [low[2], low[3], edge[0], top[2]],                 # 4: the slanted corner
                 [top[3], top[2], edge[0], edge[1]],                # 5: the bevel
                 [low[4], low[3], edge[0], edge[1]], [low[0], low[4], edge[1], top[3], top[0]]]
        stripes = [("south", "stripes", (xi, DECK, 0), (xc, APRON_EDGE, 0)), ("side4", "stripes", (xc, DECK, z1), (xo, APRON, zb))]
        solid(f"apron_{s}", cab, "body", polys, decals=stripes)
        cylinder(f"sand_filler_{s}", cab, "steel", "y", (side * 27, APRON, CAB[1] + 4.5), 1, 1.8, caps=(None, "plain"))
        # The rear door's handrail each side (second reference model): off the wall high beside the door, slanting
        # down to the box's back, down past the bevel and in to the box's back face under it.
        grab = [(z0, 71.5), (z0 + 3, 71.5), (z1 - 0.5, 59.5), (z1 + 1, 48), (z1 - 0.2, 45.6)]
        pipe(f"door_grab_{s}", cab, "white", grab, "zy", *sorted((side * 7.8, side * 8.8)))
    # Up to the door between the boxes: three open treads on the slant (second reference model), the lowest standing
    # out past the boxes' backs over the platform.
    for i, (top, near, far) in enumerate(((39, 10, 17), (45, 6, 13), (CAB_FLOOR, 0, 9.5))):
        box(f"door_step_{i}", cab, "steel", -6.3, 6.3, top - 1.2, top, CAB[1] + near, CAB[1] + far)

    # Handrails, 1 px pipe with its corners cut: the body's colour, white where they come down to the steps. Along
    # each walkway: a grab up from the front step well, the rail on stanchions off the sill, and on the left its rise
    # over the cab steps to the cab's corner. At the back, beside each step well, the grab off the box's top. Across
    # each end, behind the end plate and each side of the middle: two posts and the rail between them, a grab
    # sweeping out from the outer post and down outside the end plate's edge to its side, and a chain across the gap.
    for side in (-1, 1):
        s = "l" if side < 0 else "r"
        x = sorted((side * HALF, side * (HALF + 1)))
        zf = -(CUT[-1] - 1.25)
        pipe(f"well_grab_front_{s}", rails, "white", [(zf, 12), (zf, RAIL_Y - 1.5), (zf + 2, RAIL_Y + 0.5), (zf + 4.25, RAIL_Y + 0.5)], "zy", *x)
        # On the left the rail rises over the cab steps (from just past the last stanchion, steeply, to a short level
        # end on the cab's corner at the foot of the windows); on the right, where there are neither steps nor a
        # door, it runs straight on to the cab.
        rise = [(CAB[0] - 17.5, RAIL_Y + 0.5), (CAB[0] - 3.2, BAND), (CAB[0], BAND)] if side < 0 else [(CAB[0], RAIL_Y + 0.5)]
        pipe(f"handrail_{s}", rails, "body", [(zf + 4.25, RAIL_Y + 0.5)] + rise, "zy", *x)
        for i, z in enumerate((-115, -90, -65, -40, -15, 10, 35, 54 if side < 0 else 60)):
            box(f"stanchion_{s}{i}", rails, "body", *x, DECK - 3, RAIL_Y, z - 0.5, z + 0.5)
        # The grab beside the rear steps (second reference model, and white on BN 1004): up off the box's top by its
        # outer back corner, back over the corner, then out and down across the slanted face to the body's side and
        # down past the sill beside the well, its foot tied back to the sheet behind the well.
        zb, z1 = CUT[1], WELL[1][0]
        pipe(f"step_grab_top_{s}", rails, "white", [(zb - 1.5, APRON), (zb - 1.5, APRON + 3.5), (z1 - 1.5, APRON + 3.5)], "zy", *sorted((side * 22.5, side * 23.5)))
        down = [(22.5, APRON + 3.5), (24, APRON + 3.5), (HALF, DECK + 1), (HALF, 21)]
        pipe(f"step_grab_{s}", rails, "white", [(side * a, b) for a, b in down], "xy", z1 - 1.5, z1 - 0.5)
        box(f"step_grab_foot_{s}", rails, "white", *sorted((side * (HALF - 0.5), side * (HALF + 0.5))), 21, 22, zb + 0.2, z1 - 1.5)
        for end, e in ((-1, "front"), (1, "rear")):
            z = sorted((end * END[end], end * (END[end] + 1)))
            inner = [(7.5, DECK), (7.5, RAIL_Y - 1), (9, RAIL_Y + 0.5), (19.5, RAIL_Y + 0.5)]
            grab = [(19.5, RAIL_Y + 0.5), (21.5, RAIL_Y + 0.5), (23.5, RAIL_Y - 1), (29.5, DECK + 1), (29.5, 19.5), (28.5, 18.5), (26, 18.5)]
            pipe(f"end_rail_{e}_{s}", rails, "body", [(side * a, b) for a, b in inner], "xy", *z)
            box(f"end_post_{e}_{s}", rails, "body", *sorted((side * 19, side * 20)), DECK, RAIL_Y, *z)
            pipe(f"end_grab_{e}_{s}", rails, "white", [(side * a, b) for a, b in grab], "xy", *z)
    for end, e in ((-1, "front"), (1, "rear")):
        box(f"end_chain_{e}", rails, "gen", -7, 7, RAIL_Y - 5, RAIL_Y - 4, *sorted((end * END[end], end * (END[end] + 1))))

    PIVOTS["truck_front"], PIVOTS["truck_rear"] = (0, 21, -BOLSTER_Z), (0, 21, BOLSTER_Z)
    truck("truck_front", -BOLSTER_Z)
    truck("truck_rear", BOLSTER_Z)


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
                elif kind in ("window", "window:square"):
                    if kind == "window" and b - a >= 4 and d - c >= 4 and x in (a, b - 1) and y in (c, d - 1):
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
                pivots={k: list(v) for k, v in PIVOTS.items()}, doors=DOORS, levers=LEVERS, seat=[CHAIR[0], SEAT, CHAIR[1]], cab_floor=CAB_FLOOR, coupler=dict(pulling_faces_z=[-END[-1] - COUPLER_REACH, END[1] + COUPLER_REACH], centre_height=COUPLER_Y, pivots_z=[-END[-1], END[1]]), deck_height=DECK, lights=LIGHTS,
                faces=sum(len(e["faces"]) for e in ELEMENTS), elements=len(ELEMENTS))
    json.dump(spec, open(f"{OUT}/mp15dc.json", "w"), indent=2)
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
            flat(*sorted((side * a, side * b)), y0, y1, -176, 176, c)
    for z in range(-174, 175, 12):
        flat(-24, 24, -5, -3.1, z - 2, z + 2, 0x4A3520)
    flat(-48, 72, -6, -5, -176, 176, 0x5E7F45)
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

    # The coupler by itself, for other stock: looking out along -z from its pivot (where the shank leaves the
    # striker) at the origin, its centre line at y 0.
    NAME, PIVOTS = "coupler", {}
    del ELEMENTS[:]
    coupler("coupler", 0, -1, 0)
    sheet, grain, regions = make_sheet()
    sheet.save(f"{OUT}/{NAME}.png")
    write_obj(sheet.size)
    write_bbmodel(sheet, sheet.size)
    json.dump(dict(units="px, 16 per block", origin="where the shank leaves the striker, on the coupler's centre line; it looks out along -z",
                   pulling_face_z=-COUPLER_REACH, centre_height_above_rail=COUPLER_Y, knuckle_side="+x (the right, seen from behind it)",
                   other_end="the same model turned 180 degrees about y", texture=list(sheet.size), mm_per_px=round(MM_PER_PX, 3)),
              open(f"{OUT}/{NAME}.json", "w"), indent=2)
    if "--no-previews" not in sys.argv:
        render("coupler_quarter", sheet, 215, 28, scale=40, context=False)
        render("coupler_top", sheet, 180, 89.9, scale=40, context=False)
        render("coupler_side", sheet, 270, 0, scale=40, context=False)
