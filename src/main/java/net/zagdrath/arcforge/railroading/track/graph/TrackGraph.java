/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.graph;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.jspecify.annotations.Nullable;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.track.TrackBlockEntity;
import net.zagdrath.arcforge.railroading.track.TrackConnection;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.TrackSelection;
import net.zagdrath.arcforge.railroading.track.TrackShape;
import net.zagdrath.arcforge.railroading.track.geom.Bezier;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.ReversedPath;
import net.zagdrath.arcforge.railroading.track.geom.StraightPath;
import net.zagdrath.arcforge.railroading.track.geom.TrackPath;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// The track graph of one dimension, saved with it, for trains to find their way without the track's chunks loaded.
//
// Its vertices are the track blocks where something happens: a curve leaves (or several, at a junction), two lines cross,
// or a line ends. Its edges are the straight runs of track between vertices on a line, and the curves. Every block of a
// line is either a vertex or inside exactly one straight edge. A joint (TrackJointBlock, a point on a curve where others
// leave it) is a vertex too, with curves at its ends and on no line.
//
// It's kept up to date a change at a time (see TrackGraphs): when the track at a block changes, the edges through it and
// its eight neighbours along the four lines are taken out, and those stretches of line are put back together from what
// the world now has there, and from what the graph knew about the rest of each edge. A stretch that doesn't reach a
// vertex at each end (track the graph hasn't seen yet, as in a world from before it, or a structure) is followed along
// its line through the loaded world until it does. It never loads a chunk: what it can't see, it keeps.
//
// At a junction, each end's switch picks the route a train takes (route); it's the first route until it's set.
public final class TrackGraph extends SavedData {
    // A straight edge: steps block steps from vertex a along dir, its line's positive direction, to vertex b.
    public record Straight(BlockPos a, Dir8 dir, int steps) {
        public BlockPos b() {
            return TrackNodes.step(a, dir, steps);
        }

        public TrackShape line() {
            return TrackShape.of(dir);
        }

        public double length() {
            return steps * dir.stepLength();
        }

        public BlockPos at(int step) {
            return TrackNodes.step(a, dir, step);
        }
    }

    // A way on from a node end: the path from that node, and the vertex it reaches with the end it arrives by (the
    // direction out of that vertex, back along the route).
    public record Route(TrackPath path, BlockPos far, Dir8 farDir) {}

    // The furthest a stretch is followed through the world, in blocks.
    private static final int MAX_WALK = 4096;

    private record LineKey(BlockPos pos, TrackShape line) {}

    private record SwitchKey(BlockPos pos, Dir8 dir) {}

    private record RouteKey(BlockPos far, Dir8 farDir) {}

    // Each line's blocks in order: a line is one of the parallel rows of a shape, at one height.
    private record Row(TrackShape line, int y, int across) {}

