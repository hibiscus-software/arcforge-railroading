/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.geom;

// A piece of track as a line in space, measured by distance along it (in blocks): what trains will follow. Positions
// are on the centre line, at the bottom of the rails.
public interface TrackPath {
    double length();

    // The point s blocks along, s clamped to 0..length.
    Vec3d positionAt(double s);

    // The unit direction of travel s blocks along, climbing included.
    Vec3d tangentAt(double s);
}
