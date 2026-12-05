#!/usr/bin/env python3
# Copyright (c) 2026 Zagdrath
# SPDX-License-Identifier: MIT
#
# Builds the EMD SD60M locomotive model (the early kind, with the three-pane windshield) for Arcforge: Railroading and
# paints its sheet.
#
#   python3 tools/sd60m_model_gen.py [out_dir]
#
# Writes sd60m.bbmodel (Blockbench, generic model, texture embedded), sd60m.obj + sd60m.mtl, sd60m.png (the sheet),
# sd60m.json (pivots, the doors, handles, fans, lights and sizes for the entity code) and preview_*.png.
# Shares its framework, its coupler and its cab's fittings with the MP15DC's generator, and its three-axle HTCR-II
# trucks and the way its cab and nose are made a room and a passage with the SD9043MAC's; rounded edges, rails bent in
# three dimensions and the paint's bands are its own.
#
# Modelled from the published figures and, for what they don't give, measured off a reference model (no mesh of it is
# in this one, and it has no textures):
#   "BNSF EMD SD60M Triclops" by OUTPISTON, Sketchfab,
#   https://sketchfab.com/3d-models/bnsf-emd-sd60m-triclops-b47a7e23b433477598f5b06841b2e945
#   licensed CC-BY-NC-SA-4.0 (credit required, non-commercial, share-alike).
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
NAME = "sd60m"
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
# And 6 px by 10 px set 8 px apart for the cab sides.
BIG = {
    "0": [".####.", "##..##", "##..##", "##..##", "##..##", "##..##", "##..##", "##..##", "##..##", ".####."],
    "1": ["..##..", ".###..", "####..", "..##..", "..##..", "..##..", "..##..", "..##..", "..##..", "######"],
    "2": [".####.", "##..##", "....##", "....##", "...##.", "..##..", ".##...", "##....", "##....", "######"],
    "3": [".####.", "##..##", "....##", "....##", "..###.", "....##", "....##", "....##", "##..##", ".####."],
    "4": ["...###", "..####", ".##.##", "##..##", "##..##", "######", "######", "....##", "....##", "....##"],
    "5": ["######", "##....", "##....", "#####.", "....##", "....##", "....##", "....##", "##..##", ".####."],
    "6": [".####.", "##..##", "##....", "##....", "#####.", "##..##", "##..##", "##..##", "##..##", ".####."],
    "7": ["######", "....##", "....##", "...##.", "...##.", "..##..", "..##..", ".##...", ".##...", ".##..."],
    "8": [".####.", "##..##", "##..##", "##..##", ".####.", "##..##", "##..##", "##..##", "##..##", ".####."],
    "9": [".####.", "##..##", "##..##", "##..##", "##..##", ".#####", "....##", "....##", "##..##", ".####."],
}
SMALL = {"0": ["###", "#.#", "#.#", "#.#", "###"], "1": [".#.", "##.", ".#.", ".#.", "###"], "2": ["###", "..#", "###", "#..", "###"],
         "3": ["###", "..#", "###", "..#", "###"], "4": ["#.#", "#.#", "###", "..#", "..#"], "5": ["###", "#..", "###", "..#", "###"],
         "6": ["###", "#..", "###", "#.#", "###"], "7": ["###", "..#", "..#", "..#", "..#"], "8": ["###", "#.#", "###", "#.#", "###"],
         "9": ["###", "#.#", "###", "..#", "###"]}
LINING = [(70, 0x4E5246), (110, 0x767B69), (150, 0x9A9F8A), (175, 0xB3B8A2), (205, 0xD0D4C0)]
FLOOR = [(20, 0x161616), (40, 0x2A2B2C), (60, 0x3D3E40), (80, 0x515356), (110, 0x6E7074)]
CLOTH = [(15, 0x101012), (30, 0x1C1C1F), (45, 0x2A2A2E), (65, 0x3E3E44), (90, 0x58585F)]
YELLOW =[(40, 0x2E2206), (70, 0x5A420C), (120, 0x9E7A16), (150, 0xC2961C), (172, 0xE0B020), (200, 0xF2CC54)]
BLACK = [(20, 0x141414), (26, 0x1A1A1A), (40, 0x282828), (60, 0x3C3C3C)]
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
    "blue": dict(ramp=[(38, 0x0A2A5E), (62, 0x103E8C), (84, 0x1552B8), (106, 0x1C68DC), (132, 0x3D86EE), (168, 0x86B4F6)], field=[98, 101, 104, 107], edges=(124, 80, 60),
                 round=[76, 84, 92, 100, 108, 116, 124]),
    "white": dict(ramp=WHITE, field=[198, 202, 206, 210], edges=(226, 172, 142), round=[150, 164, 178, 192, 206, 218, 228]),
    # The beacons' amber: Arcforge's output orange.
    "amber": dict(ramp=[(60, 0x5A3210), (95, 0x9E5A1C), (125, 0xC8782A), (150, 0xE8913A), (185, 0xF5B574)], field=[142, 148, 154, 160], edges=(178, 120, 95),
                  round=[110, 120, 130, 140, 150, 160, 170]),
    "orange": dict(ramp=[(40, 0x3A1404), (70, 0x6E2808), (100, 0xA63F0E), (128, 0xD75316), (150, 0xF0651C), (182, 0xFF9450)], field=[138, 142, 146, 150],
                   edges=(172, 114, 90), round=[108, 118, 128, 138, 148, 158, 168]),
    "gold": dict(ramp=[(60, 0x4A3206), (100, 0x8E640E), (140, 0xD09418), (170, 0xF5B31E), (200, 0xFFD060)], field=[162, 166, 170, 174], edges=(194, 138, 108),
                 round=[130, 140, 150, 160, 170, 180, 190]),
    "yellow": dict(ramp=YELLOW, field=[158, 164, 170, 176], edges=(190, 140, 118), round=[130, 140, 150, 160, 170, 180, 190]),
    # Inside the cab: the walls' and ceiling's paint, a light grey leaning to a beige green; the floor's dark grey; and
    # the black cloth of the seat.
    "lining": dict(ramp=LINING, field=[160, 164, 168, 172], edges=(188, 140, 114), round=[136, 144, 152, 160, 168, 176, 184]),
    "floor": dict(ramp=FLOOR, field=[50, 53, 56, 59], edges=(70, 42, 32), round=[38, 43, 48, 53, 58, 63, 68]),
    "seat": dict(ramp=CLOTH, field=[30, 33, 36, 39], edges=(52, 24, 17), round=[22, 26, 30, 34, 38, 42, 46]),
    # A fan's blades, lighter than the grille over them and the well under them.
    "blade": dict(ramp=GEN, field=[104, 108, 112, 116], edges=(134, 90, 72), round=[86, 94, 102, 110, 118, 126, 134]),
    # On the control stand: the horn lever's bright metal ball, and the bell knob's brass. The sliding windows' frame
    # is the bright metal too, bare aluminium, the tones a painted window's frame has.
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


# A pane that's deeper at one end ("sash:<drop>:<level>", see drooped) is given by its top corner at the shallow end
# and its bottom corner at the deep end: which end of its box that is as it's painted, Left or Right, goes on its name.
def deep_end(kind, a, b):
    return kind + (":R" if a[0] < b[0] else ":L") if kind.startswith("sash:") and kind.count(":") == 2 else kind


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
                face.region.decals.append((deep_end(dkind, a, b), box_))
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
            self.region.decals.append((deep_end(kind, a, b), [max(0, at[0]), max(0, at[1]), min(self.region.tw, at[2]), min(self.region.th, at[3])]))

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
# stands on a flat. Its side is one unrolled region, its ends one region each. A big one is `flat`: each facet one
# tone of the round ramp by how far it looks up, the grain over it, and `seams` (px from the start) bands round it.
def cylinder(name, group, mat, axis, start, length, radius, sides=8, caps=("plain", "plain"), cap_mat=None, radius_end=None, flat=False, seams=()):
    d, e1, e2 = {"x": (V(1, 0, 0), V(0, 1, 0), V(0, 0, 1)), "y": (V(0, 1, 0), V(0, 0, 1), V(1, 0, 0)),
                 "z": (V(0, 0, 1), V(1, 0, 0), V(0, 1, 0))}[axis]
    start = V(*start)
    r = radius / math.cos(math.pi / sides)
    width = 2 * r * math.sin(math.pi / sides)
    ring = [start + r * (math.cos(a) * e1 + math.sin(a) * e2) for a in (math.pi / sides + 2 * math.pi * i / sides for i in range(sides))]
    radius_end = radius if radius_end is None else radius_end
    far = [start + d * length + (q - start) * radius_end / radius for q in ring]
    around = sides * width
    if flat:
        mids = [(ring[i] + ring[(i + 1) % sides]) / 2 - start for i in range(sides)]
        lums = [MATS[mat]["round"][round(3 + 3 * float(q[1]) / float(np.linalg.norm(q)))] for q in mids]
        side = Region(around, length, mat, "shell", facet=width, lums=lums, seams=[round(a) for a in seams])
    else:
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


# A ring standing upright on `foot` (the middle of its underside): `sides` flats round, from `inner` to `outer` across
# (both to the flats), `height` high. Its outside and its inside are an unrolled region each, banded as a round part
# is; its top is one square region, seen from above. With `floor` it's a cup: shut underneath, and inside it a floor
# that far above its foot, painted as the dark down an opening. `mats` paints its "inside" or its "top" another
# material.
def ring(name, group, mat, foot, height, inner, outer, sides=12, mats=None, floor=None):
    foot, mats = V(*foot), mats or {}
    reach = lambda r: r / math.cos(math.pi / sides)
    rim = lambda r, y: [foot + V(reach(r) * math.sin(a), y, reach(r) * math.cos(a)) for a in (math.pi / sides + 2 * math.pi * i / sides for i in range(sides))]
    faces = []

    def face(corners, n, region, texels, tag):
        if sum((np.cross(corners[i], corners[(i + 1) % len(corners)]) for i in range(len(corners))), V(0, 0, 0)) @ n < 0:
            corners, texels = corners[::-1], texels[::-1]
        faces.append(Face(corners, n / np.linalg.norm(n), region, texels, tag))

    # The walls: the outside, and the inside from the rim down to the floor.
    for r, way, low, tag in ((outer, 1, 0, "outside"), (inner, -1, floor or 0, "inside")):
        width, deep = 2 * reach(r) * math.sin(math.pi / sides), height - low
        wall = Region(sides * width, deep, mats.get(tag, mat), "round", facet=width, band=True)
        under, over = rim(r, low), rim(r, height)
        for i in range(sides):
            j = (i + 1) % sides
            face([under[i], under[j], over[j], over[i]], way * ((under[i] + under[j]) / 2 - foot - V(0, low, 0)), wall,
                 [(i * width, deep), ((i + 1) * width, deep), ((i + 1) * width, 0), (i * width, 0)], tag)
    # The top and what's underneath: each corner shows the texel it's over, in a square about the middle.
    over_ = lambda square, scale=1.0: (lambda p: (square.w / 2 + float(p[0] - foot[0]) * scale, square.h / 2 + float(p[2] - foot[2]) * scale))
    top = Region(2 * reach(outer), 2 * reach(outer), mats.get("top", mat), "cap", style="lit", radius=outer)
    a, b, c, d = rim(outer, height), rim(inner, height), rim(outer, 0), rim(inner, 0)
    for i in range(sides):
        j = (i + 1) % sides
        face([a[i], a[j], b[j], b[i]], V(0, 1, 0), top, [over_(top)(p) for p in (a[i], a[j], b[j], b[i])], "top")
        if floor is None:
            face([c[i], c[j], d[j], d[i]], V(0, -1, 0), top, [over_(top)(p) for p in (c[i], c[j], d[j], d[i])], "under")
    if floor is not None:
        pit = Region(2 * reach(inner), 2 * reach(inner), "shade", "cap", style="pit", radius=inner)
        e, middle = rim(inner, floor), foot + V(0, floor, 0)
        for i in range(sides):
            j = (i + 1) % sides
            face([middle, e[i], e[j]], V(0, 1, 0), pit, [over_(pit)(p) for p in (middle, e[i], e[j])], "floor")
            face([foot, c[i], c[j]], V(0, -1, 0), pit, [over_(pit, inner / outer)(p) for p in (foot, c[i], c[j])], "under")
    element(name, group, "mesh", faces, None)


