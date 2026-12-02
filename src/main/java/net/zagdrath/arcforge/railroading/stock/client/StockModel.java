/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock.client;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import net.zagdrath.arcforge.railroading.stock.StockDefinition;

// A stock's model, read from its OBJ and split into the pieces that move on their own: the body, each truck's frame,
// and each axle's wheelset. An object belongs to a group when its name is the group's or starts with it and a dot
// (truck_front.wheelset_front.axle is in truck_front.wheelset_front); axles are looked for first, then trucks, and
// whatever is left is the body.
//
// Every piece stays where the model has it, in blocks from the model's origin (the OBJ is in px, 16 to a block): the
// renderer turns the trucks about their pivots. Faces are quads, as Minecraft draws entities: a triangle is a quad with
// its last corner twice, and a face with more corners is fanned out from its first (the faces have to be convex). The
// OBJ's own normals are ignored; each face is lit flat, by the normal its corners give, which run anticlockwise seen
// from outside. Pure Java, so the game tests can read a model on a server.
public record StockModel(Mesh body, Truck front, Truck rear) {
    // Floats per vertex: position, UV (0..1, v down as Minecraft has it), normal.
    public static final int STRIDE = 8;

    // Quads, four vertices each.
    public record Mesh(float[] vertices) {
        public int quads() {
            return vertices.length / (4 * STRIDE);
        }
    }

    // A truck's frame and its wheelsets, in the order of its axles.
    public record Truck(Mesh frame, List<Mesh> axles) {}

    public static StockModel read(BufferedReader obj, StockDefinition definition) throws IOException {
        StockDefinition.Truck front = definition.trucks().front(), rear = definition.trucks().rear();
        // The pieces, most particular first: the front truck's axles, the rear's, the two frames, then the body.
        List<String> groups = new ArrayList<>();
        front.axles().forEach(axle -> groups.add(axle.group()));
        rear.axles().forEach(axle -> groups.add(axle.group()));
        groups.add(front.group());
        groups.add(rear.group());
        List<FloatList> pieces = new ArrayList<>();
        for (int i = 0; i <= groups.size(); i++) {
            pieces.add(new FloatList());
        }

        List<float[]> positions = new ArrayList<>(), uvs = new ArrayList<>();
        FloatList piece = pieces.getLast();
        int lineNumber = 0;
        for (String line = obj.readLine(); line != null; line = obj.readLine()) {
            lineNumber++;
            String[] words = line.trim().split("\\s+");
            try {
                switch (words[0]) {
                    case "v" -> positions.add(new float[] {px(words[1]), px(words[2]), px(words[3])});
                    case "vt" -> uvs.add(new float[] {Float.parseFloat(words[1]), 1 - Float.parseFloat(words[2])});
                    case "o", "g" -> piece = pieces.get(pieceOf(groups, words.length > 1 ? words[1] : ""));
                    case "f" -> face(piece, words, positions, uvs);
                    default -> {}
                }
            } catch (RuntimeException e) {
                throw new IOException("Line " + lineNumber + " can't be read: " + line, e);
            }
        }

        int frontAxles = front.axles().size(), rearAxles = rear.axles().size();
        List<Mesh> meshes = pieces.stream().map(FloatList::mesh).toList();
        return new StockModel(meshes.getLast(),
                new Truck(meshes.get(frontAxles + rearAxles), meshes.subList(0, frontAxles)),
                new Truck(meshes.get(frontAxles + rearAxles + 1), meshes.subList(frontAxles, frontAxles + rearAxles)));
    }

    private static float px(String word) {
        return (float) (Double.parseDouble(word) * StockDefinition.PX);
    }

    // Which piece an object goes in: the first group it's in, or the last piece, the body.
    private static int pieceOf(List<String> groups, String object) {
        for (int i = 0; i < groups.size(); i++) {
            if (object.equals(groups.get(i)) || object.startsWith(groups.get(i) + ".")) {
                return i;
            }
        }
        return groups.size();
    }

    // Adds a face's quads. Each corner is "v", "v/vt", "v/vt/vn" or "v//vn", counted from 1, or back from the end when
    // negative.
    private static void face(FloatList piece, String[] words, List<float[]> positions, List<float[]> uvs) {
        int corners = words.length - 1;
        if (corners < 3) {
            return;
        }
        float[][] at = new float[corners][], uv = new float[corners][];
        for (int i = 0; i < corners; i++) {
            String[] indices = words[i + 1].split("/");
            at[i] = positions.get(index(indices[0], positions.size()));
            uv[i] = indices.length > 1 && !indices[1].isEmpty() ? uvs.get(index(indices[1], uvs.size())) : new float[] {0, 0};
        }
        // The face's normal by Newell's method, which any flat polygon gives the same whichever corners are used.
        double nx = 0, ny = 0, nz = 0;
        for (int i = 0; i < corners; i++) {
            float[] a = at[i], b = at[(i + 1) % corners];
            nx += (a[1] - b[1]) * (a[2] + b[2]);
            ny += (a[2] - b[2]) * (a[0] + b[0]);
            nz += (a[0] - b[0]) * (a[1] + b[1]);
        }
        double length = Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (length < 1e-12) {
            return;
        }
        float[] normal = {(float) (nx / length), (float) (ny / length), (float) (nz / length)};
        for (int i = 1; i < corners - 1; i += 2) {
            int last = Math.min(i + 2, corners - 1);
            for (int corner : new int[] {0, i, i + 1, last}) {
                piece.add(at[corner][0], at[corner][1], at[corner][2], uv[corner][0], uv[corner][1], normal[0], normal[1], normal[2]);
            }
        }
    }

    private static int index(String word, int count) {
        int index = Integer.parseInt(word);
        return index < 0 ? count + index : index - 1;
    }

    // A growing array of floats.
    private static final class FloatList {
        private float[] values = new float[1024];
        private int size;

        void add(float... more) {
            if (size + more.length > values.length) {
                values = java.util.Arrays.copyOf(values, Math.max(values.length * 2, size + more.length));
            }
            System.arraycopy(more, 0, values, size, more.length);
            size += more.length;
        }

        Mesh mesh() {
            return new Mesh(java.util.Arrays.copyOf(values, size));
        }
    }
}
