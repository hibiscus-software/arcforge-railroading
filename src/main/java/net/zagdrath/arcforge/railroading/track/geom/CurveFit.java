/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.geom;

import org.jspecify.annotations.Nullable;

// Fits track between two node ends: a straight run, a curve (a cubic Bezier close to a circular arc, climbing by
// smoothstep), or a reason it can't be built. The client fits for the ghost and the server again before building, so
// both get the same answer from the same inputs.
//
// A turn's two tangent lines meet at a corner. The arc uses the shorter leg on both sides; the longer leg's excess is
// laid as straight track blocks from that end (the extension), and the curve starts where they stop. Whole blocks only:
// on a diagonal the excess isn't always a whole number of block steps, so the leftover goes to that end's handle, which
// keeps the curve smooth and tangent at both ends, and only slightly off a true arc.
public final class CurveFit {
    private static final double EPSILON = 1e-6;

    private CurveFit() {}

    // The limits a fit is checked against (the track config).
    public record Limits(double minRadius, double maxLength, double maxGrade, double maxRise) {
        public static final Limits DEFAULT = new Limits(6.0, 64, 0.25, 8);
    }

    public sealed interface Result permits Straight, Curve, Invalid {
        default boolean isValid() {
            return !(this instanceof Invalid);
        }
    }

    // A level straight run along the start's direction, length blocks (from node centre to node centre). No curve:
    // it's laid as track blocks.
    public record Straight(double length) implements Result {}

    // A curve, measured by arc length, with an optional straight run before or after it. radius is the arc's (the
    // tighter end's when the handles differ), infinite for a curve that only climbs; angle is the turn in degrees.
    public record Curve(BezierPath path, double radius, double angle, @Nullable Extension extension) implements Result {
        public Bezier bezier() {
            return path.bezier();
        }

        // The steepest grade (rise over run), in the middle of the climb, where smoothstep is steepest.
        public double grade() {
            return CurveFit.grade(bezier(), path.horizontalLength());
        }
    }

    // Straight track blocks laid from one end of the fit: blocks steps from that end's node towards the curve, the
    // last one being the curve's node.
    public record Extension(End end, int blocks) {}

    public enum End {
        START,
        END
    }

    // Why a fit can't be built, with the value that broke the rule and its limit where there is one, and the curve that
    // broke it when there was one to check (so the ghost can show it).
    public record Invalid(Reason reason, double value, double limit, @Nullable Curve attempt) implements Result {
        public Invalid(Reason reason) {
            this(reason, 0, 0, null);
        }

        public Invalid(Reason reason, double value, double limit) {
            this(reason, value, limit, null);
        }
    }

    // key is the last part of the reason's lang key, message.arcforge_railroading.track.<key>.
    public enum Reason {
        BEHIND("behind"),
        WRONG_WAY("wrong_way"),
        MISS("miss"),
        OVER_90("over_90"),
        TOO_SHARP("too_sharp"),
        TOO_LONG("too_long"),
        TOO_STEEP("too_steep"),
        TOO_HIGH("too_high"),
        // Checked in the world, not by the fit.
        NO_START("no_start"),
        NOT_ALLOWED("not_allowed"),
        OBSTRUCTED("obstructed"),
        CONNECTED("connected"),
        ITEMS("items");

        private final String key;

        Reason(String key) {
            this.key = key;
        }

        public String key() {
            return key;
        }
    }

