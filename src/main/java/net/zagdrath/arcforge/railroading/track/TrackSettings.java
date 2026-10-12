/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import net.zagdrath.arcforge.railroading.track.geom.CurveFit;

// The track rules placement is checked against: the curve limits and how much track a curve costs.
public final class TrackSettings {
    private TrackSettings() {}

    public static CurveFit.Limits limits() {
        return CurveFit.Limits.DEFAULT;
    }

    // Blocks of curve one track item pays for.
    public static double blocksPerTrack() {
        return 1.0;
    }
}
