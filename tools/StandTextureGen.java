/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Arrays;

import javax.imageio.ImageIO;

// Paints the switch stand's textures (16x16 tiles, laid at 1 texel per px by its mesher) in Arcforge's large model
// style (arcforge docs/TEXTURE_STYLE.md, "Large model texturing"): no noise, only a low-contrast brushed material grain of
// four neighbouring tones in steps of 5-6 (the top of the guide's 2-6, so it reads on small parts), with no lone
// pixels and no checkers, after tools/LargeModelTextureGen.java.
// - cast_iron: the stand's casting, in the machine steel (field median about 67);
// - steel: its rods, spindle and bolts, in the lighter generator steel (about 85);
// - yellow_paint, red_paint, green_paint: its lever and target, enamel in the accent colours (hazard yellow, FE red, and
//   a signal green), the same grain in their own ramps.
// Run from the repository root: java tools/StandTextureGen.java
public final class StandTextureGen {
    static final String DIR = "src/main/resources/assets/arcforge_railroading/textures/block/track/";

    // Ramps (luminance, colour), blended between stops.
    static final int[][] STEEL = { { 24, 0x16181B }, { 47, 0x2B2F34 }, { 60, 0x383C42 }, { 68, 0x40454C }, { 75, 0x474C53 },
            { 92, 0x575D65 }, { 120, 0x727982 }, { 156, 0x959DA6 } };
    static final int[][] GEN = { { 47, 0x2E3338 }, { 67, 0x3E444B }, { 83, 0x4E545C }, { 105, 0x646A72 }, { 131, 0x7E848C }, { 160, 0x9AA0A8 } };
    static final int[][] YELLOW = { { 70, 0x5A420C }, { 120, 0x9E7A16 }, { 150, 0xC2961C }, { 172, 0xE0B020 }, { 200, 0xF2CC54 } };
    static final int[][] RED = { { 45, 0x5A1612 }, { 70, 0x8E231C }, { 117, 0xE5483C }, { 165, 0xFF8577 } };
    static final int[][] GREEN = { { 40, 0x123E1E }, { 70, 0x1E6B34 }, { 105, 0x2E9A4A }, { 150, 0x6CCB84 } };

    static BufferedImage out;

    public static void main(String[] args) throws Exception {
        tile("cast_iron", STEEL, new int[] { 59, 64, 69, 74 }, 31);
        tile("steel", GEN, new int[] { 76, 81, 86, 91 }, 37);
        tile("yellow_paint", YELLOW, new int[] { 158, 164, 170, 176 }, 41);
        tile("red_paint", RED, new int[] { 100, 106, 112, 118 }, 43);
        tile("green_paint", GREEN, new int[] { 92, 98, 104, 110 }, 47);
    }

    static void tile(String name, int[][] ramp, int[] tones, long seed) throws Exception {
        out = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        int[][] grain = grain(seed, 16, 16);
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                set(x, y, ramp, tones[grain[y][x]]);
            }
        }
        ImageIO.write(out, "png", new File(DIR + name + ".png"));
    }

    // A brushed grain w x h: indices 0-3 into the tones, in short runs along each row stepping a tone at a time, with no
    // lone pixel lighter or darker than all four neighbours and no 2x2 checkers; the first seed from `seed` whose
    // neighbouring pixels differ 60-68% of the time (the calmer end of the range: these are small parts).
    static int[][] grain(long seed, int w, int h) {
        int[][] best = null;
        double bestMiss = Double.MAX_VALUE;
        for (long s = seed; s < seed + 20_000; s++) {
            int[][] g = brushed(s, w, h);
            if (checkered(g)) {
                continue;
            }
            double differ = differ(g);
            if (differ >= 0.60 && differ <= 0.68) {
                return g;
            }
            double miss = Math.abs(differ - 0.64);
            if (miss < bestMiss) {
                bestMiss = miss;
                best = g;
            }
        }
        return best != null ? best : brushed(seed, w, h);
    }

    static int[][] brushed(long seed, int w, int h) {
        java.util.Random random = new java.util.Random(seed);
        int[][] g = new int[h][w];
        for (int y = 0; y < h; y++) {
            int tone = 1 + random.nextInt(2), run = 0;
            for (int x = 0; x < w; x++) {
                if (run <= 0) {
                    tone = Math.max(0, Math.min(3, tone + (random.nextBoolean() ? 1 : -1)));
                    run = 1 + random.nextInt(3);
                }
                g[y][x] = tone;
                run--;
            }
        }
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int above = g[(y + h - 1) % h][x];
                g[y][x] = Math.max(above - 2, Math.min(above + 2, g[y][x]));
            }
        }
        for (int pass = 0; pass < 3; pass++) {
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int[] n = { g[(y + h - 1) % h][x], g[(y + 1) % h][x], g[y][(x + w - 1) % w], g[y][(x + 1) % w] };
                    int max = Arrays.stream(n).max().getAsInt(), min = Arrays.stream(n).min().getAsInt();
                    g[y][x] = Math.max(min, Math.min(max, g[y][x]));
                }
            }
        }
        return g;
    }

    static double differ(int[][] g) {
        int h = g.length, w = g[0].length, diff = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                diff += (g[y][x] != g[y][(x + 1) % w] ? 1 : 0) + (g[y][x] != g[(y + 1) % h][x] ? 1 : 0);
            }
        }
        return diff / (2.0 * w * h);
    }

    static boolean checkered(int[][] g) {
        int h = g.length, w = g[0].length;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int a = g[y][x], b = g[y][(x + 1) % w], c = g[(y + 1) % h][x], d = g[(y + 1) % h][(x + 1) % w];
                if (a == d && b == c && a != b) {
                    return true;
                }
            }
        }
        return false;
    }

    static void set(int x, int y, int[][] ramp, int lum) {
        int c = ramp[ramp.length - 1][1];
        if (lum <= ramp[0][0]) {
            c = ramp[0][1];
        } else {
            for (int i = 0; i + 1 < ramp.length; i++) {
                if (lum <= ramp[i + 1][0]) {
                    double t = (lum - ramp[i][0]) / (double) (ramp[i + 1][0] - ramp[i][0]);
                    c = mix(ramp[i][1], ramp[i + 1][1], t);
                    break;
                }
            }
        }
        out.setRGB(x, y, 0xFF000000 | c);
    }

    static int mix(int a, int b, double t) {
        int r = (int) Math.round(((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t);
        int g = (int) Math.round(((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t);
        int bl = (int) Math.round((a & 255) * (1 - t) + (b & 255) * t);
        return r << 16 | g << 8 | bl;
    }
}
