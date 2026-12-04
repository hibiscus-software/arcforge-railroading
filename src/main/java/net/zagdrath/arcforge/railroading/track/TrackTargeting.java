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
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// Where the track the player is aiming would end. Aiming at a track node ends there, arriving along its shape, whichever
// way points into it from the start (at a crossing, along whichever of its lines points closer to the start). Aiming at anything else ends on a new node in the block in front of the aimed face
// (above it, for the top), arriving along the player's facing snapped to 8 directions: to aim a curve, look along where
// it should go.
//
// Aiming at a curve ends the track on it (onCurve), at a point taken to somewhere tidy along it, where a joint is made,
// or at the joint at its end when the aim is near one.
public final class TrackTargeting {
    private TrackTargeting() {}

    // Where the track ends: a node (there already or new) and the direction it's travelling as it arrives; or a point
    // on a curve, which says both itself (pos and dir are then the block it lies in and the nearest direction).
    public record Target(BlockPos pos, Dir8 dir, TrackJoints.@Nullable CurvePoint point) {
        public Target(BlockPos pos, Dir8 dir) {
            this(pos, dir, null);
        }

        // The target as an end to build to (TrackPlacement).
        public TrackPlacement.End end() {
            return point == null ? TrackPlacement.End.node(pos, dir) : TrackPlacement.End.on(point);
        }
    }

    // The two ways track can end where the player aims on a curve, along blocks from its first node: travelling either
    // way along it, the way the player looks first. Whichever can be built is the one that is, that one before the
    // other.
    public static List<Target> onCurve(BlockGetter level, TrackConnection curve, double along, Vec3d look) {
        TrackJoints.Aim aim = TrackJoints.aim(level, curve, along);
        Vec3d way = curve.path().tangentAt(aim.along()), at = curve.path().positionAt(aim.along());
        boolean forward = way.x() * look.x() + way.z() * look.z() >= 0;
        List<Target> targets = new ArrayList<>();
        for (boolean facing : new boolean[] {forward, !forward}) {
            if (aim.joint() != null) {
                // Travelling along the curve from its first node, track arrives at a joint that's its first node by the
                // joint's other end, and at one that's its second by the end the curve is on.
                Dir8 onto = curve.leavingDir(aim.joint());
                targets.add(new Target(aim.joint(), facing == aim.joint().equals(curve.a()) ? onto : onto.opposite()));
            } else {
                targets.add(new Target(BlockPos.containing(at.x(), at.y(), at.z()), Dir8.nearest(facing ? way : way.scale(-1)),
                        TrackJoints.CurvePoint.of(curve, aim.along(), facing)));
            }
        }
        return targets;
    }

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
