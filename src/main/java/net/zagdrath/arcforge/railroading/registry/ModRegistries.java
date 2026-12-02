/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.registry;

import java.lang.reflect.Method;

import org.jspecify.annotations.Nullable;

import com.mojang.serialization.Codec;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.Registry;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.IEventBus;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.stock.StockDefinition;

// The mod's own registries, filled from data packs.
public final class ModRegistries {
    // The stock there is to place (StockDefinition), from data/<namespace>/arcforge_railroading/stock; synced to clients.
    public static final ResourceKey<Registry<StockDefinition>> STOCK = ResourceKey.createRegistryKey(ArcforgeRailroading.id("stock"));

    // The event that takes new data pack registries, and its method that takes one as (key, codec, network codec).
    // NeoForge 26.3.0.23-beta renamed DataPackRegistryEvent.NewRegistry.dataPackRegistry to
    // NewDatapackRegistryEvent.worldRegistry. They're looked up by name, as the config type is, so the jar loads on
    // either side of the rename.
    private static final String[][] DATA_PACK_REGISTRY_EVENTS = {
            {"net.neoforged.neoforge.registries.NewDatapackRegistryEvent", "worldRegistry"},
            {"net.neoforged.neoforge.registries.DataPackRegistryEvent$NewRegistry", "dataPackRegistry"}};

    private ModRegistries() {}

    public static void register(IEventBus modEventBus) {
        for (String[] names : DATA_PACK_REGISTRY_EVENTS) {
            try {
                Class<? extends Event> event = Class.forName(names[0]).asSubclass(Event.class);
                listen(modEventBus, event, event.getMethod(names[1], ResourceKey.class, Codec.class, Codec.class));
                return;
            } catch (ClassNotFoundException | NoSuchMethodException e) {
                // Not this NeoForge's name for it.
            }
        }
        throw new IllegalStateException("NeoForge has neither NewDatapackRegistryEvent.worldRegistry nor DataPackRegistryEvent.NewRegistry.dataPackRegistry");
    }

    private static <E extends Event> void listen(IEventBus modEventBus, Class<E> event, Method newRegistry) {
        modEventBus.addListener(event, fired -> {
            try {
                newRegistry.invoke(fired, STOCK, StockDefinition.CODEC, StockDefinition.CODEC);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("The stock registry couldn't be registered", e);
            }
        });
    }

    public static ResourceKey<StockDefinition> stock(Identifier id) {
        return ResourceKey.create(STOCK, id);
    }

    // The stock with this key, or null when no data pack has it.
    public static @Nullable StockDefinition stock(HolderLookup.Provider registries, ResourceKey<StockDefinition> key) {
        return registries.lookup(STOCK).flatMap(stock -> stock.get(key)).map(holder -> holder.value()).orElse(null);
    }
}
