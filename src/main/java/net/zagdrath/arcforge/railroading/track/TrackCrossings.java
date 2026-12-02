/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import net.zagdrath.arcforge.railroading.track.geom.BezierPath;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// Curves crossing straight track: a level crossing, a diamond of the curve and the line, built as one piece the way a
// crossing is (TurnoutMesher): where they cross steeply, the rails slotted for each other's flanges with guard rails
// inside; at a shallow angle, frogs. The line's blocks in it draw nothing themselves (TrackBlock.TURNOUT, set here on
// the server like a turnout's), and the curve leaves that stretch to the piece, which it draws.
public final class TrackCrossings {
    // A rail's offset from its track's centre line, blocks.
    private static final double GAUGE = 17 / 16.0;
    // How close a curve's centre line comes to a line's for the two to be in one piece: their rails and guard rails
    // within reach of each other.
    private static final double REACH = 2 * GAUGE + 10 / 16.0;
    // How finely a curve is sampled, blocks.
    private static final double STEP = 1 / 8.0;
    // A curve crossing a line nearer its own ends than this isn't a crossing: it's joining or leaving the line there.
    private static final double END_MARGIN = 1.0;
    // Crossings whose stretches of the curve come closer than this (blocks) are built as one piece.
    private static final double MERGE = 0.5;

    private TrackCrossings() {}

    // A line a curve crosses, and that line's blocks in the piece (in order along its positive direction).
    public record Stretch(TrackShape line, List<BlockPos> blocks) {}

    // A crossing: the curve, the lines it crosses there (more than one where it crosses lines close together, which are
    // built as one piece), and the stretch of the curve in it.
    public record Crossing(TrackConnection curve, List<Stretch> lines, double from, double to) {}

    private record LineKey(TrackShape shape, int across, int y) {}

    private record Hit(BlockPos pos, double s, double across) {}

    // Where a curve crosses straight track, on lines it can be built into: not at a node with curves (a junction), a
    // crossing of two lines, or a turnout's blocks, and clear of the turnouts at the curve's own ends.
    public static List<Crossing> of(BlockGetter level, TrackConnection curve) {
        BezierPath path = curve.path();
        double length = path.length();
        Map<LineKey, List<Hit>> lines = new LinkedHashMap<>();
        Map<BlockPos, TrackShape[]> shapes = new HashMap<>();
        for (double s = 0; s <= length; s += STEP) {
            Vec3d p = path.positionAt(s);
            BlockPos under = BlockPos.containing(p.x(), p.y(), p.z());
            for (int dx = -3; dx <= 3; dx++) {
                for (int dz = -3; dz <= 3; dz++) {
                    BlockPos pos = under.offset(dx, 0, dz);
                    if (pos.equals(curve.a()) || pos.equals(curve.b())) {
                        continue;
                    }
                    TrackShape[] here = shapes.computeIfAbsent(pos.immutable(), at -> new TrackShape[] {TrackNodes.shapeAt(level, at), TrackNodes.crossAt(level, at)});
                    for (TrackShape shape : here) {
                        if (shape == null) {
                            continue;
                        }
                        Dir8 dir = shape.positive();
                        Vec3d u = dir.unit(), rel = p.subtract(TrackNodes.anchor(pos));
                        double along = rel.x() * u.x() + rel.z() * u.z(), across = rel.x() * u.z() - rel.z() * u.x();
                        if (Math.abs(along) > TrackNodes.halfStep(dir) + 1e-9 || Math.abs(across) >= REACH || Math.abs(rel.y()) > 0.5) {
                            continue;
                        }
                        LineKey key = new LineKey(shape, pos.getX() * dir.stepZ() - pos.getZ() * dir.stepX(), pos.getY());
                        lines.computeIfAbsent(key, k -> new ArrayList<>()).add(new Hit(pos.immutable(), s, across));
                    }
                }
            }
        }
        double fromA = TrackTurnouts.trim(level, curve, curve.a()), fromB = TrackTurnouts.trim(level, curve, curve.b());
        List<Crossing> crossings = new ArrayList<>();
        for (Map.Entry<LineKey, List<Hit>> line : lines.entrySet()) {
            List<Hit> hits = line.getValue();
            hits.sort(Comparator.comparingDouble(Hit::s));
            // Each run of the curve near the line (an S-curve may cross it twice).
            int start = 0;
            for (int i = 1; i <= hits.size(); i++) {
                if (i == hits.size() || hits.get(i).s() - hits.get(i - 1).s() > 0.5) {
                    Crossing crossing = crossing(level, curve, line.getKey().shape(), hits.subList(start, i), length, fromA, fromB);
                    if (crossing != null) {
                        crossings.add(crossing);
                    }
                    start = i;
                }
            }
        }
        // Crossings whose stretches of the curve meet are one piece.
        crossings.sort(Comparator.comparingDouble(Crossing::from));
        List<Crossing> merged = new ArrayList<>();
        for (Crossing crossing : crossings) {
            Crossing last = merged.isEmpty() ? null : merged.getLast();
            if (last != null && crossing.from() <= last.to() + MERGE) {
                List<Stretch> joined = new ArrayList<>(last.lines());
                joined.addAll(crossing.lines());
                merged.set(merged.size() - 1, new Crossing(curve, List.copyOf(joined), last.from(), Math.max(last.to(), crossing.to())));
            } else {
                merged.add(crossing);
            }
        }
        return merged;
    }

