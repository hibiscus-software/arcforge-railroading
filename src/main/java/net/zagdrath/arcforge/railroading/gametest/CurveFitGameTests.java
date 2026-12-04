/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.gametest;

import java.util.Objects;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.TrackSettings;
import net.zagdrath.arcforge.railroading.track.geom.Bezier;
import net.zagdrath.arcforge.railroading.track.geom.BezierPath;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit.Curve;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit.Invalid;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit.Reason;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit.Result;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// The curve fit and the arc-length table: pure math, no world needed.
final class CurveFitGameTests {
    private static final Vec3d ORIGIN = Vec3d.ZERO;
    private static final Vec3d SOUTH = Dir8.SOUTH.unit();
    private static final Vec3d EAST = Dir8.EAST.unit();

    private CurveFitGameTests() {}

    // A 90 degree turn with equal legs of 12 is a radius 12 arc, and the Bezier stays within 0.01 blocks of the circle.
    static void quarterTurn(GameTestHelper helper) {
        Curve curve = curve(helper, CurveFit.fit(ORIGIN, SOUTH, new Vec3d(12, 0, 12), EAST, CurveFit.Limits.DEFAULT));
        near(helper, curve.radius(), 12, 1e-6, "radius");
        near(helper, curve.angle(), 90, 1e-6, "angle");
        helper.assertTrue(curve.extension() == null, Component.literal("equal legs need no extension"));
        double worst = 0;
        for (int i = 0; i <= 1000; i++) {
            Vec3d p = curve.bezier().point(i / 1000.0);
            worst = Math.max(worst, Math.abs(Math.hypot(p.x() - 12, p.z()) - 12));
        }
        helper.assertTrue(worst < 0.01, Component.literal("worst distance from the circle " + worst));
        helper.succeed();
    }

    // Legs of 20 and 12: the arc uses 12, and the end's extra 8 are straight track blocks into the end.
    static void unequalLegs(GameTestHelper helper) {
        Curve curve = curve(helper, CurveFit.fit(ORIGIN, SOUTH, new Vec3d(20, 0, 12), EAST, CurveFit.Limits.DEFAULT));
        helper.assertValueEqual(curve.extension(), new CurveFit.Extension(0, 8), Component.literal("extension"));
        near(helper, curve.radius(), 12, 1e-6, "radius");
        near(helper, curve.bezier().p3().x(), 12, 1e-9, "curve end x");
        helper.succeed();
    }

    // On a diagonal the excess leg isn't a whole number of block steps: the extension lays whole steps, so the curve
    // still starts on a block centre, and it still leaves and arrives along the ends' directions.
    static void diagonalExtension(GameTestHelper helper) {
        Vec3d southEast = Dir8.SOUTH_EAST.unit();
        Curve curve = curve(helper, CurveFit.fit(ORIGIN, southEast, new Vec3d(20, 0, 10), EAST, CurveFit.Limits.DEFAULT));
        helper.assertValueEqual(curve.extension(), new CurveFit.Extension(2, 0), Component.literal("extension"));
        Bezier bezier = curve.bezier();
        near(helper, bezier.p0().x(), 2, 1e-9, "curve start x");
        near(helper, bezier.p0().z(), 2, 1e-9, "curve start z");
        near(helper, bezier.derivative(0).normalize().dot(southEast), 1, 1e-9, "leaves along the start's direction");
        near(helper, bezier.derivative(1).normalize().dot(EAST), 1, 1e-9, "arrives along the end's direction");
        near(helper, curve.angle(), 45, 1e-6, "angle");
        helper.succeed();
    }

    // An S-bend 6 across over 24 along is drawn from two arcs of radius (24^2 + 6^2) / 24 = 25.5, but part way round
    // each it's tighter than they are: its radius is the tightest it really gets, just under 20.
    static void sBend(GameTestHelper helper) {
        Curve curve = curve(helper, CurveFit.fit(ORIGIN, SOUTH, new Vec3d(6, 0, 24), SOUTH, CurveFit.Limits.DEFAULT));
        near(helper, curve.radius(), 19.983, 1e-3, "radius");
        near(helper, curve.radius(), CurveFit.tightest(curve.bezier()), 1e-9, "radius measured on the curve");
        helper.succeed();
    }

