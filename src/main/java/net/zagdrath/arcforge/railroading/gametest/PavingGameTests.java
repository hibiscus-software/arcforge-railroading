/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.zagdrath.arcforge.railroading.registry.ModBlocks;
import net.zagdrath.arcforge.railroading.registry.ModItems;
import net.zagdrath.arcforge.railroading.track.TrackPaving;
import net.zagdrath.arcforge.railroading.track.TrackPlacement;
import net.zagdrath.arcforge.railroading.track.TrackShape;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// Paving with the offhand block. The gap layout is an east-west node at (0, 2, 1) and a run east to (10, 2, 1), with a
// stone floor only under x 0..2 and 8..10: the five blocks between have nothing under them.
final class PavingGameTests {
    private static final BlockPos NODE = new BlockPos(0, 2, 1);
    private static final BlockPos END = new BlockPos(10, 2, 1);
    private static final int STACK = 64;

    private PavingGameTests() {}

    // Without paving the gap stops the run; with it, the run is built and the free blocks under its new track, a block
    // to either side included, are filled: those of x 1..10 and z 0..2 that were free.
    static void paveGap(GameTestHelper helper) {
        gapLayout(helper);
        ServerPlayer player = player(helper, ItemStack.EMPTY);
        TrackPlacement.Plan bare = TrackPlacement.place(player, helper.absolutePos(NODE), Dir8.EAST, helper.absolutePos(END), Dir8.EAST,
                CurveFit.Size.WIDE);
        helper.assertTrue(bare instanceof TrackPlacement.Refused refused && refused.invalid().reason() == CurveFit.Reason.OBSTRUCTED,
                Component.literal("the gap stops an unpaved run, got " + bare));
        int free = 0;
        for (int x = 1; x <= 10; x++) {
            for (int z = 0; z <= 2; z++) {
                free += helper.getBlockState(new BlockPos(x, 1, z)).canBeReplaced() ? 1 : 0;
            }
        }
        int expected = free;
        player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.COBBLESTONE, STACK));
        TrackPlacement.Plan plan = TrackPlacement.place(player, helper.absolutePos(NODE), Dir8.EAST, helper.absolutePos(END), Dir8.EAST,
                CurveFit.Size.WIDE);
        helper.assertTrue(plan instanceof TrackPlacement.Build build && build.paving() != null && build.paving().positions().size() == expected,
                Component.literal(expected + " blocks paved, got " + plan));
        for (int x = 3; x <= 7; x++) {
            helper.assertBlockPresent(Blocks.COBBLESTONE, new BlockPos(x, 1, 1));
            helper.assertBlockPresent(ModBlocks.TRACK.get(), new BlockPos(x, 2, 1));
        }
        helper.assertBlockPresent(Blocks.STONE, new BlockPos(1, 1, 1));
        helper.assertValueEqual(TrackPaving.count(player.getInventory(), Items.COBBLESTONE), STACK - expected, Component.literal("cobblestone left"));
        helper.succeed();
    }

    // Short of the paving block, the build is refused and nothing changes.
    static void notEnoughPaving(GameTestHelper helper) {
        gapLayout(helper);
        ServerPlayer player = player(helper, new ItemStack(Items.COBBLESTONE, 3));
        TrackPlacement.Plan plan = TrackPlacement.place(player, helper.absolutePos(NODE), Dir8.EAST, helper.absolutePos(END), Dir8.EAST,
                CurveFit.Size.WIDE);
        helper.assertTrue(plan instanceof TrackPlacement.Refused refused && refused.invalid().reason() == CurveFit.Reason.PAVING,
                Component.literal("refused for paving, got " + plan));
        helper.assertBlockNotPresent(ModBlocks.TRACK.get(), new BlockPos(5, 2, 1));
        helper.assertBlockNotPresent(Blocks.COBBLESTONE, new BlockPos(5, 1, 1));
        helper.succeed();
    }

    // A hole in the floor under a curve is filled.
    static void paveUnderCurve(GameTestHelper helper) {
        ServerPlayer player = TrackPlacementGameTests.curveLayout(helper, GameType.SURVIVAL);
        player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.COBBLESTONE, STACK));
        BlockPos start = helper.absolutePos(TrackPlacementGameTests.START), target = helper.absolutePos(new BlockPos(13, 2, 9));
        TrackPlacement.Plan dry = TrackPlacement.plan(helper.getLevel(), start, Dir8.SOUTH, target, Dir8.EAST, CurveFit.Size.WIDE,
                CurveFit.Limits.DEFAULT, 1.0);
        helper.assertTrue(dry instanceof TrackPlacement.Build build && build.connection() != null, Component.literal("a curve, got " + dry));
        Vec3d middle = ((TrackPlacement.Build) dry).connection().midpoint();
        BlockPos hole = BlockPos.containing(middle.x(), middle.y() - 0.625, middle.z());
        helper.getLevel().setBlock(hole, Blocks.AIR.defaultBlockState(), 3);
        TrackPlacement.Plan plan = TrackPlacement.place(player, start, Dir8.SOUTH, target, Dir8.EAST, CurveFit.Size.WIDE);
        helper.assertTrue(plan instanceof TrackPlacement.Build build && build.paving() != null && build.paving().positions().contains(hole),
                Component.literal("paves the hole, got " + plan));
        helper.assertTrue(helper.getLevel().getBlockState(hole).is(Blocks.COBBLESTONE), Component.literal("the hole is filled"));
        helper.succeed();
    }

    private static void gapLayout(GameTestHelper helper) {
        for (int x = 0; x <= 10; x++) {
            if (x <= 2 || x >= 8) {
                helper.setBlock(new BlockPos(x, 1, 1), Blocks.STONE);
            }
        }
        helper.setBlock(NODE, ModBlocks.TRACK.get().stateFor(helper.getLevel(), helper.absolutePos(NODE), TrackShape.EAST_WEST));
    }

    private static ServerPlayer player(GameTestHelper helper, ItemStack offhand) {
        ServerPlayer player = FakePlayerFactory.getMinecraft(helper.getLevel());
        player.setGameMode(GameType.SURVIVAL);
        player.setPos(helper.absoluteVec(new Vec3(5, 2, 3)));
        player.getInventory().clearContent();
        player.getInventory().setItem(0, new ItemStack(ModItems.TRACK.get(), STACK));
        player.setItemInHand(InteractionHand.OFF_HAND, offhand);
        return player;
    }
}
