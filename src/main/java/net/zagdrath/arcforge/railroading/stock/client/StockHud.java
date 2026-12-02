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
import net.zagdrath.arcforge.railroading.train.Vehicle;
import org.jspecify.annotations.Nullable;

// What a driver sees of their locomotive: a line above the hotbar with the throttle's notch, the reverser, the brake's
// notch and the speed, on a strip of the chat's own see-through black; and after them why its engine isn't running,
// when it isn't: what it's out of (fuel, water, coal, power), or that it's off, or being started. For a couple of seconds after the couple key or
// the switch key is pressed it says what that did instead. And what anyone sees who is looking at a part of a stock
// they can work (StockTargets), on a strip of the same kind half way between the crosshair and the hotbar: the part's
// name, and under it what working it does; and for a handle on the control stand, between the two, its places in a row
// with the one it's in picked out.
public final class StockHud {
    private static final String PREFIX = "message." + ArcforgeRailroading.MODID + ".stock.";
    // The line's top, above the bottom of the screen: clear of the hotbar, the bars over it, and the action bar's text.
    private static final int FROM_BOTTOM = 88;
    // How high the hotbar stands from the bottom of the screen.
    private static final int HOTBAR = 22;
    // The strip's margin round the text, across and up and down, and the gap between two strips.
    private static final int PAD_X = 5, PAD_Y = 3, GAP = 2;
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
        if (minecraft.player == null) {
            return;
        }
        int bottom = graphics.guiHeight() - FROM_BOTTOM + minecraft.font.lineHeight;
        Component controls = controls(minecraft);
        if (controls != null) {
            bottom = strip(graphics, minecraft, bottom, controls) - GAP;
        }
        StockTargets.Target target = StockTargets.aimed();
        if (target != null) {
            // Its lines' middle is half way from the crosshair to the hotbar's top: nearer the crosshair when the
            // driver's line would be in the way.
            Component[] lines = target.state() == null ? new Component[] {target.name(), target.action()}
                    : new Component[] {target.name(), target.state(), target.action()};
            int height = lines.length * minecraft.font.lineHeight + lines.length - 1;
            int middle = (graphics.guiHeight() / 2 + graphics.guiHeight() - HOTBAR) / 2;
            strip(graphics, minecraft, Math.min(middle + height / 2, bottom), lines);
        }
    }

    // The driver's line, or null for someone who isn't driving.
    private static @Nullable Component controls(Minecraft minecraft) {
        if (!(minecraft.player.getVehicle() instanceof LocomotiveEntity locomotive)) {
            driven = -1;
            return null;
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
        if (time >= noticeUntil) {
            Component controls = Component.translatable(PREFIX + "controls", locomotive.throttle(),
                    Component.translatable(PREFIX + (locomotive.reverser() > 0 ? "forward" : locomotive.reverser() < 0 ? "reverse" : "neutral")),
                    locomotive.brake(), locomotive.speedKmh());
            String out = locomotive.outOf();
            String why = out != null ? "out." + out : locomotive.engine() == Vehicle.ENGINE_OFF ? "engine.off"
                    : locomotive.engine() == Vehicle.ENGINE_STARTING ? "engine.starting" : null;
            return why == null ? controls : Component.translatable(PREFIX + "controls_out", controls, Component.translatable(PREFIX + why));
        }
        int code = locomotive.noticeCode();
        if (code >= LocomotiveEntity.NOTICE_SWITCH) {
            return Component.translatable(PREFIX + "switch", locomotive.noticeDistance(), TrackMessages.message("route."
                    + LocomotiveEntity.SWITCH_ROUTES.get(Math.min(code - LocomotiveEntity.NOTICE_SWITCH, LocomotiveEntity.SWITCH_ROUTES.size() - 1))));
        }
        return Component.translatable(PREFIX + switch (code) {
            case LocomotiveEntity.NOTICE_COUPLED -> "coupled";
            case LocomotiveEntity.NOTICE_UNCOUPLED -> "uncoupled";
            case LocomotiveEntity.NOTICE_NO_SWITCH -> "no_switch";
            case LocomotiveEntity.NOTICE_SWITCH_REFUSED -> "switch_refused";
            default -> "nothing_to_couple";
        });
    }

    // Lines of text, each in the middle of the screen, on one strip whose last line's foot is at bottom. Says where the
    // strip's top is.
    private static int strip(GuiGraphicsExtractor graphics, Minecraft minecraft, int bottom, Component... lines) {
        Font font = minecraft.font;
        int width = 0;
        for (Component line : lines) {
            width = Math.max(width, font.width(line));
        }
        int top = bottom - lines.length * font.lineHeight - (lines.length - 1);
        int left = (graphics.guiWidth() - width) / 2;
        graphics.fill(left - PAD_X, top - PAD_Y, left + width + PAD_X, bottom + PAD_Y - 1, ARGB.black(minecraft.options.textBackgroundOpacity().get().floatValue()));
        for (int i = 0; i < lines.length; i++) {
            graphics.text(font, lines[i], (graphics.guiWidth() - font.width(lines[i])) / 2, top + i * (font.lineHeight + 1), -1, true);
        }
        return top - PAD_Y;
    }
}
