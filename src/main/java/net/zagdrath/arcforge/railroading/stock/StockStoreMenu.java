/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock;

import org.jspecify.annotations.Nullable;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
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
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.item.ItemStacksResourceHandler;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.zagdrath.arcforge.railroading.registry.ModMenuTypes;
import net.zagdrath.arcforge.railroading.train.Trains;
import net.zagdrath.arcforge.railroading.train.Vehicle;

// One of a stock's stores, opened: laid out as Arcforge's Fluid Tank is, a slot above a slot and the player's inventory.
// What's put in the top slot is taken into the store, one thing a tick:
// - a tank: something holding a fluid the tank takes is emptied into it, and something empty is filled from it; what's
//   left of it (the empty bucket, the full one) goes to the bottom slot;
// - a bunker: coal (LocomotiveFuel) goes into it, a piece at a time, while there's room for the whole piece;
// - a battery: something holding FE is drained into it, staying where it is until it's empty, and then goes to the
//   bottom slot.
// The slots are the menu's own: what's in them when it's shut goes back to the player. What the store holds isn't the
// menu's to tell: the stock's entity syncs it (StockEntity.stored), and the screen reads it there.
public class StockStoreMenu extends AbstractContainerMenu {
    public static final int SLOT_IN = 0, SLOT_OUT = 1;
    private static final int SLOTS = 2;
    // Where the slots are, as in Arcforge's Fluid Tank.
    private static final int SLOT_X = 27, SLOT_IN_Y = 19, SLOT_OUT_Y = 53;
    private static final int INVENTORY_END = SLOTS + 27, HOTBAR_END = INVENTORY_END + 9;

    // Null on a client that doesn't have the stock (any more).
    private final @Nullable StockEntity stock;
    private final StockDefinition.Hold hold;
    private final Container items = new SimpleContainer(SLOTS);

    // A client's, told which stock by its entity's id, and which of its stores.
    public StockStoreMenu(int containerId, Inventory inventory, RegistryFriendlyByteBuf extraData) {
        this(containerId, inventory, inventory.player.level().getEntity(extraData.readVarInt()) instanceof StockEntity found ? found : null,
                StockDefinition.Hold.values()[Math.clamp(extraData.readByte(), 0, StockDefinition.Hold.values().length - 1)]);
    }

