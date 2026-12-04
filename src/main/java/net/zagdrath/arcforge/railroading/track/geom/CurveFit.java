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
// A turn's two tangent lines meet at a corner, and the arc's legs run from its ends to that corner. Straight track
// blocks can be laid from either end towards the corner first (the extension), shortening that leg; the arc starts where
// they stop. How much depends on the Size:
// - WIDE: the largest arc that fits. It uses the shorter leg on both sides, and the longer leg's excess is extension.
// - TIGHT: the smallest arc the limits allow (the minimum radius, or wider when a climb needs it to stay under the
//   steepest grade), with the rest of both legs laid as extension. Like Create's standard curve sizes, it makes curves
//   of the same turn look alike.
// Whole blocks only: on a diagonal the excess isn't always a whole number of block steps, so the leftover goes to that
// end's handle, which keeps the curve smooth and tangent at both ends. A level S-bend or straight climb works the same
// way, its run along the track standing in for the legs.
//
// The minimum radius is held on the curve itself, not on the arcs it's drawn from (see radius): no fit, of either size,
// between any two ends, turns tighter than the limit anywhere along its centre line.
//
// An end can also be a point on a curve (a joint): it heads whichever way that curve runs there, not one of the eight
// directions, and no straight blocks can be laid at it. Such a fit is the gentlest curve between the two (gentlest: its
// handles are found by search, as there are no arcs to draw it from), a turn where their lines meet ahead of both and
// an S-bend where they don't. WIDE lays no straight blocks; TIGHT as many, at an end that is a block's, as the limits
// allow.
public final class CurveFit {
    private static final double EPSILON = 1e-6;
    // How far below its arc's radius a Bezier fitted to a circular arc gets: a 90 degree turn dips 0.8% under.
    private static final double ARC_TOLERANCE = 0.01;
    // How finely a curve's radius is measured along it.
    private static final int RADIUS_SAMPLES = 96;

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

    // A curve, measured by arc length, with an optional straight run before or after it. radius is the tightest its
    // centre line turns anywhere along it (see CurveFit.radius), infinite for a curve that only climbs; angle is the
    // turn in degrees.
    public record Curve(BezierPath path, double radius, double angle, @Nullable Extension extension) implements Result {
        public Bezier bezier() {
            return path.bezier();
        }

        // The steepest grade (rise over run), in the middle of the climb, where smoothstep is steepest.
        public double grade() {
            return CurveFit.grade(bezier(), path.horizontalLength());
        }
    }

    // Straight track blocks laid before and after the curve: start steps out of the start node, and end steps back from
    // the target node, the last of each being the curve's node at that end.
    public record Extension(int start, int end) {}

    // How big a curve to fit (see the class comment).
    public enum Size {
        TIGHT,
        WIDE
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
        CROSSING("crossing"),
        ON_CURVE("on_curve"),
        ITEMS("items"),
        PAVING("paving"),
        // A junction on a curve (TrackJoints) that can't be made: the curve climbs, the point is too near its end
        // (value and limit, blocks) or within a turnout or a crossing, the block the point lies in is taken, the
        // turnout there would run past the end of one of its curves, or the curve has gone.
        JOINT_GRADE("joint_grade"),
        JOINT_END("joint_end"),
        JOINT_TURNOUT("joint_turnout"),
        JOINT_BLOCKED("joint_blocked"),
        JOINT_ROOM("joint_room"),
        JOINT_GONE("joint_gone");

        private final String key;

        Reason(String key) {
            this.key = key;
        }

        public String key() {
            return key;
        }
    }

    // Fits the widest curve (see fit with a Size).
    public static Result fit(Vec3d p0, Vec3d d0, Vec3d p3, Vec3d d3, Limits limits) {
        return fit(p0, d0, p3, d3, limits, Size.WIDE);
    }

    // Fits a curve that starts and ends at the points themselves (see the full fit).
    public static Result fit(Vec3d p0, Vec3d d0, Vec3d p3, Vec3d d3, Limits limits, Size size) {
        return fit(p0, d0, 0, p3, d3, 0, limits, size);
    }

