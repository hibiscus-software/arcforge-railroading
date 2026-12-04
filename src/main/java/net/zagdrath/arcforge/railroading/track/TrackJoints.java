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
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.zagdrath.arcforge.railroading.registry.ModBlocks;
import net.zagdrath.arcforge.railroading.registry.ModItems;
import net.zagdrath.arcforge.railroading.track.client.TrackMesher;
import net.zagdrath.arcforge.railroading.track.client.TrackRenderGeometry;
import net.zagdrath.arcforge.railroading.track.geom.Bezier;
import net.zagdrath.arcforge.railroading.track.geom.BezierPath;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit.Reason;
import net.zagdrath.arcforge.railroading.track.geom.CurveHit;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;
import net.zagdrath.arcforge.railroading.track.graph.TrackGraph;
import net.zagdrath.arcforge.railroading.track.graph.TrackGraphs;
import net.zagdrath.arcforge.railroading.track.graph.TrackPosition;
import net.zagdrath.arcforge.railroading.train.Trains;

// Joints: junctions on curves. Track can start or end at a point on a curve as well as at a track block's end. The
// curve is cut in two there, its halves following it exactly and sharing its cost by their lengths, and a joint
// (TrackJointBlock) is put at the point, in the block it lies in: a node with one half at each of its ends, which the
// new track leaves or joins tangent to them. A joint's end with two curves or more is a turnout (TrackTurnouts), so a
// curve can carry a ladder of them, and so can the curves that leave it.
//
// A joint stays while it has a curve. When the two curves left at it are the halves of one curve, one at each end, they
// become that curve again and the joint goes (tidy); two curves that aren't stay joined there, and curves left at only
// one of its ends end there, a dead end like a line's last block.
public final class TrackJoints {
    // How near either end of its curve (blocks along it) a joint may be: any nearer a track block, what's wanted is a
    // curve from that block's own end, which makes a turnout with the line there.
    public static final double CLEARANCE = TrackTurnouts.SEPARATION;
    // A point aimed at on a curve is taken to the nearest half block along it, or to its middle.
    public static final double SNAP = 0.5;
    // An aim this near a joint at the curve's end means that joint.
    public static final double AT_JOINT = 1.0;
    // How closely two curves have to match the halves of one to be put back together, blocks.
    private static final double HALVES = 1e-6;
    private static final double EPSILON = 1e-6;
    // How far past their block reach the server lets a player's aim be from a curve they use something on, for lag.
    private static final double REACH_MARGIN = 1;

    private TrackJoints() {}

    // A point on a curve: s blocks along the curve itself (TrackConnection.path) from its end at the node from, which it
    // leaves along fromDir, towards its end at the node to, which it leaves along toDir. It faces towards to: track
    // starting there leaves that way, and track ending there arrives travelling that way.
    public record CurvePoint(BlockPos from, Dir8 fromDir, BlockPos to, Dir8 toDir, double s) {
        public CurvePoint {
            from = from.immutable();
            to = to.immutable();
        }

        // The point along blocks from a curve's first node, facing its second (forward) or back towards its first.
        public static CurvePoint of(TrackConnection curve, double along, boolean forward) {
            return forward ? new CurvePoint(curve.a(), curve.aDir(), curve.b(), curve.bDir().opposite(), along)
                    : new CurvePoint(curve.b(), curve.bDir().opposite(), curve.a(), curve.aDir(), curve.path().length() - along);
        }

        public boolean on(TrackConnection curve) {
            return curve.joins(from, fromDir, to, toDir);
        }

        // Whether it faces the curve's second node.
        public boolean forward(TrackConnection curve) {
            return from.equals(curve.a()) && fromDir == curve.aDir();
        }

        // How far along the curve it is from the curve's first node.
        public double along(TrackConnection curve) {
            return forward(curve) ? s : curve.path().length() - s;
        }
    }

    // The curve a point is on: one of planned (curves a build is about to make) or one the world has. Null when it's
    // gone.
    public static @Nullable TrackConnection curve(BlockGetter level, CurvePoint point, List<TrackConnection> planned) {
        for (TrackConnection curve : planned) {
            if (point.on(curve)) {
                return curve;
            }
        }
        TrackBlockEntity node = TrackNodes.nodeAt(level, point.from());
        return node == null ? null : node.connections().stream().filter(point::on).findFirst().orElse(null);
    }

