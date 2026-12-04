/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.client;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import net.zagdrath.arcforge.railroading.track.TrackBlockEntity;
import net.zagdrath.arcforge.railroading.track.TrackBlock;
import net.zagdrath.arcforge.railroading.track.TrackConnection;
import net.zagdrath.arcforge.railroading.track.TrackCrossings;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.TrackSettings;
import net.zagdrath.arcforge.railroading.track.TrackShape;
import net.zagdrath.arcforge.railroading.track.TrackTurnouts;
import net.zagdrath.arcforge.railroading.track.geom.Bezier;
import net.zagdrath.arcforge.railroading.track.geom.BezierPath;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.StraightPath;
import net.zagdrath.arcforge.railroading.track.geom.TrackPath;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// What the track renderer meshes, so curves join the track blocks at their ends seamlessly.
//
// Every node draws its own block: a north-south or east-west node with its straight block model, a diagonal node with
// a one-step straight segment (diagonal()). So a curve is meshed only between its nodes' block edges, and its rails start
// and end exactly where the nodes' rails do. Its first and last ties go one tie spacing past the node's tie nearest that
// edge, so the spacing carries on from the straight track; the ties between are evenly spaced.
//
// A joint (TrackJointBlock) draws nothing itself: the curves on its two ends meet at its point, each with its first tie
// half a spacing from it, so the spacing carries on from one to the other.
public final class TrackRenderGeometry {
    private static final double SQRT2 = Math.sqrt(2);
    // Where each straight model slice's ties are, along the model's +Z (px), by phase (see blockmodels_track.py).
    private static final int[][] STRAIGHT_TIES = {{10}, {6}, {2, 14}};

    private TrackRenderGeometry() {}

    // A connection, meshed from its primary node's block corner.
    public static TrackMesher.Spec connection(TrackConnection connection) {
        return trimmed(connection, 0, 0);
    }

    // A connection in the world, less the stretches turnouts at its ends draw (TrackTurnouts): it starts and ends where
    // they do, its ties carrying on from theirs. Null when turnouts take all of it.
    public static TrackMesher.@Nullable Spec connection(BlockGetter level, TrackConnection connection) {
        double fromA = TrackTurnouts.trim(level, connection, connection.a()), fromB = TrackTurnouts.trim(level, connection, connection.b());
        if (fromA + fromB >= connection.path().length() - (fromA > 0 && fromB > 0 ? SHARE_GAP : 1e-3)) {
            return null;
        }
        return trimmed(connection, fromA, fromB);
    }

    // A connection less fromA blocks at its a end and fromB at its b end (where turnouts draw it), or null when that
    // leaves nothing.
    public static TrackMesher.@Nullable Spec connection(TrackConnection connection, double fromA, double fromB) {
        return fromA + fromB >= connection.path().length() - 1e-3 ? null : trimmed(connection, fromA, fromB);
    }

    private static TrackMesher.Spec trimmed(TrackConnection connection, double fromA, double fromB) {
        BezierPath path = connection.path();
        double length = path.length(), start = fromA, end = length - fromB;
        TrackShape aShape = TrackShape.of(connection.aDir()), bShape = TrackShape.of(connection.bDir());
        // Where a turnout stops, and at a joint, the ties start half a spacing in; at a block's edge, a spacing past the
        // block's last tie.
        boolean fromA0 = fromA > 0 || connection.aJoint(), fromB0 = fromB > 0 || connection.bJoint();
        double first = fromA0 ? start + TrackMesher.TIE_PITCH / 2 : pitch(aShape) - tieGap(aShape, connection.a(), connection.aDir());
        double last = fromB0 ? end - TrackMesher.TIE_PITCH / 2
                : length - pitch(bShape) + tieGap(bShape, connection.b(), connection.bDir().opposite());
        TrackMesher.Ties ties = last <= first
                ? new TrackMesher.Ties(1, (start + end) / 2, (start + end) / 2)
                : new TrackMesher.Ties((int) Math.round((last - first) / TrackMesher.TIE_PITCH) + 1, first, last);
        Vec3d startDir = fromA0 ? path.tangentAt(start) : connection.aDir().unit();
        Vec3d endDir = fromB0 ? path.tangentAt(end) : connection.bDir().unit();
        return new TrackMesher.Spec(path, start, end, ties, path.positionAt(start), startDir, path.positionAt(end), endDir);
    }

    // A curve as drawn in the world: less the stretches turnouts at its ends take, and with the stretches where it
    // crosses other track drawn as crossing pieces: straight lines (TrackCrossings, those the lines' blocks have been
    // given to), and other curves (CurveCross: the one first by curveOrder draws it, the other leaves it a gap). The rest
    // is in segments between them, each with its surroundings. Two are equal when they'd draw the same.
    public static final class CurveParts {
        public final List<TrackMesher.Spec> segments = new ArrayList<>();
        public final List<Surroundings> surroundings = new ArrayList<>();
        public final List<TrackCrossings.Crossing> crossings = new ArrayList<>();
        public final List<CurveCross> curveCrossings = new ArrayList<>();
        private final List<Double> bounds = new ArrayList<>();

        @Override
        public boolean equals(Object o) {
            return o instanceof CurveParts other && bounds.equals(other.bounds) && surroundings.equals(other.surroundings)
                    && crossings.equals(other.crossings) && curveCrossings.equals(other.curveCrossings);
        }

        @Override
        public int hashCode() {
            return bounds.hashCode() * 31 + crossings.hashCode();
        }
    }

    // Where two curves cross: the stretch of each in the piece. The owner (first by curveOrder) draws it, running through.
    public record CurveCross(TrackConnection owner, TrackConnection other, double ownerFrom, double ownerTo, double otherFrom, double otherTo) {}

    // How close two tracks' centres come for them to be in one crossing piece: their rails and guard rails in reach.
    private static final double CROSS_REACH = 2 * TrackMesher.GAUGE + 10 / 16.0;
    // How near its own ends a curve can be crossed and still be a crossing (not joining there), and how close two
    // crossings' stretches can come before they clash, blocks.
    private static final double CROSS_END_MARGIN = 1.0, CROSS_CLASH = 0.5;

