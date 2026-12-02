/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock.client;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.zagdrath.arcforge.railroading.stock.StockCollision;
import net.zagdrath.arcforge.railroading.stock.StockDefinition;

// A stock's model, read from its OBJ and split into the pieces that move on their own: the body, each truck's frame,
// each axle's wheelset, and each coupler's knuckle. An object belongs to a group when its name is the group's or starts
// with it and a dot (truck_front.wheelset_front.axle is in truck_front.wheelset_front); axles are looked for first,
// then knuckles and trucks, and whatever is left is the body.
//
// Every piece stays where the model has it, in blocks from the model's origin (the OBJ is in px, 16 to a block): the
// renderer turns the trucks about their pivots. Faces are quads, as Minecraft draws entities: a triangle is a quad with
// its last corner twice, and a face with more corners is fanned out from its first (the faces have to be convex). The
// OBJ's own normals are ignored; each face is lit flat, by the normal its corners give, which run anticlockwise seen
// from outside.
//
// Each piece's faces are in two lots. An object that's closed, every edge of every face shared the other way round by
// another, is a solid: its faces are only ever seen from outside, so they're drawn one-sided, and a driver sitting
// inside the cab's box sees out through it. An object that isn't (a pipe without ends, a sheet) is drawn two-sided.
//
// Each piece also has its solid parts as boxes, for players to stand on and bump into (StockCollision): the box round
// each closed object that mostly fills its box (a slab, a block, a drum; not a bent rail or a sloping sheet), unless
// it's too thin across or along to be more than a rail or a post.
// Pure Java, so the game tests can read a model on a server.
public record StockModel(Piece body, Truck front, Truck rear, Piece frontKnuckle, Piece rearKnuckle) {
    // Floats per vertex: position, UV (0..1, v down as Minecraft has it), normal.
    public static final int STRIDE = 8;

    // Quads, four vertices each.
    public record Mesh(float[] vertices) {
        public int quads() {
            return vertices.length / (4 * STRIDE);
        }
    }

    // An object narrower than this across or along the stock, in blocks, isn't a part to stand on or bump into: handrails
    // and their posts are a pixel thick, a step's tread a little more.
    private static final double THIN = 1.1 * StockDefinition.PX;
    // An object is a solid part when it fills at least this much of the box round it.
    private static final double FILL = 0.5;

    // One piece of the model: the faces of its solid objects, and of its open ones, and its solid parts as boxes.
    public record Piece(Mesh solid, Mesh open, List<StockCollision.Box> boxes) {
        public int quads() {
            return solid.quads() + open.quads();
        }

        public List<Mesh> meshes() {
            return List.of(solid, open);
        }
    }

    // A truck's frame and its wheelsets, in the order of its axles.
    public record Truck(Piece frame, List<Piece> axles) {
        // The solid parts of all of it: they turn together.
        public List<StockCollision.Box> boxes() {
            List<StockCollision.Box> boxes = new ArrayList<>(frame.boxes());
            axles.forEach(axle -> boxes.addAll(axle.boxes()));
            return boxes;
        }
    }

    public static StockModel read(BufferedReader obj, StockDefinition definition) throws IOException {
        StockDefinition.Truck front = definition.trucks().front(), rear = definition.trucks().rear();
        // The groups, most particular first, and the piece each one's objects go in: the front truck's wheelsets, the
        // rear's, the two knuckles, the two truck frames. The last piece, the body, takes the rest.
        List<String> groups = new ArrayList<>();
        List<Integer> owners = new ArrayList<>();
        int count = 0;
        for (StockDefinition.Truck truck : List.of(front, rear)) {
            for (StockDefinition.Axle axle : truck.axles()) {
                groups.add(axle.group());
                owners.add(count++);
            }
        }
        int frontKnuckle = count++, rearKnuckle = count++, frontFrame = count++, rearFrame = count++, body = count++;
        definition.couplers().front().knuckle().ifPresent(knuckle -> knuckle.groups().forEach(group -> {
            groups.add(group);
            owners.add(frontKnuckle);
        }));
        definition.couplers().rear().knuckle().ifPresent(knuckle -> knuckle.groups().forEach(group -> {
            groups.add(group);
            owners.add(rearKnuckle);
        }));
        groups.add(front.group());
        owners.add(frontFrame);
        groups.add(rear.group());
        owners.add(rearFrame);
        List<FloatList> solid = new ArrayList<>(), open = new ArrayList<>();
        List<List<StockCollision.Box>> boxes = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            solid.add(new FloatList());
            open.add(new FloatList());
            boxes.add(new ArrayList<>());
        }

        List<float[]> positions = new ArrayList<>(), uvs = new ArrayList<>();
        // The object being read: its faces, the edges they run along, and the piece it goes in.
        FloatList object = new FloatList();
        Map<Edge, Integer> edges = new HashMap<>();
        int piece = body;
        int lineNumber = 0;
        for (String line = obj.readLine(); line != null; line = obj.readLine()) {
            lineNumber++;
            String[] words = line.trim().split("\\s+");
            try {
                switch (words[0]) {
                    case "v" -> positions.add(new float[] {px(words[1]), px(words[2]), px(words[3])});
                    case "vt" -> uvs.add(new float[] {Float.parseFloat(words[1]), 1 - Float.parseFloat(words[2])});
                    case "o", "g" -> {
                        finish(object, edges, solid.get(piece), open.get(piece), boxes.get(piece));
                        piece = pieceOf(groups, owners, body, words.length > 1 ? words[1] : "");
                    }
                    case "f" -> face(object, edges, words, positions, uvs);
                    default -> {}
                }
            } catch (RuntimeException e) {
                throw new IOException("Line " + lineNumber + " can't be read: " + line, e);
            }
        }

