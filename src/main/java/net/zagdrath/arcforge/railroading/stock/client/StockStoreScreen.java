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
import net.zagdrath.arcforge.railroading.stock.LocomotiveEntity;
import net.zagdrath.arcforge.railroading.stock.StockDefinition;
import net.zagdrath.arcforge.railroading.stock.StockEntity;
import net.zagdrath.arcforge.railroading.stock.StockStoreMenu;

// One of a stock's stores on screen: Arcforge's Fluid Tank screen without its side tabs. It's drawn with Arcforge's own
// background and sprites (Arcforge is always there: the mod needs it), laid out as that screen is: the two slots, the
// gauge filling with what's held, and beside it what that is and how much of how much: a tank's fluid in mB, a bunker's
// coal in kg, a battery's charge in FE. Pointing at the gauge says the same in full, and for a locomotive what its
// engine is doing with it.
public class StockStoreScreen extends AbstractContainerScreen<StockStoreMenu> {
    private static final String ARCFORGE = "arcforge";
    private static final Identifier BACKGROUND = Identifier.fromNamespaceAndPath(ARCFORGE, "textures/gui/container/fluid_tank.png");
    private static final Identifier GAUGE = sprite("gauge"), FALLBACK = sprite("fluid_fallback"), GHOST_BUCKET = sprite("ghost_bucket");
    private static final String PREFIX = "gui." + ArcforgeRailroading.MODID + ".store.";
    // Arcforge's layout (its layout.json -> fluid_tank) and its screens' colours.
    private static final int GAUGE_X = 63, GAUGE_Y = 17, GAUGE_W = 36, GAUGE_H = 54;
    private static final int TEXT_X = 111, TEXT_MAX_WIDTH = 57;
    private static final int FLUID_Y = 21, STORED_LABEL_Y = 35, AMOUNT_Y = 45, CAPACITY_Y = 57;
    private static final int TEXT = 0xFFE0E0E0, LABEL = 0xFFA0A0A0, WHITE = 0xFFFFFFFF, EMPTY = 0xFF707070;
    // What a bunker's gauge and a battery's fill with: coal's black, and Arcforge's accent.
    private static final int COAL = 0xFF1E1E22, CHARGE = 0xFF5FD4C4;

