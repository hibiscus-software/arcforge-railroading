/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// Where the track the player is aiming would end. Aiming at a track node ends there, arriving along its shape, whichever
// way points into it from the start (at a crossing, along whichever of its lines points closer to the start). Aiming at anything else ends on a new node in the block in front of the aimed face
// (above it, for the top), arriving along the player's facing snapped to 8 directions: to aim a curve, look along where
// it should go.
public final class TrackTargeting {
    private TrackTargeting() {}

    public record Target(BlockPos pos, Dir8 dir) {}

    public static @Nullable Target target(BlockGetter level, TrackSelection selection, HitResult hit, float yaw) {
        if (!(hit instanceof BlockHitResult blockHit) || hit.getType() == HitResult.Type.MISS) {
            return null;
        }
        BlockPos pos = blockHit.getBlockPos();
        TrackShape shape = TrackNodes.shapeAt(level, pos);
        if (shape == null) {
            return new Target(pos.relative(blockHit.getDirection()), Dir8.fromYaw(yaw));
        }
        if (pos.equals(selection.pos())) {
            return null;
        }
        Vec3d toTarget = TrackNodes.anchor(pos).subtract(TrackNodes.anchor(selection.pos()));
        TrackShape cross = TrackNodes.crossAt(level, pos);
        if (cross != null && Math.abs(cross.positive().unit().dot(toTarget)) > Math.abs(shape.positive().unit().dot(toTarget))) {
            shape = cross;
        }
        Dir8 positive = shape.positive();
        return new Target(pos, positive.unit().dot(toTarget) >= 0 ? positive : positive.opposite());
    }
}
