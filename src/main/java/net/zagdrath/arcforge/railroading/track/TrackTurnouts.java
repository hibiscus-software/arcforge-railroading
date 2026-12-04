/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.ReversedPath;
import net.zagdrath.arcforge.railroading.track.geom.StraightPath;
import net.zagdrath.arcforge.railroading.track.geom.TrackPath;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;
import net.zagdrath.arcforge.railroading.track.graph.TrackGraph;
import net.zagdrath.arcforge.railroading.track.graph.TrackPosition;

// Turnouts: a node end where the track splits two or more ways (the straight line carrying on and curves leaving it, or
// only curves: a wye). From its toe, the edge of the node's block, to where every route is far enough from the next to
// have its own ties, it's built as one piece (TurnoutMesher): stock rails, switch blades, closure rails, frogs and guard
// rails on long timbers. The straight blocks it covers draw nothing themselves (TrackBlock.TURNOUT), and the curves start
// where it ends.
//
// A joint's end (TrackJointBlock) with two or more curves is a turnout the same way, of curves only: its toe is the
// joint's own point on the curve it was made on, and it heads whichever way that curve runs there. The curve that
// carries on the one on the joint's other end (the two were one curve) is its through route, as the straight line is a
// track block's: the others leave it, and its timbers lie square to it.
public final class TrackTurnouts {
    // How far apart (blocks) the two routes' centre lines are where the turnout ends: then each route's ties clear the
    // other's.
    public static final double SEPARATION = 3.0, WYE_SEPARATION = 4.0;
    // A rail's offset from its track's middle, and how far a turnout runs past its last frog, blocks.
    private static final double RAIL_OFFSET = 17 / 16.0, FROG_CLEARANCE = 1.6;
    // How far back along a line a block looks for a turnout covering it, in blocks.
    private static final int MAX_BLOCKS = 32;
    // The most edges of the track followed looking for a turnout ahead.
    private static final int MAX_LEGS = 256;
    // A rail's offset from its track's centre line, and how far a diamond's guard rails run past its corners, in blocks
    // (TurnoutMesher); and the most blocks a diamond takes in each way along a line.
    private static final double GAUGE = 17 / 16.0;
    private static final double DIAMOND_GUARD = 0.3;
    private static final int MAX_CROSSING_REACH = 4;
    // How finely the routes are compared for the turnout's length, in blocks.
    private static final double STEP = 1 / 16.0;
    // The spacing of a curve's ties (TrackMesher), blocks: a joint's turnout is a whole number of them long, so the
    // ties of its through route carry on evenly from its timbers.
    private static final double TIE_PITCH = 0.75;

    private TrackTurnouts() {}

    // A route out of a turnout, from its toe: the path, and the curve it is (null for the straight line).
    public record Route(TrackPath path, @Nullable TrackConnection curve) {
        public boolean straight() {
            return curve == null;
        }
    }

    // A turnout at the end of node facing dir: its toe and the way it heads leaving it (along dir; at a joint, whose toe
    // is its own point, whichever way its curves run there), its routes from right to left (as seen leaving the toe), its
    // length along them, how many straight blocks past the node it covers, and which route its switch is set for (by
    // index). through is the route the others leave (by index): the straight line, or at a joint the curve that carries
    // on the one on its other end; -1 when there's none (a wye). Unset, the switch is set for the through route, or if
    // there's none the rightmost. Its stand, if it has one, is at stand. complete says whether it has the room it
    // needs: by where it ends, each route is as far from the next as it has to be and it's past its last frog; one
    // that isn't stops short where the shortest of its routes ends, its rails still running into each other.
    public record Turnout(BlockPos node, Dir8 dir, boolean joint, Vec3d toe, Vec3d heading, List<Route> routes, double length, int blocks,
            int setIndex, int through, boolean complete, @Nullable BlockPos stand) {
        // How far its straight route runs in it: to the end of the last block it covers, which may be past where its
        // curves stop (when they're shared with a turnout at their far end), so no block it covers goes undrawn.
        public double reach() {
            return Math.max(length, blocks * dir.stepLength());
        }

        public Route left() {
            return routes.getLast();
        }

        public Route right() {
            return routes.getFirst();
        }

        public Route set() {
            return routes.get(setIndex);
        }

        // The route the switch goes to next: each in turn, from right to left.
        public Route next() {
            return routes.get((setIndex + 1) % routes.size());
        }

        // A route's name for its place, as it's seen leaving the toe: straight on, or left, middle or right.
        public String name(Route route) {
            int i = routes.indexOf(route);
            return route.straight() ? "straight" : i == 0 ? "right" : i == routes.size() - 1 ? "left" : "middle";
        }
    }

