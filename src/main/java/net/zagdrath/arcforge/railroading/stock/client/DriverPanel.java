/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock.client;

import java.util.ArrayList;
import java.util.List;

import net.zagdrath.arcforge.railroading.train.Vehicle;

// Where the driver's panel goes on the screen, and where everything on it goes: the arithmetic of it, apart from the
// drawing (StockHud), so the game tests can check it on a server. All in the GUI's own px, which the game scales to
// the window, from the screen's top left.
//
//     THR    DYN    FUEL    REV
//     ----   ----   |  |     F
//     ----   ----   |  |    [N]
//     ----   ----   |##|     R
//     ####   ----   |##|
//     ####   ----   |##|
//     ####   ----   |##|    42
//     ####   ####   |##|   km/h
//     ####   ####   |##|
//      5      2     74%
//     HORN   BELL
//     * Running
//
// Two ladders, the throttle's and the dynamic brake's, each a rung for every notch, lit from the bottom up to the
// notch it's in, with that notch's number under it and a marker under that, the horn's and the bell's, lit while the
// one sounds and the other rings. Beside them a gauge for each thing the engine runs on (a diesel's fuel, a steam
// engine's water and coal, an electric one's charge), as tall as the ladders, filled from the bottom as far as its
// store is full, with how full that is in a hundred under it. Beside those the reverser's three places, one above
// another, and under them the speed, large, over its unit, at the ladders' foot. Along the foot a lamp and a word for
// what the engine is doing.
//
// The panel stands in the bottom right corner of the screen, a little in from its edges. On a screen too narrow for
// it to stand there clear of the hotbar, it stands above what's in its way: above the hotbar and the slot and the
// attack indicator beside it when it reaches over those, and above the bars over the hotbar (health, food, air) when
// it reaches over the hotbar itself. The game's screen is never less than 320 by 240, which it fits on with room to
// spare; on one too small for it, it's kept on at its top left.
public final class DriverPanel {
    // How far in from the screen's edges the panel stands, and its own margin round what's on it.
    static final int MARGIN = 4, PAD = 4;
    // A ladder's rung: how wide it is at least, how high, and how far it is from one's top to the next's.
    static final int RUNG_WIDTH = 18, RUNG = 5, STEP = 7;
    // A gauge: how wide it is at least.
    static final int GAUGE_WIDTH = 12;
    // The gap between the two ladders, and the gap between them and the reverser's column.
    static final int GAP = 5, SPLIT = 8;
    // The gap under a head, and the gap between the rows under it.
    static final int HEAD_GAP = 2, ROW_GAP = 3;
    // The margin round a word that's in a box: one of the reverser's places, across; and a marker, across.
    static final int PLACE_PAD = 3, MARKER_PAD = 2;
    // How many times the size of the other words the speed's number is.
    public static final int SPEED_SCALE = 2;
    // The engine's lamp: how big it is, square, and how far its word is from it.
    static final int LAMP = 5, LAMP_GAP = 3;
    // The hotbar, from the middle of the screen's foot: how far it reaches either way, and how far the slot and the
    // attack indicator beside it do; and how high they stand, and how high the bars over the hotbar do.
    static final int HOTBAR_REACH = 91, BESIDE_REACH = 120, HOTBAR_HEIGHT = 24, BARS_HEIGHT = 50;
    // How far the panel keeps from those.
    static final int CLEAR = 2;

    private DriverPanel() {}

    // A place on the screen.
    public record Box(int x, int y, int width, int height) {
        public int right() {
            return x + width;
        }

        public int bottom() {
            return y + height;
        }

        // Whether another is wholly inside it.
        public boolean holds(Box other) {
            return other.x >= x && other.y >= y && other.right() <= right() && other.bottom() <= bottom();
        }

        // Whether another is over any of it.
        public boolean meets(Box other) {
            return other.x < right() && other.right() > x && other.y < bottom() && other.bottom() > y;
        }
    }

    // What the panel's words measure, as the game's font has them: how high a line is, and how wide each word is. The
    // heads of the throttle's ladder, the brake's and the reverser's column; the widest of the reverser's three
    // places; the speed's number, at the size it's drawn, and its unit; the widest the engine's word gets; and the
    // horn's and the bell's markers; the head of each of its gauges, and the widest the number under one gets.
    public record Words(int line, int throttle, int brake, int reverser, int place, int speed, int unit, int status, int horn, int bell, List<Integer> gauges,
            int percent) {}

