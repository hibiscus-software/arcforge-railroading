/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock.client;

import java.util.ArrayList;
import java.util.List;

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
import net.zagdrath.arcforge.railroading.stock.StockDefinition;
import net.zagdrath.arcforge.railroading.track.TrackMessages;
import net.zagdrath.arcforge.railroading.train.Vehicle;
import org.jspecify.annotations.Nullable;

// What a driver sees of their locomotive: a panel in the bottom right corner of the screen, on a ground of the chat's
// own see-through black (DriverPanel has where everything on it goes).
// - Two ladders of rungs, a rung to a notch: the throttle's, green, and the dynamic brake's, amber. Each is lit from
//   the bottom up to the notch it's in, the rest dim, with that notch's number under it.
// - Beside them a gauge for each thing its engine runs on: a diesel's fuel, a steam engine's water and coal, an
//   electric one's charge. Each is filled from the bottom as far as its store is full, with how full that is in a
//   hundred under it, and turns red when it's down to a tenth.
// - Beside those the reverser's three places, forward, neutral and reverse, one above another, the one it's in boxed.
// - Under those the speed, in km/h, its number twice the size of the other words.
// - Under the ladders two markers, the horn's and the bell's, lit while the one sounds and the other rings.
// - Along the foot, a lamp and a word for the engine: grey and off, amber and being started, green and running, or red
//   and what it's out of (fuel, water, coal, power).
// For a couple of seconds after the couple key or the switch key is pressed, a line above the hotbar, on a strip of
// the same ground, says what that did. And what anyone sees who is looking at a part of a stock they can work
// (StockTargets), on a strip of the same kind half way between the crosshair and the hotbar: the part's name, and
// under it what working it does; and for a handle on the control stand, between the two, its places in a row with the
// one it's in picked out.
public final class StockHud {
    private static final String PREFIX = "message." + ArcforgeRailroading.MODID + ".stock.";
    // The notice's top, above the bottom of the screen: clear of the hotbar, the bars over it, and the action bar's
    // text.
    private static final int FROM_BOTTOM = 88;
    // How high the hotbar stands from the bottom of the screen.
    private static final int HOTBAR = 22;
    // The strip's margin round the text, across and up and down, and the gap between two strips.
    private static final int PAD_X = 5, PAD_Y = 3, GAP = 2;
    // How long what a key did is shown, in ticks.
    private static final int NOTICE_TICKS = 40;
    // The panel's colours. Its words: the ones that say something, the speed's unit, and the ones that aren't lit.
    private static final int WHITE = 0xFFFFFFFF, GREY = 0xFFA8A8A8, DIM = 0xFF686868;
    // The throttle's rungs, lit and not, and the dynamic brake's.
    private static final int THROTTLE = 0xFF55E065, THROTTLE_DIM = 0xFF1C3B20, BRAKE = 0xFFFFB02E, BRAKE_DIM = 0xFF45310F;
    // The engine's lamp: off, being started, running, and out of what it runs on.
    private static final int LAMP_OFF = 0xFF707070, LAMP_STARTING = 0xFFFFB02E, LAMP_RUNNING = 0xFF55E065, LAMP_OUT = 0xFFFF5555;
    // The gauges: what each is filled with, the ground it's filled on, and what one that's low is filled with; and how
    // full, at most, one is low.
    private static final int FUEL = 0xFFE6D27A, WATER = 0xFF5AA9FF, COAL = 0xFFB0B0B8, POWER = 0xFF5FD4C4, GAUGE_DIM = 0xFF2A2A2E, GAUGE_LOW = 0xFFFF5555;
    private static final double LOW = 0.1;
    // A marker that's lit, and the word on it.
    private static final int MARKER = 0xFFFFE04A, MARKER_WORD = 0xFF202020;
    // Every word the engine's lamp has: the panel is wide enough for the widest.
    private static final List<String> STATUSES = List.of("engine.off", "engine.starting", "engine.running", "out.fuel", "out.water", "out.coal", "out.power");

    // The locomotive being driven, the notice last seen from it, and when a new one stops being shown.
    private static int driven = -1, noticeSeen;
    private static long noticeUntil;

    // One of the panel's gauges: the word over it, which store it's of, and what it's filled with.
    private record Gauge(String head, StockDefinition.Hold hold, int colour) {}

    private StockHud() {}