    // Fits from p0, leaving along d0, to p3, arriving along d3 (unit vectors in XZ). p0 and p3 are node anchors: the
    // centre line at the bottom of the rails.
    public static Result fit(Vec3d p0, Vec3d d0, Vec3d p3, Vec3d d3, Limits limits) {
        double cross = d0.x() * d3.z() - d0.z() * d3.x();
        double dot = d0.x() * d3.x() + d0.z() * d3.z();
        double dx = p3.x() - p0.x(), dz = p3.z() - p0.z();

        if (Math.abs(cross) < EPSILON) {
            if (dot < 0) {
                return new Invalid(Reason.WRONG_WAY);
            }
            double along = dx * d0.x() + dz * d0.z();
            double side = dx * -d0.z() + dz * d0.x();
            if (along <= EPSILON) {
                return new Invalid(Reason.BEHIND);
            }
            if (Math.abs(side) < EPSILON) {
                if (Math.abs(p3.y() - p0.y()) < EPSILON) {
                    return along > limits.maxLength() + EPSILON ? new Invalid(Reason.TOO_LONG, along, limits.maxLength()) : new Straight(along);
                }
                // Track blocks can't climb, so a straight that changes height is a curve that only climbs.
                return check(new Curve(new BezierPath(Bezier.straight(p0, p3)), Double.POSITIVE_INFINITY, 0, null), 0, limits);
            }
            // An S-bend: two equal and opposite arcs, each handle half the run.
            double h = along / 2;
            double radius = (along * along + side * side) / (4 * Math.abs(side));
            Bezier bezier = new Bezier(p0, p0.offsetXZ(d0, h), p3.offsetXZ(d3, -h), p3);
            return check(new Curve(new BezierPath(bezier), radius, 0, null), 0, limits);
        }

        // A turn: where the tangent lines p0 + t*d0 and p3 - s*d3 meet.
        double t = (dx * d3.z() - dz * d3.x()) / cross;
        double s = (d0.x() * dz - d0.z() * dx) / cross;
        if (t <= EPSILON || s <= EPSILON) {
            return new Invalid(Reason.MISS);
        }
        double theta = Math.acos(Math.clamp(dot, -1, 1));
        if (theta > Math.PI / 2 + EPSILON) {
            return new Invalid(Reason.OVER_90);
        }

        Extension extension = null;
        double extensionLength = 0;
        Vec3d a = p0, b = p3;
        if (t > s + EPSILON) {
            double step = stepLength(d0);
            int blocks = (int) Math.floor((t - s) / step + EPSILON);
            if (blocks > 0) {
                extension = new Extension(End.START, blocks);
                extensionLength = blocks * step;
                a = p0.offsetXZ(d0, extensionLength);
                t -= extensionLength;
            }
        } else if (s > t + EPSILON) {
            double step = stepLength(d3);
            int blocks = (int) Math.floor((s - t) / step + EPSILON);
            if (blocks > 0) {
                extension = new Extension(End.END, blocks);
                extensionLength = blocks * step;
                b = p3.offsetXZ(d3, -extensionLength);
                s -= extensionLength;
            }
        }

        // The standard arc approximation: handles of 4/3 tan(theta/4) r, which for a 90 degree turn of radius 12 is
        // within 0.0033 blocks of the circle.
        double halfTan = Math.tan(theta / 2);
        double startRadius = t / halfTan, endRadius = s / halfTan;
        double handle = 4.0 / 3.0 * Math.tan(theta / 4);
        Bezier bezier = new Bezier(a, a.offsetXZ(d0, handle * startRadius), b.offsetXZ(d3, -handle * endRadius), b);
        return check(new Curve(new BezierPath(bezier), Math.min(startRadius, endRadius), Math.toDegrees(theta), extension), extensionLength, limits);
    }

    // The checks every curve passes, in this order: radius, length (extension included), grade, then rise.
    private static Result check(Curve curve, double extensionLength, Limits limits) {
        if (curve.radius() < limits.minRadius() - EPSILON) {
            return new Invalid(Reason.TOO_SHARP, curve.radius(), limits.minRadius(), curve);
        }
        double length = curve.path().length() + extensionLength;
        if (length > limits.maxLength() + EPSILON) {
            return new Invalid(Reason.TOO_LONG, length, limits.maxLength(), curve);
        }
        double grade = curve.grade();
        if (grade > limits.maxGrade() + EPSILON) {
            return new Invalid(Reason.TOO_STEEP, grade, limits.maxGrade(), curve);
        }
        double rise = Math.abs(curve.bezier().p3().y() - curve.bezier().p0().y());
        if (rise > limits.maxRise() + EPSILON) {
            return new Invalid(Reason.TOO_HIGH, rise, limits.maxRise(), curve);
        }
        return curve;
    }

    // Smoothstep's steepest slope is 1.5 times the average, at the middle of the curve.
    static double grade(Bezier bezier, double horizontalLength) {
        return horizontalLength < EPSILON ? 0 : 1.5 * Math.abs(bezier.p3().y() - bezier.p0().y()) / horizontalLength;
    }

    // How far one block step along d goes: until one coordinate has moved a whole block (1 on an axis, the square
    // root of 2 on a diagonal).
    private static double stepLength(Vec3d d) {
        return 1 / Math.max(Math.abs(d.x()), Math.abs(d.z()));
    }
}
