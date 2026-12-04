/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.zagdrath.arcforge.railroading.registry.ModBlocks;
import net.zagdrath.arcforge.railroading.registry.ModItems;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit.Invalid;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit.Reason;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;
import net.zagdrath.arcforge.railroading.track.graph.TrackGraphs;

// Building track from a selected start node end to a target: a straight run of track blocks, or a curve with the
// straight blocks it needs. plan() works out what would be built and whether it's allowed; it only reads the level, so
// the client's ghost uses it too. build() makes a plan real on the server, all at once.
//
// Either end can also be a point on a curve, or a joint already made on one (TrackJoints): the track leaves the curve
// there, or joins it, tangent to it, and the plan says which curves are cut to make the joints.
public final class TrackPlacement {
    // How often the obstruction check samples the centre line, in blocks.
    private static final double OBSTRUCTION_STEP = 0.25;
    // How far past maxLength from the player the start and target may be.
    private static final double REACH_MARGIN = 8;

    private TrackPlacement() {}

    // A track block to place, or where there's track already, the line to lay across it (making a crossing).
    public record NewBlock(BlockPos pos, TrackShape shape) {}

    // One end of the track to build: a node's end, or a point on a curve, where a joint is made. At a node (a track
    // block, a joint, or for the target a block a new track block goes in) dir is the way the track leaves it when it's
    // the start, and the way the track is travelling as it arrives when it's the target. A point says where it is and
    // which way it faces itself, the way the track leaves it or arrives; pos and dir are only its curve's first node.
    public record End(BlockPos pos, Dir8 dir, TrackJoints.@Nullable CurvePoint point) {
        public static End node(BlockPos pos, Dir8 dir) {
            return new End(pos, dir, null);
        }

        public static End on(TrackJoints.CurvePoint point) {
            return new End(point.from(), point.fromDir(), point);
        }
    }

    public sealed interface Plan permits Build, Refused {}

    // What a valid placement builds: the new track blocks (each costs one track), and for a curve the connection
    // (which costs its own cost). items is the total track. paving is what's laid under it, if anything. joints are the
    // curves cut to make a joint where the track starts or ends on one, in the order they're cut; they cost nothing.
    public record Build(CurveFit.Result fit, List<NewBlock> blocks, @Nullable TrackConnection connection, int items,
            TrackPaving.@Nullable Paving paving, List<TrackJoints.Split> joints) implements Plan {
        public Build(CurveFit.Result fit, List<NewBlock> blocks, @Nullable TrackConnection connection, int items,
                TrackPaving.@Nullable Paving paving) {
            this(fit, blocks, connection, items, paving, List.of());
        }
    }

    // Why a placement isn't allowed, for an obstruction the block in the way, and the curve that was refused when one
    // was fitted (the ghost shows it in red).
    public record Refused(Invalid invalid, @Nullable BlockPos at, CurveFit.@Nullable Curve curve) implements Plan {
        Refused(Reason reason) {
            this(new Invalid(reason), null, null);
        }

        Refused(Invalid invalid, @Nullable BlockPos at) {
            this(invalid, at, invalid.attempt());
        }
    }

    // Plans track from the start node, leaving it along startDir, to target, arriving there travelling targetDir, with
    // a curve of the given size. target is either an existing track node (whose shape must run along targetDir) or where
    // a new one would go.
    public static Plan plan(LevelReader level, BlockPos start, Dir8 startDir, BlockPos target, Dir8 targetDir, CurveFit.Size size,
            CurveFit.Limits limits, double blocksPerTrack) {
        return plan(level, start, startDir, target, targetDir, size, limits, blocksPerTrack, null);
    }

    // The same, paving with the given block (TrackPaving), or none when it's null.
    public static Plan plan(LevelReader level, BlockPos start, Dir8 startDir, BlockPos target, Dir8 targetDir, CurveFit.Size size,
            CurveFit.Limits limits, double blocksPerTrack, @Nullable BlockState paving) {
        return plan(level, End.node(start, startDir), End.node(target, targetDir), size, limits, blocksPerTrack, paving);
    }

