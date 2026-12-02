/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.client;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntPredicate;

import org.jspecify.annotations.Nullable;
import net.zagdrath.arcforge.railroading.track.geom.BezierPath;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// Builds the quads of a piece of track along a path: ties (with their tie plates) at even spacing, turned and tilted to
// the path, and the two rails along the curves 17 px either side of the centre line. Each rail is one unbroken strip of
// straight chords: neighbouring chords share the rail's cross-section where they meet, cut on the angle between them, so
// nothing overlaps or gaps; and its ends are cut square to the track where the straight track it joins ends, so its
// profile meets that rail's exactly.
//
// Where another rail runs alongside within a rail's width (the straight track a curve branches off, the curve built
// before it from the same end, a line it crosses at a shallow angle), the rail is cut back at each joint to what isn't
// inside that rail: so it grows out of it as a tapered switch blade, and where two rails cross they meet in a clean frog,
// with no faces in one plane to flicker. Those stretches are marked as blades (Mesh.blades), the parts a switch will move. The parts and their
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
    static final double[][] RAIL_PROFILE = {{-2, 2, 1, 2}, {-1, 1, 2, 4}, {-2, -1, 4, 5}, {-1, 1, 4, 5}, {1, 2, 4, 5}};
    static final int RUNNING_PART = 3;
    // How closely another rail has to follow a rail to cut it back: the cosine of 35 degrees.
    private static final double ALONGSIDE = Math.cos(Math.toRadians(35));
    // Half the rail head's width, px.
    static final double HEAD = 2;
    // The gap beside a rail's head that a wheel's flange runs in, px.
    static final double FLANGEWAY = 1.5;
    // How far a chord's width may stray from changing steadily, px.
    private static final double MAX_WIDTH_DEVIATION = 0.1;

    public enum Texture {
        RAIL,
        RUNNING,
        PLATE,
        TIE,
        // A switch stand's (SwitchStandMesher) and its throw rod.
        IRON,
        STEEL,
        PAINT_YELLOW,
        PAINT_RED,
        PAINT_GREEN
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

    // Another rail the mesh's rails give way to: a straight piece of its centre line at the rail bottom. Where it's known
    // (a diamond's or a turnout piece's rails), which way its track lies (inward, square to it) and its rank: where rails
    // cross steeply, the lower-ranked runs through, slotted only for the other track's flanges (crossed).
    public record RailLine(Vec3d from, Vec3d to, @Nullable Vec3d inward, int rank) {
        public RailLine(Vec3d from, Vec3d to) {
            this(from, to, null, 0);
        }
    }

    // Quads as STRIDE floats per vertex, four vertices each; per quad, its texture, the tie whose light it takes, and
    // whether it's part of a switch blade. chords are the rail chords' lengths in px.
    public record Mesh(float[] vertices, Texture[] textures, int[] lightGroups, Vec3d[] lightPoints, double[] chords, boolean[] blades) {
        public int quadCount() {
            return textures.length;
        }

        // Meshes made from the same origin, as one.
        public static Mesh concat(List<Mesh> meshes) {
            if (meshes.size() == 1) {
                return meshes.getFirst();
            }
            int floats = 0, quads = 0, lights = 0, chords = 0;
            for (Mesh mesh : meshes) {
                floats += mesh.vertices.length;
                quads += mesh.quadCount();
                lights += mesh.lightPoints.length;
                chords += mesh.chords.length;
            }
            float[] vertices = new float[floats];
            Texture[] textures = new Texture[quads];
            int[] groups = new int[quads];
            Vec3d[] points = new Vec3d[lights];
            double[] allChords = new double[chords];
            boolean[] blades = new boolean[quads];
            int f = 0, q = 0, l = 0, c = 0;
            for (Mesh mesh : meshes) {
                System.arraycopy(mesh.vertices, 0, vertices, f, mesh.vertices.length);
                System.arraycopy(mesh.textures, 0, textures, q, mesh.quadCount());
                System.arraycopy(mesh.blades, 0, blades, q, mesh.quadCount());
                for (int k = 0; k < mesh.quadCount(); k++) {
                    groups[q + k] = mesh.lightGroups[k] + l;
                }
                System.arraycopy(mesh.lightPoints, 0, points, l, mesh.lightPoints.length);
                System.arraycopy(mesh.chords, 0, allChords, c, mesh.chords.length);
                f += mesh.vertices.length;
                q += mesh.quadCount();
                l += mesh.lightPoints.length;
                c += mesh.chords.length;
            }
            return new Mesh(vertices, textures, groups, points, allChords, blades);
        }
    }

    private TrackMesher() {}

    // Meshes spec in coordinates relative to origin (blocks).
    public static Mesh mesh(Spec spec, Vec3d origin) {
        return mesh(spec, origin, k -> true);
    }

    // The same, with only the ties keepTie accepts (by index); the others are left out but still light the rails.
    public static Mesh mesh(Spec spec, Vec3d origin, IntPredicate keepTie) {
        return mesh(spec, origin, keepTie, List.of());
    }

    // The same, the rails giving way to these others (see the class comment).
    public static Mesh mesh(Spec spec, Vec3d origin, IntPredicate keepTie, List<RailLine> others) {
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
            rail(builder, spec, side, chords, others);
        }
        return builder.build(lightPoints, chords.stream().mapToDouble(Double::doubleValue).toArray());
    }

    // One rail: the centre line offset across by the gauge, each point giving way to any other rail alongside.
    private static void rail(Builder builder, Spec spec, int side, List<Double> chords, List<RailLine> others) {
        int steps = Math.max(2, (int) Math.ceil((spec.end() - spec.start()) * 16));
        List<RailPoint> points = new ArrayList<>();
        int[] lights = new int[steps + 1];
        for (int i = 0; i <= steps; i++) {
            double s = spec.start() + (spec.end() - spec.start()) * i / steps;
            Vec3d centre, dir;
            if (i == 0) {
                centre = spec.railStart();
                dir = spec.startDir();
            } else if (i == steps) {
                centre = spec.railEnd();
                dir = spec.endDir();
            } else {
                centre = spec.path().positionAt(s);
                dir = spec.path().tangentAt(s);
            }
            Vec3d at = centre.add(across(dir).scale(side * GAUGE));
            double offset = lateral(at, dir, others, 4);
            double[] head = crossed(at, dir, others, 0) ? new double[] {0, 0} : giveWay(offset);
            points.add(new RailPoint(at, dir, head[0], head[1]));
            lights[i] = spec.ties().nearest(s);
        }
        sweep(builder, points, lights, chords, i -> !Double.isNaN(lateral(points.get(i).centre(), points.get(i).dir(), others, 4)));
    }

    // A rail's head across at a point (px from its centre), giving way to another rail whose centre is offset across
    // (NaN for none): the head less what's inside that rail. Cut away entirely, it's an empty extent at the side it
    // would grow from.
    static double[] giveWay(double offset) {
        if (Double.isNaN(offset)) {
            return new double[] {-HEAD, HEAD};
        }
        if (offset < 0) {
            double a = Math.min(Math.max(-HEAD, offset + HEAD), HEAD);
            return new double[] {a, HEAD};
        }
        double b = Math.max(Math.min(HEAD, offset - HEAD), -HEAD);
        return new double[] {-HEAD, b};
    }

    // Whether a point on a rail is where another rail crosses it at a steep angle (35 degrees or more): within that
    // rail's head and a flangeway of its centre line, measured square to it, plus however far this rail's own head reaches
    // across it at that angle. The rail is cut there, leaving the gap a wheel's flange runs through.
    static boolean crossed(Vec3d point, Vec3d dir, List<RailLine> rails) {
        return crossed(point, dir, rails, Integer.MAX_VALUE);
    }

    // The same for a rail of rank: against rails whose track side is known, the way a crossing's casting is: where the
    // rail heads meet they're solid, the one ranked first running through; each rail is slotted a flangeway wide on the
    // inside of the other's head, where the other track's flanges pass; and the one ranked second gives way to the other's
    // head too.
    static boolean crossed(Vec3d point, Vec3d dir, List<RailLine> rails, int rank) {
        return crossed(point, dir, rails, rank, line -> ALONGSIDE);
    }

    // The same, each line counting as crossing steeply below its own cosine (alongside).
    static boolean crossed(Vec3d point, Vec3d dir, List<RailLine> rails, int rank, java.util.function.ToDoubleFunction<RailLine> alongside) {
        Vec3d f = dir.normalize();
        for (RailLine line : rails) {
            Vec3d along = line.to().subtract(line.from());
            double length = along.length();
            if (length < 1e-9) {
                continue;
            }
            along = along.scale(1 / length);
            double cos = Math.abs(along.dot(f));
            if (cos >= alongside.applyAsDouble(line)) {
                continue;
            }
            double reach = (HEAD + FLANGEWAY + HEAD * cos) * PX;
            Vec3d rel = point.subtract(line.from());
            double t = rel.dot(along);
            if (t < -reach || t > length + reach || Math.abs(rel.y()) > 2 * PX) {
                continue;
            }
            Vec3d square = rel.subtract(along.scale(t));
            if (line.inward() == null) {
                if (Math.hypot(square.x(), square.z()) < reach) {
                    return true;
                }
                continue;
            }
            // How far (px) towards the other's track this point is from its centre line, and how far this rail's head
            // reaches either side of that, measured the same way.
            double inward = square.dot(line.inward()) / PX, half = HEAD * cos;
            double lo = rank < line.rank() ? HEAD : -HEAD, hi = HEAD + FLANGEWAY;
            if (inward - half < hi && inward + half > lo) {
                return true;
            }
        }
        return false;
    }

    // How far across (px, along the right of dir) the nearest of some rails runs alongside a point: within 35 degrees
    // of dir, level with it, and reaching past it. NaN when none is within range px.
    static double lateral(Vec3d point, Vec3d dir, List<RailLine> rails, double range) {
        return lateral(point, dir, rails, range, ALONGSIDE);
    }

    // The same, counting rails within the angle whose cosine is alongside.
    static double lateral(Vec3d point, Vec3d dir, List<RailLine> rails, double range, double alongside) {
        Vec3d f = dir.normalize(), side = across(f);
        double best = Double.NaN;
        for (RailLine line : rails) {
            Vec3d along = line.to().subtract(line.from());
            double length = along.length();
            if (length < 1e-9) {
                continue;
            }
            along = along.scale(1 / length);
            if (Math.abs(along.dot(f)) < alongside) {
                continue;
            }
            // Only a line the point lies beside (its square from the point lands on it, give or take half a pixel).
            double t = point.subtract(line.from()).dot(along);
            if (t < -0.5 * PX || t > length + 0.5 * PX) {
                continue;
            }
            Vec3d d = line.from().add(along.scale(Math.clamp(t, 0, length))).subtract(point);
            if (Math.abs(d.y()) > 2 * PX) {
                continue;
            }
            double offset = d.dot(side) / PX;
            if (Math.abs(offset) < range && (Double.isNaN(best) || Math.abs(offset) < Math.abs(best))) {
                best = offset;
            }
        }
        return best;
    }

    // A point along a rail: its centre line at the rail bottom, its direction, and how far its head reaches across from
    // that line to each side (px, lo..hi; the full rail is -2..2, and lo >= hi is no rail there).
    record RailPoint(Vec3d centre, Vec3d dir, double lo, double hi) {
        boolean present() {
            return hi - lo > 1e-6;
        }
    }

    // Sweeps the rail's profile along points: cut into straight chords where it bends less than 0.2 px (and its width
    // changes evenly), each a run of present points with its ends capped. The base and head span the head's extent; the
    // web and the running surface are its middle half. lights gives each point's light; blade, which points are a switch
    // blade's.
    static void sweep(Builder builder, List<RailPoint> points, int[] lights, List<Double> chords, IntPredicate blade) {
        int n = points.size();
        int i = 0;
        while (i < n) {
            if (!points.get(i).present()) {
                i++;
                continue;
            }
            int end = i;
            while (end + 1 < n && points.get(end + 1).present()) {
                end++;
            }
            if (end > i) {
                sweepRun(builder, points.subList(i, end + 1), i, lights, chords, blade);
            }
            i = end + 1;
        }
    }

    private static void sweepRun(Builder builder, List<RailPoint> run, int first, int[] lights, List<Double> chords, IntPredicate blade) {
        int n = run.size();
        Vec3d[] centres = new Vec3d[n];
        for (int k = 0; k < n; k++) {
            centres[k] = run.get(k).centre();
        }
        List<Integer> joints = new ArrayList<>();
        joints.add(0);
        int i = 0;
        while (i < n - 1) {
            int j = i + 1;
            while (j < n - 1 && centres[i].distanceTo(centres[j + 1]) <= MAX_CHORD && deviation(centres, i, j + 1) <= MAX_CHORD_DEVIATION
                    && widthDeviation(run, i, j + 1) <= MAX_WIDTH_DEVIATION) {
                j++;
            }
            joints.add(j);
            i = j;
        }
        int m = joints.size();
        Section[] sections = new Section[m];
        for (int k = 0; k < m; k++) {
            RailPoint point = run.get(joints.get(k));
            if (k == 0 || k == m - 1) {
                sections[k] = Section.at(point.centre(), point.dir(), 1);
            } else {
                Vec3d p = point.centre();
                Vec3d in = p.subtract(centres[joints.get(k - 1)]).normalize(), out = centres[joints.get(k + 1)].subtract(p).normalize();
                Vec3d bisector = in.add(out).normalize();
                sections[k] = Section.at(p, bisector, 1 / Math.max(0.5, bisector.dot(in)));
            }
        }
        for (int k = 0; k + 1 < m; k++) {
            Section from = sections[k], to = sections[k + 1];
            RailPoint fromPoint = run.get(joints.get(k)), toPoint = run.get(joints.get(k + 1));
            double length = from.centre().distanceTo(to.centre()) / PX;
            if (length < 1e-6) {
                continue;
            }
            Vec3d forward = to.centre().subtract(from.centre()).normalize();
            // A chord turning more than 60 degrees off the rail is a step back in its points (where a rail is pinned
            // beside another): it would twist its faces inside out, so it's left as a gap.
            if (forward.dot(fromPoint.dir().normalize()) < 0.5 || forward.dot(toPoint.dir().normalize()) < 0.5) {
                continue;
            }
            chords.add(length);
            Vec3d acrossChord = across(forward);
            Vec3d upChord = cross(forward, acrossChord).normalize();
            int light = lights[first + joints.get(k)];
            builder.blade = blade.test(first + joints.get(k)) || blade.test(first + joints.get(k + 1));
            for (int part = 0; part < RAIL_PROFILE.length; part++) {
                double y0 = RAIL_PROFILE[part][2], y1 = RAIL_PROFILE[part][3];
                double[] f = extent(part, fromPoint), t = extent(part, toPoint);
                if (f[1] - f[0] < 1e-6 && t[1] - t[0] < 1e-6) {
                    continue;
                }
                Texture top = part == RUNNING_PART ? Texture.RUNNING : Texture.RAIL;
                // Top and bottom show across x forward; the sides forward x height (as the block models do).
                builder.face(new Vec3d[] {from.point(f[0], y1), from.point(f[1], y1), to.point(t[1], y1), to.point(t[0], y1)},
                        new double[][] {{f[0] + 8, 0}, {f[1] + 8, 0}, {t[1] + 8, length}, {t[0] + 8, length}}, upChord, top, light);
                builder.face(new Vec3d[] {from.point(f[1], y0), from.point(f[0], y0), to.point(t[0], y0), to.point(t[1], y0)},
                        new double[][] {{f[1] + 8, 0}, {f[0] + 8, 0}, {t[0] + 8, length}, {t[1] + 8, length}}, upChord.scale(-1), Texture.RAIL, light);
                builder.face(new Vec3d[] {from.point(f[0], y0), from.point(f[0], y1), to.point(t[0], y1), to.point(t[0], y0)},
                        new double[][] {{0, 16 - y0}, {0, 16 - y1}, {length, 16 - y1}, {length, 16 - y0}}, acrossChord.scale(-1), Texture.RAIL, light);
                builder.face(new Vec3d[] {from.point(f[1], y1), from.point(f[1], y0), to.point(t[1], y0), to.point(t[1], y1)},
                        new double[][] {{0, 16 - y1}, {0, 16 - y0}, {length, 16 - y0}, {length, 16 - y1}}, acrossChord, Texture.RAIL, light);
                if (k == 0 && f[1] - f[0] > 1e-6) {
                    builder.cap(from, f[0], f[1], y0, y1, fromPoint.dir().normalize().scale(-1), light);
                }
                if (k + 1 == m - 1 && t[1] - t[0] > 1e-6) {
                    builder.cap(to, t[0], t[1], y0, y1, toPoint.dir().normalize(), light);
                }
            }
        }
        builder.blade = false;
    }

    // A profile part's extent across at a point: the base and the head's two sides span the head's extent, the web and
    // the running surface its middle half.
    static double[] extent(int part, RailPoint point) {
        double lo = point.lo(), hi = point.hi(), quarter = (hi - lo) / 4, mid = (lo + hi) / 2;
        return switch (part) {
            case 0 -> new double[] {lo, hi};
            case 1, RUNNING_PART -> new double[] {mid - quarter, mid + quarter};
            case 2 -> new double[] {lo, mid - quarter};
            default -> new double[] {mid + quarter, hi};
        };
    }

    // How far the points from i to j stray from a steady change of width between i and j, in px.
    private static double widthDeviation(List<RailPoint> run, int i, int j) {
        RailPoint a = run.get(i), b = run.get(j);
        double worst = 0;
        for (int k = i + 1; k < j; k++) {
            double f = (double) (k - i) / (j - i);
            RailPoint p = run.get(k);
            worst = Math.max(worst, Math.max(Math.abs(p.lo() - (a.lo() + (b.lo() - a.lo()) * f)), Math.abs(p.hi() - (a.hi() + (b.hi() - a.hi()) * f))));
        }
        return worst;
    }

    // The rail's cross-section where two chords meet: its centre on the rail, and the across and up directions its
    // profile is laid out in (across stretched by the miter's widening).
    record Section(Vec3d centre, Vec3d a, Vec3d u) {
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

    static Vec3d cross(Vec3d p, Vec3d q) {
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
    record Frame(Vec3d origin, Vec3d a, Vec3d u, Vec3d f) {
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

    static final class Builder {
        // Each face: the axis it faces along (0 across, 1 up, 2 forward), which way, and its two in-plane axes in the
        // order whose cross product is the outward normal, so its quads wind counter-clockwise seen from outside.
        private static final int[][] FACES = {{0, 1, 1, 2}, {0, -1, 2, 1}, {1, 1, 2, 0}, {1, -1, 0, 2}, {2, 1, 0, 1}, {2, -1, 1, 0}};

        private final Vec3d origin;
        private float[] vertices = new float[STRIDE * 4 * 256];
        private int floats;
        private final List<Texture> textures = new ArrayList<>();
        private final List<Integer> lights = new ArrayList<>();
        private final List<Boolean> blades = new ArrayList<>();
        // Whether the quads being added are a switch blade's.
        boolean blade;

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

        // A rail chord's end: the profile box in the section's plane, facing normal.
        void cap(Section section, double x0, double x1, double y0, double y1, Vec3d normal, int light) {
            Vec3d[] corners = {section.point(x0, y0), section.point(x1, y0), section.point(x1, y1), section.point(x0, y1)};
            double[][] uvs = {{x0 + 8, 16 - y0}, {x1 + 8, 16 - y0}, {x1 + 8, 16 - y1}, {x0 + 8, 16 - y1}};
            face(corners, uvs, normal, Texture.RAIL, light);
        }

        // A quad with these corners and UVs, wound counter-clockwise seen from the side normal points to. A tapered face
        // can have two corners in one place (a triangle); it starts at a corner whose neighbours aren't, so its first
        // three corners still show its winding.
        void face(Vec3d[] corners, double[][] uvs, Vec3d normal, Texture texture, int light) {
            boolean flip = cross(corners[2].subtract(corners[0]), corners[3].subtract(corners[1])).dot(normal) < 0;
            int[] order = flip ? new int[] {3, 2, 1, 0} : new int[] {0, 1, 2, 3};
            int startAt = 0;
            for (int r = 0; r < 4; r++) {
                Vec3d p0 = corners[order[r]], p1 = corners[order[(r + 1) % 4]], p2 = corners[order[(r + 2) % 4]];
                if (cross(p1.subtract(p0), p2.subtract(p0)).length() > 1e-12) {
                    startAt = r;
                    break;
                }
            }
            for (int c = 0; c < 4; c++) {
                int k = order[(startAt + c) % 4];
                Vec3d p = corners[k].subtract(origin);
                add((float) p.x(), (float) p.y(), (float) p.z(), (float) uvs[k][0], (float) uvs[k][1], (float) normal.x(), (float) normal.y(),
                        (float) normal.z());
            }
            textures.add(texture);
            lights.add(light);
            blades.add(blade);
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
            blades.add(blade);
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
            boolean[] bladeFlags = new boolean[blades.size()];
            for (int q = 0; q < bladeFlags.length; q++) {
                bladeFlags[q] = blades.get(q);
            }
            return new Mesh(Arrays.copyOf(vertices, floats), textures.toArray(Texture[]::new), lightGroups, lightPoints, chords, bladeFlags);
        }
    }
}