    private record Gap(double from, double to, @Nullable Object piece) {}

    public static CurveParts parts(BlockGetter level, TrackConnection connection) {
        CurveParts parts = new CurveParts();
        double length = connection.path().length();
        double start = TrackTurnouts.trim(level, connection, connection.a()), end = length - TrackTurnouts.trim(level, connection, connection.b());
        // Turnouts at both ends that all but meet take the whole of it between them (complex).
        if (end - start < (start > 0 && end < length ? SHARE_GAP : 1e-3)) {
            return parts;
        }
        List<Gap> gaps = new ArrayList<>();
        for (TrackCrossings.Crossing crossing : TrackCrossings.of(level, connection)) {
            boolean given = true;
            for (TrackCrossings.Stretch stretch : crossing.lines()) {
                for (BlockPos pos : stretch.blocks()) {
                    BlockState state = level.getBlockState(pos);
                    given &= state.getBlock() instanceof TrackBlock && state.getValue(TrackBlock.TURNOUT);
                }
            }
            if (given && crossing.from() >= start && crossing.to() <= end) {
                gaps.add(new Gap(crossing.from(), crossing.to(), crossing));
            }
        }
        for (TrackConnection other : crossingCurves(level, connection)) {
            boolean owner = curveOrder(connection, other) < 0;
            for (CurveCross cross : owner ? curveCrosses(level, connection, other) : curveCrosses(level, other, connection)) {
                gaps.add(owner ? new Gap(cross.ownerFrom(), cross.ownerTo(), cross) : new Gap(cross.otherFrom(), cross.otherTo(), null));
            }
        }
        gaps.sort(Comparator.comparingDouble(Gap::from));
        double at = start;
        for (Gap gap : gaps) {
            if (gap.from() < at) {
                continue;
            }
            segment(level, connection, parts, at, gap.from());
            if (gap.piece() instanceof TrackCrossings.Crossing crossing) {
                parts.crossings.add(crossing);
            } else if (gap.piece() instanceof CurveCross cross) {
                parts.curveCrossings.add(cross);
            }
            parts.bounds.add(gap.from());
            parts.bounds.add(gap.to());
            at = gap.to();
        }
        segment(level, connection, parts, at, end);
        return parts;
    }

    // Where owner and other cross, each stretch within reach of the other's track; none where they share a node (a
    // junction, the turnouts' business), where it's near either one's ends or the turnouts there, or where it would
    // clash with a crossing of straight track either has.
    public static List<CurveCross> curveCrosses(BlockGetter level, TrackConnection owner, TrackConnection other) {
        List<CurveCross> found = new ArrayList<>();
        if (owner.a().equals(other.a()) || owner.a().equals(other.b()) || owner.b().equals(other.a()) || owner.b().equals(other.b())) {
            return found;
        }
        BezierPath a = owner.path(), b = other.path();
        List<Vec3d> otherLine = sample(b);
        double step = 1 / 16.0;
        List<double[]> runs = new ArrayList<>();
        double runFrom = -1, runTo = -1, closest = Double.MAX_VALUE, closestAt = 0;
        for (double s = 0; s <= a.length() + 1e-9; s += step) {
            double d = distanceTo(otherLine, a.positionAt(Math.min(s, a.length())));
            if (d < CROSS_REACH) {
                if (runFrom < 0) {
                    runFrom = s;
                    closest = Double.MAX_VALUE;
                }
                runTo = Math.min(s, a.length());
                if (d < closest) {
                    closest = d;
                    closestAt = runTo;
                }
            } else if (runFrom >= 0) {
                runs.add(new double[] {runFrom, runTo, closest, closestAt});
                runFrom = -1;
            }
        }
        if (runFrom >= 0) {
            runs.add(new double[] {runFrom, runTo, closest, closestAt});
        }
        if (runs.isEmpty()) {
            return found;
        }
        double[] ownerRange = range(level, owner), otherRange = range(level, other);
        List<double[]> ownerClash = clashes(level, owner), otherClash = clashes(level, other);
        for (double[] run : runs) {
            // They have to cross, not just run close; and where they cross has to be clear of both curves' ends and the
            // turnouts there. The piece takes as much of each either side of that as it may.
            if (run[2] > 0.3 || run[3] < ownerRange[0] || run[3] > ownerRange[1]) {
                continue;
            }
            double ownerFrom = Math.max(run[0], ownerRange[0]), ownerTo = Math.min(run[1], ownerRange[1]);
            List<Vec3d> ownerRun = new ArrayList<>();
            for (double s = run[0]; s <= run[1] + 1e-9; s += 0.25) {
                ownerRun.add(a.positionAt(Math.min(s, run[1])));
            }
            ownerRun.add(a.positionAt(run[1]));
            Vec3d crossing = a.positionAt(run[3]);
            double otherFrom = -1, otherTo = -1, otherAt = 0, otherClosest = Double.MAX_VALUE;
            for (double s = 0; s <= b.length() + 1e-9; s += step) {
                Vec3d p = b.positionAt(Math.min(s, b.length()));
                if (distanceTo(ownerRun, p) < CROSS_REACH) {
                    if (otherFrom < 0) {
                        otherFrom = s;
                    }
                    otherTo = Math.min(s, b.length());
                    double d = p.subtract(crossing).horizontalLength();
                    if (d < otherClosest) {
                        otherClosest = d;
                        otherAt = otherTo;
                    }
                }
            }
            if (otherFrom < 0 || otherAt < otherRange[0] || otherAt > otherRange[1]) {
                continue;
            }
            otherFrom = Math.max(otherFrom, otherRange[0]);
            otherTo = Math.min(otherTo, otherRange[1]);
            if (clashes(ownerClash, ownerFrom, ownerTo) || clashes(otherClash, otherFrom, otherTo)) {
                continue;
            }
            found.add(new CurveCross(owner, other, ownerFrom, ownerTo, otherFrom, otherTo));
        }
        return found;
    }