    // The same between any two ends: either may be a point on a curve, or a joint.
    public static Plan plan(LevelReader level, End start, End target, CurveFit.Size size, CurveFit.Limits limits, double blocksPerTrack,
            @Nullable BlockState paving) {
        if (start.point() != null || target.point() != null || TrackNodes.isJoint(level, start.pos()) || TrackNodes.isJoint(level, target.pos())) {
            return planJoined(level, start, target, size, limits, blocksPerTrack, paving);
        }
        return planBlocks(level, start.pos(), start.dir(), target.pos(), target.dir(), size, limits, blocksPerTrack, paving);
    }

    // Track between two track blocks' ends (the target's block may be new).
    private static Plan planBlocks(LevelReader level, BlockPos start, Dir8 startDir, BlockPos target, Dir8 targetDir, CurveFit.Size size,
            CurveFit.Limits limits, double blocksPerTrack, @Nullable BlockState paving) {
        TrackShape startShape = TrackNodes.shapeAt(level, start);
        if (startShape == null || startShape != TrackShape.of(startDir)) {
            return new Refused(Reason.NO_START);
        }
        if (TrackNodes.isCrossing(level, start)) {
            return new Refused(new Invalid(Reason.CROSSING), start);
        }
        if (target.equals(start)) {
            return new Refused(Reason.BEHIND);
        }
        TrackShape targetShape = TrackNodes.shapeAt(level, target);
        boolean newTarget = targetShape == null;
        if (newTarget) {
            if (!canPlace(level, target, paving)) {
                return new Refused(new Invalid(Reason.OBSTRUCTED), target);
            }
        } else if (!TrackNodes.runsAlong(level, target, TrackShape.of(targetDir))) {
            return new Refused(Reason.MISS);
        }

        CurveFit.Result fit = CurveFit.fit(TrackNodes.anchor(start), startDir.unit(), TrackNodes.halfStep(startDir), TrackNodes.anchor(target),
                targetDir.unit(), TrackNodes.halfStep(targetDir), limits, size);
        return switch (fit) {
            case Invalid invalid -> new Refused(invalid, null);
            case CurveFit.Straight straight -> planStraight(level, start, startDir, target, straight, paving);
            case CurveFit.Curve curve -> planCurve(level, Node.block(start, startDir), Node.block(target, targetDir), newTarget, curve,
                    blocksPerTrack, paving, new Cut());
        };
    }

    // An end of a curve to build, worked out: its node, the direction that names the node's end (out of the start,
    // into the target), where the node's track is and the way it heads there, and whether it's a joint.
    private record Node(BlockPos pos, Dir8 dir, Vec3d anchor, Vec3d heading, boolean joint) {
        static Node block(BlockPos pos, Dir8 dir) {
            return new Node(pos, dir, TrackNodes.anchor(pos), dir.unit(), false);
        }

        static Node at(TrackJoints.Split split) {
            return new Node(split.joint(), split.facing(), split.anchor(), split.heading(), true);
        }
    }

    // The curves a plan cuts for its joints: the cuts in order, the halves they make and the curves they take away.
    private record Cut(List<TrackJoints.Split> joints, List<TrackConnection> made, List<TrackConnection> gone) {
        Cut() {
            this(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        }

        // Plans the joint at a point, on the curve as the cuts before it have left it: a point on a curve that's been
        // cut is on one of its halves. Returns the cut, or why not.
        TrackJoints.Planned cut(LevelReader level, TrackJoints.CurvePoint point) {
            for (TrackJoints.Split before : joints) {
                if (point.on(before.curve())) {
                    point = before.onHalf(point);
                }
            }
            TrackJoints.Planned planned = TrackJoints.split(level, point, made);
            if (planned instanceof TrackJoints.Split split) {
                joints.add(split);
                made.remove(split.curve());
                made.add(split.first());
                made.add(split.second());
                gone.add(split.curve());
            }
            return planned;
        }
    }

