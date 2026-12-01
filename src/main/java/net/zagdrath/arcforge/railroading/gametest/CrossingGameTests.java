/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.gametest;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.zagdrath.arcforge.railroading.registry.ModBlocks;
import net.zagdrath.arcforge.railroading.registry.ModItems;
import net.zagdrath.arcforge.railroading.track.TrackBlock;
import net.zagdrath.arcforge.railroading.track.TrackCross;
import net.zagdrath.arcforge.railroading.track.TrackPaths;
import net.zagdrath.arcforge.railroading.track.TrackPlacement;
import net.zagdrath.arcforge.railroading.track.TrackShape;
import net.zagdrath.arcforge.railroading.track.client.DiamondMesher;
import net.zagdrath.arcforge.railroading.track.client.TrackMesher;
import net.zagdrath.arcforge.railroading.track.client.TrackRenderGeometry;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// Crossings: a straight run laid across track running another way. The layout is a north-south line from (5, 2, 0) to
// (5, 2, 10), then an east-west run from (0, 2, 5) to (10, 2, 5) laid across it at (5, 2, 5).
final class CrossingGameTests {
    private static final BlockPos CROSSING = new BlockPos(5, 2, 5);

    private CrossingGameTests() {}

    // The run crosses the line instead of being refused; the crossing costs a track like any block of the run, and
    // straight paths go through it both ways.
    static void crossLine(GameTestHelper helper) {
        TrackPlacement.Build build = layout(helper);
        helper.assertValueEqual(build.items(), 10, Component.literal("the run's cost, crossing included"));
        BlockState state = helper.getBlockState(CROSSING);
        helper.assertValueEqual(state.getValue(TrackBlock.SHAPE), TrackShape.NORTH_SOUTH, Component.literal("first line"));
        helper.assertValueEqual(state.getValue(TrackBlock.CROSS), TrackCross.EAST_WEST, Component.literal("second line"));
        // The second line's blocks either side of the crossing lie in its square, and leave their ties to the first line.
        for (BlockPos pos : new BlockPos[] {new BlockPos(4, 2, 5), new BlockPos(6, 2, 5)}) {
            helper.assertFalse(helper.getBlockState(pos).getValue(TrackBlock.TIES), Component.literal("no ties at " + pos));
        }
        for (BlockPos pos : new BlockPos[] {new BlockPos(3, 2, 5), new BlockPos(5, 2, 4), new BlockPos(5, 2, 6), CROSSING}) {
            helper.assertTrue(helper.getBlockState(pos).getValue(TrackBlock.TIES), Component.literal("ties at " + pos));
        }
        // The crossing draws itself and its neighbours on both lines as one diamond; the blocks beyond draw themselves.
        for (BlockPos pos : new BlockPos[] {CROSSING, new BlockPos(4, 2, 5), new BlockPos(6, 2, 5), new BlockPos(5, 2, 4), new BlockPos(5, 2, 6)}) {
            helper.assertTrue(helper.getBlockState(pos).getValue(TrackBlock.TURNOUT), Component.literal("drawn by the crossing: " + pos));
        }
        for (BlockPos pos : new BlockPos[] {new BlockPos(3, 2, 5), new BlockPos(7, 2, 5), new BlockPos(5, 2, 3), new BlockPos(5, 2, 7)}) {
            helper.assertFalse(helper.getBlockState(pos).getValue(TrackBlock.TURNOUT), Component.literal("draws itself: " + pos));
        }
        // Laid like a casting: solid where the two lines' rail heads meet, and each rail slotted for the other line's
        // flanges, a flangeway wide on the inside of that line's rails.
        BlockPos at = helper.absolutePos(CROSSING);
        Vec3d origin = TrackRenderGeometry.origin(at);
        TrackMesher.Mesh mesh = DiamondMesher.mesh(new DiamondMesher.Spec(at, TrackShape.NORTH_SOUTH, TrackShape.EAST_WEST, 1, 1, 1, 1), origin);
        double cx = at.getX() + 0.5, cz = at.getZ() + 0.5, g = TrackMesher.GAUGE, slot = (2 + 0.75) / 16;
        for (int sx : new int[] {-1, 1}) {
            for (int sz : new int[] {-1, 1}) {
                double x = cx + sx * g, z = cz + sz * g;
                helper.assertTrue(running(mesh, origin, x, z), Component.literal("solid where the rails meet at " + x + ", " + z));
                helper.assertFalse(running(mesh, origin, x, z - sz * slot), Component.literal("north-south rail slotted at " + x + ", " + z));
                helper.assertFalse(running(mesh, origin, x - sx * slot, z), Component.literal("east-west rail slotted at " + x + ", " + z));
            }
        }
        TrackMesherGameTests.assertWinding(helper, mesh);
        var level = helper.getLevel();
        helper.assertTrue(Math.abs(TrackPaths.straight(level, helper.absolutePos(new BlockPos(5, 2, 0)), Dir8.SOUTH).length() - 10) < 1e-9,
                Component.literal("north-south runs through"));
        helper.assertTrue(Math.abs(TrackPaths.straight(level, helper.absolutePos(new BlockPos(0, 2, 5)), Dir8.EAST).length() - 10) < 1e-9,
                Component.literal("east-west runs through"));
        helper.succeed();
    }