    // A route's name as someone looking a way sees it: as it's named, leaving the toe, unless they're looking back along
    // the turnout towards its toe, when what leaves to its left is on their right.
    public static String seen(String name, Dir8 dir, double lookX, double lookZ) {
        return seen(name, dir.unit(), lookX, lookZ);
    }

    // The same for a turnout that heads any way (Turnout.heading).
    public static String seen(String name, Vec3d heading, double lookX, double lookZ) {
        boolean back = lookX * heading.x() + lookZ * heading.z() < 0;
        return !back ? name : name.equals("left") ? "right" : name.equals("right") ? "left" : name;
    }

    // The turnout at the end of the node at pos facing dir, or null when that end doesn't split.
    public static @Nullable Turnout at(BlockGetter level, BlockPos pos, Dir8 dir) {
        return at(level, pos, dir, null);
    }

    // The same with a curve not built yet counted in too (when it leaves that end), for the ghost of a build: the
    // turnout it would make. The node may not be built yet either.
    public static @Nullable Turnout at(BlockGetter level, BlockPos pos, Dir8 dir, @Nullable TrackConnection planned) {
        return at(level, pos, dir, planned == null ? List.of() : List.of(planned), List.of());
    }

    // The same with any number of curves not built yet counted in, and curves that are to go left out (gone): a build
    // that makes a joint on a curve takes that curve away and puts its two halves in its place.
    public static @Nullable Turnout at(BlockGetter level, BlockPos pos, Dir8 dir, List<TrackConnection> planned, List<TrackConnection> gone) {
        TrackShape shape = TrackNodes.shapeAt(level, pos);
        TrackBlockEntity node = TrackNodes.nodeAt(level, pos);
        if (TrackNodes.isCrossing(level, pos) || shape != null && TrackShape.of(dir) != shape) {
            return null;
        }
        List<TrackConnection> curves = new ArrayList<>(node == null || node.endFacing(dir) == null ? List.of() : node.connections(node.endFacing(dir)));
        curves.removeAll(gone);
        for (TrackConnection curve : planned) {
            if ((curve.a().equals(pos) || curve.b().equals(pos)) && curve.leavingDir(pos) == dir && !curves.contains(curve)) {
                curves.add(curve);
            }
        }
        List<Route> routes = new ArrayList<>();
        for (TrackConnection curve : curves) {
            routes.add(new Route(curve.a().equals(pos) ? curve.path() : new ReversedPath(curve.path()), curve));
        }
        if (routes.isEmpty()) {
            return null;
        }
        // A joint's toe is its own point, where its curves end, and it has no straight line.
        boolean joint = curves.getFirst().jointAt(pos);
        Vec3d toe = joint ? curves.getFirst().end(pos) : TrackNodes.edge(pos, dir);
        Vec3d heading = joint ? curves.getFirst().heading(pos) : dir.unit();
        // The straight line from the toe to the far edge of its last block.
        double straightLength = joint ? 0 : TrackPaths.straight(level, pos, dir).length();
        if (straightLength > 1e-6) {
            routes.add(new Route(new StraightPath(toe, dir.unit(), straightLength), null));
        }
        if (routes.size() < 2) {
            return null;
        }
        // Turnouts that meet along a curve (a crossover between lines close together) are built as one piece
        // (TrackRenderGeometry.complex), so each may reach as far as its routes need.
        double limit = routes.stream().mapToDouble(route -> route.path().length()).min().orElse(0);
        // Right to left as seen leaving the toe: by which side of the line along dir, and how far, each ends up. (Left
        // of a way is its z and minus its x: south of someone looking east, east of someone looking south.) A joint's
        // curves may wind on past each other, so they're told by where each is when the shortest of them ends.
        Vec3d left = new Vec3d(heading.z(), 0, -heading.x());
        routes.sort(Comparator.comparingDouble(route -> route.path().positionAt(joint ? limit : route.path().length()).subtract(toe).dot(left)));
        int through = -1;
        for (int k = 0; k < routes.size() && through < 0; k++) {
            TrackConnection curve = routes.get(k).curve();
            if (curve == null || joint && carriesOn(node, pos, dir, curve, planned, gone)) {
                through = k;
            }
        }
        double length = limit;
        boolean complete = false;
        for (double s = 0; s <= limit; s += STEP) {
            boolean apart = true;
            for (int k = 0; k + 1 < routes.size() && apart; k++) {
                // Two curves that both leave (a wye's legs) part on long timbers further: their own ties lie across each
                // other's at an angle.
                double needed = k == through || k + 1 == through ? SEPARATION : WYE_SEPARATION;
                apart = routes.get(k).path().positionAt(s).subtract(routes.get(k + 1).path().positionAt(s)).horizontalLength() >= needed;
            }
            if (apart) {
                length = s;
                complete = true;
                break;
            }
        }
        // And far enough past its last frog (where one route's rail crosses another's: their middles a gauge apart) for
        // the wing and guard rails there.
        for (int i = 0; i < routes.size(); i++) {
            for (int j = i + 1; j < routes.size(); j++) {
                for (double s = 0; s <= limit; s += STEP) {
                    if (routes.get(i).path().positionAt(s).subtract(routes.get(j).path().positionAt(s)).horizontalLength() >= 2 * RAIL_OFFSET) {
                        length = Math.max(length, Math.min(limit, s + FROG_CLEARANCE));
                        complete &= s + FROG_CLEARANCE <= limit + STEP;
                        break;
                    }
                }
            }
        }
        if (joint) {
            length = Math.min(limit, Math.ceil(length / TIE_PITCH - 1e-9) * TIE_PITCH);
        }
        // On a straight line the turnout covers whole blocks, so the line's own blocks pick up where it stops.
        int blocks = 0;
        if (routes.stream().anyMatch(Route::straight)) {
            double step = dir.stepLength();
            int available = (int) Math.round(straightLength / step);
            blocks = Math.min(available, (int) Math.ceil(length / step - 1e-9));
            // The curves stop at the limit; the straight route carries on to the end of its last block (Turnout.reach).
            length = Math.min(blocks * step, limit);
        }
        TrackBlockEntity.SwitchSet set = node == null ? null : node.switchAt(node.endFacing(dir));
        int setIndex = -1;
        for (int k = 0; k < routes.size() && set != null; k++) {
            if (takes(set, routes.get(k), pos)) {
                setIndex = k;
            }
        }
        if (setIndex < 0) {
            setIndex = Math.max(0, through);
        }
        BlockPos stand = node == null ? null : node.standAt(node.endFacing(dir));
        return new Turnout(pos.immutable(), dir, joint, toe, heading, List.copyOf(routes), length, blocks, setIndex, through, complete, stand);
    }