    // Why a joint can't be made, as why a placement isn't allowed.
    public static Refused refused(TrackJoints.Refusal refusal) {
        return new Refused(new Invalid(refusal.reason(), refusal.value(), refusal.limit()), refusal.at());
    }

    // Track with a joint at either end: one made at a point on a curve, or one there already. It's always a curve: a
    // joint has no straight track of its own.
    private static Plan planJoined(LevelReader level, End start, End target, CurveFit.Size size, CurveFit.Limits limits,
            double blocksPerTrack, @Nullable BlockState paving) {
        Cut cut = new Cut();
        Node from, to;
        if (start.point() != null) {
            switch (cut.cut(level, start.point())) {
                case TrackJoints.Refusal refusal -> {
                    return refused(refusal);
                }
                case TrackJoints.Split split -> from = Node.at(split);
            }
        } else if (TrackNodes.isJoint(level, start.pos())) {
            TrackBlockEntity joint = TrackNodes.nodeAt(level, start.pos());
            if (joint == null || !joint.hasConnections() || joint.endFacing(start.dir()) == null) {
                return new Refused(Reason.NO_START);
            }
            from = new Node(start.pos(), start.dir(), joint.anchor(), joint.heading(start.dir()), true);
        } else {
            TrackShape shape = TrackNodes.shapeAt(level, start.pos());
            if (shape == null || shape != TrackShape.of(start.dir())) {
                return new Refused(Reason.NO_START);
            }
            if (TrackNodes.isCrossing(level, start.pos())) {
                return new Refused(new Invalid(Reason.CROSSING), start.pos());
            }
            from = Node.block(start.pos(), start.dir());
        }
        boolean newTarget = false;
        if (target.point() != null) {
            switch (cut.cut(level, target.point())) {
                case TrackJoints.Refusal refusal -> {
                    return refused(refusal);
                }
                case TrackJoints.Split split -> to = Node.at(split);
            }
        } else if (TrackNodes.isJoint(level, target.pos())) {
            TrackBlockEntity joint = TrackNodes.nodeAt(level, target.pos());
            if (joint == null || !joint.hasConnections() || joint.endFacing(target.dir()) == null) {
                return new Refused(Reason.MISS);
            }
            to = new Node(target.pos(), target.dir(), joint.anchor(), joint.heading(target.dir()), true);
        } else {
            newTarget = TrackNodes.shapeAt(level, target.pos()) == null;
            if (newTarget) {
                if (!canPlace(level, target.pos(), paving)) {
                    return new Refused(new Invalid(Reason.OBSTRUCTED), target.pos());
                }
            } else if (!TrackNodes.runsAlong(level, target.pos(), TrackShape.of(target.dir()))) {
                return new Refused(Reason.MISS);
            }
            to = Node.block(target.pos(), target.dir());
        }
        if (from.pos().equals(to.pos())) {
            return new Refused(Reason.BEHIND);
        }
        Plan plan = planFitted(level, from, to, newTarget, size, limits, blocksPerTrack, paving, cut, Integer.MAX_VALUE);
        // The tightest curve may be too short for the turnout it makes at a joint (it has to run until it's clear of
        // the joint's other curves): then it's the tightest that isn't, with fewer straight blocks after it.
        int tooMany = plan instanceof Refused refused && refused.curve() != null && refused.curve().extension() != null
                ? refused.curve().extension().start() + refused.curve().extension().end() : 0;
        if (!cramped(plan) || tooMany == 0) {
            return plan;
        }
        Plan roomy = planFitted(level, from, to, newTarget, size, limits, blocksPerTrack, paving, cut, 0);
        if (cramped(roomy)) {
            return roomy;
        }
        for (int fits = 0; tooMany - fits > 1; ) {
            int blocks = (fits + tooMany) >>> 1;
            Plan tried = planFitted(level, from, to, newTarget, size, limits, blocksPerTrack, paving, cut, blocks);
            if (cramped(tried)) {
                tooMany = blocks;
            } else {
                fits = blocks;
                roomy = tried;
            }
        }
        return roomy;
    }