    // Whether a mesh's running surface (its upward faces) covers the point x, z.
    private static boolean running(TrackMesher.Mesh mesh, Vec3d origin, double x, double z) {
        float[] v = mesh.vertices();
        for (int q = 0; q < mesh.quadCount(); q++) {
            if (mesh.textures()[q] != TrackMesher.Texture.RUNNING) {
                continue;
            }
            double sign = 0;
            boolean inside = true;
            for (int corner = 0; corner < 4 && inside; corner++) {
                int i = (q * 4 + corner) * TrackMesher.STRIDE, j = (q * 4 + (corner + 1) % 4) * TrackMesher.STRIDE;
                double ax = v[i] + origin.x(), az = v[i + 2] + origin.z(), bx = v[j] + origin.x(), bz = v[j + 2] + origin.z();
                double cross = (bx - ax) * (z - az) - (bz - az) * (x - ax);
                if (Math.abs(cross) < 1e-9) {
                    continue;
                }
                inside = sign == 0 || Math.signum(cross) == sign;
                sign = Math.signum(cross);
            }
            if (inside && sign != 0) {
                return true;
            }
        }
        return false;
    }

    // Breaking a crossing drops both lines' track.
    static void breakCrossing(GameTestHelper helper) {
        layout(helper);
        ServerPlayer player = FakePlayerFactory.getMinecraft(helper.getLevel());
        player.setGameMode(GameType.SURVIVAL);
        player.gameMode.destroyBlock(helper.absolutePos(CROSSING));
        AABB area = new AABB(helper.absolutePos(CROSSING)).inflate(2);
        List<ItemEntity> items = helper.getLevel().getEntitiesOfClass(ItemEntity.class, area, item -> item.getItem().is(ModItems.TRACK.get()));
        helper.assertValueEqual(items.stream().mapToInt(item -> item.getItem().getCount()).sum(), 2, Component.literal("track dropped"));
        helper.succeed();
    }

    // A curve can't end on a crossing.
    static void noCurveOnCrossing(GameTestHelper helper) {
        layout(helper);
        BlockPos start = new BlockPos(1, 2, 1);
        helper.setBlock(start, ModBlocks.TRACK.get().stateFor(helper.getLevel(), helper.absolutePos(start), TrackShape.NORTH_SOUTH));
        CurveFit.Limits limits = new CurveFit.Limits(2, 64, 0.25, 8);
        TrackPlacement.Plan plan = TrackPlacement.plan(helper.getLevel(), helper.absolutePos(start), Dir8.SOUTH, helper.absolutePos(CROSSING),
                Dir8.EAST, CurveFit.Size.WIDE, limits, 1.0);
        helper.assertTrue(plan instanceof TrackPlacement.Refused refused && refused.invalid().reason() == CurveFit.Reason.CROSSING
                && helper.absolutePos(CROSSING).equals(refused.at()), Component.literal("refused at the crossing, got " + plan));
        helper.succeed();
    }

    // Lays the layout and returns the crossing run's build.
    private static TrackPlacement.Build layout(GameTestHelper helper) {
        for (int x = 0; x <= 10; x++) {
            for (int z = 0; z <= 10; z++) {
                helper.setBlock(new BlockPos(x, 1, z), Blocks.STONE);
            }
        }
        BlockPos north = new BlockPos(5, 2, 0), west = new BlockPos(0, 2, 5);
        helper.setBlock(north, ModBlocks.TRACK.get().stateFor(helper.getLevel(), helper.absolutePos(north), TrackShape.NORTH_SOUTH));
        helper.setBlock(west, ModBlocks.TRACK.get().stateFor(helper.getLevel(), helper.absolutePos(west), TrackShape.EAST_WEST));
        build(helper, north, Dir8.SOUTH, new BlockPos(5, 2, 10));
        return build(helper, west, Dir8.EAST, new BlockPos(10, 2, 5));
    }

    private static TrackPlacement.Build build(GameTestHelper helper, BlockPos start, Dir8 dir, BlockPos target) {
        TrackPlacement.Plan plan = TrackPlacement.plan(helper.getLevel(), helper.absolutePos(start), dir, helper.absolutePos(target), dir,
                CurveFit.Size.WIDE, CurveFit.Limits.DEFAULT, 1.0);
        helper.assertTrue(plan instanceof TrackPlacement.Build, Component.literal("expected a build, got " + plan));
        TrackPlacement.build(helper.getLevel(), null, (TrackPlacement.Build) plan);
        return (TrackPlacement.Build) plan;
    }
}