    // The stretch of a curve a crossing piece can take: clear of its ends and the turnouts there.
    private static double[] range(BlockGetter level, TrackConnection curve) {
        double length = curve.path().length();
        return new double[] {Math.max(CROSS_END_MARGIN, TrackTurnouts.trim(level, curve, curve.a())),
                length - Math.max(CROSS_END_MARGIN, TrackTurnouts.trim(level, curve, curve.b()))};
    }

    private static List<double[]> clashes(BlockGetter level, TrackConnection curve) {
        List<double[]> stretches = new ArrayList<>();
        for (TrackCrossings.Crossing crossing : TrackCrossings.of(level, curve)) {
            stretches.add(new double[] {crossing.from() - CROSS_CLASH, crossing.to() + CROSS_CLASH});
        }
        return stretches;
    }

    private static boolean clashes(List<double[]> stretches, double from, double to) {
        for (double[] stretch : stretches) {
            if (from < stretch[1] && to > stretch[0]) {
                return true;
            }
        }
        return false;
    }

    private static void segment(BlockGetter level, TrackConnection connection, CurveParts parts, double from, double to) {
        if (to - from < 1e-3) {
            return;
        }
        TrackMesher.Spec spec = trimmed(connection, from, connection.path().length() - to);
        parts.segments.add(spec);
        parts.surroundings.add(surroundings(level, connection, spec));
        parts.bounds.add(from);
        parts.bounds.add(to);
    }

    // A track running through a crossing piece, and its ties for a reach (how far across they look for rails).
    record Through(TurnoutMesher.Track track, java.util.function.DoubleFunction<List<TurnoutMesher.Timber>> ties) {}

    // A crossing piece: the tracks running through it first (so they run through where they cross steeply), then the
    // track crossing them. Where it crosses at a shallow angle, the through tracks' ties are long timbers carrying both;
    // where steeply, they carry their own track, and the crossing track keeps its own ties (crossingTies) where they'd
    // clear them.
    static TurnoutMesher.Spec crossPiece(List<Through> through, TurnoutMesher.Track crossing, List<TurnoutMesher.Timber> crossingTies) {
        List<List<Vec3d>> centres = new ArrayList<>();
        List<List<Vec3d>> tangents = new ArrayList<>();
        for (Through t : through) {
            List<Vec3d> points = new ArrayList<>(), dirs = new ArrayList<>();
            for (double s = t.track().from(); s <= t.track().to() + 1e-9; s += 1 / 8.0) {
                double at = Math.min(s, t.track().to());
                points.add(t.track().path().positionAt(at));
                dirs.add(t.track().path().tangentAt(at));
            }
            centres.add(points);
            tangents.add(dirs);
        }
        // The angle they cross at: the crossing track's direction where it's nearest a through track's centre.
        double nearest = Double.MAX_VALUE, cos = 1;
        for (double s = crossing.from(); s <= crossing.to(); s += 1 / 16.0) {
            Vec3d p = crossing.path().positionAt(s), t = crossing.path().tangentAt(s);
            for (int k = 0; k < centres.size(); k++) {
                for (int i = 0; i < centres.get(k).size(); i++) {
                    double d = centres.get(k).get(i).subtract(p).horizontalLength();
                    if (d < nearest) {
                        nearest = d;
                        Vec3d u = tangents.get(k).get(i);
                        cos = Math.abs(t.x() * u.x() + t.z() * u.z()) / (Math.hypot(t.x(), t.z()) * Math.hypot(u.x(), u.z()));
                    }
                }
            }
        }
        boolean shallow = cos > Math.cos(Math.toRadians(35));
        // Under about 65 degrees the crossing track's ties would cross several of the through track's, so the through
        // track's are long timbers carrying both, as on a real diamond that sharp.
        boolean longTimbers = cos > Math.cos(Math.toRadians(65));
        List<TurnoutMesher.Track> tracks = new ArrayList<>();
        List<TurnoutMesher.Timber> timbers = new ArrayList<>();
        for (Through t : through) {
            tracks.add(t.track());
            timbers.addAll(t.ties().apply(longTimbers ? CROSSING_LONG_TIE_REACH : CROSSING_TIE_REACH));
        }
        tracks.add(crossing);
        if (!shallow) {
            // The crossing track's own ties wherever they'd lie clear of the through tracks' (as laid: each as long as the
            // rails it carries), so neither track's rails go without.
            List<double[][]> laid = new ArrayList<>();
            for (TurnoutMesher.Timber tie : timbers) {
                double[][] box = tieBox(tie, tracks);
                if (box != null) {
                    laid.add(box);
                }
            }
            for (TurnoutMesher.Timber tie : crossingTies) {
                double[][] box = tieBox(tie, tracks);
                if (box == null) {
                    continue;
                }
                boolean clear = true;
                for (double[][] other : laid) {
                    if (overlap(box, other)) {
                        clear = false;
                        break;
                    }
                }
                if (clear) {
                    timbers.add(tie);
                    laid.add(box);
                }
            }
        }
        return new TurnoutMesher.Spec(tracks, List.of(), timbers);
    }