    // What an aim at a curve, along blocks from its first node, means: the joint at that end of it (joint, when the aim
    // is within AT_JOINT of one), or else a point on it, taken to somewhere tidy (snap).
    public record Aim(@Nullable BlockPos joint, double along) {}

    public static Aim aim(BlockGetter level, TrackConnection curve, double along) {
        double length = curve.path().length();
        if (curve.aJoint() && along <= AT_JOINT) {
            return new Aim(curve.a(), 0);
        }
        if (curve.bJoint() && along >= length - AT_JOINT) {
            return new Aim(curve.b(), length);
        }
        return new Aim(null, snap(level, curve, along));
    }

    // A place along a curve taken to the nearest half block of its length from its first node, or to its middle when
    // that's as near; then, where a joint can't be made there (free), to the nearest place one can: the first half block
    // past a turnout, or far enough from the curve's end. Where the curve has no such place it's left, to be refused.
    public static double snap(BlockGetter level, TrackConnection curve, double along) {
        double length = curve.path().length();
        double tidy = Math.abs(along - length / 2) <= SNAP / 2 ? length / 2 : Math.round(along / SNAP) * SNAP;
        double[] nearest = null;
        double off = Double.MAX_VALUE;
        for (double[] stretch : free(level, curve)) {
            if (tidy >= stretch[0] - EPSILON && tidy <= stretch[1] + EPSILON) {
                return tidy;
            }
            double away = along < stretch[0] ? stretch[0] - along : along > stretch[1] ? along - stretch[1] : 0;
            if (away < off) {
                off = away;
                nearest = stretch;
            }
        }
        if (nearest == null) {
            return tidy;
        }
        if (along < nearest[0]) {
            double up = Math.ceil(nearest[0] / SNAP - EPSILON) * SNAP;
            return up <= nearest[1] ? up : nearest[0];
        }
        if (along > nearest[1]) {
            double down = Math.floor(nearest[1] / SNAP + EPSILON) * SNAP;
            return down >= nearest[0] ? down : nearest[1];
        }
        return Math.clamp(tidy, nearest[0], nearest[1]);
    }

    // The stretches of a curve (from, to: blocks along it from its first node) where a joint can be made: where it's
    // drawn as plain curve (TrackRenderGeometry.parts), clear of the turnouts at its ends and of where it crosses other
    // track, and CLEARANCE from either end.
    public static List<double[]> free(BlockGetter level, TrackConnection curve) {
        double length = curve.path().length();
        List<double[]> stretches = new ArrayList<>();
        for (TrackMesher.Spec segment : TrackRenderGeometry.parts(level, curve).segments) {
            double from = Math.max(segment.start(), CLEARANCE), to = Math.min(segment.end(), length - CLEARANCE);
            if (to >= from) {
                stretches.add(new double[] {from, to});
            }
        }
        return stretches;
    }

    // A player uses what's in their hand on the curve they aim at (UseCurvePayload): the curve joining the end of the
    // node at pos leaving along dir to the end of the node at other leaving along otherDir. Track selects a start on it
    // (TrackItem.selectOnCurve), and a switch stand the switch there (SwitchStandItem.selectOnCurve). The server
    // checks they may build there and that their own aim reaches the curve, and works out where along it they aim.
    // Says whether anything was selected.
    public static boolean useByPlayer(ServerPlayer player, InteractionHand hand, BlockPos pos, Dir8 dir, BlockPos other, Dir8 otherDir) {
        ServerLevel level = player.level();
        if (!level.isLoaded(pos) || !player.mayBuild() || !level.mayInteract(player, pos)) {
            return false;
        }
        TrackBlockEntity node = TrackNodes.nodeAt(level, pos);
        TrackConnection curve = node == null ? null
                : node.connections().stream().filter(c -> c.joins(pos, dir, other, otherDir)).findFirst().orElse(null);
        if (curve == null) {
            return false;
        }
        Vec3d eye = TrackNodes.toVec3d(player.getEyePosition()), look = TrackNodes.toVec3d(player.getViewVector(1.0F));
        double distance = CurveHit.raycast(curve.path(), eye, look, player.blockInteractionRange() + REACH_MARGIN, CurveHit.RADIUS);
        if (Double.isNaN(distance)) {
            return false;
        }
        double along = CurveHit.nearest(curve.path(), eye.add(look.scale(distance)));
        ItemStack stack = player.getItemInHand(hand);
        if (stack.is(ModItems.TRACK.get())) {
            return TrackItem.selectOnCurve(player, stack, curve, along);
        }
        return stack.getItem() instanceof SwitchStandItem && SwitchStandItem.selectOnCurve(player, stack, curve, along);
    }

