/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.terminal.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.terminal.TerminalControllerBlockEntity;
import net.zagdrath.arcforge.railroading.terminal.TerminalControllerMenu;
import net.zagdrath.arcforge.railroading.terminal.TerminalSpot;

// A terminal controller's settings on screen: a button each for its mode (manual or automatic), its job (load or
// unload) and what redstone does (ignored, works while powered, works while unpowered), which go round their choices;
// Start and Stop for a manual run; and under them what it's doing: its lamp's state in its colour, how many spots it
// works and how many cars are at them, and how far along those are.
public class TerminalControllerScreen extends AbstractContainerScreen<TerminalControllerMenu> {
    private static final String PREFIX = "gui." + ArcforgeRailroading.MODID + ".controller.";
    private static final int WIDTH = 176, HEIGHT = 150, BUTTON_X = 8, BUTTON_W = 160, BUTTON_H = 20;
    private static final int PANEL = 0xF0202326, EDGE = 0xFF5FD4C4, TEXT = 0xFFE0E0E0, LABEL = 0xFFA0A0A0;
    private static final int[] LAMPS = {0xFF5FD4C4, 0xFFE8913A, 0xFF2BA066};

    private Button mode, job, redstone, start, stop;

    public TerminalControllerScreen(TerminalControllerMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, WIDTH, HEIGHT);
    }

    @Override
    protected void init() {
        super.init();
        titleLabelX = (imageWidth - font.width(title)) / 2;
        mode = addRenderableWidget(Button.builder(Component.empty(), button -> press(TerminalControllerBlockEntity.BUTTON_MODE))
                .bounds(leftPos + BUTTON_X, topPos + 18, BUTTON_W, BUTTON_H).build());
        job = addRenderableWidget(Button.builder(Component.empty(), button -> press(TerminalControllerBlockEntity.BUTTON_JOB))
                .bounds(leftPos + BUTTON_X, topPos + 41, BUTTON_W, BUTTON_H).build());
        redstone = addRenderableWidget(Button.builder(Component.empty(), button -> press(TerminalControllerBlockEntity.BUTTON_REDSTONE))
                .bounds(leftPos + BUTTON_X, topPos + 64, BUTTON_W, BUTTON_H).build());
        start = addRenderableWidget(Button.builder(Component.translatable(PREFIX + "start"), button -> press(TerminalControllerBlockEntity.BUTTON_START))
                .bounds(leftPos + BUTTON_X, topPos + 87, BUTTON_W / 2 - 2, BUTTON_H).build());
        stop = addRenderableWidget(Button.builder(Component.translatable(PREFIX + "stop"), button -> press(TerminalControllerBlockEntity.BUTTON_STOP))
                .bounds(leftPos + BUTTON_X + BUTTON_W / 2 + 2, topPos + 87, BUTTON_W / 2 - 2, BUTTON_H).build());
        refresh();
    }

    private void press(int button) {
        if (minecraft != null && minecraft.gameMode != null) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, button);
        }
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        refresh();
    }

    // The buttons say what's set now.
    private void refresh() {
        if (mode == null) {
            return;
        }
        boolean manual = menu.get(TerminalControllerBlockEntity.DATA_MODE) == TerminalControllerBlockEntity.MANUAL;
        mode.setMessage(Component.translatable(PREFIX + "mode", Component.translatable(PREFIX + (manual ? "manual" : "automatic"))));
        job.setMessage(Component.translatable(PREFIX + "job",
                Component.translatable(PREFIX + (menu.get(TerminalControllerBlockEntity.DATA_JOB) == TerminalSpot.LOAD ? "load" : "unload"))));
        String[] ways = {"ignored", "powered", "unpowered"};
        redstone.setMessage(Component.translatable(PREFIX + "redstone",
                Component.translatable(PREFIX + "redstone." + ways[Math.clamp(menu.get(TerminalControllerBlockEntity.DATA_REDSTONE), 0, 2)])));
        start.active = manual && menu.get(TerminalControllerBlockEntity.DATA_RUNNING) == 0;
        stop.active = manual ? menu.get(TerminalControllerBlockEntity.DATA_RUNNING) != 0 || menu.get(TerminalControllerBlockEntity.DATA_LAMP) != 0
                : menu.get(TerminalControllerBlockEntity.DATA_LAMP) == TerminalControllerBlockEntity.BUSY;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        graphics.fill(leftPos, topPos, leftPos + imageWidth, topPos + imageHeight, EDGE);
        graphics.fill(leftPos + 1, topPos + 1, leftPos + imageWidth - 1, topPos + imageHeight - 1, PANEL);
    }

    @Override
    protected void extractLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        graphics.text(font, title, titleLabelX, titleLabelY, TEXT, false);
        int lamp = Math.clamp(menu.get(TerminalControllerBlockEntity.DATA_LAMP), 0, 2);
        String[] states = {"idle", "busy", "done"};
        Component status = menu.get(TerminalControllerBlockEntity.DATA_ALLOWED) == 0 ? Component.translatable(PREFIX + "held")
                : Component.translatable(PREFIX + "state." + states[lamp]);
        graphics.fill(BUTTON_X, 114, BUTTON_X + 7, 121, LAMPS[lamp]);
        graphics.text(font, status, BUTTON_X + 11, 114, TEXT, false);
        int spots = menu.get(TerminalControllerBlockEntity.DATA_SPOTS), cars = menu.get(TerminalControllerBlockEntity.DATA_CARS);
        Component line = spots == 0 ? Component.translatable(PREFIX + "no_spots")
                : cars == 0 ? Component.translatable(PREFIX + "spots", spots)
                : Component.translatable(PREFIX + "cars", spots, cars, menu.get(TerminalControllerBlockEntity.DATA_PROGRESS));
        graphics.text(font, line, BUTTON_X, 128, LABEL, false);
    }
}
