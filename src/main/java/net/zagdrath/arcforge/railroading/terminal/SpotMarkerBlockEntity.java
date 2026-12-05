/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.terminal;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.zagdrath.arcforge.railroading.registry.ModBlockEntityTypes;

// A spot marker's block entity: it keeps nothing (what the marker shows is its block's SIGNAL), but it ticks and is drawn
// (SpotMarkerRenderer), being two blocks high.
public class SpotMarkerBlockEntity extends BlockEntity {
    public SpotMarkerBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntityTypes.SPOT_MARKER.get(), pos, state);
    }
}
