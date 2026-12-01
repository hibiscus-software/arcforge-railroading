/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import java.util.ArrayList;
import java.util.List;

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

// Turnouts: a node end where the track splits two ways (the straight line carrying on and a curve leaving it, or two
// curves: a wye). From its toe, the edge of the node's block, to where the two routes are far enough apart to have their
// own ties, it's built as one piece (TrackMesher.turnout): stock rails, switch blades, closure rails, a frog and guard
// rails on long timbers. The straight blocks it covers draw nothing themselves (TrackBlock.TURNOUT), and the curves start
// where it ends. An end with three or more routes isn't a turnout; its curves just give way to the track they cross.
public final class TrackTurnouts {
    // How far apart (blocks) the two routes' centre lines are where the turnout ends: then each route's ties clear the
    // other's.
    public static final double SEPARATION = 3.0;
    // How far back along a line a block looks for a turnout covering it, in blocks.
    private static final int MAX_BLOCKS = 32;
    // How finely the routes are compared for the turnout's length, in blocks.
    private static final double STEP = 1 / 16.0;

    private TrackTurnouts() {}

    // A route out of a turnout, from its toe: the path, and the curve it is (null for the straight line).
    public record Route(TrackPath path, @Nullable TrackConnection curve) {
        public boolean straight() {
            return curve == null;
        }
    }

    // A turnout at the end of node facing dir: its toe, its two routes (the one diverging to the left first, seen
    // leaving the toe), its length along the routes, how many straight blocks past the node it covers, and whether its
    // switch is set for the left route (otherwise the right). Unset, it's set for the straight route, or on a wye the
    // left.
    public record Turnout(BlockPos node, Dir8 dir, Vec3d toe, Route left, Route right, double length, int blocks, boolean leftSet) {
        public Route set() {
            return leftSet ? left : right;
        }

        public Route other() {
            return leftSet ? right : left;
        }
    }

    // The turnout at the end of the node at pos facing dir, or null when that end doesn't split exactly two ways.
    public static @Nullable Turnout at(BlockGetter level, BlockPos pos, Dir8 dir) {
        return at(level, pos, dir, null);
    }

    // The same with a curve not built yet counted in too (when it leaves that end), for the ghost of a build: the
    // turnout it would make. The node may not be built yet either.
    public static @Nullable Turnout at(BlockGetter level, BlockPos pos, Dir8 dir, @Nullable TrackConnection planned) {
        TrackShape shape = TrackNodes.shapeAt(level, pos);
        TrackBlockEntity node = TrackNodes.nodeAt(level, pos);
        if (TrackNodes.isCrossing(level, pos) || shape != null && TrackShape.of(dir) != shape || node == null && planned == null) {
            return null;
        }
        List<TrackConnection> curves = new ArrayList<>(node == null ? List.of() : node.connections(node.endFacing(dir)));
        if (planned != null && (planned.a().equals(pos) || planned.b().equals(pos)) && planned.leavingDir(pos) == dir && !curves.contains(planned)) {
            curves.add(planned);
        }
        List<Route> routes = new ArrayList<>();
        for (TrackConnection curve : curves) {
            routes.add(new Route(curve.a().equals(pos) ? curve.path() : new ReversedPath(curve.path()), curve));
        }
        if (routes.isEmpty()) {
            return null;
        }
        Vec3d toe = TrackNodes.edge(pos, dir);
        // The straight line from the toe to the far edge of its last block.
        double straightLength = TrackPaths.straight(level, pos, dir).length();
        if (straightLength > 1e-6) {
            routes.add(new Route(new StraightPath(toe, dir.unit(), straightLength), null));
        }
        if (routes.size() != 2) {
            return null;
        }
        // Left and right as seen leaving the toe: by which side of the line along dir each ends up.
        Vec3d right = new Vec3d(dir.unit().z(), 0, -dir.unit().x());
        Route a = routes.get(0), b = routes.get(1);
        double sideA = a.path().positionAt(a.path().length()).subtract(toe).dot(right);
        double sideB = b.path().positionAt(b.path().length()).subtract(toe).dot(right);
        Route leftRoute = sideA <= sideB ? a : b, rightRoute = leftRoute == a ? b : a;
        double limit = Math.min(a.path().length(), b.path().length());
        double length = limit;
        for (double s = 0; s <= limit; s += STEP) {
            if (a.path().positionAt(s).subtract(b.path().positionAt(s)).horizontalLength() >= SEPARATION) {
                length = s;
                break;
            }
        }
        // On a straight line the turnout covers whole blocks, so the line's own blocks pick up where it stops.
        int blocks = 0;
        if (leftRoute.straight() || rightRoute.straight()) {
            double step = dir.stepLength();
            int available = (int) Math.round(straightLength / step);
            blocks = Math.min(available, (int) Math.ceil(length / step - 1e-9));
            length = Math.min(blocks * step, limit);
        }
        TrackBlockEntity.SwitchSet set = node == null ? null : node.switchAt(node.endFacing(dir));
        boolean leftSet = set != null && takes(set, leftRoute, pos) ? true : set != null && takes(set, rightRoute, pos) ? false : !rightRoute.straight();
        return new Turnout(pos.immutable(), dir, toe, leftRoute, rightRoute, length, blocks, leftSet);
    }

    // Whether a switch setting names this route.
    private static boolean takes(TrackBlockEntity.SwitchSet set, Route route, BlockPos node) {
        return set.straight() ? route.straight() : route.curve() != null && TrackBlockEntity.SwitchSet.of(route.curve(), node).equals(set);
    }

    // Flips the switch of the turnout a player clicked: at a node, the end on the side they clicked (with a turnout); on
    // a block a turnout covers, that turnout. Sets the track graph's switch too, for trains. Returns which way it's set
    // now ("straight", "left" or "right"), or null when there's no turnout there.
    public static @Nullable String flip(ServerLevel level, BlockPos pos, Vec3d hit) {
        Turnout turnout = clicked(level, pos, hit);
        if (turnout == null || !(TrackNodes.nodeAt(level, turnout.node()) instanceof TrackBlockEntity node)) {
            return null;
        }
        Route to = turnout.other();
        node.setSwitch(node.endFacing(turnout.dir()), TrackBlockEntity.SwitchSet.of(to.curve(), turnout.node()));
        TrackGraph.get(level).setSwitchTo(turnout.node(), turnout.dir(), to.curve());
        return to.straight() ? "straight" : to == turnout.left() ? "left" : "right";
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
            // blocks they cover.
            boolean covered = TrackNodes.isCrossing(level, at) || besideCrossing(level, at, line) || !along.isNode(i) && along.covered(i);
            if (state.getValue(TrackBlock.TURNOUT) != covered) {
                level.setBlock(at, state.setValue(TrackBlock.TURNOUT, covered), Block.UPDATE_CLIENTS);
            }
        }
    }

    // Whether the block at pos, on line, is next along it to a crossing that carries the line (as either of its two).
    public static boolean besideCrossing(BlockGetter level, BlockPos pos, TrackShape line) {
        for (Dir8 dir : new Dir8[] {line.positive(), line.positive().opposite()}) {
            BlockPos next = TrackNodes.step(pos, dir, 1);
            if (TrackNodes.isCrossing(level, next) && TrackNodes.runsAlong(level, next, line)) {
                return true;
            }
        }
        return false;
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
