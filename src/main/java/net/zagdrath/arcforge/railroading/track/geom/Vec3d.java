/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.geom;

// A point or vector in blocks, y up. The track geometry uses it instead of Minecraft's Vec3 so it stays free of game
// classes: the client, the server and the tests share it.
public record Vec3d(double x, double y, double z) {
    public static final Vec3d ZERO = new Vec3d(0, 0, 0);

    public Vec3d add(Vec3d o) {
        return new Vec3d(x + o.x, y + o.y, z + o.z);
    }

    public Vec3d subtract(Vec3d o) {
        return new Vec3d(x - o.x, y - o.y, z - o.z);
    }

    public Vec3d scale(double f) {
        return new Vec3d(x * f, y * f, z * f);
    }

    // This point moved by dir (in XZ) times distance, keeping its height.
    public Vec3d offsetXZ(Vec3d dir, double distance) {
        return new Vec3d(x + dir.x * distance, y, z + dir.z * distance);
    }

    public Vec3d lerp(Vec3d o, double f) {
        return new Vec3d(x + (o.x - x) * f, y + (o.y - y) * f, z + (o.z - z) * f);
    }

    public double dot(Vec3d o) {
        return x * o.x + y * o.y + z * o.z;
    }

    public double length() {
        return Math.sqrt(x * x + y * y + z * z);
    }

    public double horizontalLength() {
        return Math.sqrt(x * x + z * z);
    }

    public double distanceTo(Vec3d o) {
        return subtract(o).length();
    }

    public Vec3d normalize() {
        double l = length();
        return l < 1e-12 ? ZERO : scale(1 / l);
    }
}
