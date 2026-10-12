/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import net.minecraft.resources.Identifier;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.zagdrath.arcforge.railroading.gametest.RailroadingGameTests;
import net.zagdrath.arcforge.railroading.network.RailroadingNetwork;
import net.zagdrath.arcforge.railroading.registry.ModBlockEntityTypes;
import net.zagdrath.arcforge.railroading.registry.ModBlocks;
import net.zagdrath.arcforge.railroading.registry.ModCreativeTabs;
import net.zagdrath.arcforge.railroading.registry.ModDataComponents;
import net.zagdrath.arcforge.railroading.registry.ModItems;

// Arcforge: Railroading by Zagdrath, an Arcforge addon. Must match the modId in META-INF/neoforge.mods.toml.
@Mod(ArcforgeRailroading.MODID)
public class ArcforgeRailroading {
    public static final String MODID = "arcforge_railroading";
    public static final Logger LOGGER = LogUtils.getLogger();

    public ArcforgeRailroading(IEventBus modEventBus, ModContainer modContainer) {
        ModBlocks.register(modEventBus);
        ModItems.register(modEventBus);
        ModBlockEntityTypes.register(modEventBus);
        ModDataComponents.register(modEventBus);
        ModCreativeTabs.register(modEventBus);
        RailroadingNetwork.register(modEventBus);
        RailroadingGameTests.register(modEventBus);
    }

    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(MODID, path);
    }
}