    // Where everything is. The panel; the throttle's ladder and the brake's, each the space its rungs fill; the gauges
    // beside them, each the space it fills when its store is full; the column beside those, the reverser's and the
    // speed's; the heads' tops; the tops of the notches' numbers and of the
    // markers' words; the first of the reverser's places; the speed's number, and the top of its unit; the engine's
    // lamp, and where its word starts.
    public record Layout(Box panel, Box throttle, Box brake, List<Box> gauges, Box side, int heads, int numbers, int markers, Box places, Box speed, int unit, Box lamp, int statusX,
            int statusY) {
        // A ladder's rung for a notch, the first at the bottom.
        public Box rung(Box ladder, int notch) {
            return new Box(ladder.x, ladder.bottom() - RUNG - (notch - 1) * STEP, ladder.width, RUNG);
        }

        // The marker under a ladder: the box that's lit behind its word.
        public Box marker(Box ladder) {
            return new Box(ladder.x, markers - 2, ladder.width, markers - numbers);
        }

        // As much of a gauge as is filled with its store some share full: from its foot up. A store with anything in
        // it shows it.
        public Box filled(Box gauge, double share) {
            int fill = share <= 0 ? 0 : Math.clamp(Math.round(share * gauge.height), 1, gauge.height);
            return new Box(gauge.x, gauge.bottom() - fill, gauge.width, fill);
        }

        // One of the reverser's places, the first at the top.
        public Box place(int row) {
            return new Box(places.x, places.y + row * places.height, places.width, places.height);
        }
    }

    // Whether a ladder's rung for a notch is lit with the control in the notch it's set to: the rungs up to it are.
    public static boolean lit(int notch, int set) {
        return notch >= 1 && notch <= set;
    }

    // What a gauge says under it, for a store some share full: so many in a hundred, rounded down, so that nearly
    // full never reads full, but for one with anything in it not nothing.
    public static int percent(double share) {
        return share <= 0 ? 0 : Math.clamp((int) Math.floor(share * 100), 1, 100);
    }

    // Which of the reverser's places it's in, from the top: forward, neutral, reverse.
    public static int row(int reverser) {
        return reverser > 0 ? 0 : reverser < 0 ? 2 : 1;
    }

    // Where the panel and everything on it goes, on a screen this big, with words that measure this much.
    public static Layout layout(int guiWidth, int guiHeight, Words words) {
        int line = words.line();
        // Across: the two ladders, each wide enough for its head and its marker, then the gauges, each wide enough for
        // the widest of their heads and the number under one, then the reverser's column, wide enough for all that's
        // in it; or as wide as the engine's lamp and word, if that's wider.
        int column = Math.max(RUNG_WIDTH, Math.max(Math.max(words.throttle(), words.brake()), Math.max(words.horn(), words.bell()) + 2 * MARKER_PAD));
        int place = words.place() + 2 * PLACE_PAD;
        int beside = Math.max(Math.max(words.reverser(), place), Math.max(words.speed(), words.unit()));
        int gauge = Math.max(GAUGE_WIDTH, words.percent());
        for (int head : words.gauges()) {
            gauge = Math.max(gauge, head);
        }
        int count = words.gauges().size();
        int width = 2 * PAD + Math.max(2 * column + GAP + count * (gauge + GAP) + SPLIT + beside, LAMP + LAMP_GAP + words.status());
        // Down the ladders: the heads, the rungs, the notches' numbers, the markers. Down the column beside them: its
        // head, the reverser's places, and the speed and its unit, at the ladders' foot when that's lower. Under the
        // longer of the two, the engine.
        int rungs = line + HEAD_GAP, ladder = Vehicle.NOTCHES * STEP - (STEP - RUNG);
        int numbers = rungs + ladder + ROW_GAP, markers = numbers + line + 2, markersEnd = markers + line;
        int placeHeight = line + 2, speedHeight = SPEED_SCALE * (line - 1);
        int speed = Math.max(rungs + 3 * placeHeight + ROW_GAP, markersEnd - line - 1 - speedHeight), unit = speed + speedHeight + 1;
        int foot = Math.max(markersEnd, unit + line) + ROW_GAP;
        int height = 2 * PAD + foot + line - 1;

        int x = Math.max(Math.max(0, Math.min(MARGIN, guiWidth - width)), guiWidth - MARGIN - width);
        int middle = guiWidth / 2;
        int above = x >= middle + BESIDE_REACH + CLEAR ? MARGIN : x >= middle + HOTBAR_REACH + CLEAR ? HOTBAR_HEIGHT + CLEAR : BARS_HEIGHT + CLEAR;
        int y = Math.max(Math.max(0, Math.min(MARGIN, guiHeight - height)), guiHeight - above - height);

        int left = x + PAD, top = y + PAD;
        Box throttle = new Box(left, top + rungs, column, ladder), brake = new Box(throttle.right() + GAP, top + rungs, column, ladder);
        List<Box> gauges = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            gauges.add(new Box(brake.right() + GAP + i * (gauge + GAP), top + rungs, gauge, ladder));
        }
        int sideX = brake.right() + count * (gauge + GAP) + SPLIT;
        Box side = new Box(sideX, top, x + width - PAD - sideX, unit + line);
        Box lamp = new Box(left, top + foot + (line - 1 - LAMP) / 2, LAMP, LAMP);
        return new Layout(new Box(x, y, width, height), throttle, brake, List.copyOf(gauges), side, top, top + numbers, top + markers,
                new Box(side.x() + (side.width() - place) / 2, top + rungs, place, placeHeight), new Box(side.x(), top + speed, side.width(), speedHeight), top + unit,
                lamp, lamp.right() + LAMP_GAP, top + foot);
    }
}