    // Two parallel tracks far apart sideways and hardly any way along: the arcs' radius would pass (27 across is two
    // arcs of radius 6.75 or more whatever the run), but the curve would leave its end, turn square across and turn
    // square again. It needs the run to make those turns at the minimum radius.
    static void sBendNoKink(GameTestHelper helper) {
        for (CurveFit.Size size : CurveFit.Size.values()) {
            for (int along = 1; along <= 20; along++) {
                Result result = CurveFit.fit(ORIGIN, SOUTH, new Vec3d(27, 0, along), SOUTH, CurveFit.Limits.DEFAULT, size);
                invalid(helper, result, Reason.TOO_SHARP);
                helper.assertTrue(((Invalid) result).value() < 6, Component.literal("the radius it reports is the curve's, got " + result));
            }
            Curve curve = curve(helper, CurveFit.fit(ORIGIN, SOUTH, new Vec3d(27, 0, 22), SOUTH, CurveFit.Limits.DEFAULT, size));
            helper.assertTrue(CurveFit.tightest(curve.bezier()) >= 6, Component.literal("22 along is enough, got " + curve.radius()));
        }
        helper.succeed();
    }

    // Whatever the two ends, either size: nothing the fit allows turns tighter than the minimum radius anywhere along
    // its centre line (measured finer than the fit itself measures).
    static void neverUnderMinimum(GameTestHelper helper) {
        double limit = CurveFit.Limits.DEFAULT.minRadius();
        int curves = 0;
        for (Dir8 from : Dir8.values()) {
            for (Dir8 to : Dir8.values()) {
                for (CurveFit.Size size : CurveFit.Size.values()) {
                    for (int x = -20; x <= 20; x++) {
                        for (int z = -20; z <= 20; z++) {
                            Result result = CurveFit.fit(new Vec3d(0.5, 0, 0.5), from.unit(), from.stepLength() / 2, new Vec3d(x + 0.5, 0, z + 0.5),
                                    to.unit(), to.stepLength() / 2, CurveFit.Limits.DEFAULT, size);
                            if (!(result instanceof Curve curve)) {
                                continue;
                            }
                            curves++;
                            double tightest = Double.POSITIVE_INFINITY;
                            for (int i = 0; i <= 400; i++) {
                                tightest = Math.min(tightest, curve.bezier().radiusAt(i / 400.0));
                            }
                            helper.assertTrue(tightest >= limit * 0.999, Component.literal(from + " to " + to + " at " + x + ", " + z + " " + size
                                    + " turns at radius " + tightest));
                            helper.assertTrue(curve.radius() >= limit - 1e-6 && tightest >= curve.radius() * 0.99,
                                    Component.literal(from + " to " + to + " at " + x + ", " + z + " " + size + " says radius " + curve.radius()
                                            + " and turns at " + tightest));
                        }
                    }
                }
            }
        }
        helper.assertTrue(curves > 10000, Component.literal("expected thousands of curves, got " + curves));
        helper.succeed();
    }

    static void tooSharp(GameTestHelper helper) {
        invalid(helper, CurveFit.fit(ORIGIN, SOUTH, new Vec3d(3, 0, 3), EAST, CurveFit.Limits.DEFAULT), Reason.TOO_SHARP);
        helper.succeed();
    }

    static void behind(GameTestHelper helper) {
        invalid(helper, CurveFit.fit(ORIGIN, SOUTH, new Vec3d(0, 0, -5), SOUTH, CurveFit.Limits.DEFAULT), Reason.BEHIND);
        invalid(helper, CurveFit.fit(ORIGIN, SOUTH, new Vec3d(0, 0, 10), Dir8.NORTH.unit(), CurveFit.Limits.DEFAULT), Reason.WRONG_WAY);
        invalid(helper, CurveFit.fit(ORIGIN, SOUTH, new Vec3d(12, 0, -12), EAST, CurveFit.Limits.DEFAULT), Reason.MISS);
        helper.succeed();
    }

    // A 120 degree turn whose legs do meet ahead of both ends.
    static void over90(GameTestHelper helper) {
        double a = Math.toRadians(120);
        Vec3d d3 = new Vec3d(Math.sin(a), 0, Math.cos(a));
        Vec3d p3 = new Vec3d(0, 0, 10).offsetXZ(d3, 10);
        invalid(helper, CurveFit.fit(ORIGIN, SOUTH, p3, d3, CurveFit.Limits.DEFAULT), Reason.OVER_90);
        helper.succeed();
    }

