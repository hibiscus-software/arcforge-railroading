/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.client;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntPredicate;

import net.zagdrath.arcforge.railroading.track.geom.BezierPath;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// Builds the quads of a piece of track along a path: ties (with their tie plates) at even spacing, turned and tilted to
// the path, and the two rails along the curves 17 px either side of the centre line. Each rail is one unbroken strip of
// straight chords: neighbouring chords share the rail's cross-section where they meet, cut on the angle between them, so
// nothing overlaps or gaps; and its ends are cut square to the track where the straight track it joins ends, so its
// profile meets that rail's exactly. The parts and their
// sizes are the straight block models' (px; across from the centre line, y up from the block's floor):
//
//   ties 48 across x 1.9 tall x 4 along; tie plates 6 x 1 x 2 at y 1.5, centred on each rail; rails 34 px apart, each a
//   base 4 wide at y 1-2, a web 2 wide at y 2-4 and a head 4 wide at y 4-5, its top's middle 2 px the running surface.
//
// No face is longer than 16 px: longer ones are cut into pieces, and each piece's UV is its own extent inside its 16 x 16
// sprite, as in the block models. The renderer maps those UVs through the sprites and lights each quad with the light at
// its tie. Pure Java, so the game tests can check it on a server.
public final class TrackMesher {
    // Rail centre to track centre, and the straights' tie spacing, in blocks.
    public static final double GAUGE = 17 / 16.0;
    public static final double TIE_PITCH = 0.75;
    // Floats per vertex: position (relative to the mesh's origin), UV (0..16 inside the sprite), normal.
    public static final int STRIDE = 8;

    private static final double PX = 1 / 16.0;
    // The ties' top: a tenth of a pixel under the rail bottom, so where a rail crosses a tie beside its plate the two
    // faces aren't in one plane (they'd flicker).
    private static final double TIE_TOP_PX = 1.9;
    // The rail bottom, where the path runs, above the floor the part sizes are measured from.
    private static final double RAIL_BOTTOM_PX = 2;
    // Rails are cut into chords no longer than a block and no further than 0.2 px off the curve.
    private static final double MAX_CHORD = 1.0;
    private static final double MAX_CHORD_DEVIATION = 0.2 * PX;
    // The rail's profile, as boxes across (x) and up (y) in px: the base, the web, and the head in three, its middle the
    // running surface.
    private static final double[][] RAIL_PROFILE = {{-2, 2, 1, 2}, {-1, 1, 2, 4}, {-2, -1, 4, 5}, {-1, 1, 4, 5}, {1, 2, 4, 5}};
    private static final int RUNNING_PART = 3;

    public enum Texture {
        RAIL,
        RUNNING,
        PLATE,
        TIE
    }

    // count ties, the first and last at these distances along the path, the rest evenly between.
    public record Ties(int count, double first, double last) {
        public double at(int k) {
            return count == 1 ? (first + last) / 2 : first + (last - first) * k / (count - 1);
        }

        // The tie nearest s blocks along.
        int nearest(double s) {
            if (count == 1) {
                return 0;
            }
            return (int) Math.clamp(Math.round((s - first) / (last - first) * (count - 1)), 0, count - 1);
        }
    }

    // What to mesh: the path from start to end (distances along it), with these ties. The rails begin at railStart and
    // finish at railEnd, centre-line points with the track's direction there: where the straight track the piece joins
    // ends, so the rails meet it exactly.
    public record Spec(BezierPath path, double start, double end, Ties ties, Vec3d railStart, Vec3d startDir, Vec3d railEnd, Vec3d endDir) {
        // The whole path, ties every TIE_PITCH or so, as the reference lays them.
        public static Spec whole(BezierPath path) {
            double length = path.length();
            int count = Math.max(1, (int) Math.round(length / TIE_PITCH));
            Ties ties = new Ties(count, length / count / 2, length - length / count / 2);
            return new Spec(path, 0, length, ties, path.positionAt(0), path.tangentAt(0), path.positionAt(length), path.tangentAt(length));
        }
    }

