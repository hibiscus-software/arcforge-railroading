/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.neoforge.fluids.FluidStack;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.stock.FuelTankMenu;
import net.zagdrath.arcforge.railroading.stock.LocomotiveEntity;
import net.zagdrath.arcforge.railroading.stock.StockDefinition;

// A locomotive's fuel tank on screen: Arcforge's Fluid Tank screen without its side tabs. It's drawn with Arcforge's own
// background and sprites (Arcforge is always there: the mod needs it), laid out as that screen is: the two slots, the
// gauge filling with the fuel, and beside it what the fuel is and how much of how much. A tank this small is read in mB,
// not buckets. Pointing at the gauge says the same, and what the engine is doing with it: how fast it's burning it and
// what its generator is giving.
public class FuelTankScreen extends AbstractContainerScreen<FuelTankMenu> {
    private static final String ARCFORGE = "arcforge";
    private static final Identifier BACKGROUND = Identifier.fromNamespaceAndPath(ARCFORGE, "textures/gui/container/fluid_tank.png");
    private static final Identifier GAUGE = sprite("gauge"), FALLBACK = sprite("fluid_fallback"), GHOST_BUCKET = sprite("ghost_bucket");
    private static final String PREFIX = "gui." + ArcforgeRailroading.MODID + ".tank.";
    // Arcforge's layout (its layout.json -> fluid_tank) and its screens' colours.
    private static final int GAUGE_X = 63, GAUGE_Y = 17, GAUGE_W = 36, GAUGE_H = 54;
    private static final int TEXT_X = 111, TEXT_MAX_WIDTH = 54;
    private static final int FLUID_Y = 21, STORED_LABEL_Y = 35, AMOUNT_Y = 45, CAPACITY_Y = 57;
    private static final int TEXT = 0xFFE0E0E0, LABEL = 0xFFA0A0A0, WHITE = 0xFFFFFFFF, EMPTY = 0xFF707070;

    public FuelTankScreen(FuelTankMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
    }

    private static Identifier sprite(String name) {
        return Identifier.fromNamespaceAndPath(ARCFORGE, "container/fluid_tank/" + name);
    }

    @Override
    protected void init() {
        super.init();
        titleLabelX = (imageWidth - font.width(title)) / 2;
    }

    // What's in the tank, and how much it holds, as the locomotive's entity has them.
    private FluidStack fuel() {
        LocomotiveEntity locomotive = menu.locomotive();
        return locomotive == null ? FluidStack.EMPTY : locomotive.fuel();
    }

