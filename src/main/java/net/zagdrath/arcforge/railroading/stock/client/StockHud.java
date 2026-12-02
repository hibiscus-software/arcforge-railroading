/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock.client;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.ARGB;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.stock.LocomotiveEntity;

// What a driver sees of their locomotive: a line above the hotbar with the throttle's notch, the reverser, the brake's
// notch and the speed, on a strip of the chat's own see-through black. For a couple of seconds after the coupler is
// worked it says what the coupler did instead.
public final class StockHud {
    private static final String PREFIX = "message." + ArcforgeRailroading.MODID + ".stock.";
    // The line's top, above the bottom of the screen: clear of the hotbar, the bars over it, and the action bar's text.
    private static final int FROM_BOTTOM = 88;
    // The strip's margin round the text, across and up and down.
    private static final int PAD_X = 5, PAD_Y = 3;
    // How long what the coupler did is shown, in ticks.
    private static final int NOTICE_TICKS = 40;

    // The locomotive being driven, the coupler notice last seen from it, and when a new one stops being shown.
    private static int driven = -1, noticeSeen;
    private static long noticeUntil;

    private StockHud() {}

    public static void register(RegisterGuiLayersEvent event) {
        event.registerAbove(VanillaGuiLayers.OVERLAY_MESSAGE, ArcforgeRailroading.id("stock_controls"), StockHud::render);
    }

    private static void render(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || !(minecraft.player.getVehicle() instanceof LocomotiveEntity locomotive)) {
            driven = -1;
            return;
        }
        long time = locomotive.level().getGameTime();
        int notice = locomotive.couplerNotice();
        if (driven != locomotive.getId()) {
            // Just got in: what its coupler did before is old news.
            driven = locomotive.getId();
            noticeUntil = 0;
        } else if (notice != noticeSeen) {
            noticeUntil = time + NOTICE_TICKS;
        }
        noticeSeen = notice;

        Component text = time < noticeUntil ? Component.translatable(PREFIX + switch (notice & 3) {
            case 1 -> "coupled";
            case 2 -> "uncoupled";
            default -> "nothing_to_couple";
        }) : Component.translatable(PREFIX + "controls", locomotive.throttle(),
                Component.translatable(PREFIX + (locomotive.reverser() > 0 ? "forward" : locomotive.reverser() < 0 ? "reverse" : "neutral")),
                locomotive.brake(), locomotive.speedKmh());
        Font font = minecraft.font;
        int width = font.width(text);
        int x = (graphics.guiWidth() - width) / 2, y = graphics.guiHeight() - FROM_BOTTOM;
        graphics.fill(x - PAD_X, y - PAD_Y, x + width + PAD_X, y + font.lineHeight + PAD_Y - 1,
                ARGB.black(minecraft.options.textBackgroundOpacity().get().floatValue()));
        graphics.text(font, text, x, y, -1, true);
    }
}