    // Smoothstep's steepest grade is 1.5 rise over run: 3 up over 18 is 0.25, just allowed; 4 up is too steep.
    static void grade(GameTestHelper helper) {
        Curve curve = curve(helper, CurveFit.fit(ORIGIN, SOUTH, new Vec3d(0, 3, 18), SOUTH, CurveFit.Limits.DEFAULT));
        near(helper, curve.grade(), 0.25, 1e-6, "grade");
        near(helper, curve.bezier().derivative(0).y(), 0, 1e-12, "level at the start");
        near(helper, curve.bezier().derivative(1).y(), 0, 1e-12, "level at the end");
        invalid(helper, CurveFit.fit(ORIGIN, SOUTH, new Vec3d(0, 4, 18), SOUTH, CurveFit.Limits.DEFAULT), Reason.TOO_STEEP);
        invalid(helper, CurveFit.fit(ORIGIN, SOUTH, new Vec3d(0, 9, 60), SOUTH, CurveFit.Limits.DEFAULT), Reason.TOO_HIGH);
        invalid(helper, CurveFit.fit(ORIGIN, SOUTH, new Vec3d(0, 0, 65), SOUTH, CurveFit.Limits.DEFAULT), Reason.TOO_LONG);
        helper.succeed();
    }

    // A level straight in line with the start is a run of track blocks, not a curve.
    static void straight(GameTestHelper helper) {
        Result result = CurveFit.fit(ORIGIN, SOUTH, new Vec3d(0, 0, 10), SOUTH, CurveFit.Limits.DEFAULT);
        helper.assertTrue(result instanceof CurveFit.Straight s && Math.abs(s.length() - 10) < 1e-9, Component.literal("straight of 10, got " + result));
        helper.succeed();
    }

    // A straight Bezier is as long as its chord, and its ends are at 0 and the length.
    static void arcLength(GameTestHelper helper) {
        Vec3d end = new Vec3d(7, 0, -11);
        BezierPath path = new BezierPath(Bezier.straight(new Vec3d(1, 2, 3), end.add(new Vec3d(1, 2, 3))));
        near(helper, path.length(), end.length(), 1e-3, "length");
        near(helper, path.positionAt(0).distanceTo(new Vec3d(1, 2, 3)), 0, 1e-9, "start");
        near(helper, path.positionAt(path.length()).distanceTo(new Vec3d(8, 2, -8)), 0, 1e-9, "end");
        near(helper, path.positionAt(path.length() / 2).distanceTo(new Vec3d(4.5, 2, -2.5)), 0, 1e-3, "middle");
        near(helper, path.tangentAt(1).dot(end.normalize()), 1, 1e-9, "tangent");
        helper.succeed();
    }

    // The config's defaults are the handoff's: radius 6, length 64, grade 1 in 4, rise 8, a track per block.
    static void configDefaults(GameTestHelper helper) {
        helper.assertValueEqual(TrackSettings.limits(), CurveFit.Limits.DEFAULT, Component.literal("limits"));
        helper.assertValueEqual(CurveFit.Limits.DEFAULT, new CurveFit.Limits(6.0, 64, 0.25, 8), Component.literal("default limits"));
        near(helper, TrackSettings.blocksPerTrack(), 1.0, 0, "blocks per track");
        helper.succeed();
    }

    // Tight, a 90 degree turn with legs of 12 is a radius 6 arc (the minimum) with 6 straight blocks before and after.
    static void tightTurn(GameTestHelper helper) {
        Curve curve = curve(helper, CurveFit.fit(ORIGIN, SOUTH, new Vec3d(12, 0, 12), EAST, CurveFit.Limits.DEFAULT, CurveFit.Size.TIGHT));
        near(helper, curve.radius(), 6, 1e-9, "radius");
        helper.assertValueEqual(curve.extension(), new CurveFit.Extension(6, 6), Component.literal("extension"));
        helper.succeed();
    }

    // Tight, an S-bend 6 across needs a run of 11.7 to turn no tighter than radius 6 anywhere (a run of 11 gets down to
    // 5.4, though the arcs it's drawn from are radius 6.5), so 12 of its 24 blocks are straight, 6 before and 6 after,
    // leaving a run of 12.
    static void tightSBend(GameTestHelper helper) {
        Curve curve = curve(helper, CurveFit.fit(ORIGIN, SOUTH, new Vec3d(6, 0, 24), SOUTH, CurveFit.Limits.DEFAULT, CurveFit.Size.TIGHT));
        helper.assertValueEqual(curve.extension(), new CurveFit.Extension(6, 6), Component.literal("extension"));
        near(helper, curve.radius(), 6.2549, 1e-3, "radius");
        helper.succeed();
    }