    public StockStoreScreen(StockStoreMenu menu, Inventory inventory, Component title) {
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

    // How much the store holds and how much it can, as the stock's entity has them; and for a tank, of what.
    private int stored() {
        StockEntity stock = menu.stock();
        return stock == null ? 0 : stock.stored(menu.hold());
    }

    private int capacity() {
        StockEntity stock = menu.stock();
        StockDefinition.Store store = stock == null ? null : stock.store(menu.hold());
        return store == null ? 0 : store.capacity();
    }

    private FluidStack fluid() {
        StockEntity stock = menu.stock();
        return stock == null ? FluidStack.EMPTY : stock.tankFluid();
    }

    // The store's unit, as the language file's key has it: mb, kg or fe.
    private String unit() {
        return switch (menu.hold()) {
            case TANK -> "mb";
            case BUNKER -> "kg";
            case BATTERY -> "fe";
        };
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        graphics.blit(RenderPipelines.GUI_TEXTURED, BACKGROUND, leftPos, topPos, 0.0F, 0.0F, imageWidth, imageHeight, 256, 256);
        int stored = stored(), capacity = capacity();
        int fill = capacity <= 0 ? 0 : (int) Math.min(GAUGE_H, Math.round((double) stored * GAUGE_H / capacity));
        // A store with anything in it shows it.
        fill = stored <= 0 ? 0 : Math.max(fill, 1);
        int left = leftPos + GAUGE_X, bottom = topPos + GAUGE_Y + GAUGE_H;
        if (fill > 0) {
            switch (menu.hold()) {
                case TANK -> drawFluid(graphics, fluid(), fill, left, bottom);
                case BUNKER -> graphics.fill(left, bottom - fill, left + GAUGE_W, bottom, COAL);
                case BATTERY -> graphics.fill(left, bottom - fill, left + GAUGE_W, bottom, CHARGE);
            }
        }
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, GAUGE, left, topPos + GAUGE_Y, GAUGE_W, GAUGE_H);
        if (menu.hold() == StockDefinition.Hold.TANK && !menu.inputSlot().hasItem()) {
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, GHOST_BUCKET, leftPos + menu.inputSlot().x, topPos + menu.inputSlot().y, 16, 16);
        }
    }

    // The bottom fill px of the gauge: the fluid's still texture, tinted and tiled in 16 px steps and clipped to the
    // fill, or Arcforge's stand-in for a fluid with no model.
    private static void drawFluid(GuiGraphicsExtractor graphics, FluidStack fluid, int fill, int left, int bottom) {
        if (fluid.isEmpty()) {
            return;
        }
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

    // What's held, by name: a tank's fluid, or what a bunker or a battery always holds. Null for an empty tank.
    private Component held() {
        return switch (menu.hold()) {
            case TANK -> fluid().isEmpty() ? null : fluid().getHoverName();
            case BUNKER -> Component.translatable(PREFIX + "coal");
            case BATTERY -> Component.translatable(PREFIX + "energy");
        };
    }

    @Override
    protected void extractLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        graphics.text(font, title, titleLabelX, titleLabelY, TEXT, false);
        graphics.text(font, playerInventoryTitle, inventoryLabelX, inventoryLabelY, LABEL, false);
        Component held = held();
        if (held == null) {
            graphics.text(font, Component.translatable(PREFIX + "empty"), TEXT_X, FLUID_Y, EMPTY, false);
        } else {
            String name = held.getString();
            if (font.width(name) > TEXT_MAX_WIDTH) {
                name = font.plainSubstrByWidth(name, TEXT_MAX_WIDTH - font.width("…")) + "…";
            }
            graphics.text(font, name, TEXT_X, FLUID_Y, TEXT, false);
        }
        graphics.text(font, Component.translatable(PREFIX + "stored"), TEXT_X, STORED_LABEL_Y, LABEL, false);
        graphics.text(font, fitted(PREFIX + "amount." + unit(), stored()), TEXT_X, AMOUNT_Y, WHITE, false);
        graphics.text(font, fitted(PREFIX + "capacity." + unit(), capacity()), TEXT_X, CAPACITY_Y, LABEL, false);
    }

    // An amount in a line of the panel: in full if that fits it, and otherwise shortened (87k, 1.2M).
    private Component fitted(String key, int value) {
        Component full = Component.translatable(key, grouped(value));
        return font.width(full) <= TEXT_MAX_WIDTH ? full : Component.translatable(key, compact(value));
    }

    @Override
    protected void extractTooltip(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        super.extractTooltip(graphics, mouseX, mouseY);
        if (!isHovering(GAUGE_X, GAUGE_Y, GAUGE_W, GAUGE_H, mouseX, mouseY)) {
            return;
        }
        Component held = held();
        List<Component> lines = new ArrayList<>();
        lines.add(held == null ? Component.translatable(PREFIX + "empty") : held);
        lines.add(Component.translatable(PREFIX + "contents." + unit(), grouped(stored()), grouped(capacity())).withStyle(ChatFormatting.GRAY));
        engine(lines);
        graphics.setComponentTooltipForNextFrame(font, lines, mouseX, mouseY);
    }

    // What a locomotive's engine is doing with the store, if it's the engine's: how fast it's using it up and the power
    // it's giving for that, or that it's shut down. A tank that's a load has nothing to say.
    private void engine(List<Component> lines) {
        StockDefinition definition = menu.stock() == null ? null : menu.stock().definition();
        StockDefinition.Engine engine = definition == null || definition.tank().isPresent() ? null : definition.engine().orElse(null);
        if (engine == null || !(menu.stock() instanceof LocomotiveEntity locomotive)) {
            return;
        }
        String kind = engine.diesel().isPresent() ? "diesel" : engine.steam().isPresent() ? "steam" : "electric";
        int rate = menu.hold() == StockDefinition.Hold.TANK ? locomotive.using() : menu.hold() == StockDefinition.Hold.BUNKER ? locomotive.firing() : 0;
        if (rate <= 0 && locomotive.outputKw() <= 0) {
            lines.add(Component.translatable(PREFIX + "shut_down").withStyle(ChatFormatting.DARK_GRAY));
            return;
        }
        if (menu.hold() != StockDefinition.Hold.BATTERY) {
            lines.add(Component.translatable(PREFIX + "rate." + kind + "." + unit(), grouped(rate)).withStyle(ChatFormatting.GRAY));
        }
        lines.add(Component.translatable(PREFIX + "power." + kind, grouped(locomotive.outputKw())).withStyle(ChatFormatting.GRAY));
    }

    private static String grouped(int value) {
        return String.format(Locale.ROOT, "%,d", value);
    }

    // "950", "87k", "1.2M", "1.5G": one decimal place below ten of a unit, rounded down so nearly full never reads full.
    private static String compact(int value) {
        if (value < 1_000) {
            return Integer.toString(value);
        }
        double scaled = value;
        String unit = "";
        for (String next : new String[] {"k", "M", "G"}) {
            scaled /= 1_000;
            unit = next;
            if (scaled < 1_000) {
                break;
            }
        }
        return (scaled < 10 ? String.format(Locale.ROOT, "%.1f", Math.floor(scaled * 10) / 10) : String.format(Locale.ROOT, "%.0f", Math.floor(scaled))) + unit;
    }
}