    // A tie's footprint as laid (TurnoutMesher): its four corners in XZ, across as far as the rails it carries (those of
    // tracks crossing its line within its reach) and its overhang, 4 px wide (and a hair more, so ties don't touch); null
    // when it carries none.
    private static double @Nullable [][] tieBox(TurnoutMesher.Timber tie, List<TurnoutMesher.Track> tracks) {
        Vec3d f = new Vec3d(tie.dir().x(), 0, tie.dir().z()).normalize(), side = TrackMesher.across(f);
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
        for (TurnoutMesher.Track track : tracks) {
            for (int rail : new int[] {-1, 1}) {
                Vec3d previous = null;
                double before = 0;
                for (double s = track.from(); s <= track.to() + 1e-9; s += 1 / 16.0) {
                    double at = Math.min(s, track.to());
                    Vec3d t = track.path().tangentAt(at);
                    Vec3d p = track.path().positionAt(at).add(TrackMesher.across(t).scale(rail * TrackMesher.GAUGE));
                    double along = p.subtract(tie.at()).dot(f);
                    if (previous != null && (along <= 0) != (before <= 0)) {
                        Vec3d x = previous.lerp(p, before / (before - along));
                        double lateral = x.subtract(tie.at()).dot(side);
                        if (Math.abs(lateral) <= tie.reach()) {
                            lo = Math.min(lo, lateral);
                            hi = Math.max(hi, lateral);
                        }
                    }
                    previous = p;
                    before = along;
                }
            }
        }
        if (lo > hi) {
            return null;
        }
        lo -= 7 / 16.0 + 0.05;
        hi += 7 / 16.0 + 0.05;
        double w = 2 / 16.0 + 0.05;
        double[][] box = new double[4][];
        double[][] corners = {{lo, -w}, {hi, -w}, {hi, w}, {lo, w}};
        for (int k = 0; k < 4; k++) {
            Vec3d c = tie.at().add(side.scale(corners[k][0])).add(f.scale(corners[k][1]));
            box[k] = new double[] {c.x(), c.z()};
        }
        return box;
    }

    // Whether two convex quads (corners in order) overlap: no axis of either's edges separates them.
    private static boolean overlap(double[][] a, double[][] b) {
        for (double[][] shape : new double[][][] {a, b}) {
            for (int k = 0; k < 4; k++) {
                double nx = -(shape[(k + 1) % 4][1] - shape[k][1]), nz = shape[(k + 1) % 4][0] - shape[k][0];
                double minA = Double.MAX_VALUE, maxA = -Double.MAX_VALUE, minB = Double.MAX_VALUE, maxB = -Double.MAX_VALUE;
                for (double[] p : a) {
                    double d = p[0] * nx + p[1] * nz;
                    minA = Math.min(minA, d);
                    maxA = Math.max(maxA, d);
                }
                for (double[] p : b) {
                    double d = p[0] * nx + p[1] * nz;
                    minB = Math.min(minB, d);
                    maxB = Math.max(maxB, d);
                }
                if (maxA < minB || maxB < minA) {
                    return false;
                }
            }
        }
        return true;
    }

    // A curve's own ties over a stretch of it, every TIE_PITCH from half a pitch in, looking reach across.
    static List<TurnoutMesher.Timber> curveTies(TrackPath path, double from, double to, double reach) {
        List<TurnoutMesher.Timber> ties = new ArrayList<>();
        for (double s = from + TrackMesher.TIE_PITCH / 2; s <= to - TrackMesher.TIE_PITCH / 2 + 1e-9; s += TrackMesher.TIE_PITCH) {
            ties.add(new TurnoutMesher.Timber(path.positionAt(s), path.tangentAt(s), reach));
        }
        return ties;
    }

    // A curve's crossing of straight lines as a piece: the lines over their blocks, the curve's stretch.
    public static TurnoutMesher.Spec crossing(TrackCrossings.Crossing crossing) {
        List<Through> through = new ArrayList<>();
        for (TrackCrossings.Stretch stretch : crossing.lines()) {
            List<BlockPos> blocks = stretch.blocks();
            through.add(new Through(DiamondMesher.track(blocks.getFirst(), stretch.line(), 0, blocks.size() - 1), reach -> {
                List<TurnoutMesher.Timber> ties = new ArrayList<>();
                for (BlockPos pos : blocks) {
                    ties.addAll(DiamondMesher.ties(pos, stretch.line(), reach));
                }
                return ties;
            }));
        }
        BezierPath path = crossing.curve().path();
        return crossPiece(through, new TurnoutMesher.Track(path, crossing.from(), crossing.to()), curveTies(path, crossing.from(), crossing.to(), 1.2));
    }

    // Two curves' crossing as a piece: the owner running through, the other crossing it.
    public static TurnoutMesher.Spec curveCrossing(CurveCross cross) {
        BezierPath owner = cross.owner().path(), other = cross.other().path();
        Through through = new Through(new TurnoutMesher.Track(owner, cross.ownerFrom(), cross.ownerTo()),
                reach -> curveTies(owner, cross.ownerFrom(), cross.ownerTo(), reach));
        return crossPiece(List.of(through), new TurnoutMesher.Track(other, cross.otherFrom(), cross.otherTo()),
                curveTies(other, cross.otherFrom(), cross.otherTo(), 1.2));
    }

    // How far across a crossing's through track ties look for rails to carry: its own, its guard rails, and the
    // crossing track's close by.
    private static final double CROSSING_TIE_REACH = 1.6;
    // How far across a shallow crossing's through track its long timbers look: as far as the other's far rail gets.
    private static final double CROSSING_LONG_TIE_REACH = 4.0;

    // A turnout's piece: its routes, timbers carrying on the node's tie spacing, square to its through route (the
    // straight line, or at a joint the curve that carries on through it) if it has one, otherwise to the line between
    // its outermost curves.
    public static TurnoutMesher.Spec turnout(TrackTurnouts.Turnout turnout) {
        TrackShape shape = TrackShape.of(turnout.dir());
        List<TrackPath> paths = turnout.routes().stream().map(TrackTurnouts.Route::path).toList();
        TrackPath reference = turnout.through() >= 0 ? paths.get(turnout.through()) : TurnoutMesher.between(paths.getFirst(), paths.getLast());
        // A joint's timbers carry on from the ties of the curve on its other end: the first half a spacing past its point.
        double first = turnout.joint() ? TrackMesher.TIE_PITCH / 2 : pitch(shape) - tieGap(shape, turnout.node(), turnout.dir());
        double pitch = turnout.joint() ? TrackMesher.TIE_PITCH : pitch(shape);
        return TurnoutMesher.turnout(paths, turnout.length(), turnout.reach(), first, pitch, reference, turnout.setIndex(), standPoint(turnout));
    }

    // Where a turnout's stand is, as a point at its track's height (only how far across matters), or null.
    private static @Nullable Vec3d standPoint(TrackTurnouts.Turnout turnout) {
        BlockPos stand = turnout.stand();
        if (stand == null) {
            return null;
        }
        Vec3d anchor = TrackNodes.anchor(stand);
        return new Vec3d(anchor.x(), turnout.toe().y(), anchor.z());
    }

