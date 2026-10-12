/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.gametest;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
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
        helper.assertValueEqual(curve.extension(), new CurveFit.Extension(CurveFit.End.END, 8), Component.literal("extension"));
        near(helper, curve.radius(), 12, 1e-6, "radius");
        near(helper, curve.bezier().p3().x(), 12, 1e-9, "curve end x");
        helper.succeed();
    }

    // On a diagonal the excess leg isn't a whole number of block steps: the extension lays whole steps, so the curve
    // still starts on a block centre, and it still leaves and arrives along the ends' directions.
    static void diagonalExtension(GameTestHelper helper) {
        Vec3d southEast = Dir8.SOUTH_EAST.unit();
        Curve curve = curve(helper, CurveFit.fit(ORIGIN, southEast, new Vec3d(20, 0, 10), EAST, CurveFit.Limits.DEFAULT));
        helper.assertValueEqual(curve.extension(), new CurveFit.Extension(CurveFit.End.START, 2), Component.literal("extension"));
        Bezier bezier = curve.bezier();
        near(helper, bezier.p0().x(), 2, 1e-9, "curve start x");
        near(helper, bezier.p0().z(), 2, 1e-9, "curve start z");
        near(helper, bezier.derivative(0).normalize().dot(southEast), 1, 1e-9, "leaves along the start's direction");
        near(helper, bezier.derivative(1).normalize().dot(EAST), 1, 1e-9, "arrives along the end's direction");
        near(helper, curve.angle(), 45, 1e-6, "angle");
        helper.succeed();
    }

    // An S-bend 6 across over 24 along is two arcs of radius (24^2 + 6^2) / 24 = 25.5.
    static void sBend(GameTestHelper helper) {
        Curve curve = curve(helper, CurveFit.fit(ORIGIN, SOUTH, new Vec3d(6, 0, 24), SOUTH, CurveFit.Limits.DEFAULT));
        near(helper, curve.radius(), 25.5, 1e-9, "radius");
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
