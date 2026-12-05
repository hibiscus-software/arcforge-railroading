#!/usr/bin/env python3
# Copyright (c) 2026 Zagdrath
# SPDX-License-Identifier: MIT
#
# Builds the liquid terminal's trackside equipment for Arcforge: Railroading, one piece a run, and paints its sheet.
#
#   python3 tools/liquid_terminal_gen.py <out_dir> <piece> [--no-previews] [--car <a stock's .obj>]
#
# Writes <piece>.bbmodel (Blockbench, generic model, texture embedded), .obj + .mtl, .png (the sheet), .json (sizes,
# the moving groups' pivots and how each moves, the stowed pose) and preview_*.png. With --car, the previews of a
# rack's or an unloading line's spot show that stock standing at it, in plain grey, and the arm or hose connected to
# it. Shares its framework with the MP15DC's generator.
#
# Scale: 1 px = 47.83 mm (30 px between the rail heads' inner faces is standard gauge), 16 px = 1 block.
#
# Texturing follows arcforge docs/TEXTURE_STYLE.md "Large model texturing": every face at 1 texel per px in its own
# region of the sheet, no light painted across a face, plates of 64 px or less with a 1 px lit top/left edge, a 1 px
# dark bottom/right edge and the darkest seam where two meet, the brushed material grain in every field, stepped
# ramps across round parts.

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
CAR = sys.argv[sys.argv.index("--car") + 1] if "--car" in sys.argv else None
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
    # A platform's grating; a hose's rubber; a pipe that slides in a sleeve, bright; a lamp's lens, a neutral light
    # grey for the code to tint.
    "walk": dict(ramp=STEEL, field=[84, 87, 90, 93], edges=(112, 66, 50), round=[66, 74, 82, 90, 98, 106, 114]),
    "rubber": dict(ramp=BLACK, field=[27, 29, 31, 33], edges=(44, 22, 20), round=[20, 24, 28, 32, 36, 41, 46]),
    "bright": dict(ramp=STEEL, field=[118, 122, 126, 130], edges=(150, 100, 84), round=[92, 104, 116, 128, 140, 150, 156]),
    "lamp": dict(ramp=WHITE, field=[198, 202, 206, 210], edges=(226, 172, 142), round=[150, 164, 178, 192, 206, 218, 228]),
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
# The liquid terminal's trackside equipment for Arcforge: Railroading: what loads a tank car through its manway and
# empties it through its bottom outlet. Built for the DOT-111 tank car's ports and for the clearance all the mod's
# stock needs:
#
#   liquid_loading_rack_22, _21   one car's spot of a loading rack: a platform beside the track on legs, a hand rail
#                                 down each side, the header pipe under it, and at the spot's anchor the loading arm
#   rack_stairs_front, _rear      the end of a rack with the stairs up to its platform
#   rack_end_cap_front, _rear     the end of a rack without stairs: the rail across the platform's end
#   liquid_unloading_station_22, _21   one car's spot of an unloading line: the header pipe along the ground, and at
#                                 the anchor a valve and the hose to the car's bottom outlet
#   unloading_end_cap_front, _rear     the flange that closes the unloading header's end
#   rack_controller               the block that runs a rack
#   spot_marker                   the post beside the track that stops a train at a rack and shows stop or clear
#
# A rack is spots end to end. No car is a whole number of blocks long (the DOT-111 is 21.625), so a spot comes 22 and
# 21 blocks long: both have the anchor 11 blocks from their front end. The front and rear end pieces are mirror
# images of each other.
#
# Frames, px (16 px = 1 block). The rack and the unloading line: x across the track (0 = the track's centre line; the
# equipment stands on the +x side), y up (0 = the top of the rail head, 5 px above the track block's floor), z along
# the track (0 = the spot's anchor, where the middle of the car stands; an end piece's 0 is the end of the rack it
# closes). The controller and the marker, as the switch stand: x out from the track (0 = the block's middle), y up
# from the block's floor, z along the track.
GAUGE = 44                      # nothing fixed stands nearer the track's centre line than this, under y 104
OVERHEAD = 106                  # and nothing hangs lower than this over the track
GROUND = -5                     # the track block's floor
FRONT = -176                    # a spot's front end: 11 blocks ahead of its anchor
REAR = {22: 176, 21: 160}       # and its rear end
DECK = (44, 76, 75)             # the platform: from here to here across, and its top
RAIL_TOP = 96                   # the hand rails' top, 21 px (1 m) over the platform
RAILS_X = (44.5, 75.5)          # the middle of the hand rail down each side
BENTS = (8, 88, 168, 248, 328)  # where the platform's legs stand, from the spot's front end
HEADER = (64, 51)               # the loading header's middle: across and up, in the middle of a block
HEADER_R = 3
COLUMN = (64, 0)                # the loading arm's column: across and along
PIVOT = (64, 104, 0)            # where the boom is pinned to the head that turns on the column
BOOM = 70                       # from that pin to the hinge the drop pipe hangs from
SLEEVE = 34                     # the drop pipe's sleeve hangs this far below the hinge
PIPE = 36                       # and the pipe in it this far, drawn up
STOWED_ARM = dict(yaw=90, pitch=35, slide=0)
GROUND_HEADER = (64, 3)         # the unloading header's middle: across and up, in the middle of a block
SWIVEL = (47, 4, 0)             # where the unloading hose turns: across, the hose's middle height, along
HOSE = 47                       # from there to the middle of the coupling that goes up to the car's outlet
COUPLING_TOP = 9.0              # the coupling's top, down: it rises to the outlet's cap
STOWED_HOSE = dict(yaw=90, reach=0, rise=0)
PIVOTS = {}
MOTIONS = {}