    // Where a turnout's stand goes (TurnoutMesher.standPlace): the line square to its points through its head ties.
    public static TurnoutMesher.@Nullable StandPlace standPlace(TrackTurnouts.Turnout turnout) {
        return TurnoutMesher.standPlace(turnout(turnout), 0);
    }

    // Turnouts that run into each other, built as one piece: a crossover's two (the curve between them shared, each taking
    // half), and a scissors' four (two crossovers whose curves cross). The first turnout (by node, then end) draws it.
    public record Complex(List<TrackTurnouts.Turnout> turnouts) {
        public TrackTurnouts.Turnout owner() {
            return turnouts.getFirst();
        }

        public TurnoutMesher.Spec spec() {
            return turnouts.size() == 1 ? turnout(turnouts.getFirst()) : complexSpec(turnouts);
        }
    }

    // Turnouts at a curve's two ends that come within this (blocks) of meeting along it share all of it: the stretch left
    // between them is too short to be laid as plain curve (and in a scissors holds the diamond).
    private static final double SHARE_GAP = 4;

    // How many turnouts a piece takes in at most, so a long run of them can't make one huge piece.
    private static final int MAX_COMPLEX = 8;

    // The piece the turnout is part of: it and every turnout joined to it, by a curve the two of them take all of between
    // them, or by such a curve crossing another.
    public static Complex complex(BlockGetter level, TrackTurnouts.Turnout start) {
        List<TrackTurnouts.Turnout> turnouts = new ArrayList<>(List.of(start));
        List<TrackConnection> shared = new ArrayList<>();
        for (int next = 0; next < turnouts.size() && turnouts.size() < MAX_COMPLEX; next++) {
            TrackTurnouts.Turnout turnout = turnouts.get(next);
            for (TrackTurnouts.Route route : turnout.routes()) {
                TrackConnection curve = route.curve();
                if (curve == null || shared.contains(curve)) {
                    continue;
                }
                TrackTurnouts.Turnout far = sharing(level, curve, turnout);
                if (far == null) {
                    continue;
                }
                shared.add(curve);
                add(turnouts, far);
                // Shared curves crossing it, and their turnouts.
                List<Vec3d> centre = sample(curve.path());
                for (TrackConnection other : crossingCurves(level, curve)) {
                    if (shared.contains(other) || !crosses(centre, other)) {
                        continue;
                    }
                    TrackTurnouts.Turnout atA = TrackTurnouts.at(level, other.a(), other.aDir());
                    TrackTurnouts.Turnout atB = atA == null ? null : sharing(level, other, atA);
                    if (atB != null) {
                        add(turnouts, atA);
                        add(turnouts, atB);
                    }
                }
            }
        }
        turnouts.sort(Comparator.comparingLong((TrackTurnouts.Turnout t) -> t.node().asLong()).thenComparingInt(t -> t.dir().ordinal()));
        return new Complex(List.copyOf(turnouts));
    }

    // The turnout at curve's other end from turnout, when the two take all of it between them; otherwise null.
    private static TrackTurnouts.@Nullable Turnout sharing(BlockGetter level, TrackConnection curve, TrackTurnouts.Turnout turnout) {
        BlockPos far = curve.other(turnout.node());
        TrackTurnouts.Turnout other = TrackTurnouts.at(level, far, curve.leavingDir(far));
        return other != null && turnout.length() + other.length() >= curve.path().length() - SHARE_GAP ? other : null;
    }

    private static void add(List<TrackTurnouts.Turnout> turnouts, TrackTurnouts.Turnout turnout) {
        if (turnouts.stream().noneMatch(t -> t.node().equals(turnout.node()) && t.dir() == turnout.dir())) {
            turnouts.add(turnout);
        }
    }

    // Whether a curve's centre line comes within a gauge of another's anywhere: their rails meet.
    private static boolean crosses(List<Vec3d> centre, TrackConnection other) {
        for (Vec3d p : sample(other.path())) {
            if (distanceTo(centre, p) < 2 * TrackMesher.GAUGE) {
                return true;
            }
        }
        return false;
    }