    private static boolean cramped(Plan plan) {
        return plan instanceof Refused refused && refused.invalid().reason() == Reason.JOINT_ROOM;
    }

    // The plan for the curve fitted between two ends, laying no more than most straight blocks with it.
    private static Plan planFitted(LevelReader level, Node from, Node to, boolean newTarget, CurveFit.Size size, CurveFit.Limits limits,
            double blocksPerTrack, @Nullable BlockState paving, Cut cut, int most) {
        CurveFit.Result fit = CurveFit.fit(from.anchor(), from.heading(), TrackNodes.halfStep(from.dir()), from.joint(), to.anchor(),
                to.heading(), TrackNodes.halfStep(to.dir()), to.joint(), limits, size, most);
        return switch (fit) {
            case Invalid invalid -> new Refused(invalid, null);
            case CurveFit.Straight straight -> new Refused(Reason.MISS);
            case CurveFit.Curve curve -> planCurve(level, from, to, newTarget, curve, blocksPerTrack, paving, cut);
        };
    }

    // A straight run: a track block on every step from the start to the target, keeping the track already there.
    private static Plan planStraight(LevelReader level, BlockPos start, Dir8 dir, BlockPos target, CurveFit.Straight straight,
            @Nullable BlockState paving) {
        int steps = (int) Math.round(straight.length() / dir.stepLength());
        if (!TrackNodes.step(start, dir, steps).equals(target)) {
            return new Refused(Reason.MISS);
        }
        List<NewBlock> blocks = new ArrayList<>();
        Refused refused = addRun(level, start, dir, 1, steps, blocks, paving);
        return refused != null ? refused : new Build(straight, blocks, null, blocks.size(), paving(level, blocks, null, paving));
    }

    private static Plan planCurve(LevelReader level, Node from, Node to, boolean newTarget, CurveFit.Curve curve, double blocksPerTrack,
            @Nullable BlockState paving, Cut cut) {
        BlockPos start = from.pos(), target = to.pos();
        Dir8 startDir = from.dir(), targetDir = to.dir();
        List<NewBlock> blocks = new ArrayList<>();
        if (newTarget) {
            blocks.add(new NewBlock(target, TrackShape.of(targetDir)));
        }
        // The extension: straight blocks out of the start and into the target; the last of each is the curve's node.
        BlockPos a = start, b = target;
        CurveFit.Extension extension = curve.extension();
        if (extension != null) {
            Refused refused = addRun(level, start, startDir, 1, extension.start(), blocks, paving);
            if (refused == null) {
                refused = addRun(level, target, targetDir.opposite(), 1, extension.end(), blocks, paving);
            }
            if (refused != null) {
                return new Refused(refused.invalid(), refused.at(), curve);
            }
            a = TrackNodes.step(start, startDir, extension.start());
            b = TrackNodes.step(target, targetDir, -extension.end());
        }
        // A crossing can't hold a curve, nor can track that this build lays a line across.
        for (BlockPos end : new BlockPos[] {a, b}) {
            if (TrackNodes.isCrossing(level, end) || TrackNodes.shapeAt(level, end) != null && containsPos(blocks, end)) {
                return new Refused(new Invalid(Reason.CROSSING), end, curve);
            }
        }
        // The fit moves the extended end along its direction by whole block steps, so the curve's ends are the edges of
        // the nodes' blocks; at a joint, its own point.
        boolean aJoint = from.joint() && a.equals(start), bJoint = to.joint() && b.equals(target);
        if (curve.bezier().p0().distanceTo(aJoint ? from.anchor() : TrackNodes.edge(a, startDir)) > 1e-6
                || curve.bezier().p3().distanceTo(bJoint ? to.anchor() : TrackNodes.edge(b, targetDir.opposite())) > 1e-6
                || aJoint != from.joint() || bJoint != to.joint()) {
            return new Refused(new Invalid(Reason.MISS), null, curve);
        }
        BlockPos obstruction = obstruction(level, curve, Set.of(a, b));
        if (obstruction != null) {
            return new Refused(new Invalid(Reason.OBSTRUCTED), obstruction, curve);
        }
        int cost = (int) Math.ceil(curve.path().length() / blocksPerTrack - 1e-9);
        TrackConnection connection = new TrackConnection(a, startDir, aJoint, b, targetDir, bJoint, curve.bezier(), cost);
        // An end can take more curves (a junction), but not the same curve twice: one already there, or one of the
        // halves of a curve cut for it.
        if (TrackNodes.nodeAt(level, a) instanceof TrackBlockEntity node && node.has(connection) && !cut.gone().contains(connection)
                || cut.made().contains(connection)) {
            return new Refused(new Invalid(Reason.CONNECTED), null, curve);
        }
        // The turnout at a joint has to have room: its curves far enough apart by where the shortest of them ends.
        List<TrackConnection> made = new ArrayList<>(cut.made());
        made.add(connection);
        for (BlockPos end : new BlockPos[] {a, b}) {
            if (connection.jointAt(end)) {
                TrackTurnouts.Turnout turnout = TrackTurnouts.at(level, end, connection.leavingDir(end), made, cut.gone());
                if (turnout != null && !turnout.complete()) {
                    return new Refused(new Invalid(Reason.JOINT_ROOM), null, curve);
                }
            }
        }
        return new Build(curve, blocks, connection, cost + blocks.size(), paving(level, blocks, curve, paving), List.copyOf(cut.joints()));
    }