    private static Crossing crossing(BlockGetter level, TrackConnection curve, TrackShape line, List<Hit> hits, double length, double fromA,
            double fromB) {
        double low = Double.MAX_VALUE, high = -Double.MAX_VALUE;
        Hit nearest = hits.getFirst();
        for (Hit hit : hits) {
            low = Math.min(low, hit.across());
            high = Math.max(high, hit.across());
            if (Math.abs(hit.across()) < Math.abs(nearest.across())) {
                nearest = hit;
            }
        }
        // It has to cross the line, not just run beside it; and where it crosses has to be clear of its own ends and the
        // turnouts there. The piece takes as much either side of that as it may: up to its ends' margins along the curve,
        // and along the line as far as its blocks are free (not a junction's node, a crossing's or a turnout's).
        double min = Math.max(END_MARGIN, fromA), max = length - Math.max(END_MARGIN, fromB);
        if (low >= 0 || high <= 0 || nearest.s() < min || nearest.s() > max) {
            return null;
        }
        double from = Math.max(hits.getFirst().s(), min), to = Math.min(hits.getLast().s(), max);
        Dir8 dir = line.positive();
        Vec3d u = dir.unit();
        double firstAlong = Double.MAX_VALUE, lastAlong = -Double.MAX_VALUE;
        for (Hit hit : hits) {
            if (hit.s() < from || hit.s() > to) {
                continue;
            }
            double along = hit.pos().getX() * u.x() + hit.pos().getZ() * u.z();
            firstAlong = Math.min(firstAlong, along);
            lastAlong = Math.max(lastAlong, along);
        }
        if (!free(level, nearest.pos(), line)) {
            return null;
        }
        List<BlockPos> blocks = new ArrayList<>(List.of(nearest.pos()));
        for (int sign : new int[] {-1, 1}) {
            BlockPos pos = nearest.pos();
            for (int k = 0; k < 16; k++) {
                pos = TrackNodes.step(pos, dir, sign);
                double along = pos.getX() * u.x() + pos.getZ() * u.z();
                if (along < firstAlong - 1e-6 || along > lastAlong + 1e-6 || !free(level, pos, line)) {
                    break;
                }
                if (sign < 0) {
                    blocks.addFirst(pos);
                } else {
                    blocks.add(pos);
                }
            }
        }
        return new Crossing(curve, List.of(new Stretch(line, List.copyOf(blocks))), from, to);
    }