def hide(*tags):
    part = ELEMENTS[-1]
    part["faces"] = [face for face in part["faces"] if face.tag not in tags]
    part["kind"] = "mesh"


# A square bar `thick` across along the points given (x, y, z), mitred where two legs meet.
def tube(name, group, mat, points, thick=1.0, caps=(True, True)):
    p = [V(*q) for q in points]
    d = [(b - a) / np.linalg.norm(b - a) for a, b in zip(p, p[1:])]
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


# A hand rail down one side of a platform from z0 to z1: its top rail, its knee rail half way up, and a post every two
# blocks (in two lengths, so that no face of a post lies in a face of the knee rail).
def hand_rail(name, x, z0, z1, posts, base=DECK[2]):
    box(f"{name}_top", "rails", "yellow", x - 0.5, x + 0.5, RAIL_TOP - 1 - (DECK[2] - base), RAIL_TOP - (DECK[2] - base), z0, z1)
    box(f"{name}_knee", "rails", "yellow", x - 0.5, x + 0.5, base + 10, base + 11, z0, z1)
    for i, z in enumerate(posts):
        box(f"{name}_post_{i}_low", "rails", "yellow", x - 0.5, x + 0.5, base, base + 10, z - 0.5, z + 0.5)
        box(f"{name}_post_{i}_high", "rails", "yellow", x - 0.5, x + 0.5, base + 11, base + 20, z - 0.5, z + 0.5)


