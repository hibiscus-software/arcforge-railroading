/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.geom;

// A track curve: a cubic Bezier in XZ, with a height that climbs from p0's y to p3's by smoothstep, so it is level at
// both ends and joins flat track. Only p0 and p3 carry a height; p1's and p2's y are ignored.
public record Bezier(Vec3d p0, Vec3d p1, Vec3d p2, Vec3d p3) {
    // The point at parameter u (0..1).
    public Vec3d point(double u) {
        double m = 1 - u;
        double b0 = m * m * m, b1 = 3 * m * m * u, b2 = 3 * m * u * u, b3 = u * u * u;
        double x = b0 * p0.x() + b1 * p1.x() + b2 * p2.x() + b3 * p3.x();
        double z = b0 * p0.z() + b1 * p1.z() + b2 * p2.z() + b3 * p3.z();
        double y = p0.y() + (p3.y() - p0.y()) * u * u * (3 - 2 * u);
        return new Vec3d(x, y, z);
    }

    // The derivative at u, including the climb.
    public Vec3d derivative(double u) {
        double m = 1 - u;
        double d0 = 3 * m * m, d1 = 6 * m * u, d2 = 3 * u * u;
        double x = d0 * (p1.x() - p0.x()) + d1 * (p2.x() - p1.x()) + d2 * (p3.x() - p2.x());
        double z = d0 * (p1.z() - p0.z()) + d1 * (p2.z() - p1.z()) + d2 * (p3.z() - p2.z());
        double y = (p3.y() - p0.y()) * 6 * u * m;
        return new Vec3d(x, y, z);
    }

    // The radius the curve turns at in plan at u: infinite where it runs straight, 0 at a kink (where it stops and turns
    // on the spot).
    public double radiusAt(double u) {
        double m = 1 - u;
        double dx = 3 * m * m * (p1.x() - p0.x()) + 6 * m * u * (p2.x() - p1.x()) + 3 * u * u * (p3.x() - p2.x());
        double dz = 3 * m * m * (p1.z() - p0.z()) + 6 * m * u * (p2.z() - p1.z()) + 3 * u * u * (p3.z() - p2.z());
        double ax = 6 * m * (p2.x() - 2 * p1.x() + p0.x()) + 6 * u * (p3.x() - 2 * p2.x() + p1.x());
        double az = 6 * m * (p2.z() - 2 * p1.z() + p0.z()) + 6 * u * (p3.z() - 2 * p2.z() + p1.z());
        double speed = Math.hypot(dx, dz), turn = Math.abs(dx * az - dz * ax);
        if (speed < 1e-9) {
            return 0;
        }
        return turn < 1e-12 ? Double.POSITIVE_INFINITY : speed * speed * speed / turn;
    }

    // A straight piece from p0 to p3 with handles a third of the way along, so the parameter moves at an even speed.
    public static Bezier straight(Vec3d p0, Vec3d p3) {
        return new Bezier(p0, p0.lerp(p3, 1 / 3.0), p0.lerp(p3, 2 / 3.0), p3);
    }
}