        finish(object, edges, solid.get(piece), open.get(piece), boxes.get(piece));

        int frontAxles = front.axles().size(), rearAxles = rear.axles().size();
        List<Piece> pieces = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            pieces.add(new Piece(solid.get(i).mesh(), open.get(i).mesh(), List.copyOf(boxes.get(i))));
        }
        return new StockModel(pieces.get(body),
                new Truck(pieces.get(frontFrame), List.copyOf(pieces.subList(0, frontAxles))),
                new Truck(pieces.get(rearFrame), List.copyOf(pieces.subList(frontAxles, frontAxles + rearAxles))),
                pieces.get(frontKnuckle), pieces.get(rearKnuckle));
    }

    // A face's edge, from one corner to the next, the corners rounded off so that those that meet are equal.
    private record Edge(long from, long to) {
        Edge back() {
            return new Edge(to, from);
        }
    }

    private static long corner(float[] at) {
        return (Math.round(at[0] * 4096.0) & 0x1FFFFF) << 42 | (Math.round(at[1] * 4096.0) & 0x1FFFFF) << 21 | Math.round(at[2] * 4096.0) & 0x1FFFFF;
    }

    // The end of an object: its faces go with its piece's solid ones when it's closed, with the open ones when not, and
    // the next object starts. A closed one that's a solid part adds its box.
    private static void finish(FloatList object, Map<Edge, Integer> edges, FloatList solid, FloatList open, List<StockCollision.Box> boxes) {
        boolean closed = !edges.isEmpty();
        for (Map.Entry<Edge, Integer> edge : edges.entrySet()) {
            if (!edge.getValue().equals(edges.get(edge.getKey().back()))) {
                closed = false;
                break;
            }
        }
        if (closed) {
            StockCollision.Box box = object.box();
            if (box != null) {
                boxes.add(box);
            }
        }
        (closed ? solid : open).add(object);
        object.clear();
        edges.clear();
    }

    private static float px(String word) {
        return (float) (Double.parseDouble(word) * StockDefinition.PX);
    }

    // Which piece an object goes in: that of the first group it's in, or the body.
    private static int pieceOf(List<String> groups, List<Integer> owners, int body, String object) {
        for (int i = 0; i < groups.size(); i++) {
            if (object.equals(groups.get(i)) || object.startsWith(groups.get(i) + ".")) {
                return owners.get(i);
            }
        }
        return body;
    }

    // Adds a face's quads. Each corner is "v", "v/vt", "v/vt/vn" or "v//vn", counted from 1, or back from the end when
    // negative.
    private static void face(FloatList object, Map<Edge, Integer> edges, String[] words, List<float[]> positions, List<float[]> uvs) {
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
        for (int i = 0; i < corners; i++) {
            edges.merge(new Edge(corner(at[i]), corner(at[(i + 1) % corners])), 1, Integer::sum);
        }
        for (int i = 1; i < corners - 1; i += 2) {
            int last = Math.min(i + 2, corners - 1);
            for (int corner : new int[] {0, i, i + 1, last}) {
                object.add(at[corner][0], at[corner][1], at[corner][2], uv[corner][0], uv[corner][1], normal[0], normal[1], normal[2]);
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

        void add(FloatList other) {
            add(java.util.Arrays.copyOf(other.values, other.size));
        }

        void clear() {
            size = 0;
        }

        // The box round these quads, when they're a solid part (see THIN and FILL), or null. Their volume is the sum
        // of the pyramids from the origin to each face, which their winding makes come out right for a closed object.
        StockCollision.@org.jspecify.annotations.Nullable Box box() {
            double[] min = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY};
            double[] max = {Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};
            double volume = 0;
            for (int quad = 0; quad + 4 * STRIDE <= size; quad += 4 * STRIDE) {
                for (int corner = 0; corner < 4; corner++) {
                    for (int axis = 0; axis < 3; axis++) {
                        double at = values[quad + corner * STRIDE + axis];
                        min[axis] = Math.min(min[axis], at);
                        max[axis] = Math.max(max[axis], at);
                    }
                }
                volume += pyramid(quad, quad + STRIDE, quad + 2 * STRIDE) + pyramid(quad, quad + 2 * STRIDE, quad + 3 * STRIDE);
            }
            double x = max[0] - min[0], y = max[1] - min[1], z = max[2] - min[2];
            if (size == 0 || x < THIN || z < THIN || y <= 0 || Math.abs(volume) < FILL * x * y * z) {
                return null;
            }
            return new StockCollision.Box(min[0], min[1], min[2], max[0], max[1], max[2]);
        }

        // The signed volume of the pyramid from the origin to the triangle of the vertices starting at a, b and c.
        private double pyramid(int a, int b, int c) {
            double ax = values[a], ay = values[a + 1], az = values[a + 2];
            double bx = values[b], by = values[b + 1], bz = values[b + 2];
            double cx = values[c], cy = values[c + 1], cz = values[c + 2];
            return (ax * (by * cz - bz * cy) + ay * (bz * cx - bx * cz) + az * (bx * cy - by * cx)) / 6;
        }

        Mesh mesh() {
            return new Mesh(java.util.Arrays.copyOf(values, size));
        }
    }
}