# One car's spot of the loading rack, `blocks` long.
def loading_rack(blocks):
    z0, z1 = FRONT, REAR[blocks]
    x0, x1, top = DECK
    grate = lambda y: [("up", "grate", (x0, y, z0), (x1, y, z1)), ("down", "grate", (x0, y, z0), (x1, y, z1))]
    box("deck", "structure", "walk", x0, x1, top - 2, top, z0, z1, decals=grate(top))
    for s, (a, b) in (("in", (45, 47)), ("out", (73, 75))):
        box(f"stringer_{s}", "structure", "steel", a, b, top - 6, top - 2, z0, z1)
    for i, at in enumerate(BENTS):
        z = z0 + at
        for s, (a, b) in (("in", (45, 48)), ("out", (72, 75))):
            box(f"leg_{i}_{s}", "structure", "steel", a, b, GROUND + 2, top - 6, z - 1.5, z + 1.5)
            box(f"footing_{i}_{s}", "structure", "steel", a - 1, b + 1, GROUND, GROUND + 2, z - 2.5, z + 2.5)
        box(f"cap_beam_{i}", "structure", "steel", 48, 72, top - 9, top - 6, z - 1.5, z + 1.5)
        box(f"pipe_beam_{i}", "structure", "steel", 48, 72, HEADER[1] - HEADER_R - 3, HEADER[1] - HEADER_R, z - 1.5, z + 1.5)
        tube(f"brace_{i}", "structure", "steel", [(48.6, HEADER[1] - 1.5, z), (71.4, top - 9.6, z)], thick=1.2, caps=(False, False))
    posts = [z for z in range(z0 + 16, z1, 32)]
    hand_rail("rail_in", RAILS_X[0], z0, z1, posts)
    hand_rail("rail_out", RAILS_X[1], z0, z1, posts)
    # The header: open at both ends, so that it carries on into the next spot's; an end piece closes it.
    cylinder("header", "piping", "gen", "z", (HEADER[0], HEADER[1], z0), z1 - z0, HEADER_R, 8, caps=(None, None))
    cx, cz = COLUMN
    cylinder("riser", "piping", "gen", "y", (cx, HEADER[1] + HEADER_R - 0.4, cz), top - 2 - HEADER[1] - HEADER_R + 0.4, 2.5, 8, caps=(None, None))
    cylinder("column", "piping", "gen", "y", (cx, top, cz), 21, 3, 8, caps=(None, None))
    cylinder("column_flange", "piping", "steel", "y", (cx, top + 21, cz), 2, 4.5, 8)
    # The arm, as the model has it: turned to point straight across the track, level, its pipe drawn up. Its head
    # turns on the column; the boom is pinned in the head and swings up and down; the drop pipe's sleeve hangs from a
    # hinge at the boom's end and stays upright; the pipe slides down out of the sleeve into the car's manway.
    px, py, pz = PIVOT
    box("head", "arm", "steel", px - 3, px + 3, py - 6, py - 3, pz - 3.5, pz + 3.5)
    for s, (a, b) in (("l", (-4, -3)), ("r", (3, 4))):
        box(f"cheek_{s}", "arm", "steel", px - 2.5, px + 2.5, py - 3, py + 3, pz + a, pz + b)
    ex = px - BOOM
    # The boom runs on 5 px behind its pin to carry the counterweight: no further, so that the weight clears the
    # head when the boom is up and the platform's outer rail when it is down.
    box("boom", "arm/boom", "gen", ex - 2, px + 5, py - 2, py + 2, pz - 2, pz + 2)
    box("counterweight", "arm/boom", "yellow", px + 5, px + 10.5, py - 3, py + 3, pz - 3.5, pz + 3.5)
    # (The sleeve's top stands a little over the boom's, and the pipe's stops under the boom, inside the sleeve, so
    # that none of their faces lie in the boom's.)
    cylinder("sleeve", "arm/boom/drop", "gen", "y", (ex, py - SLEEVE, pz), SLEEVE + 2.5, 3, 8, caps=(None, "plain"))
    cylinder("pipe", "arm/boom/drop/pipe", "bright", "y", (ex, py - PIPE, pz), PIPE - 2.5, 2, 8, caps=("hole", None))
    PIVOTS.update({"arm": (px, py - 6, pz), "arm/boom": PIVOT, "arm/boom/drop": (ex, py, pz), "arm/boom/drop/pipe": (ex, py, pz)})
    MOTIONS.update({
        "arm": dict(turns_about="y", at=[px, pz], by="yaw", note="the head on the column; 0 points the boom straight across the track, towards -x; positive swings its end towards +z"),
        "arm/boom": dict(turns_about="z", at=[px, py], by="-pitch", note="the boom on its pin; pitch 0 is level, positive lifts its end"),
        "arm/boom/drop": dict(turns_about="z", at=[ex, py], by="pitch", note="the sleeve on the hinge at the boom's end: turned back by the boom's pitch, so it hangs upright"),
        "arm/boom/drop/pipe": dict(slides=[0, -1, 0], by="slide", range=[0, 16], note="the pipe down out of the sleeve, in px"),
    })


