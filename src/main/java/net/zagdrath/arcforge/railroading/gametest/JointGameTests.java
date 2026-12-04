/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.gametest;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.zagdrath.arcforge.railroading.registry.ModBlocks;
import net.zagdrath.arcforge.railroading.registry.ModDataComponents;
import net.zagdrath.arcforge.railroading.registry.ModItems;
import net.zagdrath.arcforge.railroading.stock.LocomotiveEntity;
import net.zagdrath.arcforge.railroading.track.NodeEnd;
import net.zagdrath.arcforge.railroading.track.SwitchStandBlockEntity;
import net.zagdrath.arcforge.railroading.track.SwitchStandItem;
import net.zagdrath.arcforge.railroading.track.SwitchStands;
import net.zagdrath.arcforge.railroading.track.TrackBlockEntity;
import net.zagdrath.arcforge.railroading.track.TrackBreaking;
import net.zagdrath.arcforge.railroading.track.TrackConnection;
import net.zagdrath.arcforge.railroading.track.TrackItem;
import net.zagdrath.arcforge.railroading.track.TrackJointBlock;
import net.zagdrath.arcforge.railroading.track.TrackJoints;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.TrackPlacement;
import net.zagdrath.arcforge.railroading.track.TrackSelection;
import net.zagdrath.arcforge.railroading.track.TrackShape;
import net.zagdrath.arcforge.railroading.track.TrackTargeting;
import net.zagdrath.arcforge.railroading.track.TrackTransform;
import net.zagdrath.arcforge.railroading.track.TrackTurnouts;
import net.zagdrath.arcforge.railroading.track.client.TrackMesher;
import net.zagdrath.arcforge.railroading.track.client.TrackRenderGeometry;
import net.zagdrath.arcforge.railroading.track.client.TurnoutMesher;
import net.zagdrath.arcforge.railroading.track.geom.Bezier;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;
import net.zagdrath.arcforge.railroading.track.graph.TrackGraph;
import net.zagdrath.arcforge.railroading.track.graph.TrackGraphs;
import net.zagdrath.arcforge.railroading.track.graph.TrackPosition;
import net.zagdrath.arcforge.railroading.track.graph.TrackStretch;
import net.zagdrath.arcforge.railroading.train.Trains;
import net.zagdrath.arcforge.railroading.train.Vehicle;

// Joints: junctions on curves. The main layout is a north-south node at (2, 2, 2) with a quarter circle of radius 17.5
// leaving it south and turning east to (20, 2, 20); mirrored, the node is at (38, 2, 2) and the curve turns west to the
// same block.
final class JointGameTests {
    static final BlockPos START = new BlockPos(2, 2, 2), MIRRORED_START = new BlockPos(38, 2, 2), END = new BlockPos(20, 2, 20);
    // Where the branch of the main layout leaves the curve (blocks along it), and where it ends, heading south.
    static final double BRANCH_AT = 9;
    static final BlockPos BRANCH_END = new BlockPos(10, 2, 36), MIRRORED_BRANCH_END = new BlockPos(30, 2, 36);
    // Where a branch from the same point would end too soon, still beside the curve.
    static final BlockPos ROOM_END = new BlockPos(6, 2, 18);

    private JointGameTests() {}

