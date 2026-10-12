/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.client;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import net.zagdrath.arcforge.railroading.track.geom.BezierPath;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// Builds the quads of a piece of track along a path: ties (with their tie plates) at even spacing, turned and tilted to
// the path, and the two rails as straight chords of the curves 17 px either side of the centre line. The parts and their
// sizes are the straight block models' (px; across from the centre line, y up from the block's floor):
//
//   ties 48 across x 2 tall x 4 along; tie plates 6 x 1 x 2 at y 1.5, centred on each rail; rails 34 px apart, each a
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
    // The rail bottom, where the path runs, above the floor the part sizes are measured from.
    private static final double RAIL_BOTTOM_PX = 2;
    // Rails are cut into chords no longer than a block and no further than 0.2 px off the curve...
    private static final double MAX_CHORD = 1.0;
    private static final double MAX_CHORD_DEVIATION = 0.2 * PX;
    // ...each a little longer than its chord at both ends, so the joints close on the outside of a curve.
    private static final double CHORD_OVERLAP_PX = 0.3;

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
    // chords are the rail chords' lengths in px, overlap included.
    public record Mesh(float[] vertices, Texture[] textures, int[] lightGroups, Vec3d[] lightPoints, double[] chords) {
        public int quadCount() {
            return textures.length;
        }
    }

    private TrackMesher() {}

    // Meshes spec in coordinates relative to origin (blocks).
    public static Mesh mesh(Spec spec, Vec3d origin) {
        Builder builder = new Builder(origin);
        Ties ties = spec.ties();
        Vec3d[] lightPoints = new Vec3d[ties.count()];
        for (int k = 0; k < ties.count(); k++) {
            double s = ties.at(k);
            Vec3d p = spec.path().positionAt(s);
            lightPoints[k] = p;
            Frame frame = Frame.at(p, spec.path().tangentAt(s));
            builder.box(frame, -24, 24, 0, 2, -2, 2, Texture.TIE, Texture.TIE, k);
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

    // One rail: the centre line offset across by the gauge, cut into chords, each the rail's profile along it.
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
        int i = 0;
        while (i < steps) {
            int j = i + 1;
            while (j < steps && points[i].distanceTo(points[j + 1]) <= MAX_CHORD && deviation(points, i, j + 1) <= MAX_CHORD_DEVIATION) {
                j++;
            }
            Vec3d from = points[i], to = points[j];
            double length = from.distanceTo(to) / PX + 2 * CHORD_OVERLAP_PX;
            chords.add(length);
            Frame frame = Frame.at(from.lerp(to, 0.5), to.subtract(from));
            int light = spec.ties().nearest((s[i] + s[j]) / 2);
            double half = length / 2;
            builder.box(frame, -2, 2, 1, 2, -half, half, Texture.RAIL, Texture.RAIL, light);
            builder.box(frame, -1, 1, 2, 4, -half, half, Texture.RAIL, Texture.RAIL, light);
            builder.box(frame, -2, -1, 4, 5, -half, half, Texture.RAIL, Texture.RAIL, light);
            builder.box(frame, -1, 1, 4, 5, -half, half, Texture.RAIL, Texture.RUNNING, light);
            builder.box(frame, 1, 2, 4, 5, -half, half, Texture.RAIL, Texture.RAIL, light);
            i = j;
        }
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

        private static Vec3d cross(Vec3d p, Vec3d q) {
            return new Vec3d(p.y() * q.z() - p.z() * q.y(), p.z() * q.x() - p.x() * q.z(), p.x() * q.y() - p.y() * q.x());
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
