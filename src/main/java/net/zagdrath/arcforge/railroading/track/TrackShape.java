/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import net.minecraft.core.BlockPos;
import net.minecraft.util.StringRepresentable;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;

// The axis a track block runs along: the two block axes and the two diagonals. Each is one line through the block, so
// it covers both directions along it.
public enum TrackShape implements StringRepresentable {
    NORTH_SOUTH("north_south"),
    EAST_WEST("east_west"),
    DIAG_NE_SW("diag_ne_sw"),
    DIAG_NW_SE("diag_nw_se");

    private final String name;

    TrackShape(String name) {
        this.name = name;
    }

    @Override
    public String getSerializedName() {
        return name;
    }

    public boolean isDiagonal() {
        return this == DIAG_NE_SW || this == DIAG_NW_SE;
    }

    // The shape a player facing this way lays: their yaw snapped to the nearest of the 8 directions, so a diagonal when
    // they face within 22.5 degrees of one. Yaw 0 faces south (+Z) and 90 faces west (-X), as in Entity.getYRot.
    public static TrackShape fromYaw(float yaw) {
        return of(Dir8.fromYaw(yaw));
    }

    // The shape that runs along dir (either way).
    public static TrackShape of(Dir8 dir) {
        return switch (dir) {
            case NORTH, SOUTH -> NORTH_SOUTH;
            case EAST, WEST -> EAST_WEST;
            case NORTH_EAST, SOUTH_WEST -> DIAG_NE_SW;
            case NORTH_WEST, SOUTH_EAST -> DIAG_NW_SE;
        };
    }

    // The direction of the shape's +axis, which a node's FRONT end faces: +Z, +X, and on the diagonals the way with +X.
    public Dir8 positive() {
        return switch (this) {
            case NORTH_SOUTH -> Dir8.SOUTH;
            case EAST_WEST -> Dir8.EAST;
            case DIAG_NE_SW -> Dir8.NORTH_EAST;
            case DIAG_NW_SE -> Dir8.SOUTH_EAST;
        };
    }

    // Which of the three straight slices a block at pos shows, so a line's tie pattern repeats seamlessly every 3
    // blocks. The models are cut along +Z; the east_west variant turns them 90 degrees, which runs the slices along -X,
    // so that axis counts down x. Diagonals have no block model (the curve renderer draws them) and always use 0.
    public int phaseAt(BlockPos pos) {
        return switch (this) {
            case NORTH_SOUTH -> Math.floorMod(pos.getZ(), 3);
            case EAST_WEST -> Math.floorMod(-pos.getX(), 3);
            case DIAG_NE_SW, DIAG_NW_SE -> 0;
        };
    }
}