    static void floor(GameTestHelper helper, int x0, int z0, int x1, int z1) {
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                helper.setBlock(new BlockPos(x, 1, z), Blocks.STONE);
            }
        }
    }

    // A track block on its own bit of floor.
    static void block(GameTestHelper helper, BlockPos pos, TrackShape shape) {
        helper.setBlock(pos.below(), Blocks.STONE);
        helper.setBlock(pos, ModBlocks.TRACK.get().stateFor(helper.getLevel(), helper.absolutePos(pos), shape));
    }

    static TrackPlacement.End node(GameTestHelper helper, BlockPos pos, Dir8 dir) {
        return TrackPlacement.End.node(helper.absolutePos(pos), dir);
    }

    // The point along blocks from a curve's first node, facing its second (forward) or its first.
    static TrackPlacement.End on(TrackConnection curve, double along, boolean forward) {
        return TrackPlacement.End.on(TrackJoints.CurvePoint.of(curve, along, forward));
    }

    static TrackPlacement.Plan plan(GameTestHelper helper, TrackPlacement.End start, TrackPlacement.End target, CurveFit.Size size) {
        return TrackPlacement.plan(helper.getLevel(), start, target, size, CurveFit.Limits.DEFAULT, 1.0, null);
    }

    // Plans and builds, which has to work; the track graph has it by the time this returns.
    static TrackPlacement.Build build(GameTestHelper helper, TrackPlacement.End start, TrackPlacement.End target, CurveFit.Size size) {
        TrackPlacement.Plan plan = plan(helper, start, target, size);
        helper.assertTrue(plan instanceof TrackPlacement.Build, Component.literal("expected a build, got " + plan));
        TrackPlacement.build(helper.getLevel(), null, (TrackPlacement.Build) plan);
        TrackGraphs.flush(helper.getLevel());
        return (TrackPlacement.Build) plan;
    }

    // The main layout on a floor: the curve.
    static TrackConnection main(GameTestHelper helper, boolean mirrored) {
        floor(helper, 0, 0, 40, 44);
        BlockPos start = mirrored ? MIRRORED_START : START;
        block(helper, start, TrackShape.NORTH_SOUTH);
        return build(helper, node(helper, start, Dir8.SOUTH), node(helper, END, mirrored ? Dir8.WEST : Dir8.EAST), CurveFit.Size.WIDE).connection();
    }

    // The main layout with its branch built: the plan that built it.
    static TrackPlacement.Build branch(GameTestHelper helper, boolean mirrored) {
        TrackConnection main = main(helper, mirrored);
        return build(helper, on(main, BRANCH_AT, true), node(helper, mirrored ? MIRRORED_BRANCH_END : BRANCH_END, Dir8.SOUTH), CurveFit.Size.WIDE);
    }

    // A curve cut at a point: the halves follow it exactly, meet at the point, share its cost by their lengths, and put
    // back together are the curve again. The joint is the block the point lies in, named by the nearest direction to
    // the way the curve runs there.
    static void splitExact(GameTestHelper helper) {
        TrackConnection main = main(helper, false);
        ServerLevel level = helper.getLevel();
        for (double along : new double[] {4, 9, 13.5, 22}) {
            TrackJoints.Planned planned = TrackJoints.split(level, TrackJoints.CurvePoint.of(main, along, true), List.of());
            helper.assertTrue(planned instanceof TrackJoints.Split, Component.literal("a joint at " + along + ", got " + planned));
            TrackJoints.Split split = (TrackJoints.Split) planned;
            Bezier whole = main.bezier(), first = split.first().bezier(), second = split.second().bezier();
            double u = main.path().parameterAt(along);
            for (int i = 0; i <= 20; i++) {
                double v = i / 20.0;
                helper.assertTrue(first.point(v).distanceTo(whole.point(u * v)) < 1e-6 && second.point(v).distanceTo(whole.point(u + (1 - u) * v)) < 1e-6,
                        Component.literal("the halves follow the curve, at " + along));
            }
            Vec3d anchor = main.path().positionAt(along);
            helper.assertTrue(split.anchor().distanceTo(anchor) < 1e-3 && first.p3().equals(second.p0()), Component.literal("they meet at the point"));
            helper.assertValueEqual(split.joint(), BlockPos.containing(anchor.x(), anchor.y(), anchor.z()), Component.literal("the joint's block"));
            helper.assertValueEqual(split.dir(), Dir8.nearest(main.path().tangentAt(along)), Component.literal("the joint's direction"));
            helper.assertTrue(split.first().jointAt(split.joint()) && split.second().jointAt(split.joint()) && !split.first().aJoint() && !split.second().bJoint(),
                    Component.literal("the halves end at the joint, and at the curve's nodes as it did"));
            helper.assertTrue(split.first().a().equals(main.a()) && split.first().aDir() == main.aDir() && split.second().b().equals(main.b())
                    && split.second().bDir() == main.bDir(), Component.literal("the halves keep the curve's ends"));
            double firstLength = split.first().path().length(), secondLength = split.second().path().length();
            helper.assertTrue(Math.abs(firstLength - along) < 1e-3 && Math.abs(firstLength + secondLength - main.path().length()) < 1e-3,
                    Component.literal("their lengths, " + firstLength + " and " + secondLength));
            helper.assertValueEqual(split.first().cost() + split.second().cost(), main.cost(), Component.literal("their costs make the curve's"));
            helper.assertValueEqual(split.first().cost(), (int) Math.round(main.cost() * firstLength / (firstLength + secondLength)),
                    Component.literal("shared by length"));
            Bezier joined = Bezier.joined(first, second, 1e-6);
            helper.assertTrue(joined != null && joined.p1().distanceTo(whole.p1()) < 1e-6 && joined.p2().distanceTo(whole.p2()) < 1e-6
                    && joined.p0().equals(whole.p0()) && joined.p3().equals(whole.p3()), Component.literal("put back together they're the curve, got " + joined));
        }
        helper.succeed();
    }

    // Track built from a point on a curve: the curve becomes its two halves, ending at a joint in the block the point
    // lies in, and the new curve leaves the joint tangent to them, costing what any curve its length does. The joint's
    // end the new curve is on is a turnout whose toe is the point; its other end isn't.
    static void branch(GameTestHelper helper) {
        TrackConnection main = main(helper, false);
        ServerLevel level = helper.getLevel();
        Vec3d point = main.path().positionAt(BRANCH_AT), way = main.path().tangentAt(BRANCH_AT);
        TrackPlacement.Build build = build(helper, on(main, BRANCH_AT, true), node(helper, BRANCH_END, Dir8.SOUTH), CurveFit.Size.WIDE);
        helper.assertValueEqual(build.joints().size(), 1, Component.literal("curves cut"));
        TrackJoints.Split split = build.joints().getFirst();
        TrackConnection branch = build.connection();
        BlockPos joint = split.joint();
        helper.assertTrue(level.getBlockState(joint).getBlock() instanceof TrackJointBlock, Component.literal("a joint in the point's block"));
        helper.assertValueEqual(joint, BlockPos.containing(point.x(), point.y(), point.z()), Component.literal("the joint's block"));
        helper.assertValueEqual(build.items(), branch.cost() + 1, Component.literal("it costs the new curve and its end block; the joint is free"));
        helper.assertValueEqual(branch.cost(), (int) Math.ceil(branch.path().length() - 1e-9), Component.literal("the curve's cost"));

        TrackBlockEntity node = helper.getBlockEntity(helper.relativePos(joint), TrackBlockEntity.class);
        helper.assertTrue(node.isJoint() && node.anchor().distanceTo(point) < 1e-3, Component.literal("the joint is at the point, got " + node.anchor()));
        NodeEnd ahead = node.endFacing(split.dir()), behind = node.endFacing(split.dir().opposite());
        helper.assertValueEqual(node.connections(behind), List.of(split.first()), Component.literal("the first half on the joint's back end"));
        helper.assertTrue(node.connections(ahead).size() == 2 && node.connections(ahead).contains(split.second()) && node.connections(ahead).contains(branch),
                Component.literal("the second half and the new curve on its front end"));
        TrackBlockEntity start = helper.getBlockEntity(START, TrackBlockEntity.class), end = helper.getBlockEntity(END, TrackBlockEntity.class);
        helper.assertValueEqual(start.connections(), List.of(split.first()), Component.literal("the curve's first node holds its first half"));
        helper.assertValueEqual(end.connections(), List.of(split.second()), Component.literal("and its second node the second"));
        helper.assertTrue(branch.aJoint() && !branch.bJoint() && branch.a().equals(joint), Component.literal("the new curve leaves the joint"));
        helper.assertTrue(branch.bezier().p0().distanceTo(node.anchor()) < 1e-6 && branch.heading(joint).distanceTo(split.second().heading(joint)) < 1e-9
                && branch.heading(joint).distanceTo(way) < 0.01, Component.literal("from the point, the way the curve runs there"));
        helper.assertTrue(branch.bezier().p3().distanceTo(TrackNodes.edge(helper.absolutePos(BRANCH_END), Dir8.NORTH)) < 1e-6,
                Component.literal("to the edge of its end block"));

        TrackTurnouts.Turnout turnout = TrackTurnouts.at(level, joint, split.dir());
        helper.assertTrue(turnout != null && turnout.joint() && turnout.routes().size() == 2, Component.literal("the joint's front end is a turnout, got " + turnout));
        helper.assertTrue(turnout.toe().distanceTo(node.anchor()) < 1e-6 && turnout.heading().distanceTo(way) < 0.01, Component.literal("its toe is the point"));
        // The curve turns east, to the left of someone going south along it, and the branch carries on to its right.
        helper.assertValueEqual(turnout.left().curve(), split.second(), Component.literal("the curve's second half is its left route"));
        helper.assertValueEqual(turnout.right().curve(), branch, Component.literal("the new curve its right"));
        helper.assertValueEqual(turnout.routes().get(turnout.through()).curve(), split.second(), Component.literal("the curve runs through it"));
        helper.assertValueEqual(turnout.set().curve(), split.second(), Component.literal("and it's set for the curve to start with"));
        helper.assertTrue(turnout.complete() && turnout.length() > 4 && turnout.length() < Math.min(branch.path().length(), split.second().path().length()),
                Component.literal("it ends before either route does, at " + turnout.length()));
        helper.assertTrue(TrackTurnouts.at(level, joint, split.dir().opposite()) == null, Component.literal("the joint's back end isn't one"));
        helper.assertTrue(Math.abs(TrackTurnouts.trim(level, branch, joint) - turnout.length()) < 1e-9
                && Math.abs(TrackTurnouts.trim(level, split.second(), joint) - turnout.length()) < 1e-9 && TrackTurnouts.trim(level, split.first(), joint) == 0,
                Component.literal("its routes are drawn from where it ends, and the first half all the way to it"));
        helper.succeed();
    }

    // The turnout at a joint as it's drawn: it builds, winds the right way and has blades; its rails run where its two
    // curves' rails do, from the toe to where it ends; and past it each curve's own ties carry on.
    static void turnoutMesh(GameTestHelper helper) {
        turnoutMesh(helper, false);
    }

    // The same off a curve turning the other way: the branch is the turnout's left route.
    static void turnoutMeshMirrored(GameTestHelper helper) {
        turnoutMesh(helper, true);
    }

    private static void turnoutMesh(GameTestHelper helper, boolean mirrored) {
        {
            TrackPlacement.Build build = branch(helper, mirrored);
            ServerLevel level = helper.getLevel();
            TrackJoints.Split split = build.joints().getFirst();
            TrackTurnouts.Turnout turnout = TrackTurnouts.at(level, split.joint(), split.dir());
            helper.assertTrue(turnout != null, Component.literal("a turnout"));
            Vec3d origin = TrackRenderGeometry.origin(split.joint());
            TrackMesher.Mesh mesh = TurnoutMesher.mesh(TrackRenderGeometry.complex(level, turnout).spec(), origin);
            TrackMesherGameTests.assertWinding(helper, mesh);
            boolean blades = false;
            for (boolean blade : mesh.blades()) {
                blades |= blade;
            }
            helper.assertTrue(blades, Component.literal("blades"));
            // The outer rail of each route is a stock rail, whole all the way: the running surface is over its middle.
            for (TrackTurnouts.Route route : turnout.routes()) {
                int outer = route == turnout.left() ? 1 : -1;
                for (double s = 0.25; s < turnout.length() - 0.25; s += 0.5) {
                    Vec3d t = route.path().tangentAt(s);
                    // Left of a way is its z and minus its x.
                    Vec3d rail = route.path().positionAt(s).add(new Vec3d(t.z(), 0, -t.x()).scale(outer * TrackMesher.GAUGE));
                    helper.assertTrue(runningNear(mesh, origin, rail) < 1 / 16.0, Component.literal("a rail where the " + turnout.name(route)
                            + " route's outer rail runs, " + s + " along" + (mirrored ? ", mirrored" : "")));
                }
            }
            TrackMesher.Spec onward = TrackRenderGeometry.connection(level, build.connection());
            helper.assertTrue(onward != null && Math.abs(onward.start() - turnout.length()) < 1e-9
                    && Math.abs(onward.ties().first() - turnout.length() - TrackMesher.TIE_PITCH / 2) < 1e-9,
                    Component.literal("the new curve's ties start half a spacing past the turnout"));
            // The first half runs up to the joint with no turnout: its last tie is half a spacing short of the point.
            TrackMesher.Spec before = TrackRenderGeometry.connection(level, split.first());
            helper.assertTrue(before != null && Math.abs(before.end() - split.first().path().length()) < 1e-9
                    && Math.abs(before.ties().last() - (before.end() - TrackMesher.TIE_PITCH / 2)) < 1e-9, Component.literal("the first half's ties run up to the joint"));
            TrackRenderGeometry.Surroundings around = TrackRenderGeometry.surroundings(level, split.first(), before);
            for (boolean hidden : around.hiddenTies()) {
                helper.assertFalse(hidden, Component.literal("and none are left out for the curves beyond it"));
            }
        }
        helper.succeed();
    }

    // How far (blocks, across the ground) a point is from the nearest of a mesh's running surfaces: nothing when it's
    // over one.
    static double runningNear(TrackMesher.Mesh mesh, Vec3d origin, Vec3d point) {
        float[] v = mesh.vertices();
        double px = point.x() - origin.x(), pz = point.z() - origin.z(), nearest = Double.MAX_VALUE;
        for (int q = 0; q < mesh.quadCount(); q++) {
            if (mesh.textures()[q] != TrackMesher.Texture.RUNNING) {
                continue;
            }
            boolean left = false, right = false;
            for (int corner = 0; corner < 4; corner++) {
                int i = (q * 4 + corner) * TrackMesher.STRIDE, j = (q * 4 + (corner + 1) % 4) * TrackMesher.STRIDE;
                double ax = v[i], az = v[i + 2], dx = v[j] - ax, dz = v[j + 2] - az;
                double side = dx * (pz - az) - dz * (px - ax), l2 = dx * dx + dz * dz;
                left |= side > 0;
                right |= side < 0;
                double t = l2 < 1e-12 ? 0 : Math.clamp(((px - ax) * dx + (pz - az) * dz) / l2, 0, 1);
                nearest = Math.min(nearest, Math.hypot(ax + dx * t - px, az + dz * t - pz));
            }
            if (!left || !right) {
                return 0;
            }
        }
        return nearest;
    }

    // Breaking the branch leaves the two halves of one curve at the joint: they become that curve again, exactly, and
    // the joint goes. The branch's track comes back; the curve's cost is what it was.
    static void breakBranch(GameTestHelper helper) {
        TrackConnection main = main(helper, false);
        ServerLevel level = helper.getLevel();
        TrackPlacement.Build build = build(helper, on(main, BRANCH_AT, true), node(helper, BRANCH_END, Dir8.SOUTH), CurveFit.Size.WIDE);
        BlockPos joint = build.joints().getFirst().joint();
        TrackBreaking.remove(level, build.connection(), false);
        helper.assertTrue(level.getBlockState(joint).isAir(), Component.literal("the joint has gone"));
        TrackBlockEntity start = helper.getBlockEntity(START, TrackBlockEntity.class), end = helper.getBlockEntity(END, TrackBlockEntity.class);
        helper.assertTrue(start.connections().size() == 1 && start.connections().equals(end.connections()), Component.literal("one curve between its nodes again"));
        TrackConnection whole = start.connections().getFirst();
        helper.assertValueEqual(whole, main, Component.literal("joining the same ends"));
        helper.assertTrue(!whole.aJoint() && !whole.bJoint() && whole.cost() == main.cost(), Component.literal("of the same cost, got " + whole.cost()));
        Bezier now = whole.a().equals(main.a()) ? whole.bezier() : whole.bezier().reversed(), before = main.bezier();
        helper.assertTrue(now.p0().distanceTo(before.p0()) < 1e-6 && now.p1().distanceTo(before.p1()) < 1e-6 && now.p2().distanceTo(before.p2()) < 1e-6
                && now.p3().distanceTo(before.p3()) < 1e-6, Component.literal("the same curve exactly, got " + now + " for " + before));
        helper.assertTrue(helper.getBlockEntity(BRANCH_END, TrackBlockEntity.class).connections().isEmpty(), Component.literal("the branch has gone from its end"));
        helper.succeed();
    }

    // Breaking one half of the curve leaves the other half and the branch joined end to end at the joint, which stays:
    // a plain join, with no turnout. Breaking another leaves the last ending at the joint, a dead end; and with the last
    // the joint goes.
    static void breakHalf(GameTestHelper helper) {
        TrackConnection main = main(helper, false);
        ServerLevel level = helper.getLevel();
        TrackPlacement.Build build = build(helper, on(main, BRANCH_AT, true), node(helper, BRANCH_END, Dir8.SOUTH), CurveFit.Size.WIDE);
        TrackJoints.Split split = build.joints().getFirst();
        BlockPos joint = split.joint();
        TrackBreaking.remove(level, split.second(), false);
        helper.assertTrue(level.getBlockState(joint).getBlock() instanceof TrackJointBlock, Component.literal("the joint stays"));
        TrackBlockEntity node = helper.getBlockEntity(helper.relativePos(joint), TrackBlockEntity.class);
        helper.assertTrue(node.connections().size() == 2 && node.has(split.first()) && node.has(build.connection()), Component.literal("with the first half and the branch"));
        helper.assertTrue(TrackTurnouts.at(level, joint, split.dir()) == null && TrackTurnouts.at(level, joint, split.dir().opposite()) == null,
                Component.literal("which is no turnout"));
        helper.assertTrue(helper.getBlockEntity(END, TrackBlockEntity.class).connections().isEmpty(), Component.literal("the half has gone from its other node"));
        TrackMesher.Spec onward = TrackRenderGeometry.connection(level, build.connection());
        helper.assertTrue(onward != null && onward.start() == 0 && Math.abs(onward.ties().first() - TrackMesher.TIE_PITCH / 2) < 1e-9,
                Component.literal("the branch is drawn from the joint, its ties carrying on from the half's"));

        TrackBreaking.remove(level, split.first(), false);
        helper.assertTrue(level.getBlockState(joint).getBlock() instanceof TrackJointBlock && node.connections().equals(List.of(build.connection())),
                Component.literal("the branch alone ends at the joint"));
        TrackBreaking.remove(level, build.connection(), false);
        helper.assertTrue(level.getBlockState(joint).isAir(), Component.literal("and the joint goes with its last curve"));
        helper.succeed();
    }

    // What a plan was refused for, which it has to have been.
    static CurveFit.Reason reason(GameTestHelper helper, TrackPlacement.Plan plan) {
        helper.assertTrue(plan instanceof TrackPlacement.Refused, Component.literal("expected a refusal, got " + plan));
        return ((TrackPlacement.Refused) plan).invalid().reason();
    }

    // The track ahead of a place, as trains follow it by the switches, which has to run to another place without a
    // break or a kink.
    static void run(GameTestHelper helper, TrackGraph graph, @Nullable TrackPosition from, Vec3d to, String what) {
        TrackStretch stretch = from == null ? null : TrackStretch.around(graph, from, 0, 200);
        helper.assertTrue(stretch != null, Component.literal("track to follow " + what));
        Vec3d end = stretch.positionAt(stretch.max());
        helper.assertTrue(end.distanceTo(to) < 1e-3, Component.literal(what + ": it ends at " + end + ", not " + to));
        Vec3d before = stretch.positionAt(0), way = stretch.tangentAt(0);
        for (double d = 0.125; d <= stretch.max(); d += 0.125) {
            Vec3d at = stretch.positionAt(d), heading = stretch.tangentAt(d);
            helper.assertTrue(at.distanceTo(before) < 0.125 + 1e-3 && at.distanceTo(before) > 0.1 && heading.distanceTo(way) < 0.05,
                    Component.literal(what + ": a break or a kink " + d + " blocks along"));
            before = at;
            way = heading;
        }
    }

    // The track graph has the joint as a vertex with three ways out of it: the curve's first half from its back end,
    // and its second half and the branch from its front. Track followed to the joint's front end from its back takes
    // the route the switch is set for, the curve's own until it's thrown; followed from the end of either of those two
    // it runs through to the first half whichever way the switch lies. Either way it runs through the joint without a
    // kink.
    static void graph(GameTestHelper helper) {
        TrackPlacement.Build build = branch(helper, false);
        ServerLevel level = helper.getLevel();
        TrackGraph graph = TrackGraph.get(level);
        TrackJoints.Split split = build.joints().getFirst();
        TrackConnection branch = build.connection();
        BlockPos joint = split.joint(), start = helper.absolutePos(START), end = helper.absolutePos(END), branchEnd = helper.absolutePos(BRANCH_END);
        helper.assertTrue(graph.isVertex(joint), Component.literal("the joint is a vertex"));
        helper.assertTrue(graph.curves().contains(split.first()) && graph.curves().contains(split.second()) && graph.curves().contains(branch)
                && !graph.curves().contains(split.curve()), Component.literal("the halves and the branch are curves of the graph, and the curve they were isn't"));
        List<TrackGraph.Route> ahead = graph.routes(joint, split.dir()), behind = graph.routes(joint, split.dir().opposite());
        helper.assertTrue(ahead.size() == 2 && behind.size() == 1, Component.literal("two ways on from its front end and one from its back, got "
                + ahead.size() + " and " + behind.size()));
        helper.assertTrue(behind.getFirst().far().equals(start) && ahead.stream().anyMatch(route -> route.far().equals(end))
                && ahead.stream().anyMatch(route -> route.far().equals(branchEnd)), Component.literal("to the curve's two nodes and the branch's end"));
        helper.assertTrue(behind.getFirst().path().positionAt(0).distanceTo(split.anchor()) < 1e-6
                && ahead.getFirst().path().positionAt(0).distanceTo(split.anchor()) < 1e-6 && ahead.getLast().path().positionAt(0).distanceTo(split.anchor()) < 1e-6,
                Component.literal("all three from the joint's point"));
        helper.assertValueEqual(graph.route(joint, split.dir()).far(), end, Component.literal("set for the curve to start with"));

        TrackPosition from = graph.positionAt(start, Dir8.SOUTH);
        run(helper, graph, from, TrackNodes.anchor(end), "by the switch, set for the curve, to the curve's end");
        helper.assertValueEqual(TrackTurnouts.flip(level, TrackTurnouts.at(level, joint, split.dir())), "right", Component.literal("the switch thrown"));
        helper.assertValueEqual(graph.route(joint, split.dir()).far(), branchEnd, Component.literal("thrown, the graph's switch takes the branch"));
        run(helper, graph, from, TrackNodes.anchor(branchEnd), "by the switch, thrown, to the branch's end");
        for (int thrown = 0; thrown < 2; thrown++) {
            run(helper, graph, graph.positionAt(end, Dir8.WEST), TrackNodes.anchor(start), "from the curve's end back through the joint");
            run(helper, graph, graph.positionAt(branchEnd, Dir8.NORTH), TrackNodes.anchor(start), "from the branch's end back through the joint");
            helper.assertValueEqual(TrackTurnouts.flip(level, TrackTurnouts.at(level, joint, split.dir())), thrown == 0 ? "left" : "right",
                    Component.literal("the switch thrown again"));
        }
        helper.succeed();
    }

    // Track ended on a curve: aiming at the curve gives the two ways it could end there, at the same tidy point, the way
    // the player looks first. Built, the curve is cut as it is for a start, and the new track arrives at the joint
    // tangent to it, travelling the way its point faced: it shares the joint's end with the half it merges into, a
    // turnout that a train on it trails through. An aim near a joint that's there means that joint.
    static void endOnCurve(GameTestHelper helper) {
        TrackConnection main = main(helper, false);
        ServerLevel level = helper.getLevel();
        BlockPos from = new BlockPos(12, 2, 40);
        block(helper, from, TrackShape.NORTH_SOUTH);
        Vec3d way = main.path().tangentAt(BRANCH_AT);
        List<TrackTargeting.Target> targets = TrackTargeting.onCurve(level, main, BRANCH_AT + 0.2, new Vec3d(-0.3, 0, -1));
        helper.assertValueEqual(targets.size(), 2, Component.literal("ways to end there"));
        TrackJoints.CurvePoint faced = targets.getFirst().point(), other = targets.getLast().point();
        helper.assertTrue(faced != null && other != null && Math.abs(faced.along(main) - BRANCH_AT) < 1e-9 && Math.abs(other.along(main) - BRANCH_AT) < 1e-9,
                Component.literal("both at the nearest half block along the curve, got " + faced + " and " + other));
        helper.assertTrue(!faced.forward(main) && other.forward(main), Component.literal("looking north, the one travelling north along the curve is first"));
        helper.assertValueEqual(targets.getFirst().dir(), Dir8.nearest(way.scale(-1)), Component.literal("named by the nearest direction to the way it travels"));
        helper.assertTrue(TrackTargeting.onCurve(level, main, BRANCH_AT + 0.2, new Vec3d(0.3, 0, 1)).getFirst().point().forward(main),
                Component.literal("looking south, the one travelling south is first"));
        helper.assertTrue(plan(helper, node(helper, from, Dir8.NORTH), targets.getLast().end(), CurveFit.Size.WIDE) instanceof TrackPlacement.Refused,
                Component.literal("from the south, track can't end there travelling south"));

        TrackPlacement.Build build = build(helper, node(helper, from, Dir8.NORTH), targets.getFirst().end(), CurveFit.Size.WIDE);
        helper.assertValueEqual(build.joints().size(), 1, Component.literal("curves cut"));
        TrackJoints.Split split = build.joints().getFirst();
        TrackConnection joining = build.connection();
        BlockPos joint = split.joint();
        helper.assertTrue(!split.forward() && joining.bJoint() && !joining.aJoint() && joining.b().equals(joint), Component.literal("the new curve ends at the joint"));
        helper.assertValueEqual(build.items(), joining.cost(), Component.literal("it costs the new curve alone"));
        TrackBlockEntity node = helper.getBlockEntity(helper.relativePos(joint), TrackBlockEntity.class);
        helper.assertValueEqual(node.connections(node.endFacing(split.dir().opposite())), List.of(split.first()), Component.literal("the first half on the joint's back end"));
        helper.assertTrue(node.connections(node.endFacing(split.dir())).size() == 2 && node.connections(node.endFacing(split.dir())).contains(joining),
                Component.literal("the new curve on its front end with the second half"));
        Bezier bezier = joining.bezier();
        Vec3d arriving = bezier.p3().subtract(bezier.p2()).normalize();
        helper.assertTrue(bezier.p3().distanceTo(node.anchor()) < 1e-6 && arriving.distanceTo(split.second().heading(joint).scale(-1)) < 1e-6
                && arriving.distanceTo(way.scale(-1)) < 0.01, Component.literal("it arrives at the point travelling back along the curve"));
        TrackTurnouts.Turnout turnout = TrackTurnouts.at(level, joint, split.dir());
        helper.assertTrue(turnout != null && turnout.complete() && turnout.routes().size() == 2 && turnout.through() >= 0
                && turnout.routes().get(turnout.through()).curve().equals(split.second()), Component.literal("a turnout the curve runs through, got " + turnout));
        TrackGraph graph = TrackGraph.get(level);
        run(helper, graph, graph.positionAt(helper.absolutePos(from), Dir8.NORTH), TrackNodes.anchor(helper.absolutePos(START)), "along the new curve and on up the curve");

        // An aim within a block of the joint, on any of its curves, means the joint.
        helper.assertTrue(joint.equals(TrackJoints.aim(level, split.second(), 0.6).joint())
                && joint.equals(TrackJoints.aim(level, split.first(), split.first().path().length() - 0.4).joint())
                && joint.equals(TrackJoints.aim(level, joining, joining.path().length() - 0.9).joint()), Component.literal("near the joint, the joint"));
        helper.assertTrue(TrackJoints.aim(level, split.second(), 1.5).joint() == null, Component.literal("further off, a point of its own"));
        // Travelling north along the first half, track arrives at its back end; south, at its front.
        List<TrackTargeting.Target> atJoint = TrackTargeting.onCurve(level, split.first(), split.first().path().length() - 0.4, new Vec3d(0, 0, -1));
        helper.assertValueEqual(atJoint.getFirst(), new TrackTargeting.Target(joint, split.dir().opposite()), Component.literal("the target at the joint, looking north"));
        helper.assertValueEqual(atJoint.getLast(), new TrackTargeting.Target(joint, split.dir()), Component.literal("and the other way"));
        helper.succeed();
    }

    // Where an aim at a curve is taken: to the nearest half block along it, or to its middle, and out of the stretches
    // where no joint can be made, to the nearest place one can: 3 blocks from the curve's ends, and past a turnout.
    static void snap(GameTestHelper helper) {
        TrackConnection main = main(helper, false);
        ServerLevel level = helper.getLevel();
        double length = main.path().length();
        helper.assertTrue(TrackJoints.snap(level, main, 9.2) == 9 && TrackJoints.snap(level, main, 9.3) == 9.5, Component.literal("to the nearest half block"));
        helper.assertTrue(TrackJoints.snap(level, main, length / 2 + 0.2) == length / 2, Component.literal("or to the middle, when that's as near"));
        helper.assertTrue(TrackJoints.snap(level, main, 1) == 3 && TrackJoints.snap(level, main, length - 0.5) == 24, Component.literal("no nearer the ends than 3 blocks, got "
                + TrackJoints.snap(level, main, 1) + " and " + TrackJoints.snap(level, main, length - 0.5)));
        List<double[]> free = TrackJoints.free(level, main);
        helper.assertTrue(free.size() == 1 && free.getFirst()[0] == TrackJoints.CLEARANCE && Math.abs(free.getFirst()[1] - (length - TrackJoints.CLEARANCE)) < 1e-9,
                Component.literal("a joint can go anywhere between"));

        TrackPlacement.Build build = build(helper, on(main, BRANCH_AT, true), node(helper, BRANCH_END, Dir8.SOUTH), CurveFit.Size.WIDE);
        TrackJoints.Split split = build.joints().getFirst();
        TrackTurnouts.Turnout turnout = TrackTurnouts.at(level, split.joint(), split.dir());
        double past = Math.ceil(turnout.length() / TrackJoints.SNAP - 1e-6) * TrackJoints.SNAP;
        helper.assertTrue(turnout.length() > TrackJoints.CLEARANCE && TrackJoints.snap(level, split.second(), 2) == past
                && TrackJoints.snap(level, build.connection(), 2) == past, Component.literal("past the joint's turnout on both its routes, at " + past));
        double most = split.first().path().length() - TrackJoints.CLEARANCE, short3 = TrackJoints.snap(level, split.first(), 7);
        helper.assertTrue(short3 <= most + 1e-6 && short3 > most - TrackJoints.SNAP - 1e-6, Component.literal("and 3 blocks short of the joint on the half that runs up to it, got "
                + short3));
        helper.succeed();
    }

    // A player with track in hand, aiming down at a curve: using it selects a start there, at a tidy point, leaving the
    // way they look, and makes nothing yet. Building from it makes the joint and the branch, and takes the branch's
    // track from their hand. Aimed near the joint afterwards, it selects the joint itself, by the end they look
    // towards. Out of reach of the curve, nothing is selected.
    static void select(GameTestHelper helper) {
        TrackConnection main = main(helper, false);
        ServerLevel level = helper.getLevel();
        ServerPlayer player = FakePlayerFactory.getMinecraft(level);
        player.setGameMode(GameType.SURVIVAL);
        player.setShiftKeyDown(false);
        player.getInventory().clearContent();
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(ModItems.TRACK.get(), 64));
        ItemStack stack = player.getMainHandItem();
        Vec3d point = main.path().positionAt(BRANCH_AT);

        // Looking south and steeply down, from 3 blocks off.
        aim(player, point, 0, 3);
        helper.assertTrue(TrackJoints.useByPlayer(player, InteractionHand.MAIN_HAND, main.a(), main.aDir(), main.b(), main.bDir().opposite()),
                Component.literal("used on the curve"));
        TrackSelection selection = TrackItem.selection(stack);
        helper.assertTrue(selection != null && selection.point().isPresent(), Component.literal("a point on the curve is selected, got " + selection));
        TrackJoints.CurvePoint start = selection.point().get();
        helper.assertTrue(start.on(main) && start.forward(main) && Math.abs(start.s() - BRANCH_AT) < 1e-9, Component.literal("the tidy point, facing south along it, got "
                + start));
        helper.assertTrue(selection.pos().equals(BlockPos.containing(point.x(), point.y(), point.z())) && selection.dir() == Dir8.nearest(main.path().tangentAt(BRANCH_AT)),
                Component.literal("named by its block and the nearest direction"));
        helper.assertTrue(level.getBlockState(selection.pos()).isAir() && helper.getBlockEntity(START, TrackBlockEntity.class).connections().equals(List.of(main)),
                Component.literal("selecting makes no joint"));
        helper.assertFalse(TrackItem.selectOnCurve(player, stack, main, 15), Component.literal("with a start selected, a use doesn't select another"));

        TrackPlacement.Plan built = TrackPlacement.place(player, selection.start(), node(helper, BRANCH_END, Dir8.SOUTH), CurveFit.Size.WIDE);
        helper.assertTrue(built instanceof TrackPlacement.Build, Component.literal("built from the selection, got " + built));
        TrackPlacement.Build build = (TrackPlacement.Build) built;
        TrackJoints.Split split = build.joints().getFirst();
        helper.assertTrue(level.getBlockState(split.joint()).getBlock() instanceof TrackJointBlock && split.joint().equals(selection.pos()),
                Component.literal("the joint is where the selection said"));
        helper.assertValueEqual(stack.getCount(), 64 - build.items(), Component.literal("track left in hand"));
        helper.assertValueEqual(build.items(), build.connection().cost() + 1, Component.literal("the branch's cost and its end block"));

        // Near the joint, the joint: looking south its front end, looking north its back.
        stack.remove(ModDataComponents.TRACK_SELECTION.get());
        TrackConnection second = split.second();
        aim(player, second.path().positionAt(0.5), 0, 3);
        helper.assertTrue(TrackJoints.useByPlayer(player, InteractionHand.MAIN_HAND, second.a(), second.aDir(), second.b(), second.bDir().opposite()),
                Component.literal("used on the curve by the joint"));
        helper.assertValueEqual(TrackItem.selection(stack), new TrackSelection(split.joint(), split.dir(), level.dimension()), Component.literal("the joint's front end"));
        stack.remove(ModDataComponents.TRACK_SELECTION.get());
        aim(player, second.path().positionAt(0.5), 180, 3);
        helper.assertTrue(TrackJoints.useByPlayer(player, InteractionHand.MAIN_HAND, second.a(), second.aDir(), second.b(), second.bDir().opposite()),
                Component.literal("used there looking north"));
        helper.assertValueEqual(TrackItem.selection(stack), new TrackSelection(split.joint(), split.dir().opposite(), level.dimension()),
                Component.literal("the joint's back end"));
        stack.remove(ModDataComponents.TRACK_SELECTION.get());

        aim(player, second.path().positionAt(10), 0, 9);
        helper.assertFalse(TrackJoints.useByPlayer(player, InteractionHand.MAIN_HAND, second.a(), second.aDir(), second.b(), second.bDir().opposite()),
                Component.literal("out of reach"));
        helper.assertTrue(TrackItem.selection(stack) == null, Component.literal("nothing is selected"));
        player.getInventory().clearContent();
        helper.succeed();
    }

    // Stands a player so that they look at a point from so far off, facing yaw and 80 degrees down.
    private static void aim(ServerPlayer player, Vec3d point, float yaw, double distance) {
        player.setYRot(yaw);
        player.setXRot(80);
        Vec3 eye = TrackNodes.toVec3(point).subtract(player.getViewVector(1.0F).scale(distance));
        player.setPos(eye.x, eye.y - player.getEyeHeight(), eye.z);
    }

    // A switch stand for a joint's turnout: a player with the stand in hand uses it on a curve of the turnout to select
    // its switch (the joint has no block to click), then on the ground beside the points to place it. The turnout knows
    // its stand and gains the rods out to it; using the stand throws the switch, for trains too; broken, it's forgotten.
    static void stand(GameTestHelper helper) {
        TrackPlacement.Build build = branch(helper, false);
        ServerLevel level = helper.getLevel();
        TrackJoints.Split split = build.joints().getFirst();
        BlockPos joint = split.joint();
        TrackTurnouts.Turnout turnout = TrackTurnouts.at(level, joint, split.dir());
        TurnoutMesher.StandPlace place = TrackRenderGeometry.standPlace(turnout);
        helper.assertTrue(place != null, Component.literal("a place for a stand"));
        // On the left of the points as they leave, 3 blocks out.
        BlockPos stand = BlockPos.containing(place.rod().x() - 3 * place.across().x(), joint.getY(), place.rod().z() - 3 * place.across().z());
        helper.assertFalse(Double.isNaN(SwitchStands.out(level, turnout, stand)), Component.literal("in line, 3 out: allowed"));
        helper.assertTrue(Double.isNaN(SwitchStands.out(level, turnout, joint)), Component.literal("not on the track"));

        ServerPlayer player = FakePlayerFactory.getMinecraft(level);
        player.setGameMode(GameType.SURVIVAL);
        player.setShiftKeyDown(false);
        player.getInventory().clearContent();
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(ModItems.SWITCH_STAND.get(), 2));
        ItemStack stack = player.getMainHandItem();
        player.setPos(Vec3.atCenterOf(stand).add(0, 3, 0));
        // The curve leading up to the joint has no turnout of its own: a use on it near the joint means the one it leads
        // into. And so does a use on either route.
        TrackSelection wanted = new TrackSelection(joint, split.dir(), level.dimension());
        helper.assertTrue(SwitchStandItem.selectOnCurve(player, stack, split.first(), split.first().path().length() - 1) && wanted.equals(SwitchStandItem.selection(stack)),
                Component.literal("selected from the curve leading into it, got " + SwitchStandItem.selection(stack)));
        stack.remove(ModDataComponents.SWITCH_SELECTION.get());
        helper.assertTrue(SwitchStandItem.selectOnCurve(player, stack, build.connection(), 2) && wanted.equals(SwitchStandItem.selection(stack)),
                Component.literal("selected from the branch"));
        BlockPos ground = stand.below();
        stack.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(ground).relative(Direction.UP, 0.5), Direction.UP, ground, false)));
        helper.assertTrue(level.getBlockEntity(stand) instanceof SwitchStandBlockEntity, Component.literal("the stand is placed"));
        helper.assertTrue(SwitchStandItem.selection(stack) == null && stack.getCount() == 1, Component.literal("one stand used, and the selection with it"));
        turnout = TrackTurnouts.at(level, joint, split.dir());
        helper.assertValueEqual(turnout.stand(), stand, Component.literal("the turnout knows its stand"));
        TrackMesher.Mesh mesh = TurnoutMesher.mesh(TrackRenderGeometry.turnout(turnout), TrackRenderGeometry.origin(joint));
        boolean rods = false;
        for (TrackMesher.Texture texture : mesh.textures()) {
            rods |= texture == TrackMesher.Texture.STEEL;
        }
        helper.assertTrue(rods, Component.literal("rods out to the stand"));
        TrackMesherGameTests.assertWinding(helper, mesh);
        helper.assertFalse(SwitchStandItem.selectOnCurve(player, stack, build.connection(), 2), Component.literal("a switch with a stand isn't selected for another"));

        TrackGraph graph = TrackGraph.get(level);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(stand), Direction.UP, stand, false);
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        helper.assertTrue(level.getBlockState(stand).useWithoutItem(level, player, hit).consumesAction(), Component.literal("the stand used"));
        helper.assertValueEqual(TrackTurnouts.at(level, joint, split.dir()).set().curve(), build.connection(), Component.literal("thrown for the branch"));
        helper.assertValueEqual(graph.route(joint, split.dir()).far(), helper.absolutePos(BRANCH_END), Component.literal("for trains too"));
        level.getBlockState(stand).useWithoutItem(level, player, hit);
        helper.assertValueEqual(TrackTurnouts.at(level, joint, split.dir()).set().curve(), split.second(), Component.literal("and back for the curve"));
        helper.assertValueEqual(graph.route(joint, split.dir()).far(), helper.absolutePos(END), Component.literal("for trains too"));
        level.removeBlock(stand, false);
        helper.assertTrue(TrackTurnouts.at(level, joint, split.dir()).stand() == null, Component.literal("broken, forgotten"));
        helper.succeed();
    }

    // Who takes a click. A turnout's track block takes one from an empty hand (to say where its switch is thrown), and
    // leaves one from a hand with a switch stand or track in it to the item, sneaking or not. At a curve a switch stand
    // is used sneaking or not, as on a block, but that sneaking with a switch selected is left to clear the selection;
    // and track only with no start selected and not sneaking. A stand used on a curve by a sneaking player selects.
    static void uses(GameTestHelper helper) {
        floor(helper, 0, 0, 24, 36);
        for (int z = 0; z <= 30; z++) {
            block(helper, new BlockPos(2, 2, z), TrackShape.NORTH_SOUTH);
        }
        TrackConnection curve = build(helper, node(helper, new BlockPos(2, 2, 14), Dir8.SOUTH), node(helper, new BlockPos(20, 2, 32), Dir8.EAST), CurveFit.Size.WIDE)
                .connection();
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(new BlockPos(2, 2, 14));
        helper.assertTrue(TrackTurnouts.at(level, pos, Dir8.SOUTH) != null, Component.literal("a turnout at the line's block"));
        ServerPlayer player = FakePlayerFactory.getMinecraft(level);
        player.setGameMode(GameType.SURVIVAL);
        player.setShiftKeyDown(false);
        player.getInventory().clearContent();
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        BlockState state = level.getBlockState(pos);
        helper.assertTrue(state.useWithoutItem(level, player, hit).consumesAction(), Component.literal("an empty hand's click is the block's"));
        ItemStack stand = new ItemStack(ModItems.SWITCH_STAND.get()), track = new ItemStack(ModItems.TRACK.get());
        player.setItemInHand(InteractionHand.MAIN_HAND, stand);
        helper.assertFalse(state.useWithoutItem(level, player, hit).consumesAction(), Component.literal("a switch stand's click is left to the stand"));
        player.setItemInHand(InteractionHand.MAIN_HAND, track);
        helper.assertFalse(state.useWithoutItem(level, player, hit).consumesAction(), Component.literal("track's click is left to the track"));

        TrackSelection selection = new TrackSelection(pos, Dir8.SOUTH, level.dimension());
        helper.assertTrue(SwitchStandItem.usedOnCurve(stand, false) && SwitchStandItem.usedOnCurve(stand, true), Component.literal("a stand is used on a curve, sneaking or not"));
        helper.assertTrue(TrackItem.usedOnCurve(track, false) && !TrackItem.usedOnCurve(track, true), Component.literal("track is, but not sneaking"));
        helper.assertTrue(!SwitchStandItem.usedOnCurve(track, false) && !TrackItem.usedOnCurve(stand, false) && !TrackItem.usedOnCurve(ItemStack.EMPTY, false)
                && !SwitchStandItem.usedOnCurve(ItemStack.EMPTY, false), Component.literal("each only its own"));

        player.setItemInHand(InteractionHand.MAIN_HAND, stand);
        player.setShiftKeyDown(true);
        helper.assertTrue(SwitchStandItem.selectOnCurve(player, stand, curve, 2) && selection.equals(SwitchStandItem.selection(stand)),
                Component.literal("a sneaking player's stand selects the switch from its curve, got " + SwitchStandItem.selection(stand)));
        player.setShiftKeyDown(false);
        helper.assertTrue(SwitchStandItem.usedOnCurve(stand, false) && !SwitchStandItem.usedOnCurve(stand, true),
                Component.literal("with a switch selected, a sneaking use is left to clear it"));
        track.set(ModDataComponents.TRACK_SELECTION.get(), selection);
        helper.assertFalse(TrackItem.usedOnCurve(track, false), Component.literal("with a start selected, track's use builds"));
        helper.succeed();
    }

    // A second track from the same joint: aimed at the joint, the track starts from it, cutting nothing, and its
    // turnout has three routes, the curve still the one the others leave. Its switch goes round all three, and track is
    // followed to the end of each.
    static void threeWay(GameTestHelper helper) {
        TrackPlacement.Build build = branch(helper, false);
        ServerLevel level = helper.getLevel();
        TrackJoints.Split split = build.joints().getFirst();
        BlockPos joint = split.joint(), thirdEnd = new BlockPos(2, 2, 36);
        TrackPlacement.Build third = build(helper, TrackPlacement.End.node(joint, split.dir()), node(helper, thirdEnd, Dir8.SOUTH), CurveFit.Size.WIDE);
        helper.assertTrue(third.joints().isEmpty() && third.connection().aJoint() && third.connection().a().equals(joint), Component.literal("from the joint that's there"));
        TrackBlockEntity node = helper.getBlockEntity(helper.relativePos(joint), TrackBlockEntity.class);
        helper.assertTrue(node.connections().size() == 4 && node.connections(node.endFacing(split.dir())).size() == 3, Component.literal("three curves on its front end"));
        TrackTurnouts.Turnout turnout = TrackTurnouts.at(level, joint, split.dir());
        helper.assertTrue(turnout != null && turnout.complete() && turnout.routes().size() == 3, Component.literal("a three-way turnout, got " + turnout));
        helper.assertTrue(turnout.right().curve().equals(third.connection()) && turnout.routes().get(1).curve().equals(build.connection())
                && turnout.left().curve().equals(split.second()) && turnout.through() == 2 && turnout.set() == turnout.left(),
                Component.literal("the new track on the right, the branch in the middle, and the curve, which runs through it, on the left"));
        TrackMesherGameTests.assertWinding(helper, TurnoutMesher.mesh(TrackRenderGeometry.complex(level, turnout).spec(), TrackRenderGeometry.origin(joint)));

        TrackGraph graph = TrackGraph.get(level);
        TrackPosition from = graph.positionAt(helper.absolutePos(START), Dir8.SOUTH);
        helper.assertValueEqual(graph.routes(joint, split.dir()).size(), 3, Component.literal("ways on from its front end"));
        run(helper, graph, from, TrackNodes.anchor(helper.absolutePos(END)), "set for the curve");
        helper.assertValueEqual(TrackTurnouts.flip(level, TrackTurnouts.at(level, joint, split.dir())), "right", Component.literal("thrown once"));
        run(helper, graph, from, TrackNodes.anchor(helper.absolutePos(thirdEnd)), "set for the right");
        helper.assertValueEqual(TrackTurnouts.flip(level, TrackTurnouts.at(level, joint, split.dir())), "middle", Component.literal("thrown twice"));
        run(helper, graph, from, TrackNodes.anchor(helper.absolutePos(BRANCH_END)), "set for the middle");
        helper.assertValueEqual(TrackTurnouts.flip(level, TrackTurnouts.at(level, joint, split.dir())), "left", Component.literal("thrown three times"));
        run(helper, graph, graph.positionAt(helper.absolutePos(thirdEnd), Dir8.NORTH), TrackNodes.anchor(helper.absolutePos(START)), "from the new track's end back");
        helper.succeed();
    }

    // Why a joint can't be made, each in its turn: on a curve that climbs; too near the curve's end; within a turnout;
    // where the point's block is taken; where the new curve is too short for the turnout it makes to part from the
    // curve; and on a curve that's gone. From a joint, the curve that's already there is refused as it is from a track
    // block, and another one isn't.
    static void refusals(GameTestHelper helper) {
        TrackConnection main = main(helper, false);
        ServerLevel level = helper.getLevel();
        TrackPlacement.End south = node(helper, BRANCH_END, Dir8.SOUTH);

        TrackPlacement.Plan nearEnd = plan(helper, on(main, 2, true), south, CurveFit.Size.WIDE);
        helper.assertValueEqual(reason(helper, nearEnd), CurveFit.Reason.JOINT_END, Component.literal("2 blocks from the curve's start"));
        CurveFit.Invalid invalid = ((TrackPlacement.Refused) nearEnd).invalid();
        helper.assertTrue(Math.abs(invalid.value() - 2) < 1e-9 && invalid.limit() == TrackJoints.CLEARANCE, Component.literal("how near, and how near it may be"));
        helper.assertValueEqual(reason(helper, plan(helper, on(main, main.path().length() - 2, false), south, CurveFit.Size.WIDE)), CurveFit.Reason.JOINT_END,
                Component.literal("2 blocks from its end"));

        // A new curve that stays beside the old one: 6 blocks on, it's still within 3 of it.
        helper.assertValueEqual(reason(helper, plan(helper, on(main, BRANCH_AT, true), node(helper, ROOM_END, Dir8.SOUTH), CurveFit.Size.WIDE)),
                CurveFit.Reason.JOINT_ROOM, Component.literal("a branch too short to part from the curve"));

        Vec3d taken = main.path().positionAt(15);
        BlockPos stone = BlockPos.containing(taken.x(), taken.y(), taken.z());
        level.setBlockAndUpdate(stone, Blocks.STONE.defaultBlockState());
        TrackPlacement.Plan blocked = plan(helper, on(main, 15, true), node(helper, new BlockPos(24, 2, 36), Dir8.SOUTH), CurveFit.Size.WIDE);
        helper.assertValueEqual(reason(helper, blocked), CurveFit.Reason.JOINT_BLOCKED, Component.literal("a block where the joint would go"));
        helper.assertValueEqual(((TrackPlacement.Refused) blocked).at(), stone, Component.literal("which block"));
        level.setBlockAndUpdate(stone, Blocks.AIR.defaultBlockState());

        TrackPlacement.Build build = build(helper, on(main, BRANCH_AT, true), south, CurveFit.Size.WIDE);
        TrackJoints.Split split = build.joints().getFirst();
        helper.assertValueEqual(reason(helper, plan(helper, on(split.second(), 4, true), node(helper, new BlockPos(24, 2, 36), Dir8.SOUTH), CurveFit.Size.WIDE)),
                CurveFit.Reason.JOINT_TURNOUT, Component.literal("within the joint's turnout, on the curve"));
        helper.assertValueEqual(reason(helper, plan(helper, on(build.connection(), 4, true), node(helper, new BlockPos(2, 2, 40), Dir8.SOUTH), CurveFit.Size.WIDE)),
                CurveFit.Reason.JOINT_TURNOUT, Component.literal("within the joint's turnout, on the branch"));
        helper.assertValueEqual(reason(helper, plan(helper, on(main, BRANCH_AT + 6, true), south, CurveFit.Size.WIDE)), CurveFit.Reason.JOINT_GONE,
                Component.literal("the curve the point was on is two curves now"));

        TrackPlacement.End atJoint = TrackPlacement.End.node(split.joint(), split.dir());
        helper.assertValueEqual(reason(helper, plan(helper, atJoint, south, CurveFit.Size.WIDE)), CurveFit.Reason.CONNECTED,
                Component.literal("the branch again, from the joint"));

        // A curve that climbs a block: no joint anywhere on it.
        BlockPos up = new BlockPos(34, 3, 30);
        block(helper, new BlockPos(30, 2, 2), TrackShape.NORTH_SOUTH);
        helper.setBlock(up.below(), Blocks.STONE);
        TrackConnection climb = build(helper, node(helper, new BlockPos(30, 2, 2), Dir8.SOUTH), node(helper, up, Dir8.SOUTH), CurveFit.Size.WIDE).connection();
        helper.assertTrue(Math.abs(climb.bezier().p3().y() - climb.bezier().p0().y() - 1) < 1e-9, Component.literal("the curve climbs a block"));
        helper.assertValueEqual(reason(helper, plan(helper, on(climb, climb.path().length() / 2, true), node(helper, new BlockPos(38, 2, 40), Dir8.SOUTH),
                CurveFit.Size.WIDE)), CurveFit.Reason.JOINT_GRADE, Component.literal("a point on a climbing curve"));

        // Each of them has its line for the action bar, and the joint its name, in the mod's own language file.
        JsonObject words;
        try (InputStream in = JointGameTests.class.getResourceAsStream("/assets/arcforge_railroading/lang/en_us.json")) {
            words = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        for (CurveFit.Reason each : CurveFit.Reason.values()) {
            helper.assertTrue(!each.name().startsWith("JOINT_") || words.has("message.arcforge_railroading.track." + each.key()),
                    Component.literal("a message for " + each));
        }
        helper.assertTrue(words.has("block.arcforge_railroading.track_joint"), Component.literal("the joint has a name"));
        helper.succeed();
    }

    // A joint and its curves save and load the same: the joint's own block entity, a track block at the far end of one
    // of its curves, and the track graph, switch and all.
    static void saves(GameTestHelper helper) {
        TrackPlacement.Build build = branch(helper, false);
        ServerLevel level = helper.getLevel();
        TrackJoints.Split split = build.joints().getFirst();
        BlockPos joint = split.joint();
        TrackBlockEntity node = helper.getBlockEntity(helper.relativePos(joint), TrackBlockEntity.class);
        TrackTurnouts.flip(level, TrackTurnouts.at(level, joint, split.dir()));

        BlockEntity loaded = BlockEntity.loadStatic(joint, level.getBlockState(joint), node.saveWithFullMetadata(level.registryAccess()), level.registryAccess());
        helper.assertTrue(loaded instanceof TrackBlockEntity, Component.literal("loads as a track block entity"));
        TrackBlockEntity again = (TrackBlockEntity) loaded;
        helper.assertTrue(again.isJoint() && again.anchor().distanceTo(node.anchor()) < 1e-6, Component.literal("a joint at the same point"));
        helper.assertValueEqual(again.connections(), node.connections(), Component.literal("its curves"));
        for (int k = 0; k < node.connections().size(); k++) {
            TrackConnection before = node.connections().get(k), after = again.connections().get(k);
            helper.assertTrue(after.aJoint() == before.aJoint() && after.bJoint() == before.bJoint() && after.cost() == before.cost(),
                    Component.literal("which ends of each are joints, and its cost"));
            Bezier a = before.bezier(), b = after.bezier();
            helper.assertTrue(a.p0().distanceTo(b.p0()) < 1e-6 && a.p1().distanceTo(b.p1()) < 1e-6 && a.p2().distanceTo(b.p2()) < 1e-6
                    && a.p3().distanceTo(b.p3()) < 1e-6, Component.literal("its shape"));
        }
        helper.assertValueEqual(again.switchAt(again.endFacing(split.dir())), node.switchAt(node.endFacing(split.dir())), Component.literal("its switch"));

        BlockPos end = helper.absolutePos(BRANCH_END);
        TrackBlockEntity far = helper.getBlockEntity(BRANCH_END, TrackBlockEntity.class);
        TrackBlockEntity farAgain = (TrackBlockEntity) BlockEntity.loadStatic(end, level.getBlockState(end), far.saveWithFullMetadata(level.registryAccess()),
                level.registryAccess());
        helper.assertTrue(farAgain.connections().equals(List.of(build.connection())) && farAgain.connections().getFirst().jointAt(joint) && !farAgain.isJoint(),
                Component.literal("the branch's end block loads the branch, which leaves a joint"));

        TrackGraph graph = TrackGraph.get(level);
        Tag tag = TrackGraph.CODEC.encodeStart(NbtOps.INSTANCE, graph).getOrThrow();
        TrackGraph graphAgain = TrackGraph.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
        helper.assertValueEqual(graphAgain.curves(), graph.curves(), Component.literal("the graph's curves"));
        helper.assertTrue(graphAgain.isVertex(joint) && graphAgain.routes(joint, split.dir()).size() == 2 && graphAgain.routes(joint, split.dir().opposite()).size() == 1,
                Component.literal("the joint and its three ways"));
        for (TrackGraph.Route route : graphAgain.routes(joint, split.dir())) {
            helper.assertTrue(route.path().positionAt(0).distanceTo(node.anchor()) < 1e-6, Component.literal("which start at the joint's point"));
        }
        helper.assertValueEqual(graphAgain.route(joint, split.dir()).far(), end, Component.literal("its switch, thrown for the branch"));
        helper.succeed();
    }

    // A structure with a joint in it, placed mirrored and turned: the copy's joint is at the copied point, named by the
    // turned direction, with the copies of all three curves on the ends they were on; its turnout has the same two
    // routes, the branch now on its other side, and builds. The check a tick later keeps it all.
    static void structureCopy(GameTestHelper helper) {
        TrackPlacement.Build build = branch(helper, false);
        ServerLevel level = helper.getLevel();
        TrackJoints.Split split = build.joints().getFirst();
        Mirror mirror = Mirror.LEFT_RIGHT;
        Rotation rotation = Rotation.CLOCKWISE_90;
        TrackTransform transform = TrackTransform.of(mirror, rotation);
        BlockPos from = new BlockPos(0, 1, 0), to = new BlockPos(0, 5, 0);
        copy(helper, from, new Vec3i(24, 2, 40), to, new StructurePlaceSettings().setMirror(mirror).setRotation(rotation).setRotationPivot(BlockPos.ZERO));
        Function<BlockPos, BlockPos> moved = pos -> helper.absolutePos(StructureTemplate.transform(helper.relativePos(pos).subtract(from), mirror, rotation, BlockPos.ZERO)
                .offset(to));
        BlockPos joint = moved.apply(split.joint());
        Dir8 dir = transform.apply(split.dir());
        helper.assertTrue(level.getBlockState(joint).getBlock() instanceof TrackJointBlock, Component.literal("the copy has a joint at " + helper.relativePos(joint)));
        helper.assertValueEqual(level.getBlockState(joint).getValue(TrackJointBlock.SHAPE), TrackShape.of(dir), Component.literal("its shape"));
        TrackBlockEntity node = (TrackBlockEntity) level.getBlockEntity(joint);
        TrackBlockEntity original = (TrackBlockEntity) level.getBlockEntity(split.joint());
        Vec3d anchor = TrackNodes.anchor(joint).add(transform.apply(original.anchor().subtract(TrackNodes.anchor(split.joint()))));
        helper.assertTrue(node.isJoint() && node.anchor().distanceTo(anchor) < 1e-6, Component.literal("at the copied point, got " + node.anchor() + " for " + anchor));
        BlockPos start = moved.apply(split.first().a()), end = moved.apply(split.second().b()), branchEnd = moved.apply(build.connection().b());
        List<TrackConnection> behind = node.connections(node.endFacing(dir.opposite())), ahead = node.connections(node.endFacing(dir));
        helper.assertTrue(behind.size() == 1 && behind.getFirst().other(joint).equals(start), Component.literal("the first half on its back end"));
        helper.assertTrue(ahead.size() == 2 && ahead.stream().anyMatch(curve -> curve.other(joint).equals(end))
                && ahead.stream().anyMatch(curve -> curve.other(joint).equals(branchEnd)), Component.literal("the second half and the branch on its front end"));
        for (TrackConnection curve : node.connections()) {
            helper.assertTrue(curve.jointAt(joint) && curve.end(joint).distanceTo(anchor) < 1e-6 && !curve.jointAt(curve.other(joint)),
                    Component.literal("each ends at the joint's point"));
            TrackBlockEntity far = (TrackBlockEntity) level.getBlockEntity(curve.other(joint));
            helper.assertTrue(far != null && far.connections().equals(List.of(curve)), Component.literal("and its other node holds it too"));
            Bezier there = far.connections().getFirst().bezier(), here = curve.bezier();
            helper.assertTrue(there.p0().distanceTo(here.p0()) < 1e-6 && there.p1().distanceTo(here.p1()) < 1e-6 && there.p2().distanceTo(here.p2()) < 1e-6
                    && there.p3().distanceTo(here.p3()) < 1e-6, Component.literal("as the same curve"));
        }
        TrackTurnouts.Turnout turnout = TrackTurnouts.at(level, joint, dir);
        helper.assertTrue(turnout != null && turnout.joint() && turnout.complete() && turnout.routes().size() == 2, Component.literal("its turnout, got " + turnout));
        // Mirrored, what left to the right leaves to the left.
        helper.assertTrue(turnout.left().curve().other(joint).equals(branchEnd) && turnout.through() == 0, Component.literal("the branch is its left route now"));
        helper.assertTrue(Math.abs(turnout.length() - TrackTurnouts.at(level, split.joint(), split.dir()).length()) < 1e-6, Component.literal("as long as the original's"));
        TrackMesherGameTests.assertWinding(helper, TurnoutMesher.mesh(TrackRenderGeometry.complex(level, turnout).spec(), TrackRenderGeometry.origin(joint)));
        helper.runAfterDelay(3, () -> {
            helper.assertTrue(level.getBlockState(joint).getBlock() instanceof TrackJointBlock && node.connections().size() == 3,
                    Component.literal("kept after the check"));
            TrackGraphs.flush(level);
            TrackGraph graph = TrackGraph.get(level);
            run(helper, graph, graph.positionAt(start, transform.apply(Dir8.SOUTH)), TrackNodes.anchor(end), "the copy, by its switch to the curve's end");
            helper.succeed();
        });
    }

    // Copies that take only part of it. With the joint and the curve's first node but neither of the others, the copy
    // keeps the first half, ending at the joint, and drops the rest a tick later. With the joint alone it drops them all
    // and the joint goes. With everything but the joint, the three nodes drop their curves.
    static void structurePartial(GameTestHelper helper) {
        TrackPlacement.Build build = branch(helper, false);
        ServerLevel level = helper.getLevel();
        TrackJoints.Split split = build.joints().getFirst();
        BlockPos joint = helper.relativePos(split.joint());
        BlockPos up = new BlockPos(0, 4, 0);
        copy(helper, new BlockPos(0, 1, 0), new Vec3i(8, 2, 14), new BlockPos(0, 5, 0), new StructurePlaceSettings());
        copy(helper, joint.below(), new Vec3i(1, 2, 1), joint.below().offset(0, 12, 0), new StructurePlaceSettings());
        // The whole layout, with air where the joint is.
        TrackBlockEntity original = helper.getBlockEntity(joint, TrackBlockEntity.class);
        CompoundTag saved = original.saveWithFullMetadata(level.registryAccess());
        BlockState state = level.getBlockState(split.joint());
        StructureTemplate template = new StructureTemplate();
        template.fillFromWorld(level, helper.absolutePos(new BlockPos(0, 1, 0)), new Vec3i(24, 2, 40), false, List.<Block>of(ModBlocks.TRACK_JOINT.get()));
        BlockPos third = helper.absolutePos(new BlockPos(0, 9, 0));
        template.placeInWorld(level, third, third, new StructurePlaceSettings(), level.getRandom(), Block.UPDATE_ALL);
        helper.assertTrue(original.connections().size() == 3 && level.getBlockState(split.joint()).equals(state) && saved.equals(original.saveWithFullMetadata(
                level.registryAccess())), Component.literal("the original is as it was"));

        helper.assertTrue(helper.getBlockEntity(joint.offset(up), TrackBlockEntity.class).connections().size() == 3
                && helper.getBlockEntity(joint.offset(0, 12, 0), TrackBlockEntity.class).connections().size() == 3, Component.literal("copied with its curves"));
        helper.runAfterDelay(3, () -> {
            TrackBlockEntity kept = helper.getBlockEntity(joint.offset(up), TrackBlockEntity.class);
            helper.assertTrue(kept.isJoint() && kept.connections().size() == 1 && kept.connections().getFirst().other(helper.absolutePos(joint.offset(up)))
                    .equals(helper.absolutePos(START.offset(up))), Component.literal("the first copy keeps the first half, got " + kept.connections()));
            helper.assertValueEqual(helper.getBlockEntity(START.offset(up), TrackBlockEntity.class).connections(), kept.connections(),
                    Component.literal("which its first node holds too"));
            helper.assertTrue(TrackTurnouts.at(level, helper.absolutePos(joint.offset(up)), split.dir()) == null, Component.literal("with no turnout"));
            helper.assertTrue(helper.getBlockState(joint.offset(0, 12, 0)).isAir(), Component.literal("the joint copied alone has gone"));
            BlockPos higher = new BlockPos(0, 8, 0);
            helper.assertTrue(helper.getBlockState(joint.offset(higher)).isAir(), Component.literal("the third copy has no joint"));
            helper.assertFalse(helper.getBlockEntity(START.offset(higher), TrackBlockEntity.class).hasConnections(), Component.literal("and its first node dropped its curve"));
            // The other two are further off than blocks are ticked from a test: their check is run by hand.
            for (BlockPos end : new BlockPos[] {END, BRANCH_END}) {
                BlockPos pos = helper.absolutePos(end.offset(higher));
                level.getBlockState(pos).tick(level, pos, level.getRandom());
                helper.assertFalse(helper.getBlockEntity(end.offset(higher), TrackBlockEntity.class).hasConnections(), Component.literal("and so do the others, at their check"));
            }
            helper.assertTrue(original.connections().size() == 3 && helper.getBlockEntity(END, TrackBlockEntity.class).hasConnections(),
                    Component.literal("the original keeps everything"));
            helper.succeed();
        });
    }

    private static void copy(GameTestHelper helper, BlockPos from, Vec3i size, BlockPos to, StructurePlaceSettings settings) {
        StructureTemplate template = new StructureTemplate();
        template.fillFromWorld(helper.getLevel(), helper.absolutePos(from), size, false, List.<Block>of());
        BlockPos at = helper.absolutePos(to);
        template.placeInWorld(helper.getLevel(), at, at, settings, helper.getLevel().getRandom(), Block.UPDATE_ALL);
    }

    // Breaking the track blocks at the far ends of a joint's curves, one by one: each takes its own curve with it, and
    // nothing is put back together onto a block that's going. The joint stays while it has a curve, a dead end at last,
    // and goes with the last of them.
    static void breakNodes(GameTestHelper helper) {
        TrackPlacement.Build build = branch(helper, false);
        ServerLevel level = helper.getLevel();
        TrackJoints.Split split = build.joints().getFirst();
        BlockPos joint = split.joint();
        TrackBlockEntity node = helper.getBlockEntity(helper.relativePos(joint), TrackBlockEntity.class);
        level.destroyBlock(helper.absolutePos(START), false);
        helper.assertTrue(level.getBlockState(joint).getBlock() instanceof TrackJointBlock && node.connections().size() == 2 && !node.has(split.first()),
                Component.literal("without the first half, the joint keeps the two on its front end"));
        TrackTurnouts.Turnout turnout = TrackTurnouts.at(level, joint, split.dir());
        helper.assertTrue(turnout != null && turnout.routes().size() == 2 && turnout.through() < 0, Component.literal("still a turnout, with nothing running through it"));
        level.destroyBlock(helper.absolutePos(BRANCH_END), false);
        helper.assertTrue(level.getBlockState(joint).getBlock() instanceof TrackJointBlock && node.connections().equals(List.of(split.second())),
                Component.literal("the second half alone ends at the joint"));
        helper.assertTrue(helper.getBlockEntity(END, TrackBlockEntity.class).connections().equals(List.of(split.second())), Component.literal("from its own node"));
        level.destroyBlock(helper.absolutePos(END), false);
        helper.assertTrue(level.getBlockState(joint).isAir(), Component.literal("and the joint goes with it"));
        helper.succeed();
    }

    // Body tracks built off a ladder one after another, each a tight curve that leaves it at a point so far along it
    // from its start and ends at a block, arriving there travelling one way. Returns their builds.
    static List<TrackPlacement.Build> bodies(GameTestHelper helper, TrackConnection ladder, double[] along, BlockPos[] ends, Dir8 arriving) {
        List<TrackPlacement.Build> builds = new ArrayList<>();
        // What's left of the ladder past the last joint made on it, and how far along the ladder that starts.
        TrackConnection rest = ladder;
        double used = 0;
        for (int k = 0; k < along.length; k++) {
            TrackPlacement.Build body = build(helper, on(rest, along[k] - used, true), node(helper, ends[k], arriving), CurveFit.Size.TIGHT);
            helper.assertValueEqual(body.joints().size(), 1, Component.literal("curves cut for body track " + k));
            TrackJoints.Split split = body.joints().getFirst();
            used += split.first().path().length();
            rest = split.second();
            builds.add(body);
        }
        return builds;
    }

    // A ladder off a curve: the main curve from (2, 2, 2) south and round to the east at (30, 2, 30); the ladder, which
    // leaves it at a joint 8 blocks along and curves back to run south to (13, 2, 50); and three body tracks, which leave
    // the ladder at joints 14, 22 and 30 blocks along it and run south beside it, 3 blocks apart, to z 50. Returns the
    // builds: the main, the ladder, then the bodies.
    static final BlockPos LADDER_START = new BlockPos(2, 2, 2), LADDER_MAIN_END = new BlockPos(30, 2, 30), LADDER_END = new BlockPos(13, 2, 50);
    static final double[] LADDER_JOINTS = {14, 22, 30};
    static final BlockPos[] LADDER_BODY_ENDS = {new BlockPos(4, 2, 50), new BlockPos(7, 2, 50), new BlockPos(10, 2, 50)};

    static List<TrackPlacement.Build> ladderLayout(GameTestHelper helper) {
        floor(helper, 0, 0, 36, 54);
        block(helper, LADDER_START, TrackShape.NORTH_SOUTH);
        List<TrackPlacement.Build> builds = new ArrayList<>();
        builds.add(build(helper, node(helper, LADDER_START, Dir8.SOUTH), node(helper, LADDER_MAIN_END, Dir8.EAST), CurveFit.Size.WIDE));
        builds.add(build(helper, on(builds.getFirst().connection(), 8, true), node(helper, LADDER_END, Dir8.SOUTH), CurveFit.Size.WIDE));
        builds.addAll(bodies(helper, builds.getLast().connection(), LADDER_JOINTS, LADDER_BODY_ENDS, Dir8.SOUTH));
        return builds;
    }

    // Joints on a curve that itself leaves a joint: the ladder's pieces between them end at a joint both ways. Each
    // joint's turnout has the room it needs, the ladder running through it and the body track leaving to the right.
    // Track is followed from the main's start to the end of each track by the switches, and from each back to the
    // start without any. With the middle body track broken, the ladder's two pieces at its joint are one again, from
    // joint to joint.
    static void ladder(GameTestHelper helper) {
        List<TrackPlacement.Build> builds = ladderLayout(helper);
        ServerLevel level = helper.getLevel();
        TrackGraph graph = TrackGraph.get(level);
        TrackJoints.Split onMain = builds.get(1).joints().getFirst();
        TrackConnection ladder = builds.get(1).connection();
        helper.assertTrue(ladder.aJoint() && ladder.a().equals(onMain.joint()), Component.literal("the ladder leaves a joint on the main"));
        TrackTurnouts.Turnout first = TrackTurnouts.at(level, onMain.joint(), onMain.dir());
        helper.assertTrue(first != null && first.complete() && first.routes().size() == 2 && first.through() == 1 && first.right().curve().other(onMain.joint())
                .equals(builds.get(2).joints().getFirst().joint()), Component.literal("the main runs through its turnout and the ladder leaves to the right, got " + first));

        List<BlockPos> joints = new ArrayList<>();
        List<Dir8> dirs = new ArrayList<>();
        BlockPos before = onMain.joint();
        for (int k = 0; k < LADDER_JOINTS.length; k++) {
            TrackPlacement.Build body = builds.get(k + 2);
            TrackJoints.Split split = body.joints().getFirst();
            BlockPos joint = split.joint();
            joints.add(joint);
            dirs.add(split.dir());
            TrackBlockEntity node = helper.getBlockEntity(helper.relativePos(joint), TrackBlockEntity.class);
            List<TrackConnection> behind = node.connections(node.endFacing(split.dir().opposite()));
            helper.assertTrue(behind.size() == 1 && behind.getFirst().other(joint).equals(before) && behind.getFirst().aJoint() && behind.getFirst().bJoint(),
                    Component.literal("the ladder comes to joint " + k + " from the joint before it"));
            TrackConnection curve = body.connection();
            helper.assertTrue(curve.aJoint() && curve.a().equals(joint) && !curve.bJoint() && curve.b().getX() == helper.absolutePos(LADDER_BODY_ENDS[k]).getX(),
                    Component.literal("body track " + k + " leaves it for its own column"));
            Bezier bezier = curve.bezier();
            helper.assertTrue(bezier.p3().subtract(bezier.p2()).normalize().distanceTo(Dir8.SOUTH.unit()) < 1e-9, Component.literal("and ends heading south"));
            for (BlockPos pos = curve.b(); pos.getZ() <= helper.absolutePos(LADDER_BODY_ENDS[k]).getZ(); pos = pos.south()) {
                helper.assertTrue(TrackNodes.shapeAt(level, pos) == TrackShape.NORTH_SOUTH, Component.literal("with track on south to its end"));
            }
            TrackTurnouts.Turnout turnout = TrackTurnouts.at(level, joint, split.dir());
            helper.assertTrue(turnout != null && turnout.joint() && turnout.complete() && turnout.routes().size() == 2, Component.literal("joint " + k + "'s turnout, got "
                    + turnout));
            helper.assertTrue(turnout.through() == 1 && turnout.right().curve().equals(curve) && turnout.set() == turnout.left(),
                    Component.literal("the ladder runs through it, and the body track leaves to the right"));
            helper.assertTrue(turnout.length() < curve.path().length() && turnout.length() <= turnout.left().path().length() + 1e-6,
                    Component.literal("it ends by the next joint"));
            TrackRenderGeometry.Complex piece = TrackRenderGeometry.complex(level, turnout);
            helper.assertValueEqual(piece.turnouts().size(), 1, Component.literal("turnouts in its piece"));
            TrackMesherGameTests.assertWinding(helper, TurnoutMesher.mesh(piece.spec(), TrackRenderGeometry.origin(joint)));
            before = joint;
        }

        BlockPos start = helper.absolutePos(LADDER_START);
        TrackPosition from = graph.positionAt(start, Dir8.SOUTH);
        run(helper, graph, from, TrackNodes.anchor(helper.absolutePos(LADDER_MAIN_END)), "by the main to its end");
        run(helper, graph, graph.positionAt(helper.absolutePos(LADDER_MAIN_END), Dir8.WEST), TrackNodes.anchor(start), "from the main's end back");
        helper.assertValueEqual(TrackTurnouts.flip(level, first), "right", Component.literal("the main's switch thrown for the ladder"));
        run(helper, graph, from, TrackNodes.anchor(helper.absolutePos(LADDER_END)), "by the ladder to its end");
        run(helper, graph, graph.positionAt(helper.absolutePos(LADDER_END), Dir8.NORTH), TrackNodes.anchor(start), "from the ladder's end back");
        for (int k = 0; k < joints.size(); k++) {
            Vec3d end = TrackNodes.anchor(helper.absolutePos(LADDER_BODY_ENDS[k]));
            helper.assertValueEqual(TrackTurnouts.flip(level, TrackTurnouts.at(level, joints.get(k), dirs.get(k))), "right", Component.literal("joint " + k + " thrown"));
            run(helper, graph, from, end, "to the end of body track " + k);
            helper.assertValueEqual(TrackTurnouts.flip(level, TrackTurnouts.at(level, joints.get(k), dirs.get(k))), "left", Component.literal("and thrown back"));
            run(helper, graph, graph.positionAt(helper.absolutePos(LADDER_BODY_ENDS[k]), Dir8.NORTH), TrackNodes.anchor(start), "from body track " + k + " back");
        }

        // Without the middle body track, the ladder runs from the first body's joint to the third's as one curve.
        TrackBreaking.remove(level, builds.get(3).connection(), false);
        TrackGraphs.flush(level);
        helper.assertTrue(level.getBlockState(joints.get(1)).isAir(), Component.literal("the middle joint has gone"));
        TrackBlockEntity node = helper.getBlockEntity(helper.relativePos(joints.get(0)), TrackBlockEntity.class);
        TrackTurnouts.Turnout turnout = TrackTurnouts.at(level, joints.get(0), dirs.get(0));
        helper.assertTrue(node.connections().size() == 3 && turnout != null && turnout.complete() && turnout.through() == 1, Component.literal("the first is as it was"));
        TrackConnection whole = turnout.left().curve();
        helper.assertTrue(whole.other(joints.get(0)).equals(joints.get(2)) && whole.aJoint() && whole.bJoint(), Component.literal("the ladder's piece runs on to the third"));
        Vec3d end = TrackNodes.anchor(helper.absolutePos(LADDER_BODY_ENDS[2]));
        TrackTurnouts.flip(level, TrackTurnouts.at(level, joints.get(2), dirs.get(2)));
        run(helper, graph, from, end, "to the end of the last body track, over the mended ladder");
        helper.succeed();
    }

    // A yard: the main line east along z 2; the ladder, which leaves it at (4, 2, 2) and runs off to the south-east to
    // end heading east at (50, 2, 32); and four body tracks, which leave the ladder at joints 14, 22, 30 and 38 blocks
    // along it and turn back to run east, parallel to the main, to x 50. Returns the builds: the ladder, then the bodies.
    static final BlockPos YARD_NODE = new BlockPos(4, 2, 2), YARD_LADDER_END = new BlockPos(50, 2, 32);
    static final double[] YARD_JOINTS = {14, 22, 30, 38};
    static final BlockPos[] YARD_BODY_ENDS = {new BlockPos(50, 2, 8), new BlockPos(50, 2, 15), new BlockPos(50, 2, 21), new BlockPos(50, 2, 27)};

    static List<TrackPlacement.Build> yardLayout(GameTestHelper helper) {
        floor(helper, 0, 0, 54, 44);
        for (int x = 0; x <= 52; x++) {
            block(helper, new BlockPos(x, 2, 2), TrackShape.EAST_WEST);
        }
        List<TrackPlacement.Build> builds = new ArrayList<>();
        builds.add(build(helper, node(helper, YARD_NODE, Dir8.EAST), node(helper, YARD_LADDER_END, Dir8.EAST), CurveFit.Size.WIDE));
        builds.addAll(bodies(helper, builds.getFirst().connection(), YARD_JOINTS, YARD_BODY_ENDS, Dir8.EAST));
        return builds;
    }

    // The yard's body tracks each leave a joint on the ladder, by a turnout with the room it needs that the ladder runs
    // through, and end heading east on a row of their own with track on to x 50: parallel to the main. Track is followed
    // from the main's west end to the end of the ladder and of every body track by the switches, and from each of them
    // back to the main's west end without any.
    static void yard(GameTestHelper helper) {
        List<TrackPlacement.Build> builds = yardLayout(helper);
        ServerLevel level = helper.getLevel();
        TrackGraph graph = TrackGraph.get(level);
        BlockPos node = helper.absolutePos(YARD_NODE);
        List<BlockPos> joints = new ArrayList<>();
        List<Dir8> dirs = new ArrayList<>();
        for (int k = 0; k < YARD_JOINTS.length; k++) {
            TrackPlacement.Build body = builds.get(k + 1);
            TrackJoints.Split split = body.joints().getFirst();
            BlockPos joint = split.joint(), end = helper.absolutePos(YARD_BODY_ENDS[k]);
            joints.add(joint);
            dirs.add(split.dir());
            TrackConnection curve = body.connection();
            helper.assertTrue(curve.aJoint() && curve.a().equals(joint) && !curve.bJoint() && curve.b().getZ() == end.getZ(),
                    Component.literal("body track " + k + " leaves a joint on the ladder for its own row"));
            Bezier bezier = curve.bezier();
            helper.assertTrue(bezier.p3().subtract(bezier.p2()).normalize().distanceTo(Dir8.EAST.unit()) < 1e-9
                    && Math.abs(bezier.p3().z() - TrackNodes.anchor(end).z()) < 1e-6, Component.literal("and ends heading east along it, parallel to the main"));
            for (BlockPos pos = curve.b(); pos.getX() <= end.getX(); pos = pos.east()) {
                helper.assertTrue(TrackNodes.shapeAt(level, pos) == TrackShape.EAST_WEST, Component.literal("with track on east to its end"));
            }
            TrackTurnouts.Turnout turnout = TrackTurnouts.at(level, joint, split.dir());
            helper.assertTrue(turnout != null && turnout.joint() && turnout.complete() && turnout.routes().size() == 2, Component.literal("joint " + k + "'s turnout, got "
                    + turnout));
            // The ladder heads south-east and the body tracks turn back east, to its left.
            helper.assertTrue(turnout.through() == 0 && turnout.left().curve().equals(curve) && turnout.set() == turnout.right(),
                    Component.literal("the ladder runs through it, and the body track leaves to the left"));
            TrackMesherGameTests.assertWinding(helper, TurnoutMesher.mesh(TrackRenderGeometry.complex(level, turnout).spec(), TrackRenderGeometry.origin(joint)));
        }

        Vec3d west = TrackNodes.anchor(helper.absolutePos(new BlockPos(0, 2, 2)));
        TrackPosition from = graph.positionAt(helper.absolutePos(new BlockPos(0, 2, 2)), Dir8.EAST);
        TrackTurnouts.Turnout main = TrackTurnouts.at(level, node, Dir8.EAST);
        helper.assertTrue(main != null && main.set().straight(), Component.literal("the main's turnout, set straight on"));
        TrackTurnouts.flip(level, main);
        run(helper, graph, from, TrackNodes.anchor(helper.absolutePos(YARD_LADDER_END)), "by the ladder to its end");
        run(helper, graph, graph.positionAt(helper.absolutePos(YARD_LADDER_END), Dir8.WEST), west, "from the ladder's end back to the main");
        for (int k = 0; k < joints.size(); k++) {
            BlockPos end = helper.absolutePos(YARD_BODY_ENDS[k]);
            helper.assertValueEqual(TrackTurnouts.flip(level, TrackTurnouts.at(level, joints.get(k), dirs.get(k))), "left", Component.literal("joint " + k + " thrown"));
            run(helper, graph, from, TrackNodes.anchor(end), "to the end of body track " + k);
            helper.assertValueEqual(TrackTurnouts.flip(level, TrackTurnouts.at(level, joints.get(k), dirs.get(k))), "right", Component.literal("and thrown back"));
            run(helper, graph, graph.positionAt(end, Dir8.WEST), west, "from body track " + k + " back to the main");
        }
        helper.succeed();
    }

    // A line south from (2, 2, 0) to (2, 2, 14), the curve on from it round to the east at (20, 2, 32), and for the
    // branch a joint so far along the curve, the branch ending heading the way it's given at end. Returns the branch's
    // build.
    private static TrackPlacement.Build lineLayout(GameTestHelper helper, double at, BlockPos end, Dir8 arriving) {
        floor(helper, 0, 0, 24, 52);
        for (int z = 0; z <= 14; z++) {
            block(helper, new BlockPos(2, 2, z), TrackShape.NORTH_SOUTH);
        }
        TrackConnection curve = build(helper, node(helper, new BlockPos(2, 2, 14), Dir8.SOUTH), node(helper, new BlockPos(20, 2, 32), Dir8.EAST), CurveFit.Size.WIDE)
                .connection();
        return build(helper, on(curve, at, true), node(helper, end, arriving), CurveFit.Size.WIDE);
    }

    // A locomotive driven over a joint. From the line it takes the curve, as the switch is set to start with, and
    // backs out again through the joint. The switch key in its cab throws the joint's turnout, the next switch ahead,
    // and tells the driver it's set for the right; driven on, it takes the branch. Backing out of the branch with the
    // switch thrown back for the curve, it runs through the joint all the same.
    static void train(GameTestHelper helper) {
        TrackPlacement.Build build = lineLayout(helper, BRANCH_AT, new BlockPos(10, 2, 48), Dir8.SOUTH);
        ServerLevel level = helper.getLevel();
        TrackGraph graph = TrackGraph.get(level);
        TrackJoints.Split split = build.joints().getFirst();
        BlockPos joint = split.joint();
        Vec3d corner = TrackNodes.toVec3d(Vec3.atLowerCornerOf(helper.absolutePos(BlockPos.ZERO)));
        Vehicle vehicle = StockGameTests.place(helper, new BlockPos(2, 2, 7), new Vec3d(0, 0, 1));
        Supplier<Vec3d> at = () -> vehicle.pose().origin().subtract(corner);

        helper.assertTrue(drive(level, vehicle, 1, () -> at.get().x() >= 9) && at.get().z() < 34, Component.literal("set for the curve, it takes the curve, to " + at.get()));
        helper.assertTrue(drive(level, vehicle, -1, () -> at.get().z() <= 7.5) && Math.abs(at.get().x() - 2.5) < 1e-3,
                Component.literal("and backs out through the joint onto the line, to " + at.get()));

        LocomotiveEntity locomotive = (LocomotiveEntity) vehicle.entity();
        helper.assertTrue(locomotive != null, Component.literal("the locomotive is shown"));
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.setPos(locomotive.getPassengerRidingPosition(player));
        helper.assertTrue(locomotive.sit(player), Component.literal("the driver gets in"));
        vehicle.setControls(0, 1, Vehicle.NOTCHES);
        TrackTurnouts.Ahead ahead = TrackTurnouts.ahead(level, vehicle.train().leading(graph, true), 128);
        helper.assertTrue(ahead != null && ahead.turnout().joint() && ahead.turnout().node().equals(joint) && ahead.turnout().dir() == split.dir(),
                Component.literal("the joint's turnout is the switch ahead, got " + ahead));
        locomotive.throwSwitch(player);
        helper.assertValueEqual(TrackTurnouts.at(level, joint, split.dir()).set().curve(), build.connection(), Component.literal("the switch is thrown for the branch"));
        helper.assertValueEqual(LocomotiveEntity.SWITCH_ROUTES.get(locomotive.noticeCode() - LocomotiveEntity.NOTICE_SWITCH), "right",
                Component.literal("the driver is told which way it's set"));
        player.stopRiding();
        helper.assertTrue(drive(level, vehicle, 1, () -> at.get().z() >= 34) && at.get().x() < 11, Component.literal("driven on, it takes the branch, to " + at.get()));
        helper.assertTrue(TrackTurnouts.ahead(level, vehicle.train().leading(graph, true), 128) == null, Component.literal("past it, there's no switch ahead"));

        helper.assertValueEqual(TrackTurnouts.flip(level, TrackTurnouts.at(level, joint, split.dir())), "left", Component.literal("the switch thrown back"));
        helper.assertTrue(drive(level, vehicle, -1, () -> at.get().z() <= 7.5) && Math.abs(at.get().x() - 2.5) < 1e-3,
                Component.literal("it backs out of the branch through the joint, against the switch, to " + at.get()));
        helper.assertValueEqual(TrackTurnouts.at(level, joint, split.dir()).set().curve(), split.second(), Component.literal("which stays as it was set"));
        Trains.get(level).remove(level.registryAccess(), vehicle);
        helper.succeed();
    }

    // Runs a train's locomotive in notch 2, with its reverser as given, until it's where it's wanted (or it's taken too
    // long), then stops it. Says whether it got there.
    private static boolean drive(ServerLevel level, Vehicle vehicle, int reverser, BooleanSupplier there) {
        Trains trains = Trains.get(level);
        vehicle.setControls(2, reverser, 0);
        for (int tick = 0; tick < 4000 && !there.getAsBoolean(); tick++) {
            trains.tick(level);
        }
        vehicle.setControls(0, reverser, Vehicle.NOTCHES);
        for (int tick = 0; tick < 2000 && vehicle.train().speed() != 0; tick++) {
            trains.tick(level);
        }
        return there.getAsBoolean();
    }

    // A joint made under a standing locomotive, between its wheels: every wheel is still on the track, where it was,
    // some on one half and some on the other; and when the branch is broken, on the one curve again. It drives off
    // over the joint as if nothing had happened.
    static void retrack(GameTestHelper helper) {
        floor(helper, 0, 0, 24, 40);
        for (int z = 0; z <= 14; z++) {
            block(helper, new BlockPos(2, 2, z), TrackShape.NORTH_SOUTH);
        }
        ServerLevel level = helper.getLevel();
        TrackGraph graph = TrackGraph.get(level);
        TrackConnection curve = build(helper, node(helper, new BlockPos(2, 2, 14), Dir8.SOUTH), node(helper, new BlockPos(20, 2, 32), Dir8.EAST), CurveFit.Size.WIDE)
                .connection();
        // Its middle 2 blocks short of the curve: its front truck is on the curve, astride a point 4 blocks along it.
        Vehicle vehicle = StockGameTests.place(helper, new BlockPos(2, 2, 12), new Vec3d(0, 0, 1));
        List<Vec3d> before = wheels(helper, graph, vehicle);
        Vec3d point = curve.path().positionAt(4), ahead = curve.path().tangentAt(4);
        long past = before.stream().filter(wheel -> wheel.subtract(point).dot(ahead) > 0).count();
        helper.assertTrue(past > 0 && past < before.size(), Component.literal("the point is between its wheels: " + past + " of " + before.size() + " past it"));

        TrackPlacement.Build build = build(helper, on(curve, 4, true), node(helper, new BlockPos(16, 2, 26), Dir8.EAST), CurveFit.Size.WIDE);
        TrackJoints.Split split = build.joints().getFirst();
        List<Vec3d> cut = wheels(helper, graph, vehicle);
        for (int k = 0; k < before.size(); k++) {
            helper.assertTrue(cut.get(k).distanceTo(before.get(k)) < 1e-3, Component.literal("wheel " + k + " is where it was, with the curve cut"));
        }
        helper.assertValueEqual(vehicle.pose().axles().stream().filter(axle -> axle.pos().equals(split.joint()) || axle.curve().map(on -> on.to().equals(split.joint()))
                .orElse(false)).count(), (long) before.size() - wheelsOnLine(vehicle), Component.literal("wheels on the halves"));
        TrackStretch under = TrackStretch.through(graph, vehicle.pose().axles(), 30, 0);
        helper.assertTrue(under != null && Double.isFinite(under.offset(before.size() - 1)), Component.literal("the track under it is one stretch through all its wheels"));

        TrackBreaking.remove(level, build.connection(), false);
        TrackGraphs.flush(level);
        helper.assertTrue(level.getBlockState(split.joint()).isAir(), Component.literal("the joint has gone again"));
        List<Vec3d> mended = wheels(helper, graph, vehicle);
        for (int k = 0; k < before.size(); k++) {
            helper.assertTrue(mended.get(k).distanceTo(before.get(k)) < 1e-3, Component.literal("wheel " + k + " is where it was, with the curve whole again"));
        }

        build(helper, on(curve, 4, true), node(helper, new BlockPos(16, 2, 26), Dir8.EAST), CurveFit.Size.WIDE);
        Vec3d corner = TrackNodes.toVec3d(Vec3.atLowerCornerOf(helper.absolutePos(BlockPos.ZERO)));
        helper.assertTrue(drive(level, vehicle, 1, () -> vehicle.pose().origin().x() - corner.x() >= 9), Component.literal("it drives off over the new joint, to "
                + vehicle.pose().origin().subtract(corner)));
        Trains.get(level).remove(level.registryAccess(), vehicle);
        helper.succeed();
    }

    // Where each of a vehicle's wheels is in the world, each found through the graph, which has to have its track.
    private static List<Vec3d> wheels(GameTestHelper helper, TrackGraph graph, Vehicle vehicle) {
        List<Vec3d> points = new ArrayList<>();
        for (TrackPosition axle : vehicle.pose().axles()) {
            TrackGraph.Route route = graph.locate(axle);
            helper.assertTrue(route != null, Component.literal("a wheel is on the track at " + axle));
            points.add(route.path().positionAt(axle.s()));
        }
        return points;
    }

    // How many of a vehicle's wheels are on straight track.
    private static long wheelsOnLine(Vehicle vehicle) {
        return vehicle.pose().axles().stream().filter(axle -> axle.curve().isEmpty()).count();
    }
}
