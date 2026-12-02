/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.config;

import net.neoforged.neoforge.common.ModConfigSpec;

// Common config for Arcforge: Railroading (arcforge_railroading-common.toml). Values are read each time track is
// planned, so changes apply without a restart. The server checks every build against its own values, so on a server
// whose values differ from a player's, their ghost can show track the server then refuses (or the other way round).
public final class RailroadingConfig {
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

    static {
        BUILDER.comment("Track placement: the curves players may build and what they cost.").push("track");
    }

    public static final ModConfigSpec.DoubleValue MIN_RADIUS = BUILDER
            .comment("The tightest curve allowed: its radius in blocks, to the track's centre line.")
            .defineInRange("minRadius", 6.0, 1.0, 256.0);

    public static final ModConfigSpec.IntValue MAX_LENGTH = BUILDER
            .comment("The longest piece of track one placement builds, in blocks (a curve with its straight run, or a straight",
                    "run). It's also how far from the start the end may be aimed.")
            .defineInRange("maxLength", 64, 4, 256);

    public static final ModConfigSpec.DoubleValue MAX_GRADE = BUILDER
            .comment("The steepest a curve may climb, rise over run at its steepest point: 0.25 is 1 in 4.")
            .defineInRange("maxGrade", 0.25, 0.01, 1.0);

    public static final ModConfigSpec.IntValue MAX_RISE = BUILDER
            .comment("The most a single curve may climb or fall, in blocks.")
            .defineInRange("maxRise", 8, 0, 64);

    public static final ModConfigSpec.DoubleValue BLOCKS_PER_TRACK = BUILDER
            .comment("Blocks of curve each track item pays for. A curve costs its length divided by this, rounded up; each track",
                    "block placed with it costs one more.")
            .defineInRange("blocksPerTrack", 1.0, 0.1, 64.0);

    static {
        BUILDER.pop();
        BUILDER.comment("Locomotives and rolling stock.").push("stock");
    }

    public static final ModConfigSpec.DoubleValue FUEL_USE = BUILDER
            .comment("How fast locomotives use their fuel, as a multiple of what the real engine burns (a mB being a litre): at 1 an",
                    "EMD MP15DC's 4,164 mB tank lasts about twelve hours of play in the last notch, as the real one's 1,100",
                    "gallons do. 72 is a day's fuel in a Minecraft day. At 0 they still need fuel to run but never use any up.")
            .defineInRange("fuelUse", 1.0, 0.0, 10_000.0);

    static {
        BUILDER.pop();
    }

    public static final ModConfigSpec SPEC = BUILDER.build();

    private RailroadingConfig() {}
}