    // The gauges a locomotive's panel has: one for each thing its engine runs on.
    private static List<Gauge> gauges(LocomotiveEntity locomotive) {
        StockDefinition definition = locomotive.definition();
        StockDefinition.Engine engine = definition == null ? null : definition.engine().orElse(null);
        List<Gauge> gauges = new ArrayList<>();
        if (engine != null && engine.diesel().isPresent()) {
            gauges.add(new Gauge("panel.fuel", StockDefinition.Hold.TANK, FUEL));
        } else if (engine != null && engine.steam().isPresent()) {
            gauges.add(new Gauge("panel.water", StockDefinition.Hold.TANK, WATER));
            gauges.add(new Gauge("panel.coal", StockDefinition.Hold.BUNKER, COAL));
        } else if (engine != null && engine.electric().isPresent()) {
            gauges.add(new Gauge("panel.power", StockDefinition.Hold.BATTERY, POWER));
        }
        return gauges;
    }

    public static void register(RegisterGuiLayersEvent event) {
        event.registerAbove(VanillaGuiLayers.OVERLAY_MESSAGE, ArcforgeRailroading.id("stock_controls"), StockHud::render);
    }

    private static void render(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
        Minecraft minecraft = Minecraft.getInstance();
        // (None of it with the HUD hidden, as none of the game's own is.)
        if (minecraft.player == null || minecraft.gui.hud.isHidden()) {
            return;
        }
        int bottom = graphics.guiHeight() - FROM_BOTTOM + minecraft.font.lineHeight;
        if (minecraft.player.getVehicle() instanceof LocomotiveEntity locomotive) {
            panel(graphics, minecraft, locomotive);
            Component notice = notice(locomotive);
            if (notice != null) {
                bottom = strip(graphics, minecraft, bottom, notice) - GAP;
            }
        } else {
            driven = -1;
        }
        StockTargets.Target target = StockTargets.aimed();
        if (target != null) {
            // Its lines' middle is half way from the crosshair to the hotbar's top: nearer the crosshair when a
            // notice would be in the way.
            Component[] lines = target.state() == null ? new Component[] {target.name(), target.action()}
                    : new Component[] {target.name(), target.state(), target.action()};
            int height = lines.length * minecraft.font.lineHeight + lines.length - 1;
            int middle = (graphics.guiHeight() / 2 + graphics.guiHeight() - HOTBAR) / 2;
            strip(graphics, minecraft, Math.min(middle + height / 2, bottom), lines);
        }
    }

