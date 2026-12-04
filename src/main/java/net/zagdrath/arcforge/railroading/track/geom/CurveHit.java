/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.geom;

// Aiming at a curve itself: a ray against capsules around its centre line, cut into pieces about a block long. The
// client finds what the player aims at with it, and the server checks a break request again with it.
public final class CurveHit {
    // Wide enough to take in the ties and rails from above or the side.
    public static final double RADIUS = 0.6;

    private CurveHit() {}

    // How far along the ray (from origin, along the unit vector dir, up to maxDistance) it first comes within radius of
    // the path's centre line, or NaN when it doesn't.
    public static double raycast(TrackPath path, Vec3d origin, Vec3d dir, double maxDistance, double radius) {
        double length = path.length();
        int pieces = Math.max(1, (int) Math.ceil(length));
        double best = Double.NaN;
        Vec3d a = path.positionAt(0);
        for (int i = 1; i <= pieces; i++) {
            Vec3d b = path.positionAt(length * i / pieces);
            double t = capsule(origin, dir, maxDistance, a, b, radius);
            if (!Double.isNaN(t) && (Double.isNaN(best) || t < best)) {
                best = t;
            }
            a = b;
        }
        return best;
    }

    // How far along a path (blocks from its start) the point of it nearest to point is: looked for every quarter block,
    // then between the two either side of the nearest.
    public static double nearest(TrackPath path, Vec3d point) {
        double length = path.length(), best = 0, distance = Double.MAX_VALUE;
        int steps = Math.max(1, (int) Math.ceil(length * 4));
        for (int i = 0; i <= steps; i++) {
            double d = path.positionAt(length * i / steps).distanceTo(point);
            if (d < distance) {
                distance = d;
                best = length * i / steps;
            }
        }
        double low = Math.max(0, best - length / steps), high = Math.min(length, best + length / steps);
        for (int i = 0; i < 24; i++) {
            double a = low + (high - low) / 3, b = high - (high - low) / 3;
            if (path.positionAt(a).distanceTo(point) < path.positionAt(b).distanceTo(point)) {
                high = b;
            } else {
                low = a;
            }
        }
        return (low + high) / 2;
    }

    // The ray against one capsule: the closest points of the ray (as a segment) and the capsule's axis; a hit when
    // they're within radius, entering about where the ray gets that close.
    static double capsule(Vec3d origin, Vec3d dir, double maxDistance, Vec3d a, Vec3d b, double radius) {
        Vec3d end = origin.add(dir.scale(maxDistance));
        double[] st = closestParameters(origin, end, a, b);
        Vec3d onRay = origin.lerp(end, st[0]), onAxis = a.lerp(b, st[1]);
        double distance = onRay.distanceTo(onAxis);
        if (distance > radius) {
            return Double.NaN;
        }
        return Math.max(0, st[0] * maxDistance - Math.sqrt(radius * radius - distance * distance));
    }

    // How close the segments p1-q1 and p2-q2 come to each other.
    public static double segmentDistance(Vec3d p1, Vec3d q1, Vec3d p2, Vec3d q2) {
        double[] st = closestParameters(p1, q1, p2, q2);
        return p1.lerp(q1, st[0]).distanceTo(p2.lerp(q2, st[1]));
    }

    // The parameters (0..1) of the closest points of segments p1-q1 and p2-q2 (Ericson, Real-Time Collision Detection).
    private static double[] closestParameters(Vec3d p1, Vec3d q1, Vec3d p2, Vec3d q2) {
        Vec3d d1 = q1.subtract(p1), d2 = q2.subtract(p2), r = p1.subtract(p2);
        double a = d1.dot(d1), e = d2.dot(d2), f = d2.dot(r);
        double s, t;
        if (a < 1e-12 && e < 1e-12) {
            return new double[] {0, 0};
        }
        if (a < 1e-12) {
            s = 0;
            t = Math.clamp(f / e, 0, 1);
        } else {
            double c = d1.dot(r);
            if (e < 1e-12) {
                t = 0;
                s = Math.clamp(-c / a, 0, 1);
            } else {
                double b = d1.dot(d2), denom = a * e - b * b;
                s = denom > 1e-12 ? Math.clamp((b * f - c * e) / denom, 0, 1) : 0;
                t = (b * s + f) / e;
                if (t < 0) {
                    t = 0;
                    s = Math.clamp(-c / a, 0, 1);
                } else if (t > 1) {
                    t = 1;
                    s = Math.clamp((b - c) / a, 0, 1);
                }
            }
        }
        return new double[] {s, t};
    }
}
