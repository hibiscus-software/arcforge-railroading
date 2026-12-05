#!/usr/bin/env python3
# Copyright (c) 2026 Zagdrath
# SPDX-License-Identifier: MIT
#
# Builds the EMD GP38-2 locomotive model for Arcforge: Railroading and paints its sheet.
#
#   python3 tools/gp38-2_model_gen.py [out_dir]
#
# Writes gp38-2.bbmodel (Blockbench, generic model, texture embedded), gp38-2.obj + gp38-2.mtl, gp38-2.png (the sheet),
# gp38-2.json (pivots, doors, handles, lights and sizes for the entity code) and preview_*.png. Shares its framework,
# its trucks, its coupler and its cab's fittings with the MP15DC's generator. The railroad's name and emblem are laid on
# from tools/gp38-2_lettering.png, which holds them as they were painted by hand.
#
# Scale: the track's rail heads are 4 px wide with centres 34 px apart (TrackMesher), so 30 px between their inner
# faces is standard gauge, 1435 mm: 1 px = 47.83 mm, 1 block = 0.765 m. Everything is the real locomotive at that scale,
# snapped to whole px where it reads better.
#
# Model frame, px (16 px = 1 block): x across the track (0 = track centre), y up (0 = the top of the rail head, which
# is 5 px above the track block's floor), z along the track (0 = the middle between the trucks; the short hood, the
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
from pathlib import Path

import numpy as np
from PIL import Image

OUT = sys.argv[1] if len(sys.argv) > 1 else "."
NAME = "gp38-2"
MM_PER_PX = 1435.0 / 30.0

