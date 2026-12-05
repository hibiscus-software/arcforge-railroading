/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.zagdrath.arcforge.railroading.stock.StockCargoMenu;

// A wagon's cargo on screen: a big chest, its slots in rows over the player's inventory. It's as big as its slots make
// it, so it has no picture of its own: its panel and its slots are drawn in the colours of Arcforge's Crate, whose
// screen it is with more slots.
public class StockCargoScreen extends AbstractContainerScreen<StockCargoMenu> {
    // The panel: its outline, its face, the light along its top and left and the shade along its bottom and right.
    private static final int OUTLINE = 0xFF000000, FACE = 0xFF313131, LIGHT = 0xFF505050, SHADE = 0xFF1A1A1A;
    // A slot: its floor, the dark along its top and left and the light along its bottom and right.
    private static final int SLOT_FLOOR = 0xFF1F1F1F, SLOT_DARK = 0xFF0E0E0E, SLOT_LIGHT = 0xFF5C5C5C;
    private static final int TEXT = 0xFFE0E0E0, LABEL = 0xFFA0A0A0;

    public StockCargoScreen(StockCargoMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, menu.width(), menu.height());
        inventoryLabelX = menu.inventoryX();
        inventoryLabelY = menu.inventoryY() - 12;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        int x = leftPos, y = topPos, w = imageWidth, h = imageHeight;
        // The outline, with its corners cut, and the face inside it.
        graphics.fill(x + 2, y, x + w - 2, y + h, OUTLINE);
        graphics.fill(x, y + 2, x + w, y + h - 2, OUTLINE);
        graphics.fill(x + 1, y + 1, x + w - 1, y + h - 1, FACE);
        graphics.fill(x + 2, y + 1, x + w - 3, y + 2, LIGHT);
        graphics.fill(x + 1, y + 2, x + w - 3, y + 3, LIGHT);
        graphics.fill(x + 1, y + 3, x + 3, y + h - 3, LIGHT);
        graphics.fill(x + w - 3, y + 3, x + w - 1, y + h - 2, SHADE);
        graphics.fill(x + 3, y + h - 3, x + w - 1, y + h - 1, SHADE);
        for (int corner = 0; corner < 4; corner++) {
            int cornerX = (corner & 1) == 0 ? x + 1 : x + w - 2, cornerY = (corner & 2) == 0 ? y + 1 : y + h - 2;
            graphics.fill(cornerX, cornerY, cornerX + 1, cornerY + 1, OUTLINE);
        }
        for (Slot slot : menu.slots) {
            int left = x + slot.x - 1, top = y + slot.y - 1, size = StockCargoMenu.SLOT;
            graphics.fill(left, top, left + size, top + size, SLOT_FLOOR);
            graphics.fill(left, top, left + size - 1, top + 1, SLOT_DARK);
            graphics.fill(left, top + 1, left + 1, top + size - 1, SLOT_DARK);
            graphics.fill(left + 1, top + size - 1, left + size, top + size, SLOT_LIGHT);
            graphics.fill(left + size - 1, top + 1, left + size, top + size - 1, SLOT_LIGHT);
        }
    }

    @Override
    protected void extractLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        graphics.text(font, title, titleLabelX, titleLabelY, TEXT, false);
        graphics.text(font, playerInventoryTitle, inventoryLabelX, inventoryLabelY, LABEL, false);
    }
}