    // The tracks, toes and timbers of joined turnouts: each shared curve whole; each turnout's other curves as far as it
    // reaches; each straight route as far as its turnout reaches, or whole between two turnouts facing each other on a
    // line whose reaches meet. Timbers as each turnout's own, once each. A turnout with a stand keeps its own head ties
    // and its own rod's line (where the stand itself is drawn, and where one may be placed), whichever of the piece's
    // timbers those ties have become: looked for afresh among all the piece's timbers they could be missed (two lines'
    // timbers in a row are one long timber, its middle between the lines) or be another turnout's.
    private static TurnoutMesher.Spec complexSpec(List<TrackTurnouts.Turnout> turnouts) {
        List<TurnoutMesher.Track> tracks = new ArrayList<>();
        // Each turnout's routes' tracks, and whether each leaves from its track's start.
        int[][] trackOf = new int[turnouts.size()][];
        boolean[][] fromStart = new boolean[turnouts.size()][];
        List<TrackConnection> curves = new ArrayList<>();
        List<Integer> curveTracks = new ArrayList<>();
        for (int t = 0; t < turnouts.size(); t++) {
            TrackTurnouts.Turnout turnout = turnouts.get(t);
            trackOf[t] = new int[turnout.routes().size()];
            fromStart[t] = new boolean[turnout.routes().size()];
            for (int k = 0; k < turnout.routes().size(); k++) {
                TrackTurnouts.Route route = turnout.routes().get(k);
                TrackConnection curve = route.curve();
                trackOf[t][k] = -1;
                fromStart[t][k] = true;
                if (curve != null && shares(turnouts, curve, turnout)) {
                    int index = curves.indexOf(curve);
                    if (index < 0) {
                        curves.add(curve);
                        tracks.add(new TurnoutMesher.Track(curve.path(), 0, curve.path().length()));
                        curveTracks.add(tracks.size() - 1);
                        index = curves.size() - 1;
                    }
                    trackOf[t][k] = curveTracks.get(index);
                    fromStart[t][k] = curve.a().equals(turnout.node());
                } else if (curve != null) {
                    tracks.add(new TurnoutMesher.Track(route.path(), 0, Math.min(turnout.length(), route.path().length())));
                    trackOf[t][k] = tracks.size() - 1;
                }
            }
        }
        // Straight routes: merged with a turnout facing back along the same line whose reach meets this one's.
        for (int t = 0; t < turnouts.size(); t++) {
            TrackTurnouts.Turnout turnout = turnouts.get(t);
            int k = straightRoute(turnout);
            if (k < 0 || trackOf[t][k] >= 0) {
                continue;
            }
            Vec3d along = turnout.dir().unit();
            int partner = -1;
            double between = 0;
            for (int u = 0; u < turnouts.size(); u++) {
                TrackTurnouts.Turnout other = turnouts.get(u);
                int j = straightRoute(other);
                if (u == t || j < 0 || trackOf[u][j] >= 0 || other.dir() != turnout.dir().opposite()) {
                    continue;
                }
                Vec3d gap = other.toe().subtract(turnout.toe());
                double ahead = gap.dot(along);
                if (ahead > 0 && gap.subtract(along.scale(ahead)).horizontalLength() < 1e-3 && turnout.length() + other.length() >= ahead - 1e-3) {
                    partner = u;
                    between = ahead;
                }
            }
            if (partner >= 0) {
                tracks.add(new TurnoutMesher.Track(new StraightPath(turnout.toe(), along, between), 0, between));
                trackOf[t][k] = tracks.size() - 1;
                int j = straightRoute(turnouts.get(partner));
                trackOf[partner][j] = tracks.size() - 1;
                fromStart[partner][j] = false;
            } else {
                TrackPath path = turnout.routes().get(k).path();
                tracks.add(new TurnoutMesher.Track(path, 0, Math.min(turnout.reach(), path.length())));
                trackOf[t][k] = tracks.size() - 1;
            }
        }
        List<TurnoutMesher.Toe> toes = new ArrayList<>();
        List<TurnoutMesher.Timber> timbers = new ArrayList<>();
        for (int t = 0; t < turnouts.size(); t++) {
            List<Integer> indices = new ArrayList<>();
            List<Boolean> starts = new ArrayList<>();
            for (int k = 0; k < trackOf[t].length; k++) {
                indices.add(trackOf[t][k]);
                starts.add(fromStart[t][k]);
            }
            TurnoutMesher.Spec own = turnout(turnouts.get(t));
            // A timber in the same row as one already laid (two lines side by side) becomes one long timber under both.
            // laidAs is where each of this turnout's timbers ends up among the piece's.
            int[] laidAs = new int[own.timbers().size()];
            for (int i = 0; i < laidAs.length; i++) {
                TurnoutMesher.Timber timber = own.timbers().get(i);
                laidAs[i] = -1;
                for (int k = 0; k < timbers.size() && laidAs[i] < 0; k++) {
                    TurnoutMesher.Timber other = timbers.get(k);
                    Vec3d d = timber.at().subtract(other.at());
                    if (Math.abs(d.dot(other.dir())) < 0.05 && Math.abs(timber.dir().dot(other.dir())) > 0.999) {
                        double apart = d.horizontalLength();
                        timbers.set(k, new TurnoutMesher.Timber(other.at().lerp(timber.at(), 0.5), other.dir(),
                                Math.max(other.reach(), timber.reach()) + apart / 2));
                        laidAs[i] = k;
                    }
                }
                if (laidAs[i] < 0) {
                    timbers.add(timber);
                    laidAs[i] = timbers.size() - 1;
                }
            }
            Vec3d stand = standPoint(turnouts.get(t));
            TurnoutMesher.StandPlace place = stand == null ? null : TurnoutMesher.standPlace(own, 0);
            if (place != null) {
                place = new TurnoutMesher.StandPlace(new int[] {laidAs[place.ties()[0]], laidAs[place.ties()[1]]}, place.rod(), place.forward(),
                        place.across());
            }
            toes.add(new TurnoutMesher.Toe(indices, starts, turnouts.get(t).setIndex(), stand, place));
        }
        return new TurnoutMesher.Spec(tracks, toes, timbers);
    }

    // Whether turnout takes curve to its other end together with another of turnouts there.
    private static boolean shares(List<TrackTurnouts.Turnout> turnouts, TrackConnection curve, TrackTurnouts.Turnout turnout) {
        BlockPos far = curve.other(turnout.node());
        Dir8 dir = curve.leavingDir(far);
        for (TrackTurnouts.Turnout other : turnouts) {
            if (other.node().equals(far) && other.dir() == dir) {
                return turnout.length() + other.length() >= curve.path().length() - SHARE_GAP;
            }
        }
        return false;
    }

    // The index of a turnout's straight route, or -1.
    private static int straightRoute(TrackTurnouts.Turnout turnout) {
        for (int k = 0; k < turnout.routes().size(); k++) {
            if (turnout.routes().get(k).straight()) {
                return k;
            }
        }
        return -1;
    }

    // Which of a piece's ties sit over track blocks: where a curve runs over a line (at a junction), that line's own ties
    // carry it, and the curve's would only overlap them.
    public static boolean[] tiesOverTrack(BlockGetter level, TrackMesher.Spec spec) {
        boolean[] over = new boolean[spec.ties().count()];
        for (int k = 0; k < over.length; k++) {
            Vec3d p = spec.path().positionAt(spec.ties().at(k));
            over[k] = TrackNodes.shapeAt(level, BlockPos.containing(p.x(), p.y(), p.z())) != null;
        }
        return over;
    }

    // What a curve's mesh depends on around it: the ties it leaves out, and the other rails its own give way to (the
    // turnout's blades and frogs, see TrackMesher). Two are equal when the mesh would be the same.
    public record Surroundings(boolean[] hiddenTies, List<TrackMesher.RailLine> others) {
        @Override
        public boolean equals(Object o) {
            return o instanceof Surroundings other && Arrays.equals(hiddenTies, other.hiddenTies) && others.equals(other.others);
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(hiddenTies) * 31 + others.hashCode();
        }
    }

