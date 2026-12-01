/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import org.jspecify.annotations.Nullable;

import net.minecraft.util.StringRepresentable;

// The second line through a crossing: a track block's shape is the line it was laid as, and this is the one laid across
// it later, or NONE. A crossing carries straight track both ways, but no curve can start or end on one.
public enum TrackCross implements StringRepresentable {
    NONE("none", null),
    NORTH_SOUTH("north_south", TrackShape.NORTH_SOUTH),
    EAST_WEST("east_west", TrackShape.EAST_WEST),
    DIAG_NE_SW("diag_ne_sw", TrackShape.DIAG_NE_SW),
    DIAG_NW_SE("diag_nw_se", TrackShape.DIAG_NW_SE);

    private final String name;
    private final @Nullable TrackShape shape;

    TrackCross(String name, @Nullable TrackShape shape) {
        this.name = name;
        this.shape = shape;
    }

    @Override
    public String getSerializedName() {
        return name;
    }

    // The crossing line's shape, or null for NONE.
    public @Nullable TrackShape shape() {
        return shape;
    }

    public static TrackCross of(@Nullable TrackShape shape) {
        if (shape == null) {
            return NONE;
        }
        return switch (shape) {
            case NORTH_SOUTH -> NORTH_SOUTH;
            case EAST_WEST -> EAST_WEST;
            case DIAG_NE_SW -> DIAG_NE_SW;
            case DIAG_NW_SE -> DIAG_NW_SE;
        };
    }
}
