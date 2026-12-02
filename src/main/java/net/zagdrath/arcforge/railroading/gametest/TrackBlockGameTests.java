/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.minecraft.world.level.GameType;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.zagdrath.arcforge.railroading.registry.ModBlocks;
import net.zagdrath.arcforge.railroading.registry.ModItems;
import net.zagdrath.arcforge.railroading.track.TrackBlock;
import net.zagdrath.arcforge.railroading.track.TrackBlockEntity;
import net.zagdrath.arcforge.railroading.track.TrackShape;

// The track block: placement, phase and survival.
final class TrackBlockGameTests {
    private TrackBlockGameTests() {}

    // A north-south line's phase is its z floorMod 3, so the tie pattern repeats every 3 blocks along +Z.
    static void phaseNorthSouth(GameTestHelper helper) {
        ServerPlayer player = player(helper, 0.0F);
        for (int z = 0; z < 7; z++) {
            BlockPos pos = new BlockPos(1, 2, z);
            helper.setBlock(pos.below(), Blocks.STONE);
            place(helper, player, pos);
            BlockState state = helper.getBlockState(pos);
            helper.assertValueEqual(state.getValue(TrackBlock.SHAPE), TrackShape.NORTH_SOUTH, Component.literal("shape at z " + z));
            helper.assertValueEqual(state.getValue(TrackBlock.PHASE), Math.floorMod(helper.absolutePos(pos).getZ(), 3),
                    Component.literal("phase at z " + z));
        }
        helper.succeed();
    }

    // The east-west variant turns the models 90 degrees, which runs their slices along -X, so the phase counts down x.
    static void phaseEastWest(GameTestHelper helper) {
        ServerPlayer player = player(helper, 90.0F);
        for (int x = 0; x < 7; x++) {
            BlockPos pos = new BlockPos(x, 2, 1);
            helper.setBlock(pos.below(), Blocks.STONE);
            place(helper, player, pos);
            BlockState state = helper.getBlockState(pos);
            helper.assertValueEqual(state.getValue(TrackBlock.SHAPE), TrackShape.EAST_WEST, Component.literal("shape at x " + x));
            helper.assertValueEqual(state.getValue(TrackBlock.PHASE), Math.floorMod(-helper.absolutePos(pos).getX(), 3),
                    Component.literal("phase at x " + x));
        }
        helper.succeed();
    }

    // The shape is the player's facing snapped to 8 directions: a diagonal within 22.5 degrees of one.
    static void shapeFromFacing(GameTestHelper helper) {
        float[] yaws = {0, 22, 23, 45, 67, 68, 90, 135, 180, 225, 270, 315, -45, -90};
        TrackShape[] shapes = {TrackShape.NORTH_SOUTH, TrackShape.NORTH_SOUTH, TrackShape.DIAG_NE_SW, TrackShape.DIAG_NE_SW,
                TrackShape.DIAG_NE_SW, TrackShape.EAST_WEST, TrackShape.EAST_WEST, TrackShape.DIAG_NW_SE, TrackShape.NORTH_SOUTH,
                TrackShape.DIAG_NE_SW, TrackShape.EAST_WEST, TrackShape.DIAG_NW_SE, TrackShape.DIAG_NW_SE, TrackShape.EAST_WEST};
        for (int i = 0; i < yaws.length; i++) {
            BlockPos pos = new BlockPos(i % 7, 2, i / 7 * 2);
            helper.setBlock(pos.below(), Blocks.STONE);
            place(helper, player(helper, yaws[i]), pos);
            helper.assertValueEqual(helper.getBlockState(pos).getValue(TrackBlock.SHAPE), shapes[i], Component.literal("shape at yaw " + yaws[i]));
        }
        helper.succeed();
    }

    // Track can't be placed without a sturdy face below, and breaks when it loses it.
    static void needsSturdyFloor(GameTestHelper helper) {
        ServerPlayer player = player(helper, 0.0F);
        BlockPos onGlassPane = new BlockPos(1, 2, 1);
        helper.setBlock(onGlassPane.below(), Blocks.GLASS_PANE);
        place(helper, player, onGlassPane);
        helper.assertBlockNotPresent(ModBlocks.TRACK.get(), onGlassPane);

        BlockPos onStone = new BlockPos(3, 2, 1);
        helper.setBlock(onStone.below(), Blocks.STONE);
        place(helper, player, onStone);
        helper.assertBlockPresent(ModBlocks.TRACK.get(), onStone);
        helper.setBlock(onStone.below(), Blocks.AIR);
        helper.assertBlockNotPresent(ModBlocks.TRACK.get(), onStone);
        helper.succeed();
    }

    // Every track has a block entity, which starts with no connections.
    static void hasBlockEntity(GameTestHelper helper) {
        BlockPos pos = new BlockPos(1, 2, 1);
        helper.setBlock(pos.below(), Blocks.STONE);
        place(helper, player(helper, 0.0F), pos);
        TrackBlockEntity track = helper.getBlockEntity(pos, TrackBlockEntity.class);
        helper.assertFalse(track.hasConnections(), Component.literal("a new track has no connections"));
        helper.succeed();
    }

    // Mobs see track as rail, so one that isn't on track already won't path onto it.
    static void railToMobs(GameTestHelper helper) {
        BlockPos pos = new BlockPos(1, 2, 1);
        for (int x = 0; x <= 4; x++) {
            helper.setBlock(new BlockPos(x, 1, 1), Blocks.STONE);
        }
        place(helper, player(helper, 0.0F), pos);
        Cow cow = helper.spawn(EntityTypes.COW, new BlockPos(3, 2, 1));
        helper.assertValueEqual(WalkNodeEvaluator.getPathTypeStatic(cow, helper.absolutePos(pos)), PathType.RAIL, Component.literal("path type"));
        helper.succeed();
    }

    // NeoForge's fake player, not the test framework's mock server player: that one joins the server as a real player
    // does, and other mods' packets to a player joining (Curios's, which Arcforge brings) can't be sent to it.
    private static ServerPlayer player(GameTestHelper helper, float yaw) {
        ServerPlayer player = FakePlayerFactory.getMinecraft(helper.getLevel());
        player.setGameMode(GameType.CREATIVE);
        player.setYRot(yaw);
        return player;
    }

    // Uses a track item on the top of the block below pos, as a player clicking the ground would.
    private static InteractionResult place(GameTestHelper helper, ServerPlayer player, BlockPos pos) {
        ItemStack stack = new ItemStack(ModItems.TRACK.get());
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        BlockPos below = helper.absolutePos(pos.below());
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(below).add(0, 0.5, 0), Direction.UP, below, false);
        return stack.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit));
    }
}