    public sealed interface Planned permits Split, Refusal {}

    // Why a joint can't be made, with the value that broke the rule and its limit, or the block in the way.
    public record Refusal(Reason reason, double value, double limit, @Nullable BlockPos at) implements Planned {
        Refusal(Reason reason) {
            this(reason, 0, 0, null);
        }
    }

    // A curve cut at a point: the joint's block, the direction its end towards the curve's second node is named by (the
    // nearest of the eight to the way the curve runs there), the half from the curve's first node to the joint and the
    // half from the joint on to its second, and whether the point faces the second node (forward).
    public record Split(TrackConnection curve, BlockPos joint, Dir8 dir, TrackConnection first, TrackConnection second, boolean forward)
            implements Planned {
        // The joint's point.
        public Vec3d anchor() {
            return second.end(joint);
        }

        // The joint's end the point faces, and the way it heads out of it.
        public Dir8 facing() {
            return forward ? dir : dir.opposite();
        }

        public Vec3d heading() {
            return forward ? second.heading(joint) : second.heading(joint).scale(-1);
        }

        // A point on the curve as a point on whichever of its halves it lies in, facing the same way.
        public CurvePoint onHalf(CurvePoint point) {
            double along = point.along(curve), cut = first.path().length();
            return along <= cut ? CurvePoint.of(first, along, point.forward(curve)) : CurvePoint.of(second, along - cut, point.forward(curve));
        }
    }

    // Plans the joint at a point. The curve has to be level (a climbing one's halves wouldn't keep its heights), the
    // point CLEARANCE from both its ends, clear of the turnouts there and of its crossings, and the block the point lies
    // in free.
    public static Planned split(BlockGetter level, CurvePoint point, List<TrackConnection> planned) {
        TrackConnection curve = curve(level, point, planned);
        if (curve == null) {
            return new Refusal(Reason.JOINT_GONE);
        }
        Bezier bezier = curve.bezier();
        if (Math.abs(bezier.p0().y() - bezier.p3().y()) > EPSILON) {
            return new Refusal(Reason.JOINT_GRADE);
        }
        double length = curve.path().length(), along = point.along(curve);
        double fromEnd = Math.min(along, length - along);
        if (fromEnd < CLEARANCE - EPSILON) {
            return new Refusal(Reason.JOINT_END, Math.max(0, fromEnd), CLEARANCE, null);
        }
        boolean clear = false;
        for (double[] stretch : free(level, curve)) {
            clear |= along >= stretch[0] - EPSILON && along <= stretch[1] + EPSILON;
        }
        if (!clear) {
            return new Refusal(Reason.JOINT_TURNOUT);
        }
        Bezier[] halves = bezier.split(curve.path().parameterAt(along));
        Vec3d anchor = halves[0].p3();
        BlockPos joint = BlockPos.containing(anchor.x(), anchor.y(), anchor.z());
        if (!level.getBlockState(joint).canBeReplaced()) {
            return new Refusal(Reason.JOINT_BLOCKED, 0, 0, joint);
        }
        Dir8 dir = Dir8.nearest(halves[1].p1().subtract(halves[1].p0()));
        double firstLength = new BezierPath(halves[0]).length(), secondLength = new BezierPath(halves[1]).length();
        int firstCost = Math.clamp(Math.round(curve.cost() * firstLength / (firstLength + secondLength)), 0, curve.cost());
        TrackConnection first = new TrackConnection(curve.a(), curve.aDir(), curve.aJoint(), joint, dir, true, halves[0], firstCost);
        TrackConnection second = new TrackConnection(joint, dir, true, curve.b(), curve.bDir(), curve.bJoint(), halves[1], curve.cost() - firstCost);
        return new Split(curve, joint, dir, first, second, point.forward(curve));
    }