    // Tight, a climb keeps to the steepest grade: 2 blocks up at 1 in 4 (smoothstep's peak) needs a run of 12, so a
    // straight climb 30 long is 9 level blocks, the climb, then 9 more; a turn climbing 2 widens past the minimum radius.
    static void tightClimb(GameTestHelper helper) {
        Curve straight = curve(helper, CurveFit.fit(ORIGIN, SOUTH, new Vec3d(0, 2, 30), SOUTH, CurveFit.Limits.DEFAULT, CurveFit.Size.TIGHT));
        helper.assertValueEqual(straight.extension(), new CurveFit.Extension(9, 9), Component.literal("straight climb's extension"));
        helper.assertTrue(straight.grade() <= 0.25 + 1e-9, Component.literal("straight climb's grade " + straight.grade()));
        Curve turn = curve(helper, CurveFit.fit(ORIGIN, SOUTH, new Vec3d(20, 2, 20), EAST, CurveFit.Limits.DEFAULT, CurveFit.Size.TIGHT));
        helper.assertTrue(turn.radius() > 6 && turn.radius() < 20, Component.literal("a climbing turn is wider than the minimum, got " + turn.radius()));
        helper.assertTrue(turn.grade() <= 0.25 + 1e-9, Component.literal("turn's grade " + turn.grade()));
        helper.succeed();
    }

    // When the turn is already as tight as it can be, tight and wide are the same curve.
    static void tightIsWideWhenNoRoom(GameTestHelper helper) {
        Vec3d p3 = new Vec3d(6, 0, 6);
        Curve tight = curve(helper, CurveFit.fit(ORIGIN, SOUTH, p3, EAST, CurveFit.Limits.DEFAULT, CurveFit.Size.TIGHT));
        Curve wide = curve(helper, CurveFit.fit(ORIGIN, SOUTH, p3, EAST, CurveFit.Limits.DEFAULT, CurveFit.Size.WIDE));
        helper.assertValueEqual(tight.bezier(), wide.bezier(), Component.literal("same curve"));
        helper.succeed();
    }