    // The driver's panel.
    private static void panel(GuiGraphicsExtractor graphics, Minecraft minecraft, LocomotiveEntity locomotive) {
        Font font = minecraft.font;
        Component throttle = word("panel.throttle"), brake = word("panel.brake"), reverser = word("panel.reverser"), unit = word("panel.kmh");
        Component horn = word("panel.horn"), bell = word("panel.bell");
        Component[] places = {word("panel.forward"), word("panel.neutral"), word("panel.reverse")};
        String speed = Integer.toString(locomotive.speedKmh());
        // What the engine is doing: what it's out of, before anything else.
        String out = locomotive.outOf();
        int engine = locomotive.engine();
        String status = out != null ? "out." + out : engine == Vehicle.ENGINE_OFF ? "engine.off" : engine == Vehicle.ENGINE_STARTING ? "engine.starting" : "engine.running";
        int lit = out != null ? LAMP_OUT : engine == Vehicle.ENGINE_OFF ? LAMP_OFF : engine == Vehicle.ENGINE_STARTING ? LAMP_STARTING : LAMP_RUNNING;
        // The panel is as wide as its widest words would make it, whichever it has now, so that it keeps its size: the
        // speed's number has room for three figures.
        int placeWidth = 0, statusWidth = 0;
        for (Component place : places) {
            placeWidth = Math.max(placeWidth, font.width(place));
        }
        for (String each : STATUSES) {
            statusWidth = Math.max(statusWidth, font.width(word(each)));
        }
        List<Gauge> gauges = gauges(locomotive);
        DriverPanel.Layout layout = DriverPanel.layout(graphics.guiWidth(), graphics.guiHeight(), new DriverPanel.Words(font.lineHeight, font.width(throttle),
                font.width(brake), font.width(reverser), placeWidth, DriverPanel.SPEED_SCALE * Math.max(font.width(speed), font.width("000")), font.width(unit),
                statusWidth, font.width(horn), font.width(bell), gauges.stream().map(gauge -> font.width(word(gauge.head()))).toList(), font.width("100%")));

        DriverPanel.Box panel = layout.panel();
        graphics.fill(panel.x(), panel.y(), panel.right(), panel.bottom(), ARGB.black(minecraft.options.textBackgroundOpacity().get().floatValue()));
        ladder(graphics, font, layout, layout.throttle(), throttle, locomotive.throttle(), THROTTLE, THROTTLE_DIM, horn, locomotive.hornSounding());
        ladder(graphics, font, layout, layout.brake(), brake, locomotive.brake(), BRAKE, BRAKE_DIM, bell, locomotive.bellRinging());
        // The gauges: each as full as its store.
        for (int i = 0; i < gauges.size(); i++) {
            Gauge gauge = gauges.get(i);
            StockDefinition.Store store = locomotive.store(gauge.hold());
            double share = store == null ? 0 : Math.clamp((double) locomotive.stored(gauge.hold()) / store.capacity(), 0, 1);
            int colour = share <= LOW ? GAUGE_LOW : gauge.colour();
            DriverPanel.Box box = layout.gauges().get(i), filled = layout.filled(box, share);
            centred(graphics, font, word(gauge.head()), box, layout.heads(), colour, true);
            graphics.fill(box.x(), box.y(), box.right(), box.bottom(), GAUGE_DIM);
            graphics.fill(filled.x(), filled.y(), filled.right(), filled.bottom(), colour);
            centred(graphics, font, Component.literal(DriverPanel.percent(share) + "%"), box, layout.numbers(), WHITE, true);
        }
        // The reverser: the place it's in boxed.
        centred(graphics, font, reverser, layout.side(), layout.heads(), WHITE, true);
        int row = DriverPanel.row(locomotive.reverser());
        for (int i = 0; i < places.length; i++) {
            DriverPanel.Box place = layout.place(i);
            if (i == row) {
                graphics.outline(place.x(), place.y(), place.width(), place.height(), WHITE);
            }
            centred(graphics, font, places[i], place, place.y() + 2, i == row ? WHITE : DIM, false);
        }
        // The speed, large, and its unit.
        DriverPanel.Box number = layout.speed();
        graphics.pose().pushMatrix();
        graphics.pose().translate(number.x() + (number.width() - DriverPanel.SPEED_SCALE * font.width(speed)) / 2, number.y());
        graphics.pose().scale(DriverPanel.SPEED_SCALE, DriverPanel.SPEED_SCALE);
        graphics.text(font, speed, 0, 0, WHITE, true);
        graphics.pose().popMatrix();
        centred(graphics, font, unit, layout.side(), layout.unit(), GREY, true);
        // The engine's lamp and its word.
        DriverPanel.Box lamp = layout.lamp();
        graphics.fill(lamp.x(), lamp.y(), lamp.right(), lamp.bottom(), lit);
        graphics.text(font, word(status), layout.statusX(), layout.statusY(), WHITE, true);
    }

    // One of the panel's ladders: its head, its rungs, lit up to the notch it's in, that notch's number, and the
    // marker under it, lit or not.
    private static void ladder(GuiGraphicsExtractor graphics, Font font, DriverPanel.Layout layout, DriverPanel.Box ladder, Component head, int set, int lit,
            int dim, Component marked, boolean marking) {
        centred(graphics, font, head, ladder, layout.heads(), lit, true);
        for (int notch = 1; notch <= Vehicle.NOTCHES; notch++) {
            DriverPanel.Box rung = layout.rung(ladder, notch);
            graphics.fill(rung.x(), rung.y(), rung.right(), rung.bottom(), DriverPanel.lit(notch, set) ? lit : dim);
        }
        centred(graphics, font, Component.literal(Integer.toString(set)), ladder, layout.numbers(), WHITE, true);
        DriverPanel.Box marker = layout.marker(ladder);
        if (marking) {
            graphics.fill(marker.x(), marker.y(), marker.right(), marker.bottom(), MARKER);
        }
        centred(graphics, font, marked, marker, layout.markers(), marking ? MARKER_WORD : DIM, false);
    }

    private static Component word(String key) {
        return Component.translatable(PREFIX + key);
    }

    // A word in the middle of a box, across, its top at y.
    private static void centred(GuiGraphicsExtractor graphics, Font font, Component word, DriverPanel.Box in, int y, int colour, boolean shadow) {
        graphics.text(font, word, in.x() + (in.width() - font.width(word)) / 2, y, colour, shadow);
    }

    // What the couple key or the switch key last did, for a couple of seconds after it's pressed; null the rest of
    // the time.
    private static @Nullable Component notice(LocomotiveEntity locomotive) {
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
            return null;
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
