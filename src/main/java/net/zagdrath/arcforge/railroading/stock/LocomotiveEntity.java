/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;

// Stock that moves itself: a locomotive. For now it stands where it's put, as all stock does; its engine and its cab's
// controls go here.
public class LocomotiveEntity extends StockEntity {
    public LocomotiveEntity(EntityType<? extends LocomotiveEntity> type, Level level) {
        super(type, level);
    }
}