# The end of a rack: sign -1 closes its front end, 1 its rear. With stairs, nine treads 8 px apart from the ground up
# to the platform; without, a rail across the platform's end. Either way the flange that closes the header.
def rack_end(sign, stairs):
    x0, x1, top = DECK
    Z = lambda a, b: sorted((sign * a, sign * b))
    cylinder("header_flange", "piping", "steel", "z", (HEADER[0], HEADER[1], min(0, sign * 1.5)), 1.5, 4.5, 8)
    for s, x in (("in", RAILS_X[0]), ("out", RAILS_X[1])):
        box(f"corner_post_{s}_low", "rails", "yellow", x - 0.5, x + 0.5, top, top + 10, *Z(0, 1))
        box(f"corner_post_{s}_high", "rails", "yellow", x - 0.5, x + 0.5, top + 11, top + 20, *Z(0, 1))
    if not stairs:
        box("end_rail_top", "rails", "yellow", RAILS_X[0] - 0.5, RAILS_X[1] + 0.5, RAIL_TOP - 1, RAIL_TOP, *Z(0, 1))
        box("end_rail_knee", "rails", "yellow", RAILS_X[0] + 0.5, RAILS_X[1] - 0.5, top + 10, top + 11, *Z(0, 1))
        return
    for s, x in (("in", RAILS_X[0]), ("out", RAILS_X[1])):
        box(f"corner_cap_{s}", "rails", "yellow", x - 0.5, x + 0.5, RAIL_TOP - 1, RAIL_TOP, *Z(0, 1))
        box(f"corner_knee_{s}", "rails", "yellow", x - 0.5, x + 0.5, top + 10, top + 11, *Z(0, 1))
    run = 80
    for i in range(1, 10):
        y = top - 8 * i
        tread = [("up", "grate", (46, y, sign * 8 * (i - 1)), (74, y, sign * 8 * i))]
        box(f"tread_{i}", "structure", "walk", 46, 74, y - 1, y, *Z(8 * (i - 1), 8 * i), decals=tread)
    for s, (a, b) in (("in", (44.5, 46)), ("out", (74, 75.5))):
        # A stringer: a plate on edge under the treads' ends, from the platform down to the ground.
        prism(f"stringer_{s}", "structure", "steel", [(0, top), (sign * run, GROUND), (sign * (run - 7), GROUND), (0, top - 7)], a, b, axis="x")
    for s, x in (("in", RAILS_X[0]), ("out", RAILS_X[1])):
        # The stair rail: parallel to the stairs 21 px over the treads' noses, a knee rail under it, and a post at
        # its foot and half way.
        # (They start a hair clear of the corner post, so that their slanting ends don't lie in its faces.)
        tube(f"stair_rail_{s}_top", "rails", "yellow", [(x, RAIL_TOP - 0.9, sign * 1.4), (x, RAIL_TOP - 0.5 - (run - 1), sign * run)], thick=1.0)
        tube(f"stair_rail_{s}_knee", "rails", "yellow", [(x, top + 10.1, sign * 1.4), (x, top + 10.5 - (run - 1), sign * run)], thick=1.0)
        for k, d in enumerate((40, 78)):
            # (Each length stops where it meets the sloping rail over it, and starts where it leaves the one under.)
            foot = top - d - 0.5
            box(f"stair_post_{s}_{k}_low", "rails", "yellow", x - 0.5, x + 0.5, foot, top + 10.29 - d, *Z(d - 0.5, d + 0.5))
            box(f"stair_post_{s}_{k}_high", "rails", "yellow", x - 0.5, x + 0.5, top + 12.71 - d, top + 20.29 - d, *Z(d - 0.5, d + 0.5))


# One car's spot of the unloading line, `blocks` long: the header on sleepers along the ground, and at the anchor a
# valve, the swivel the hose turns on, and the hose, as the model has it: straight across the track to under the
# car's outlet, its coupling down.
def unloading_station(blocks):
    z0, z1 = FRONT, REAR[blocks]
    hx, hy = GROUND_HEADER
    cylinder("header", "piping", "gen", "z", (hx, hy, z0), z1 - z0, HEADER_R, 8, caps=(None, None))
    for i, at in enumerate(BENTS):
        z = z0 + at
        box(f"sleeper_{i}", "structure", "steel", hx - 5, hx + 5, GROUND, hy - HEADER_R, z - 2, z + 2)
    sx, sy, sz = SWIVEL
    cylinder("branch", "piping", "gen", "x", (55, hy, sz), hx - HEADER_R + 0.4 - 55, 2.5, 8, caps=(None, None))
    box("valve", "piping", "steel", sx + 2.5, 55, hy - 3.5, hy + 3.5, sz - 3.5, sz + 3.5)
    cylinder("valve_stem", "piping", "steel", "y", (52.5, hy + 3.5, sz), 3, 1, 8, caps=(None, None))
    cylinder("valve_wheel", "piping", "yellow", "y", (52.5, hy + 6.5, sz), 1, 4, 12, caps=("plain", "handwheel8"))
    box("swivel_stand", "structure", "steel", sx - 2, sx + 2, GROUND, sy - 4, sz - 2, sz + 2)
    cylinder("swivel", "piping", "steel", "y", (sx, sy - 4, sz), 7.5, 2.6, 8)
    # Where the hose lies when it's put away: along the track beside the header, on a cradle.
    box("cradle", "structure", "steel", sx - 2.5, sx + 2.5, GROUND, sy - 2, sz + 38, sz + 41)
    # The hose turns on the swivel. Its near half; its far half, which draws out of the near one a little to reach;
    # the elbow under the car and the coupling, which rises to the outlet's cap. And the torn end, shown when the hose
    # has been pulled apart, in place of the far half.
    mid = sx - 23.5
    cylinder("collar", "hose", "steel", "x", (sx - 4.4, sy, sz), 1.8, 2.6, 8)
    cylinder("near", "hose", "rubber", "x", (mid, sy, sz), sx - 4.4 - mid, 2, 8, caps=(None, None))
    # The joint: a collar on the near half's end that the far half slides in, so that no gap opens when it draws out.
    cylinder("joint", "hose", "steel", "x", (mid - 2, sy, sz), 3.5, 2.4, 8, caps=("hole", "plain"))
    cylinder("far", "hose/far", "rubber", "x", (sx - HOSE + 2.5, sy, sz), mid - (sx - HOSE + 2.5), 2, 8, caps=(None, None))
    box("elbow", "hose/far", "steel", sx - HOSE - 2.5, sx - HOSE + 2.5, sy - 2.5, sy + 2.5, sz - 2.5, sz + 2.5)
    cylinder("coupling", "hose/far/coupling", "steel", "y", (sx - HOSE, sy - 0.3, sz), COUPLING_TOP - sy + 0.3, 2.2, 8, caps=(None, "hole"))
    # (A stub left in the joint, a little fatter than the hose, frayed: and so that none of its faces lie in the far
    # half's, which it stands in for.)
    cylinder("end", "hose/torn", "rubber", "x", (mid - 3.5, sy, sz), 1.5, 2.15, 8, caps=("hole", None))
    PIVOTS.update({"hose": SWIVEL, "hose/far": (mid, sy, sz), "hose/far/coupling": (sx - HOSE, COUPLING_TOP, sz), "hose/torn": (mid, sy, sz)})
    MOTIONS.update({
        "hose": dict(turns_about="y", at=[sx, sz], by="yaw", note="the hose on the swivel; 0 lies straight across the track, towards -x; positive swings its end towards +z"),
        "hose/far": dict(slides=[-1, 0, 0], by="reach", range=[0, 1.6], note="the far half out of the joint on the near one, in px"),
        "hose/far/coupling": dict(slides=[0, 1, 0], by="rise", range=[0, 3], note="the coupling up to the outlet's cap, in px"),
        "hose/torn": dict(shown="in the fault state, in place of hose/far and what is under it"),
    })


