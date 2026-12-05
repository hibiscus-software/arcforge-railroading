/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.imageio.ImageIO;

// Draws a liquid terminal item's icon from one of the terminal's models (models/terminal), seen from above and to one
// side: turned yaw degrees about the upright, then tipped pitch degrees towards the viewer, as big as the 64 x 64 icon
// lets it be and centred in it. The model is drawn SAMPLES times finer and each icon pixel takes the average colour of
// what covers it, or nothing when less than half of it is covered. Faces turned from the light are darker. Objects in
// a group named after an = are tinted that colour (a lamp, lit): lamp=5FD4C4. With clip=<px>, only faces within so many
// px of the model's z 0 along it are drawn: the middle of a piece too long to show whole.
// Run from the repository root: java tools/TerminalIconGen.java <model> <icon> <yaw> <pitch> [group=RRGGBB ...] [clip=px]
public final class TerminalIconGen {
    static final String ASSETS = "src/main/resources/assets/arcforge_railroading/";
    static final int SIZE = 64, SAMPLES = 8, FINE = SIZE * SAMPLES;

    public static void main(String[] args) throws Exception {
        String model = args[0], name = args[1];
        double yaw = Math.toRadians(Double.parseDouble(args[2])), pitch = Math.toRadians(Double.parseDouble(args[3]));
        List<String[]> tints = new ArrayList<>();
        double clip = Double.MAX_VALUE;
        for (int i = 4; i < args.length; i++) {
            if (args[i].startsWith("clip=")) {
                clip = Double.parseDouble(args[i].substring(5));
            } else {
                tints.add(args[i].split("="));
            }
        }
        List<Double> alongs = new ArrayList<>();
        BufferedImage texture = ImageIO.read(new File(ASSETS + "textures/entity/terminal/" + model + ".png"));
        List<double[]> positions = new ArrayList<>(), uvs = new ArrayList<>();
        List<int[][]> faces = new ArrayList<>();
        List<Integer> faceTints = new ArrayList<>();
        int tint = -1;
        for (String line : Files.readAllLines(new File(ASSETS + "models/terminal/" + model + ".obj").toPath())) {
            String[] words = line.trim().split("\\s+");
            switch (words[0]) {
                case "v" -> {
                    double x = Double.parseDouble(words[1]), y = Double.parseDouble(words[2]), z = Double.parseDouble(words[3]);
                    // Turned about the upright, then tipped about the screen's across.
                    double tx = x * Math.cos(yaw) + z * Math.sin(yaw), tz = -x * Math.sin(yaw) + z * Math.cos(yaw);
                    double ty = y * Math.cos(pitch) - tz * Math.sin(pitch), depth = y * Math.sin(pitch) + tz * Math.cos(pitch);
                    positions.add(new double[] {tx, ty, -depth});
                    alongs.add(z);
                }
                case "vt" -> uvs.add(new double[] {Double.parseDouble(words[1]), 1 - Double.parseDouble(words[2])});
                case "o", "g" -> {
                    tint = -1;
                    String object = words.length > 1 ? words[1] : "";
                    for (String[] wanted : tints) {
                        if (object.equals(wanted[0]) || object.startsWith(wanted[0] + ".")) {
                            tint = Integer.parseInt(wanted[1], 16);
                        }
                    }
                }
                case "f" -> {
                    int[][] face = new int[words.length - 1][];
                    for (int i = 1; i < words.length; i++) {
                        String[] indices = words[i].split("/");
                        face[i - 1] = new int[] {Integer.parseInt(indices[0]) - 1, Integer.parseInt(indices[1]) - 1};
                    }
                    boolean within = true;
                    for (int[] corner : face) {
                        within &= Math.abs(alongs.get(corner[0])) <= clip;
                    }
                    if (within) {
                        faces.add(face);
                        faceTints.add(tint);
                    }
                }
                default -> {}
            }
        }
        double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, minY = Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (int[][] face : faces) for (int[] corner : face) {
            double[] p = positions.get(corner[0]);
            minX = Math.min(minX, p[0]);
            maxX = Math.max(maxX, p[0]);
            minY = Math.min(minY, p[1]);
            maxY = Math.max(maxY, p[1]);
        }
        double scale = FINE / Math.max(maxX - minX, maxY - minY), midX = (minX + maxX) / 2, midY = (minY + maxY) / 2;

        int[] colour = new int[FINE * FINE];
        double[] depth = new double[FINE * FINE];
        Arrays.fill(depth, Double.MAX_VALUE);
        for (int f = 0; f < faces.size(); f++) {
            int[][] face = faces.get(f);
            double[] a = positions.get(face[0][0]), b = positions.get(face[1][0]), c = positions.get(face[2][0]);
            double nx = (b[1] - a[1]) * (c[2] - a[2]) - (b[2] - a[2]) * (c[1] - a[1]);
            double ny = (b[2] - a[2]) * (c[0] - a[0]) - (b[0] - a[0]) * (c[2] - a[2]);
            double nz = (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]);
            double length = Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (length < 1e-12) {
                continue;
            }
            // Lit from above and in front.
            double shade = 0.6 + 0.4 * Math.max(0, (0.5 * ny - 0.8 * nz) / length);
            for (int i = 1; i + 1 < face.length; i++) {
                triangle(colour, depth, texture, shade, faceTints.get(f), scale, midX, midY, new int[][] {face[0], face[i], face[i + 1]}, positions, uvs);
            }
        }

