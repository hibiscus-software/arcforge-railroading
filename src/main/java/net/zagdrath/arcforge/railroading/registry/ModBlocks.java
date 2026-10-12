/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.registry;

import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.track.TrackBlock;

public final class ModBlocks {
    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(ArcforgeRailroading.MODID);

    // As easy to break as a vanilla rail. Pistons can't move it: a curve's nodes would lose their connection.
    public static final DeferredBlock<TrackBlock> TRACK = BLOCKS.registerBlock("track", TrackBlock::new,
            p -> p.mapColor(MapColor.WOOD).strength(0.7F).sound(SoundType.METAL).noOcclusion().pushReaction(PushReaction.IMMOVEABLE));

    private ModBlocks() {}

    public static void register(IEventBus modEventBus) {
        BLOCKS.register(modEventBus);
    }
}
