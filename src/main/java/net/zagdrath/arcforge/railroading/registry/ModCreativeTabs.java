/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.registry;

import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.stock.StockItem;

public final class ModCreativeTabs {
    public static final DeferredRegister<CreativeModeTab> CREATIVE_MODE_TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB,
            ArcforgeRailroading.MODID);

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> RAILROADING = CREATIVE_MODE_TABS.register("railroading",
            () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.arcforge_railroading"))
                    .icon(() -> ModItems.TRACK.get().getDefaultInstance())
                    .displayItems((parameters, output) -> {
                        output.accept(ModItems.TRACK.get());
                        output.accept(ModItems.SWITCH_STAND.get());
                        output.accept(ModItems.LIQUID_LOADING_RACK.get());
                        output.accept(ModItems.LIQUID_UNLOADING_STATION.get());
                        output.accept(ModItems.TERMINAL_CONTROLLER.get());
                        output.accept(ModItems.SPOT_MARKER.get());
                        // Every stock the data packs have, by name.
                        parameters.holders().lookup(ModRegistries.STOCK).ifPresent(stock -> stock.listElementIds()
                                .sorted((a, b) -> a.identifier().compareTo(b.identifier()))
                                .forEach(key -> output.accept(StockItem.stack(key))));
                    })
                    .build());

    private ModCreativeTabs() {}

    public static void register(IEventBus modEventBus) {
        CREATIVE_MODE_TABS.register(modEventBus);
    }
}