    // Makes a planned joint: its block, and the curve's two halves in the curve's place. A switch set for the curve is
    // set for its half, and trains standing on it stand on its halves.
    public static void apply(ServerLevel level, Split split) {
        TrackConnection curve = split.curve();
        Carried atA = Carried.of(level, curve, curve.a()), atB = Carried.of(level, curve, curve.b());
        BlockState state = ModBlocks.TRACK_JOINT.get().defaultBlockState().setValue(TrackJointBlock.SHAPE, TrackShape.of(split.dir()))
                .setValue(TrackJointBlock.WATERLOGGED, level.getFluidState(split.joint()).is(Fluids.WATER));
        level.setBlock(split.joint(), state, Block.UPDATE_ALL);
        for (BlockPos pos : new BlockPos[] {curve.a(), curve.b()}) {
            if (TrackNodes.nodeAt(level, pos) instanceof TrackBlockEntity node) {
                node.removeConnection(curve);
            }
        }
        add(level, split.first());
        add(level, split.second());
        TrackGraphs.flush(level);
        atA.to(level, split.first());
        atB.to(level, split.second());
        Trains.get(level).retrack(position -> onHalves(position, curve, split.first(), split.second(), split.joint()));
    }

    // What a node end had set for a curve that's about to be replaced by another: whether its switch named it, and
    // whether the track graph's route there took it.
    private record Carried(BlockPos pos, Dir8 dir, boolean set, boolean taken) {
        static Carried of(ServerLevel level, TrackConnection curve, BlockPos pos) {
            TrackGraphs.flush(level);
            Dir8 dir = curve.leavingDir(pos);
            BlockPos far = curve.other(pos);
            TrackGraph.Route route = TrackGraph.get(level).route(pos, dir);
            TrackBlockEntity node = TrackNodes.nodeAt(level, pos);
            NodeEnd end = node == null ? null : node.endFacing(dir);
            return new Carried(pos, dir, end != null && TrackBlockEntity.SwitchSet.of(curve, pos).equals(node.switchAt(end)),
                    route != null && route.far().equals(far) && route.farDir() == curve.leavingDir(far));
        }

        // Sets the same for the curve that took its place (the graph has it by now).
        void to(ServerLevel level, TrackConnection curve) {
            if (set && TrackNodes.nodeAt(level, pos) instanceof TrackBlockEntity node && node.endFacing(dir) != null) {
                node.setSwitch(node.endFacing(dir), TrackBlockEntity.SwitchSet.of(curve, pos));
            }
            if (taken) {
                TrackGraph.get(level).setSwitchTo(pos, dir, curve);
            }
        }
    }

    private static void add(ServerLevel level, TrackConnection curve) {
        for (BlockPos pos : new BlockPos[] {curve.a(), curve.b()}) {
            if (TrackNodes.nodeAt(level, pos) instanceof TrackBlockEntity node && node.endOf(curve) != null) {
                node.addConnection(curve);
            }
        }
    }

    // Looks a joint over after one of its curves has gone (or a copy has arrived with only some of them): with none left
    // it goes; left with one at each end that are the halves of one curve, they become that curve again and it goes;
    // otherwise it stays, its switches set as its turnouts now show.
    public static void tidy(ServerLevel level, BlockPos pos) {
        if (!TrackNodes.isJoint(level, pos) || !(TrackNodes.nodeAt(level, pos) instanceof TrackBlockEntity node) || node.leaving()) {
            return;
        }
        if (!node.hasConnections()) {
            level.setBlock(pos, level.getFluidState(pos).createLegacyBlock(), Block.UPDATE_ALL);
            return;
        }
        List<TrackConnection> front = node.connections(NodeEnd.FRONT), back = node.connections(NodeEnd.BACK);
        TrackConnection halves = front.size() == 1 && back.size() == 1 ? joined(pos, back.getFirst(), front.getFirst()) : null;
        // A node that's going itself takes its curves with it: nothing is put back together onto it.
        TrackConnection whole = halves != null && (leaving(level, halves.a()) || leaving(level, halves.b())) ? null : halves;
        if (whole == null) {
            TrackGraphs.flush(level);
            TrackTurnouts.settle(level, pos, node.shape().positive());
            TrackTurnouts.settle(level, pos, node.shape().positive().opposite());
            return;
        }
        // first runs from the whole's first node to the joint, second from the joint to its second node.
        TrackConnection first = back.getFirst(), second = front.getFirst();
        Carried atA = Carried.of(level, first, whole.a()), atB = Carried.of(level, second, whole.b());
        for (TrackConnection half : new TrackConnection[] {first, second}) {
            for (BlockPos end : new BlockPos[] {half.a(), half.b()}) {
                if (TrackNodes.nodeAt(level, end) instanceof TrackBlockEntity holder) {
                    holder.removeConnection(half);
                }
            }
        }
        level.setBlock(pos, level.getFluidState(pos).createLegacyBlock(), Block.UPDATE_ALL);
        add(level, whole);
        TrackGraphs.flush(level);
        atA.to(level, whole);
        atB.to(level, whole);
        Trains.get(level).retrack(position -> onWhole(position, whole, first, second, pos));
    }

