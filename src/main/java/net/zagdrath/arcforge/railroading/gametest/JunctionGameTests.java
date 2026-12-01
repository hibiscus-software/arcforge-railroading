/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.gametest;

import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.zagdrath.arcforge.railroading.registry.ModBlocks;
import net.zagdrath.arcforge.railroading.track.NodeEnd;
import net.zagdrath.arcforge.railroading.track.TrackBlockEntity;
import net.zagdrath.arcforge.railroading.track.TrackBreaking;
import net.zagdrath.arcforge.railroading.track.TrackConnection;
import net.zagdrath.arcforge.railroading.track.TrackPaths;
import net.zagdrath.arcforge.railroading.track.TrackPlacement;
import net.zagdrath.arcforge.railroading.track.TrackShape;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.StraightPath;
import net.zagdrath.arcforge.railroading.track.geom.TrackPath;

// Junctions: an end with more than one way on. The layout is a north-south node at (8, 2, 0) with three routes south:
// a straight run to (8, 2, 8), and quarter circles of radius 8 turning east to (16, 2, 8) and west to (0, 2, 8).
final class JunctionGameTests {
    private static final BlockPos NODE = new BlockPos(8, 2, 0);
    private static final BlockPos STRAIGHT_END = new BlockPos(8, 2, 8);
    private static final BlockPos EAST = new BlockPos(16, 2, 8);
    private static final BlockPos WEST = new BlockPos(0, 2, 8);

    private JunctionGameTests() {}

    // The straight run goes first, so both curves are built over its blocks: track in a curve's way doesn't stop it.
    // The node's south end then holds both curves, and has three routes on.
    static void threeWay(GameTestHelper helper) {
        TrackConnection east = layout(helper);
        TrackBlockEntity node = helper.getBlockEntity(NODE, TrackBlockEntity.class);
        helper.assertValueEqual(node.connections(NodeEnd.FRONT).size(), 2, Component.literal("curves on the south end"));
        helper.assertTrue(node.connections(NodeEnd.FRONT).contains(east), Component.literal("the east curve is one"));
        List<TrackPath> routes = TrackPaths.routes(helper.getLevel(), helper.absolutePos(NODE), Dir8.SOUTH);
        helper.assertTrue(routes != null && routes.size() == 3, Component.literal("three routes south, got " + routes));
        helper.assertTrue(routes.getLast() instanceof StraightPath straight
                && Math.abs(straight.length() - 8) < 1e-9, Component.literal("the straight run is last and 8 blocks"));
        helper.assertValueEqual(TrackPaths.routes(helper.getLevel(), helper.absolutePos(NODE), Dir8.NORTH), List.<TrackPath>of(),
                Component.literal("a dead end north"));
        helper.succeed();
    }

    // The same curve can't be built twice, nor built again the other way round.
    static void noDuplicates(GameTestHelper helper) {
        layout(helper);
        assertConnected(helper, plan(helper, NODE, Dir8.SOUTH, EAST, Dir8.EAST), "again");
        assertConnected(helper, plan(helper, EAST, Dir8.WEST, NODE, Dir8.NORTH), "reversed");
        helper.succeed();
    }

    // Breaking one curve of a junction by aim leaves the others.
    static void breakOneBranch(GameTestHelper helper) {
        TrackConnection east = layout(helper);
        ServerPlayer player = FakePlayerFactory.getMinecraft(helper.getLevel());
        player.setGameMode(GameType.SURVIVAL);
        CurveHitGameTests.lookDownAt(player, east.midpoint());
        boolean broken = TrackBreaking.breakByPlayer(player, helper.absolutePos(NODE), Dir8.SOUTH, helper.absolutePos(EAST), Dir8.WEST);
        helper.assertTrue(broken, Component.literal("broken"));
        List<TrackConnection> left = helper.getBlockEntity(NODE, TrackBlockEntity.class).connections(NodeEnd.FRONT);
        helper.assertTrue(left.size() == 1 && !left.contains(east), Component.literal("only the west curve is left, got " + left));
        helper.assertFalse(helper.getBlockEntity(EAST, TrackBlockEntity.class).hasConnections(), Component.literal("the east node lost it"));
        helper.succeed();
    }