    // Whether a curve on a joint's end facing dir carries on one on its other end: the two are stretches of one curve
    // (TrackJoints.oneCurve). The other end's curves are the node's, less those gone, and those planned.
    private static boolean carriesOn(@Nullable TrackBlockEntity node, BlockPos pos, Dir8 dir, TrackConnection curve, List<TrackConnection> planned,
            List<TrackConnection> gone) {
        List<TrackConnection> behind = new ArrayList<>(node == null || node.endFacing(dir.opposite()) == null ? List.of()
                : node.connections(node.endFacing(dir.opposite())));
        behind.removeAll(gone);
        for (TrackConnection other : planned) {
            if ((other.a().equals(pos) || other.b().equals(pos)) && other.leavingDir(pos) == dir.opposite() && !behind.contains(other)) {
                behind.add(other);
            }
        }
        return behind.stream().anyMatch(other -> TrackJoints.oneCurve(pos, other, curve));
    }

    // Sets the track graph's switch at a joint's end to the route its turnout shows (see Turnout: unset, its through
    // route), so trains take the route the points lie for from the moment the joint is built, and after a curve there
    // is built or broken. Nothing to do where the end isn't a turnout.
    public static void settle(ServerLevel level, BlockPos pos, Dir8 dir) {
        Turnout turnout = at(level, pos, dir);
        if (turnout != null && turnout.joint()) {
            TrackGraph.get(level).setSwitchTo(pos, dir, turnout.set().curve());
        }
    }

