/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.registry;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.stock.LocomotiveEntity;
import net.zagdrath.arcforge.railroading.stock.RollingStockEntity;
import net.zagdrath.arcforge.railroading.stock.StockDefinition;
import net.zagdrath.arcforge.railroading.stock.StockEntity;

public final class ModEntityTypes {
    public static final DeferredRegister.Entities ENTITY_TYPES = DeferredRegister.createEntities(ArcforgeRailroading.MODID);

    // The two kinds of stock. Each is one entity type for every stock of its kind: which one an entity is, and so its
    // size, comes from its StockDefinition. They're put on track with the stock item.
    public static final DeferredHolder<EntityType<?>, EntityType<LocomotiveEntity>> LOCOMOTIVE = ENTITY_TYPES.registerEntityType("locomotive",
            LocomotiveEntity::new, MobCategory.MISC, ModEntityTypes::stock);

    public static final DeferredHolder<EntityType<?>, EntityType<RollingStockEntity>> ROLLING_STOCK = ENTITY_TYPES.registerEntityType(
            "rolling_stock", RollingStockEntity::new, MobCategory.MISC, ModEntityTypes::stock);

    private ModEntityTypes() {}

    // Clients are told of it from 32 chunks off, or as far as the server's view distance reaches if that's less (how
    // far off a client draws it is its own config's viewDistance), and told where it is every tick, as it's eased there over a few; it doesn't
    // burn, and it isn't summoned. (It isn't saved either, but says so itself: a type that can't be saved can't be ridden.)
    private static <E extends StockEntity> EntityType.Builder<E> stock(EntityType.Builder<E> builder) {
        return builder.sized(1, 1).eyeHeight(2).clientTrackingRange(32).updateInterval(1).fireImmune().noSummon().noLootTable();
    }

    public static EntityType<? extends StockEntity> of(StockDefinition.Kind kind) {
        return switch (kind) {
            case LOCOMOTIVE -> LOCOMOTIVE.get();
            case ROLLING_STOCK -> ROLLING_STOCK.get();
        };
    }

    public static void register(IEventBus modEventBus) {
        ENTITY_TYPES.register(modEventBus);
    }
}
