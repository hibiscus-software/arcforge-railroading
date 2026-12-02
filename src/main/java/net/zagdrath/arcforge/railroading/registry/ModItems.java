/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.registry;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.stock.StockItem;
import net.zagdrath.arcforge.railroading.track.SwitchStandItem;
import net.zagdrath.arcforge.railroading.track.TrackItem;

public final class ModItems {
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(ArcforgeRailroading.MODID);

    // Places track blocks, and is what curves cost.
    public static final DeferredItem<TrackItem> TRACK = ITEMS.registerItem("track",
            p -> new TrackItem(ModBlocks.TRACK.get(), p.useBlockDescriptionPrefix()));

    // Placed beside a switch's points, after selecting the switch: throws it.
    public static final DeferredItem<SwitchStandItem> SWITCH_STAND = ITEMS.registerItem("switch_stand",
            p -> new SwitchStandItem(ModBlocks.SWITCH_STAND.get(), p.useBlockDescriptionPrefix()));

    // A locomotive or a piece of rolling stock, to stand on the track: which one is its stock component. One to a slot.
    public static final DeferredItem<StockItem> STOCK = ITEMS.registerItem("stock", p -> new StockItem(p.stacksTo(1)));

    private ModItems() {}

    public static void register(IEventBus modEventBus) {
        ITEMS.register(modEventBus);
    }
}