# The flange that closes an unloading header's end.
def unloading_end(sign):
    hx, hy = GROUND_HEADER
    cylinder("header_flange", "piping", "steel", "z", (hx, hy, min(0, sign * 1.5)), 1.5, 4.5, 8)
    box("stop", "structure", "steel", hx - 5, hx + 5, GROUND, hy - HEADER_R, *sorted((sign * 2, sign * 6)))


# The rack controller: a steel cabinet on a plinth, a block in all. On its face towards the track (-x) a recessed
# screen and under it a louvred panel; a status lamp on top, which the code lights in the state's colour.
def controller():
    box("plinth", "body", "shade", -8, 8, 0, 2, -8, 8)
    screen = [("west", "screen", (-7, 13.5, -5), (-7, 8.5, 5)), ("west", "louvres", (-7, 6.5, -4), (-7, 3.5, 4))]
    box("cabinet", "body", "steel", -7, 7, 2, 15, -7, 7, decals=screen)
    box("lamp_base", "body", "shade", -2, 2, 15, 15.5, -2, 2)
    box("lens", "lamp", "lamp", -1.5, 1.5, 15.5, 16, -1.5, 1.5)
    PIVOTS["lamp"] = (0, 15.5, 0)
    MOTIONS["lamp"] = dict(tinted="in code, by state: its texture is a neutral light grey")


# The spot marker: a base plate, a post with a yellow target plate on it, and a lamp box with two lenses, stop over
# clear, facing both ways along the track. A lens is neutral grey; the code lights the one that shows.
def marker():
    box("base", "body", "shade", -3, 3, 0, 1, -3, 3)
    box("post", "body", "steel", -1, 1, 1, 20, -1, 1)
    box("lamp_box", "body", "shade", -3, 3, 20, 32, -2, 2)
    box("hood", "body", "shade", -3.5, 3.5, 32, 32.5, -3, 3)
    for name, y in (("stop", 27.5), ("clear", 22.5)):
        for s, (a, b) in (("front", (-2.4, -2)), ("rear", (2, 2.4))):
            box(f"lens_{s}", f"lens_{name}", "lamp", -1.5, 1.5, y - 1.5, y + 1.5, a, b)
        PIVOTS[f"lens_{name}"] = (0, y, 0)
        MOTIONS[f"lens_{name}"] = dict(tinted="in code: lit when the marker shows " + name + ", dark otherwise")
    box("target", "body", "yellow", -3, 3, 10, 16, -1.2, 1.2)


