/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.registry;

import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.Item;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.datamaps.DataMapType;
import net.neoforged.neoforge.registries.datamaps.RegisterDataMapTypesEvent;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.stock.LocomotiveFuel;

public final class ModDataMaps {
    // What steam locomotives burn, keyed by item: how much coal each is. Synced, so a client knows what goes in a bunker.
    public static final DataMapType<Item, LocomotiveFuel> LOCOMOTIVE_FUELS = DataMapType.builder(
            ArcforgeRailroading.id("locomotive_fuels"), Registries.ITEM, LocomotiveFuel.CODEC)
            .synced(LocomotiveFuel.CODEC, false)
            .build();

    private ModDataMaps() {}

    public static void register(IEventBus modEventBus) {
        modEventBus.addListener((RegisterDataMapTypesEvent event) -> event.register(LOCOMOTIVE_FUELS));
    }
}
