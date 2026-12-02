/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock;

import org.jspecify.annotations.Nullable;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.ResourceHandlerUtil;
import net.neoforged.neoforge.transfer.access.ItemAccess;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.item.ItemStacksResourceHandler;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.zagdrath.arcforge.railroading.registry.ModMenuTypes;
import net.zagdrath.arcforge.railroading.train.Trains;
import net.zagdrath.arcforge.railroading.train.Vehicle;

// A locomotive's fuel tank, opened: laid out as Arcforge's Fluid Tank is, a slot above a slot and the player's
// inventory. Something holding fuel put in the top slot is emptied into the tank, and something empty is filled from
// it, one a tick; what's left of it (the empty bucket, the full one) goes to the bottom slot. The slots are the menu's
// own: what's in them when it's shut goes back to the player. What the tank holds isn't the menu's to tell: the
// locomotive's entity syncs it (LocomotiveEntity.fuel), and the screen reads it there.
public class FuelTankMenu extends AbstractContainerMenu {
    public static final int SLOT_IN = 0, SLOT_OUT = 1;
    private static final int SLOTS = 2;
    // Where the slots are, as in Arcforge's Fluid Tank.
    private static final int SLOT_X = 27, SLOT_IN_Y = 19, SLOT_OUT_Y = 53;
    private static final int INVENTORY_END = SLOTS + 27, HOTBAR_END = INVENTORY_END + 9;

    // Null on a client that doesn't have the locomotive (any more).
    private final @Nullable LocomotiveEntity locomotive;
    private final Container items = new SimpleContainer(SLOTS);

    // A client's, told which locomotive by its entity's id.
    public FuelTankMenu(int containerId, Inventory inventory, RegistryFriendlyByteBuf extraData) {
        this(containerId, inventory, inventory.player.level().getEntity(extraData.readVarInt()) instanceof LocomotiveEntity found ? found : null);
    }

    public FuelTankMenu(int containerId, Inventory inventory, @Nullable LocomotiveEntity locomotive) {
        super(ModMenuTypes.FUEL_TANK.get(), containerId);
        this.locomotive = locomotive;
        addSlot(new Slot(items, SLOT_IN, SLOT_X, SLOT_IN_Y) {
            @Override
            public boolean mayPlace(ItemStack stack) {
                return holdsFluid(stack);
            }
        });
        addSlot(new Slot(items, SLOT_OUT, SLOT_X, SLOT_OUT_Y) {
            @Override
            public boolean mayPlace(ItemStack stack) {
                return false;
            }
        });
        addStandardInventorySlots(inventory, 8, 84);
    }

    // The locomotive whose tank this is, or null on a client that hasn't got it.
    public @Nullable LocomotiveEntity locomotive() {
        return locomotive;
    }

    public Slot inputSlot() {
        return slots.get(SLOT_IN);
    }

    // Whether an item is something fluid is kept in: a bucket, a canister.
    public static boolean holdsFluid(ItemStack stack) {
        return !stack.isEmpty() && ItemAccess.forStack(stack.copyWithCount(1)).getCapability(Capabilities.Fluid.ITEM) != null;
    }

    // Each tick it's open, on the server: one of what's in the top slot is emptied or filled.
    @Override
    public void broadcastChanges() {
        transfer();
        super.broadcastChanges();
    }

    // Moves fluid between one of the things in the top slot and the tank, and that thing to the bottom slot: emptied into
    // the tank if it holds fuel the tank has room for, and otherwise filled from the tank. Nothing happens while the
    // bottom slot has no room for what it would become. Says whether anything moved. Public for tests.
    public boolean transfer() {
        ItemStack input = items.getItem(SLOT_IN);
        Vehicle vehicle = locomotive == null ? null : locomotive.vehicle();
        StockDefinition definition = locomotive == null ? null : locomotive.definition();
        StockDefinition.Diesel diesel = definition == null ? null : definition.engine().flatMap(StockDefinition.Engine::diesel).orElse(null);
        if (input.isEmpty() || vehicle == null || diesel == null || !(locomotive.level() instanceof ServerLevel level)) {
            return false;
        }
        FuelTank tank = new FuelTank(vehicle, diesel, () -> Trains.get(level).setDirty());
        ItemStacksResourceHandler one = new ItemStacksResourceHandler(1);
        one.set(0, ItemResource.of(input), 1);
        ResourceHandler<FluidResource> held = ItemAccess.forHandlerIndexStrict(one, 0).getCapability(Capabilities.Fluid.ITEM);
        if (held == null) {
            return false;
        }
        boolean emptied;
        try (Transaction transaction = Transaction.openRoot()) {
            emptied = ResourceHandlerUtil.move(held, tank, resource -> true, Integer.MAX_VALUE, transaction) > 0;
            if (!emptied && ResourceHandlerUtil.move(tank, held, resource -> true, Integer.MAX_VALUE, transaction) == 0) {
                return false;
            }
            ItemStack result = one.getResource(0).toStack(one.getAmountAsInt(0));
            ItemStack output = items.getItem(SLOT_OUT);
            boolean fits = result.isEmpty() || output.isEmpty()
                    || ItemStack.isSameItemSameComponents(output, result) && output.getCount() + result.getCount() <= output.getMaxStackSize();
            if (!fits) {
                return false;
            }
            transaction.commit();
            items.setItem(SLOT_IN, input.copyWithCount(input.getCount() - 1));
            if (!result.isEmpty()) {
                items.setItem(SLOT_OUT, output.isEmpty() ? result : output.copyWithCount(output.getCount() + result.getCount()));
            }
        }
        level.playSound(null, locomotive.getX(), locomotive.getY() + 1, locomotive.getZ(), emptied ? SoundEvents.BUCKET_EMPTY : SoundEvents.BUCKET_FILL,
                SoundSource.NEUTRAL, 1.0F, 1.0F);
        return true;
    }

    // Shift-clicked: out of the menu's slots to the player's; from the player's, something that holds fluid to the top
    // slot, and anything else between their inventory and their hotbar.
    @Override
    public ItemStack quickMoveStack(Player player, int slotIndex) {
        Slot slot = slots.get(slotIndex);
        if (!slot.hasItem()) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = slot.getItem();
        ItemStack original = stack.copy();
        boolean moved;
        if (slotIndex < SLOTS) {
            moved = moveItemStackTo(stack, SLOTS, HOTBAR_END, true);
        } else if (holdsFluid(stack)) {
            moved = moveItemStackTo(stack, SLOT_IN, SLOT_IN + 1, false);
        } else if (slotIndex < INVENTORY_END) {
            moved = moveItemStackTo(stack, INVENTORY_END, HOTBAR_END, false);
        } else {
            moved = moveItemStackTo(stack, SLOTS, INVENTORY_END, false);
        }
        if (!moved) {
            return ItemStack.EMPTY;
        }
        if (stack.isEmpty()) {
            slot.setByPlayer(ItemStack.EMPTY);
        } else {
            slot.setChanged();
        }
        if (stack.getCount() == original.getCount()) {
            return ItemStack.EMPTY;
        }
        slot.onTake(player, stack);
        return original;
    }

    // Shut, it gives back what's in its slots.
    @Override
    public void removed(Player player) {
        super.removed(player);
        if (player instanceof ServerPlayer) {
            clearContainer(player, items);
        }
    }

    @Override
    public boolean stillValid(Player player) {
        return locomotive != null && locomotive.isAlive() && locomotive.tankReached(player);
    }
}