PIECES = {
    "liquid_loading_rack_22": lambda: loading_rack(22), "liquid_loading_rack_21": lambda: loading_rack(21),
    "rack_stairs_front": lambda: rack_end(-1, True), "rack_stairs_rear": lambda: rack_end(1, True),
    "rack_end_cap_front": lambda: rack_end(-1, False), "rack_end_cap_rear": lambda: rack_end(1, False),
    "liquid_unloading_station_22": lambda: unloading_station(22), "liquid_unloading_station_21": lambda: unloading_station(21),
    "unloading_end_cap_front": lambda: unloading_end(-1), "unloading_end_cap_rear": lambda: unloading_end(1),
    "rack_controller": controller, "spot_marker": marker,
}
NAME = next((a for a in sys.argv[2:] if a in PIECES), "liquid_loading_rack_22")
TRACKSIDE = NAME in ("rack_controller", "spot_marker")


def build():
    PIECES[NAME]()


# Where the arm stands to fill a car whose hatch's rim is at `port` (x, y, z in the spot's frame): turned to it, let
# down until its hinge is over it, and its pipe run out to 1.2 px inside the rim.
def arm_pose(port):
    px, py, pz = PIVOT
    out, along = px - port[0], port[2] - pz
    reach = math.hypot(out, along)
    pitch = math.degrees(math.acos(min(1.0, reach / BOOM)))
    hinge = py + BOOM * math.sin(math.radians(pitch))
    return dict(yaw=round(math.degrees(math.atan2(along, out)), 3), pitch=round(pitch, 3), slide=round(hinge - PIPE - (port[1] - 1.2), 3))


# And where the hose lies to empty a car whose outlet's cap is at `port`.
def hose_pose(port):
    sx, sy, sz = SWIVEL
    out, along = sx - port[0], port[2] - sz
    return dict(yaw=round(math.degrees(math.atan2(along, out)), 3), reach=round(math.hypot(out, along) - HOSE, 3), rise=round(port[1] - COUPLING_TOP, 3))


def turn(axis, degrees):
    c, s = math.cos(math.radians(degrees)), math.sin(math.radians(degrees))
    return {"y": np.array([[c, 0, s], [0, 1, 0], [-s, 0, c]]), "z": np.array([[c, -s, 0], [s, c, 0], [0, 0, 1]]), "x": np.array([[1, 0, 0], [0, c, -s], [0, s, c]])}[axis]


