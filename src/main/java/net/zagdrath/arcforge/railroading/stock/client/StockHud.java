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
import net.zagdrath.arcforge.railroading.track.TrackMessages;

// What a driver sees of their locomotive: a line above the hotbar with the throttle's notch, the reverser, the brake's
// notch and the speed, on a strip of the chat's own see-through black. For a couple of seconds after the couple key or
// the switch key is pressed it says what that did instead.
public final class StockHud {
    private static final String PREFIX = "message." + ArcforgeRailroading.MODID + ".stock.";
    // The line's top, above the bottom of the screen: clear of the hotbar, the bars over it, and the action bar's text.
    private static final int FROM_BOTTOM = 88;
    // The strip's margin round the text, across and up and down.
    private static final int PAD_X = 5, PAD_Y = 3;
    // How long what a key did is shown, in ticks.
    private static final int NOTICE_TICKS = 40;

    // The locomotive being driven, the notice last seen from it, and when a new one stops being shown.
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
        int notice = locomotive.notice();
        if (driven != locomotive.getId()) {
            // Just got in: what its keys did before is old news.
            driven = locomotive.getId();
            noticeUntil = 0;
        } else if (notice != noticeSeen) {
            noticeUntil = time + NOTICE_TICKS;
        }
        noticeSeen = notice;

        int code = locomotive.noticeCode();
        Component text = time >= noticeUntil ? null : code >= LocomotiveEntity.NOTICE_SWITCH
                ? Component.translatable(PREFIX + "switch", locomotive.noticeDistance(), TrackMessages.message("route."
                        + LocomotiveEntity.SWITCH_ROUTES.get(Math.min(code - LocomotiveEntity.NOTICE_SWITCH, LocomotiveEntity.SWITCH_ROUTES.size() - 1))))
                : Component.translatable(PREFIX + switch (code) {
                    case LocomotiveEntity.NOTICE_COUPLED -> "coupled";
                    case LocomotiveEntity.NOTICE_UNCOUPLED -> "uncoupled";
                    case LocomotiveEntity.NOTICE_NO_SWITCH -> "no_switch";
                    case LocomotiveEntity.NOTICE_SWITCH_REFUSED -> "switch_refused";
                    default -> "nothing_to_couple";
                });
        text = text != null ? text : Component.translatable(PREFIX + "controls", locomotive.throttle(),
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
