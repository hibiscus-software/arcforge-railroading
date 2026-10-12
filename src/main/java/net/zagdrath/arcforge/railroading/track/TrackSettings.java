/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import net.zagdrath.arcforge.railroading.config.RailroadingConfig;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit;

// The track rules placement is checked against, from the config: the curve limits and how much track a curve costs.
public final class TrackSettings {
    private TrackSettings() {}

    public static CurveFit.Limits limits() {
        return new CurveFit.Limits(RailroadingConfig.MIN_RADIUS.getAsDouble(), RailroadingConfig.MAX_LENGTH.getAsInt(),
                RailroadingConfig.MAX_GRADE.getAsDouble(), RailroadingConfig.MAX_RISE.getAsInt());
    }

    // Blocks of curve one track item pays for.
    public static double blocksPerTrack() {
        return RailroadingConfig.BLOCKS_PER_TRACK.getAsDouble();
    }
}