# ---------------------------------------------------------------------------------------------------------------------
# Materials: a ramp (luminance, colour) blended between stops, the grain's four field tones, the plate edges (lit,
# dark, seam) and the seven tones of a round part's ramp. The first two are Arcforge's machine and generator steels.
STEEL = [(24, 0x16181B), (47, 0x2B2F34), (60, 0x383C42), (68, 0x40454C), (75, 0x474C53), (92, 0x575D65), (120, 0x727982), (156, 0x959DA6)]
GEN = [(47, 0x2E3338), (67, 0x3E444B), (83, 0x4E545C), (105, 0x646A72), (131, 0x7E848C), (160, 0x9AA0A8)]
RED = [(30, 0x3A0E0B), (45, 0x5A1612), (70, 0x8E231C), (117, 0xE5483C), (165, 0xFF8577)]
ORANGE = [(45, 0x57200A), (75, 0x8A3714), (105, 0xB84F1E), (130, 0xD9662B), (160, 0xF08A4A), (195, 0xFBB98A)]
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
BRIGHT = [(60, 0x4A5058), (100, 0x767D86), (140, 0xA2A9B2), (180, 0xC8CED6), (215, 0xE6EAEE)]
BRASS = [(40, 0x2E2208), (70, 0x5E4716), (105, 0x8F6E28), (135, 0xB48E3A), (165, 0xD2AE58), (200, 0xECD08A)]
YELLOW = [(40, 0x2E2206), (70, 0x5A420C), (120, 0x9E7A16), (150, 0xC2961C), (172, 0xE0B020), (200, 0xF2CC54)]
BLACK = [(20, 0x141414), (26, 0x1A1A1A), (40, 0x282828), (60, 0x3C3C3C)]
MATS = {
    "steel": dict(ramp=STEEL, field=[63, 66, 69, 72], edges=(84, 54, 37), round=[50, 57, 64, 71, 78, 85, 92]),
    "shade": dict(ramp=STEEL, field=[40, 43, 46, 49], edges=(56, 34, 27), round=[32, 36, 40, 44, 48, 52, 56]),
    "red": dict(ramp=RED, field=[104, 108, 112, 116], edges=(136, 84, 62), round=[80, 88, 96, 104, 112, 120, 128]),
    "gen": dict(ramp=GEN, field=[79, 82, 85, 88], edges=(100, 70, 54), round=[70, 78, 86, 94, 102, 110, 118]),
    # The body's enamels, laid out as Arcforge lays out a colour: the orange, and a neutral black with range enough
    # for plate edges and seams to read in it.
    "orange": dict(ramp=ORANGE, field=[122, 126, 130, 134], edges=(152, 100, 78), round=[96, 104, 112, 120, 128, 136, 144]),
    "black": dict(ramp=ENAMEL, field=[45, 47, 49, 51], edges=(66, 36, 24), round=[30, 36, 42, 48, 55, 62, 70]),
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
# The railroad's name and its emblem, painted by hand on the sheet this generator first made and kept from it: each
# patch's place in tools/gp38-2_lettering.png (left, top, width, height; its clear texels are left as the generator
# paints them, which is all the ground round the letters and the emblem), the face of its part it's on, and two
# opposite corners of where it goes on the model.
ART_SHEET = np.array(Image.open(Path(__file__).with_name("gp38-2_lettering.png")).convert("RGBA"))
ART = {
    "hood_east_0": dict(at=(1, 1, 90, 19), face="east", corners=((19.0, 63.5, 105.0), (19.0, 44.5, 15.0))),
    "hood_west_0": dict(at=(1, 21, 90, 19), face="west", corners=((-19.0, 63.5, 15.0), (-19.0, 44.5, 105.0))),
    "cab_east_0": dict(at=(1, 41, 18, 13), face="east", corners=((32.0, 62.5, -97.0), (32.0, 49.5, -115.0))),
    "cab_west_0": dict(at=(1, 55, 19, 13), face="west", corners=((-32.0, 62.5, -116.0), (-32.0, 49.5, -97.0))),
    "short_hood_side1_0": dict(at=(1, 69, 19, 31), face="side1", corners=((-3.0, 65.5, -170.0), (-19.56, 34.5, -160.685))),
    "short_hood_north_0": dict(at=(1, 101, 6, 13), face="north", corners=((3.0, 60.5, -170.0), (-3.0, 47.5, -170.0))),
    "short_hood_side3_0": dict(at=(1, 115, 16, 31), face="side3", corners=((16.385, 65.5, -162.471), (2.44, 34.5, -170.315))),
}
lettering = lambda key: (ART[key]["face"], "art:" + key) + ART[key]["corners"]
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
# four-cornered face that isn't flat is laid as two triangles of bare grain. `along` (see planar) is for all its faces,
# or as {tag: along} for those named.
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
            face = planar(part, n, (mats or {}).get(tag, mat), tag, along=along.get(tag) if isinstance(along, dict) else along)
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


# A face from its corners and their texels, turned round together if need be so the corners run anticlockwise seen
# from the way it looks.
def facing(verts, uvl, n, region, tag):
    area = sum((np.cross(verts[i], verts[(i + 1) % len(verts)]) for i in range(len(verts))), V(0, 0, 0))
    if np.dot(area, n) < 0:
        verts, uvl = verts[::-1], uvl[::-1]
    return Face(list(verts), n / np.linalg.norm(n), region, list(uvl), tag)


# A ring about an upright through x, z: `sides` straight lengths, r0 to r1 across (to their flats, which look square
# along and across the locomotive) and y0 to y1 high, shut all round. Its outside and its inside are each one unrolled
# strip of the sheet; its top shows its own part of `lid`, a square region as big as a disc of radius `reach` (to its
# corners) that everything level with a fan's mouth is painted in, as it's seen from above.
def ring(name, group, mat, x, z, r0, r1, y0, y1, lid, reach, sides, inner_mat=None):
    def corner(r, i, y):
        turn = math.pi / sides + 2 * math.pi * i / sides
        return V(x + r / math.cos(math.pi / sides) * math.cos(turn), y, z + r / math.cos(math.pi / sides) * math.sin(turn))

    wide0, wide1, high = 2 * r0 * math.tan(math.pi / sides), 2 * r1 * math.tan(math.pi / sides), y1 - y0
    outside = Region(sides * wide1, high, mat, "round", facet=wide1, band=True)
    inside = Region(sides * wide0, high, inner_mat or mat, "round", facet=wide0, band=True)
    under = Region(sides * wide1, r1 - r0, mat, "round", facet=wide1, band=True)
    seen = lambda p: (reach + p[0] - x, reach + p[2] - z)
    faces = []
    for i in range(sides):
        out = V(math.cos(2 * math.pi * (i + 1) / sides), 0, math.sin(2 * math.pi * (i + 1) / sides))
        strip = lambda wide, tall: [(i * wide, 0), ((i + 1) * wide, 0), ((i + 1) * wide, tall), (i * wide, tall)]
        wall = lambda r: [corner(r, i, y1), corner(r, i + 1, y1), corner(r, i + 1, y0), corner(r, i, y0)]
        flat = lambda y: [corner(r1, i, y), corner(r1, i + 1, y), corner(r0, i + 1, y), corner(r0, i, y)]
        faces.append(facing(wall(r1), strip(wide1, high), out, outside, "side"))
        faces.append(facing(wall(r0), strip(wide0, high), -out, inside, "inside"))
        faces.append(facing(flat(y1), [seen(p) for p in flat(y1)], V(0, 1, 0), lid, "up"))
        faces.append(facing(flat(y0), strip(wide1, r1 - r0), V(0, -1, 0), under, "down"))
    element(name, group, "mesh", faces, None)


# A roof fan, about an upright through x, z. The shroud, a ring standing from `foot` to `top`, `radius` to its outside.
# Over its mouth a guard to be seen through: a bar across each way and two rings, level with the shroud's top. In it a
# dark floor, at `floor`. And between the floor and the guard the rotor: a hub and FAN_BLADES blades, each a flat sheet
# set at a pitch, wider at its tip than at the hub. The rotor is a group of its own, fan_<name>, which the entity code
# spins about the upright through its hub while the engine runs: it's the same every 1/FAN_BLADES of a turn, and as it
# stands its blades are between the guard's bars. What the definition is given for it goes in FAN_PIVOTS.
FAN_SIDES = 16                  # the shroud's and the guard's rings, in straight lengths
FAN_WALL = 1.5                  # the shroud, through
FAN_GUARD = 0.6                 # the guard's bars, deep (they're 1 px wide)
FAN_RINGS = (0.36, 0.7)         # the guard's rings, as shares of the mouth's radius, each FAN_RING wide
FAN_RING = 0.8
FAN_HUB = 2.2                   # the hub's radius
FAN_BLADES = 8
FAN_BLADE = 0.55                # how much of the circle the blades fill, the rest being the gaps between them
FAN_PIVOTS = []


def fan(name, group, mat, x, z, foot, floor, top, radius, lid_mat=None, bar_mat=None):
    mouth, reach = radius - FAN_WALL, radius / math.cos(math.pi / FAN_SIDES)
    lid = Region(2 * reach, 2 * reach, lid_mat or mat, "cap", style="guard", radius=radius)
    ring(f"shroud_{name}", group, mat, x, z, mouth, radius, foot, top, lid, reach, FAN_SIDES, inner_mat="shade")
    # The floor, a sheet: all of it dark.
    well = Region(2 * mouth / math.cos(math.pi / FAN_SIDES), 2 * mouth / math.cos(math.pi / FAN_SIDES), "shade", "cap", style="well", radius=mouth)
    rim = [V(x + mouth / math.cos(math.pi / FAN_SIDES) * math.cos(math.pi / FAN_SIDES + 2 * math.pi * i / FAN_SIDES), floor,
             z + mouth / math.cos(math.pi / FAN_SIDES) * math.sin(math.pi / FAN_SIDES + 2 * math.pi * i / FAN_SIDES)) for i in range(FAN_SIDES)]
    on_well = lambda p: (well.w / 2 + p[0] - x, well.h / 2 + p[2] - z)
    centre = V(x, floor, z)
    sheet = [[centre, rim[i], rim[(i + 1) % FAN_SIDES]] for i in range(FAN_SIDES)]
    element(f"well_{name}", group, "mesh", [facing(tri, [on_well(p) for p in tri], V(0, 1, 0), well, "up") for tri in sheet], None)
    # The guard: the bar across the locomotive whole, the one along it in two lengths either side of that; the rings a
    # little under the bars' tops, so no two faces lie in one plane.
    bars = bar_mat or lid_mat or mat
    box(f"guard_{name}_across", group, bars, x - mouth - 0.3, x + mouth + 0.3, top - FAN_GUARD, top, z - 0.5, z + 0.5)
    for i, end in enumerate((-1, 1)):
        box(f"guard_{name}_along_{i}", group, bars, x - 0.5, x + 0.5, top - FAN_GUARD, top, *sorted((z + end * 0.5, z + end * (mouth + 0.3))))
    for i, share in enumerate(FAN_RINGS):
        ring(f"guard_{name}_ring_{i}", group, bars, x, z, mouth * share - FAN_RING / 2, mouth * share + FAN_RING / 2, top - FAN_GUARD, top - 0.15, lid, reach, FAN_SIDES)
    # The rotor. Each blade lies in the plane through its own middle line (out from the hub) and a line across it that
    # rises from its trailing edge to its leading one, so it's flat; and they all show the same part of the sheet.
    rotor = f"fan_{name}"
    PIVOTS[rotor] = (x, floor, z)
    low, high = floor + 0.5, top - FAN_GUARD - 0.5
    cylinder("hub", rotor, "gen", "y", (x, floor, z), top - FAN_GUARD - 0.2 - floor, FAN_HUB, 8, caps=(None, "plain"))
    r0, r1 = FAN_HUB * 0.9, mouth - 0.7
    half = lambda r: FAN_BLADE * math.pi * r / FAN_BLADES       # half a blade's width at a radius, seen from above
    pitch = (high - low) / 2 / half(r1)                         # what it rises for each px across
    slant = math.hypot(1, pitch)
    span, wide, neck = r1 - r0, 2 * half(r1) * slant, half(r0) * slant
    region = Region(span, wide, "gen", "plate")
    faces = []
    for i in range(FAN_BLADES):
        turn = 2 * math.pi * (i + 0.5) / FAN_BLADES
        out, across = V(math.cos(turn), 0, math.sin(turn)), V(-math.sin(turn), pitch, math.cos(turn))
        at = lambda r, side: V(x, (low + high) / 2, z) + out * r + across * side * half(r)
        n = np.cross(across, out)
        blade = [at(r0, -1), at(r1, -1), at(r1, 1), at(r0, 1)]
        texels = [(0, wide / 2 - neck), (span, 0), (span, wide), (0, wide / 2 + neck)]
        faces.append(facing(blade, texels, n, region, "blade"))
    element("blades", rotor, "mesh", faces, None)
    FAN_PIVOTS.append(dict(group=rotor, pivot=[x, z]))


# ---------------------------------------------------------------------------------------------------------------------
# The locomotive: an EMD GP38-2. Sizes in px. Laid out from a reference model (a GP38-2 as an .obj in metres: 20.906
# px per metre), with a second model (a .glb) to check it against, and set to the builder's figures where they are
# published (but for its length: each end platform is 2 px longer than the real one's, 59 ft 10 in over the couplers'
# pulling faces for EMD's 59 ft 2 in, so that a player can walk across it past the hood's end): 34 ft between bolster centres, 9 ft truck wheelbase, 40 in
# wheels, 10 ft over the cab's sheeting, 15 ft 4 in to the top of the fans.
# The front is the short hood, at -z. From the front: the pilot and end platform; the short hood, peaked in plan, a
# battery box each side of it on the walkway; the cab, its roof flat on top and slanted down to the eaves, the
# number boards in a housing over the windshields with the twin headlight between them, a door in its front wall on
# the left and one in its back wall on the right, a room inside with the engineer's chair on the right and the control
# stand beside it; and the long hood: the engine air intake behind the cab under a
# raised hatch, the engine room doors, the dynamic brake blister with its fan between the two exhaust stacks, the
# radiators and their two fans, and the peaked end with the rear headlight over its number boards. Along the left
# walkway a raised duct from the cab to the radiators, the handrail higher over it.
# It is Milwaukee Road 363 (one of Nos. 356 to 365, the ones built with dynamic brakes), painted after a picture of
# that engine: orange from the sill up to the foot of the cab's side windows, all round, and black above it; black
# roof, underframe, trucks and handrails, the grabs beside the steps white; the road number in white high on the
# long hood's sides and on the number boards. Where that engine differs from the reference model it wins: the
# headlight between the front number boards and none in the short hood, a class light on each slanted face of both
# ends, a beacon on the cab roof, no ditch lights, a snow plow under each pilot, the short 1,700 gal fuel tank, a
# rail across each end in place of a chain, tall cab side windows with no sunshade over them, and the doors along
# the long hood (ten tall ones of one width, eight shorter ones under the radiator screen). The railroad's name and its
# emblem were painted on by hand, over the blank white this generator leaves where they go (a box for each of the
# name's two lines on the long hood's sides and across the short hood's front, and under each cab side window a plate
# set at a slant for the emblem), and are laid on again from that painting.
RAIL_HEAD = (15, 19)            # a rail head, across from the track centre: the wheel tread sits on exactly this
WHEEL_R = 10.625                # 40 in wheels
BOLSTER_Z = 108.5               # 34 ft between bolster centres
AXLE_Z = 28.5                   # 9 ft truck wheelbase
HALF = 32.5                     # half the width over the sills
CAB_W = 32                      # half the cab's width: 10 ft over its sheeting
HOOD_W = 19                     # half the hoods' width
DECK = 34.5                     # the walkway, 1.65 m above the rail
SLAB = 31.5                     # the walkway slab's underside (its edge is the sill)
SILL = 25.5                     # the centre sill's underside
END = {-1: 177.5, 1: 177.5}     # the pilot plates' faces, where the couplers' shanks come out: 2 px further out each than the real one's, for room on the end platforms
CUT = 160                       # out from the middle, where the sill's corner starts to slant in
WELL = 167                      # and where the slant ends, at the end platform's edge: the step wells are 9.5 px from there to the pilot plate, room for a player to climb them
CUT_X = 21                      # half the end platform's width
PEAK = 6                        # how far each hood's end comes to a peak, out past its corners: 9.5 px short of the front end rail and 10.5 of the rear, room to walk across
NOSE = (-161, -127)             # the short hood's sides, front corner to cab; its peak is PEAK further out
NOSE_TOP = 70.5
CAB = (-127, -85)
CAB_FLOOR = 49.5
CAB_EAVE = 82.5
ROOF = 94                       # the hoods' and the cab's roof, 14 ft 9 in
ROUND = 3.5                     # the long hood's top edges are rounded to this radius, in three flats
ROOF_W = 18.5                   # half the flat of the cab's roof
HOOD = (-85, 160)               # the long hood, cab to its end's corners; its peak is PEAK further out
LINE = 65.5                     # the orange comes up to here all round (the foot of the cab's side windows): black above
TANK = (-15, 40)                # the fuel tank, 1,700 gal: behind the middle
DUCT = 41                       # the top of the duct along the left walkway
DUCT_END = 96                   # where it ends
RAIL_Y = 54.5                   # handrails, 0.96 m over the walkway
RAIL_DUCT = 60                  # the left one over the duct
RAIL_CAB = 69                   # and where they meet the cab
FANS = (("dynamic_brake", 20), ("radiator_0", 110), ("radiator_1", 140))     # the dynamic brake's fan and the two radiator fans, along the roof
FAN_R = 12.5                    # a fan's shroud, to its outside: 48 in fans
FAN_TOP = 98                    # 15 ft 4 in
COUPLER_Y = 18.3                # the coupler's centre line, 34 1/2 in above the rail
COUPLER_REACH = 13              # from a pilot plate's face to the coupler's pulling face
ROAD_NUMBER = "363"
SEAT = 63                       # the top of the engineer's seat, where they sit: their eyes are level with the windshields' middle
CHAIR = (24, -107)              # its post, across and along
STAND = (0, 11, -125, -104)     # the control stand's foot on the cab floor: across, and along from the front wall back
CONTROLLER = 14                 # how much of the stand's length, from its front end back, is the controller: the tall box is the rest
HANDLE_SWING = 38               # how far the brake's and the throttle's handles swing either side of square to the controller's face, in degrees
REVERSER_SWING = 30             # and the reverser's, whose plate is narrower
HORN_SWING = 35                 # how far round the horn's handle is pulled to sound it
BELL_PUSH = 1                   # how far in the bell's knob is pushed

PIVOTS = {}
LIGHTS = []
# The cab's doors (the group each is, where it's hinged across and along, and how far it swings, in degrees), the
# control stand's handles (see build) and the mouths of the exhaust stacks, for the entity code.
DOORS = {}
LEVERS = {}
EXHAUSTS = []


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
        # The step hung on the truck's middle (as on the MP15DC's trucks): a strap down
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


# A hood's peaked end, or the whole short hood: walls up from the plan `foot` (its corners x, z), and over them the
# top edge rounded to `radius` in three flats, each a ring further in, up to the flat top. `flat` says which of the
# plan's edges stand against something and are not rounded. Faces: the walls in the order of the plan's edges, then
# the rings over them. With `along`, the rings' flats over the plan's edges that run that way are laid as a roof's
# faces are (see planar), so both sides of the top count their texels from the same end as the top does; the walls
# are not, each being a sheet read from outside.
def peaked(name, group, mat, foot, flat, y0, top, radius, along=None, **kw):
    k = len(foot)
    rings = []
    for step in range(4):
        turn = math.radians(30 * step)
        plan = inset(foot, [0 if flat[i] else radius * (1 - math.cos(turn)) for i in range(k)])
        rings.append([V(a, top - radius + radius * math.sin(turn), b) for a, b in plan])
    low = [V(a, y0, b) for a, b in foot]
    polys = [[low[i], low[(i + 1) % k], rings[0][(i + 1) % k], rings[0][i]] for i in range(k)]
    for under, over in zip(rings, rings[1:]):
        polys += [[under[i], under[(i + 1) % k], over[(i + 1) % k], over[i]] for i in range(k)]
    runs = [i for i in range(k) if along is not None and abs((foot[(i + 1) % k][0] - foot[i][0]) * along[2] - (foot[(i + 1) % k][1] - foot[i][1]) * along[0]) < 1e-9]
    solid(name, group, mat, polys + [rings[-1], low], along={f"side{k * step + i}": along for step in (1, 2, 3) for i in runs}, **kw)
    # The rounding and the top are one surface: no plate's edge is drawn along the flats that make the curve.
    for face in ELEMENTS[-1]["faces"]:
        if face.tag == "up" or face.tag.startswith("side") and int(face.tag[4:]) >= k:
            face.region.spec["edges"] = False


# A class light on a slanted face of a peaked end: a small housing standing off the face between x0 and x1 (the
# face's place along the locomotive given by `face_z`, `off` the way it looks in plan), a round lens in its front.
def class_light(name, group, mat, x0, x1, face_z, off, y0, y1):
    a, b = V(x0, face_z(x0)), V(x1, face_z(x1))
    p, q = a + off, b + off
    prism(name, group, mat, [tuple(a), tuple(b), tuple(q), tuple(p)], y0, y1, axis="y", decals=[("side2", "class", (p[0], y1, p[1]), (q[0], y0, q[1]))])
    LIGHTS.append(dict(name=name, at=[round(float(p[0] + q[0]) / 2, 2), (y0 + y1) / 2, round(float(p[1] + q[1]) / 2, 2)], facing="-z" if off[1] < 0 else "+z", size=[2, 2]))


def build():
    frame, hood, cab, nose, rails = "body/frame", "body/hood", "body/cab", "body/nose", "body/handrails"
    E, w1 = END[1], END[1] - 1
    slant = lambda a: WELL - (WELL - CUT) * (a - CUT_X) / (HALF - CUT_X) if a > CUT_X else WELL     # the slant's place along the locomotive, this far out

    # Underframe: the walkway slab (its edge the sill, orange) on the centre sill. Each end: the slab's corners cut back
    # on a slant to a narrow platform, the pilot plate across its end (lower corners cut back), and in each corner
    # a step well behind the plate: a sheet standing under the slant, and three treads from it to the plate, climbed
    # from the side, each higher and further in than the last. On the plate the lip over the coupler, the striker and
    # the coupler, and the coupler lift bars. Before it the snow plow, taken corner for corner from the second
    # reference model's (the first has none): a shallow V as wide as the locomotive, 2 px clear of the rail. Its lower
    # sheet is hollow-faced, in three folds from the toe (the prow 10.8 px ahead of the plate) up to a waist under the
    # coupler, each fold steeper than the one below; the lower outer corners are cut off, with a short ledge above the
    # cut. Over the waist an upper sheet each side of the coupler, leaning forward, its top edge rising from 16 px
    # beside the coupler to 19.4 at the outer end.
    box("deck", frame, "steel", -HALF, HALF, SLAB, DECK, -CUT, CUT, mats={"east": "orange", "west": "orange"})
    box("centre_sill", frame, "steel", -17.5, 17.5, SILL, SLAB, -w1, w1)
    for end, e in ((-1, "front"), (1, "rear")):
        z = lambda a, b: (min(end * a, end * b), max(end * a, end * b))
        face = "north" if end < 0 else "south"
        prism(f"deck_corners_{e}", frame, "steel", [(-CUT_X, end * WELL), (-HALF, end * CUT), (HALF, end * CUT), (CUT_X, end * WELL)], SLAB, DECK, axis="y",
              mats={"side0": "orange", "side2": "orange"})
        box(f"platform_{e}", frame, "steel", -CUT_X, CUT_X, SLAB, DECK, *z(WELL, w1))
        prism(f"pilot_{e}", frame, "steel", [(-27.5, 30), (-27.5, 9), (-22, 3.5), (22, 3.5), (27.5, 9), (27.5, 30)], *z(w1, E))
        box(f"pilot_top_{e}", frame, "steel", -23, 23, 30, DECK, *z(w1, E))
        if end < 0:
            # A ditch light each side of the coupler, on the plate's face.
            for side in (-1, 1):
                x0, x1 = sorted((side * 13.0, side * 17.6))
                box(f"ditch_light_{'l' if side < 0 else 'r'}", frame, "steel", x0, x1, 20.6, 25.2, -(END[-1] + 1.8), -END[-1],
                    decals=[("north", "lamp", (x0, 20.6, 0), (x1, 25.2, 0))])
                LIGHTS.append(dict(name=f"ditch_light_front_{'l' if side < 0 else 'r'}", at=[side * 15.3, 22.9, -(END[-1] + 1.8)], facing="-z", size=[4, 4]))
        prism(f"pilot_lip_{e}", frame, "steel", [(-19, end * E), (-17, end * (E + 3)), (17, end * (E + 3)), (19, end * E)], SLAB, DECK, axis="y")
        box(f"draft_gear_{e}", frame, "shade", -6, 6, 12.5, SILL, *z(156, w1))
        for side in (-1, 1):
            s = "l" if side < 0 else "r"
            x = lambda a, b: (min(side * a, side * b), max(side * a, side * b))
            sheet = [(side * CUT_X, end * WELL), (side * HALF, end * CUT), (side * HALF, end * (CUT - 1.5)), (side * CUT_X, end * (WELL - 1.5))]
            prism(f"well_sheet_{e}_{s}", frame, "steel", sheet, 6.5, SLAB, axis="y")
            box(f"well_sheet_inner_{e}_{s}", frame, "steel", *x(17.5, CUT_X), SILL, SLAB, *z(WELL - 1.5, WELL))
            for i, (top, inner, outer) in enumerate(((8.5, 25.5, 31.5), (17, 23, 27.5), (25.5, 21, 24.5))):
                plan = [(side * inner, end * slant(inner)), (side * outer, end * slant(outer)), (side * outer, end * w1), (side * inner, end * w1)]
                prism(f"step_{e}_{s}{i}", frame, "steel", plan, top - 1.3, top, axis="y")
            box(f"coupler_lift_{e}_{s}", frame, "steel", *x(5.5, 26), 26, 27, *z(E, E + 1))
        # The plow. Its folds: how high, and how far ahead of the plate at the middle; it sweeps back evenly to each
        # side, and the upper sheet leans forward. Then each band's half width at its bottom and its top.
        folds, sweep, lean = ((2, 10.8), (4.8, 8.0), (8.7, 5.6), (12.5, 4.8)), 4.2 / 31.4, 0.4
        bands = ((24.3, 28), (30.1, 30.7), (30.7, 31.4))
        fore = lambda b: float(np.interp(b, [f[0] for f in folds], [f[1] for f in folds]))
        low = lambda a, b, back=False: V(a, b, end * (E + (0 if back else fore(b) - sweep * abs(a))))
        high = lambda a, b, back=False: V(a, b, end * (E + (0 if back else folds[3][1] - sweep * abs(a) + lean * (b - 12.5))))
        polys, hints, faces = [], [], {}
        def add(poly, *hint, name=None):
            faces[name] = "side%d" % len(polys)
            polys.append(poly); hints.append(V(*hint))
        for (y0, _), (y1, _), (foot, head) in zip(folds, folds[1:], bands):
            for side in (-1, 1):
                add([low(0, y0), low(side * foot, y0), low(side * head, y1), low(0, y1)], 0, 0, end, name=(y1, side))
                add([low(side * foot, y0), low(side * head, y1), low(side * head, y1, True), low(side * foot, y0, True)], side, -0.3, 0)
            add([low(-foot, y0, True), low(foot, y0, True), low(head, y1, True), low(-head, y1, True)], 0, 0, -end)
        for side in (-1, 1):        # the ledge over the cut corner
            add([low(side * 28, 4.8), low(side * 30.1, 4.8), low(side * 30.1, 4.8, True), low(side * 28, 4.8, True)], 0, -1, 0)
        add([low(-24.3, 2), low(0, 2), low(24.3, 2), low(24.3, 2, True), low(-24.3, 2, True)], 0, -1, 0)
        add([low(-31.4, 12.5), low(0, 12.5), low(31.4, 12.5), low(31.4, 12.5, True), low(-31.4, 12.5, True)], 0, 1, 0)
        solid(f"plow_{e}", frame, "steel", polys, hints=hints)
        for side in (-1, 1):
            s = "l" if side < 0 else "r"
            front = [high(side * 6.9, 12.5), high(side * 31.4, 12.5), high(side * 31.4, 19.4), high(side * 6.9, 16.0)]
            rear = [V(q[0], q[1], end * E) for q in front]
            solid(f"plow_upper_{e}_{s}", frame, "steel", [front, rear] + [[front[k], front[(k + 1) % 4], rear[(k + 1) % 4], rear[k]] for k in range(4)])
        # The striker casting the coupler's shank comes out of, and the carrier under it.
        box(f"striker_{e}", frame, "steel", -5.5, 5.5, 13.5, 23.5, *z(E, E + 2.5), decals=[(face, "dot", (-3, 16, 0), (3, 20.6, 0))])
        box(f"coupler_carrier_{e}", frame, "steel", -4, 4, 12.5, 13.5, *z(E, E + 4))
        PIVOTS[f"coupler_{e}"] = (0, COUPLER_Y, end * E)
        coupler(f"coupler_{e}", end * E, end, COUPLER_Y)
    # Under it, between the trucks and behind the middle: the short fuel tank, wider than it is deep and round at
    # every corner, and an air reservoir along each side over its shoulder and on past its back. A red filler cap
    # each side at the tank's front shoulder, and the emergency fuel cut-off, red, under the sill above it.
    tank = [(-20, 4.5), (20, 4.5), (28, 8), (32, 14), (32, 18.5), (27, 22.5), (15, 26), (-15, 26), (-27, 22.5), (-32, 18.5), (-32, 14), (-28, 8)]
    prism("fuel_tank", frame, "steel", tank, *TANK)
    for side in (-1, 1):
        s = "l" if side < 0 else "r"
        along = lambda a, b: min(side * a, side * b)
        outer = lambda *caps: caps if side > 0 else caps[::-1]
        cylinder(f"air_reservoir_{s}", frame, "steel", "z", (side * 28.5, 27.5, -16), 80, 3.8)
        cylinder(f"fuel_filler_neck_{s}", frame, "steel", "x", (along(28, 31), 21.6, TANK[0] + 8), 3, 1.1, 6, caps=(None, None))
        cylinder(f"fuel_filler_cap_{s}", frame, "red", "x", (along(31, 32), 21.6, TANK[0] + 8), 1, 1.6, caps=outer("plain", "plain"))
        box(f"fuel_cutoff_{s}", frame, "red", *sorted((side * 30.5, side * HALF)), SLAB - 2.5, SLAB, TANK[0] + 2, TANK[0] + 4.5)
    # Over each truck's middle the centre plate the truck turns under, down from the centre sill to the truck's bolster
    # and the dips in its frames: round, and small enough that nothing standing higher on the truck can reach it
    # however far the truck swings.
    for end, e in ((-1, "front"), (1, "rear")):
        cylinder(f"centre_plate_{e}", frame, "shade", "y", (0, FRAME_TOP - FRAME_DIP, end * BOLSTER_Z), SILL - FRAME_TOP + FRAME_DIP, 23.4, 16)

    # The long hood: one section from the cab to its end's corners, its top edges rounded. Each side is one sheet,
    # orange up to the line and black above, with its doors marked on it: behind the cab a narrow door and two
    # panels one over the other under the air intake; ten engine room doors of one width, tall; then eight shorter
    # ones of one width under the radiator screen, nothing over them but the screen. A latch at the top and bottom
    # of every door. Over the doors the sheet is plain but for the panel the road number is on, between the dynamic
    # brake and the radiators, and the side of the box on the roof. Across the doors, the two blank boxes for the
    # name.
    tall, short = [(-38 + 10 * k, -28 + 10 * k) for k in range(10)], [(62 + 12 * k, 74 + 12 * k) for k in range(8)]
    walls = []
    for wall, a, b in (("east", -1, 0), ("west", 0, 1)):          # a door's panel takes in the seam it shares with the next one
        walls += [(wall, "coat:orange", (0, DECK, HOOD[0]), (0, LINE, HOOD[1]))]
        walls += [(wall, "panel", (0, 36.5, -76 + a), (0, 77.5, -66 + b)), (wall, "panel", (0, 36.5, -66 + a), (0, 49.5, -42 + b)), (wall, "panel", (0, 48.5, -66 + a), (0, 77.5, -42 + b))]
        walls += [(wall, "panel", (0, 36.5, z0 + a), (0, 81.5, z1 + b)) for z0, z1 in tall]
        walls += [(wall, "panel", (0, 36.5, z0 + a), (0, 73.5, z1 + b)) for z0, z1 in short]
        walls += [(wall, "panel", (0, 80.5, 50 + a), (0, ROOF - ROUND, 80 + b)), (wall, "panel", (0, 82.5, -42 + a), (0, ROOF - ROUND, -18 + b))]
        walls += [(wall, "latch", (0, y, z1 - 3), (0, y + 2, z1 - 2)) for z0, z1 in tall for y in (77.5, 38.5)]
        walls += [(wall, "latch", (0, y, z1 - 3), (0, y + 2, z1 - 2)) for z0, z1 in short for y in (69.5, 38.5)]
        walls += [(wall, "mesh", (0, 74.5, 97), (0, 89.5, 158)), (wall, "num:white:" + ROAD_NUMBER, (0, 82.5, 54), (0, 89.5, 71))]
        walls += [lettering(f"hood_{wall}_0")]       # the name, in two lines across the doors
    # Its end, peaked in plan, is one piece with it, so the rounding along the hood's top edges turns the corners
    # into the end's on a mitre and is one curve all round: the twin headlight in a pod on the peak, a number board on
    # each slanted face under it, and a class light on each at the line between the orange and the black.
    zr = lambda a: HOOD[1] + (HOOD_W - abs(a)) * PEAK / 16
    ends = [("south", "coat:orange", (-3, DECK, 0), (3, LINE, 0))]
    for side in (-1, 1):
        tag = "side1" if side < 0 else "side3"
        ends += [(tag, "coat:orange", (side * HOOD_W, DECK, zr(HOOD_W)), (side * 3, LINE, zr(3)))]
        ends += [(tag, "board_num:" + ROAD_NUMBER, (side * 16.5, 79.5, zr(16.5)), (side * 5.5, 72.5, zr(5.5)))]
    # Its top is cut into four plates, at the same places across the flat of it and the rounding each side (a face's
    # seam is the last texel before the cut): left to itself each face would cut its own length into four.
    lengthwise = V(0, 0, 1)
    cuts = {"z": [-23, 39, 101]}
    peaked("hood", hood, "black", [(-HOOD_W, HOOD[0]), (-HOOD_W, HOOD[1]), (-3, HOOD[1] + PEAK), (3, HOOD[1] + PEAK), (HOOD_W, HOOD[1]), (HOOD_W, HOOD[0])],
           [False] * 5 + [True], DECK, ROOF, ROUND, along=lengthwise, decals=walls + ends, splits={"up": cuts, "sides": cuts})
    for face in ELEMENTS[-1]["faces"]:
        face.region.spec["whole"] = face.tag in ("east", "west")       # the sides are not cut into plates: the doors do that
    box("headlight_rear", hood, "steel", -5, 5, 80.5, 85.5, HOOD[1] + PEAK - 1.5, HOOD[1] + PEAK + 1.5, decals=[("south", "lens", (-5, 80.5, 0), (5, 85.5, 0))])
    LIGHTS.append(dict(name="headlight_rear", at=[0, 83, HOOD[1] + PEAK + 1.5], facing="+z", size=[8, 4]))
    for side in (-1, 1):
        class_light(f"class_light_rear_{'l' if side < 0 else 'r'}", hood, "black", side * 13.6, side * 17.6, zr, V(side * PEAK, 16) / math.hypot(PEAK, 16), 63.25, 67.75)
    # The ladder up the left slanted face: six rungs, each a bar standing off the face on a leg at either end, in the
    # paint of the face behind it. One just under the number board and one just over it.
    off, along = V(-PEAK, 16) / math.hypot(PEAK, 16), V(16, PEAK) / math.hypot(PEAK, 16)
    a, b = V(-15, zr(15)), V(-8, zr(8))
    plan = lambda p, q, d0, d1: [tuple(p + off * d0), tuple(q + off * d0), tuple(q + off * d1), tuple(p + off * d1)]
    for i, y in enumerate((41.5, 50, 58.5, 70, 81, 88.5)):
        paint = "orange" if y < LINE else "black"
        prism(f"rung_{i}", hood, paint, plan(a + along, b - along, 1.2, 2.2), y, y + 1, axis="y")
        prism(f"rung_{i}_leg_0", hood, paint, plan(a, a + along, 0, 2.2), y, y + 1, axis="y")
        prism(f"rung_{i}_leg_1", hood, paint, plan(b - along, b, 0, 2.2), y, y + 1, axis="y")
    # Behind the cab: the engine air intake, a screened box high on each side, under a hatch standing off the roof,
    # its sides sloped in and its front sloped back; on the left the filter housing bulging out under the screen,
    # its top sloped back to the hood. Then a raised box on the roof as wide as the hood.
    for side in (-1, 1):
        s, wall = ("l", "west") if side < 0 else ("r", "east")
        box(f"air_intake_{s}", hood, "steel", *sorted((side * 17.5, side * 21)), 79, 92.5, -76, -44, decals=[(wall, "mesh", (0, 79, -76), (0, 92.5, -44))])
    prism("filter_housing", hood, "black", [(-18, DUCT), (-24, DUCT), (-24, 72), (-18, 79.2)], -72, -46, decals=[("west", "coat:orange", (0, DUCT, -72), (0, LINE, -46))])
    low = [V(-17, ROOF - 0.5, -76), V(17, ROOF - 0.5, -76), V(17, ROOF - 0.5, -44), V(-17, ROOF - 0.5, -44)]
    top = [V(-12, 97.5, -70), V(12, 97.5, -70), V(12, 97.5, -44), V(-12, 97.5, -44)]
    solid("intake_hatch", hood, "black", [low, top] + [[low[k], low[(k + 1) % 4], top[(k + 1) % 4], top[k]] for k in range(4)], along=lengthwise)
    box("roof_hatch", hood, "black", -HOOD_W, HOOD_W, ROOF - ROUND, 97, -42, -18)
    # The dynamic brake: a blister along each side of the roof, its underside sloped out from the hood's side and
    # screened, each end cut back on a slant to the hood; its fan between them, an exhaust stack before and behind.
    for side in (-1, 1):
        s = "l" if side < 0 else "r"
        at = lambda a, b, c: V(side * a, b, c)
        prism(f"brake_blister_{s}", hood, "black", [(side * 16.5, 79.25), (side * 24, 90.5), (side * 24, 94.5), (side * 16.5, 94.5)], -2, 40,
              decals=[("side0", "mesh", (side * 19.2, 83.6, 1), (side * 24, 90.5, 37))])
        for e, z0, z1 in (("front", -2, -20), ("rear", 40, 52)):
            n0, n1, n2, n3 = at(16.5, 79.25, z0), at(24, 90.5, z0), at(24, 94.5, z0), at(16.5, 94.5, z0)
            g1, g2 = at(16.5, 90.5, z1), at(16.5, 94.5, z1)
            solid(f"brake_blister_{e}_{s}", hood, "black", [[n1, n2, g2, g1], [n2, n3, g2], [n0, n3, g2, g1], [n0, n1, g1], [n0, n1, n2, n3]])
    for i, zc in enumerate((-5, 45)):
        box(f"exhaust_stack_{i}", hood, "steel", -4, 4, ROOF - 0.5, 97.5, zc - 2.5, zc + 2.5, decals=[("up", "dot", (-3, 0, zc - 1.5), (3, 0, zc + 1.5))])
        EXHAUSTS.append([0, 97.9, zc])
    # The fans, each standing on the roof: its shroud black, its rim and its guard bare steel, its floor just over the
    # roof's sheet.
    for name, zc in FANS:
        fan(name, hood, "black", 0, zc, ROOF - 0.5, ROOF + 0.2, FAN_TOP, FAN_R, lid_mat="steel")
    # The duct along the left walkway, from the cab to the radiators: the walkway is its top.
    box("duct", hood, "orange", -HALF, -HOOD_W, DECK, DUCT, HOOD[0], DUCT_END)

    # The cab, on its raised floor (the compartment under it, with its latches: the whole length of the cab on the
    # right, on the left only back from where the battery box, which runs on under the cab's front, ends): a room, its
    # walls a pixel through with its windows and doorways cut in them, glass in the windows, and its two doors hung on
    # their own (each a group that swings on its hinge, in along the side wall it's hung by). Its roof slants in from
    # the eaves to a flat top; inside, the ceiling is flat across at the eaves. Front: two windshields over the short
    # hood, a tall window each side of them, the left one in the front door, which is the wall from the short hood to
    # the cab's corner: out of it is the top of the battery box, and the step down from that. Sides: a pair of tall
    # sliding windows under a sunshade, their foot on the line between the orange and the black, and the emblem under
    # them. Back: beside
    # the long hood the door on the right, at the head of its steps, and a window on the left. Every window's corners
    # are rounded. Outside, orange up to the line and black above it; inside, the walls and ceiling a light grey green,
    # the floor dark.
    c0, c1, y0, y1 = CAB[0], CAB[1], CAB_FLOOR, CAB_EAVE
    base = [(wall, "latch", (0, 43.5, z0), (0, 45.5, z0 + 1)) for wall, places in (("east", (-122, -107, -92)), ("west", (-118, -104, -90))) for z0 in places]
    base += [("west", "panel", (0, DECK, -120), (0, CAB_FLOOR - 1, CAB[1]))]
    box("cab_base", cab, "orange", -CAB_W, CAB_W, DECK, y0, c0, c1, decals=base, splits={"east": {"y": [CAB_FLOOR - 2]}}, mats={"up": "floor"})
    # The openings, each (from, to, foot, head): across the cab on the end walls, along it on the side walls.
    front_door, rear_door = (-CAB_W, -20, y0, y1), (20, CAB_W, y0, y1)
    front_door_window, windshields, front_window = (-30, -21, 66, 82), [(-17, -1, 71, 81), (1, 17, 71, 81)], (20, 30, 66, 82)
    rear_door_window, rear_window = (21, 30, 66, 82), (-30, -20, 66, 82)
    side_windows = [(-116, -106, LINE, 79.5), (-106, -96, LINE, 79.5)]
    glazed = lambda holes: [tuple(h) + ("round",) for h in holes]
    across = lambda h, z: ((h[0], h[2], z), (h[1], h[3], z))        # an opening's corners on an end wall
    lengthways = lambda h, x: ((x, h[2], h[0]), (x, h[3], h[1]))    # and on a side wall

    def end_corners(z):
        return [V(-CAB_W, y0, z), V(CAB_W, y0, z), V(CAB_W, y1, z), V(-CAB_W, y1, z)]

    def side_corners(x, z0, z1):
        return [V(x, y0, z0), V(x, y0, z1), V(x, y1, z1), V(x, y1, z0)]

    # The side walls stand between the end walls, whose own ends carry the sides' paint on round the corners. Under
    # the windows, the emblem.
    side_skins = {}
    for side, facing in ((-1, "west"), (1, "east")):
        x = side * CAB_W
        paint_out = [("coat:orange", (x, y0, c0), (x, LINE, c1))] + [("window",) + lengthways(h, x) for h in side_windows]
        paint_out += [lettering(f"cab_{facing}_0")[1:]]
        side_skins[x] = Skin(side_corners(x, c0, c1), (side, 0, 0), "black", decals=paint_out)
        inside = Skin(side_corners(x - side, c0 + 1, c1 - 1), (-side, 0, 0), "lining")
        shell_wall("x", x, -side, side_skins[x], inside, [dict(name=f"cab_wall_{facing}", group=cab, rect=(c0 + 1, c1 - 1, y0, y1), holes=glazed(side_windows))])
    # The front wall: the door, hung at the cab's corner, and the wall from the door to the other corner.
    paint_out = [("coat:orange", (-CAB_W, y0, c0), (CAB_W, LINE, c0)), ("panel",) + across(front_door, c0)]
    paint_out += [("window",) + across(h, c0) for h in [front_door_window] + windshields + [front_window]]
    shell_wall("z", c0, 1, Skin(end_corners(c0), (0, 0, -1), "black", decals=paint_out),
               Skin(end_corners(c0 + 1), (0, 0, 1), "lining", decals=[("panel",) + across(front_door, c0 + 1)]),
               [dict(name="leaf", group="door_front", rect=front_door, holes=glazed([front_door_window])),
                dict(name="cab_wall_front", group=cab, rect=(front_door[1], CAB_W, y0, y1), holes=glazed(windshields + [front_window]))], ends=side_skins)
    # The back wall: the wall from the left corner to the door, and the door, hung at the right corner.
    paint_out = [("coat:orange", (-CAB_W, y0, c1), (CAB_W, LINE, c1)), ("panel",) + across(rear_door, c1)]
    paint_out += [("window",) + across(h, c1) for h in (rear_window, rear_door_window)]
    shell_wall("z", c1, -1, Skin(end_corners(c1), (0, 0, 1), "black", decals=paint_out),
               Skin(end_corners(c1 - 1), (0, 0, -1), "lining", decals=[("panel",) + across(rear_door, c1 - 1)]),
               [dict(name="cab_wall_rear", group=cab, rect=(-CAB_W, rear_door[0], y0, y1), holes=glazed([rear_window])),
                dict(name="leaf", group="door_rear", rect=rear_door, holes=glazed([rear_door_window]))], ends=side_skins)
    # Where each door hangs: the corner of its leaf that stays put, inside the wall.
    PIVOTS["door_front"], PIVOTS["door_rear"] = (front_door[0] + 1, y0, c0 + 1), (rear_door[1] - 1, y0, c1 - 1)
    DOORS.update(front_cab_door=dict(group="door_front", hinge=[front_door[0] + 1, c0 + 1], swing=-90),
                 rear_cab_door=dict(group="door_rear", hinge=[rear_door[1] - 1, c1 - 1], swing=-90))
    prism("cab_roof", cab, "black", [(-CAB_W, y1), (CAB_W, y1), (ROOF_W, ROOF), (-ROOF_W, ROOF)], c0, c1, mats={"down": "lining"}, along=lengthwise)
    # The sunshade over each side's windows: a sheet sloping out and down from the eave, narrower at its outer edge so
    # both its ends slant.
    for side, s in ((-1, "l"), (1, "r")):
        shade = [V(side * CAB_W, y1, -119), V(side * CAB_W, y1, -93), V(side * (CAB_W + 7), y1 - 2.2, -96), V(side * (CAB_W + 7), y1 - 2.2, -116)]
        under = [q - V(0, 0.8, 0) for q in shade]
        solid(f"sunshade_{s}", cab, "black", [shade, under] + [[shade[n], shade[(n + 1) % 4], under[(n + 1) % 4], under[n]] for n in range(4)])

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

    # The control stand, an AAR one, the MP15DC's: on the floor right of the cab's middle, between it and the engineer's
    # chair, its end a pixel off the front wall. It stands side on to the cab, its face looking across at the engineer,
    # who sits beside its back end. It's in two parts of one width, the front one twice the other's length. Along the
    # face, a pedestal the stand's whole length. On it at the back end, by the engineer, a tall box (its gauges still to
    # come). On it at the front end the wing, the controller: a lower box whose face is turned a little to the engineer,
    # standing further out over the pedestal the nearer the front wall, with the three handles on it, at the engineer's
    # left hand as they sit; and on the wing the gauge panel, set back a little from its face and leaning back from
    # there up to the tall box's height, solid behind. On the tall box's face the horn's handle near its top and the
    # bell's knob near its foot. And behind them all, against the pedestal's back, a box higher than the pedestal (and
    # than a player steps up) that stands out a little past the tall box's end. Black, as most of them are.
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

    # The number board housing over the windshields, peaked like the hoods: a board on each slanted face, and in the
    # narrow front between them the twin headlight, one lamp over the other.
    zf = lambda a: CAB[0] - (HOOD_W - abs(a)) * 8.5 / 15.5
    boards = [("side0" if side < 0 else "side2", "board_num:" + ROAD_NUMBER, (side * 17.5, 90.5, zf(17.5)), (side * 5, 83.5, zf(5))) for side in (-1, 1)]
    boards += [("north", "lensv", (-3, 81.5, 0), (3, 92.5, 0))]
    prism("number_boards", cab, "black", [(-HOOD_W, CAB[0]), (-3.5, CAB[0] - 8.5), (3.5, CAB[0] - 8.5), (HOOD_W, CAB[0])], 81, ROOF - 0.5, axis="y", decals=boards)
    LIGHTS.append(dict(name="headlight_front", at=[0, 87, CAB[0] - 8.5], facing="-z", size=[4, 9]))
    # The beacon on the roof, and the horn on its front edge: two trumpets forward and one back, on a post.
    cylinder("beacon", cab, "amber", "y", (0, ROOF, -106), 3, 1.4, 8, caps=(None, "plain"))
    LIGHTS.append(dict(name="beacon", at=[0, ROOF + 3, -106], facing="+y", size=[2, 2]))
    box("horn_post", cab, "black", -1, 1, ROOF, ROOF + 1.6, CAB[0] - 3.8, CAB[0] - 2.2)
    for i, (a, z0, z1) in enumerate(((-2.4, CAB[0] - 3, CAB[0] - 9), (2.4, CAB[0] - 3, CAB[0] - 8), (0, CAB[0] - 3, CAB[0] + 2))):
        wide = ("hole", None) if z1 < z0 else (None, "hole")
        cylinder(f"horn_{i}", cab, "black", "z", (a, ROOF + 2.2, min(z0, z1)), abs(z1 - z0), 1.6 if z1 < z0 else 0.7, 8, caps=wide, radius_end=0.7 if z1 < z0 else 1.6)
    # Behind the cab on the right, the steps up to its back door: two blocks, and a plate on the sill hiding them
    # from the side, its top back corner cut off. On the left, on the duct, a cabinet against the cab's back wall.
    for i, (top, deep) in enumerate(((39.5, 10), (44.5, 5))):
        box(f"cab_step_{i}", cab, "orange", HOOD_W, CAB_W, top - 5, top, CAB[1], CAB[1] + deep, mats={"up": "steel"})
    prism("cab_step_cover", cab, "orange", [(CAB[1], DECK), (CAB[1] + 10.5, DECK), (CAB[1] + 10.5, 44.5), (CAB[1] + 7, 48), (CAB[1], 48)], CAB_W, HALF, axis="x")
    box("cabinet", cab, "orange", -CAB_W, -23, DUCT, 60, CAB[1], CAB[1] + 9)

    # The short hood: its sides, the two slanted faces and the narrow peak between them, its top edges rounded all
    # round; orange up to the line, black over it. High on each slanted face, under the black, a class light; under
    # those, across the front, the two blank boxes for the name.
    nz = lambda a: NOSE[0] - (HOOD_W - abs(a)) * PEAK / 16
    front = [("north", "coat:orange", (-3, DECK, 0), (3, LINE, 0))]
    for side in (-1, 1):
        wall, tag = ("west", "side1") if side < 0 else ("east", "side3")
        front += [(wall, "coat:orange", (0, DECK, NOSE[0]), (0, LINE, NOSE[1])), (tag, "coat:orange", (side * HOOD_W, DECK, NOSE[0]), (side * 3, LINE, NOSE[0] - PEAK))]
        # Its part of the name, as wide as it was painted, from the edge it shares with the peak's face outwards.
        key = "short_hood_%s_0" % tag
        heights, reach = [corner[1] for corner in ART[key]["corners"]], V(side * 16, 0, PEAK) / math.hypot(16, PEAK) * ART[key]["at"][2]
        front += [(tag, "art:" + key, (side * 3, heights[0], NOSE[0] - PEAK), (side * 3 + reach[0], heights[1], NOSE[0] - PEAK + reach[2]))]
    front += [("north", "art:short_hood_north_0", (3, ART["short_hood_north_0"]["corners"][0][1], 0), (-3, ART["short_hood_north_0"]["corners"][1][1], 0))]
    peaked("short_hood", nose, "black", [(-HOOD_W, NOSE[1]), (-HOOD_W, NOSE[0]), (-3, NOSE[0] - PEAK), (3, NOSE[0] - PEAK), (HOOD_W, NOSE[0]), (HOOD_W, NOSE[1])],
           [False] * 5 + [True], DECK, NOSE_TOP, 3, decals=front)
    for side in (-1, 1):
        class_light(f"class_light_front_{'l' if side < 0 else 'r'}", nose, "orange", side * 11.5, side * 15.5, nz, V(side * PEAK, -16) / math.hypot(PEAK, 16), 60.75, 65.25)
    # A battery box each side of it on the walkway, a slot along its side to step in: the right one from the cab
    # forward; the left one set further back, its side running on 7 px along the cab's (a plate on the cab's wall),
    # and ahead of it a step up behind a plate on the sill: the way to the front door.
    for side, z0 in ((-1, -148), (1, -155)):
        s, wall = ("l", "west") if side < 0 else ("r", "east")
        box(f"battery_box_{s}", nose, "orange", *sorted((side * HOOD_W, side * HALF)), DECK, 49, z0, NOSE[1], mats={"up": "steel"},
            decals=[(wall, "dot", (0, 44, z0 + 3), (0, 46, NOSE[1] - 2))])
    box("battery_box_l_end", nose, "orange", -HALF, -CAB_W, DECK, 49, NOSE[1], -120)
    box("front_step", nose, "orange", -CAB_W, -HOOD_W, DECK, 41.5, -156, -148, mats={"up": "steel"})
    box("front_step_cover", nose, "orange", -HALF, -CAB_W, DECK, 49, -158, -148)

    # Handrails, 1 px pipe with its corners cut: black, white where they come down beside the steps. Along each side
    # of the long hood from a pad on the cab's side by its back corner: down a slant to the rail on its stanchions off the sill (the left
    # one higher as far as the duct runs, then down to the right one's height), and at the end down past the sill
    # beside the step well. Along each side of the short hood from the cab's front corner to a post, and down beside
    # the front step well: the left one stepping down before the post, clear of the handbrake.
    for side in (-1, 1):
        s = "l" if side < 0 else "r"
        x = sorted((side * HALF, side * (HALF + 1)))
        drop = [(CUT - 2, RAIL_Y), (CUT - 0.5, RAIL_Y - 1.5), (CUT - 0.5, 20.5)]
        if side < 0:
            run = [(CAB[1] - 3, RAIL_CAB), (CAB[1] + 5, RAIL_CAB), (CAB[1] + 15, RAIL_DUCT), (DUCT_END, RAIL_DUCT), (DUCT_END + 5, RAIL_Y)]
            fore = [(CAB[0] + 3, RAIL_CAB), (-145, RAIL_CAB), (-151, RAIL_DUCT), (2 - CUT, RAIL_DUCT), (0.5 - CUT, RAIL_DUCT - 1.5), (0.5 - CUT, 20.5)]
        else:
            run = [(CAB[1] - 3, RAIL_CAB), (CAB[1] + 3.5, RAIL_CAB), (CAB[1] + 11, RAIL_Y)]
            fore = [(CAB[0] + 3, RAIL_CAB), (2 - CUT, RAIL_CAB), (0.5 - CUT, RAIL_CAB - 1.5), (0.5 - CUT, 20.5)]
        pipe(f"handrail_{s}", rails, ["black"] * (len(run) + 1) + ["white"], run + drop, "zy", *x)
        pipe(f"handrail_front_{s}", rails, ["black"] * (len(fore) - 2) + ["white"], fore, "zy", *x)
        # Each runs 3 px on along the cab's side, where a pad on the wall carries it.
        for e, z0 in (("rear", CAB[1] - 3), ("front", CAB[0])):
            box(f"handrail_pad_{e}_{s}", rails, "black", *sorted((side * CAB_W, side * HALF)), RAIL_CAB - 1, RAIL_CAB + 1, z0, z0 + 3)
        for i, zc in enumerate((-68, -42.5, -17, 8.5, 34, 59.5, 85, 111.5, 133, 154)):
            top = RAIL_DUCT if side < 0 and zc < DUCT_END else RAIL_Y
            box(f"stanchion_{s}{i}", rails, "black", *x, DECK - 3, top - 0.5, zc - 0.5, zc + 0.5)
        zc, top = (-155, RAIL_DUCT) if side < 0 else (-153, RAIL_CAB)
        box(f"stanchion_front_{s}", rails, "black", *x, DECK - 3, top - 0.5, zc - 0.5, zc + 0.5)
        # Beside each end's steps, a white grab sweeping out from the end rail's corner and down to the pilot plate's
        # edge.
        for end, e in ((-1, "front"), (1, "rear")):
            grab = [(19.5, RAIL_Y + 0.5), (22, RAIL_Y + 0.5), (24, RAIL_Y - 1), (31.5, 41.5), (31.5, 21.5), (30.5, 20.5), (27.5, 20.5)]
            pipe(f"end_grab_{e}_{s}", rails, "white", [(side * a, b) for a, b in grab], "xy", *sorted((end * w1, end * E)))
    # Across each end, on the pilot plate: one rail on four posts.
    for end, e in ((-1, "front"), (1, "rear")):
        z = sorted((end * w1, end * E))
        box(f"end_rail_{e}", rails, "black", -19.5, 19.5, RAIL_Y, RAIL_Y + 1, *z)
        for i, a in enumerate((-19.5, -8, 7, 18.5)):
            box(f"end_post_{e}_{i}", rails, "black", a, a + 1, DECK, RAIL_Y, *z)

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
                elif style == "guard":
                    # Everything level with a fan's mouth, seen from above: the shroud's rim, and inside it the tone
                    # of the guard's rings.
                    grained(x, y, 84 if dist > r - FAN_WALL - 0.1 else 72)
                elif style == "well":
                    put(x, y, STEEL, 24 + 3 * (g[y, x] % 2))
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
                elif kind.startswith("art:"):
                    # A patch painted by hand, as it was painted: its clear texels leave what's under them.
                    left, top, wide, high = ART[kind[4:]]["at"]
                    if x - a < wide and y - c < high and ART_SHEET[top + y - c, left + x - a, 3]:
                        put(x, y, None, tuple(int(v) for v in ART_SHEET[top + y - c, left + x - a, :3]))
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
                elif kind in ("window", "window:square"):
                    if kind == "window" and b - a >= 6 and d - c >= 6 and x in (a, b - 1) and y in (c, d - 1):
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

    # A face that ends less than half way across its last texel (a slanted face's length is seldom whole) shows only a
    # sliver of that texel: the texel before it over again, not a thin line of an edge's or another paint's tone.
    if region.su == 1.0 and w > 3 and w - region.w > 0.5:
        sheet[y0:y0 + h, x0 + w - 1] = sheet[y0:y0 + h, x0 + w - 2]
    if region.sv == 1.0 and h > 3 and h - region.h > 0.5:
        sheet[y0 + h - 1, x0:x0 + w] = sheet[y0 + h - 2, x0:x0 + w]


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
                truck=dict(centres_z=[-BOLSTER_Z, BOLSTER_Z], axles_from_centre=[-AXLE_Z, AXLE_Z]),
                pivots={k: list(v) for k, v in PIVOTS.items()},
                coupler=dict(pulling_faces_z=[-END[-1] - COUPLER_REACH, END[1] + COUPLER_REACH], centre_height=COUPLER_Y, pivots_z=[-END[-1], END[1]]),
                doors=DOORS, levers=LEVERS, fans=FAN_PIVOTS, seat=[CHAIR[0], SEAT, CHAIR[1]], cab_floor=CAB_FLOOR, exhausts=EXHAUSTS,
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
            flat(*sorted((side * a, side * b)), y0, y1, -212, 212, c)
    for z in range(-204, 205, 12):
        flat(-24, 24, -5, -3.1, z - 2, z + 2, 0x4A3520)
    flat(-48, 72, -6, -5, -212, 212, 0x5E7F45)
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
