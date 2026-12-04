/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.geom;

// The 8 horizontal directions track can run in: the 4 block axes and the 4 diagonals. Ordered by yaw in 45 degree
// steps, as Minecraft measures it (0 faces south, +Z; 90 faces west, -X).
public enum Dir8 {
    SOUTH(0, 1),
    SOUTH_WEST(-1, 1),
    WEST(-1, 0),
    NORTH_WEST(-1, -1),
    NORTH(0, -1),
    NORTH_EAST(1, -1),
    EAST(1, 0),
    SOUTH_EAST(1, 1);

    private static final Dir8[] VALUES = values();

    // One block step this way: a neighbour on an axis, or the corner neighbour on a diagonal.
    private final int stepX, stepZ;
    private final Vec3d unit;

    Dir8(int stepX, int stepZ) {
        this.stepX = stepX;
        this.stepZ = stepZ;
        double l = Math.sqrt(stepX * stepX + stepZ * stepZ);
        this.unit = new Vec3d(stepX / l, 0, stepZ / l);
    }

    public int stepX() {
        return stepX;
    }

    public int stepZ() {
        return stepZ;
    }

    // The unit vector this way, in XZ.
    public Vec3d unit() {
        return unit;
    }

    // How far one block step this way goes: 1 on an axis, the square root of 2 on a diagonal.
    public double stepLength() {
        return isDiagonal() ? Math.sqrt(2) : 1;
    }

    public boolean isDiagonal() {
        return stepX != 0 && stepZ != 0;
    }

    public Dir8 opposite() {
        return VALUES[(ordinal() + 4) % 8];
    }

    // A yaw snapped to the nearest of the 8 directions, so within 22.5 degrees of each.
    public static Dir8 fromYaw(double yaw) {
        return VALUES[Math.floorMod((int) Math.round(yaw / 45.0), 8)];
    }

    // The nearest of the 8 directions to a way in XZ.
    public static Dir8 nearest(Vec3d way) {
        return fromYaw(Math.toDegrees(Math.atan2(-way.x(), way.z())));
    }
}