    // Whether two curves that meet at a joint, back on one of its ends and front on the other, are stretches of one
    // curve: it runs through the joint as if the joint weren't there.
    public static boolean oneCurve(BlockPos joint, TrackConnection back, TrackConnection front) {
        Bezier before = back.b().equals(joint) ? back.bezier() : back.bezier().reversed();
        Bezier after = front.a().equals(joint) ? front.bezier() : front.bezier().reversed();
        return Bezier.joined(before, after, HALVES) != null;
    }

    private static boolean leaving(ServerLevel level, BlockPos pos) {
        return TrackNodes.nodeAt(level, pos) instanceof TrackBlockEntity node && node.leaving();
    }

    // The one curve that first and second, which meet at the joint, are the halves of: from first's other node, through
    // the joint, to second's. Null when they aren't the halves of one.
    private static @Nullable TrackConnection joined(BlockPos joint, TrackConnection first, TrackConnection second) {
        BlockPos a = first.other(joint), b = second.other(joint);
        if (a.equals(joint) || b.equals(joint) || a.equals(b) && first.leavingDir(a) == second.leavingDir(b)) {
            return null;
        }
        Bezier before = first.b().equals(joint) ? first.bezier() : first.bezier().reversed();
        Bezier after = second.a().equals(joint) ? second.bezier() : second.bezier().reversed();
        Bezier whole = Bezier.joined(before, after, HALVES);
        return whole == null ? null : new TrackConnection(a, first.leavingDir(a), first.jointAt(a), b, second.leavingDir(b).opposite(),
                second.jointAt(b), whole, first.cost() + second.cost());
    }

    // How far along a curve from its node at pos (from that node's anchor) a position on it is, facing its other node; NaN
    // when the position isn't on that curve facing that way.
    private static double from(TrackPosition position, TrackConnection curve, BlockPos pos) {
        BlockPos far = curve.other(pos);
        boolean here = position.pos().equals(pos) && position.dir() == curve.leavingDir(pos)
                && position.curve().map(named -> named.to().equals(far) && named.toDir() == curve.leavingDir(far)).orElse(false);
        return here ? position.s() : Double.NaN;
    }

    private static TrackPosition on(TrackConnection curve, BlockPos pos, double s) {
        BlockPos far = curve.other(pos);
        return TrackPosition.curve(pos, curve.leavingDir(pos), far, curve.leavingDir(far), Math.clamp(s, 0, curve.length()));
    }

    // A position on a curve as a position on the halves it was cut into at a joint: the same place, facing the same way.
    private static TrackPosition onHalves(TrackPosition position, TrackConnection whole, TrackConnection first, TrackConnection second, BlockPos joint) {
        double s = from(position, whole, whole.a());
        if (!Double.isNaN(s)) {
            return s <= first.length() ? on(first, whole.a(), s) : on(second, joint, s - first.length());
        }
        s = from(position, whole, whole.b());
        if (!Double.isNaN(s)) {
            return s <= second.length() ? on(second, whole.b(), s) : on(first, joint, s - second.length());
        }
        return position;
    }

    // A position on either half as a position on the curve they've become again.
    private static TrackPosition onWhole(TrackPosition position, TrackConnection whole, TrackConnection first, TrackConnection second, BlockPos joint) {
        double s = from(position, first, whole.a());
        if (!Double.isNaN(s)) {
            return on(whole, whole.a(), s);
        }
        s = from(position, second, joint);
        if (!Double.isNaN(s)) {
            return on(whole, whole.a(), first.length() + s);
        }
        s = from(position, second, whole.b());
        if (!Double.isNaN(s)) {
            return on(whole, whole.b(), s);
        }
        s = from(position, first, joint);
        if (!Double.isNaN(s)) {
            return on(whole, whole.b(), second.length() + s);
        }
        return position;
    }
}
