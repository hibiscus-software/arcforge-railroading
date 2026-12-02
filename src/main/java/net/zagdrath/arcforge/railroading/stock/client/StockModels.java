/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock.client;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.stock.StockDefinition;

// The stock models this client has read, each once, when stock of its kind is first drawn. They're read again after
// the resource packs reload, and when a definition changes (a world with other data packs).
public final class StockModels {
    // A model, and the definition it was split up for; no model when its file is missing or can't be read.
    private record Loaded(StockDefinition definition, @Nullable StockModel model) {}

    private static final Map<Identifier, Loaded> MODELS = new HashMap<>();

    private StockModels() {}

    // The model of a definition, or null when there isn't one to draw.
    public static @Nullable StockModel get(StockDefinition definition) {
        Loaded loaded = MODELS.get(definition.model());
        if (loaded == null || loaded.definition() != definition) {
            loaded = new Loaded(definition, read(definition));
            MODELS.put(definition.model(), loaded);
        }
        return loaded.model();
    }

    public static void clear() {
        MODELS.clear();
    }

    private static @Nullable StockModel read(StockDefinition definition) {
        Optional<Resource> resource = Minecraft.getInstance().getResourceManager().getResource(definition.model());
        if (resource.isEmpty()) {
            ArcforgeRailroading.LOGGER.error("There's no stock model at {}", definition.model());
            return null;
        }
        try (BufferedReader reader = resource.get().openAsReader()) {
            return StockModel.read(reader, definition);
        } catch (IOException e) {
            ArcforgeRailroading.LOGGER.error("The stock model at {} can't be read", definition.model(), e);
            return null;
        }
    }
}