    private static final Codec<Dir8> DIR = TrackSelection.DIR8_CODEC;
    private static final Codec<Vec3d> VEC = RecordCodecBuilder.create(i -> i.group(
            Codec.DOUBLE.fieldOf("x").forGetter(Vec3d::x),
            Codec.DOUBLE.fieldOf("y").forGetter(Vec3d::y),
            Codec.DOUBLE.fieldOf("z").forGetter(Vec3d::z)
    ).apply(i, Vec3d::new));
    private static final Codec<Straight> STRAIGHT = RecordCodecBuilder.create(i -> i.group(
            BlockPos.CODEC.fieldOf("a").forGetter(Straight::a),
            DIR.fieldOf("dir").forGetter(Straight::dir),
            Codec.INT.fieldOf("steps").forGetter(Straight::steps)
    ).apply(i, Straight::new));
    private static final Codec<Bezier> BEZIER = RecordCodecBuilder.create(i -> i.group(
            VEC.fieldOf("p0").forGetter(Bezier::p0),
            VEC.fieldOf("p1").forGetter(Bezier::p1),
            VEC.fieldOf("p2").forGetter(Bezier::p2),
            VEC.fieldOf("p3").forGetter(Bezier::p3)
    ).apply(i, Bezier::new));
    private static final Codec<TrackConnection> CURVE = RecordCodecBuilder.create(i -> i.group(
            BlockPos.CODEC.fieldOf("a").forGetter(TrackConnection::a),
            DIR.fieldOf("a_dir").forGetter(TrackConnection::aDir),
            BlockPos.CODEC.fieldOf("b").forGetter(TrackConnection::b),
            DIR.fieldOf("b_dir").forGetter(TrackConnection::bDir),
            BEZIER.fieldOf("curve").forGetter(TrackConnection::bezier),
            Codec.INT.fieldOf("cost").forGetter(TrackConnection::cost),
            Codec.BOOL.optionalFieldOf("a_joint", false).forGetter(TrackConnection::aJoint),
            Codec.BOOL.optionalFieldOf("b_joint", false).forGetter(TrackConnection::bJoint)
    ).apply(i, (a, aDir, b, bDir, curve, cost, aJoint, bJoint) -> new TrackConnection(a, aDir, aJoint, b, bDir, bJoint, curve, cost)));
    private record Switch(BlockPos pos, Dir8 dir, BlockPos far, Dir8 farDir) {}
    private static final Codec<Switch> SWITCH = RecordCodecBuilder.create(i -> i.group(
            BlockPos.CODEC.fieldOf("pos").forGetter(Switch::pos),
            DIR.fieldOf("dir").forGetter(Switch::dir),
            BlockPos.CODEC.fieldOf("far").forGetter(Switch::far),
            DIR.fieldOf("far_dir").forGetter(Switch::farDir)
    ).apply(i, Switch::new));
    public static final Codec<TrackGraph> CODEC = RecordCodecBuilder.create(i -> i.group(
            BlockPos.CODEC.listOf().fieldOf("vertices").forGetter(g -> List.copyOf(g.vertices)),
            STRAIGHT.listOf().fieldOf("straights").forGetter(g -> List.copyOf(g.straights)),
            CURVE.listOf().fieldOf("curves").forGetter(g -> List.copyOf(g.curves)),
            SWITCH.listOf().fieldOf("switches").forGetter(TrackGraph::switchList)
    ).apply(i, TrackGraph::new));
    public static final SavedDataType<TrackGraph> TYPE = new SavedDataType<>(ArcforgeRailroading.id("track_graph"), TrackGraph::new, CODEC);

    private final Set<BlockPos> vertices = new HashSet<>();
    private final Set<Straight> straights = new HashSet<>();
    private final Set<TrackConnection> curves = new HashSet<>();
    private final Map<SwitchKey, RouteKey> switches = new HashMap<>();
    // Indexes, rebuilt on load: the straight edge each block inside one belongs to, and the edges at each vertex.
    private final Map<LineKey, Straight> inside = new HashMap<>();
    private final Map<BlockPos, Set<Straight>> straightsAt = new HashMap<>();
    private final Map<BlockPos, Set<TrackConnection>> curvesAt = new HashMap<>();
    // Blocks whose track changed, for TrackGraphs to apply at the end of the tick. Not saved: a block the graph doesn't
    // know is added when its chunk loads.
    final Set<BlockPos> dirty = new LinkedHashSet<>();

    public TrackGraph() {}

    private TrackGraph(List<BlockPos> vertices, List<Straight> straights, List<TrackConnection> curves, List<Switch> switches) {
        this.vertices.addAll(vertices);
        straights.forEach(this::addStraight);
        curves.forEach(this::addCurve);
        switches.forEach(s -> this.switches.put(new SwitchKey(s.pos(), s.dir()), new RouteKey(s.far(), s.farDir())));
    }