# ---------------------------------------------------------------------------------------------------------------------
# The locomotive: an EMD SD60M of the early kind, with the three-pane windshield, as BNSF 1409. Laid out from the
# published figures (71 ft 2 in over the couplers' pulling faces, 67 ft 0 in over the end plates, 45 ft 10 in between
# the trucks' centres, 10 ft 3 in wide, the walkway 5 ft 4 1/2 in and the hood's top 14 ft 7 1/2 in above the rail, a
# 72 in hood) and, for everything they do not give, measured off a reference model of one: its outlines cut by
# planes, its rails' centre lines, and maps of how far each surface here stands from the same surface there. The
# trucks are not the SD60M's own HT-C: they are the SD9043MAC's, the same builder, so the two can share one.
#
# The cab end is the front, at -z. From the front: a plow on the pilot, a ditch light each side on the deck's end;
# the nose, the full width, coming to a blunt point in plan, its top flat down the middle and sloping off each side,
# the twin headlight on its ridge and a number board on each face, a door in its left face; the cab, its front a V in plan like the nose's but
# cut flat across the middle for the small centre pane, a larger pane each side of it on the V's faces, its foot
# running down towards the cab's corner; in each side under an awning a fixed pane, two sliding panes in one frame
# that stands proud of the wall, and another fixed pane; a roof flat down the middle and sloping off each side (the
# nose's and the
# cab's front corners, the nose's shoulders and both fronts' top edges are rounded, three flats each); the hood, 6 ft wide
# with a walkway each side: the electrical cabinet, then a section a little taller with the air intake's screens,
# the dynamic brake's grilles high in its sides and on its top the brake's fan, a hatch and the exhaust, then the
# engine's row of doors, then the radiators (two screens high in each side, three fans in the top); every fan a
# rotor that turns, seen through the grille over it; its back end
# comes to a point in plan as well, and the top edges of its engine and radiator length are rounded. On the left a
# duct raises the walkway from the cab back to the radiators, and the blower's housing leans against the hood.
# Between the trucks the fuel tank and an air reservoir each side.
#
# Paint, the reference model's: orange, with a black band along the foot of everything and black from the upper
# stripe up on the hood, a yellow stripe between black and orange each time and another along the sill; the cab all
# orange above the foot band, the nose's top black against glare; on the nose's front the foot band and its stripe dip
# to the deck at the ridge. 1409 in black under the cab windows and on the hood's back end, in white on the number
# boards. The railroad's name and emblem are not painted: a blank box outlined in black stands where each goes.
RAIL_HEAD = (15, 19)            # a rail head, across from the track centre: the wheel tread sits on exactly this
WHEEL_R = 12                    # the SD9043MAC truck's 45 in wheels
BOLSTER_Z = 146.0               # 45 ft 10 in between truck centres
AXLES = (-43.25, 1.0, 43.25)    # that truck's axles from its centre, towards the locomotive's end: the inner gap the longer
HALF = 32.6                     # half the width over the sills and the cab: 10 ft 3 in
HOOD_W = 19.1                   # half the hood's 72 in
DECK = 34.25                    # the walkway: 5 ft 4 1/2 in
SLAB = 31.25                    # the walkway slab's underside (its edge is the sill)
SILL = 25.7                     # the underframe's underside between the trucks
TRUCK_ROOM = 28.5               # and over the trucks, which stand taller than the HT-C
OVER_TRUCK = 76.0               # the underframe is that shallow from here to its ends
SILL_W = 24.9
END = 213.75                    # the end plates' faces, where the couplers' shanks come out
WELL = 198.35                   # the step wells start here at the sill; their back walls run on the slant in plan
WELL_SLANT = 0.497              # how far out a well's back wall runs for each px in from the sill
PLATFORM_W = 20.7               # half the width of the end platforms between the step wells
NOSE = (-208.9, -197.95)        # the nose's point, and its front corners
NOSE_TOP = 71.9
SHOULDER = (64.5, 16.3)         # where the nose's walls stop, and half the width of its flat top
CAB = (-173.2, -121.3)          # the cab's front corners and its back wall
VEE = 10.9                      # how far its front's point stands ahead of the corners
PANE = 10.45                    # half the width of the flat the middle pane sits in
BROW = 85.5                     # from here up the front runs on to its point, over the middle pane
EAVE = 86.5 
CAB_ROOF = 93.25
ROOF_FLAT = 19.2
HOOD = (-121.3, 190.25, 199.85)     # the hood's start, where its back end's faces start, its point
HOOD_TOP = 93.25                # 14 ft 7 1/2 in
HATCH = (-98.5, -8.5, 94.9)     # the taller section: its ends, its top
BANDS = (42.25, 45.25, 71.25, 74.25)    # the foot band's top, the lower stripe's top, the orange's top, the upper stripe's top
RAIL_Y = 52.75                  # the handrails' centre line
ROUND = 1.55                    # the nose's and the cab's rounded edges start this far back from the edge on each face
HOOD_ROUND = 2.5                # and the hood's top edges this far
COUPLER_Y = 18.3                # the coupler's centre line, 34 1/2 in above the rail
COUPLER_REACH = 13              # from an end plate's face to the coupler's pulling face
ROAD_NUMBER = "1409"
CAB_FLOOR = 48.4                # the cab's floor: three rises of 4.7 px above the walkway, the two steps behind its back door being the first two
SEAT = 62                       # the top of the engineer's seat, where they sit: their eyes are level with the windshield's middle
CHAIR = (20, -159.5)            # its post, across and along
STAND = (-3.25, 7.75, -178.5, -157.5)   # the control stand's foot on the cab floor: across, and along from the front wall back
PASSAGE = (-14.25, -4.25)       # the way through the nose from its door to the cab, across: left of the middle, where the nose's door is
STAIRWELL = -170.5              # how far back into the cab's floor the passage's step comes
NOSE_STEP = 41.3                # that step: half way up from the walkway to the cab's floor
DROOP = (4, 3)                  # an outer windshield pane's foot: how far it runs down by the cab's corner, and how far from its inner end it's level first
SASH = 1.0                      # how far the sliding windows' frame stands proud of the cab's side, and how wide its bars are
# How far the stand's handles swing, in degrees, in their first place and their last (seen from above with the front
# at the top, positive is anticlockwise: towards the cab's front). They'd all swing 38 either way, the reverser 30,
# as on the other locomotives; but this cab's front is a V, which comes back towards the stand on this side, and
# the throttle's grip, the longest and the nearest it, meets the windshield at 25.
SWINGS = dict(throttle=[24, -38], reverser=[-30, 30], brake=[-38, 38])
FAN_WALL = 1.2                  # how thick a fan's shroud is
FAN_BLADES = 8
# The nose's front: how high the foot band and the stripe over it stand above the deck, this far across from the
# ridge (the painter reads this).
BIB = dict(cos=HALF / math.hypot(HALF, NOSE[1] - NOSE[0]), paints=("black", "gold"), x=[0, 1.5, 3.25, 5.05, 7.0, 9.05, 11.2, 13.35, 15.6, 40],
           band=[0, 1.8, 3.4, 4.75, 5.9, 6.85, 7.5, 7.9, 8.0, 8.0], stripe=[4.5, 5.9, 7.3, 8.4, 9.3, 10.1, 10.6, 10.9, 11.0, 11.0])

PIVOTS = {}
LIGHTS = []
SPEC = {}
# The cab's doors (the group each is, where it's hinged across and along, and how far it swings, in degrees), the
# control stand's handles (see build) and the mouth of the exhaust stack, for the entity code.
DOORS = {}
LEVERS = {}
EXHAUSTS = []
# And the fans' rotors: the group each is, and where the upright it's spun about stands, across and along.
FANS = []


# The SD9043MAC's truck, piece for piece the same builder with the same wheels and axle spacing (an HTCR-II radial
# truck, where the real SD60M rides on HT-C trucks with 40 in wheels), so the two locomotives can share one truck. `out` is the way to the locomotive's end; sizes along it are from the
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
    PIVOTS[group] = (0, 21, zc)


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
# the rings over them. One that runs into another part's floor is left open underneath (`base` false).
def peaked(name, group, mat, foot, flat, y0, top, radius, base=True, **kw):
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
    solid(name, group, mat, polys + [rings[-1]] + ([low] if base else []), **kw)


# A hood's cross-section (its corners x, y, left foot to right foot): `half` wide, walls from y0, its top edges rounded
# to `radius` in three flats.
def arched(half, y0, top, radius):
    left = [(-half, y0)] + [(-half + radius * (1 - math.cos(math.radians(t))), top - radius + radius * math.sin(math.radians(t))) for t in (0, 30, 60, 90)]
    return left + [(-a, b) for a, b in reversed(left)]


# A skin stretched between two cross-sections with as many corners each, one at z0 and one at z1, open underneath and
# at both ends unless `cap` asks for the end at z1. Faces: one for each edge of the section, left foot to right foot,
# then the cap. Every face is flat as long as matching edges of the two sections are parallel.
def loft(name, group, mat, s0, z0, s1, z1, cap=False, **kw):
    a, b = [V(x, y, z0) for x, y in s0], [V(x, y, z1) for x, y in s1]
    polys = [[a[i], a[i + 1], b[i + 1], b[i]] for i in range(len(a) - 1)]
    solid(name, group, mat, polys + ([b] if cap else []), **kw)


