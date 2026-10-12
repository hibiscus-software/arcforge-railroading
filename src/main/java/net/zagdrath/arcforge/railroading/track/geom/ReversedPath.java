/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.geom;

// A path followed from its far end back to its start.
public record ReversedPath(TrackPath path) implements TrackPath {
    @Override
    public double length() {
        return path.length();
    }

    @Override
    public Vec3d positionAt(double s) {
        return path.positionAt(path.length() - s);
    }

    @Override
    public Vec3d tangentAt(double s) {
        return path.tangentAt(path.length() - s).scale(-1);
    }
}