    public static TrackGraph get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(TYPE);
    }

    // What the graph holds.

    public Set<BlockPos> vertices() {
        return Set.copyOf(vertices);
    }

    public Set<Straight> straights() {
        return Set.copyOf(straights);
    }

    public Set<TrackConnection> curves() {
        return Set.copyOf(curves);
    }

    public boolean isVertex(BlockPos pos) {
        return vertices.contains(pos);
    }

    // Whether the graph has the block at pos on a line of this shape, as a vertex or inside a straight edge.
    public boolean knows(BlockPos pos, TrackShape line) {
        return vertices.contains(pos) || inside.containsKey(new LineKey(pos, line));
    }

    // Every way on from the node end at pos facing dir: its curves (in order of the vertex they reach) then the straight
    // edge, from pos. pos may be inside a straight edge too, which has the one way on, to that edge's end. Empty at a
    // dead end, or when the graph doesn't have track there.
    public List<Route> routes(BlockPos pos, Dir8 dir) {
        List<Route> routes = new ArrayList<>();
        TrackShape line = TrackShape.of(dir);
        Straight through = inside.get(new LineKey(pos, line));
        if (through != null) {
            int step = stepOf(through, pos);
            boolean forward = dir == through.dir();
            int left = forward ? through.steps() - step : step;
            routes.add(new Route(new StraightPath(TrackNodes.anchor(pos), dir.unit(), left * dir.stepLength()),
                    forward ? through.b() : through.a(), dir.opposite()));
            return routes;
        }
        List<TrackConnection> leaving = new ArrayList<>();
        for (TrackConnection curve : curvesAt.getOrDefault(pos, Set.of())) {
            if (curve.leavingDir(pos) == dir) {
                leaving.add(curve);
            }
        }
        leaving.sort(Comparator.comparingLong(curve -> curve.other(pos).asLong()));
        for (TrackConnection curve : leaving) {
            BlockPos far = curve.other(pos);
            routes.add(new Route(curve.a().equals(pos) ? curve : new ReversedPath(curve), far, curve.leavingDir(far)));
        }
        for (Straight straight : straightsAt.getOrDefault(pos, Set.of())) {
            if (straight.a().equals(pos) && dir == straight.dir()) {
                routes.add(new Route(new StraightPath(TrackNodes.anchor(pos), dir.unit(), straight.length()), straight.b(), dir.opposite()));
            } else if (straight.b().equals(pos) && dir == straight.dir().opposite()) {
                routes.add(new Route(new StraightPath(TrackNodes.anchor(pos), dir.unit(), straight.length()), straight.a(), dir.opposite()));
            }
        }
        return routes;
    }

    // The way a train goes on from the node end at pos facing dir: the one its switch is set to, or the first route.
    public @Nullable Route route(BlockPos pos, Dir8 dir) {
        List<Route> routes = routes(pos, dir);
        RouteKey set = switches.get(new SwitchKey(pos, dir));
        if (set != null) {
            for (Route route : routes) {
                if (route.far().equals(set.far()) && route.farDir() == set.farDir()) {
                    return route;
                }
            }
        }
        return routes.isEmpty() ? null : routes.getFirst();
    }

    // How far past the end of its track a position may be and still count as on it: rounding, not distance.
    private static final double POSITION_SLACK = 1e-6;

    // The position at the anchor of the track block at pos, facing dir, on the way a train goes on from there (route).
    // Null when the graph has no track there.
    public @Nullable TrackPosition positionAt(BlockPos pos, Dir8 dir) {
        if (!knows(pos, TrackShape.of(dir))) {
            return null;
        }
        Route route = route(pos, dir);
        return route == null || route.path() instanceof StraightPath ? TrackPosition.straight(pos, dir, 0)
                : TrackPosition.curve(pos, dir, route.far(), route.farDir(), 0);
    }

    // The track a position is on, as the route from its block: the straight edge along its line, or its curve. At the
    // very end of a line that's a route of no length. Null when the track is gone, or stops short of the position.
    public @Nullable Route locate(TrackPosition position) {
        BlockPos pos = position.pos();
        Dir8 dir = position.dir();
        if (position.s() < -POSITION_SLACK) {
            return null;
        }
        for (Route route : routes(pos, dir)) {
            boolean straight = route.path() instanceof StraightPath;
            boolean match = position.curve().map(curve -> !straight && route.far().equals(curve.to()) && route.farDir() == curve.toDir())
                    .orElse(straight);
            if (match) {
                return position.s() <= route.path().length() + POSITION_SLACK ? route : null;
            }
        }
        if (position.curve().isEmpty() && position.s() <= POSITION_SLACK && knows(pos, TrackShape.of(dir))) {
            return new Route(new StraightPath(anchor(pos), dir.unit(), 0), pos, dir.opposite());
        }
        return null;
    }

    // Where the track of the vertex at pos is: the middle of a track block, or a joint's own point, which its curves end
    // at.
    private Vec3d anchor(BlockPos pos) {
        for (TrackConnection curve : curvesAt.getOrDefault(pos, Set.of())) {
            if (curve.jointAt(pos)) {
                return curve.end(pos);
            }
        }
        return TrackNodes.anchor(pos);
    }

    // The same place as a position, facing the other way: measured from the block (or the curve's node) that was ahead
    // of it. Null when the position isn't on track the graph has.
    public @Nullable TrackPosition turned(TrackPosition position) {
        Route route = locate(position);
        if (route == null) {
            return null;
        }
        if (position.curve().isPresent()) {
            return TrackPosition.curve(route.far(), route.farDir(), position.pos(), position.dir(), Math.max(0, route.path().length() - position.s()));
        }
        Dir8 dir = position.dir();
        return position.s() <= POSITION_SLACK ? TrackPosition.straight(position.pos(), dir.opposite(), 0)
                : TrackPosition.straight(TrackNodes.step(position.pos(), dir, 1), dir.opposite(), Math.max(0, dir.stepLength() - position.s()));
    }

    // Sets the switch at the node end at pos facing dir to the route reaching far by its end farDir. Says whether there
    // is such a route.
    public boolean setSwitch(BlockPos pos, Dir8 dir, BlockPos far, Dir8 farDir) {
        for (Route route : routes(pos, dir)) {
            if (route.far().equals(far) && route.farDir() == farDir) {
                switches.put(new SwitchKey(pos.immutable(), dir), new RouteKey(far.immutable(), farDir));
                setDirty();
                return true;
            }
        }
        return false;
    }

    // Sets the switch at the node end at pos facing dir to the route along this curve, or straight on when it's null.
    public boolean setSwitchTo(BlockPos pos, Dir8 dir, @Nullable TrackConnection curve) {
        for (Route route : routes(pos, dir)) {
            boolean match = curve == null ? route.path() instanceof StraightPath
                    : route.far().equals(curve.other(pos)) && route.farDir() == curve.leavingDir(curve.other(pos));
            if (match) {
                switches.put(new SwitchKey(pos.immutable(), dir), new RouteKey(route.far().immutable(), route.farDir()));
                setDirty();
                return true;
            }
        }
        return false;
    }

    // The vertices joined to the track at pos, by any route: the network a train on it could reach. Empty when the graph
    // doesn't have track there.
    public Set<BlockPos> network(BlockPos pos) {
        Set<BlockPos> found = new HashSet<>();
        Deque<BlockPos> queue = new ArrayDeque<>();
        if (vertices.contains(pos)) {
            queue.add(pos);
        } else {
            for (TrackShape line : TrackShape.values()) {
                Straight straight = inside.get(new LineKey(pos, line));
                if (straight != null) {
                    queue.add(straight.a());
                }
            }
        }
        while (!queue.isEmpty()) {
            BlockPos vertex = queue.poll();
            if (!found.add(vertex)) {
                continue;
            }
            for (Straight straight : straightsAt.getOrDefault(vertex, Set.of())) {
                queue.add(straight.a().equals(vertex) ? straight.b() : straight.a());
            }
            for (TrackConnection curve : curvesAt.getOrDefault(vertex, Set.of())) {
                queue.add(curve.other(vertex));
            }
        }
        return found;
    }

    // Keeping it up to date.

    // Applies a change to the track at pos (see the class comment). Blocks that aren't loaded keep what the graph knew of
    // them. TrackGraphs calls this for every change; it's public for tests and for rebuilding a graph by hand.
    public void apply(ServerLevel level, BlockPos pos) {
        List<BlockPos> around = new ArrayList<>();
        around.add(pos.immutable());
        for (Dir8 dir : Dir8.values()) {
            around.add(TrackNodes.step(pos, dir, 1));
        }
        // What the world has now, worked out before any edge comes out (the neighbours of blocks that aren't loaded are
        // looked up in the graph).
        Map<BlockPos, Boolean> isVertex = new HashMap<>();
        Map<LineKey, Boolean> runs = new HashMap<>();
        for (BlockPos q : around) {
            if (!level.isLoaded(q)) {
                continue;
            }
            isVertex.put(q, vertexAt(level, q));
            for (TrackShape line : TrackShape.values()) {
                runs.put(new LineKey(q, line), TrackNodes.runsAlong(level, q, line));
            }
        }
        // The straight edges through or ending at those blocks come out, and their stretches of line are laid out again:
        // the blocks inside them are still plain track and their far ends still vertices, except where the world now says
        // otherwise.
        Set<Straight> removed = new HashSet<>();
        for (BlockPos q : around) {
            straightsAt.getOrDefault(q, Set.of()).forEach(removed::add);
            for (TrackShape line : TrackShape.values()) {
                Straight straight = inside.get(new LineKey(q, line));
                if (straight != null) {
                    removed.add(straight);
                }
            }
        }
        removed.forEach(this::removeStraight);
        Map<Row, TreeMap<Integer, Boolean>> rows = new HashMap<>();
        for (Straight straight : removed) {
            for (int k = 0; k <= straight.steps(); k++) {
                BlockPos at = straight.at(k);
                put(rows, at, straight.line(), k == 0 || k == straight.steps());
            }
        }
        for (BlockPos q : around) {
            Boolean vertex = isVertex.get(q);
            if (vertex == null) {
                continue;
            }
            if (vertex) {
                vertices.add(q);
            } else {
                vertices.remove(q);
            }
            for (TrackShape line : TrackShape.values()) {
                if (runs.get(new LineKey(q, line))) {
                    put(rows, q, line, vertex);
                } else {
                    TreeMap<Integer, Boolean> row = rows.get(row(q, line));
                    if (row != null) {
                        row.remove(index(q, line));
                    }
                }
            }
        }
        for (Map.Entry<Row, TreeMap<Integer, Boolean>> entry : List.copyOf(rows.entrySet())) {
            if (!entry.getValue().isEmpty()) {
                extend(level, entry.getKey(), entry.getValue(), -1);
                extend(level, entry.getKey(), entry.getValue(), 1);
            }
        }
        // Each row's stretch: a straight edge between each pair of vertices with unbroken track between.
        rows.forEach((row, blocks) -> {
            Integer from = null, previous = null;
            for (Map.Entry<Integer, Boolean> block : blocks.entrySet()) {
                int index = block.getKey();
                if (previous != null && index != previous + 1) {
                    from = null;
                }
                if (block.getValue()) {
                    if (from != null) {
                        addStraight(new Straight(position(row, from), row.line().positive(), index - from));
                    }
                    from = index;
                }
                previous = index;
            }
        });
        // The curves at the loaded blocks are read again from their block entities.
        for (BlockPos q : around) {
            if (!isVertex.containsKey(q)) {
                continue;
            }
            for (TrackConnection curve : List.copyOf(curvesAt.getOrDefault(q, Set.of()))) {
                removeCurve(curve);
            }
            if (TrackNodes.nodeAt(level, q) instanceof TrackBlockEntity node) {
                node.connections().forEach(this::addCurve);
            }
        }
        switches.keySet().removeIf(key -> !vertices.contains(key.pos()));
        setDirty();
    }

    // Follows a stretch of a row from its end in direction sign (-1 or 1) until it reaches a vertex or the track stops:
    // through loaded blocks, reading the world (and a vertex's curves), and past blocks that aren't loaded only along a
    // straight edge the graph has there, which comes out and joins the stretch.
    private void extend(ServerLevel level, Row row, TreeMap<Integer, Boolean> blocks, int sign) {
        TrackShape line = row.line();
        for (int guard = 0; guard < MAX_WALK; guard++) {
            int end = sign < 0 ? blocks.firstKey() : blocks.lastKey();
            if (blocks.get(end)) {
                return;
            }
            BlockPos next = position(row, end + sign);
            Set<Straight> there = new HashSet<>(straightsAt.getOrDefault(next, Set.of()));
            there.removeIf(straight -> straight.line() != line);
            Straight through = inside.get(new LineKey(next, line));
            if (through != null) {
                there.add(through);
            }
            for (Straight straight : there) {
                removeStraight(straight);
                for (int k = 0; k <= straight.steps(); k++) {
                    blocks.putIfAbsent(index(straight.at(k), line), k == 0 || k == straight.steps());
                }
            }
            if (level.isLoaded(next)) {
                if (!TrackNodes.runsAlong(level, next, line)) {
                    return;
                }
                boolean vertex = vertexAt(level, next);
                blocks.put(end + sign, vertex);
                if (vertex) {
                    vertices.add(next);
                    if (TrackNodes.nodeAt(level, next) instanceof TrackBlockEntity node) {
                        node.connections().forEach(this::addCurve);
                    }
                } else {
                    vertices.remove(next);
                }
            } else if (there.isEmpty()) {
                return;
            }
        }
    }

    // Whether the block at q is a vertex: track with curves, a crossing, or the end of a line. A neighbour that isn't
    // loaded is looked up in the graph.
    private boolean vertexAt(ServerLevel level, BlockPos q) {
        TrackShape shape = TrackNodes.shapeAt(level, q);
        if (shape == null) {
            return TrackNodes.isJoint(level, q);
        }
        if (TrackNodes.isCrossing(level, q)) {
            return true;
        }
        if (TrackNodes.nodeAt(level, q) instanceof TrackBlockEntity node && node.hasConnections()) {
            return true;
        }
        for (Dir8 dir : new Dir8[] {shape.positive(), shape.positive().opposite()}) {
            BlockPos next = TrackNodes.step(q, dir, 1);
            if (level.isLoaded(next) ? !TrackNodes.runsAlong(level, next, shape) : !knows(next, shape)) {
                return true;
            }
        }
        return false;
    }

    private static void put(Map<Row, TreeMap<Integer, Boolean>> rows, BlockPos pos, TrackShape line, boolean vertex) {
        rows.computeIfAbsent(row(pos, line), r -> new TreeMap<>()).put(index(pos, line), vertex);
    }

    // A block's row on a line, and its place along it, counting in the line's positive direction.
    private static Row row(BlockPos pos, TrackShape line) {
        int across = switch (line) {
            case NORTH_SOUTH -> pos.getX();
            case EAST_WEST -> pos.getZ();
            case DIAG_NE_SW -> pos.getX() + pos.getZ();
            case DIAG_NW_SE -> pos.getX() - pos.getZ();
        };
        return new Row(line, pos.getY(), across);
    }

    private static int index(BlockPos pos, TrackShape line) {
        return line == TrackShape.NORTH_SOUTH ? pos.getZ() : pos.getX();
    }

    private static BlockPos position(Row row, int index) {
        return switch (row.line()) {
            case NORTH_SOUTH -> new BlockPos(row.across(), row.y(), index);
            case EAST_WEST -> new BlockPos(index, row.y(), row.across());
            case DIAG_NE_SW -> new BlockPos(index, row.y(), row.across() - index);
            case DIAG_NW_SE -> new BlockPos(index, row.y(), index - row.across());
        };
    }

    private static int stepOf(Straight straight, BlockPos pos) {
        return straight.dir().stepX() != 0 ? (pos.getX() - straight.a().getX()) / straight.dir().stepX()
                : (pos.getZ() - straight.a().getZ()) / straight.dir().stepZ();
    }

    private void addStraight(Straight straight) {
        if (!straights.add(straight)) {
            return;
        }
        for (int k = 1; k < straight.steps(); k++) {
            inside.put(new LineKey(straight.at(k), straight.line()), straight);
        }
        straightsAt.computeIfAbsent(straight.a(), p -> new HashSet<>()).add(straight);
        straightsAt.computeIfAbsent(straight.b(), p -> new HashSet<>()).add(straight);
    }

    private void removeStraight(Straight straight) {
        if (!straights.remove(straight)) {
            return;
        }
        for (int k = 1; k < straight.steps(); k++) {
            inside.remove(new LineKey(straight.at(k), straight.line()), straight);
        }
        removeFrom(straightsAt, straight.a(), straight);
        removeFrom(straightsAt, straight.b(), straight);
    }

    private void addCurve(TrackConnection curve) {
        if (curves.add(curve)) {
            curvesAt.computeIfAbsent(curve.a(), p -> new HashSet<>()).add(curve);
            curvesAt.computeIfAbsent(curve.b(), p -> new HashSet<>()).add(curve);
        }
    }

    private void removeCurve(TrackConnection curve) {
        if (curves.remove(curve)) {
            removeFrom(curvesAt, curve.a(), curve);
            removeFrom(curvesAt, curve.b(), curve);
        }
    }

    private static <T> void removeFrom(Map<BlockPos, Set<T>> map, BlockPos pos, T value) {
        Set<T> set = map.get(pos);
        if (set != null && set.remove(value) && set.isEmpty()) {
            map.remove(pos);
        }
    }

    private List<Switch> switchList() {
        List<Switch> list = new ArrayList<>();
        switches.forEach((key, route) -> list.add(new Switch(key.pos(), key.dir(), route.far(), route.farDir())));
        return list;
    }
}