    // Whether a switch setting names this route.
    private static boolean takes(TrackBlockEntity.SwitchSet set, Route route, BlockPos node) {
        return set.straight() ? route.straight() : route.curve() != null && TrackBlockEntity.SwitchSet.of(route.curve(), node).equals(set);
    }

    // Flips the switch of the turnout a player clicked to its next route: at a node, the end on the side they clicked
    // (with a turnout); on a block a turnout covers, that turnout. Sets the track graph's switch too, for trains. Returns
    // which way it's set now ("straight", "left", "middle" or "right"), or null when there's no turnout there.
    public static @Nullable String flip(ServerLevel level, BlockPos pos, Vec3d hit) {
        Turnout turnout = clicked(level, pos, hit);
        return turnout == null ? null : flip(level, turnout);
    }

    // Throws a turnout's switch to its next route; returns which way it's set now, or null when its node's gone.
    public static @Nullable String flip(ServerLevel level, Turnout turnout) {
        if (!(TrackNodes.nodeAt(level, turnout.node()) instanceof TrackBlockEntity node)) {
            return null;
        }
        Route to = turnout.next();
        node.setSwitch(node.endFacing(turnout.dir()), TrackBlockEntity.SwitchSet.of(to.curve(), turnout.node()));
        TrackGraph.get(level).setSwitchTo(turnout.node(), turnout.dir(), to.curve());
        return turnout.name(to);
    }

    // A turnout ahead of a place on the track, and how far along the track from there its node is, in blocks.
    public record Ahead(Turnout turnout, double distance) {}

    // The first turnout ahead of a position on the track, the way the position faces: the first node end the track
    // comes to that splits, following it as the switches on the way are set. Turnouts met from one of their routes (a
    // train runs through those whichever way they're set) aren't counted. Null when there's none within reach blocks,
    // when the track ends or leaves the loaded world first, or when the position isn't on track.
    public static @Nullable Ahead ahead(ServerLevel level, TrackPosition from, double reach) {
        TrackGraph graph = TrackGraph.get(level);
        TrackGraph.Route route = graph.locate(from);
        if (route == null) {
            return null;
        }
        double distance = route.path().length() - from.s();
        for (int legs = 0; legs < MAX_LEGS && distance <= reach; legs++) {
            BlockPos pos = route.far();
            Dir8 dir = route.farDir().opposite();
            if (graph.routes(pos, dir).size() > 1) {
                if (!level.isLoaded(pos)) {
                    return null;
                }
                Turnout turnout = at(level, pos, dir);
                if (turnout != null) {
                    return new Ahead(turnout, Math.max(0, distance));
                }
            }
            route = graph.route(pos, dir);
            if (route == null) {
                return null;
            }
            distance += route.path().length();
        }
        return null;
    }

    // The turnout a click at pos is on, or null.
    public static @Nullable Turnout clicked(BlockGetter level, BlockPos pos, Vec3d hit) {
        TrackShape line = TrackNodes.shapeAt(level, pos);
        if (line == null) {
            return null;
        }
        if (TrackNodes.nodeAt(level, pos) instanceof TrackBlockEntity node && node.hasConnections()) {
            Dir8 toward = hit.subtract(TrackNodes.anchor(pos)).dot(line.positive().unit()) >= 0 ? line.positive() : line.positive().opposite();
            Turnout near = at(level, pos, toward);
            return near != null ? near : at(level, pos, toward.opposite());
        }
        Line along = Line.around(level, pos, line, MAX_BLOCKS);
        int i = along.index(pos);
        for (int d = 1; i >= 0 && d <= MAX_BLOCKS; d++) {
            if (i - d >= 0 && along.coversForward()[i - d] >= d) {
                return at(level, along.blocks().get(i - d), line.positive());
            }
            if (i + d < along.blocks().size() && along.coversBack()[i + d] >= d) {
                return at(level, along.blocks().get(i + d), line.positive().opposite());
            }
        }
        return null;
    }