    // Whether a line's block can be built into a crossing piece.
    private static boolean free(BlockGetter level, BlockPos pos, TrackShape line) {
        return TrackNodes.runsAlong(level, pos, line) && !TrackNodes.isCrossing(level, pos) && !TrackTurnouts.besideCrossing(level, pos, line)
                && !(TrackNodes.nodeAt(level, pos) instanceof TrackBlockEntity node && node.hasConnections()) && !TrackTurnouts.covers(level, pos, line);
    }

    // The blocks of a line (given in order) that curves crossing it take into their pieces: from the curves held by nodes
    // in loaded chunks around it (on a level, which can be asked which chunks it has loaded; none otherwise).
    public static Set<BlockPos> covered(BlockGetter level, List<BlockPos> blocks, TrackShape line) {
        Set<BlockPos> covered = new HashSet<>();
        if (blocks.isEmpty()) {
            return covered;
        }
        AABB box = new AABB(blocks.getFirst()).minmax(new AABB(blocks.getLast())).inflate(REACH + 1);
        Set<BlockPos> onLine = new HashSet<>(blocks);
        for (TrackConnection curve : curvesNear(level, box)) {
            for (Crossing crossing : of(level, curve)) {
                for (Stretch stretch : crossing.lines()) {
                    if (stretch.line() == line) {
                        for (BlockPos pos : stretch.blocks()) {
                            if (onLine.contains(pos)) {
                                covered.add(pos);
                            }
                        }
                    }
                }
            }
        }
        return covered;
    }

    // Re-marks the blocks of the lines a curve crosses, after it's built or broken.
    public static void refresh(Level level, TrackConnection curve) {
        if (level.isClientSide()) {
            return;
        }
        Set<BlockPos> done = new HashSet<>();
        for (BlockPos pos : nearbyLineBlocks(level, curve)) {
            TrackShape shape = TrackNodes.shapeAt(level, pos);
            if (shape != null && done.add(pos)) {
                TrackTurnouts.refresh(level, pos, shape);
            }
            TrackShape cross = TrackNodes.crossAt(level, pos);
            if (cross != null && done.add(pos)) {
                TrackTurnouts.refresh(level, pos, cross);
            }
        }
    }

    // A block of each straight track the curve passes close over (other than its own nodes'), one per line.
    private static List<BlockPos> nearbyLineBlocks(BlockGetter level, TrackConnection curve) {
        List<BlockPos> found = new ArrayList<>();
        Set<LineKey> lines = new HashSet<>();
        BezierPath path = curve.path();
        for (double s = 0; s <= path.length(); s += 0.25) {
            Vec3d p = path.positionAt(s);
            BlockPos under = BlockPos.containing(p.x(), p.y(), p.z());
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    BlockPos pos = under.offset(dx, 0, dz);
                    TrackShape shape = TrackNodes.shapeAt(level, pos);
                    if (shape == null || pos.equals(curve.a()) || pos.equals(curve.b())) {
                        continue;
                    }
                    Dir8 dir = shape.positive();
                    if (lines.add(new LineKey(shape, pos.getX() * dir.stepZ() - pos.getZ() * dir.stepX(), pos.getY()))) {
                        found.add(pos.immutable());
                    }
                }
            }
        }
        return found;
    }

    // The curves whose bounds meet box, held by nodes in loaded chunks around it.
    public static List<TrackConnection> curvesNear(BlockGetter level, AABB box) {
        List<TrackConnection> found = new ArrayList<>();
        if (!(level instanceof Level world)) {
            return found;
        }
        // Nodes holding a curve that reaches the box lie within the longest curve's length of it.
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
                        for (TrackConnection curve : node.connections()) {
                            if (curve.bounds().intersects(box) && !found.contains(curve)) {
                                found.add(curve);
                            }
                        }
                    }
                }
            }
        }
        return found;
    }
}
