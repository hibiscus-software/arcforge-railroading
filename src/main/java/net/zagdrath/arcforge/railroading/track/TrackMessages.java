/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import java.util.Locale;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit.Invalid;

// The action bar messages of track placement.
public final class TrackMessages {
    private static final String PREFIX = "message." + ArcforgeRailroading.MODID + ".track.";

    private TrackMessages() {}

    public static MutableComponent message(String key, Object... args) {
        return Component.translatable(PREFIX + key, args);
    }

    // Why a placement isn't allowed, with the numbers that broke the rule.
    public static Component refused(TrackPlacement.Refused refused) {
        Invalid invalid = refused.invalid();
        String key = invalid.reason().key();
        return switch (invalid.reason()) {
            case TOO_SHARP, TOO_LONG, TOO_HIGH, JOINT_END -> message(key, number(invalid.value()), number(invalid.limit()));
            // Grades read as "1 in n".
            case TOO_STEEP -> message(key, number(1 / invalid.value()), number(1 / invalid.limit()));
            case OBSTRUCTED, JOINT_BLOCKED -> message(key, refused.at() == null ? "?" : position(refused.at()));
            case ITEMS, PAVING -> message(key, (int) invalid.value());
            default -> message(key);
        };
    }

    // What a valid placement would build and cost.
    // What a valid placement builds (for a curve, which size it is, and the key that makes it the widest), and what it
    // paves.
    public static Component build(TrackPlacement.Build build, CurveFit.Size size, Component wideKey) {
        MutableComponent message;
        if (build.fit() instanceof CurveFit.Curve curve) {
            String radius = Double.isInfinite(curve.radius()) ? "-" : number(curve.radius());
            message = size == CurveFit.Size.WIDE ? message("curve_wide", radius, number(curve.path().length()), build.items())
                    : message("curve", radius, number(curve.path().length()), build.items(), wideKey);
        } else {
            message = message("straight", build.blocks().size(), build.items());
        }
        TrackPaving.Paving paving = build.paving();
        if (paving != null) {
            message.append(message("paved", paving.positions().size(), paving.state().getBlock().getName()));
        }
        return message;
    }

    private static String number(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    private static String position(BlockPos pos) {
        return pos.getX() + ", " + pos.getY() + ", " + pos.getZ();
    }
}
