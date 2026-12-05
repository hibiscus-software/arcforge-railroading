/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.zagdrath.arcforge.railroading.train.Trains;
import net.zagdrath.arcforge.railroading.train.Vehicle;

// A wagon's cargo as a container, for its menu: the slots are the vehicle's own, so everyone who has it open has the
// same items, and what's done to them is saved with the trains.
public final class StockCargo implements Container {
    private final StockEntity stock;
    private final Vehicle vehicle;
    private final int slots;

    public StockCargo(StockEntity stock, Vehicle vehicle, int slots) {
        this.stock = stock;
        this.vehicle = vehicle;
        this.slots = slots;
    }

    @Override
    public int getContainerSize() {
        return slots;
    }

    @Override
    public boolean isEmpty() {
        for (int slot = 0; slot < slots; slot++) {
            if (!vehicle.cargo(slot).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    @Override
    public ItemStack getItem(int slot) {
        return slot < slots ? vehicle.cargo(slot) : ItemStack.EMPTY;
    }

    @Override
    public ItemStack removeItem(int slot, int amount) {
        ItemStack stack = getItem(slot);
        if (stack.isEmpty() || amount <= 0) {
            return ItemStack.EMPTY;
        }
        ItemStack taken = stack.split(amount);
        if (stack.isEmpty()) {
            vehicle.setCargo(slot, ItemStack.EMPTY);
        }
        setChanged();
        return taken;
    }

    @Override
    public ItemStack removeItemNoUpdate(int slot) {
        ItemStack stack = getItem(slot);
        if (!stack.isEmpty()) {
            vehicle.setCargo(slot, ItemStack.EMPTY);
        }
        return stack;
    }

    @Override
    public void setItem(int slot, ItemStack stack) {
        if (slot < 0 || slot >= slots) {
            return;
        }
        stack.limitSize(getMaxStackSize(stack));
        vehicle.setCargo(slot, stack);
        setChanged();
    }

    // A stack in a slot may have grown or shrunk where it is: the vehicle counts its load again, and the trains are
    // saved.
    @Override
    public void setChanged() {
        vehicle.cargoChanged();
        if (stock.level() instanceof ServerLevel level) {
            Trains.get(level).setDirty();
        }
    }

    // It's open while the stock is still that vehicle's and the player is near its cargo.
    @Override
    public boolean stillValid(Player player) {
        return stock.isAlive() && stock.vehicle() == vehicle && stock.cargoReached(player);
    }

    @Override
    public void clearContent() {
        vehicle.emptyCargo();
        setChanged();
    }
}
