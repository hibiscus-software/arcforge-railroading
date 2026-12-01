/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import java.util.Locale;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit.Invalid;

// The action bar messages of track placement.
public final class TrackMessages {
    private static final String PREFIX = "message." + ArcforgeRailroading.MODID + ".track.";

    private TrackMessages() {}

    public static Component message(String key, Object... args) {
        return Component.translatable(PREFIX + key, args);
    }

    // Why a placement isn't allowed, with the numbers that broke the rule.
    public static Component refused(TrackPlacement.Refused refused) {
        Invalid invalid = refused.invalid();
        String key = invalid.reason().key();
        return switch (invalid.reason()) {
            case TOO_SHARP, TOO_LONG, TOO_HIGH -> message(key, number(invalid.value()), number(invalid.limit()));
            // Grades read as "1 in n".
            case TOO_STEEP -> message(key, number(1 / invalid.value()), number(1 / invalid.limit()));
            case OBSTRUCTED -> message(key, refused.at() == null ? "?" : position(refused.at()));
            case ITEMS -> message(key, (int) invalid.value());
            default -> message(key);
        };
    }

    // What a valid placement would build and cost.
    // What a valid placement builds; for a curve, which size it is.
    public static Component build(TrackPlacement.Build build, CurveFit.Size size) {
        if (build.fit() instanceof CurveFit.Curve curve) {
            String radius = Double.isInfinite(curve.radius()) ? "-" : number(curve.radius());
            return message(size == CurveFit.Size.WIDE ? "curve_wide" : "curve", radius, number(curve.path().length()), build.items());
        }
        return message("straight", build.blocks().size(), build.items());
    }

    private static String number(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    private static String position(BlockPos pos) {
        return pos.getX() + ", " + pos.getY() + ", " + pos.getZ();
    }
}
