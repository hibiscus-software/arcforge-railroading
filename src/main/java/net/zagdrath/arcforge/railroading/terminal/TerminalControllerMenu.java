/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.terminal;

import org.jspecify.annotations.Nullable;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.item.ItemStack;
import net.zagdrath.arcforge.railroading.registry.ModBlocks;
import net.zagdrath.arcforge.railroading.registry.ModMenuTypes;

// A terminal controller's settings, opened: no slots, only its buttons (TerminalControllerBlockEntity's BUTTON_*) and
// what it's doing (its DATA_*).
public class TerminalControllerMenu extends AbstractContainerMenu {
    private final ContainerData data;
    private final @Nullable TerminalControllerBlockEntity controller;
    private final ContainerLevelAccess access;

    // A client's: what it shows comes from the server.
    public TerminalControllerMenu(int containerId, Inventory inventory) {
        this(containerId, inventory, new SimpleContainerData(TerminalControllerBlockEntity.DATA_COUNT), null, ContainerLevelAccess.NULL);
    }

    public TerminalControllerMenu(int containerId, Inventory inventory, ContainerData data, @Nullable TerminalControllerBlockEntity controller,
            ContainerLevelAccess access) {
        super(ModMenuTypes.TERMINAL_CONTROLLER.get(), containerId);
        this.data = data;
        this.controller = controller;
        this.access = access;
        addDataSlots(data);
    }

    public int get(int index) {
        return data.get(index);
    }

    @Override
    public boolean clickMenuButton(Player player, int id) {
        if (controller == null || id < TerminalControllerBlockEntity.BUTTON_MODE || id > TerminalControllerBlockEntity.BUTTON_STOP) {
            return false;
        }
        controller.press(id);
        return true;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player) {
        return stillValid(access, player, ModBlocks.TERMINAL_CONTROLLER.get());
    }
}
