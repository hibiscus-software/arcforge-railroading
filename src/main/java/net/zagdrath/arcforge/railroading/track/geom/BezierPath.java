/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.geom;

// A Bezier measured by arc length: a table of the cumulative length at STEPS even steps of the parameter, built once,
// then interpolated. Build one per curve and keep it.
public final class BezierPath implements TrackPath {
    public static final int STEPS = 256;

    private final Bezier bezier;
    private final Vec3d[] points = new Vec3d[STEPS + 1];
    private final double[] distances = new double[STEPS + 1];
    private final double horizontalLength;

    public BezierPath(Bezier bezier) {
        this.bezier = bezier;
        double horizontal = 0;
        points[0] = bezier.point(0);
        for (int i = 1; i <= STEPS; i++) {
            points[i] = bezier.point(i / (double) STEPS);
            Vec3d step = points[i].subtract(points[i - 1]);
            distances[i] = distances[i - 1] + step.length();
            horizontal += step.horizontalLength();
        }
        this.horizontalLength = horizontal;
    }

    public Bezier bezier() {
        return bezier;
    }

    @Override
    public double length() {
        return distances[STEPS];
    }

    // The length in XZ only, which the grade is measured over.
    public double horizontalLength() {
        return horizontalLength;
    }

    @Override
    public Vec3d positionAt(double s) {
        int i = segment(s);
        return points[i - 1].lerp(points[i], fraction(i, s));
    }

    @Override
    public Vec3d tangentAt(double s) {
        int i = segment(s);
        return points[i].subtract(points[i - 1]).normalize();
    }

    // The parameter u at s blocks along.
    public double parameterAt(double s) {
        int i = segment(s);
        return (i - 1 + fraction(i, s)) / STEPS;
    }

    // The table entry i (1..STEPS) whose step contains s: the first with a cumulative length of at least s.
    private int segment(double s) {
        int lo = 1, hi = STEPS;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (distances[mid] >= s) {
                hi = mid;
            } else {
                lo = mid + 1;
            }
        }
        return lo;
    }

    private double fraction(int i, double s) {
        double step = distances[i] - distances[i - 1];
        return step < 1e-12 ? 0 : Math.clamp((s - distances[i - 1]) / step, 0, 1);
    }
}