    // A fit from or to a point on a curve, heading any way: over many headings, turns and offsets, in both sizes, every
    // curve it gives starts and ends where it should, tangent to both ends, and never turns tighter than the limit. The
    // tight one lays straight blocks at its block end and is no gentler than the widest. Between two blocks' ends it's
    // the fit it always was.
    static void fromPoint(GameTestHelper helper) {
        CurveFit.Limits limits = CurveFit.Limits.DEFAULT;
        Vec3d origin = new Vec3d(100.3, 64.125, -40.7);
        int curves = 0, tighter = 0;
        for (int heading = 0; heading < 360; heading += 20) {
            Vec3d d0 = new Vec3d(Math.cos(Math.toRadians(heading)), 0, Math.sin(Math.toRadians(heading)));
            Vec3d side = new Vec3d(-d0.z(), 0, d0.x());
            for (Dir8 arrive : Dir8.values()) {
                for (double[] offset : new double[][] {{14, 0}, {18, 5}, {18, -5}, {26, 12}, {26, -12}, {40, 3}, {9, 2}}) {
                    Vec3d far = origin.add(d0.scale(offset[0])).add(side.scale(offset[1]));
                    for (int kind = 0; kind < 3; kind++) {
                        // A point to a block's end, a block's end to a point (the same two ends the other way round), and
                        // a point to a point.
                        boolean on0 = kind != 1, on3 = kind != 0;
                        Vec3d p0 = kind == 1 ? far : origin, p3 = kind == 1 ? origin : far;
                        Vec3d h0 = kind == 1 ? arrive.unit().scale(-1) : d0, h3 = kind == 1 ? d0.scale(-1) : arrive.unit();
                        double half = TrackNodes.halfStep(arrive);
                        CurveFit.Result wide = CurveFit.fit(p0, h0, half, on0, p3, h3, half, on3, limits, CurveFit.Size.WIDE);
                        CurveFit.Result tight = CurveFit.fit(p0, h0, half, on0, p3, h3, half, on3, limits, CurveFit.Size.TIGHT);
                        for (CurveFit.Result result : new CurveFit.Result[] {wide, tight}) {
                            if (!(result instanceof CurveFit.Curve curve)) {
                                helper.assertTrue(result instanceof CurveFit.Invalid, Component.literal("a curve or a reason, got " + result));
                                continue;
                            }
                            curves++;
                            String what = " (heading " + heading + ", arriving " + arrive + ", offset " + offset[0] + " " + offset[1] + ", kind " + kind + ")";
                            Bezier bezier = curve.bezier();
                            int start = curve.extension() == null ? 0 : curve.extension().start(), end = curve.extension() == null ? 0 : curve.extension().end();
                            helper.assertTrue((!on0 || start == 0) && (!on3 || end == 0), Component.literal("no straight blocks at a point" + what));
                            Vec3d from = on0 ? p0 : p0.offsetXZ(h0, half + start * arrive.stepLength());
                            Vec3d to = on3 ? p3 : p3.offsetXZ(h3, -half - end * arrive.stepLength());
                            helper.assertTrue(bezier.p0().distanceTo(from) < 1e-9 && bezier.p3().distanceTo(to) < 1e-9, Component.literal("its ends" + what));
                            Vec3d out = bezier.p1().subtract(bezier.p0()).normalize(), in = bezier.p3().subtract(bezier.p2()).normalize();
                            helper.assertTrue(out.distanceTo(h0) < 1e-9 && in.distanceTo(h3) < 1e-9, Component.literal("tangent at both ends" + what));
                            double tightest = Double.MAX_VALUE;
                            for (int i = 0; i <= 1000; i++) {
                                tightest = Math.min(tightest, bezier.radiusAt(i / 1000.0));
                            }
                            helper.assertTrue(tightest >= limits.minRadius() * 0.99, Component.literal("radius " + tightest + what));
                            helper.assertTrue(Math.abs(curve.radius() - tightest) <= 0.02 * tightest || curve.radius() > 1e6 && tightest > 1e6,
                                    Component.literal("says its radius, " + curve.radius() + " for " + tightest + what));
                            helper.assertTrue(curve.path().length() <= limits.maxLength() + 1e-6, Component.literal("its length" + what));
                        }
                        if (wide instanceof CurveFit.Curve widest && tight instanceof CurveFit.Curve tightest && tightest.extension() != null) {
                            tighter++;
                            helper.assertTrue(tightest.path().length() < widest.path().length(), Component.literal("the tight curve is the shorter"));
                        }
                        helper.assertTrue(wide.isValid() || !tight.isValid(), Component.literal("where the widest can't be built, nor can a tighter"));
                    }
                }
            }
        }
        helper.assertTrue(curves > 400 && tighter > 50, Component.literal("enough of them fit to tell, got " + curves + " and " + tighter + " tighter"));

        // Between blocks' ends nothing has changed.
        for (Dir8 leave : Dir8.values()) {
            for (Dir8 arrive : Dir8.values()) {
                for (CurveFit.Size size : CurveFit.Size.values()) {
                    Vec3d p0 = TrackNodes.anchor(new BlockPos(3, 70, 5)), p3 = TrackNodes.anchor(new BlockPos(3 + 14 * leave.stepX() + 9 * arrive.stepX(), 70,
                            5 + 14 * leave.stepZ() + 9 * arrive.stepZ()));
                    CurveFit.Result before = CurveFit.fit(p0, leave.unit(), TrackNodes.halfStep(leave), p3, arrive.unit(), TrackNodes.halfStep(arrive), limits, size);
                    CurveFit.Result now = CurveFit.fit(p0, leave.unit(), TrackNodes.halfStep(leave), false, p3, arrive.unit(), TrackNodes.halfStep(arrive), false,
                            limits, size);
                    boolean same = switch (before) {
                        case CurveFit.Curve a -> now instanceof CurveFit.Curve b && a.bezier().equals(b.bezier()) && Objects.equals(a.extension(), b.extension());
                        case CurveFit.Invalid a -> now instanceof CurveFit.Invalid b && a.reason() == b.reason();
                        case CurveFit.Straight a -> a.equals(now);
                    };
                    helper.assertTrue(same, Component.literal("block to block from " + leave + " to " + arrive + ", " + size));
                }
            }
        }
        helper.succeed();
    }

    private static Curve curve(GameTestHelper helper, Result result) {
        helper.assertTrue(result instanceof Curve, Component.literal("expected a curve, got " + result));
        return (Curve) result;
    }

    private static void invalid(GameTestHelper helper, Result result, Reason reason) {
        helper.assertTrue(result instanceof Invalid invalid && invalid.reason() == reason, Component.literal("expected " + reason + ", got " + result));
    }

    private static void near(GameTestHelper helper, double actual, double expected, double tolerance, String what) {
        helper.assertTrue(Math.abs(actual - expected) <= tolerance, Component.literal(what + ": expected " + expected + ", got " + actual));
    }
}
