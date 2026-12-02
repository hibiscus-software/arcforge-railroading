/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock;

import org.jspecify.annotations.Nullable;

import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.entity.PartEntity;

// One of the boxes along a piece of stock (StockEntity lays them out): what a player's crosshair lands on, what
// creatures bump into, and what keeps blocks from being placed inside the body. Everything done to it is done to the stock. It
// isn't saved or sent: each side makes its own.
public class StockPart extends PartEntity<StockEntity> {
    private EntityDimensions size = EntityDimensions.fixed(0, 0);

    StockPart(StockEntity stock) {
        super(stock);
        blocksBuilding = true;
        noPhysics = true;
    }

    // Puts the box with the middle of its bottom at base. A box of no size is a part not in use.
    void put(Vec3 base, float width, float height) {
        if (size.width() != width || size.height() != height) {
            size = EntityDimensions.fixed(width, height);
            refreshDimensions();
        }
        setPos(base);
        setOldPos();
    }

    private boolean inUse() {
        return size.width() > 0;
    }

    @Override
    public EntityDimensions getDimensions(Pose pose) {
        return size;
    }

    @Override
    public boolean isPickable() {
        return inUse() && !getParent().isRemoved();
    }

    // Creatures bump into it. Players don't: their own client stops them at the stock's real shape (StockCollider), which
    // these boxes are a lot bigger than.
    @Override
    public boolean canBeCollidedWith(@Nullable Entity other) {
        return inUse() && !getParent().isRemoved() && !(other instanceof Player);
    }

    // Standing on the stock is standing inside one of these: from there the crosshair goes on to what's beyond it.
    @Override
    public boolean canBePickedFromInside() {
        return false;
    }

    @Override
    public boolean hurtServer(ServerLevel level, DamageSource source, float damage) {
        return getParent().hurtServer(level, source, damage);
    }

    @Override
    public boolean hurtClient(DamageSource source) {
        return getParent().hurtClient(source);
    }

    @Override
    public InteractionResult interact(Player player, InteractionHand hand, Vec3 location) {
        return getParent().interact(player, hand, location);
    }

    @Override
    public @Nullable ItemStack getPickResult() {
        return getParent().getPickResult();
    }

    @Override
    public boolean is(Entity other) {
        return this == other || getParent() == other;
    }

    @Override
    public boolean shouldBeSaved() {
        return false;
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder entityData) {}

    @Override
    protected void readAdditionalSaveData(ValueInput input) {}

    @Override
    protected void addAdditionalSaveData(ValueOutput output) {}
}