    // Adds track blocks along dir from steps first to last out of from: a step that already has track along dir is
    // kept, and track running another way is crossed (a NewBlock there lays the line across it) if it can be; any other
    // step must be free to place track on. Returns why not when one isn't.
    private static @Nullable Refused addRun(LevelReader level, BlockPos from, Dir8 dir, int first, int last, List<NewBlock> blocks,
            @Nullable BlockState paving) {
        TrackShape shape = TrackShape.of(dir);
        for (int k = first; k <= last; k++) {
            BlockPos pos = TrackNodes.step(from, dir, k);
            if (TrackNodes.runsAlong(level, pos, shape) || containsPos(blocks, pos)) {
                continue;
            }
            boolean track = TrackNodes.shapeAt(level, pos) != null;
            if (track ? !canCross(level, pos) : !canPlace(level, pos, paving)) {
                return new Refused(new Invalid(Reason.OBSTRUCTED), pos);
            }
            blocks.add(new NewBlock(pos, shape));
        }
        return null;
    }

    // Whether a line can be laid across the track at pos: it isn't a crossing already, and has no curves.
    private static boolean canCross(LevelReader level, BlockPos pos) {
        TrackBlockEntity node = TrackNodes.nodeAt(level, pos);
        return !TrackNodes.isCrossing(level, pos) && (node == null || !node.hasConnections());
    }

    // The first block in the curve's way: sampling its centre line, the block at each point and the one above must
    // be replaceable (air, plants, snow), one of the curve's own nodes, or track: a curve may branch off a line or
    // cross one.
    public static @Nullable BlockPos obstruction(LevelReader level, CurveFit.Curve curve, Set<BlockPos> nodes) {
        double length = curve.path().length();
        Set<BlockPos> checked = new HashSet<>();
        for (double s = 0; ; s = Math.min(length, s + OBSTRUCTION_STEP)) {
            Vec3d p = curve.path().positionAt(s);
            BlockPos pos = BlockPos.containing(p.x(), p.y(), p.z());
            for (BlockPos q : new BlockPos[] {pos, pos.above()}) {
                if (checked.add(q) && !nodes.contains(q) && !isPassable(level.getBlockState(q))) {
                    return q;
                }
            }
            if (s >= length) {
                return null;
            }
        }
    }

    private static boolean isPassable(BlockState state) {
        return state.canBeReplaced() || state.is(ModBlocks.TRACK.get()) || state.is(ModBlocks.TRACK_JOINT.get());
    }