def whole(*tags):
    for face in ELEMENTS[-1]["faces"]:
        if face.tag in tags:
            face.region.spec["whole"] = True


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


# A fan in the hood's top, as EMD's are: a shroud, a ring standing on the roof with a dark floor inside it; in it the
# rotor, a hub and blades set at a pitch; and over that, level with the shroud's rim, a grille the rotor is seen
# through: two rings of wire lying on a cross of flat bars, a cap over the hub. The rotor is a group of its own,
# fan_<name>, the same every turn of one blade about the upright through its hub, which the entity code spins it about
# (FANS) and leaves out of what's solid. The shroud and the grille are walked over as the roof is.
def fan(name, group, x, y0, z, height, radius):
    rotor, top, bore = "fan_" + name, y0 + height, radius - FAN_WALL
    floor, under = 0.15, top - 0.7                  # the floor above the roof; the grille's underside
    ring(f"{name}_fan_shroud", group, "black", (x, y0, z), height, bore, radius, mats={"top": "steel", "inside": "shade"}, floor=floor)
    # The bars run into the shroud's wall; the one along the hood is in two, either side of the one across it.
    box(f"{name}_fan_bar_x", group, "steel", x - bore - 0.3, x + bore + 0.3, under, under + 0.4, z - 0.5, z + 0.5)
    for i, end in enumerate((-1, 1)):
        box(f"{name}_fan_bar_z{i}", group, "steel", x - 0.5, x + 0.5, under, under + 0.4, *sorted((z + end * 0.5, z + end * (bore + 0.3))))
    for i, share in enumerate((0.38, 0.7)):
        ring(f"{name}_fan_wire_{i}", group, "steel", (x, top - 0.4, z), 0.4, bore * share - 0.4, bore * share + 0.4)
    cylinder(f"{name}_fan_cap", group, "steel", "y", (x, top - 0.5, z), 0.5, 2.2, FAN_BLADES)
    # The rotor has the room between the floor and the grille, less a little: its blades are as steep as that lets
    # them be. Each is a flat sheet, wider at its tip, its leading edge up; its root is inside the hub.
    low, high = y0 + floor + 0.1, under - 0.1
    root, tip = 2.3, bore - 0.6
    chord = lambda r: 1.0 + 0.36 * r
    pitch = min(0.4, (high - low) / chord(tip))
    middle = V(x, (low + high) / 2, z)
    PIVOTS[rotor] = tuple(middle)
    FANS.append(dict(group=rotor, pivot=[x, z]))
    cylinder("hub", rotor, "gen", "y", (x, low, z), high - low, 2.6, FAN_BLADES)
    blades = []
    for i in range(FAN_BLADES):
        turn = 2 * math.pi * i / FAN_BLADES
        out, on = V(math.sin(turn), 0, math.cos(turn)), V(math.cos(turn), 0, -math.sin(turn))
        corner = lambda r, edge: middle + out * r + (on + V(0, pitch, 0)) * (edge * chord(r) / 2)
        blade = planar([corner(root, 1), corner(root, -1), corner(tip, -1), corner(tip, 1)], V(0, 1, 0) - on * pitch, "blade", "blade")
        blade.region.spec["edges"] = False
        blades.append(blade)
    element("blades", rotor, "mesh", blades, None)


