/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;

// Stock that's pulled or pushed: wagons and coaches. What they carry goes here.
public class RollingStockEntity extends StockEntity {
    public RollingStockEntity(EntityType<? extends RollingStockEntity> type, Level level) {
        super(type, level);
    }
}