    // The turnout a click on a curve, along blocks from its first node, is on: the one at whichever end of the curve
    // has one, the nearer when both do. A joint's turnout on its other end counts too: the click is then on the track
    // that leads into its toe.
    public static @Nullable Turnout on(BlockGetter level, TrackConnection curve, double along) {
        BlockPos near = along <= curve.path().length() / 2 ? curve.a() : curve.b();
        for (BlockPos node : new BlockPos[] {near, curve.other(near)}) {
            Turnout turnout = at(level, node, curve.leavingDir(node));
            if (turnout == null && curve.jointAt(node)) {
                turnout = at(level, node, curve.leavingDir(node).opposite());
            }
            if (turnout != null) {
                return turnout;
            }
        }
        return null;
    }

    // How far along a curve the turnout at its end at node takes over, or 0 when that end isn't a turnout.
    public static double trim(BlockGetter level, TrackConnection curve, BlockPos node) {
        Turnout turnout = at(level, node, curve.leavingDir(node));
        return turnout == null ? 0 : turnout.length();
    }

    // Whether the straight block at pos, on its line, lies in a turnout: some node behind it along the line, with track
    // all the way, has a turnout on the end facing it that covers it.
    public static boolean covers(BlockGetter level, BlockPos pos, TrackShape line) {
        Line along = Line.around(level, pos, line, MAX_BLOCKS);
        return along.covered(along.index(pos));
    }

    // Sets TURNOUT on the straight blocks along the line through pos, within reach of a turnout, to whether one covers
    // them: after the curves at a node change, or track on the line is built or broken. Only the server does this; the
    // clients get the block states.
    public static void refresh(Level level, BlockPos pos, TrackShape line) {
        if (level.isClientSide()) {
            return;
        }
        // Broken here: the line on each side is its own now.
        if (!TrackNodes.runsAlong(level, pos, line)) {
            for (Dir8 dir : new Dir8[] {line.positive(), line.positive().opposite()}) {
                BlockPos next = TrackNodes.step(pos, dir, 1);
                if (TrackNodes.runsAlong(level, next, line)) {
                    refresh(level, next, line);
                }
            }
            return;
        }
        // The line as far as a turnout covering any block near pos could start: twice the reach each way.
        Line along = Line.around(level, pos, line, 2 * MAX_BLOCKS);
        Set<BlockPos> crossed = TrackCrossings.covered(level, along.blocks(), line);
        for (int i = 0; i < along.blocks().size(); i++) {
            BlockPos at = along.blocks().get(i);
            if (at.distManhattan(pos) > 2 * MAX_BLOCKS) {
                continue;
            }
            BlockState state = level.getBlockState(at);
            if (!(state.getBlock() instanceof TrackBlock) || state.getValue(TrackBlock.SHAPE) != line) {
                continue;
            }
            // A crossing and its neighbours on both lines are drawn by the crossing as one diamond; turnouts draw the
            // blocks they cover, and curves crossing the line the blocks in their crossings (TrackCrossings).
            boolean covered = TrackNodes.isCrossing(level, at) || besideCrossing(level, at, line) || !along.isNode(i) && along.covered(i)
                    || crossed.contains(at);
            if (state.getValue(TrackBlock.TURNOUT) != covered) {
                level.setBlock(at, state.setValue(TrackBlock.TURNOUT, covered), Block.UPDATE_CLIENTS);
            }
        }
    }

