/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// A structure's mirror then rotation about the vertical axis, as StructureTemplate applies them to block positions,
// for track data: offsets between blocks, vectors from a block's centre, and directions. Only the linear part is kept,
// so it maps differences, not world positions: x' = xx*x + xz*z, z' = zx*x + zz*z.
public record TrackTransform(int xx, int xz, int zx, int zz) {
    public static final TrackTransform IDENTITY = new TrackTransform(1, 0, 0, 1);

    public static TrackTransform of(Mirror mirror, Rotation rotation) {
        TrackTransform mirrored = switch (mirror) {
            case LEFT_RIGHT -> new TrackTransform(1, 0, 0, -1);
            case FRONT_BACK -> new TrackTransform(-1, 0, 0, 1);
            case NONE -> IDENTITY;
        };
        TrackTransform rotated = switch (rotation) {
            case CLOCKWISE_90 -> new TrackTransform(0, -1, 1, 0);
            case COUNTERCLOCKWISE_90 -> new TrackTransform(0, 1, -1, 0);
            case CLOCKWISE_180 -> new TrackTransform(-1, 0, 0, -1);
            case NONE -> IDENTITY;
        };
        return rotated.after(mirrored);
    }

    // This transform applied after first.
    public TrackTransform after(TrackTransform first) {
        return new TrackTransform(xx * first.xx + xz * first.zx, xx * first.xz + xz * first.zz,
                zx * first.xx + zz * first.zx, zx * first.xz + zz * first.zz);
    }

    public boolean isIdentity() {
        return equals(IDENTITY);
    }

    public BlockPos apply(BlockPos offset) {
        return new BlockPos(xx * offset.getX() + xz * offset.getZ(), offset.getY(), zx * offset.getX() + zz * offset.getZ());
    }

    public Vec3d apply(Vec3d v) {
        return new Vec3d(xx * v.x() + xz * v.z(), v.y(), zx * v.x() + zz * v.z());
    }

    public Dir8 apply(Dir8 dir) {
        int x = xx * dir.stepX() + xz * dir.stepZ(), z = zx * dir.stepX() + zz * dir.stepZ();
        for (Dir8 d : Dir8.values()) {
            if (d.stepX() == x && d.stepZ() == z) {
                return d;
            }
        }
        throw new IllegalStateException("No direction (" + x + ", " + z + ")");
    }

    public TrackShape apply(TrackShape shape) {
        return TrackShape.of(apply(shape.positive()));
    }
}
