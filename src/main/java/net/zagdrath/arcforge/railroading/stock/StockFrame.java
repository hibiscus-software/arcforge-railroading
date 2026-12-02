/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock;

import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// Which way a model stands in the world: the directions its +x (right), +y (up) and -z (forward, its front) point.
// Worked out from forward alone, as stock doesn't lean: right is level, and up tips only with the climb.
public record StockFrame(Vec3d right, Vec3d up, Vec3d forward) {
    private static final Vec3d UP = new Vec3d(0, 1, 0);

    public static StockFrame of(Vec3d forward) {
        Vec3d f = forward.normalize();
        // Straight up or down has no level right; nothing on rails gets near it.
        Vec3d right = cross(f, UP).normalize();
        if (right.length() < 0.5) {
            right = new Vec3d(1, 0, 0);
        }
        return new StockFrame(right, cross(right, f), f);
    }

    // Where the model's point (x, y, z), in blocks, is from the model's origin in the world.
    public Vec3d point(double x, double y, double z) {
        return right.scale(x).add(up.scale(y)).add(forward.scale(-z));
    }

    private static Vec3d cross(Vec3d a, Vec3d b) {
        return new Vec3d(a.y() * b.z() - a.z() * b.y(), a.z() * b.x() - a.x() * b.z(), a.x() * b.y() - a.y() * b.x());
    }
}
