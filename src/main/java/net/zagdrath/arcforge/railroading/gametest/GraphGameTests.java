/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.gametest;

import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.zagdrath.arcforge.railroading.registry.ModBlocks;
import net.zagdrath.arcforge.railroading.track.TrackBreaking;
import net.zagdrath.arcforge.railroading.track.TrackConnection;
import net.zagdrath.arcforge.railroading.track.TrackPlacement;
import net.zagdrath.arcforge.railroading.track.TrackShape;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.graph.TrackGraph;
import net.zagdrath.arcforge.railroading.track.graph.TrackGraphs;

// The track graph. The line layout is an east-west run of track from (0, 2, 1) to (10, 2, 1). Other tests build track in
// the same dimension at the same time, so these look for what they expect rather than at the whole graph.
final class GraphGameTests {
    private static final BlockPos WEST_END = new BlockPos(0, 2, 1);
    private static final BlockPos EAST_END = new BlockPos(10, 2, 1);
    private static final BlockPos MIDDLE = new BlockPos(5, 2, 1);

    private GraphGameTests() {}

    // A line is two vertices, one at each end, and a straight edge between them; the blocks between are inside it.
    static void line(GameTestHelper helper) {
        TrackGraph graph = lineLayout(helper);
        BlockPos west = helper.absolutePos(WEST_END), east = helper.absolutePos(EAST_END);
        helper.assertTrue(graph.vertices().contains(west) && graph.vertices().contains(east), Component.literal("a vertex at each end"));
        helper.assertTrue(graph.straights().contains(new TrackGraph.Straight(west, Dir8.EAST, 10)), Component.literal("one edge of 10"));
        helper.assertFalse(graph.vertices().contains(helper.absolutePos(MIDDLE)), Component.literal("the middle isn't a vertex"));
        helper.assertTrue(graph.knows(helper.absolutePos(MIDDLE), TrackShape.EAST_WEST), Component.literal("the middle is inside the edge"));
        helper.succeed();
    }

    // Breaking the middle block splits the line into two networks; putting it back joins them into one edge again.
    static void splitAndMerge(GameTestHelper helper) {
        TrackGraph graph = lineLayout(helper);
        ServerLevel level = helper.getLevel();
        BlockPos west = helper.absolutePos(WEST_END), east = helper.absolutePos(EAST_END);
        helper.assertTrue(graph.network(west).contains(east), Component.literal("one network"));

        helper.setBlock(MIDDLE, Blocks.AIR);
        TrackGraphs.flush(level);
        helper.assertFalse(graph.network(west).contains(east), Component.literal("split in two"));
        helper.assertTrue(graph.straights().contains(new TrackGraph.Straight(west, Dir8.EAST, 4)), Component.literal("the west half"));
        helper.assertTrue(graph.straights().contains(new TrackGraph.Straight(helper.absolutePos(new BlockPos(6, 2, 1)), Dir8.EAST, 4)),
                Component.literal("the east half"));

        helper.setBlock(MIDDLE, ModBlocks.TRACK.get().stateFor(level, helper.absolutePos(MIDDLE), TrackShape.EAST_WEST));
        TrackGraphs.flush(level);
        helper.assertTrue(graph.network(west).contains(east), Component.literal("joined again"));
        helper.assertTrue(graph.straights().contains(new TrackGraph.Straight(west, Dir8.EAST, 10)), Component.literal("one edge again"));
        helper.assertFalse(graph.vertices().contains(helper.absolutePos(new BlockPos(4, 2, 1))), Component.literal("no vertex left at the gap"));
        helper.succeed();
    }

    // A graph that has never seen the line builds all of it from a change at one block in the middle.
    static void fromScratch(GameTestHelper helper) {
        lineLayout(helper);
        TrackGraph fresh = new TrackGraph();
        fresh.apply(helper.getLevel(), helper.absolutePos(MIDDLE));
        helper.assertTrue(fresh.straights().contains(new TrackGraph.Straight(helper.absolutePos(WEST_END), Dir8.EAST, 10)),
                Component.literal("the whole line, got " + fresh.straights()));
        helper.succeed();
    }

    // The junction's south end has three routes, curves first; its switch picks one, and removing a curve drops it.
    static void junction(GameTestHelper helper) {
        TrackConnection east = JunctionGameTests.layout(helper);
        ServerLevel level = helper.getLevel();
        TrackGraphs.flush(level);
        TrackGraph graph = TrackGraph.get(level);
        BlockPos node = helper.absolutePos(JunctionGameTests.NODE);
        List<TrackGraph.Route> routes = graph.routes(node, Dir8.SOUTH);
        helper.assertValueEqual(routes.size(), 3, Component.literal("routes south"));
        BlockPos straightEnd = helper.absolutePos(JunctionGameTests.STRAIGHT_END);
        helper.assertValueEqual(routes.getLast().far(), straightEnd, Component.literal("the straight route is last"));
        helper.assertValueEqual(graph.route(node, Dir8.SOUTH), routes.getFirst(), Component.literal("unset, the switch takes the first"));
        helper.assertTrue(graph.setSwitch(node, Dir8.SOUTH, straightEnd, Dir8.NORTH), Component.literal("switch set"));
        helper.assertValueEqual(graph.route(node, Dir8.SOUTH).far(), straightEnd, Component.literal("the switch takes the straight"));

        TrackBreaking.remove(level, east, false);
        TrackGraphs.flush(level);
        helper.assertValueEqual(graph.routes(node, Dir8.SOUTH).size(), 2, Component.literal("routes after the east curve went"));
        helper.assertFalse(graph.curves().contains(east), Component.literal("the curve is gone"));
        helper.succeed();
    }

    // The graph saves and loads the same.
    static void saves(GameTestHelper helper) {
        lineLayout(helper);
        TrackGraph graph = TrackGraph.get(helper.getLevel());
        Tag tag = TrackGraph.CODEC.encodeStart(NbtOps.INSTANCE, graph).getOrThrow();
        TrackGraph loaded = TrackGraph.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
        helper.assertValueEqual(loaded.vertices(), graph.vertices(), Component.literal("vertices"));
        helper.assertValueEqual(loaded.straights(), graph.straights(), Component.literal("straights"));
        helper.assertValueEqual(loaded.curves(), graph.curves(), Component.literal("curves"));
        helper.assertTrue(loaded.knows(helper.absolutePos(MIDDLE), TrackShape.EAST_WEST), Component.literal("its index is rebuilt"));
        helper.succeed();
    }

    // Lays the line and applies it to the graph.
    private static TrackGraph lineLayout(GameTestHelper helper) {
        for (int x = 0; x <= 10; x++) {
            helper.setBlock(new BlockPos(x, 1, 1), Blocks.STONE);
        }
        ServerLevel level = helper.getLevel();
        helper.setBlock(WEST_END, ModBlocks.TRACK.get().stateFor(level, helper.absolutePos(WEST_END), TrackShape.EAST_WEST));
        TrackPlacement.Plan plan = TrackPlacement.plan(level, helper.absolutePos(WEST_END), Dir8.EAST, helper.absolutePos(EAST_END), Dir8.EAST,
                CurveFit.Size.WIDE, CurveFit.Limits.DEFAULT, 1.0);
        helper.assertTrue(plan instanceof TrackPlacement.Build, Component.literal("expected a build, got " + plan));
        TrackPlacement.build(level, null, (TrackPlacement.Build) plan);
        TrackGraphs.flush(level);
        return TrackGraph.get(level);
    }
}