    private int capacity() {
        LocomotiveEntity locomotive = menu.locomotive();
        StockDefinition.Tank tank = locomotive == null ? null : locomotive.tank();
        return tank == null ? 0 : tank.capacity();
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        graphics.blit(RenderPipelines.GUI_TEXTURED, BACKGROUND, leftPos, topPos, 0.0F, 0.0F, imageWidth, imageHeight, 256, 256);
        FluidStack fuel = fuel();
        int capacity = capacity();
        int fill = capacity <= 0 ? 0 : (int) Math.min(GAUGE_H, Math.round((double) fuel.getAmount() * GAUGE_H / capacity));
        // A tank with anything in it shows it.
        fill = fuel.isEmpty() ? 0 : Math.max(fill, 1);
        int left = leftPos + GAUGE_X, bottom = topPos + GAUGE_Y + GAUGE_H;
        if (fill > 0) {
            drawFluid(graphics, fuel, fill, left, bottom);
        }
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, GAUGE, left, topPos + GAUGE_Y, GAUGE_W, GAUGE_H);
        if (!menu.inputSlot().hasItem()) {
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, GHOST_BUCKET, leftPos + menu.inputSlot().x, topPos + menu.inputSlot().y, 16, 16);
        }
    }

    // The bottom fill px of the gauge: the fluid's still texture, tinted and tiled in 16 px steps and clipped to the
    // fill, or Arcforge's stand-in for a fluid with no model.
    private static void drawFluid(GuiGraphicsExtractor graphics, FluidStack fluid, int fill, int left, int bottom) {
        TextureAtlasSprite still = null;
        int tint = -1;
        try {
            var model = Minecraft.getInstance().getModelManager().getFluidStateModelSet().get(fluid.getFluid().defaultFluidState());
            still = model.stillMaterial().sprite();
            tint = (model.fluidTintSource() != null ? model.fluidTintSource().colorAsStack(fluid) : -1) | 0xFF000000;
        } catch (RuntimeException e) {
            // Drawn with the stand-in.
        }
        if (still == null) {
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, FALLBACK, GAUGE_W, GAUGE_H, 0, GAUGE_H - fill, left, bottom - fill, GAUGE_W, fill);
            return;
        }
        graphics.enableScissor(left, bottom - fill, left + GAUGE_W, bottom);
        for (int tileY = bottom - 16; tileY > bottom - fill - 16; tileY -= 16) {
            for (int tileX = left; tileX < left + GAUGE_W; tileX += 16) {
                graphics.blitSprite(RenderPipelines.GUI_TEXTURED, still, tileX, tileY, 16, 16, tint);
            }
        }
        graphics.disableScissor();
    }

    @Override
    protected void extractLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        graphics.text(font, title, titleLabelX, titleLabelY, TEXT, false);
        graphics.text(font, playerInventoryTitle, inventoryLabelX, inventoryLabelY, LABEL, false);
        FluidStack fuel = fuel();
        if (fuel.isEmpty()) {
            graphics.text(font, Component.translatable(PREFIX + "empty"), TEXT_X, FLUID_Y, EMPTY, false);
        } else {
            String name = fuel.getHoverName().getString();
            if (font.width(name) > TEXT_MAX_WIDTH) {
                name = font.plainSubstrByWidth(name, TEXT_MAX_WIDTH - font.width("…")) + "…";
            }
            graphics.text(font, name, TEXT_X, FLUID_Y, TEXT, false);
        }
        graphics.text(font, Component.translatable(PREFIX + "stored"), TEXT_X, STORED_LABEL_Y, LABEL, false);
        graphics.text(font, Component.translatable(PREFIX + "amount", grouped(fuel.getAmount())), TEXT_X, AMOUNT_Y, WHITE, false);
        graphics.text(font, Component.translatable(PREFIX + "capacity", grouped(capacity())), TEXT_X, CAPACITY_Y, LABEL, false);
    }

    @Override
    protected void extractTooltip(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        super.extractTooltip(graphics, mouseX, mouseY);
        if (!isHovering(GAUGE_X, GAUGE_Y, GAUGE_W, GAUGE_H, mouseX, mouseY)) {
            return;
        }
        FluidStack fuel = fuel();
        LocomotiveEntity locomotive = menu.locomotive();
        List<Component> lines = new ArrayList<>();
        lines.add(fuel.isEmpty() ? Component.translatable(PREFIX + "empty") : fuel.getHoverName());
        lines.add(Component.translatable(PREFIX + "contents", grouped(fuel.getAmount()), grouped(capacity())).withStyle(ChatFormatting.GRAY));
        if (locomotive != null && locomotive.burning() > 0) {
            lines.add(Component.translatable(PREFIX + "burning", grouped(locomotive.burning())).withStyle(ChatFormatting.GRAY));
            lines.add(Component.translatable(PREFIX + "generating", grouped(locomotive.outputKw())).withStyle(ChatFormatting.GRAY));
        } else {
            lines.add(Component.translatable(PREFIX + "shut_down").withStyle(ChatFormatting.DARK_GRAY));
        }
        graphics.setComponentTooltipForNextFrame(font, lines, mouseX, mouseY);
    }

    private static String grouped(int value) {
        return String.format(Locale.ROOT, "%,d", value);
    }
}