        BufferedImage icon = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                int covered = 0, r = 0, g = 0, b = 0;
                for (int k = 0; k < SAMPLES * SAMPLES; k++) {
                    int at = (y * SAMPLES + k / SAMPLES) * FINE + x * SAMPLES + k % SAMPLES;
                    if (depth[at] != Double.MAX_VALUE) {
                        covered++;
                        r += colour[at] >> 16 & 255;
                        g += colour[at] >> 8 & 255;
                        b += colour[at] & 255;
                    }
                }
                if (covered * 2 >= SAMPLES * SAMPLES) {
                    icon.setRGB(x, y, 0xFF000000 | r / covered << 16 | g / covered << 8 | b / covered);
                }
            }
        }
        File out = new File(ASSETS + "textures/item/terminal/" + name + ".png");
        out.getParentFile().mkdirs();
        ImageIO.write(icon, "png", out);
        System.out.println("Wrote " + out);
    }

    // Draws one triangle into the fine picture: the turned x to the right, y up, nearest the viewer (least depth) in
    // front. Texels that are see-through are left out.
    static void triangle(int[] colour, double[] depth, BufferedImage texture, double shade, int tint, double scale, double midX, double midY, int[][] corners,
            List<double[]> positions, List<double[]> uvs) {
        double[] sx = new double[3], sy = new double[3], d = new double[3], u = new double[3], v = new double[3];
        for (int i = 0; i < 3; i++) {
            double[] p = positions.get(corners[i][0]), uv = uvs.get(corners[i][1]);
            sx[i] = FINE / 2.0 + (p[0] - midX) * scale;
            sy[i] = FINE / 2.0 - (p[1] - midY) * scale;
            d[i] = p[2];
            u[i] = uv[0];
            v[i] = uv[1];
        }
        double area = (sx[1] - sx[0]) * (sy[2] - sy[0]) - (sx[2] - sx[0]) * (sy[1] - sy[0]);
        if (Math.abs(area) < 1e-9) {
            return;
        }
        int x0 = (int) Math.max(0, Math.floor(Math.min(sx[0], Math.min(sx[1], sx[2])))), x1 = (int) Math.min(FINE - 1, Math.ceil(Math.max(sx[0], Math.max(sx[1], sx[2]))));
        int y0 = (int) Math.max(0, Math.floor(Math.min(sy[0], Math.min(sy[1], sy[2])))), y1 = (int) Math.min(FINE - 1, Math.ceil(Math.max(sy[0], Math.max(sy[1], sy[2]))));
        for (int py = y0; py <= y1; py++) {
            for (int px = x0; px <= x1; px++) {
                double cx = px + 0.5, cy = py + 0.5;
                double w1 = ((cx - sx[0]) * (sy[2] - sy[0]) - (sx[2] - sx[0]) * (cy - sy[0])) / area;
                double w2 = ((sx[1] - sx[0]) * (cy - sy[0]) - (cx - sx[0]) * (sy[1] - sy[0])) / area;
                double w0 = 1 - w1 - w2;
                if (w0 < 0 || w1 < 0 || w2 < 0) {
                    continue;
                }
                double at = w0 * d[0] + w1 * d[1] + w2 * d[2];
                if (at >= depth[py * FINE + px]) {
                    continue;
                }
                int tx = Math.clamp((int) ((w0 * u[0] + w1 * u[1] + w2 * u[2]) * texture.getWidth()), 0, texture.getWidth() - 1);
                int ty = Math.clamp((int) ((w0 * v[0] + w1 * v[1] + w2 * v[2]) * texture.getHeight()), 0, texture.getHeight() - 1);
                int argb = texture.getRGB(tx, ty);
                if (argb >>> 24 < 128) {
                    continue;
                }
                double r = argb >> 16 & 255, g = argb >> 8 & 255, b = argb & 255;
                if (tint >= 0) {
                    r = r * (tint >> 16 & 255) / 255;
                    g = g * (tint >> 8 & 255) / 255;
                    b = b * (tint & 255) / 255;
                } else {
                    r *= shade;
                    g *= shade;
                    b *= shade;
                }
                depth[py * FINE + px] = at;
                colour[py * FINE + px] = (int) r << 16 | (int) g << 8 | (int) b;
            }
        }
    }
}
