/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.geom;

// A level straight run of track blocks: from start, length blocks along the unit direction dir.
public record StraightPath(Vec3d start, Vec3d dir, double length) implements TrackPath {
    @Override
    public Vec3d positionAt(double s) {
        return start.add(dir.scale(Math.clamp(s, 0, length)));
    }

    @Override
    public Vec3d tangentAt(double s) {
        return dir;
    }
}