# The model's parts with its moving groups set as `pose` says (yaw, pitch, slide for the arm; yaw, reach, rise for the
# hose), for the previews and the clearance checks. `leave_out` names groups not to draw.
def posed(pose, leave_out=(), parts=None):
    out = []
    for e in ELEMENTS if parts is None else parts:
        if any(e["group"] == g or e["group"].startswith(g + "/") for g in leave_out):
            continue
        path, steps = e["group"], []
        while path:
            m = MOTIONS.get(path)
            if m and "by" in m:
                value = pose.get(m["by"].lstrip("-"), 0) * (-1 if m["by"].startswith("-") else 1)
                if "turns_about" in m:
                    axis = m["turns_about"]
                    at = {"y": V(m["at"][0], 0, m["at"][1]), "z": V(m["at"][0], m["at"][1], 0)}[axis]
                    steps.append((turn(axis, value), at, V(0, 0, 0)))
                else:
                    steps.append((np.eye(3), V(0, 0, 0), V(*m["slides"]) * value))
            path = path.rsplit("/", 1)[0] if "/" in path else ""
        faces = []
        for f in e["faces"]:
            verts, n = [p.copy() for p in f.verts], f.n.copy()
            for r, at, slide in steps:
                verts = [r @ (p - at) + at + slide for p in verts]
                n = r @ n
            g = Face(verts, n, f.region, f.uvl, f.tag)
            g.tris = f.tris
            faces.append(g)
        out.append(dict(e, faces=faces))
    return out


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
                elif style == "handwheel8":
                    # A hand wheel: its rim, its hub and the eight openings between them.
                    turn = (math.degrees(math.atan2(dy, dx)) - 5) % 45
                    if dist > r - 1.2 or dist < r * 0.45 or min(turn, 45 - turn) < 9:
                        grained(x, y, m["field"][1])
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
                elif kind == "grate":
                    # A grating in the face's own paint: its frame, the bearing bars across it, and between them every
                    # other row open.
                    if edge_tl or edge_br:
                        grained(x, y, lit if edge_tl and not edge_br else dark if edge_br and not edge_tl else m["field"][1], 1)
                    elif (x - a) % 8 == 0 and x - a > 1:
                        put(x, y, m["ramp"], m["field"][3])
                    else:
                        put(x, y, m["ramp"], (m["field"][0] - 14, m["field"][0] - 36)[(y - c) % 2])
                elif kind == "screen":
                    # A machine's screen: a dark recess (its top and left lips in shadow, its bottom and right lit) with
                    # two rows of readout in Arcforge's status cyan.
                    if edge_tl or edge_br:
                        grained(x, y, seam - 10 if edge_tl and not edge_br else lit if edge_br and not edge_tl else dark, 1)
                    elif y - c in (2, 4) and 2 <= x - a < b - a - 2 and (x - a) % 4 != 1 and not (y - c == 4 and x - a > (b - a) * 0.6):
                        put(x, y, None, 0x5FD4C4 if y - c == 2 else 0x2F6E68)
                    else:
                        put(x, y, STEEL, 24 + 3 * (g[y, x] % 2))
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

    for width, height in ((64, 64), (128, 64), (128, 128), (256, 128), (256, 256), (512, 256), (512, 512), (1024, 512), (1024, 1024), (2048, 1024), (2048, 2048)):
        if shelves(regions, width, height):
            return width, height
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
    frame = ("x out from the track (0 = the block's middle), y up from the block's floor, z along the track" if TRACKSIDE else
             "x across the track (0 = its centre line; this stands on the +x side), y up (0 = rail head top, 5 px above the track block's floor), "
             "z along the track (0 = the spot's anchor; for an end piece, the end of the rack it closes)")
    spec = dict(piece=NAME, units="px, 16 per block; " + frame, mm_per_px=round(MM_PER_PX, 3),
                bounds=dict(min=[round(float(c), 2) for c in lo], max=[round(float(c), 2) for c in hi]),
                size_blocks=[round(float(c) / 16, 3) for c in hi - lo], texture=list(size),
                groups=sorted({e["group"] for e in ELEMENTS}), pivots={k: [round(float(c), 2) for c in v] for k, v in PIVOTS.items()}, motions=MOTIONS,
                faces=sum(len(e["faces"]) for e in ELEMENTS), elements=len(ELEMENTS))
    if NAME.startswith("liquid_loading_rack"):
        spec.update(anchor=[0, 0, 0], length_blocks=int(NAME[-2:]), ends_z=[FRONT, REAR[int(NAME[-2:])]], structure_gauge=dict(nearest_x=GAUGE, overhead_y=OVERHEAD),
                    header=dict(middle_xy=list(HEADER), radius=HEADER_R, open_ends_z=[FRONT, REAR[int(NAME[-2:])]]),
                    arm=dict(pivot=list(PIVOT), boom=BOOM, pipe_drawn_up_below_hinge=PIPE, binds="top_hatch", reach_along_track=24,
                             stowed=STOWED_ARM, order="connect: yaw, then pitch, then slide; disconnect: the other way round",
                             to_a_port="yaw = atan2(port.z, 64 - port.x); pitch = acos(hypot(64 - port.x, port.z) / 70); "
                                       "slide = 104 + 70 sin(pitch) - 36 - (port.y - 1.2)",
                             dot_111_manway=dict(port=[0, 82.6, -13.0], pose=arm_pose((0, 82.6, -13.0)), the_other_way_round=arm_pose((0, 82.6, 13.0)))))
    if NAME.startswith("liquid_unloading_station"):
        spec.update(anchor=[0, 0, 0], length_blocks=int(NAME[-2:]), ends_z=[FRONT, REAR[int(NAME[-2:])]], structure_gauge=dict(nearest_x=GAUGE, overhead_y=OVERHEAD),
                    header=dict(middle_xy=list(GROUND_HEADER), radius=HEADER_R, open_ends_z=[FRONT, REAR[int(NAME[-2:])]]),
                    hose=dict(swivel=list(SWIVEL), length=HOSE, coupling_top_down=COUPLING_TOP, binds="bottom_outlet", reach_along_track=12,
                              stowed=STOWED_HOSE, order="connect: yaw, then reach, then rise; disconnect: the other way round",
                              to_a_port="yaw = atan2(port.z, 47 - port.x); reach = hypot(47 - port.x, port.z) - 47; rise = port.y - 9",
                              dot_111_bottom_outlet=dict(port=[0, 11.8, 0], pose=hose_pose((0, 11.8, 0)))))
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

    if TRACKSIDE:
        flat(-12, 12, -1, 0, -12, 12, 0x5E7F45)
        return faces
    zs = [p[2] for e in ELEMENTS for f in e["faces"] for p in f.verts]
    z0, z1 = 16 * math.floor(min(zs) / 16), 16 * math.ceil(max(zs) / 16)
    for path, at, turned, lid_up in CARS:
        z0, z1 = min(z0, 16 * math.floor((at - 176) / 16)), max(z1, 16 * math.ceil((at + 176) / 16))
    for side in (-1, 1):
        for a, b, y0, y1, c in ((15, 19, -4, -3, 0x6A5544), (16, 18, -3, -1, 0x6A5544), (15, 19, -1, 0, 0x8A8F96)):
            flat(*sorted((side * a, side * b)), y0, y1, z0, z1, c)
    for z in range(int(z0) + 6, int(z1), 12):
        flat(-24, 24, -5, -3.1, z - 2, z + 2, 0x4A3520)
    flat(-48, 96, -6, -5, z0, z1, 0x5E7F45)
    # A player, 0.6 x 1.8 blocks, on the ground beside the equipment.
    flat(84, 93.6, -5, 23.8, z0 + 20, z0 + 29.6, 0x3C8DBC)
    # The stock standing there, in plain grey: each with its middle at a place along the track, as built or turned
    # round, and its manway cover (the group lid_manway) shut or swung up 100 degrees on its hinge.
    for path, at, turned, lid_up in CARS:
        verts, name = [], ""
        lift = turn("z", 100)
        for line in open(path):
            p = line.split()
            if p and p[0] == "v":
                verts.append(V(*(float(c) for c in p[1:4])))
            elif p and p[0] == "o":
                name = p[1]
            elif p and p[0] == "f":
                poly = [verts[int(c.split("/")[0]) - 1] for c in p[1:]]
                if lid_up and name.startswith("lid_manway."):
                    poly = [lift @ (q - V(-8, 82.6, -13)) + V(-8, 82.6, -13) for q in poly]
                poly = [q * (V(-1, 1, -1) if turned else V(1, 1, 1)) + V(0, 0, at) for q in poly]
                n = sum((np.cross(poly[k], poly[(k + 1) % len(poly)]) for k in range(len(poly))), V(0, 0, 0))
                if np.linalg.norm(n) > 1e-9:
                    for k in range(1, len(poly) - 1):
                        faces.append(([poly[0], poly[k], poly[k + 1]], n / np.linalg.norm(n), 0x9AA0A6))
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
            for i in range(1, len(verts) - 1):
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


