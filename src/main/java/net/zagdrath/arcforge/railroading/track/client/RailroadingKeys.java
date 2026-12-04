/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.client;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.KeyMapping;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;

// The mod's key bindings, in their own category of the controls screen.
public final class RailroadingKeys {
    public static final KeyMapping.Category CATEGORY = new KeyMapping.Category(ArcforgeRailroading.id("railroading"));
    // Held while building to lay the widest curve instead of the tightest (CurveFit.Size). Left Alt, which vanilla
    // leaves free, so it doesn't clash with sprint or sneak (sneak-use clears the selection).
    public static final KeyMapping WIDE_CURVE = new KeyMapping("key." + ArcforgeRailroading.MODID + ".wide_curve", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYBOARD, InputConstants.KEY_LALT, CATEGORY);

    // In a locomotive's cab: couples to, or lets go of, the stock at the end of the locomotive the driver looks towards.
    // On foot: works the coupler nearest the player.
    public static final KeyMapping COUPLE = new KeyMapping("key." + ArcforgeRailroading.MODID + ".couple", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYBOARD, InputConstants.KEY_C, CATEGORY);

    // In a locomotive's cab: throws the next switch ahead of the train.
    public static final KeyMapping THROW_SWITCH = new KeyMapping("key." + ArcforgeRailroading.MODID + ".throw_switch", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYBOARD, InputConstants.KEY_X, CATEGORY);

    // In a locomotive's cab: starts its engine, and stops it.
    public static final KeyMapping ENGINE = new KeyMapping("key." + ArcforgeRailroading.MODID + ".engine", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYBOARD, InputConstants.KEY_I, CATEGORY);

    // In a locomotive's cab: sounds its horn, for as long as it's held; and starts its bell ringing, and stops it. H and
    // B, which the game and the mod's other keys leave free.
    public static final KeyMapping HORN = new KeyMapping("key." + ArcforgeRailroading.MODID + ".horn", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYBOARD, InputConstants.KEY_H, CATEGORY);

    public static final KeyMapping BELL = new KeyMapping("key." + ArcforgeRailroading.MODID + ".bell", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYBOARD, InputConstants.KEY_B, CATEGORY);

    private RailroadingKeys() {}

    public static void register(RegisterKeyMappingsEvent event) {
        event.registerCategory(CATEGORY);
        event.register(WIDE_CURVE);
        event.register(COUPLE);
        event.register(THROW_SWITCH);
        event.register(ENGINE);
        event.register(HORN);
        event.register(BELL);
    }
}
