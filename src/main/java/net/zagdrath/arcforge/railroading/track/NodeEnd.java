/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import org.jspecify.annotations.Nullable;

import net.zagdrath.arcforge.railroading.track.geom.Dir8;

// The two ends of a track node: FRONT faces the shape's +axis (TrackShape.positive), BACK the other way. Each can take
// one connection.
public enum NodeEnd {
    FRONT("front"),
    BACK("back");

    private final String name;

    NodeEnd(String name) {
        this.name = name;
    }

    public String getSerializedName() {
        return name;
    }

    // The direction this end of a node of the given shape faces, out of the node.
    public Dir8 facing(TrackShape shape) {
        return this == FRONT ? shape.positive() : shape.positive().opposite();
    }

    // The end of a node of this shape that faces out along dir, or null when dir isn't along the shape.
    public static @Nullable NodeEnd facing(TrackShape shape, Dir8 dir) {
        if (dir == shape.positive()) {
            return FRONT;
        }
        return dir == shape.positive().opposite() ? BACK : null;
    }
}
