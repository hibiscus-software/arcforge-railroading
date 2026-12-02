/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock;

import org.jspecify.annotations.Nullable;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.world.item.ItemStack;
import net.zagdrath.arcforge.railroading.registry.ModDataMaps;

// What an item is worth in a steam locomotive's bunker (data map arcforge_railroading:locomotive_fuels, keyed by item):
// how many kg of coal it is. Items not in the map aren't coal. A block of coal is a cubic metre of it, loose: 900 kg,
// and the nine pieces it's made of 100 kg each.
public record LocomotiveFuel(double kg) {
    public static final Codec<LocomotiveFuel> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.doubleRange(0.001, 1e6).fieldOf("kg").forGetter(LocomotiveFuel::kg)
    ).apply(i, LocomotiveFuel::new));

    public static @Nullable LocomotiveFuel of(ItemStack stack) {
        return stack.isEmpty() ? null : stack.typeHolder().getData(ModDataMaps.LOCOMOTIVE_FUELS);
    }
}
