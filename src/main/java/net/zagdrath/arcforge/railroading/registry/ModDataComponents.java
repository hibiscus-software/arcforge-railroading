/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.registry;

import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.stock.StockDefinition;
import net.zagdrath.arcforge.railroading.track.TrackSelection;

public final class ModDataComponents {
    public static final DeferredRegister.DataComponents DATA_COMPONENTS = DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE,
            ArcforgeRailroading.MODID);

    // The start a track item builds from; synced, since the client draws the ghost from it.
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<TrackSelection>> TRACK_SELECTION =
            DATA_COMPONENTS.registerComponentType("track_selection", b -> b.persistent(TrackSelection.CODEC).networkSynchronized(TrackSelection.STREAM_CODEC));

    // The switch a switch stand item will be placed for.
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<TrackSelection>> SWITCH_SELECTION =
            DATA_COMPONENTS.registerComponentType("switch_selection", b -> b.persistent(TrackSelection.CODEC).networkSynchronized(TrackSelection.STREAM_CODEC));

    // Which stock a stock item is.
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<ResourceKey<StockDefinition>>> STOCK =
            DATA_COMPONENTS.registerComponentType("stock", b -> b.persistent(ResourceKey.codec(ModRegistries.STOCK))
                    .networkSynchronized(ResourceKey.streamCodec(ModRegistries.STOCK)));

    private ModDataComponents() {}

    public static void register(IEventBus modEventBus) {
        DATA_COMPONENTS.register(modEventBus);
    }
}
