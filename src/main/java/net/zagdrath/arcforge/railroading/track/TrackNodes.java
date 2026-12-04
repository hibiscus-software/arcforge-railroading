/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// Where track nodes are and how they line up.
public final class TrackNodes {
    // The bottom of the rails, on top of the ties, above the block's floor.
    public static final double RAIL_BOTTOM = 2 / 16.0;
    // How tall the rails are: from their bottom, where the paths run, to the top of the head, where wheels stand.
    public static final double RAIL_HEIGHT = 3 / 16.0;

    private TrackNodes() {}

    // A node's anchor: the centre line at the bottom of the rails, in the middle of its block.
    public static Vec3d anchor(BlockPos pos) {
        return new Vec3d(pos.getX() + 0.5, pos.getY() + RAIL_BOTTOM, pos.getZ() + 0.5);
    }

    // Where the track of the block at pos meets its neighbour's along dir: the edge of the block, or its corner on a
    // diagonal, on the centre line at the anchor's height. Curves start and end there.
    public static Vec3d edge(BlockPos pos, Dir8 dir) {
        return anchor(pos).offsetXZ(dir.unit(), halfStep(dir));
    }

    // From a block's anchor to its edge along dir: half a block step.
    public static double halfStep(Dir8 dir) {
        return dir.stepLength() / 2;
    }

    // pos moved steps whole block steps along dir (a corner neighbour per step on a diagonal).
    public static BlockPos step(BlockPos pos, Dir8 dir, int steps) {
        return pos.offset(dir.stepX() * steps, 0, dir.stepZ() * steps);
    }

    public static Vec3 toVec3(Vec3d v) {
        return new Vec3(v.x(), v.y(), v.z());
    }

    public static Vec3d toVec3d(Vec3 v) {
        return new Vec3d(v.x, v.y, v.z);
    }

    // The shape of the track at pos, or null when there's no track there.
    public static @Nullable TrackShape shapeAt(BlockGetter level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        return state.getBlock() instanceof TrackBlock ? state.getValue(TrackBlock.SHAPE) : null;
    }

    // The line laid across the track at pos, or null when it isn't a crossing (or isn't track).
    public static @Nullable TrackShape crossAt(BlockGetter level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        return state.getBlock() instanceof TrackBlock ? state.getValue(TrackBlock.CROSS).shape() : null;
    }

    public static boolean isCrossing(BlockGetter level, BlockPos pos) {
        return crossAt(level, pos) != null;
    }

    // Whether the track at pos carries a line of this shape: its own, or the one crossing it.
    public static boolean runsAlong(BlockGetter level, BlockPos pos, TrackShape shape) {
        return shapeAt(level, pos) == shape || crossAt(level, pos) == shape;
    }

    public static @Nullable TrackBlockEntity nodeAt(BlockGetter level, BlockPos pos) {
        return level.getBlockEntity(pos) instanceof TrackBlockEntity node ? node : null;
    }

    // Whether the node at pos is a joint (TrackJointBlock): a point on a curve, not a track block.
    public static boolean isJoint(BlockGetter level, BlockPos pos) {
        return level.getBlockState(pos).getBlock() instanceof TrackJointBlock;
    }
}
