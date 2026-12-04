/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.geom;

import org.jspecify.annotations.Nullable;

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

    // The two halves of the curve cut at u (de Casteljau): in plan they follow it exactly, the first from p0 to the cut
    // and the second on to p3. Each climbs by its own smoothstep, so only a level curve's halves keep its heights.
    public Bezier[] split(double u) {
        Vec3d at = point(u);
        Vec3d p01 = flat(p0.lerp(p1, u), p0.y()), p12 = p1.lerp(p2, u), p23 = flat(p2.lerp(p3, u), p3.y());
        Vec3d left = flat(p01.lerp(p12, u), at.y()), right = flat(p12.lerp(p23, u), at.y());
        return new Bezier[] {new Bezier(p0, p01, left, at), new Bezier(at, right, p23, p3)};
    }

    // The same curve followed from p3 back to p0.
    public Bezier reversed() {
        return new Bezier(p3, p2, p1, p0);
    }

    // The one curve that first and second are the two halves of (see split), second starting where first ends, or null
    // when they aren't: its control points come back from theirs, and are checked by cutting it again.
    public static @Nullable Bezier joined(Bezier first, Bezier second, double tolerance) {
        Vec3d before = first.p3.subtract(first.p2), after = second.p1.subtract(first.p2);
        double whole = after.horizontalLength();
        if (first.p3.distanceTo(second.p0) > tolerance || whole < 1e-9) {
            return null;
        }
        double u = before.horizontalLength() / whole;
        if (u < 1e-6 || u > 1 - 1e-6) {
            return null;
        }
        Vec3d p1 = flat(first.p0.add(first.p1.subtract(first.p0).scale(1 / u)), first.p0.y());
        Vec3d p2 = flat(second.p3.add(second.p2.subtract(second.p3).scale(1 / (1 - u))), second.p3.y());
        Bezier joined = new Bezier(first.p0, p1, p2, second.p3);
        Bezier[] halves = joined.split(u);
        return near(halves[0], first, tolerance) && near(halves[1], second, tolerance) ? joined : null;
    }

    // Whether two curves' control points are the same in plan, and their ends' heights.
    private static boolean near(Bezier a, Bezier b, double tolerance) {
        return a.p0.distanceTo(b.p0) <= tolerance && a.p3.distanceTo(b.p3) <= tolerance
                && a.p1.subtract(b.p1).horizontalLength() <= tolerance && a.p2.subtract(b.p2).horizontalLength() <= tolerance;
    }

    private static Vec3d flat(Vec3d p, double y) {
        return new Vec3d(p.x(), y, p.z());
    }
}