    // Quads as STRIDE floats per vertex, four vertices each; per quad, its texture and the tie whose light it takes.
    // chords are the rail chords' lengths in px.
    public record Mesh(float[] vertices, Texture[] textures, int[] lightGroups, Vec3d[] lightPoints, double[] chords) {
        public int quadCount() {
            return textures.length;
        }
    }

    private TrackMesher() {}

    // Meshes spec in coordinates relative to origin (blocks).
    public static Mesh mesh(Spec spec, Vec3d origin) {
        return mesh(spec, origin, k -> true);
    }

    // The same, with only the ties keepTie accepts (by index); the others are left out but still light the rails.
    public static Mesh mesh(Spec spec, Vec3d origin, IntPredicate keepTie) {
        Builder builder = new Builder(origin);
        Ties ties = spec.ties();
        Vec3d[] lightPoints = new Vec3d[ties.count()];
        for (int k = 0; k < ties.count(); k++) {
            double s = ties.at(k);
            Vec3d p = spec.path().positionAt(s);
            lightPoints[k] = p;
            if (!keepTie.test(k)) {
                continue;
            }
            Frame frame = Frame.at(p, spec.path().tangentAt(s));
            builder.box(frame, -24, 24, 0, TIE_TOP_PX, -2, 2, Texture.TIE, Texture.TIE, k);
            for (double rail : new double[] {-17, 17}) {
                builder.box(frame, rail - 3, rail + 3, 1.5, 2.5, -1, 1, Texture.PLATE, Texture.PLATE, k);
            }
        }
        List<Double> chords = new ArrayList<>();
        for (int side : new int[] {-1, 1}) {
            rail(builder, spec, side, chords);
        }
        return builder.build(lightPoints, chords.stream().mapToDouble(Double::doubleValue).toArray());
    }

    // One rail: the centre line offset across by the gauge, cut into chords, and the rail's profile swept along them.
    private static void rail(Builder builder, Spec spec, int side, List<Double> chords) {
        int steps = Math.max(2, (int) Math.ceil((spec.end() - spec.start()) * 16));
        double[] s = new double[steps + 1];
        Vec3d[] points = new Vec3d[steps + 1];
        for (int i = 0; i <= steps; i++) {
            s[i] = spec.start() + (spec.end() - spec.start()) * i / steps;
            Vec3d centre, dir;
            if (i == 0) {
                centre = spec.railStart();
                dir = spec.startDir();
            } else if (i == steps) {
                centre = spec.railEnd();
                dir = spec.endDir();
            } else {
                centre = spec.path().positionAt(s[i]);
                dir = spec.path().tangentAt(s[i]);
            }
            points[i] = centre.add(across(dir).scale(side * GAUGE));
        }
        // The chords' ends.
        List<Integer> joints = new ArrayList<>();
        joints.add(0);
        int i = 0;
        while (i < steps) {
            int j = i + 1;
            while (j < steps && points[i].distanceTo(points[j + 1]) <= MAX_CHORD && deviation(points, i, j + 1) <= MAX_CHORD_DEVIATION) {
                j++;
            }
            joints.add(j);
            i = j;
        }
        // The cross-section at each joint: square to the track at the two ends, and on the angle between the chords in
        // between, widened so the rail keeps its width through the bend.
        int n = joints.size();
        Section[] sections = new Section[n];
        for (int k = 0; k < n; k++) {
            Vec3d p = points[joints.get(k)];
            if (k == 0) {
                sections[k] = Section.at(p, spec.startDir(), 1);
            } else if (k == n - 1) {
                sections[k] = Section.at(p, spec.endDir(), 1);
            } else {
                Vec3d in = p.subtract(points[joints.get(k - 1)]).normalize(), out = points[joints.get(k + 1)].subtract(p).normalize();
                Vec3d bisector = in.add(out).normalize();
                sections[k] = Section.at(p, bisector, 1 / Math.max(0.5, bisector.dot(in)));
            }
        }
        for (int k = 0; k + 1 < n; k++) {
            Section from = sections[k], to = sections[k + 1];
            double length = from.centre().distanceTo(to.centre()) / PX;
            chords.add(length);
            Vec3d forward = to.centre().subtract(from.centre()).normalize();
            Vec3d acrossChord = across(forward);
            Vec3d upChord = cross(forward, acrossChord).normalize();
            int light = spec.ties().nearest((s[joints.get(k)] + s[joints.get(k + 1)]) / 2);
            for (int part = 0; part < RAIL_PROFILE.length; part++) {
                double[] box = RAIL_PROFILE[part];
                double x0 = box[0], x1 = box[1], y0 = box[2], y1 = box[3];
                Texture top = part == RUNNING_PART ? Texture.RUNNING : Texture.RAIL;
                // Top and bottom show across x forward; the sides forward x height (as the block models do).
                builder.strip(from, to, x0, y1, x1, y1, upChord, top, x0 + 8, x1 + 8, length, true, light);
                builder.strip(from, to, x1, y0, x0, y0, upChord.scale(-1), Texture.RAIL, x1 + 8, x0 + 8, length, true, light);
                builder.strip(from, to, x0, y0, x0, y1, acrossChord.scale(-1), Texture.RAIL, 16 - y0, 16 - y1, length, false, light);
                builder.strip(from, to, x1, y1, x1, y0, acrossChord, Texture.RAIL, 16 - y1, 16 - y0, length, false, light);
                if (k == 0) {
                    builder.cap(from, x0, x1, y0, y1, spec.startDir().normalize().scale(-1), light);
                }
                if (k + 1 == n - 1) {
                    builder.cap(to, x0, x1, y0, y1, spec.endDir().normalize(), light);
                }
            }
        }
    }