def build():
    frame, hood, cab, nose, rails = "body/frame", "body/hood", "body/cab", "body/nose", "body/handrails"
    E, w1 = END, END - 1.6
    out_by = END - 213.3            # things at an end measured off the reference model stand this much further out: its frame is that much shorter
    g0, g1, g2, g3 = BANDS
    flatwall = lambda y, z: (0, y, z)
    # The paint's bands on a wall: `at` gives a point on it at a height and a place along.
    foot = lambda tag, z0, z1, at=flatwall: [(tag, "coat:black", at(g0, z0), at(DECK, z1)), (tag, "coat:gold", at(g1, z0), at(g0, z1))]
    bands = lambda tag, z0, z1, at=flatwall: [(tag, "coat:gold", at(g3, z0), at(g2, z1)), (tag, "coat:orange", at(g2, z0), at(g1, z1)), (tag, "coat:gold", at(g1, z0), at(g0, z1))]
    doors = lambda wall, z0, z1, n, y0, y1: [(wall, "panel", (0, y0, z0 + (z1 - z0) * i / n), (0, y1, z0 + (z1 - z0) * (i + 1) / n)) for i in range(n)]
    lr = lambda side: "l" if side < 0 else "r"
    span = lambda side, a, b: (min(side * a, side * b), max(side * a, side * b))

    # ---- the underframe: the walkway slab, its edge the sill with the yellow stripe along it, on the underframe,
    # which is shallower over the trucks. Each end: a platform between two step wells, wider again past them and its
    # end cut back at the corners, the end plate under it (lower corners cut back). A step well: its back a wall on
    # the slant in plan, three treads each higher and further in, the pilot's stepped side behind them, the treads'
    # outer edges white.
    box("deck", frame, "steel", -HALF, HALF, SLAB, DECK, -WELL, WELL, mats={"east": "gold", "west": "gold"})
    box("underframe", frame, "black", -SILL_W, SILL_W, SILL, SLAB, -OVER_TRUCK, OVER_TRUCK)
    slant = WELL_SLANT
    near = lambda a: WELL + (HALF - a) * slant            # the well's back wall, the side the steps are on: how far along, this far across
    far = lambda a: near(a) - 1.7
    yellow = {"side%d" % i: "gold" for i in range(8)}
    for end, e in ((-1, "front"), (1, "rear")):
        z = lambda a, b: (min(end * a, end * b), max(end * a, end * b))
        zz = lambda pts: [(a, end * b) for a, b in pts]
        out = "north" if end < 0 else "south"
        box(f"underframe_{e}", frame, "black", -SILL_W, SILL_W, TRUCK_ROOM, SLAB, *z(OVER_TRUCK, WELL))
        prism(f"underframe_end_{e}", frame, "black", zz([(SILL_W, WELL), (SILL_W, far(SILL_W)), (17.1, far(17.1)), (-17.1, far(17.1)), (-SILL_W, far(SILL_W)), (-SILL_W, WELL)]),
              TRUCK_ROOM, SLAB, axis="y")
        # Behind the end plate the pilot is closed in: three blocks, each narrower than the one under it, their sides the steps' risers.
        for i, (half, y0, y1) in enumerate(((24.2, 9.8, 17.5), (PLATFORM_W, 17.5, 25.2), (17.1, 25.2, DECK - 1.3))):
            box(f"pilot_{e}_{i}", frame, "black", -half, half, y0, y1, *z(near(24.2), w1))
        prism(f"platform_taper_{e}", frame, "steel", zz([(-HALF, WELL), (HALF, WELL), (PLATFORM_W, near(PLATFORM_W)), (-PLATFORM_W, near(PLATFORM_W))]), SLAB, DECK, axis="y", mats=yellow)
        box(f"platform_{e}", frame, "steel", -PLATFORM_W, PLATFORM_W, DECK - 1.3, DECK, *z(near(PLATFORM_W), w1), mats={"east": "white", "west": "white"})
        prism(f"platform_end_{e}", frame, "steel", zz([(-24.2, w1), (24.2, w1), (24.2, E + 5.2), (8.4, E + 7.8), (-8.4, E + 7.8), (-24.2, E + 5.2)]), SLAB, DECK, axis="y",
              mats={**yellow, "east": "gold", "west": "gold", out: "gold"})
        prism(f"end_plate_{e}", frame, "black", [(-31.4, 28.2), (-31.4, 9.8), (-20, 4.1), (20, 4.1), (31.4, 9.8), (31.4, 28.2), (29.8, 29.8), (-29.8, 29.8)], *z(w1, E))
        box(f"end_plate_top_{e}", frame, "black", -24.2, 24.2, 29.8, SLAB, *z(w1, E))
        for side in (-1, 1):
            s = lr(side)
            x = lambda a, b: span(side, a, b)
            xz = lambda pts: [(side * a, end * b) for a, b in pts]
            treads = ((11.1, 24.2, 31.4), (18.8, 20.7, 27.8), (26.5, 17.1, 24.2))        # its top, its inner edge, its outer edge
            for i, (top, inner, outer) in enumerate(treads):
                prism(f"step_{e}_{s}{i}", frame, "steel", xz([(inner, near(inner)), (outer, near(outer)), (outer, w1), (inner, w1)]), top - 1.3, top, axis="y",
                      mats={"east" if side > 0 else "west": "white"})
                reach = HALF if i == 0 else treads[i - 1][1]
                prism(f"well_back_{e}_{s}{i}", frame, "black", xz([(inner, near(inner)), (reach, near(reach)), (reach, far(reach)), (inner, far(inner))]),
                      top - 1.3 if i == 0 else treads[i - 1][0] + 6.4, SLAB, axis="y")
            # Under them a fourth, hung below the well: the three are the real locomotive's, whose lowest is 16 px above
            # the track's floor, and a player steps 13.6. It's a rise below the lowest and under its outer part, the
            # well's back carried down to it and a strap from the end plate at its other end.
            top, inner = treads[0][0] - 7.7, treads[1][2]
            prism(f"step_{e}_{s}low", frame, "steel", xz([(inner, near(inner)), (HALF, near(HALF)), (HALF, w1), (inner, w1)]), top - 1.3, top, axis="y",
                  mats={"east" if side > 0 else "west": "white"})
            prism(f"well_back_{e}_{s}low", frame, "black", xz([(inner, near(inner)), (HALF, near(HALF)), (HALF, far(HALF)), (inner, far(inner))]), top - 1.3, treads[0][0] - 1.3, axis="y")
            box(f"step_strap_{e}_{s}", frame, "black", *x(30, 31.4), top, treads[0][0] - 1.3, *z(w1 - 0.6, w1))
            # The jacking pad under the sill, just inside the truck's centre.
            prism(f"jacking_pad_{e}_{s}", frame, "black", [(side * a, b) for a, b in ((SILL_W, 26.5), (HALF, 26.5), (HALF, 28.9), (HALF - 1.2, SLAB), (SILL_W, SLAB))], *z(132.8, 143.2))
        box(f"striker_{e}", frame, "black", -5.5, 5.5, 13.5, 23.5, *z(E, E + 2.5), decals=[(out, "dot", (-3, 16, 0), (3, 20.6, 0))])
        box(f"coupler_carrier_{e}", frame, "steel", -4, 4, 12.5, 13.5, *z(E, E + 4))
        PIVOTS[f"coupler_{e}"] = (0, COUPLER_Y, end * E)
        coupler(f"coupler_{e}", end * E, end, COUPLER_Y)
    # The plow, ahead of the front end plate: a sheet, raked forward at its foot and swept back to each side, narrower
    # at its foot; over it at each side a wing and a small tab beside the coupler, open between them where the hoses
    # hang, and along the top of both a lip leaning forward, taller towards the side. Open over the coupler.
    thick = V(0, 0, 0.6)
    def sheet(name, quad):
        quad = [V(*q) for q in quad]
        solid(name, frame, "black", [quad, [q + thick for q in quad]] + [[quad[k], quad[(k + 1) % 4], quad[(k + 1) % 4] + thick, quad[k] + thick] for k in range(4)])
    rows = ((2.1, 10.8, 24.3), (3.5, 9.0, 26.2), (4.9, 8.0, 30.1), (8.7, 5.6, 30.7), (12.5, 4.9, 31.4))           # height, how far ahead of the plate at the middle, half its width
    sweep = 0.133                                                                             # how far back it stands for each px across
    blade = lambda a, row: (a, row[0], -(E + row[1]) + sweep * abs(a))
    for side in (-1, 1):
        for i, (r0, r1) in enumerate(zip(rows, rows[1:])):
            sheet(f"plow_{lr(side)}{i}", [blade(0, r0), blade(side * r0[2], r0), blade(side * r1[2], r1), blade(0, r1)])
        top = rows[-1]
        mid = lambda a, y: (a, y, blade(a, top)[2] - 0.15 * (y - top[0]))
        lip = lambda a, y: (a, y, mid(a, 15.8)[2] - 0.7 * (y - 15.8))
        sheet(f"plow_wing_{lr(side)}", [blade(side * 20.4, top), blade(side * 31.4, top), mid(side * 31.4, 15.8), mid(side * 20.4, 15.8)])
        sheet(f"plow_tab_{lr(side)}", [blade(side * 6.9, top), blade(side * 12.1, top), mid(side * 12.1, 15.8), mid(side * 6.9, 15.8)])
        sheet(f"plow_lip_{lr(side)}", [mid(side * 6.9, 15.8), mid(side * 31.4, 15.8), lip(side * 31.4, 19.5), lip(side * 6.9, 16.0)])
        x = lambda a, b: span(side, a, b)
        box(f"ditch_light_{lr(side)}", frame, "gold", *x(13.6, 18.2), DECK, 39.9, -(E + 5.5), -(E + 1.7), decals=[("north", "lamp", (side * 13.6, 39.9, 0), (side * 18.2, 35.3, 0))])
        LIGHTS.append(dict(name=f"ditch_light_front_{lr(side)}", at=[side * 15.9, 37.6, -(E + 5.5)], facing="-z", size=[3, 3]))
    # Between the trucks: the fuel tank, round at its lower corners; an air reservoir each side under the walkway; a
    # bell under the left sill ahead of the tank.
    tank = [(24.9, 23.2), (30.5, 20.3), (31.6, 17.3), (31.2, 13.0), (30.0, 10.1), (28.1, 7.7), (25.6, 5.8), (22.7, 4.6), (19.6, 4.2)]
    prism("fuel_tank", frame, "black", [(-a, b) for a, b in tank] + tank[::-1], -60.8, 73.6)
    box("fuel_tank_top", frame, "black", -SILL_W, SILL_W, 23.2, SILL, -60.8, 73.6)
    for side in (-1, 1):
        cylinder("reservoir_" + lr(side), frame, "black", "z", (side * 28.2, 27.55, -3), 76, 4, 8, flat=True)
    cylinder("bell", frame, "black", "y", (-30.1, 22.8, -66.2), 5.4, 3.0, 8, caps=("hole", "plain"), radius_end=1.7)
    box("bell_yoke", frame, "black", -32, -28.2, 28.2, SLAB, -68.1, -64.3)

    # ---- the nose. In plan its side walls run forward from the cab to its front corners and two faces come in from
    # there to a ridge on the middle line; its top is flat down the middle and slopes off each side to the walls.
    # Rounded where the walls meet the front faces and the shoulders, and all along the front's top edge.
    # There's a way through it, left of the middle, from the door in its left front face to the cab: the door, a group
    # of its own, hung at its outer edge and swinging in against the passage's left wall; inside it the walkway's own
    # floor for as far as the door swings, then a step up that runs on under the windshield into a stairwell in the
    # cab's floor, where a second step up is the floor. So the nose is made as what's left of it: all of it left of
    # the passage, all of it right (in two, at the middle pane's edge), and over the passage the head of the doorway
    # and a roof (in two as well). Each piece ends just inside the cab's front, which is a V: the pieces are cut to it.
    tip, corner = NOSE
    wall, flat = SHOULDER
    back = CAB[0] + ROUND           # where the cab's own walls start, behind its rounded front corners
    fz = lambda a: tip + (corner - tip) * abs(a) / HALF            # a front face's place along, this far across
    # The cab's front: a V in plan from the side walls to a point on the middle line, cut flat across the middle.
    c0, c1 = CAB
    point = c0 - VEE
    cz = lambda a: point + VEE * abs(a) / HALF                 # the V's place along, this far across
    zn = cz(PANE)
    vee = lambda side: ((side * VEE, 0, -HALF), -HALF * point)
    pane = ((0, 0, -1), -zn)
    unit = lambda plane: (V(*plane[0]) / np.linalg.norm(plane[0]), plane[1] / np.linalg.norm(plane[0]))
    # What of a solid is ahead of one of those planes, and half a pixel past it: it ends inside the cab's wall there.
    ahead = lambda faces, plane: cut(faces, -unit(plane)[0], -(unit(plane)[1] - 0.5), "lining")
    planes = {"down": ((0, -1, 0), -DECK), "top": ((0, 1, 0), NOSE_TOP), "back": ((0, 0, 1), back)}
    rounds = []
    for side in (-1, 1):
        planes["wall", side] = ((side, 0, 0), HALF)
        planes["cut", side] = ((side * (NOSE_TOP - wall), HALF - flat, 0), HALF * (NOSE_TOP - wall) + wall * (HALF - flat))
        planes["front", side] = ((side * (corner - tip), 0, -HALF), -HALF * tip)
        rounds += [(("wall", side), ("cut", side), ROUND), (("wall", side), ("front", side), ROUND), (("front", side), "top", ROUND), (("front", side), ("cut", side), ROUND)]
    polys, hints, names = hull(planes, rounds)
    on = lambda a, b: (a, b, fz(a))
    shoulder = lambda side, a, z: (side * a, wall + (HALF - a) * (NOSE_TOP - wall) / (HALF - flat), z)       # a point on a sloping shoulder
    p0, p1 = PASSAGE
    head, ceiling, deep = 69.5, NOSE_TOP - 1, -201.5        # the doorway's head, under the front's rounded top edge; the passage's ceiling behind it; how far back the head is that low
    marks = [(names["front", -1], "panel", on(p0, head), on(p1, DECK))]                                     # the nose door's outline
    for side in (-1, 1):
        s = lr(side)
        marks += [(names["front", side], f"bib:{s}", on(0, DECK + 11), on(side * HALF, DECK)),
                  (names["front", side], f"board_num:{ROAD_NUMBER}", on(side * 13.9, 63.5), on(side * 30.1, 56.5)),
                  (names["front", side], f"frame:black:{s}", on(0, 55.75), on(side * 13.3, 49.75)),          # half of the blank box across the ridge
                  (names["cut", side], "coat:black", shoulder(side, flat, back), shoulder(side, 23.7, tip))]
        marks += foot(names["wall", side], corner, back)
        for i in range(3):
            marks += across(polys, names, (("wall", side), ("front", side), i), ("black", DECK, g0), ("gold", g0, g1))
    marks += [(names["front", -1], "sash", on(-12, 67.25), on(-6.5, 61.5))]                                 # the nose door's window
    # Each of its faces is one painting, which every piece that's left of it shows its own part of.
    whole_nose = skinned(polys, hints, names, "orange", marks, mats={"up": "black"}, bare={"down": "steel", "back": "lining"})
    carved("nose_l", nose, ahead(cut(whole_nose, (1, 0, 0), p0, "lining"), vee(-1)))
    carved("nose_m", nose, ahead(cut(cut(whole_nose, (-1, 0, 0), -p1, "lining"), (1, 0, 0), PANE, "lining"), pane))
    carved("nose_r", nose, ahead(cut(whole_nose, (-1, 0, 0), -PANE, "lining"), vee(1)))
    over = cut(cut(whole_nose, (-1, 0, 0), -p0, "lining"), (1, 0, 0), p1, "lining")
    carved("nose_door_head", nose, cut(cut(over, (0, -1, 0), -head, "lining"), (0, 0, 1), deep, "lining"))
    roof = cut(cut(over, (0, -1, 0), -ceiling, "lining"), (0, 0, -1), -deep, "lining")
    carved("nose_roof_l", nose, ahead(cut(roof, (1, 0, 0), -PANE, "lining"), vee(-1)))
    carved("nose_roof_r", nose, ahead(cut(roof, (-1, 0, 0), PANE, "lining"), pane))
    for side in (-1, 1):
        # Its side wall runs on over the cab's rounded corner to where the cab's own wall starts: a sliver, behind the cut.
        carved("nose_corner_" + lr(side), nose, cut(cut(whole_nose, (-side, 0, 0), -(HALF - 1), "lining"), unit(vee(side))[0], unit(vee(side))[1] - 0.5, "lining"))
    for side in (-1, 1):
        # A sand hatch lying on each shoulder at the front.
        prism("sand_hatch_" + lr(side), nose, "black", [(side * a, b) for a, b in ((21.1, shoulder(1, 21.1, 0)[1]), (21.7, 71.1), (16.9, 73.2), (flat, NOSE_TOP))], -198.5, -190.1)
    box("headlight_front", nose, "black", -2.3, 2.3, 61.1, 69.3, tip - 0.5, tip + 1.5, decals=[("north", "lensv", (-1.7, 61.5, 0), (1.7, 68.9, 0))])
    LIGHTS.append(dict(name="headlight_front", at=[0, 65.2, tip - 0.5], facing="-z", size=[4, 8]))
    # The door: the front face from the passage's one side to its other, a pixel through, its window clear in both
    # its faces. It turns on its inner corner at the outer edge, a little off the wall it comes to lie along.
    front = [face for face in whole_nose if face["name"] == ("front", -1)][0]
    lean = (corner - tip) / HALF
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
                                                   ("inner", "sash", (-12, 67.25, fz(12) + through), (-6.5, 61.5, fz(6.5) + through))])
    hinge = (p0 + 0.25, fz(p0) + through)
    PIVOTS["door_nose"] = (hinge[0], DECK, hinge[1])
    NOSE_DOOR = dict(group="door_nose", hinge=[hinge[0], round(hinge[1], 3)], swing=-round(90 + math.degrees(math.atan(lean)), 2))
    # The step, where the door's swing ends: on under the windshield into the cab's stairwell.
    box("nose_step_0", nose, "lining", p0, p1, DECK, NOSE_STEP, -192.5, STAIRWELL, mats={"up": "floor"})
    # Grab irons, each a bar standing off its face on two legs and hanging a little below them: four rungs up the
    # right face beside the ridge, a low one at each front corner, and a long one along each shoulder.
    def rung(name, mat, at, off, a0, a1, y):
        p0, p1 = V(*at(a0, y + 2.0)), V(*at(a1, y + 2.0))
        drop = off * 1.6 + V(0, -1.5, 0)
        tube(name, rails, mat, [p0, p0 + drop, p1 + drop, p1], 0.9, caps=(False, False))
    face_out = lambda side: V(side * (corner - tip), 0, -HALF) / math.hypot(HALF, corner - tip)
    for i, y in enumerate((37.0, 45.7, 54.4, 63.1)):
        rung(f"nose_rung_{i}", "black" if i == 0 else "orange", on, face_out(1), 6.3, 14.1, y)
    for side in (-1, 1):
        rung("corner_grab_" + lr(side), "black", on, face_out(side), side * 20.4, side * 28.2, 39.6)
        a, b = shoulder(side, 29.3, -179.0), shoulder(side, 29.3, -191.5)
        up = V(side * 1.0, 2.1, 0)
        tube("shoulder_grab_" + lr(side), rails, "orange", [V(*a), V(*a) + up + V(0, 0, -1.6), V(*b) + up + V(0, 0, 1.6), V(*b)], 0.9, caps=(False, False))

    # ---- the cab, a room on its raised floor. Its side and back walls are upright and a pixel through, with their
    # windows cut in them and glass in the windows: in each side wall a fixed pane, two sliding panes and a fixed
    # pane, the number under them, and one each side in the back wall, the right one in the door. The sliding panes
    # are a pair in one frame of bare aluminium, which stands proud of the wall, a pixel of wall between it and the
    # fixed pane either side; the fixed panes' frames are painted on the wall. The door is the back wall from the
    # hood to the cab's right
    # corner, a group of its own that swings in on its hinge at the corner: outside it are the two steps up from the
    # walkway. The front is a V in plan, cut flat across the middle from the nose's top up to the brow for the centre
    # pane, a larger pane on each of the V's faces, whose foot runs down towards the cab's corner as the nose's
    # shoulder under it does: a slab for each of the three, a pixel through, its pane clear in both its faces; the
    # front corners are rounded, a post in each. Under the middle pane and beside it the front is slabs more, which
    # stand each side of the way in from the nose and leave it open; the nose's step comes up through the floor
    # behind it. From the brow up the front runs on to its point, rounded into the roof, which is flat down the middle
    # and slopes off each side; inside the ceiling is flat at the brow. The walls and ceiling are lined a light grey
    # green, the floor dark.
    y0 = CAB_FLOOR
    planes = {"down": ((0, -1, 0), -DECK), "up": ((0, 1, 0), BROW), "back": ((0, 0, 1), c1), "pane": pane}
    rounds = []
    for side in (-1, 1):
        planes["wall", side] = ((side, 0, 0), HALF)
        planes["vee", side] = vee(side)
        rounds += [(("wall", side), ("vee", side), ROUND)]
    polys, hints, names = hull(planes, rounds)
    # The openings, each (from, to, foot, head) as it's painted: along the cab on the side walls, across it on the back wall.
    # In a side, front to back: a fixed pane 9 wide, a pixel of wall, the sliding pair's frame (a bar, a pane 8 wide, a
    # bar, a pane, a bar), a pixel of wall, a fixed pane. All of them 17 high.
    fixed_windows = [((0, 83.5, a), (0, 66.5, b)) for a, b in ((-168.3, -159.3), (-138.3, -129.3))]
    sliding_windows = [((0, 83.5 - SASH, a), (0, 66.5 + SASH, b)) for a, b in ((-157.3, -149.3), (-148.3, -140.3))]
    # An outer windshield pane: its top corner at its inner end, at the passage's edge, and its foot's at the corner.
    drooped_pane = lambda side, off=V(0, 0, 0): (f"sash:{DROOP[0]}:{DROOP[1]}", tuple(V(-side * p0, 83.25, cz(p0)) + off),
                                                 tuple(V(side * (15.2 - p0), 72.75 - DROOP[0], cz(15.2 - p0)) + off))
    rear_door = (HALF - 13.2, HALF, y0, BROW)
    rear_door_window, rear_window = ((22.2, 77.7, c1), (29.7, 64.8, c1)), ((-29.7, 83.5, c1), (-22.2, 71, c1))
    crosswise = lambda h, z: ((h[0], h[2], z), (h[1], h[3], z))     # an opening's corners on an end wall
    glass = [("north", "sash", (-8.9, 83.25, zn), (8.9, 74.5, zn))]
    for side in (-1, 1):
        wall_ = names["wall", side]
        glass += [(names["vee", side],) + drooped_pane(side)]
        glass += foot(wall_, c0, c1)
        glass += [(wall_, "sash") + h for h in fixed_windows] + [(wall_, "pane") + h for h in sliding_windows]
        glass += [(wall_, f"numbig:black:{ROAD_NUMBER}", (0, 64, -162.5), (0, 54, -132.5))]
    glass += [("south", "coat:black", (-HALF, g0, c1), (HALF, DECK, c1)), ("south", "coat:gold", (-HALF, g1, c1), (HALF, g0, c1)),
              ("south", "panel") + crosswise(rear_door, c1), ("south", "sash") + rear_door_window, ("south", "sash") + rear_window]
    # Each of its faces is one painting; its foot and its top, which are never seen, are painted as they're cut.
    whole_cab = skinned(polys, hints, names, "orange", glass, bare={"down": "shade", "up": "shade"}, plain=("east", "west"))
    skin = {face["name"]: face["skin"] for face in whole_cab}
    shape = {face["name"]: face["poly"] for face in whole_cab}
    # Up to the floor it's solid, but for the stairwell: left of it, right of it, and behind it between them. One
    # floor to look at.
    base = cut(whole_cab, (0, 1, 0), y0, "floor", key="floor")
    carved("cab_base_l", cab, cut(base, (1, 0, 0), p0, "lining"))
    carved("cab_base_r", cab, cut(base, (-1, 0, 0), -p1, "lining"))
    carved("cab_base_m", cab, cut(cut(cut(base, (-1, 0, 0), -p0, "lining"), (1, 0, 0), p1, "lining"), (0, 0, -1), -STAIRWELL, "lining"))
    for part in ELEMENTS[-3:]:
        for face in part["faces"]:
            if face.tag == "floor":
                face.region.spec["edges"] = False
    # The side walls, from behind the rounded corners back; an opening is where its window is painted.
    opening = lambda painting, h, way, style="round": tuple(sorted(q[way] for q in painted(painting, *h))) + tuple(sorted(q[1] for q in painted(painting, *h))) + (style,)
    side_skins = {}
    for side, facing in ((-1, "west"), (1, "east")):
        x = side * HALF
        start = min(q[2] for q in shape["wall", side])
        side_skins[x] = skin["wall", side]
        inside = Skin([V(x - side, y0, start), V(x - side, y0, c1 - 1), V(x - side, BROW, c1 - 1), V(x - side, BROW, start)], (-side, 0, 0), "lining")
        panes = [opening(skin["wall", side], h, 2, "square") for h in sliding_windows]
        shell_wall("x", x, -side, skin["wall", side], inside,
                   [dict(name=f"cab_wall_{facing}", group=cab, rect=(start, c1 - 1, y0, BROW), holes=[opening(skin["wall", side], h, 2) for h in fixed_windows] + panes)])
        # The sliding panes' frame, on the wall round their two openings: a bar over them, one under, and three uprights.
        (a0, a1, sill, lintel), (b0, b1) = panes[0][:4], panes[1][:2]
        for name, z0, z1, low, high in (("head", a0 - SASH, b1 + SASH, lintel, lintel + SASH), ("sill", a0 - SASH, b1 + SASH, sill - SASH, sill),
                                        ("front", a0 - SASH, a0, sill, lintel), ("middle", a1, b0, sill, lintel), ("rear", b1, b1 + SASH, sill, lintel)):
            box(f"sliding_window_{name}_{lr(side)}", cab, "bright", *span(side, HALF, HALF + SASH), low, high, z0, z1)
    # The back wall: the wall from the left corner to the door, and the door, hung at the right corner.
    end_corners = lambda z: [V(-HALF, y0, z), V(HALF, y0, z), V(HALF, BROW, z), V(-HALF, BROW, z)]
    shell_wall("z", c1, -1, skin["back"], Skin(end_corners(c1 - 1), (0, 0, -1), "lining", decals=[("panel",) + crosswise(rear_door, c1 - 1)]),
               [dict(name="cab_wall_rear", group=cab, rect=(-HALF, rear_door[0], y0, BROW), holes=[opening(skin["back"], rear_window, 0)]),
                dict(name="leaf", group="door_rear", rect=rear_door, holes=[opening(skin["back"], rear_door_window, 0)])], ends=side_skins)
    PIVOTS["door_rear"] = (rear_door[1] - 1, y0, c1 - 1)
    DOORS.update(rear_cab_door=dict(group="door_rear", hinge=[rear_door[1] - 1, c1 - 1], swing=-90), nose_door=NOSE_DOOR)
    # The front, from the floor up: what of the cab's shape is within a pixel of each of its three faces, the two on the
    # V between the middle pane's edge and the rounded corner. Each of those two is cut where the passage's outer
    # edge is (and as far across on the right). Outside there it's a windshield, one piece from the floor to the brow,
    # so its pane can come down past the passage's ceiling: painted clear inside as it is outside. Inside there, a
    # jamb beside the middle pane: on the left only what's above the passage's ceiling. And a post in each corner:
    # what's ahead of the side wall's end and outside the V's face's.
    room = cut(whole_cab, (0, -1, 0), -y0, "lining")
    for side in (-1, 1):
        s = lr(side)
        n, d = unit(vee(side))
        run = side * V(-n[2], 0, n[0])                          # along the face, towards the side wall
        end = max(float(run @ q) for q in shape["vee", side])   # where it ends at the rounded corner
        carved(f"cab_post_{s}", cab, cut(cut(room, (0, 0, 1), min(q[2] for q in shape["wall", side]), "lining"), -run, -end, "lining"))
        slab = cut(cut(cut(room, -n, -(d - 1), "lining", key="inner"), run, end, "lining"), (-side, 0, 0), -PANE, "lining")
        carved(f"windshield_{s}", cab, cut(slab, (-side, 0, 0), p0, "lining"), decals=[("inner",) + drooped_pane(side, -n)])
        jamb = cut(slab, (side, 0, 0), -p0, "lining")
        carved(f"cab_jamb_{s}", cab, cut(jamb, (0, -1, 0), -ceiling, "lining") if side < 0 else jamb)
    slab = cut(cut(cut(room, (0, 0, 1), zn + 1, "lining", key="inner"), (1, 0, 0), PANE, "lining"), (-1, 0, 0), PANE, "lining")
    carved("windshield_m", cab, cut(slab, (0, -1, 0), -ceiling, "lining"), decals=[("inner", "sash", (-8.9, 83.25, zn + 1), (8.9, 74.5, zn + 1))])
    carved("cab_dash_m", cab, cut(cut(slab, (0, 1, 0), ceiling, "lining"), (-1, 0, 0), -p1, "lining"))
    planes = {"down": ((0, -1, 0), -BROW), "top": ((0, 1, 0), CAB_ROOF), "back": ((0, 0, 1), c1)}
    rounds = []
    for side in (-1, 1):
        planes["wall", side] = ((side, 0, 0), HALF)
        planes["eave", side] = ((side * (CAB_ROOF - EAVE), HALF - ROOF_FLAT, 0), HALF * (CAB_ROOF - EAVE) + EAVE * (HALF - ROOF_FLAT))
        planes["vee", side] = vee(side)
        rounds += [(("wall", side), ("vee", side), ROUND), (("vee", side), "top", ROUND), (("vee", side), ("eave", side), ROUND)]
    polys, hints, names = hull(planes, rounds)
    solid("cab_roof", cab, "orange", polys, hints=hints, decals=[("down", "coat:lining", (1 - HALF, BROW, zn + 1), (HALF - 1, BROW, c1 - 1))])
    for side in (-1, 1):
        s = lr(side)
        # A grab iron over each front pane, standing off the cab's front: level, then running down to the brow at the corner.
        tube(f"front_grab_{s}", rails, "orange", [(side * a, b, c) for a, b, c in ((2.8, 89.7, cz(2.8)), (2.6, 89.7, -184.3), (19.2, 89.7, -179.2), (27.4, 85.6, -176.0), (27.9, 85.3, cz(27.9)))],
             1.0, caps=(False, False))
        # An awning over the side windows: a strip on the wall and a sheet sloping out from it, shorter at its edge.
        box(f"awning_strip_{s}", cab, "orange", *span(side, HALF, HALF + 0.4), 85.3, EAVE, -170.7, -126.8)
        a, b = HALF + 0.4, HALF + 5.7
        top = [V(side * a, 85.9, -168.7), V(side * b, 83.0, -167.2), V(side * b, 83.0, -130.4), V(side * a, 85.9, -128.9)]
        low = [q - V(0, 0.6, 0) for q in top]
        solid(f"awning_{s}", cab, "orange", [top, low] + [[top[k], top[(k + 1) % 4], low[(k + 1) % 4], low[k]] for k in range(4)])

    # The engineer's chair, on the floor by the right side windows and facing the front: a plate on the floor, a post,
    # the seat on it with a low back and a headrest, and an arm each side, fixed to the back's side and carried on a
    # bracket off the seat's. All of it turns on the post.
    kx, kz = CHAIR
    chair = "chair_engineer"
    PIVOTS[chair] = (kx, y0, kz)
    box("base", chair, "gen", kx - 3, kx + 3, y0, y0 + 0.8, kz - 3, kz + 3)
    cylinder("post", chair, "gen", "y", (kx, y0 + 0.8, kz), SEAT - 4 - (y0 + 0.8), 1.2, 8, caps=(None, None))
    box("seat", chair, "seat", kx - 4.5, kx + 4.5, SEAT - 4, SEAT, kz - 5, kz + 4)
    box("back", chair, "seat", kx - 4, kx + 4, SEAT, SEAT + 9, kz + 3.5, kz + 5.5)
    box("headrest_post", chair, "gen", kx - 0.5, kx + 0.5, SEAT + 9, SEAT + 9.8, kz + 4.1, kz + 4.9)
    box("headrest", chair, "seat", kx - 2.5, kx + 2.5, SEAT + 9.8, SEAT + 12.8, kz + 3.8, kz + 5.4)
    for side, s in ((-1, "l"), (1, "r")):
        box(f"arm_{s}", chair, "seat", *sorted((kx + side * 4, kx + side * 5.5)), SEAT + 3.6, SEAT + 5, kz - 3, kz + 5.5)
        box(f"arm_bracket_{s}", chair, "gen", *sorted((kx + side * 4.5, kx + side * 5.3)), SEAT - 1.5, SEAT + 3.6, kz + 1.5, kz + 3.5)

    # The control stand, the MP15DC's: on the floor right of the stairwell, between it and the engineer's chair, its
    # end a pixel off the front wall. It stands side on to the cab, its
    # face looking across at the engineer, who sits beside its back end. It's in two parts of one width, the front
    # one twice as long as the back one. Along the face, a pedestal the stand's whole length. On it at the back end,
    # by the engineer, a tall box (its gauges still to come). On it at the front end the wing, the controller: a
    # lower box whose face is turned a little to the
    # engineer, standing further out over the pedestal the nearer the front wall, with the three handles on it, at the
    # engineer's left hand as they sit (the horn's lever and the bell's knob are on the tall box's face, nearer
    # still); and on the wing the gauge panel, set back a little from its face and leaning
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
    # in. Top, the dynamic brake, well towards the engineer's end of the face (the left, looking at it); under it and
    # towards the far end, the throttle; under the throttle, the reverser, smaller. The face is the wing's, which
    # isn't square to the stand: places on it are so far along it from its middle (towards the engineer) and so far
    # out from it.
    length = math.hypot(out, split - sz0)
    run, square = ((-out) / length, (split - sz0) / length), ((split - sz0) / length, out / length)
    on = lambda far, off: (face + out / 2 + run[0] * far + square[0] * off, (sz0 + split) / 2 + run[1] * far + square[1] * off)
    units = dict(brake=(deck + 10.5, 2.9, 7, 1.5), throttle=(deck + 6.5, -2.9, 7, 1.5), reverser=(deck + 2.5, -2.9, 6, 1.4))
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
                for corner_ in part_face.verts:
                    if id(corner_) not in turned:
                        turned.add(id(corner_))
                        a, c = corner_[0] - shaft, corner_[2] - z
                        corner_[0], corner_[2] = shaft + a * cos - c * sin, z + a * sin + c * cos
                n = part_face.n
                part_face.n = V(n[0] * cos - n[2] * sin, n[1], n[0] * sin + n[2] * cos)
        return [round(shaft, 3), round(z, 3)]

    # The dynamic brake swings from the engineer's end of its slot (off) to the far end (full on); the throttle from
    # the far end (idle) back towards the engineer (the last notch); the reverser from the engineer's end (reverse)
    # through the middle (neutral) to the far end (forward), the way the locomotive goes.
    LEVERS.update(throttle=dict(group="lever_throttle", pivot=handle("lever_throttle", units["throttle"][0], units["throttle"][1], 1.3, 4.6, 0.95), swing=SWINGS["throttle"]),
                  reverser=dict(group="lever_reverser", pivot=handle("lever_reverser", units["reverser"][0], units["reverser"][1], 1.0, 2.8, 0.75), swing=SWINGS["reverser"]),
                  brake=dict(group="lever_brake", pivot=handle("lever_brake", units["brake"][0], units["brake"][1], 1.3, 4.6, 0.95), swing=SWINGS["brake"]))

    # On the tall box's face, by the engineer: the horn's lever near its top, a thin arm straight out of the face with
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

    # ---- the hood, in three lengths: the electrical cabinet, the taller section behind it, and the engine's and
    # radiators' hood, whose top edges are rounded and whose back end comes to a point in plan. Black, with the
    # orange band between its two stripes.
    h0, h1, h2 = HOOD
    k0, k1, ktop = HATCH
    def walls(z0, z1, extra=()):
        marks = list(extra)
        for wall_ in ("east", "west"):
            marks += bands(wall_, z0, z1)
        return marks
    low = {"east": 38.25, "west": 41.25}            # the doors' foot: on the left they stand on the duct
    marks = []
    for wall_ in ("east", "west"):
        marks += doors(wall_, h0 + 1.8, k0 - 0.7, 2, low[wall_], 88)
    box("hood_cabinet", hood, "black", -HOOD_W, HOOD_W, DECK, HOOD_TOP, h0, k0, decals=walls(h0, k0, marks))
    whole("east", "west")
    marks = []
    for wall_ in ("east", "west"):
        marks += [(wall_, "mesh", (0, 81.5, -105.4), (0, 64.75, -71.9))]
        marks += doors(wall_, -104, -73, 3, low[wall_], 62) + doors(wall_, -71, -35, 3, low[wall_], 74) + doors(wall_, -33, k1 - 0.5, 2, low[wall_], 80)
    box("hood_tall", hood, "black", -HOOD_W, HOOD_W, DECK, ktop, k0, k1, decals=walls(k0, k1, marks))
    whole("east", "west")
    planes = {"down": ((0, -1, 0), -DECK), "top": ((0, 1, 0), HOOD_TOP), "start": ((0, 0, -1), -k1)}
    rounds = []
    for side in (-1, 1):
        planes["wall", side] = ((side, 0, 0), HOOD_W)
        planes["end", side] = ((side * (h2 - h1), 0, HOOD_W), HOOD_W * h2)
        rounds += [(("wall", side), "top", HOOD_ROUND), (("end", side), "top", HOOD_ROUND)]
    polys, hints, names = hull(planes, rounds, skip=("down", "start"))
    vx = lambda z: HOOD_W * (h2 - z) / (h2 - h1)                    # the back end's faces: how far across, this far along
    vz = lambda a: h2 - (h2 - h1) * abs(a) / HOOD_W
    marks = []
    for wall_ in ("east", "west"):
        marks += doors(wall_, -8, 84, 8, low[wall_], 80) + doors(wall_, 88, 188, 4, low[wall_], 69)
        marks += [(wall_, "frame:black", (0, 66.25, -6), (0, 51.25, 86))]                                   # the blank box where the name goes
    for side in (-1, 1):
        tag = names["end", side]
        marks += bands(tag, h1, h2, lambda y, z: (side * vx(z), y, z))
        marks += [(tag, f"numsmall:black:{ROAD_NUMBER}", (side * 3.5, 67.25, vz(3.5)), (side * 16.9, 62.25, vz(16.9)))]       # between two rungs
    solid("hood_engine", hood, "black", polys, hints=hints, decals=walls(k1, h1, marks))
    whole("east", "west")
    box("headlight_rear", hood, "black", -5.6, 5.6, 78.3, 84.7, 196.5, 201.5, decals=[("south", "lamp", (-4.6, 84, 0), (-0.4, 79, 0)), ("south", "lamp", (0.4, 84, 0), (4.6, 79, 0))])
    LIGHTS.append(dict(name="headlight_rear", at=[0, 81.5, 201.5], facing="+z", size=[9, 4]))
    box("sand_cap", hood, "black", -2.1, 2.1, HOOD_TOP, 95.3, 191.1, 195.3)
    # Rungs up the back end: a ladder on the left face, two on the right; those on the orange band orange.
    for side, heights in ((-1, (40.1, 49.3, 58.5, 67.7, 76.9, 86.1)), (1, (40.1, 49.3))):
        end_out = V(side * (h2 - h1), 0, HOOD_W) / math.hypot(HOOD_W, h2 - h1)
        for i, y in enumerate(heights):
            rung(f"rear_rung_{lr(side)}{i}", "orange" if g1 < y < g2 else "black", lambda a, b: (a, b, vz(a)), end_out, side * 7.2, side * 15.2, y)

    # On the hood's sides: the dynamic brake's grilles standing a little proud, high in the taller section; the
    # radiators' screens, two in a frame high on each side; the hand brake's wheel on the right.
    for side, wall_ in ((-1, "west"), (1, "east")):
        s = lr(side)
        x = lambda a, b: span(side, a, b)
        box(f"brake_grille_{s}", hood, "black", *x(HOOD_W, HOOD_W + 0.7), 76.45, ktop - 0.05, -71.9, -33.4, decals=[(wall_, "louvres", (0, 93.25, -70.2), (0, 78.15, -35.1))])
        whole(wall_)
        box(f"radiator_screens_{s}", hood, "black", *x(HOOD_W, HOOD_W + 0.7), 71.05, 88.65, 86.6, 190.2,
            decals=[(wall_, "mesh", (0, 86.95, a), (0, 72.75, b)) for a, b in ((88.2, 136.7), (140.1, 188.6))])
        whole(wall_)
    cylinder("hand_brake", hood, "black", "x", (HOOD_W, 59.8, 159.3), 2.4, 5.3, 12, caps=(None, "wheel"), cap_mat="steel")
    # On its top: the dynamic brake's fan, the hatch behind it (its sides and its front sloping) and the exhaust on
    # the taller section; the horns; the radiators' three fans. Each fan's rotor is a group of its own (see fan).
    fan("dynamic_brake", hood, 0, ktop, -85.3, 1.7, 11.3)
    planes = {"down": ((0, -1, 0), -ktop), "top": ((0, 1, 0), 98.2), "back": ((0, 0, 1), -35.5), "front": ((0, 3.7, -3.3), 3.7 * ktop + 3.3 * 68.7)}
    for side in (-1, 1):
        planes["side", side] = ((side * 3.3, 3.4, 0), 3.3 * 13.4 + 3.4 * ktop)
    polys, hints, names = hull(planes, skip=("down",))
    solid("brake_hatch", hood, "black", polys, hints=hints, decals=[("up", "dot", (0.5, 98.2, -51), (6.7, 98.2, -44.7))])
    box("exhaust", hood, "black", -15.1, 15.1, ktop, 97, -31.5, -10.5, decals=[("up", "hole", (-10, 97, -24.7), (10, 97, -17.1))])
    EXHAUSTS.append([0, 97.4, -20.9])
    box("horn_post", hood, "black", -1, 1, HOOD_TOP, HOOD_TOP + 3.2, 84.3, 85.9)
    for i, (a, z0, z1) in enumerate(((3.1, 85, 74), (-3.1, 85, 76.5), (0, 85, 90))):
        wide = ("hole", None) if z1 < z0 else (None, "hole")
        cylinder(f"horn_{i}", hood, "black", "z", (a, HOOD_TOP + 3.6, min(z0, z1)), abs(z1 - z0), 1.6 if z1 < z0 else 0.7, 8, caps=wide, radius_end=0.7 if z1 < z0 else 1.6)
    for i, zc in enumerate((109.25, 138.55, 167.75)):
        fan(f"radiator_{i}", hood, 0, HOOD_TOP, zc, 4.5, 12.6)

    # Beside the hood. On the left a duct raises the walkway from the cab back to the radiators; on it a box and a
    # step behind the cab, and further back the blower's housing leaning against the hood, a shelf on two brackets
    # across its foot.
    # On the right two steps down from the cab's back door, a plate on the sill beside them.
    box("walk_duct", hood, "black", -HALF, -HOOD_W, DECK, 40.1, h0, 114.1, mats={"up": "steel"})
    ends = lambda tag, z, a0, a1: [(tag, "coat:black", (a0, g0, z), (a1, DECK, z)), (tag, "coat:gold", (a0, g1, z), (a1, g0, z))]
    box("walk_box_l", hood, "orange", -30.5, -HOOD_W, 40.1, 57.9, -115.4, -105, decals=foot("west", -115.4, -105) + ends("north", -115.4, -30.5, -HOOD_W) + ends("south", -105, -30.5, -HOOD_W))
    box("cab_step_l", hood, "steel", -27.5, -HOOD_W, 40.1, 43.2, h0, -115.4)
    lean_x = lambda y: -31.08 + (y - 40.1) * 0.25
    prism("blower_housing", hood, "black", [(-HOOD_W, 40.1), (lean_x(40.1), 40.1), (lean_x(71.5), 71.5), (-22.4, 73.1), (-21.0, 74.2), (-HOOD_W, 74.6)], -63.6, -43.5, mats={"side2": "gold", "side3": "gold"},
          decals=[("side1", "coat:gold", (lean_x(72), 72, -63.6), (lean_x(g2), g2, -43.5)), ("side1", "coat:orange", (lean_x(g2), g2, -63.6), (lean_x(g1), g1, -43.5)),
                  ("side1", "coat:gold", (lean_x(g1), g1, -63.6), (lean_x(g0), g0, -43.5))] +
                 [(tag, kind, (-31.1, a, z), (-HOOD_W, b, z)) for tag, z in (("north", -63.6), ("south", -43.5)) for kind, a, b in (("coat:gold", g3, g2), ("coat:orange", g2, g1), ("coat:gold", g1, g0))])
    box("blower_shelf", hood, "orange", -32.2, lean_x(47.9), 47.9, 48.5, -63.6, -43.5)
    for i, (z0, tag) in enumerate(((-63.6, "north"), (-44.1, "south"))):
        prism(f"blower_shelf_bracket_{i}", hood, "orange", [(lean_x(40.1), 40.1), (lean_x(47.9), 47.9), (-32.2, 47.9)], z0, z0 + 0.6,
              decals=ends("north", z0, -32.2, -29) + ends("south", z0 + 0.6, -32.2, -29))
    for i, (top, z0, z1) in enumerate(((43.7, h0, -117.1), (39, -117.1, -112.9))):
        box(f"cab_step_r{i}", hood, "steel", HOOD_W, 31.4, DECK, top, z0, z1, mats={"south": "white"})
    casting("cab_step_plate", hood, "orange", [(h0, DECK), (-111.2, DECK), (-111.2, 44.1), (-114.2, 49.9), (h0, 49.9)], 31.4, HALF, decals=foot("east", h0, -111.2))

    # ---- handrails: bars a px across standing just outside the sill on flat stanchions bolted to its face, each a
    # thin strap with a thicker head the rail runs through. Along
    # each side one climbs to the cab's back; the left one is higher over the duct and higher again past the box
    # and the blower's housing. At its back end each turns in over the walkway and comes down the step well's
    # corner, white, leaning out to the sill. Each end's corner has a white grab leaning the same way from the
    # bottom step, turning in black over the platform to a gap in the middle. Beside the nose a white grab comes up
    # from each front step and turns in to the nose's face.
    rx = HALF + 0.6
    lines = {1: [(-122.5, 66.9), (-117.4, 66.9), (-116.1, 66.3), (-108.0, 53.5), (-106.9, RAIL_Y)],
             -1: [(-122.5, 66.9), (-114.7, 66.9), (-113.5, 66.3), (-109.0, 59.4), (-107.9, 58.55), (-74.4, 58.55), (-73.3, 59.4), (-68.8, 66.3), (-67.6, 66.9), (-39.5, 66.9),
                  (-38.2, 66.3), (-33.7, 59.4), (-32.6, 58.55), (112.8, 58.55), (114.1, 57.9), (117.0, 53.5), (118.1, RAIL_Y)]}
    posts = {1: ((53.3, (-90.7, -68.6, -46.4, -24.3, -2.1, 20.1, 42.2, 64.4, 86.6, 106, 125.4, 144.9, 161.8, 178.7, 195.6)),),
             -1: ((53.3, (132.9, 153.8, 174.7, 195.6)), (59.1, (-99.8, -82.9, -17.4, 7.4, 32, 56.6, 81.4, 106)), (67.5, (-66.2, -40.8)))}
    zr = WELL + 1.2                 # the plane the rail comes down the well's corner in
    for side in (-1, 1):
        s = lr(side)
        run = [(side * rx, y, z) for z, y in lines[side]] + [(side * rx, RAIL_Y, zr)]
        drop = [(side * (rx - 4.5), RAIL_Y, zr), (side * (rx - 4.5), 48.5, zr), (side * rx, 38.0, zr), (side * rx, 23.6, zr), (side * (rx - 1.4), 23.0, zr)]
        tube(f"handrail_{s}", rails, ["black"] * (len(run) - 1) + ["white"] * len(drop), run + drop, caps=(True, True))
        n = 0
        for top, places in posts[side]:
            for zc in places:
                box(f"stanchion_{s}{n}", rails, "black", *span(side, HALF, HALF + 0.6), SLAB, top - 2.3, zc - 0.65, zc + 0.65)
                box(f"stanchion_head_{s}{n}", rails, "black", *span(side, HALF, HALF + 1.2), top - 2.3, top, zc - 0.85, zc + 0.85)
                n += 1
        # Beside the nose.
        grab = [(31.7, 23.0, -199.0), (33.1, 23.6, -198.6), (33.1, 37.6, -198.6), (27.4, 51.9, -200.4), (26.5, RAIL_Y - 0.1, -200.8), (23.6, RAIL_Y - 0.1, -201.2)]
        tube(f"nose_handrail_{s}", rails, ["white"] * 3 + ["orange"] * 2, [(side * a, b, c) for a, b, c in grab], 0.9, caps=(True, False))
        for end, e in ((-1, "front"), (1, "rear")):
            zc = E + 0.7
            corner_rail = [(31.9, 23.0, zc), (33.3, 23.6, zc), (33.3, 37.6, zc), (27.0, 52.2, zc), (25.6, RAIL_Y - 0.1, zc + 0.3), (24.6, RAIL_Y - 0.1, zc + 2.4), (8.6, RAIL_Y - 0.1, zc + 5.6),
                           (6.4, RAIL_Y - 0.1, zc + 5.6)]
            tube(f"end_handrail_{e}_{s}", rails, ["white"] * 4 + ["black"] * 3, [(side * a, b, end * c) for a, b, c in corner_rail], 0.9)
            box(f"corner_stanchion_{e}_{s}", rails, "black", *span(side, 24.2, 24.9), SLAB, 51, *sorted((end * (E + 1.8), end * (E + 3.0))))
            box(f"corner_stanchion_head_{e}_{s}", rails, "black", *span(side, 24.2, 25.4), 51, 53.3, *sorted((end * (E + 1.6), end * (E + 3.3))))
            box(f"end_stanchion_{e}_{s}", rails, "black", *span(side, 7.1, 8.4), DECK, 51, *sorted((end * (E + 5.8), end * (E + 6.5))))
            box(f"end_stanchion_head_{e}_{s}", rails, "black", *span(side, 6.9, 8.6), 51, 53.3, *sorted((end * (E + 5.8), end * (E + 7.0))))

    truck("truck_front", -BOLSTER_Z, -1)
    truck("truck_rear", BOLSTER_Z, 1)

    SPEC.update(
        wheel=dict(tread_x=list(RAIL_HEAD), flange_x=[14, 15], radius=WHEEL_R, flange_radius=WHEEL_R + 1, back_to_back=28),
        truck=dict(centres_z=[-BOLSTER_Z, BOLSTER_Z], axles_from_centre_towards_the_end=list(AXLES), wheelbase=AXLES[2] - AXLES[0], same_as="sd9043mac"),
        coupler=dict(pulling_face_z=[-(END + COUPLER_REACH), END + COUPLER_REACH], centre_height=COUPLER_Y, pivot_z=[-END, END]),
        deck_height=DECK, bands=dict(foot_band_top=g0, lower_stripe_top=g1, orange_top=g2, upper_stripe_top=g3),
        blank_boxes=dict(hood_sides=dict(y=[51.25, 66.25], z=[-6, 86]), nose=dict(y=[49.75, 55.75], across=[-13.3, 13.3])))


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