    // Whether a new track block could go at pos: the block there is replaceable and the one below is sturdy, or free for
    // the paving to fill.
    public static boolean canPlace(LevelReader level, BlockPos pos, @Nullable BlockState paving) {
        return level.getBlockState(pos).canBeReplaced()
                && (ModBlocks.TRACK.get().defaultBlockState().canSurvive(level, pos) || paving != null && TrackPaving.canPaveUnder(level, pos));
    }

    // What a build paves, or null when it isn't paving or there's nowhere free to.
    private static TrackPaving.@Nullable Paving paving(LevelReader level, List<NewBlock> blocks, CurveFit.@Nullable Curve curve,
            @Nullable BlockState paving) {
        if (paving == null) {
            return null;
        }
        Set<BlockPos> track = new HashSet<>();
        blocks.forEach(block -> track.add(block.pos()));
        List<BlockPos> positions = TrackPaving.footprint(level, blocks, curve, track);
        return positions.isEmpty() ? null : new TrackPaving.Paving(paving, positions);
    }

    private static boolean containsPos(List<NewBlock> blocks, BlockPos pos) {
        return blocks.stream().anyMatch(block -> block.pos().equals(pos));
    }

    // A player asks to build (PlaceTrackPayload). The server plans again from its own state, checks the player may
    // build there and can pay, then builds; a refusal goes to their action bar and changes nothing.
    public static Plan place(ServerPlayer player, BlockPos start, Dir8 startDir, BlockPos target, Dir8 targetDir, CurveFit.Size size) {
        return place(player, End.node(start, startDir), End.node(target, targetDir), size);
    }

    // The same between any two ends (see End).
    public static Plan place(ServerPlayer player, End start, End target, CurveFit.Size size) {
        ServerLevel level = player.level();
        CurveFit.Limits limits = TrackSettings.limits();
        Plan plan;
        double reach = limits.maxLength() + REACH_MARGIN;
        Vec3d from = where(level, start), to = where(level, target);
        if (from == null || to == null) {
            plan = new Refused(start.point() != null || target.point() != null ? Reason.JOINT_GONE : Reason.NO_START);
        } else if (!player.mayBuild() || !level.mayInteract(player, BlockPos.containing(from.x(), from.y(), from.z()))
                || !level.mayInteract(player, BlockPos.containing(to.x(), to.y(), to.z()))) {
            plan = new Refused(Reason.NOT_ALLOWED);
        } else if (player.position().distanceTo(TrackNodes.toVec3(from)) > reach || player.position().distanceTo(TrackNodes.toVec3(to)) > reach) {
            plan = new Refused(new Invalid(Reason.TOO_LONG, from.distanceTo(to), limits.maxLength()), null);
        } else {
            plan = plan(level, start, target, size, limits, TrackSettings.blocksPerTrack(),
                    TrackPaving.from(player.getOffhandItem()));
            if (plan instanceof Build build) {
                plan = build(level, player, build);
            }
        }
        if (plan instanceof Refused refused) {
            player.sendOverlayMessage(TrackMessages.refused(refused));
        }
        return plan;
    }

    // Where an end is, or null when it's not loaded or its curve has gone.
    private static @Nullable Vec3d where(ServerLevel level, End end) {
        if (!level.isLoaded(end.pos())) {
            return null;
        }
        TrackJoints.CurvePoint point = end.point();
        if (point == null) {
            return TrackNodes.anchor(end.pos());
        }
        TrackConnection curve = TrackJoints.curve(level, point, List.of());
        return curve == null ? null : curve.path().positionAt(Math.clamp(point.along(curve), 0, curve.path().length()));
    }

