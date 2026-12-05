/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock;

import org.jspecify.annotations.Nullable;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.zagdrath.arcforge.railroading.registry.ModMenuTypes;

// A wagon's cargo, opened: a big chest. Its slots in rows, as many to a row as its definition says (Cargo.columns),
// and under them the player's inventory, in the middle. Any item goes in any slot.
public class StockCargoMenu extends AbstractContainerMenu {
    // Where the first slot is, a slot's size, and the least width of the panel: a chest's.
    public static final int SLOTS_Y = 18, SLOT = 18, EDGE = 7, CHEST_WIDTH = 176;
    // The player's inventory is this far below the cargo's last row, and this tall with the panel's foot.
    private static final int GAP = 14, INVENTORY_HEIGHT = 82;

    // Null on a client that doesn't have the stock (any more).
    private final @Nullable StockEntity stock;
    private final Container cargo;
    private final int size, columns;

    // A client's, told which stock by its entity's id, how many slots it has and how many to a row.
    public StockCargoMenu(int containerId, Inventory inventory, RegistryFriendlyByteBuf extraData) {
        this(containerId, inventory, inventory.player.level().getEntity(extraData.readVarInt()) instanceof StockEntity found ? found : null,
                new SimpleContainer(Math.clamp(extraData.readVarInt(), 1, StockDefinition.Cargo.MAX_SLOTS)), extraData.readVarInt());
    }

    public StockCargoMenu(int containerId, Inventory inventory, @Nullable StockEntity stock, Container cargo, int columns) {
        super(ModMenuTypes.STOCK_CARGO.get(), containerId);
        this.stock = stock;
        this.cargo = cargo;
        this.size = cargo.getContainerSize();
        this.columns = Math.clamp(columns, 1, size);
        cargo.startOpen(inventory.player);
        int left = (width() - this.columns * SLOT) / 2 + 1;
        for (int slot = 0; slot < size; slot++) {
            addSlot(new Slot(cargo, slot, left + slot % this.columns * SLOT, SLOTS_Y + slot / this.columns * SLOT));
        }
        addStandardInventorySlots(inventory, inventoryX(), inventoryY());
    }

    // How it's laid out: how many slots it has, in how many rows of how many; how big its panel is; and where the
    // player's inventory starts on it.
    public int cargoSlots() {
        return size;
    }

    public int columns() {
        return columns;
    }

    public int rows() {
        return (size + columns - 1) / columns;
    }

    public int width() {
        return Math.max(CHEST_WIDTH, columns * SLOT + 2 * EDGE);
    }

    public int height() {
        return inventoryY() + INVENTORY_HEIGHT;
    }

    public int inventoryX() {
        return (width() - CHEST_WIDTH) / 2 + EDGE + 1;
    }

    public int inventoryY() {
        return SLOTS_Y + rows() * SLOT + GAP;
    }

    // Shift-clicked: out of the cargo to the player's, and from the player's into the cargo.
    @Override
    public ItemStack quickMoveStack(Player player, int slotIndex) {
        Slot slot = slots.get(slotIndex);
        if (!slot.hasItem()) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = slot.getItem();
        ItemStack original = stack.copy();
        boolean moved = slotIndex < size ? moveItemStackTo(stack, size, slots.size(), true) : moveItemStackTo(stack, 0, size, false);
        if (!moved) {
            return ItemStack.EMPTY;
        }
        if (stack.isEmpty()) {
            slot.setByPlayer(ItemStack.EMPTY);
        } else {
            slot.setChanged();
        }
        return original;
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        cargo.stopOpen(player);
    }

    @Override
    public boolean stillValid(Player player) {
        return stock != null && cargo.stillValid(player);
    }
}