    // The rail's cross-section where two chords meet: its centre on the rail, and the across and up directions its
    // profile is laid out in (across stretched by the miter's widening).
    private record Section(Vec3d centre, Vec3d a, Vec3d u) {
        static Section at(Vec3d centre, Vec3d dir, double widen) {
            Vec3d f = dir.normalize();
            Vec3d a = across(f);
            Vec3d u = cross(f, a).normalize();
            return new Section(centre, a.scale(widen), u);
        }

        // A profile point, px across and up from the block floor (the rail bottom is RAIL_BOTTOM_PX up).
        Vec3d point(double x, double y) {
            return centre.add(a.scale(x * PX)).add(u.scale((y - RAIL_BOTTOM_PX) * PX));
        }
    }

    private static Vec3d cross(Vec3d p, Vec3d q) {
        return new Vec3d(p.y() * q.z() - p.z() * q.y(), p.z() * q.x() - p.x() * q.z(), p.x() * q.y() - p.y() * q.x());
    }

    // The horizontal unit vector across the track, to the right of dir: +X when dir is +Z.
    static Vec3d across(Vec3d dir) {
        double h = Math.hypot(dir.x(), dir.z());
        return h < 1e-12 ? new Vec3d(1, 0, 0) : new Vec3d(dir.z() / h, 0, -dir.x() / h);
    }

    // How far (in XZ) the points from i to j stray from the straight line between i and j.
    private static double deviation(Vec3d[] points, int i, int j) {
        Vec3d a = points[i], b = points[j];
        double dx = b.x() - a.x(), dz = b.z() - a.z();
        double l = Math.hypot(dx, dz);
        if (l < 1e-12) {
            return 0;
        }
        double worst = 0;
        for (int k = i + 1; k < j; k++) {
            worst = Math.max(worst, Math.abs((points[k].x() - a.x()) * dz - (points[k].z() - a.z()) * dx) / l);
        }
        return worst;
    }

    // A part's frame: across (A), up (U, tilted with the path) and forward (F) unit vectors, and the point on the
    // block-floor level the part sizes are measured from, RAIL_BOTTOM_PX below the path. A x U = F, U x F = A, F x A = U.
    private record Frame(Vec3d origin, Vec3d a, Vec3d u, Vec3d f) {
        static Frame at(Vec3d onPath, Vec3d forward) {
            Vec3d f = forward.normalize();
            Vec3d a = across(f);
            Vec3d u = cross(f, a).normalize();
            return new Frame(onPath.subtract(u.scale(RAIL_BOTTOM_PX * PX)), a, u, f);
        }