# A pane like a sash's whose foot runs down towards one end, as the outer panes of this windshield do: `wide` by `high`
# texels at its deep end (the Left or the Right, as named), `drop` fewer high at its shallow end, its foot level for
# `level` texels from there and then running down, a texel at a time in steps as near as can be of one width. What
# each texel is, row by row: None where the wall is left (outside it, and its four corners, which are rounded as a
# sash's are), "glass", or the tone of its frame, which is one texel wide: lit along the top and the left, dark along
# the foot and the right.
def drooped(wide, high, drop, level, deep):
    def depth(i):
        along = i if deep == "R" else wide - 1 - i
        return high - drop + (0 if along < level else (along - level) * drop // (wide - level) + 1)
    ends = {0: depth(0), wide - 1: depth(wide - 1)}
    rows = []
    for j in range(high):
        row = []
        for i in range(wide):
            if j >= depth(i) or (i in ends and j in (0, ends[i] - 1)):
                row.append(None)
                continue
            # The frame: the top row, the end columns, the last texel down each column and the risers of the foot's
            # steps; and it turns each corner one texel in.
            foot = j == depth(i) - 1 or j >= min(depth(max(i - 1, 0)), depth(min(i + 1, wide - 1)))
            tl = j == 0 or i == 0 or (i == 1 and j == 1)
            br = foot or i == wide - 1 or (i == wide - 2 and j == ends[wide - 1] - 2)
            turned = (i == wide - 2 and j == 1) or (i == 1 and j == ends[0] - 2)
            row.append(140 if (tl and br) or turned else 160 if tl else 118 if br else "glass")
        rows.append(row)
    return rows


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
            if kind.startswith(("coat:", "tri:", "bib:")) and b > a and d > c:
                worn = worn or [[m] * w for _ in range(h)]
                part = kind.split(":")
                for y in range(c, min(d, h)):
                    for x in range(a, min(b, w)):
                        if part[0] == "bib":
                            # The band along the foot of a nose face and the stripe over it, both dipping to the
                            # deck at the nose's ridge, which is at the box's left or right end as named.
                            across = ((x + 0.5 - a) if part[1] == "l" else (b - x - 0.5)) * BIB["cos"]
                            up = d - y - 0.5
                            if up < np.interp(across, BIB["x"], BIB["band"]):
                                worn[y][x] = MATS[BIB["paints"][0]]
                            elif up < np.interp(across, BIB["x"], BIB["stripe"]):
                                worn[y][x] = MATS[BIB["paints"][1]]
                            continue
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
    elif region.paint == "shell":
        facet, lums, seams = region.spec["facet"], region.spec["lums"], region.spec["seams"]
        for y in range(h):
            step = -14 if y + 1 in seams else 8 if y in seams else 0
            for x in range(w):
                put(x, y, m["ramp"], lums[min(len(lums) - 1, int((x + 0.5) / facet))] + step + round((g[y, x] - 1.5) * 1.5))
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
                elif style == "lit":
                    # A rim or a wire seen from above: the material's lit tone.
                    grained(x, y, m["edges"][0])
                elif style == "pit":
                    # The dark down inside an opening.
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
        if kind.startswith(("coat:", "tri:", "bib:")):
            continue
        shape = drooped(b - a, d - c, int(kind.split(":")[1]), int(kind.split(":")[2]), kind.split(":")[3]) if kind.startswith("sash:") else None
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
                elif kind.startswith(("numbig:", "numsmall:")):
                    # A road number in the large figures (6 by 10, 8 apart) or the small ones (3 by 5, 4 apart).
                    size, tint, text = kind.split(":")
                    font, wide, high, pitch = (BIG, 6, 10, 8) if size == "numbig" else (SMALL, 3, 5, 4)
                    place, col, row = (x - a) // pitch, (x - a) % pitch, y - c
                    glyph = font.get(text[place]) if place < len(text) else None
                    if glyph and col < wide and row < high and glyph[row][col] == "#":
                        put(x, y, MATS[tint]["ramp"], MATS[tint]["field"][g[y, x]] if y < h and x < w else MATS[tint]["field"][1])
                elif kind.startswith("frame:"):
                    # A blank box outlined in the paint named (an end left open if named): where lettering goes.
                    part = kind.split(":")
                    skip = part[2] if len(part) > 2 else ""
                    if (x == a and "l" not in skip) or (x == b - 1 and "r" not in skip) or y == c or y == d - 1:
                        put(x, y, MATS[part[1]]["ramp"], MATS[part[1]]["field"][g[y, x]] if y < h and x < w else MATS[part[1]]["field"][1])
                elif kind.startswith("numtall:"):
                    # A road number in tall figures: the 5 by 7 digits drawn 8 px high.
                    _, tint, text = kind.split(":")
                    place, col, row = (x - a) // 6, (x - a) % 6, y - c
                    glyph = DIGITS.get(text[place]) if place < len(text) else None
                    if glyph and col < 5 and row < 8 and glyph[(0, 1, 2, 3, 3, 4, 5, 6)[row]][col] == "#":
                        put(x, y, MATS[tint]["ramp"], MATS[tint]["field"][g[y, x]] if y < h and x < w else MATS[tint]["field"][1])
                elif kind.startswith("band:"):
                    # A slanted band, white with a green line down its middle, 10 px across, its top leaning to the side named.
                    shift = (b - a - 10) * ((d - 1 - y) if kind[5] == "r" else (y - c)) / max(d - c - 1, 1)
                    i = x - a - int(round(shift))
                    if 0 <= i < 10:
                        put(x, y, None, 0x2E9E5B if i in (4, 5) else PAINT_WHITE[g[y, x] // 2])
                elif kind.startswith("chev:"):
                    # Warning stripes: 5 px of white and 4 of the body's colour by turns, slanting down to the side named
                    # from the far edge of their box. A number after the side moves them along, so that stripes on
                    # faces that meet at an edge, or start at different heights, can be made to run on into each other.
                    part = kind.split(":")
                    if ((y - c) - ((b - 1 - x) if part[1] == "l" else (x - a)) + (int(part[2]) if len(part) > 2 else 0)) % 9 < 5:
                        put(x, y, None, PAINT_WHITE[g[y, x] // 2])
                elif kind == "sash":
                    # A window with its corners rounded by 1 px: the corner texels are left as the wall, the light
                    # frame turns the corner one texel in, glass inside it.
                    if (x in (a, b - 1)) and (y in (c, d - 1)):
                        pass
                    elif edge_tl or edge_br:
                        put(x, y, GEN, 160 if edge_tl and not edge_br else 118 if edge_br and not edge_tl else 140)
                    elif (x in (a + 1, b - 2)) and (y in (c + 1, d - 2)):
                        put(x, y, GEN, 160 if x == a + 1 and y == c + 1 else 118 if x == b - 2 and y == d - 2 else 140)
                    else:
                        i, j = x - a, y - c
                        glint = (i + j == 4 and 1 <= i <= 3) or (i + j == 7 and 3 <= i <= 4)
                        put(x, y, None, GLASS[2] if glint else GLASS[g[y, x] // 2])
                        # The glass itself is clear: only its glints show.
                        if not glint:
                            CLEAR.append((y0 + y, x0 + x))
                elif kind.startswith("sash:") or kind == "pane":
                    # A pane that's deeper at one end, its frame as a sash's (see drooped); or a pane of glass with no
                    # frame painted round it, for a window whose frame is made.
                    part = shape[y - c][x - a] if shape else "glass"
                    if part == "glass":
                        i, j = x - a, y - c
                        glint = (i + j == 4 and 1 <= i <= 3) or (i + j == 7 and 3 <= i <= 4)
                        put(x, y, None, GLASS[2] if glint else GLASS[g[y, x] // 2])
                        if not glint:
                            CLEAR.append((y0 + y, x0 + x))
                    elif part:
                        put(x, y, GEN, part)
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
                mm_per_px=round(MM_PER_PX, 3), bounds=dict(min=[float(c) for c in lo], max=[float(c) for c in hi]),
                size_blocks=[round(float(c) / 16, 3) for c in hi - lo], texture=list(size), **SPEC,
                pivots={k: [round(float(c), 3) for c in v] for k, v in PIVOTS.items()},
                doors=DOORS, levers=LEVERS, fans=FANS, seat=[CHAIR[0], SEAT, CHAIR[1]], cab_floor=CAB_FLOOR, exhausts=EXHAUSTS,
                lights=LIGHTS, road_number=ROAD_NUMBER,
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
