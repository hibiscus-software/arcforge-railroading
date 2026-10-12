/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;

// The track item. Used on the ground it places one track block, its shape the player's facing snapped to 8 directions
// (TrackBlock.getStateForPlacement). Selecting a start and building curves from it come with curve placement.
public class TrackItem extends BlockItem {
    public TrackItem(TrackBlock block, Item.Properties properties) {
        super(block, properties);
    }
}
