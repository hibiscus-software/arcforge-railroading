/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.zagdrath.arcforge.railroading.registry.ModBlocks;
import net.zagdrath.arcforge.railroading.track.TrackBlock;
import net.zagdrath.arcforge.railroading.track.TrackBreaking;
import net.zagdrath.arcforge.railroading.track.TrackConnection;
import net.zagdrath.arcforge.railroading.track.TrackPlacement;
import net.zagdrath.arcforge.railroading.track.TrackShape;
import net.zagdrath.arcforge.railroading.track.TrackTurnouts;
import net.zagdrath.arcforge.railroading.track.client.TrackMesher;
import net.zagdrath.arcforge.railroading.track.client.TrackRenderGeometry;
import net.zagdrath.arcforge.railroading.track.client.TurnoutMesher;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;

// Turnouts. The layout is a north-south node at (8, 2, 0) with a straight line south to (8, 2, 10) and a curve leaving
// it the same way, turning east to (16, 2, 8).
final class TurnoutGameTests {
    private static final BlockPos NODE = new BlockPos(8, 2, 0);

    private TurnoutGameTests() {}

    // The node's south end is a turnout of the line and the curve; the straight blocks it covers draw nothing themselves,
    // the ones past it do; the curve starts where it ends; and its piece has blades and winds the right way.
    static void straightAndCurve(GameTestHelper helper) {
        TrackConnection curve = layout(helper, true);
        ServerLevel level = helper.getLevel();
        TrackTurnouts.Turnout turnout = TrackTurnouts.at(level, helper.absolutePos(NODE), Dir8.SOUTH);
        helper.assertTrue(turnout != null, Component.literal("a turnout"));
        helper.assertTrue(turnout.left().straight() != turnout.right().straight(), Component.literal("one straight route and one curve"));
        helper.assertTrue(turnout.blocks() > 0 && turnout.blocks() < 10, Component.literal("covers some of the line, got " + turnout.blocks()));
        for (int z = 1; z <= 10; z++) {
            boolean covered = helper.getBlockState(new BlockPos(8, 2, z)).getValue(TrackBlock.TURNOUT);
            helper.assertValueEqual(covered, z <= turnout.blocks(), Component.literal("turnout at z " + z));
        }
        helper.assertFalse(helper.getBlockState(NODE).getValue(TrackBlock.TURNOUT), Component.literal("the node draws itself"));
        TrackMesher.Spec spec = TrackRenderGeometry.connection(level, curve);
        helper.assertTrue(spec != null && Math.abs(spec.start() - turnout.length()) < 1e-9, Component.literal("the curve starts where the turnout ends"));
        // Meshed from the node's corner, as the renderer does (the test is far from the world's origin).
        TrackMesher.Mesh mesh = TurnoutMesher.mesh(TrackRenderGeometry.turnout(turnout), TrackRenderGeometry.origin(helper.absolutePos(NODE)));
        boolean blades = false;
        for (boolean blade : mesh.blades()) {
            blades |= blade;
        }
        helper.assertTrue(blades, Component.literal("blades"));
        helper.assertTrue(mesh.chords().length > 4, Component.literal("rails"));
        TrackMesherGameTests.assertWinding(helper, mesh);

        // Without the curve it's plain track again.
        TrackBreaking.remove(level, curve, false);
        for (int z = 1; z <= 10; z++) {
            helper.assertFalse(helper.getBlockState(new BlockPos(8, 2, z)).getValue(TrackBlock.TURNOUT), Component.literal("no turnout at z " + z));
        }
        helper.succeed();
    }

    // Two curves leaving an end with no straight line on: a wye, with no straight blocks to cover.
    static void wye(GameTestHelper helper) {
        layout(helper, false);
        ServerLevel level = helper.getLevel();
        build(helper, NODE, new BlockPos(0, 2, 8), Dir8.WEST);
        TrackTurnouts.Turnout turnout = TrackTurnouts.at(level, helper.absolutePos(NODE), Dir8.SOUTH);
        helper.assertTrue(turnout != null && turnout.left().curve() != null && turnout.right().curve() != null, Component.literal("a wye"));
        helper.assertValueEqual(turnout.blocks(), 0, Component.literal("no blocks covered"));
        TrackMesher.Mesh mesh = TurnoutMesher.mesh(TrackRenderGeometry.turnout(turnout), TrackRenderGeometry.origin(helper.absolutePos(NODE)));
        helper.assertTrue(mesh.quadCount() > 0, Component.literal("meshed"));
        TrackMesherGameTests.assertWinding(helper, mesh);
        helper.succeed();
    }

    // Lays the layout (with or without the straight line) and returns the curve.
    private static TrackConnection layout(GameTestHelper helper, boolean straight) {
        for (int x = 0; x <= 16; x++) {
            for (int z = 0; z <= 10; z++) {
                helper.setBlock(new BlockPos(x, 1, z), Blocks.STONE);
            }
        }
        helper.setBlock(NODE, ModBlocks.TRACK.get().stateFor(helper.getLevel(), helper.absolutePos(NODE), TrackShape.NORTH_SOUTH));
        if (straight) {
            build(helper, NODE, new BlockPos(8, 2, 10), Dir8.SOUTH);
        }
        return build(helper, NODE, new BlockPos(16, 2, 8), Dir8.EAST);
    }

    private static TrackConnection build(GameTestHelper helper, BlockPos start, BlockPos target, Dir8 arriving) {
        TrackPlacement.Plan plan = TrackPlacement.plan(helper.getLevel(), helper.absolutePos(start), Dir8.SOUTH, helper.absolutePos(target), arriving,
                CurveFit.Size.WIDE, CurveFit.Limits.DEFAULT, 1.0);
        helper.assertTrue(plan instanceof TrackPlacement.Build, Component.literal("expected a build, got " + plan));
        TrackPlacement.build(helper.getLevel(), null, (TrackPlacement.Build) plan);
        return ((TrackPlacement.Build) plan).connection();
    }
}