    // Fits from p0, leaving along d0, to p3, arriving along d3 (unit vectors in XZ). p0 and p3 are node anchors: the
    // centre line at the bottom of the rails. A curve starts h0 out from p0 along d0 and ends h3 back from p3, at the
    // edges of the nodes' blocks, whose straight track carries it to the anchors; so it meets that track exactly,
    // in line and tangent. Whether the fit is a straight run, or behind, is still judged from the anchors.
    public static Result fit(Vec3d p0, Vec3d d0, double h0, Vec3d p3, Vec3d d3, double h3, Limits limits, Size size) {
        double cross = d0.x() * d3.z() - d0.z() * d3.x();
        double dot = d0.x() * d3.x() + d0.z() * d3.z();
        double dx = p3.x() - p0.x(), dz = p3.z() - p0.z();
        double rise = Math.abs(p3.y() - p0.y());
        if (Math.abs(cross) < EPSILON) {
            if (dot < 0) {
                return new Invalid(Reason.WRONG_WAY);
            }
            double along = dx * d0.x() + dz * d0.z();
            double side = dx * -d0.z() + dz * d0.x();
            if (along <= EPSILON) {
                return new Invalid(Reason.BEHIND);
            }
            if (Math.abs(side) < EPSILON && rise < EPSILON) {
                return along > limits.maxLength() + EPSILON ? new Invalid(Reason.TOO_LONG, along, limits.maxLength()) : new Straight(along);
            }
            p0 = p0.offsetXZ(d0, h0);
            p3 = p3.offsetXZ(d3, -h3);
            along -= h0 + h3;
            if (along <= EPSILON) {
                return new Invalid(Reason.TOO_SHARP, 0, limits.minRadius());
            }
            Result wide = parallel(p0, d0, p3, along, side, 0, 0, limits);
            if (size == Size.WIDE) {
                return wide;
            }
            // The shortest run that keeps to the minimum radius and the steepest grade; the rest is split between the
            // ends, the start taking the odd block.
            double run = Math.max(bendRun(Math.abs(side), along, limits.minRadius()), gradeRun(rise, limits));
            int excess = Math.max(0, (int) Math.floor((along - run) / stepLength(d0) + EPSILON));
            for (int e = excess; e > 0; e--) {
                Result tight = parallel(p0, d0, p3, along, side, (e + 1) / 2, e / 2, limits);
                if (tight.isValid()) {
                    return tight;
                }
            }
            return wide;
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
        p0 = p0.offsetXZ(d0, h0);
        p3 = p3.offsetXZ(d3, -h3);
        t -= h0;
        s -= h3;
        if (t <= EPSILON || s <= EPSILON) {
            return new Invalid(Reason.TOO_SHARP, 0, limits.minRadius());
        }
        double step0 = stepLength(d0), step3 = stepLength(d3);
        int wideStart = t > s + EPSILON ? (int) Math.floor((t - s) / step0 + EPSILON) : 0;
        int wideEnd = s > t + EPSILON ? (int) Math.floor((s - t) / step3 + EPSILON) : 0;
        Result wide = turn(p0, d0, p3, d3, t, s, theta, wideStart, wideEnd, limits);
        if (size == Size.WIDE) {
            return wide;
        }
        // Legs as short as the minimum radius allows, or as a climb needs: smoothstep is steepest at 1.5 times the
        // average grade, over an arc about radius * theta long.
        double leg = Math.max(limits.minRadius(), gradeRun(rise, limits) / theta) * Math.tan(theta / 2);
        int start = Math.max(0, (int) Math.floor((t - leg) / step0 + EPSILON));
        int end = Math.max(0, (int) Math.floor((s - leg) / step3 + EPSILON));
        // The estimate can come out a little tight (a Bezier isn't quite an arc); each try gives both legs a block more.
        while (start > 0 || end > 0) {
            Result tight = turn(p0, d0, p3, d3, t, s, theta, start, end, limits);
            if (tight.isValid()) {
                return tight;
            }
            start = Math.max(0, start - 1);
            end = Math.max(0, end - 1);
        }
        return wide;
    }

    // The same fit where either end may be a point on a curve instead of a block's end (onCurve0, onCurve3): that end is
    // p0 or p3 itself (its h is ignored), heading d0 or d3 whichever way that is. Between two blocks' ends it's the fit
    // above.
    public static Result fit(Vec3d p0, Vec3d d0, double h0, boolean onCurve0, Vec3d p3, Vec3d d3, double h3, boolean onCurve3, Limits limits,
            Size size) {
        return fit(p0, d0, h0, onCurve0, p3, d3, h3, onCurve3, limits, size, Integer.MAX_VALUE);
    }

    // The same again, a TIGHT fit from or to a point on a curve laying no more than most straight blocks.
    public static Result fit(Vec3d p0, Vec3d d0, double h0, boolean onCurve0, Vec3d p3, Vec3d d3, double h3, boolean onCurve3, Limits limits,
            Size size, int most) {
        if (!onCurve0 && !onCurve3) {
            return fit(p0, d0, h0, p3, d3, h3, limits, size);
        }
        double cross = d0.x() * d3.z() - d0.z() * d3.x();
        double dot = d0.x() * d3.x() + d0.z() * d3.z();
        if (Math.abs(cross) < EPSILON && dot < 0) {
            return new Invalid(Reason.WRONG_WAY);
        }
        double theta = Math.acos(Math.clamp(dot, -1, 1));
        if (theta > Math.PI / 2 + EPSILON) {
            return new Invalid(Reason.OVER_90);
        }
        p0 = onCurve0 ? p0 : p0.offsetXZ(d0, h0);
        p3 = onCurve3 ? p3 : p3.offsetXZ(d3, -h3);
        Result wide = gentle(p0, d0, p3, d3, 0, 0, theta, limits);
        if (size == Size.WIDE || !wide.isValid() || onCurve0 && onCurve3) {
            return wide;
        }
        // The most straight blocks at the block's end that leave a curve within the limits: the more blocks the
        // shorter and tighter the curve, so it's found by halving.
        boolean atStart = !onCurve0;
        Vec3d d = atStart ? d0 : d3;
        double room = (p3.x() - p0.x()) * d.x() + (p3.z() - p0.z()) * d.z();
        int fits = 0, tooMany = Math.min(most, Math.max(0, (int) Math.floor(room / stepLength(d))));
        if (tooMany <= 0) {
            return wide;
        }
        Result tight = gentle(p0, d0, p3, d3, atStart ? tooMany : 0, atStart ? 0 : tooMany, theta, limits);
        if (tight.isValid()) {
            return tight;
        }
        tight = wide;
        while (tooMany - fits > 1) {
            int blocks = (fits + tooMany) >>> 1;
            Result result = gentle(p0, d0, p3, d3, atStart ? blocks : 0, atStart ? 0 : blocks, theta, limits);
            if (result.isValid()) {
                fits = blocks;
                tight = result;
            } else {
                tooMany = blocks;
            }
        }
        return tight;
    }

    // The gentlest curve after start blocks of extension out of p0 and end blocks into p3, checked against the limits.
    // Each end has to be ahead of the other, and the curve mustn't run back on either's heading.
    private static Result gentle(Vec3d p0, Vec3d d0, Vec3d p3, Vec3d d3, int start, int end, double theta, Limits limits) {
        double startLength = start * stepLength(d0), endLength = end * stepLength(d3);
        Vec3d a = p0.offsetXZ(d0, startLength), b = p3.offsetXZ(d3, -endLength);
        double dx = b.x() - a.x(), dz = b.z() - a.z();
        if (dx * d0.x() + dz * d0.z() <= EPSILON) {
            return new Invalid(Reason.BEHIND);
        }
        if (dx * d3.x() + dz * d3.z() <= EPSILON) {
            return new Invalid(Reason.MISS);
        }
        Bezier bezier = gentlest(a, d0, b, d3, limits.minRadius());
        Curve curve = new Curve(new BezierPath(bezier), tightest(bezier), Math.toDegrees(theta), extension(start, end));
        for (int i = 0; i <= RADIUS_SAMPLES; i++) {
            Vec3d along = bezier.derivative((double) i / RADIUS_SAMPLES);
            if (along.x() * d0.x() + along.z() * d0.z() < -EPSILON || along.x() * d3.x() + along.z() * d3.z() < -EPSILON) {
                return new Invalid(Reason.OVER_90, 0, 0, curve);
            }
        }
        return check(curve, startLength + endLength, limits);
    }

    // How many handle lengths each way the search for the gentlest curve tries first, how finely it measures those, and
    // how many times it then halves its step.
    private static final int SEARCH_GRID = 12, SEARCH_SAMPLES = 32, SEARCH_ROUNDS = 7;

    // The curve from a leaving along d0 to b arriving along d3 that turns least sharply where it turns sharpest: the
    // lengths of its two handles are searched for. Where the two headings' lines meet ahead of a and behind b it's a
    // plain turn, its handles kept short of that corner so it never bends back the other way; unless that turn would be
    // sharper than minRadius (the corner being hard by one end), when, as wherever the lines don't meet so, the handles
    // are free and it's an S-bend. Two ends in one line get a straight piece.
    public static Bezier gentlest(Vec3d a, Vec3d d0, Vec3d b, Vec3d d3, double minRadius) {
        double dx = b.x() - a.x(), dz = b.z() - a.z(), chord = Math.hypot(dx, dz);
        double cross = d0.x() * d3.z() - d0.z() * d3.x();
        if (Math.abs(cross) < EPSILON && Math.abs(dx * -d0.z() + dz * d0.x()) < EPSILON) {
            return Bezier.straight(a, b);
        }
        double free = 1.25 * chord;
        if (Math.abs(cross) >= EPSILON) {
            double t = (dx * d3.z() - dz * d3.x()) / cross, s = (d0.x() * dz - d0.z() * dx) / cross;
            if (t > EPSILON && s > EPSILON) {
                Bezier turn = gentlest(a, d0, b, d3, Math.min(t, free), Math.min(s, free));
                if (tightest(turn) >= minRadius - EPSILON) {
                    return turn;
                }
            }
        }
        return gentlest(a, d0, b, d3, free, free);
    }

    // The same with handles no longer than most0 and most3: the best of a grid of lengths, then stepped from there by
    // ever smaller steps while that makes it gentler.
    private static Bezier gentlest(Vec3d a, Vec3d d0, Vec3d b, Vec3d d3, double most0, double most3) {
        double h0 = most0, h3 = most3, best = -1;
        for (int i = 1; i <= SEARCH_GRID; i++) {
            for (int j = 1; j <= SEARCH_GRID; j++) {
                double radius = tightest(handles(a, d0, b, d3, most0 * i / SEARCH_GRID, most3 * j / SEARCH_GRID), SEARCH_SAMPLES);
                if (radius > best) {
                    best = radius;
                    h0 = most0 * i / SEARCH_GRID;
                    h3 = most3 * j / SEARCH_GRID;
                }
            }
        }
        best = tightest(handles(a, d0, b, d3, h0, h3));
        double step0 = most0 / SEARCH_GRID, step3 = most3 / SEARCH_GRID;
        for (int round = 0; round < SEARCH_ROUNDS; round++) {
            for (boolean better = true; better; ) {
                better = false;
                for (int way = 0; way < 4; way++) {
                    double try0 = Math.clamp(h0 + (way == 0 ? step0 : way == 1 ? -step0 : 0), most0 / 100, most0);
                    double try3 = Math.clamp(h3 + (way == 2 ? step3 : way == 3 ? -step3 : 0), most3 / 100, most3);
                    double radius = tightest(handles(a, d0, b, d3, try0, try3));
                    if (radius > best + 1e-9) {
                        best = radius;
                        h0 = try0;
                        h3 = try3;
                        better = true;
                    }
                }
            }
            step0 /= 2;
            step3 /= 2;
        }
        return handles(a, d0, b, d3, h0, h3);
    }

    private static Bezier handles(Vec3d a, Vec3d d0, Vec3d b, Vec3d d3, double h0, double h3) {
        return new Bezier(a, a.offsetXZ(d0, h0), b.offsetXZ(d3, -h3), b);
    }

    // A turn with start blocks of extension out of p0 and end blocks into p3, leaving legs t and s less those. The
    // standard arc approximation: handles of 4/3 tan(theta/4) r, which for a 90 degree turn of radius 12 is within 0.0033
    // blocks of the circle.
    private static Result turn(Vec3d p0, Vec3d d0, Vec3d p3, Vec3d d3, double t, double s, double theta, int start, int end,
            Limits limits) {
        double startLength = start * stepLength(d0), endLength = end * stepLength(d3);
        Vec3d a = p0.offsetXZ(d0, startLength), b = p3.offsetXZ(d3, -endLength);
        double halfTan = Math.tan(theta / 2);
        double startRadius = (t - startLength) / halfTan, endRadius = (s - endLength) / halfTan;
        double handle = 4.0 / 3.0 * Math.tan(theta / 4);
        Bezier bezier = new Bezier(a, a.offsetXZ(d0, handle * startRadius), b.offsetXZ(d3, -handle * endRadius), b);
        return check(new Curve(new BezierPath(bezier), radius(bezier, Math.min(startRadius, endRadius)), Math.toDegrees(theta),
                extension(start, end)), startLength + endLength, limits);
    }

    // An S-bend (drawn from two equal and opposite arcs, each handle half the run) or, with no sideways offset, a straight climb
    // (track blocks can't climb, so a straight that changes height is a curve), after start blocks of extension out of
    // p0 and end blocks into p3.
    private static Result parallel(Vec3d p0, Vec3d d, Vec3d p3, double along, double side, int start, int end, Limits limits) {
        double step = stepLength(d);
        Vec3d a = p0.offsetXZ(d, start * step), b = p3.offsetXZ(d, -end * step);
        Extension extension = extension(start, end);
        if (Math.abs(side) < EPSILON) {
            return check(new Curve(new BezierPath(Bezier.straight(a, b)), Double.POSITIVE_INFINITY, 0, extension), (start + end) * step, limits);
        }
        double run = along - (start + end) * step;
        double h = run / 2;
        Bezier bezier = new Bezier(a, a.offsetXZ(d, h), b.offsetXZ(d, -h), b);
        return check(new Curve(new BezierPath(bezier), radius(bezier, arcsRadius(run, side)), 0, extension), (start + end) * step, limits);
    }

    // The radius of the two equal and opposite arcs that make an S-bend of this run and sideways shift.
    private static double arcsRadius(double run, double side) {
        return (run * run + side * side) / (4 * Math.abs(side));
    }

    // The radius of an S-bend of this run and shift as the fit shapes it (see radius).
    private static double bendRadius(double run, double side) {
        double h = run / 2;
        Bezier bezier = new Bezier(new Vec3d(0, 0, 0), new Vec3d(h, 0, 0), new Vec3d(run - h, 0, side), new Vec3d(run, 0, side));
        return radius(bezier, arcsRadius(run, side));
    }

    // The shortest run, up to along, over which an S-bend shifting side keeps to the minimum radius: the longer the run
    // the wider the bend, so it's found by halving. along itself when no run that short does.
    private static double bendRun(double side, double along, double minRadius) {
        if (side < EPSILON) {
            return 0;
        }
        if (bendRadius(along, side) < minRadius) {
            return along;
        }
        double low = 0, high = along;
        for (int i = 0; i < 40; i++) {
            double mid = (low + high) / 2;
            if (bendRadius(mid, side) < minRadius) {
                low = mid;
            } else {
                high = mid;
            }
        }
        return high;
    }

    // The tightest a curve's centre line turns, in plan: its radius of curvature measured all along it.
    public static double tightest(Bezier bezier) {
        return tightest(bezier, RADIUS_SAMPLES);
    }

    private static double tightest(Bezier bezier, int samples) {
        double tightest = Double.POSITIVE_INFINITY;
        for (int i = 0; i <= samples; i++) {
            tightest = Math.min(tightest, bezier.radiusAt((double) i / samples));
        }
        return tightest;
    }

    // A fitted curve's radius: the tightest it turns. A turn with equal legs is a circular arc to within ARC_TOLERANCE,
    // and is given that arc's radius. A turn whose handles differ, or an S-bend, isn't the arcs it was drawn from: its
    // ends are gentler and somewhere between them it's tighter (an S-bend that shifts sideways much further than it
    // runs all but kinks at each end), so its radius is what the curve itself measures.
    private static double radius(Bezier bezier, double arcs) {
        double tightest = tightest(bezier);
        return tightest < arcs * (1 - ARC_TOLERANCE) ? tightest : arcs;
    }

    // The curve from p0 leaving along d0 to p3 arriving along d3 as the fit would shape it, with no extension and no
    // limits: for reshaping a curve saved before they ran between block edges. A straight piece when there's no curve.
    public static Bezier between(Vec3d p0, Vec3d d0, Vec3d p3, Vec3d d3) {
        Limits none = new Limits(0, Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE);
        double cross = d0.x() * d3.z() - d0.z() * d3.x();
        double dx = p3.x() - p0.x(), dz = p3.z() - p0.z();
        Result result;
        if (Math.abs(cross) < EPSILON) {
            double along = dx * d0.x() + dz * d0.z(), side = dx * -d0.z() + dz * d0.x();
            result = along <= EPSILON ? null : parallel(p0, d0, p3, along, side, 0, 0, none);
        } else {
            double t = (dx * d3.z() - dz * d3.x()) / cross, s = (d0.x() * dz - d0.z() * dx) / cross;
            double theta = Math.acos(Math.clamp(d0.x() * d3.x() + d0.z() * d3.z(), -1, 1));
            result = t <= EPSILON || s <= EPSILON ? null : turn(p0, d0, p3, d3, t, s, theta, 0, 0, none);
        }
        return result instanceof Curve curve ? curve.bezier() : Bezier.straight(p0, p3);
    }

    private static @Nullable Extension extension(int start, int end) {
        return start == 0 && end == 0 ? null : new Extension(start, end);
    }

    // The shortest horizontal run that climbs rise within the steepest grade, smoothstep being 1.5 times the average.
    private static double gradeRun(double rise, Limits limits) {
        return rise < EPSILON || limits.maxGrade() <= 0 ? 0 : 1.5 * rise / limits.maxGrade();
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
