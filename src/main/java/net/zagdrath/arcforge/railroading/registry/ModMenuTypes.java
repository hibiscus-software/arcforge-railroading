/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.registry;

import net.minecraft.core.registries.Registries;
import net.minecraft.world.inventory.MenuType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.stock.StockCargoMenu;
import net.zagdrath.arcforge.railroading.stock.StockStoreMenu;

public final class ModMenuTypes {
    public static final DeferredRegister<MenuType<?>> MENU_TYPES = DeferredRegister.create(Registries.MENU, ArcforgeRailroading.MODID);

    // One of a stock's stores (its tank, its bunker, its battery), opened by using it on the stock. The client is told
    // which stock and which store.
    public static final DeferredHolder<MenuType<?>, MenuType<StockStoreMenu>> STOCK_STORE = MENU_TYPES.register("stock_store",
            () -> IMenuTypeExtension.create(StockStoreMenu::new));

    // A wagon's cargo, opened as a chest. The client is told which stock, how many slots and how many to a row.
    public static final DeferredHolder<MenuType<?>, MenuType<StockCargoMenu>> STOCK_CARGO = MENU_TYPES.register("stock_cargo",
            () -> IMenuTypeExtension.create(StockCargoMenu::new));

    private ModMenuTypes() {}

    public static void register(IEventBus modEventBus) {
        MENU_TYPES.register(modEventBus);
    }
}