    // How far apart (blocks) a curve and one built before it from the same end must run before its ties show: closer,
    // they'd overlap the other curve's.
    private static final double TIE_CLEARANCE = 1.0;
    // How often curves are sampled for their surroundings, in blocks.
    private static final double SAMPLE_STEP = 0.5;

    // A curve's surroundings in the world: the straight track around it (not its own two nodes), and the curves that
    // share a node end with it and come before it (curveOrder). Its ties are left out over track blocks and where it
    // runs close beside one of those curves; its rails give way to both.
    public static Surroundings surroundings(BlockGetter level, TrackConnection connection, TrackMesher.Spec spec) {
        BezierPath path = connection.path();
        double length = path.length();
        Set<TrackMesher.RailLine> others = new LinkedHashSet<>();
        Set<BlockPos> seen = new HashSet<>();
        for (double s = 0; s <= length + 1e-9; s += SAMPLE_STEP) {
            Vec3d p = path.positionAt(Math.min(s, length));
            BlockPos under = BlockPos.containing(p.x(), p.y(), p.z());
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    BlockPos pos = under.offset(dx, 0, dz);
                    if (pos.equals(connection.a()) || pos.equals(connection.b()) || !seen.add(pos)) {
                        continue;
                    }
                    TrackShape shape = TrackNodes.shapeAt(level, pos);
                    if (shape != null) {
                        blockRails(others, pos, shape);
                        TrackShape cross = TrackNodes.crossAt(level, pos);
                        if (cross != null) {
                            blockRails(others, pos, cross);
                        }
                    }
                }
            }
        }
        // Other curves: those sharing its nodes (where it's built second, it gives way to them) and those crossing it
        // anywhere (its rails are cut where theirs cross; where it comes second, its ties make way for theirs).
        List<List<Vec3d>> earlier = new ArrayList<>();
        Set<TrackConnection> nearby = new LinkedHashSet<>();
        for (BlockPos node : new BlockPos[] {connection.a(), connection.b()}) {
            if (TrackNodes.nodeAt(level, node) instanceof TrackBlockEntity entity) {
                nearby.addAll(entity.connections());
            }
        }
        nearby.addAll(crossingCurves(level, connection));
        for (TrackConnection other : nearby) {
            if (other.equals(connection)) {
                continue;
            }
            // A curve on the other end of a joint carries this one on: neither gives way to the other.
            if (carriesOn(other, connection)) {
                continue;
            }
            boolean shares = other.a().equals(connection.a()) || other.a().equals(connection.b()) || other.b().equals(connection.a())
                    || other.b().equals(connection.b());
            if (curveOrder(other, connection) < 0 || !shares) {
                for (int side : new int[] {-1, 1}) {
                    curveRails(others, other.path(), side, curveOrder(other, connection) < 0 ? -1 : 1);
                }
            }
            if (curveOrder(other, connection) < 0) {
                earlier.add(sample(other.path()));
            }
        }
        boolean[] hidden = tiesOverTrack(level, spec);
        for (int k = 0; k < hidden.length; k++) {
            if (!hidden[k]) {
                Vec3d p = spec.path().positionAt(spec.ties().at(k));
                for (List<Vec3d> centre : earlier) {
                    if (distanceTo(centre, p) < TIE_CLEARANCE) {
                        hidden[k] = true;
                        break;
                    }
                }
            }
        }
        return new Surroundings(hidden, List.copyOf(others));
    }

    // Whether two curves only meet end to end at joints: every node they share is a joint, with the two on its opposite
    // ends.
    private static boolean carriesOn(TrackConnection p, TrackConnection q) {
        boolean meet = false;
        for (BlockPos node : new BlockPos[] {p.a(), p.b()}) {
            if (node.equals(q.a()) || node.equals(q.b())) {
                if (!p.jointAt(node) || p.leavingDir(node) == q.leavingDir(node)) {
                    return false;
                }
                meet = true;
            }
        }
        return meet;
    }

    // The curves whose bounds meet this one's, held by nodes in loaded chunks around it (on a level, which can be asked
    // which chunks it has loaded; none otherwise).
    private static List<TrackConnection> crossingCurves(BlockGetter level, TrackConnection connection) {
        List<TrackConnection> found = new ArrayList<>();
        if (!(level instanceof Level world)) {
            return found;
        }
        // Nodes holding a curve that reaches this one's box lie within the longest curve's length of it.
        AABB box = connection.bounds();
        AABB search = box.inflate(TrackSettings.limits().maxLength());
        int x0 = SectionPos.blockToSectionCoord(search.minX), x1 = SectionPos.blockToSectionCoord(search.maxX);
        int z0 = SectionPos.blockToSectionCoord(search.minZ), z1 = SectionPos.blockToSectionCoord(search.maxZ);
        for (int cx = x0; cx <= x1; cx++) {
            for (int cz = z0; cz <= z1; cz++) {
                if (!world.hasChunk(cx, cz)) {
                    continue;
                }
                for (BlockEntity entity : world.getChunk(cx, cz).getBlockEntities().values()) {
                    if (entity instanceof TrackBlockEntity node) {
                        for (TrackConnection other : node.connections()) {
                            if (!other.equals(connection) && other.bounds().intersects(box) && !found.contains(other)) {
                                found.add(other);
                            }
                        }
                    }
                }
            }
        }
        return found;
    }

    // Which of two curves sharing a node end comes first: that one draws in full, and the other gives way to it. Any
    // fixed order does; this one is by their nodes' positions.
    public static int curveOrder(TrackConnection p, TrackConnection q) {
        int c = Long.compare(p.primary().asLong(), q.primary().asLong());
        if (c == 0) {
            c = Long.compare(p.other(p.primary()).asLong(), q.other(q.primary()).asLong());
        }
        if (c == 0) {
            c = Integer.compare(p.leavingDir(p.primary()).ordinal(), q.leavingDir(q.primary()).ordinal());
        }
        return c;
    }

    // A track block's two rails along one of its lines, from block edge to block edge (corner to corner on a diagonal).
    // Their rank is -1: a block's model can't be cut, so a curve crossing it gives way (TrackMesher.crossed).
    private static void blockRails(Set<TrackMesher.RailLine> rails, BlockPos pos, TrackShape shape) {
        Dir8 dir = shape.positive();
        Vec3d anchor = TrackNodes.anchor(pos);
        double half = TrackNodes.halfStep(dir);
        Vec3d across = TrackMesher.across(dir.unit());
        for (int side : new int[] {-1, 1}) {
            Vec3d offset = across.scale(side * TrackMesher.GAUGE);
            rails.add(new TrackMesher.RailLine(anchor.offsetXZ(dir.unit(), -half).add(offset), anchor.offsetXZ(dir.unit(), half).add(offset),
                    across.scale(-side), -1));
        }
    }

    // A curve's rail on one side, as short straight pieces, ranked against the curve being drawn (ranked 0): -1 when it
    // comes first (curveOrder) and runs through where they cross, 1 when it gives way.
    private static void curveRails(Set<TrackMesher.RailLine> rails, BezierPath path, int side, int rank) {
        double length = path.length();
        Vec3d previous = null;
        for (double s = 0; ; s = Math.min(length, s + SAMPLE_STEP)) {
            Vec3d across = TrackMesher.across(path.tangentAt(s));
            Vec3d p = path.positionAt(s).add(across.scale(side * TrackMesher.GAUGE));
            if (previous != null) {
                rails.add(new TrackMesher.RailLine(previous, p, across.scale(-side), rank));
            }
            previous = p;
            if (s >= length) {
                return;
            }
        }
    }

    private static List<Vec3d> sample(BezierPath path) {
        List<Vec3d> points = new ArrayList<>();
        double length = path.length();
        for (double s = 0; ; s = Math.min(length, s + SAMPLE_STEP)) {
            points.add(path.positionAt(s));
            if (s >= length) {
                return points;
            }
        }
    }

    // The horizontal distance from p to a polyline.
    private static double distanceTo(List<Vec3d> line, Vec3d p) {
        double best = Double.MAX_VALUE;
        for (int i = 0; i + 1 < line.size(); i++) {
            Vec3d a = line.get(i), b = line.get(i + 1);
            double dx = b.x() - a.x(), dz = b.z() - a.z();
            double l2 = dx * dx + dz * dz;
            double t = l2 < 1e-12 ? 0 : Math.clamp(((p.x() - a.x()) * dx + (p.z() - a.z()) * dz) / l2, 0, 1);
            best = Math.min(best, Math.hypot(a.x() + dx * t - p.x(), a.z() + dz * t - p.z()));
        }
        return best;
    }

    // A diagonal track block's own segment: one diagonal step through its anchor, corner to corner, with two ties.
    public static TrackMesher.Spec diagonal(BlockPos pos, TrackShape shape) {
        Vec3d dir = shape.positive().unit();
        Vec3d anchor = TrackNodes.anchor(pos);
        Vec3d from = anchor.offsetXZ(dir, -SQRT2 / 2), to = anchor.offsetXZ(dir, SQRT2 / 2);
        BezierPath path = new BezierPath(Bezier.straight(from, to));
        double length = path.length();
        return new TrackMesher.Spec(path, 0, length, new TrackMesher.Ties(2, length / 4, length * 3 / 4), from, dir, to, dir);
    }

    // A track block's own piece, as its block model (or a diagonal's segment) draws it: for the ghost of blocks not yet
    // placed.
    public static TrackMesher.Spec block(BlockPos pos, TrackShape shape) {
        if (shape.isDiagonal()) {
            return diagonal(pos, shape);
        }
        Vec3d dir = shape.positive().unit();
        Vec3d anchor = TrackNodes.anchor(pos);
        Vec3d from = anchor.offsetXZ(dir, -0.5), to = anchor.offsetXZ(dir, 0.5);
        // The slice's ties, measured along the shape's +axis from the block edge: model +Z is south (north-south) or
        // west (east-west, which runs the other way along +X).
        int[] ties = STRAIGHT_TIES[shape.phaseAt(pos)];
        double first = Double.MAX_VALUE, last = -Double.MAX_VALUE;
        for (int tie : ties) {
            double s = (shape == TrackShape.NORTH_SOUTH ? tie : 16 - tie) / 16.0;
            first = Math.min(first, s);
            last = Math.max(last, s);
        }
        return new TrackMesher.Spec(new BezierPath(Bezier.straight(from, to)), 0, 1, new TrackMesher.Ties(ties.length, first, last), from, dir, to, dir);
    }

    // The mesh origin for a block: its lower corner.
    public static Vec3d origin(BlockPos pos) {
        return new Vec3d(pos.getX(), pos.getY(), pos.getZ());
    }

    // How far a node's own block reaches along it from its anchor: to the block edge, or the corner on a diagonal.
    static double halfStep(TrackShape shape) {
        return shape.isDiagonal() ? SQRT2 / 2 : 0.5;
    }

    // The tie spacing of a node's own block: the straight models' 12 px, or half a diagonal step.
    static double pitch(TrackShape shape) {
        return shape.isDiagonal() ? SQRT2 / 2 : TrackMesher.TIE_PITCH;
    }

    // How far back from the node's block edge facing exit its nearest tie is, in blocks.
    static double tieGap(TrackShape shape, BlockPos pos, Dir8 exit) {
        if (shape.isDiagonal()) {
            return SQRT2 / 4;
        }
        // The east-west variant turns the model 90 degrees, so its +Z runs west.
        Dir8 modelPlusZ = shape == TrackShape.NORTH_SOUTH ? Dir8.SOUTH : Dir8.WEST;
        int nearest = 16;
        for (int tie : STRAIGHT_TIES[shape.phaseAt(pos)]) {
            nearest = Math.min(nearest, exit == modelPlusZ ? 16 - tie : tie);
        }
        return nearest / 16.0;
    }
}