        Vec3d axis(int index) {
            return index == 0 ? a : index == 1 ? u : f;
        }

        Vec3d point(double x, double y, double z) {
            return origin.add(a.scale(x * PX)).add(u.scale(y * PX)).add(f.scale(z * PX));
        }

    }

    private static final class Builder {
        // Each face: the axis it faces along (0 across, 1 up, 2 forward), which way, and its two in-plane axes in the
        // order whose cross product is the outward normal, so its quads wind counter-clockwise seen from outside.
        private static final int[][] FACES = {{0, 1, 1, 2}, {0, -1, 2, 1}, {1, 1, 2, 0}, {1, -1, 0, 2}, {2, 1, 0, 1}, {2, -1, 1, 0}};

        private final Vec3d origin;
        private float[] vertices = new float[STRIDE * 4 * 256];
        private int floats;
        private final List<Texture> textures = new ArrayList<>();
        private final List<Integer> lights = new ArrayList<>();

        Builder(Vec3d origin) {
            this.origin = origin;
        }

        // A box, x across, y up and z forward in px; its top in top's texture and every other face in side's.
        void box(Frame frame, double x0, double x1, double y0, double y1, double z0, double z1, Texture side, Texture top, int light) {
            double[] min = {x0, y0, z0}, max = {x1, y1, z1};
            for (int[] face : FACES) {
                int axis = face[0], sign = face[1], a = face[2], b = face[3];
                double fixed = sign > 0 ? max[axis] : min[axis];
                Texture texture = axis == 1 && sign > 0 ? top : side;
                Vec3d normal = frame.axis(axis).scale(sign);
                double[] as = pieces(min[a], max[a]), bs = pieces(min[b], max[b]);
                for (int i = 0; i + 1 < as.length; i++) {
                    for (int j = 0; j + 1 < bs.length; j++) {
                        quad(frame, axis, fixed, a, as[i], as[i + 1], b, bs[j], bs[j + 1], z0, normal, texture, light);
                    }
                }
            }
        }

        // One long face of a rail chord: the edge from profile point (xa, ya) to (xb, yb), swept from one section to the
        // next. Its UV runs across the edge from ua to ub and forward from 0 to length px (along u when alongU).
        void strip(Section from, Section to, double xa, double ya, double xb, double yb, Vec3d normal, Texture texture, double ua, double ub,
                double length, boolean alongV, int light) {
            Vec3d[] corners = {from.point(xa, ya), from.point(xb, yb), to.point(xb, yb), to.point(xa, ya)};
            double[][] uvs = alongV
                    ? new double[][] {{ua, 0}, {ub, 0}, {ub, length}, {ua, length}}
                    : new double[][] {{0, ua}, {0, ub}, {length, ub}, {length, ua}};
            face(corners, uvs, normal, texture, light);
        }

        // A rail chord's end: the profile box in the section's plane, facing normal.
        void cap(Section section, double x0, double x1, double y0, double y1, Vec3d normal, int light) {
            Vec3d[] corners = {section.point(x0, y0), section.point(x1, y0), section.point(x1, y1), section.point(x0, y1)};
            double[][] uvs = {{x0 + 8, 16 - y0}, {x1 + 8, 16 - y0}, {x1 + 8, 16 - y1}, {x0 + 8, 16 - y1}};
            face(corners, uvs, normal, Texture.RAIL, light);
        }

        // A quad with these corners and UVs, wound counter-clockwise seen from the side normal points to.
        private void face(Vec3d[] corners, double[][] uvs, Vec3d normal, Texture texture, int light) {
            Vec3d e1 = corners[1].subtract(corners[0]), e2 = corners[2].subtract(corners[0]);
            boolean flip = cross(e1, e2).dot(normal) < 0;
            for (int c = 0; c < 4; c++) {
                int k = flip ? 3 - c : c;
                Vec3d p = corners[k].subtract(origin);
                add((float) p.x(), (float) p.y(), (float) p.z(), (float) uvs[k][0], (float) uvs[k][1], (float) normal.x(), (float) normal.y(),
                        (float) normal.z());
            }
            textures.add(texture);
            lights.add(light);
        }