    public StockStoreMenu(int containerId, Inventory inventory, @Nullable StockEntity stock, StockDefinition.Hold hold) {
        super(ModMenuTypes.STOCK_STORE.get(), containerId);
        this.stock = stock;
        this.hold = hold;
        addSlot(new Slot(items, SLOT_IN, SLOT_X, SLOT_IN_Y) {
            @Override
            public boolean mayPlace(ItemStack stack) {
                return accepts(hold, stack);
            }

            // What holds FE is drained where it is, so one at a time.
            @Override
            public int getMaxStackSize() {
                return hold == StockDefinition.Hold.BATTERY ? 1 : super.getMaxStackSize();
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

    // The stock whose store this is, or null on a client that hasn't got it; and which store.
    public @Nullable StockEntity stock() {
        return stock;
    }

    public StockDefinition.Hold hold() {
        return hold;
    }

    public Slot inputSlot() {
        return slots.get(SLOT_IN);
    }

    // Whether an item is something a store takes in its top slot: for a tank what fluid is kept in (a bucket, a
    // canister), for a bunker coal, for a battery what holds FE.
    public static boolean accepts(StockDefinition.Hold hold, ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        return switch (hold) {
            case TANK -> ItemAccess.forStack(stack.copyWithCount(1)).getCapability(Capabilities.Fluid.ITEM) != null;
            case BUNKER -> LocomotiveFuel.of(stack) != null;
            case BATTERY -> ItemAccess.forStack(stack.copyWithCount(1)).getCapability(Capabilities.Energy.ITEM) != null;
        };
    }

    // Each tick it's open, on the server: one of what's in the top slot is taken in.
    @Override
    public void broadcastChanges() {
        transfer();
        super.broadcastChanges();
    }

    // A tick of the top slot: one of what's in it is emptied, filled, burnt up or drained, as the store does (see the
    // top). Says whether anything moved. Public for tests.
    public boolean transfer() {
        Vehicle vehicle = stock == null ? null : stock.vehicle();
        StockDefinition definition = stock == null ? null : stock.definition();
        return vehicle != null && definition != null && transfer(vehicle, definition);
    }

    // The same, for a vehicle taken to be of some definition: tests have stock no data pack has.
    public boolean transfer(Vehicle vehicle, StockDefinition definition) {
        ItemStack input = items.getItem(SLOT_IN);
        StockDefinition.Store store = definition.store(hold).orElse(null);
        if (input.isEmpty() || store == null || stock == null || !(stock.level() instanceof ServerLevel level)) {
            return false;
        }
        SoundEvent heard = switch (hold) {
            case TANK -> pour(input, vehicle, definition);
            case BUNKER -> shovel(input, vehicle, store);
            case BATTERY -> drain(input, vehicle, store);
        };
        if (heard == null) {
            return false;
        }
        Trains.get(level).setDirty();
        level.playSound(null, stock.getX(), stock.getY() + 1, stock.getZ(), heard, SoundSource.NEUTRAL, hold == StockDefinition.Hold.BATTERY ? 0.3F : 1.0F, 1.0F);
        return true;
    }

    // Moves fluid between one of the things in the top slot and the tank, and that thing to the bottom slot: emptied into
    // the tank if it holds something the tank takes and has room for, and otherwise filled from the tank. Nothing
    // happens while the bottom slot has no room for what it would become. Says what it sounded like, or null when
    // nothing moved.
    private @Nullable SoundEvent pour(ItemStack input, Vehicle vehicle, StockDefinition definition) {
        StockTank tank = new StockTank(vehicle, definition, () -> {});
        ItemStacksResourceHandler one = new ItemStacksResourceHandler(1);
        one.set(0, ItemResource.of(input), 1);
        ResourceHandler<FluidResource> held = ItemAccess.forHandlerIndexStrict(one, 0).getCapability(Capabilities.Fluid.ITEM);
        if (held == null) {
            return null;
        }
        try (Transaction transaction = Transaction.openRoot()) {
            boolean emptied = ResourceHandlerUtil.move(held, tank, resource -> true, Integer.MAX_VALUE, transaction) > 0;
            if (!emptied && ResourceHandlerUtil.move(tank, held, resource -> true, Integer.MAX_VALUE, transaction) == 0) {
                return null;
            }
            if (!passOn(input, one.getResource(0).toStack(one.getAmountAsInt(0)), transaction)) {
                return null;
            }
            return emptied ? SoundEvents.BUCKET_EMPTY : SoundEvents.BUCKET_FILL;
        }
    }

    // One piece of coal from the top slot into the bunker, if there's room for all of it.
    private @Nullable SoundEvent shovel(ItemStack input, Vehicle vehicle, StockDefinition.Store store) {
        LocomotiveFuel fuel = LocomotiveFuel.of(input);
        if (fuel == null || vehicle.coal() + fuel.kg() > store.capacity() + 1e-6) {
            return null;
        }
        vehicle.setCoal(vehicle.coal() + fuel.kg());
        items.setItem(SLOT_IN, input.copyWithCount(input.getCount() - 1));
        return SoundEvents.GRAVEL_PLACE;
    }

    // What the thing in the top slot will give of its FE goes into the battery, as far as there's room; once it gives no
    // more, having none left, it goes to the bottom slot.
    private @Nullable SoundEvent drain(ItemStack input, Vehicle vehicle, StockDefinition.Store store) {
        ItemStacksResourceHandler one = new ItemStacksResourceHandler(1);
        one.set(0, ItemResource.of(input), 1);
        EnergyHandler held = ItemAccess.forHandlerIndexStrict(one, 0).getCapability(Capabilities.Energy.ITEM);
        if (held == null || input.getCount() != 1) {
            return null;
        }
        int room = (int) Math.min(Integer.MAX_VALUE, Math.floor(store.capacity() - vehicle.energy()));
        try (Transaction transaction = Transaction.openRoot()) {
            int moved = room <= 0 ? 0 : held.extract(room, transaction);
            if (moved > 0) {
                transaction.commit();
                vehicle.setEnergy(vehicle.energy() + moved);
                items.setItem(SLOT_IN, one.getResource(0).toStack(one.getAmountAsInt(0)));
                return SoundEvents.BEACON_POWER_SELECT;
            }
            // Drained: out of the way, without a sound.
            if (held.getAmountAsLong() <= 0 && items.getItem(SLOT_OUT).isEmpty()) {
                items.setItem(SLOT_OUT, input.copy());
                items.setItem(SLOT_IN, ItemStack.EMPTY);
            }
            return null;
        }
    }

    // One of the top slot's things has become result: if the bottom slot has room for that, the transaction is
    // committed, the top slot has one fewer and the bottom slot has it.
    private boolean passOn(ItemStack input, ItemStack result, Transaction transaction) {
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
        return true;
    }

    // Shift-clicked: out of the menu's slots to the player's; from the player's, something the store takes to the top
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
        } else if (accepts(hold, stack)) {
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
        return stock != null && stock.isAlive() && stock.storeReached(player, hold);
    }
}
