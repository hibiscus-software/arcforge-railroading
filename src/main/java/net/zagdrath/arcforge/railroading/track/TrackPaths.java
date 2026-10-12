/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.ReversedPath;
import net.zagdrath.arcforge.railroading.track.geom.StraightPath;
import net.zagdrath.arcforge.railroading.track.geom.TrackPath;

// Finding the track that leaves a node end, for trains to follow. There's no track graph yet: each call looks at one
// node end.
public final class TrackPaths {
    // The longest straight run looked along.
    private static final int MAX_RUN = 256;

    private TrackPaths() {}

    // The path leaving the node at pos along dir, from its anchor: the curve on that end if it has one (followed
    // from this node), otherwise the straight run of track blocks of the same shape in that direction, to the anchor
    // of the last one (empty when the next block isn't track). Null when pos isn't track running along dir.
    public static @Nullable TrackPath at(BlockGetter level, BlockPos pos, Dir8 dir) {
        TrackShape shape = TrackNodes.shapeAt(level, pos);
        NodeEnd end = shape == null ? null : NodeEnd.facing(shape, dir);
        if (end == null) {
            return null;
        }
        TrackBlockEntity node = TrackNodes.nodeAt(level, pos);
        TrackConnection connection = node == null ? null : node.connection(end);
        if (connection != null) {
            return connection.a().equals(pos) ? connection : new ReversedPath(connection);
        }
        int steps = 0;
        while (steps < MAX_RUN && TrackNodes.shapeAt(level, TrackNodes.step(pos, dir, steps + 1)) == shape) {
            steps++;
        }
        return new StraightPath(TrackNodes.anchor(pos), dir.unit(), steps * dir.stepLength());
    }
}
