/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock.client;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import net.zagdrath.arcforge.railroading.stock.StockCollision;
import net.zagdrath.arcforge.railroading.stock.StockDefinition;

// A stock's model, read from its OBJ and split into the pieces that move on their own: the body, each truck's frame,
// each axle's wheelset, each coupler, and each coupler's knuckle. An object belongs to a group when its name is the
// group's or starts with it and a dot (truck_front.wheelset_front.axle is in truck_front.wheelset_front); axles are
// looked for first, then knuckles, couplers and trucks, and whatever is left is the body.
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
// each object that mostly fills its box (a slab, a block, a straight rail; not a bent rail or a sloping sheet), unless
// it's an upright post or a stub of rail. Handrails keep players on the decks; their posts and the grab irons by the
// steps would only crowd the steps, which are narrow for a player as it is. A big drum, a tank or its domed end, is
// three boxes, its corners cut off, so nobody stands in the air beside it. A straight rail on a slant (a stair's
// handrail) is a row of short boxes along it. And three or more thin bars one above the other are a ladder: not parts
// to stand on, but rungs to climb (StockCollider), and the slanted rails beside them, its stiles, are left out so they
// don't catch whoever is climbing.
// Pure Java, so the game tests can read a model on a server.
//
// Its doors, in the definition's order, the driver's chair (a piece of nothing when there's none) and the control
// stand's handles, in the definition's order, are pieces too. So are its fans' rotors, in the definition's order: those
// are only drawn, and have no solid parts. And so are its cargo's goods, in the order they're there as it fills, and its
// tank's ports' lids, by the port's place (a port without one has a piece of nothing): those swing open, and have no
// solid parts either. A group the definition names that the model hasn't is a piece of nothing.
//
// What isn't stock is read the same way by named groups (read(BufferedReader, List)): the liquid terminal's pieces.
public record StockModel(Piece body, Truck front, Truck rear, Piece frontCoupler, Piece rearCoupler, Piece frontKnuckle, Piece rearKnuckle,
        List<Piece> doors, Piece chair, List<Piece> levers, List<Piece> fans, List<Piece> goods, List<Piece> lids) {
    // Floats per vertex: position, UV (0..1, v down as Minecraft has it), normal.
    public static final int STRIDE = 8;

    // Quads, four vertices each.
    public record Mesh(float[] vertices) {
        public int quads() {
            return vertices.length / (4 * STRIDE);
        }
    }

    // An object thinner than THIN both across and along the stock, in blocks, is a post, and not a part to stand on or
    // bump into: posts and rails are a pixel thick, a step's tread a little more. One thinner than that one way and
    // shorter than RAIL the other is a stub of rail, and isn't one either.
    private static final double THIN = 1.1 * StockDefinition.PX, RAIL = 4 * StockDefinition.PX;
    // An object is a solid part when it fills at least this much of the box round it. A tube without its ends, measured
    // as it is here from the middle of its box, fills half of it.
    private static final double FILL = 0.4;
    // A drum: an object at least DRUM across both ways of a pair, within ROUND of the same size on both, that fills less
    // of its box than a block would and is round that way: no corner of it further from the middle than CORNER, in
    // half sizes. Its sides and its top and bottom are drawn in to an eight-sided shape.
    private static final double DRUM = 16 * StockDefinition.PX, ROUND = 0.08, BLOCK = 0.9, CORNER = 1.15;
    // A ladder's rung: a bar no thicker than this up and down or one way across, and at least RAIL long.
    private static final double RUNG_HEIGHT = 1.5 * StockDefinition.PX, RUNG_DEPTH = 2.2 * StockDefinition.PX;
    // Rungs are a ladder when each is this far above the one before, and its ends within RUNG_SHIFT of that one's
    // across and along.
    private static final double RUNG_RISE_MIN = 3 * StockDefinition.PX, RUNG_RISE_MAX = 12 * StockDefinition.PX, RUNG_SHIFT = 5 * StockDefinition.PX;

    // A slanted rail is cut into lengths this long, in blocks, and is a rail when its ends are no more than PIPE across.
    private static final double SLICE = 2 * StockDefinition.PX, PIPE = 3 * StockDefinition.PX;
    // A slanted rail this near a ladder is the ladder's own, and left out.
    private static final double STILE = 1.5 * StockDefinition.PX;

    // One piece of the model: the faces of its solid objects, and of its open ones; its solid parts as boxes; its
    // ladders; and the box round all of it, null when it has no faces.
    public record Piece(Mesh solid, Mesh open, List<StockCollision.Box> boxes, List<StockCollision.Ladder> ladders, StockCollision.@Nullable Box bounds) {
        Piece(Mesh solid, Mesh open, List<StockCollision.Box> boxes, List<StockCollision.Ladder> ladders) {
            this(solid, open, boxes, ladders, around(solid, open));
        }

        private static StockCollision.@Nullable Box around(Mesh... meshes) {
            double[] min = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY};
            double[] max = {Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};
            for (Mesh mesh : meshes) {
                float[] v = mesh.vertices();
                for (int i = 0; i < v.length; i += STRIDE) {
                    for (int axis = 0; axis < 3; axis++) {
                        min[axis] = Math.min(min[axis], v[i + axis]);
                        max[axis] = Math.max(max[axis], v[i + axis]);
                    }
                }
            }
            return min[0] > max[0] ? null : new StockCollision.Box(min[0], min[1], min[2], max[0], max[1], max[2]);
        }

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

        public List<StockCollision.Ladder> ladders() {
            return frame.ladders();
        }
    }

    public static StockModel read(BufferedReader obj, StockDefinition definition) throws IOException {
        StockDefinition.Truck front = definition.trucks().front(), rear = definition.trucks().rear();
        // The groups, most particular first, and the piece each one's objects go in: the front truck's wheelsets, the
        // rear's, the two knuckles, the two couplers, the two truck frames. The last piece, the body, takes the rest.
        List<String> groups = new ArrayList<>();
        List<Integer> owners = new ArrayList<>();
        int count = 0;
        for (StockDefinition.Truck truck : List.of(front, rear)) {
            for (StockDefinition.Axle axle : truck.axles()) {
                groups.add(axle.group());
                owners.add(count++);
            }
        }
        int frontKnuckle = count++, rearKnuckle = count++, frontCoupler = count++, rearCoupler = count++, frontFrame = count++, rearFrame = count++;
        int chair = count++, firstDoor = count;
        count += definition.doors().size();
        List<StockDefinition.Lever> levers = definition.cab().map(StockDefinition.Cab::levers).orElse(List.of());
        int firstLever = count;
        count += levers.size();
        int firstFan = count, fans = definition.fans().size();
        count += fans;
        int firstGoods = count, goods = definition.cargo().flatMap(StockDefinition.Cargo::goods).map(StockDefinition.Goods::count).orElse(0);
        count += goods;
        List<StockDefinition.Port> ports = definition.ports();
        int firstLid = count;
        count += ports.size();
        int body = count++;
        for (int i = 0; i < ports.size(); i++) {
            int lid = firstLid + i;
            ports.get(i).lid().ifPresent(cover -> {
                groups.add(cover.group());
                owners.add(lid);
            });
        }
        for (int i = 0; i < goods; i++) {
            groups.add(definition.cargo().flatMap(StockDefinition.Cargo::goods).orElseThrow().group() + "." + i);
            owners.add(firstGoods + i);
        }
        for (int i = 0; i < levers.size(); i++) {
            groups.add(levers.get(i).group());
            owners.add(firstLever + i);
        }
        for (int i = 0; i < fans; i++) {
            groups.add(definition.fans().get(i).group());
            owners.add(firstFan + i);
        }
        definition.cab().flatMap(StockDefinition.Cab::chair).ifPresent(seat -> {
            groups.add(seat.group());
            owners.add(chair);
        });
        for (int i = 0; i < definition.doors().size(); i++) {
            groups.add(definition.doors().get(i).group());
            owners.add(firstDoor + i);
        }
        definition.couplers().front().knuckle().ifPresent(knuckle -> knuckle.groups().forEach(group -> {
            groups.add(group);
            owners.add(frontKnuckle);
        }));
        definition.couplers().rear().knuckle().ifPresent(knuckle -> knuckle.groups().forEach(group -> {
            groups.add(group);
            owners.add(rearKnuckle);
        }));
        groups.add(definition.couplers().front().group());
        owners.add(frontCoupler);
        groups.add(definition.couplers().rear().group());
        owners.add(rearCoupler);
        groups.add(front.group());
        owners.add(frontFrame);
        groups.add(rear.group());
        owners.add(rearFrame);
        // (A fan's rotor spins, and a lid swings: they're nothing to stand on.)
        Set<Integer> bare = new HashSet<>();
        for (int i = 0; i < fans; i++) {
            bare.add(firstFan + i);
        }
        for (int i = 0; i < ports.size(); i++) {
            bare.add(firstLid + i);
        }
        List<Piece> pieces = pieces(obj, groups, owners, count, body, bare);

        int frontAxles = front.axles().size(), rearAxles = rear.axles().size();
        return new StockModel(pieces.get(body),
                new Truck(pieces.get(frontFrame), List.copyOf(pieces.subList(0, frontAxles))),
                new Truck(pieces.get(rearFrame), List.copyOf(pieces.subList(frontAxles, frontAxles + rearAxles))),
                pieces.get(frontCoupler), pieces.get(rearCoupler), pieces.get(frontKnuckle), pieces.get(rearKnuckle),
                List.copyOf(pieces.subList(firstDoor, firstDoor + definition.doors().size())), pieces.get(chair),
                List.copyOf(pieces.subList(firstLever, firstLever + levers.size())), List.copyOf(pieces.subList(firstFan, firstFan + fans)),
                List.copyOf(pieces.subList(firstGoods, firstGoods + goods)), List.copyOf(pieces.subList(firstLid, firstLid + ports.size())));
    }

    // A model that isn't stock, by its groups: a piece for each group, in their order, and a last one for whatever is in
    // none of them. An object goes in the first group it's in, so a group inside another (arm.boom in arm) goes first.
    // Those in bare have no solid parts: they're only drawn.
    public static List<Piece> read(BufferedReader obj, List<String> groups, Set<String> bare) throws IOException {
        List<Integer> owners = new ArrayList<>();
        Set<Integer> bareOwners = new HashSet<>();
        for (int i = 0; i < groups.size(); i++) {
            owners.add(i);
            if (bare.contains(groups.get(i))) {
                bareOwners.add(i);
            }
        }
        return pieces(obj, groups, owners, groups.size() + 1, groups.size(), bareOwners);
    }

    // Reads an OBJ into count pieces: an object goes in the piece its first group is owned by (see pieceOf), or in body.
    private static List<Piece> pieces(BufferedReader obj, List<String> groups, List<Integer> owners, int count, int body, Set<Integer> bare)
            throws IOException {
        List<FloatList> solid = new ArrayList<>(), open = new ArrayList<>();
        List<List<StockCollision.Box>> boxes = new ArrayList<>(), bars = new ArrayList<>(), slants = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            solid.add(new FloatList());
            open.add(new FloatList());
            boxes.add(new ArrayList<>());
            bars.add(new ArrayList<>());
            slants.add(new ArrayList<>());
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
                        finish(object, edges, solid.get(piece), open.get(piece), boxes.get(piece), bars.get(piece), slants.get(piece));
                        piece = pieceOf(groups, owners, body, words.length > 1 ? words[1] : "");
                    }
                    case "f" -> face(object, edges, words, positions, uvs);
                    default -> {}
                }
            } catch (RuntimeException e) {
                throw new IOException("Line " + lineNumber + " can't be read: " + line, e);
            }
        }

        finish(object, edges, solid.get(piece), open.get(piece), boxes.get(piece), bars.get(piece), slants.get(piece));

        List<Piece> pieces = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            // The bars that make ladders are ladders; the rest are rails, and solid. So are the slanted rails, but for a
            // ladder's stiles.
            List<StockCollision.Ladder> ladders = ladders(bars.get(i));
            boxes.get(i).addAll(bars.get(i));
            for (StockCollision.Box slant : slants.get(i)) {
                boolean stile = false;
                for (StockCollision.Ladder ladder : ladders) {
                    StockCollision.Box space = ladder.space();
                    stile |= slant.minX() < space.maxX() + STILE && slant.maxX() > space.minX() - STILE && slant.minY() < space.maxY() + STILE
                            && slant.maxY() > space.minY() - STILE && slant.minZ() < space.maxZ() + STILE && slant.maxZ() > space.minZ() - STILE;
                }
                if (!stile) {
                    boxes.get(i).add(slant);
                }
            }
            boolean drawnOnly = bare.contains(i);
            pieces.add(new Piece(solid.get(i).mesh(), open.get(i).mesh(), drawnOnly ? List.of() : List.copyOf(boxes.get(i)), drawnOnly ? List.of() : List.copyOf(ladders)));
        }
        return pieces;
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
    // the next object starts. One that's a solid part adds its boxes, or, a thin bar, goes with the bars.
    private static void finish(FloatList object, Map<Edge, Integer> edges, FloatList solid, FloatList open, List<StockCollision.Box> boxes,
            List<StockCollision.Box> bars, List<StockCollision.Box> slants) {
        boolean closed = !edges.isEmpty();
        for (Map.Entry<Edge, Integer> edge : edges.entrySet()) {
            if (!edge.getValue().equals(edges.get(edge.getKey().back()))) {
                closed = false;
                break;
            }
        }
        object.parts(boxes, bars, slants, closed);
        (closed ? solid : open).add(object);
        object.clear();
        edges.clear();
    }

    // Takes the ladders out of a piece's bars: each run of three or more, every one a rung's rise above the last and
    // nearly over it, is a ladder. The bars left are no ladder's. A ladder is climbed from the side of the stock it's on:
    // its rungs are thin the way that's across them, and out is away from the stock's middle that way.
    private static List<StockCollision.Ladder> ladders(List<StockCollision.Box> bars) {
        List<StockCollision.Box> left = new ArrayList<>(bars);
        List<StockCollision.Ladder> ladders = new ArrayList<>();
        left.sort(java.util.Comparator.comparingDouble(StockCollision.Box::minY));
        bars.clear();
        while (!left.isEmpty()) {
            List<StockCollision.Box> run = new ArrayList<>(List.of(left.removeFirst()));
            for (int i = 0; i < left.size(); i++) {
                StockCollision.Box last = run.getLast(), next = left.get(i);
                double rise = next.minY() - last.minY();
                // (Both its ends near the last one's, each way: a rail that runs the length of a tank at a rung's height
                // is no rung, though it passes behind the ladder.)
                if (rise >= RUNG_RISE_MIN && rise <= RUNG_RISE_MAX && Math.abs(next.minX() - last.minX()) <= RUNG_SHIFT && Math.abs(next.maxX() - last.maxX()) <= RUNG_SHIFT
                        && Math.abs(next.minZ() - last.minZ()) <= RUNG_SHIFT && Math.abs(next.maxZ() - last.maxZ()) <= RUNG_SHIFT) {
                    run.add(left.remove(i--));
                }
            }
            if (run.size() < 3) {
                bars.addAll(run);
                continue;
            }
            StockCollision.Box first = run.getFirst();
            int axis = first.maxX() - first.minX() <= first.maxZ() - first.minZ() ? 0 : 2;
            int out = (axis == 0 ? first.minX() + first.maxX() : first.minZ() + first.maxZ()) < 0 ? -1 : 1;
            double minX = Double.POSITIVE_INFINITY, minZ = minX, maxX = Double.NEGATIVE_INFINITY, maxZ = maxX;
            double[] heights = new double[run.size()], faces = new double[run.size()];
            for (int i = 0; i < run.size(); i++) {
                StockCollision.Box rung = run.get(i);
                minX = Math.min(minX, rung.minX());
                maxX = Math.max(maxX, rung.maxX());
                minZ = Math.min(minZ, rung.minZ());
                maxZ = Math.max(maxZ, rung.maxZ());
                heights[i] = rung.minY();
                faces[i] = axis == 0 ? (out > 0 ? rung.maxX() : rung.minX()) : (out > 0 ? rung.maxZ() : rung.minZ());
            }
            ladders.add(new StockCollision.Ladder(new StockCollision.Box(minX, first.minY(), minZ, maxX, run.getLast().maxY(), maxZ), axis, out, heights, faces));
        }
        return ladders;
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

        // Adds these quads' solid parts: nothing for a post or a stub (see THIN and RAIL). For what mostly fills the box
        // round it (FILL), that box, or for a drum three boxes; or, for a thin bar, the box goes with the bars. How much
        // they fill is the sum of the pyramids from the box's middle to each face, which the faces' winding makes come
        // out right, and nearly right for a shell that's open at its ends.
        // A shape that's shut all round but isn't a box's (it fills less than BLOCK of the box round it: a hood that
        // tapers to a point, a deck with its corners cut off, a door hung across a corner, a windshield that leans) is
        // cut into slices along the stock or across it, each the box round its own part of the shape: so there's room
        // to stand beside the point, and the door and the glass are in the way where they are and nowhere else.
        void parts(List<StockCollision.Box> boxes, List<StockCollision.Box> bars, List<StockCollision.Box> slants, boolean closed) {
            if (size == 0) {
                return;
            }
            double[] min = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY};
            double[] max = {Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};
            for (int vertex = 0; vertex < size; vertex += STRIDE) {
                for (int axis = 0; axis < 3; axis++) {
                    min[axis] = Math.min(min[axis], values[vertex + axis]);
                    max[axis] = Math.max(max[axis], values[vertex + axis]);
                }
            }
            double[] middle = {(min[0] + max[0]) / 2, (min[1] + max[1]) / 2, (min[2] + max[2]) / 2};
            double volume = 0;
            for (int quad = 0; quad + 4 * STRIDE <= size; quad += 4 * STRIDE) {
                volume += pyramid(middle, quad, quad + STRIDE, quad + 2 * STRIDE) + pyramid(middle, quad, quad + 2 * STRIDE, quad + 3 * STRIDE);
            }
            double x = max[0] - min[0], y = max[1] - min[1], z = max[2] - min[2];
            double fill = x * y * z <= 0 ? 0 : Math.abs(volume) / (x * y * z);
            boolean postOrStub = Math.min(x, z) < THIN && Math.max(x, z) < RAIL;
            if (postOrStub) {
                return;
            }
            if (fill < FILL) {
                // A slanted rail, or a thin sheet standing some other way than square to the stock.
                if (!slant(slants, min, max) && closed && Math.max(x, z) >= RAIL) {
                    sections(boxes, min, max, true);
                }
                return;
            }
            StockCollision.Box box = new StockCollision.Box(min[0], min[1], min[2], max[0], max[1], max[2]);
            if (y <= RUNG_HEIGHT && Math.min(x, z) <= RUNG_DEPTH && Math.max(x, z) >= RAIL) {
                bars.add(box);
                return;
            }
            // A drum lies along the axis its two like sizes aren't on.
            double[] sizes = {x, y, z};
            for (int along = 0; along < 3 && fill < BLOCK; along++) {
                int a = (along + 1) % 3, b = (along + 2) % 3;
                if (sizes[a] >= DRUM && sizes[b] >= DRUM && Math.abs(sizes[a] - sizes[b]) <= ROUND * Math.max(sizes[a], sizes[b]) && round(middle, sizes, a, b)) {
                    // Eight sides: the full width at 0.414 of the height, 0.707 of both, and 0.414 of the width at the
                    // full height.
                    for (double[] share : new double[][] {{1, 0.414}, {0.707, 0.707}, {0.414, 1}}) {
                        double[] low = min.clone(), high = max.clone();
                        low[a] = middle[a] - sizes[a] / 2 * share[0];
                        high[a] = middle[a] + sizes[a] / 2 * share[0];
                        low[b] = middle[b] - sizes[b] / 2 * share[1];
                        high[b] = middle[b] + sizes[b] / 2 * share[1];
                        boxes.add(new StockCollision.Box(low[0], low[1], low[2], high[0], high[1], high[2]));
                    }
                    return;
                }
            }
            if (closed && fill < BLOCK && Math.max(x, z) >= RAIL) {
                sections(boxes, min, max, false);
                return;
            }
            boxes.add(box);
        }

        // Whether the shape is round seen along an axis, as a drum is: none of its corners is out in a corner of the
        // box round it, the other two ways (a and b). On a circle each is 1 from the middle, measured in half sizes; on
        // an eight-sided drum, 1.08; a box's own corner is 1.41. (So a hood that's as wide as it's high, and tapers
        // enough to fill no more of its box than a drum would, isn't one.)
        private boolean round(double[] middle, double[] sizes, int a, int b) {
            for (int vertex = 0; vertex < size; vertex += STRIDE) {
                double across = (values[vertex + a] - middle[a]) / (sizes[a] / 2), up = (values[vertex + b] - middle[b]) / (sizes[b] / 2);
                if (across * across + up * up > CORNER * CORNER) {
                    return false;
                }
            }
            return true;
        }

        // Adds a shape cut into slices, SLICE thick or a little more, along whichever of across and along the stock it's
        // longer: each slice the box round what of the shape is in it. A thin one (a sheet) is cut into layers that
        // thick too, so a sheet that leans is boxes no thicker than it leans in a layer.
        private void sections(List<StockCollision.Box> boxes, double[] min, double[] max, boolean thin) {
            int along = max[0] - min[0] >= max[2] - min[2] ? 0 : 2;
            int slices = Math.max(1, (int) Math.floor((max[along] - min[along]) / SLICE + 1e-9));
            int layers = thin ? Math.max(1, (int) Math.floor((max[1] - min[1]) / SLICE + 1e-9)) : 1;
            for (int slice = 0; slice < slices; slice++) {
                double from = min[along] + (max[along] - min[along]) * slice / slices, to = min[along] + (max[along] - min[along]) * (slice + 1) / slices;
                for (int layer = 0; layer < layers; layer++) {
                    double foot = min[1] + (max[1] - min[1]) * layer / layers, head = min[1] + (max[1] - min[1]) * (layer + 1) / layers;
                    double[] low = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY};
                    double[] high = {Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};
                    for (int quad = 0; quad + 4 * STRIDE <= size; quad += 4 * STRIDE) {
                        List<double[]> corners = new ArrayList<>(4);
                        for (int corner = 0; corner < 4; corner++) {
                            int at = quad + corner * STRIDE;
                            corners.add(new double[] {values[at], values[at + 1], values[at + 2]});
                        }
                        corners = within(within(corners, along, from, 1), along, to, -1);
                        if (thin) {
                            corners = within(within(corners, 1, foot, 1), 1, head, -1);
                        }
                        for (double[] corner : corners) {
                            for (int axis = 0; axis < 3; axis++) {
                                low[axis] = Math.min(low[axis], corner[axis]);
                                high[axis] = Math.max(high[axis], corner[axis]);
                            }
                        }
                    }
                    if (low[0] <= high[0]) {
                        boxes.add(new StockCollision.Box(low[0], low[1], low[2], high[0], high[1], high[2]));
                    }
                }
            }
        }

        // What of a flat face is to one side of a place along an axis: at or past it (way 1) or at or short of it
        // (way -1). The face's corners in order, cut where its edges cross.
        private static List<double[]> within(List<double[]> corners, int axis, double at, int way) {
            List<double[]> kept = new ArrayList<>(corners.size() + 2);
            for (int i = 0; i < corners.size(); i++) {
                double[] a = corners.get(i), b = corners.get((i + 1) % corners.size());
                double da = (a[axis] - at) * way, db = (b[axis] - at) * way;
                if (da >= 0) {
                    kept.add(a);
                }
                if (da > 0 && db < 0 || da < 0 && db > 0) {
                    double share = da / (da - db);
                    kept.add(new double[] {a[0] + (b[0] - a[0]) * share, a[1] + (b[1] - a[1]) * share, a[2] + (b[2] - a[2]) * share});
                }
            }
            return kept;
        }

        // Adds these quads as a slanted rail, if that's what they are: a straight bar whose corners are all at its two
        // ends, each end no more than PIPE across, running at least RAIL across or along the stock (a post leans less
        // than that). It's cut into lengths of SLICE along the way it's longest, each a box round its part of the bar.
        private boolean slant(List<StockCollision.Box> slants, double[] min, double[] max) {
            double[] sizes = {max[0] - min[0], max[1] - min[1], max[2] - min[2]};
            if (Math.max(sizes[0], sizes[2]) < RAIL) {
                return false;
            }
            int along = sizes[0] >= sizes[1] && sizes[0] >= sizes[2] ? 0 : sizes[1] >= sizes[2] ? 1 : 2;
            double[][] low = new double[2][3], high = new double[2][3];
            for (int end = 0; end < 2; end++) {
                java.util.Arrays.fill(low[end], Double.POSITIVE_INFINITY);
                java.util.Arrays.fill(high[end], Double.NEGATIVE_INFINITY);
            }
            for (int vertex = 0; vertex < size; vertex += STRIDE) {
                double share = (values[vertex + along] - min[along]) / sizes[along];
                if (share > 0.25 && share < 0.75) {
                    return false;
                }
                int end = share <= 0.25 ? 0 : 1;
                for (int axis = 0; axis < 3; axis++) {
                    low[end][axis] = Math.min(low[end][axis], values[vertex + axis]);
                    high[end][axis] = Math.max(high[end][axis], values[vertex + axis]);
                }
            }
            for (int axis = 0; axis < 3; axis++) {
                if (axis != along && (high[0][axis] - low[0][axis] > PIPE || high[1][axis] - low[1][axis] > PIPE)) {
                    return false;
                }
            }
            int slices = Math.max(1, (int) Math.ceil(sizes[along] / SLICE));
            for (int slice = 0; slice < slices; slice++) {
                double from = (double) slice / slices, to = (slice + 1.0) / slices;
                double[] a = new double[3], b = new double[3];
                for (int axis = 0; axis < 3; axis++) {
                    if (axis == along) {
                        a[axis] = min[axis] + from * sizes[axis];
                        b[axis] = min[axis] + to * sizes[axis];
                    } else {
                        a[axis] = Math.min(low[0][axis] + (low[1][axis] - low[0][axis]) * from, low[0][axis] + (low[1][axis] - low[0][axis]) * to);
                        b[axis] = Math.max(high[0][axis] + (high[1][axis] - high[0][axis]) * from, high[0][axis] + (high[1][axis] - high[0][axis]) * to);
                    }
                }
                slants.add(new StockCollision.Box(a[0], a[1], a[2], b[0], b[1], b[2]));
            }
            return true;
        }

        // The signed volume of the pyramid from a point to the triangle of the vertices starting at a, b and c.
        private double pyramid(double[] from, int a, int b, int c) {
            double ax = values[a] - from[0], ay = values[a + 1] - from[1], az = values[a + 2] - from[2];
            double bx = values[b] - from[0], by = values[b + 1] - from[1], bz = values[b + 2] - from[2];
            double cx = values[c] - from[0], cy = values[c + 1] - from[1], cz = values[c + 2] - from[2];
            return (ax * (by * cz - bz * cy) + ay * (bz * cx - bx * cz) + az * (bx * cy - by * cx)) / 6;
        }

        Mesh mesh() {
            return new Mesh(java.util.Arrays.copyOf(values, size));
        }
    }
}
