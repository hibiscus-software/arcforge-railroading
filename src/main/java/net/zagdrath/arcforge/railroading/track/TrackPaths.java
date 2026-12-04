/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.ReversedPath;
import net.zagdrath.arcforge.railroading.track.geom.StraightPath;
import net.zagdrath.arcforge.railroading.track.geom.TrackPath;

// Finding the track that leaves a node end, for trains to follow. There's no track graph yet: each call looks at one
// node end. A joint (TrackJointBlock) is a node with curves at its ends and no straight run.
public final class TrackPaths {
    // The longest straight run looked along.
    private static final int MAX_RUN = 256;

    private TrackPaths() {}

    // The path leaving the node at pos along dir, from its anchor: the first curve built on that end if it has one,
    // otherwise the straight run (see straight). Null when pos isn't track running along dir. At a junction, routes
    // gives every way on.
    public static @Nullable TrackPath at(BlockGetter level, BlockPos pos, Dir8 dir) {
        List<TrackPath> curves = curves(level, pos, dir);
        if (curves == null) {
            return null;
        }
        return !curves.isEmpty() ? curves.getFirst() : TrackNodes.isJoint(level, pos) ? null : straight(level, pos, dir);
    }

    // Every way on from the node end at pos facing dir: its curves in the order they were built, then the straight
    // run when the next block along is track of the same shape. Empty at a dead end; null when pos isn't track running
    // along dir.
    public static @Nullable List<TrackPath> routes(BlockGetter level, BlockPos pos, Dir8 dir) {
        List<TrackPath> curves = curves(level, pos, dir);
        if (curves == null) {
            return null;
        }
        List<TrackPath> routes = new ArrayList<>(curves);
        StraightPath straight = straight(level, pos, dir);
        if (straight.length() > 0 && !TrackNodes.isJoint(level, pos)) {
            routes.add(straight);
        }
        return routes;
    }

    // The curves on the node end at pos facing dir, each followed from that node.
    private static @Nullable List<TrackPath> curves(BlockGetter level, BlockPos pos, Dir8 dir) {
        TrackShape shape = TrackNodes.isJoint(level, pos) && TrackNodes.nodeAt(level, pos) instanceof TrackBlockEntity joint ? joint.shape()
                : TrackNodes.shapeAt(level, pos);
        NodeEnd end = shape == null ? null : NodeEnd.facing(shape, dir);
        if (end == null) {
            // Along a crossing's second line there are no curves, only straight track.
            return TrackNodes.crossAt(level, pos) == TrackShape.of(dir) ? List.of() : null;
        }
        TrackBlockEntity node = TrackNodes.nodeAt(level, pos);
        if (node == null) {
            return List.of();
        }
        return node.connections(end).stream()
                .map(connection -> connection.a().equals(pos) ? (TrackPath) connection : new ReversedPath(connection))
                .toList();
    }

    // The straight run of track blocks carrying dir's line from pos along dir, through crossings, to the anchor of the
    // last one (empty when the next block isn't track along it).
    public static StraightPath straight(BlockGetter level, BlockPos pos, Dir8 dir) {
        TrackShape shape = TrackShape.of(dir);
        int steps = 0;
        while (steps < MAX_RUN && TrackNodes.runsAlong(level, TrackNodes.step(pos, dir, steps + 1), shape)) {
            steps++;
        }
        return new StraightPath(TrackNodes.anchor(pos), dir.unit(), steps * dir.stepLength());
    }
}