    // Whether the block at pos, on line, is next along it to a crossing that carries the line (as either of its two).
    public static boolean besideCrossing(BlockGetter level, BlockPos pos, TrackShape line) {
        for (Dir8 dir : new Dir8[] {line.positive(), line.positive().opposite()}) {
            for (int k = 1; k <= MAX_CROSSING_REACH; k++) {
                BlockPos next = TrackNodes.step(pos, dir, k);
                if (!TrackNodes.runsAlong(level, next, line)) {
                    break;
                }
                if (TrackNodes.isCrossing(level, next)) {
                    TrackShape first = TrackNodes.shapeAt(level, next), second = TrackNodes.crossAt(level, next);
                    TrackShape other = line == first ? second : first;
                    if (other != null && k <= crossingReach(line, other)) {
                        return true;
                    }
                    break;
                }
            }
        }
        return false;
    }

    // How many blocks of line on each side of a crossing with other lie in its diamond: as far as its corners reach (the
    // flatter the crossing, the longer the diamond), and its guard rails a little past them.
    public static int crossingReach(TrackShape line, TrackShape other) {
        Vec3d a = line.positive().unit(), b = other.positive().unit();
        double cos = Math.abs(a.x() * b.x() + a.z() * b.z()), sin = Math.abs(a.x() * b.z() - a.z() * b.x());
        if (sin < 1e-6) {
            return 0;
        }
        double corner = GAUGE * (1 + cos) / sin + DIAMOND_GUARD;
        Dir8 dir = line.positive();
        return Math.max(0, (int) Math.ceil((corner - TrackNodes.halfStep(dir)) / dir.stepLength() - 1e-9));
    }

    // A stretch of a line of track, in order along its positive direction, with the turnouts at its nodes worked out
    // once: how many blocks each covers going each way.
    private record Line(List<BlockPos> blocks, int[] coversForward, int[] coversBack, boolean[] nodes) {
        static Line around(BlockGetter level, BlockPos pos, TrackShape line, int reach) {
            Dir8 forward = line.positive();
            List<BlockPos> back = new ArrayList<>();
            for (int k = 1; k <= reach && loadedTrack(level, TrackNodes.step(pos, forward.opposite(), k), line); k++) {
                back.add(TrackNodes.step(pos, forward.opposite(), k));
            }
            List<BlockPos> blocks = new ArrayList<>(back.reversed());
            if (TrackNodes.runsAlong(level, pos, line)) {
                blocks.add(pos.immutable());
                for (int k = 1; k <= reach && loadedTrack(level, TrackNodes.step(pos, forward, k), line); k++) {
                    blocks.add(TrackNodes.step(pos, forward, k));
                }
            }
            int n = blocks.size();
            int[] coversForward = new int[n], coversBack = new int[n];
            boolean[] nodes = new boolean[n];
            for (int i = 0; i < n; i++) {
                BlockPos at = blocks.get(i);
                if (TrackNodes.nodeAt(level, at) instanceof TrackBlockEntity entity && entity.hasConnections()) {
                    nodes[i] = true;
                    Turnout ahead = TrackTurnouts.at(level, at, forward), behind = TrackTurnouts.at(level, at, forward.opposite());
                    coversForward[i] = ahead == null ? 0 : ahead.blocks();
                    coversBack[i] = behind == null ? 0 : behind.blocks();
                }
            }
            return new Line(blocks, coversForward, coversBack, nodes);
        }

        // Track along the line at pos, in a loaded chunk: the walk never loads one.
        private static boolean loadedTrack(BlockGetter level, BlockPos pos, TrackShape line) {
            return (!(level instanceof Level loaded) || loaded.isLoaded(pos)) && TrackNodes.runsAlong(level, pos, line);
        }

        int index(BlockPos pos) {
            return blocks.indexOf(pos);
        }

        boolean isNode(int i) {
            return nodes[i];
        }

        // Whether a turnout at a node before or after block i covers it.
        boolean covered(int i) {
            if (i < 0) {
                return false;
            }
            for (int j = 0; j < blocks.size(); j++) {
                if (j < i && coversForward[j] >= i - j || j > i && coversBack[j] >= j - i) {
                    return true;
                }
            }
            return false;
        }
    }
}
