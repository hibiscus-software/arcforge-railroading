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
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.zagdrath.arcforge.railroading.config.RailroadingConfig;
import net.zagdrath.arcforge.railroading.gametest.RailroadingGameTests;
import net.zagdrath.arcforge.railroading.network.RailroadingNetwork;
import net.zagdrath.arcforge.railroading.registry.ModBlockEntityTypes;
import net.zagdrath.arcforge.railroading.registry.ModBlocks;
import net.zagdrath.arcforge.railroading.registry.ModCreativeTabs;
import net.zagdrath.arcforge.railroading.registry.ModDataMaps;
import net.zagdrath.arcforge.railroading.registry.ModDataComponents;
import net.zagdrath.arcforge.railroading.registry.ModEntityTypes;
import net.zagdrath.arcforge.railroading.registry.ModItems;
import net.zagdrath.arcforge.railroading.registry.ModMenuTypes;
import net.zagdrath.arcforge.railroading.registry.ModParticles;
import net.zagdrath.arcforge.railroading.registry.ModRegistries;
import net.zagdrath.arcforge.railroading.registry.ModSounds;
import net.zagdrath.arcforge.railroading.terminal.TerminalBlockEntity;
import net.zagdrath.arcforge.railroading.track.graph.TrackGraphs;
import net.zagdrath.arcforge.railroading.train.Trains;

// Arcforge: Railroading by Zagdrath, an Arcforge addon. Must match the modId in META-INF/neoforge.mods.toml.
@Mod(ArcforgeRailroading.MODID)
public class ArcforgeRailroading {
    public static final String MODID = "arcforge_railroading";
    public static final Logger LOGGER = LogUtils.getLogger();

    public ArcforgeRailroading(IEventBus modEventBus, ModContainer modContainer) {
        ModBlocks.register(modEventBus);
        ModItems.register(modEventBus);
        ModBlockEntityTypes.register(modEventBus);
        ModEntityTypes.register(modEventBus);
        ModMenuTypes.register(modEventBus);
        ModDataMaps.register(modEventBus);
        ModRegistries.register(modEventBus);
        ModSounds.register(modEventBus);
        ModParticles.register(modEventBus);
        ModDataComponents.register(modEventBus);
        ModCreativeTabs.register(modEventBus);
        RailroadingNetwork.register(modEventBus);
        RailroadingGameTests.register(modEventBus);
        TrackGraphs.register(NeoForge.EVENT_BUS);
        Trains.register(NeoForge.EVENT_BUS);
        modEventBus.addListener(ArcforgeRailroading::registerCapabilities);

        // The file name is fixed so it stays arcforge_railroading-common.toml whichever name the type has.
        modContainer.registerConfig(localConfigType(), RailroadingConfig.SPEC, MODID + "-common.toml");
    }

    // FML 12.0.8 (NeoForge 26.3.0.37-beta) renamed ModConfig.Type.COMMON to LOCAL. Looked up by name, as Arcforge does,
    // so the jar loads on either side of the rename.
    private static ModConfig.Type localConfigType() {
        for (ModConfig.Type type : ModConfig.Type.values()) {
            if (type.name().equals("LOCAL") || type.name().equals("COMMON")) {
                return type;
            }
        }
        throw new IllegalStateException("ModConfig.Type has neither LOCAL nor COMMON");
    }

    // A liquid terminal's headers take and give fluid at any of their blocks.
    private static void registerCapabilities(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(Capabilities.Fluid.BLOCK, ModBlockEntityTypes.TERMINAL.get(), TerminalBlockEntity::header);
    }

    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(MODID, path);
    }
}