        // One face piece: corners (a0, b0), (a1, b0), (a1, b1), (a0, b1). UVs as the block models have them: the top
        // and bottom show across x forward, the sides across or forward x height, each piece wrapped into its sprite.
        private void quad(Frame frame, int axis, double fixed, int a, double a0, double a1, int b, double b0, double b1, double zBase,
                Vec3d normal, Texture texture, int light) {
            int uAxis = axis == 0 ? 2 : 0;
            int vAxis = axis == 1 ? 2 : 1;
            double[][] corners = {{a0, b0}, {a1, b0}, {a1, b1}, {a0, b1}};
            double uOffset = uvOffset(uAxis, a, a0, a1, b, b0, b1, fixed, zBase);
            double vOffset = uvOffset(vAxis, a, a0, a1, b, b0, b1, fixed, zBase);
            for (double[] corner : corners) {
                double[] local = new double[3];
                local[axis] = fixed;
                local[a] = corner[0];
                local[b] = corner[1];
                Vec3d p = frame.point(local[0], local[1], local[2]).subtract(origin);
                double u = raw(uAxis, local[uAxis], zBase) - uOffset;
                double v = raw(vAxis, local[vAxis], zBase) - vOffset;
                add((float) p.x(), (float) p.y(), (float) p.z(), (float) u, (float) v, (float) normal.x(), (float) normal.y(), (float) normal.z());
            }
            textures.add(texture);
            lights.add(light);
        }

        // The UV coordinate a local coordinate maps to before wrapping: across is shifted so the middle tie piece is
        // one whole sprite, forward counts from the box's start, and height runs down the sprite.
        private static double raw(int axis, double value, double zBase) {
            return switch (axis) {
                case 0 -> value + 8;
                case 1 -> 16 - value;
                default -> value - zBase;
            };
        }

        // Where the piece's extent along uvAxis starts in UV before mapping into 0..16: the multiple of 16 at or below
        // its start, or, when that would run past 16, its end less 16.
        private static double uvOffset(int uvAxis, int a, double a0, double a1, int b, double b0, double b1, double fixed, double zBase) {
            double lo, hi;
            if (uvAxis == a) {
                lo = raw(uvAxis, a0, zBase);
                hi = raw(uvAxis, a1, zBase);
            } else if (uvAxis == b) {
                lo = raw(uvAxis, b0, zBase);
                hi = raw(uvAxis, b1, zBase);
            } else {
                lo = hi = raw(uvAxis, fixed, zBase);
            }
            double min = Math.min(lo, hi), max = Math.max(lo, hi);
            double offset = Math.floor(min / 16 + 1e-9) * 16;
            if (max - offset > 16 + 1e-6) {
                offset = max - 16;
            }
            return offset;
        }

        // A range cut into equal pieces no longer than 16 px.
        private static double[] pieces(double from, double to) {
            int n = Math.max(1, (int) Math.ceil((to - from) / 16 - 1e-9));
            double[] cuts = new double[n + 1];
            for (int i = 0; i <= n; i++) {
                cuts[i] = from + (to - from) * i / n;
            }
            return cuts;
        }

        private void add(float... vertex) {
            if (floats + vertex.length > vertices.length) {
                vertices = Arrays.copyOf(vertices, vertices.length * 2);
            }
            System.arraycopy(vertex, 0, vertices, floats, vertex.length);
            floats += vertex.length;
        }

        Mesh build(Vec3d[] lightPoints, double[] chords) {
            int[] lightGroups = lights.stream().mapToInt(Integer::intValue).toArray();
            return new Mesh(Arrays.copyOf(vertices, floats), textures.toArray(Texture[]::new), lightGroups, lightPoints, chords);
        }
    }
}