    // A node saved before junctions, with world positions under "front", loads the same curve.
    static void loadsOldFormat(GameTestHelper helper) {
        TrackConnection east = layout(helper);
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(NODE);
        TrackBlockEntity node = helper.getBlockEntity(NODE, TrackBlockEntity.class);
        CompoundTag tag = node.saveWithFullMetadata(level.registryAccess());
        CompoundTag curve = null;
        for (Tag t : tag.getListOrEmpty("connections")) {
            CompoundTag c = (CompoundTag) t;
            BlockPos b = BlockPos.of(c.getLongOr("b", 0)).offset(pos);
            if (b.equals(east.b())) {
                curve = c.copy();
            }
        }
        helper.assertTrue(curve != null, Component.literal("the east curve is saved"));
        curve.remove("v");
        curve.putLong("a", BlockPos.of(curve.getLongOr("a", 0)).offset(pos).asLong());
        curve.putLong("b", BlockPos.of(curve.getLongOr("b", 0)).offset(pos).asLong());
        for (String p : new String[] {"p0", "p1", "p2", "p3"}) {
            CompoundTag point = curve.getCompoundOrEmpty(p);
            point.putDouble("x", point.getDoubleOr("x", 0) + pos.getX());
            point.putDouble("y", point.getDoubleOr("y", 0) + pos.getY());
            point.putDouble("z", point.getDoubleOr("z", 0) + pos.getZ());
        }
        tag.remove("connections");
        tag.put("front", curve);
        BlockEntity loaded = BlockEntity.loadStatic(pos, level.getBlockState(pos), tag, level.registryAccess());
        helper.assertTrue(loaded instanceof TrackBlockEntity, Component.literal("loads as a track block entity"));
        List<TrackConnection> connections = ((TrackBlockEntity) loaded).connections();
        helper.assertValueEqual(connections, List.of(east), Component.literal("the old curve"));
        helper.assertValueEqual(connections.getFirst().bezier(), east.bezier(), Component.literal("its shape"));
        helper.succeed();
    }

    // Lays the junction and returns the east curve.
    private static TrackConnection layout(GameTestHelper helper) {
        for (int x = 0; x <= 16; x++) {
            for (int z = 0; z <= 8; z++) {
                helper.setBlock(new BlockPos(x, 1, z), Blocks.STONE);
            }
        }
        helper.setBlock(NODE, ModBlocks.TRACK.get().stateFor(helper.getLevel(), helper.absolutePos(NODE), TrackShape.NORTH_SOUTH));
        build(helper, plan(helper, NODE, Dir8.SOUTH, STRAIGHT_END, Dir8.SOUTH));
        TrackConnection east = build(helper, plan(helper, NODE, Dir8.SOUTH, EAST, Dir8.EAST));
        build(helper, plan(helper, NODE, Dir8.SOUTH, WEST, Dir8.WEST));
        return east;
    }

    private static TrackPlacement.Plan plan(GameTestHelper helper, BlockPos start, Dir8 startDir, BlockPos target, Dir8 targetDir) {
        return TrackPlacement.plan(helper.getLevel(), helper.absolutePos(start), startDir, helper.absolutePos(target), targetDir,
                CurveFit.Size.WIDE, CurveFit.Limits.DEFAULT, 1.0);
    }

    private static TrackConnection build(GameTestHelper helper, TrackPlacement.Plan plan) {
        helper.assertTrue(plan instanceof TrackPlacement.Build, Component.literal("expected a build, got " + plan));
        TrackPlacement.build(helper.getLevel(), null, (TrackPlacement.Build) plan);
        return ((TrackPlacement.Build) plan).connection();
    }

    private static void assertConnected(GameTestHelper helper, TrackPlacement.Plan plan, String what) {
        helper.assertTrue(plan instanceof TrackPlacement.Refused refused && refused.invalid().reason() == CurveFit.Reason.CONNECTED,
                Component.literal("refused as built already (" + what + "), got " + plan));
    }
}
