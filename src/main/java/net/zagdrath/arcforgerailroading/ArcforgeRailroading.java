/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforgerailroading;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import net.minecraft.resources.Identifier;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;

@Mod(ArcforgeRailroading.MODID)
public class ArcforgeRailroading {
    public static final String MODID = "arcforgerailroading";
    public static final Logger LOGGER = LogUtils.getLogger();

    public ArcforgeRailroading(IEventBus modEventBus, ModContainer modContainer) {
    }

    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(MODID, path);
    }
}