    // Builds a plan: takes the items (a player in creative mode pays nothing; a null payer is the game itself), cuts
    // the curves it makes joints on, places the new blocks and writes the connection into both nodes. Refuses, changing
    // nothing, when the payer is short of track.
    public static Plan build(ServerLevel level, @Nullable Player payer, Build build) {
        boolean pays = payer != null && !payer.isCreative();
        Refused unpaid = payer == null ? null : payment(payer, build);
        if (unpaid != null) {
            return unpaid;
        }
        // The paving first, so new track has its floor.
        TrackPaving.Paving paving = build.paving();
        if (paving != null) {
            for (BlockPos pos : paving.positions()) {
                level.setBlock(pos, paving.state(), Block.UPDATE_ALL);
            }
        }
        build.joints().forEach(split -> TrackJoints.apply(level, split));
        Block track = ModBlocks.TRACK.get();
        for (NewBlock block : build.blocks()) {
            BlockState existing = level.getBlockState(block.pos());
            BlockState state = existing.is(track) ? existing.setValue(TrackBlock.CROSS, TrackCross.of(block.shape()))
                    : ModBlocks.TRACK.get().stateFor(level, block.pos(), block.shape());
            level.setBlock(block.pos(), state, Block.UPDATE_ALL);
        }
        TrackConnection connection = build.connection();
        if (connection != null) {
            connect(level, connection.a(), connection);
            connect(level, connection.b(), connection);
            // A joint's points lie for the route its turnout shows from the start.
            for (BlockPos end : new BlockPos[] {connection.a(), connection.b()}) {
                if (connection.jointAt(end)) {
                    TrackGraphs.flush(level);
                    TrackTurnouts.settle(level, end, connection.leavingDir(end));
                }
            }
        }
        if (pays) {
            takeTrack(payer.getInventory(), build.items());
            if (paving != null) {
                TrackPaving.take(payer.getInventory(), paving.item(), paving.positions().size());
            }
        }
        playSounds(level, build, track);
        return build;
    }

    // Why the player can't pay for a build (not enough track, or not enough of the paving block), or null when they can
    // (always in creative mode).
    public static @Nullable Refused payment(Player payer, Build build) {
        if (payer.isCreative()) {
            return null;
        }
        CurveFit.Curve curve = build.fit() instanceof CurveFit.Curve c ? c : null;
        if (countTrack(payer.getInventory()) < build.items()) {
            return new Refused(new Invalid(Reason.ITEMS, build.items(), 0), null, curve);
        }
        TrackPaving.Paving paving = build.paving();
        if (paving != null && TrackPaving.count(payer.getInventory(), paving.item()) < paving.positions().size()) {
            return new Refused(new Invalid(Reason.PAVING, paving.positions().size(), 0), null, curve);
        }
        return null;
    }

    private static void connect(ServerLevel level, BlockPos pos, TrackConnection connection) {
        TrackBlockEntity node = TrackNodes.nodeAt(level, pos);
        if (node != null && node.endOf(connection) != null) {
            node.addConnection(connection);
        }
    }

    // The placing sound along what was built: every few blocks of a curve, or at each end of a straight run.
    private static void playSounds(Level level, Build build, Block track) {
        var sound = track.defaultBlockState().getSoundType();
        List<Vec3d> points = new ArrayList<>();
        if (build.connection() != null) {
            double length = build.connection().length();
            int count = Math.max(2, (int) Math.ceil(length / 6) + 1);
            for (int i = 0; i < count; i++) {
                points.add(build.connection().positionAt(length * i / (count - 1)));
            }
        }
        build.blocks().forEach(block -> points.add(TrackNodes.anchor(block.pos())));
        for (Vec3d p : points.subList(0, Math.min(points.size(), 12))) {
            level.playSound(null, p.x(), p.y(), p.z(), sound.getPlaceSound(), SoundSource.BLOCKS, (sound.getVolume() + 1) / 2, sound.getPitch() * 0.8F);
        }
    }

    public static int countTrack(Inventory inventory) {
        int count = 0;
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack stack = inventory.getItem(i);
            if (stack.is(ModItems.TRACK.get())) {
                count += stack.getCount();
            }
        }
        return count;
    }

    private static void takeTrack(Inventory inventory, int count) {
        for (int i = 0; i < inventory.getContainerSize() && count > 0; i++) {
            ItemStack stack = inventory.getItem(i);
            if (stack.is(ModItems.TRACK.get())) {
                int taken = Math.min(count, stack.getCount());
                stack.shrink(taken);
                count -= taken;
            }
        }
        inventory.setChanged();
    }
}