CARS = []

if __name__ == "__main__":
    build()
    sheet, grain, regions = make_sheet()
    size = sheet.size
    sheet.save(f"{OUT}/{NAME}.png")
    write_obj(size)
    write_bbmodel(sheet, size)
    spec = write_spec(size)
    print(json.dumps({k: v for k, v in spec.items() if k in ("piece", "bounds", "size_blocks", "texture", "faces", "elements")}))
    if "--no-previews" not in sys.argv:
        rest = list(ELEMENTS)
        if TRACKSIDE:
            render("front_left", sheet, 215, 24, scale=24)
            render("rear_right", sheet, 40, 24, scale=24)
            render("track_side", sheet, 90, 0, scale=24)
        elif NAME.startswith("liquid_loading_rack") or NAME.startswith("liquid_unloading_station"):
            arm = NAME.startswith("liquid_loading_rack")
            stowed = STOWED_ARM if arm else STOWED_HOSE
            # A DOT-111 standing at the spot as built (its manway 13 px ahead of the anchor), and the arm or hose on it.
            port = (0, 82.6, -13.0) if arm else (0, 11.8, 0)
            work = arm_pose(port) if arm else hose_pose(port)
            ELEMENTS[:] = posed(stowed, ("hose/torn",), rest)
            render("stowed_front_left", sheet, 215, 24, scale=3)
            render("stowed_rear_right", sheet, 40, 24, scale=3)
            render("stowed_side", sheet, 90, 0, scale=3)
            render("stowed_end", sheet, 180, 0, scale=6)
            render("stowed_top", sheet, 90, 89.9, scale=3)
            ELEMENTS[:] = posed(work, ("hose/torn",), rest)
            if CAR:
                CARS = [(CAR, 0.0, False, arm)]
                render("connected_front_left", sheet, 215, 24, scale=3)
                render("connected_rear_right", sheet, 40, 24, scale=3)
                render("connected_end", sheet, 180, 0, scale=6)
                render("connected_top", sheet, 90, 89.9, scale=3)
            CARS = []
            if not arm:
                ELEMENTS[:] = posed(work, ("hose/far",), rest)
                render("torn_front_left", sheet, 215, 24, scale=6)
            ELEMENTS[:] = rest
        else:
            render("front_left", sheet, 215, 24, scale=6)
            render("rear_right", sheet, 40, 24, scale=6)
            render("side", sheet, 90, 0, scale=6)
