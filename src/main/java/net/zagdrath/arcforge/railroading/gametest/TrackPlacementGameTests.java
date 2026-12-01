/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.gametest;

import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.zagdrath.arcforge.railroading.registry.ModBlocks;
import net.zagdrath.arcforge.railroading.registry.ModItems;
import net.zagdrath.arcforge.railroading.track.NodeEnd;
import net.zagdrath.arcforge.railroading.track.TrackBlock;
import net.zagdrath.arcforge.railroading.track.TrackBlockEntity;
import net.zagdrath.arcforge.railroading.track.TrackConnection;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.TrackPaths;
import net.zagdrath.arcforge.railroading.track.TrackPlacement;
import net.zagdrath.arcforge.railroading.track.TrackShape;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.ReversedPath;
import net.zagdrath.arcforge.railroading.track.geom.TrackPath;

// Building and breaking track in the world, through the same entry point as the place payload's handler.
//
// The curve tests share one layout: a north-south start node at (1, 2, 1) and an east-west node at (13, 2, 9). From
// the start going south to arrive travelling east, the legs are 8 and 12 from the anchors, 7.5 and 11.5 from the block
// edges the curve runs between, so it's a quarter circle of radius 7.5 ending at (9, 2, 9), with an extension of 4
// blocks, (9..12, 2, 9), into the target.
final class TrackPlacementGameTests {
    static final BlockPos START = new BlockPos(1, 2, 1);
    private static final BlockPos TARGET = new BlockPos(13, 2, 9);
    static final BlockPos CURVE_END = new BlockPos(9, 2, 9);
    // A quarter circle of radius 7.5 is 11.78 blocks long, so it costs 12 track; the extension's 4 blocks cost one each.
    static final int CURVE_COST = 12;
    private static final int CURVE_ITEMS = CURVE_COST + 4;
    private static final int STACK = 64;

    private TrackPlacementGameTests() {}

    // Both nodes hold the same connection, the items are taken, and the extension's blocks are placed.
    static void placeCurve(GameTestHelper helper) {
        ServerPlayer player = curveLayout(helper, GameType.SURVIVAL);
        TrackConnection connection = placeCurve(helper, player);
        helper.assertValueEqual(connection.cost(), CURVE_COST, Component.literal("cost"));
        TrackBlockEntity start = helper.getBlockEntity(START, TrackBlockEntity.class);
        TrackBlockEntity end = helper.getBlockEntity(CURVE_END, TrackBlockEntity.class);
        helper.assertValueEqual(start.connections(NodeEnd.FRONT), List.of(connection), Component.literal("start node's FRONT end"));
        helper.assertValueEqual(end.connections(NodeEnd.BACK), List.of(connection), Component.literal("curve end's BACK end"));
        helper.assertTrue(connection.isPrimary(helper.absolutePos(START)) != connection.isPrimary(helper.absolutePos(CURVE_END)),
                Component.literal("exactly one node is primary"));
        for (int x = 9; x <= 12; x++) {
            BlockState state = helper.getBlockState(new BlockPos(x, 2, 9));
            helper.assertTrue(state.is(ModBlocks.TRACK.get()) && state.getValue(TrackBlock.SHAPE) == TrackShape.EAST_WEST,
                    Component.literal("extension block at x " + x));
        }
        helper.assertValueEqual(TrackPlacement.countTrack(player.getInventory()), STACK - CURVE_ITEMS, Component.literal("track left"));
        helper.succeed();
    }

    // Tight, the layout's legs of 7.5 and 11.5 make a radius 6 curve from (1, 2, 2) to (8, 2, 9), with 1 straight block
    // out of the start and 5 into the target.
    static void placeTightCurve(GameTestHelper helper) {
        ServerPlayer player = curveLayout(helper, GameType.SURVIVAL);
        TrackPlacement.Plan plan = TrackPlacement.place(player, helper.absolutePos(START), Dir8.SOUTH, helper.absolutePos(TARGET), Dir8.EAST,
                CurveFit.Size.TIGHT);
        helper.assertTrue(plan instanceof TrackPlacement.Build build && build.connection() != null, Component.literal("expected a curve, got " + plan));
        TrackConnection connection = ((TrackPlacement.Build) plan).connection();
        helper.assertValueEqual(connection.a(), helper.absolutePos(new BlockPos(1, 2, 2)), Component.literal("curve start"));
        helper.assertValueEqual(connection.b(), helper.absolutePos(new BlockPos(8, 2, 9)), Component.literal("curve end"));
        for (BlockPos pos : List.of(new BlockPos(1, 2, 2))) {
            helper.assertValueEqual(helper.getBlockState(pos).getValue(TrackBlock.SHAPE), TrackShape.NORTH_SOUTH, Component.literal("start extension at " + pos));
        }
        for (int x = 8; x <= 12; x++) {
            helper.assertValueEqual(helper.getBlockState(new BlockPos(x, 2, 9)).getValue(TrackBlock.SHAPE), TrackShape.EAST_WEST,
                    Component.literal("end extension at x " + x));
        }
        helper.assertValueEqual(TrackPlacement.countTrack(player.getInventory()), STACK - 6 - connection.cost(), Component.literal("track left"));
        helper.succeed();
    }

    // Breaking a node removes its curve from the other node too, and drops the curve's cost plus the node itself.
    static void breakRefunds(GameTestHelper helper) {
        ServerPlayer player = curveLayout(helper, GameType.SURVIVAL);
        placeCurve(helper, player);
        player.gameMode.destroyBlock(helper.absolutePos(START));
        helper.assertBlockNotPresent(ModBlocks.TRACK.get(), START);
        helper.assertFalse(helper.getBlockEntity(CURVE_END, TrackBlockEntity.class).hasConnections(), Component.literal("the other node lost the curve"));
        helper.assertValueEqual(droppedTrack(helper), CURVE_COST + 1, Component.literal("track dropped"));
        helper.succeed();
    }

    // A player in creative mode gets nothing back.
    static void creativeBreak(GameTestHelper helper) {
        ServerPlayer player = curveLayout(helper, GameType.CREATIVE);
        placeCurve(helper, player);
        helper.assertValueEqual(TrackPlacement.countTrack(player.getInventory()), STACK, Component.literal("creative pays nothing"));
        player.gameMode.destroyBlock(helper.absolutePos(START));
        helper.assertFalse(helper.getBlockEntity(CURVE_END, TrackBlockEntity.class).hasConnections(), Component.literal("the other node lost the curve"));
        helper.assertValueEqual(droppedTrack(helper), 0, Component.literal("track dropped"));
        helper.succeed();
    }

    // Stone on the curve's centre line refuses the build, pointing at the stone, and changes nothing.
    static void obstructed(GameTestHelper helper) {
        ServerPlayer player = curveLayout(helper, GameType.SURVIVAL);
        BlockPos stone = new BlockPos(3, 2, 7);
        helper.setBlock(stone, Blocks.STONE);
        TrackPlacement.Plan plan = TrackPlacement.place(player, helper.absolutePos(START), Dir8.SOUTH, helper.absolutePos(TARGET), Dir8.EAST, CurveFit.Size.WIDE);
        helper.assertTrue(plan instanceof TrackPlacement.Refused refused && refused.invalid().reason() == CurveFit.Reason.OBSTRUCTED
                && helper.absolutePos(stone).equals(refused.at()), Component.literal("refused for the stone, got " + plan));
        helper.assertBlockNotPresent(ModBlocks.TRACK.get(), CURVE_END);
        helper.assertFalse(helper.getBlockEntity(START, TrackBlockEntity.class).hasConnections(), Component.literal("no connection"));
        helper.assertValueEqual(TrackPlacement.countTrack(player.getInventory()), STACK, Component.literal("nothing taken"));
        helper.succeed();
    }

    // In line with the start and level, the build is a run of 10 track blocks, phases following on from the start.
    static void straightRun(GameTestHelper helper) {
        floor(helper, 1, 1, 0, 10);
        helper.setBlock(new BlockPos(1, 2, 0), track(helper, new BlockPos(1, 2, 0), TrackShape.NORTH_SOUTH));
        ServerPlayer player = player(helper, GameType.SURVIVAL);
        TrackPlacement.Plan plan = TrackPlacement.place(player, helper.absolutePos(new BlockPos(1, 2, 0)), Dir8.SOUTH,
                helper.absolutePos(new BlockPos(1, 2, 10)), Dir8.SOUTH, CurveFit.Size.WIDE);
        helper.assertTrue(plan instanceof TrackPlacement.Build build && build.connection() == null && build.blocks().size() == 10,
                Component.literal("a straight run of 10, got " + plan));
        int phase = helper.getBlockState(new BlockPos(1, 2, 0)).getValue(TrackBlock.PHASE);
        for (int z = 1; z <= 10; z++) {
            BlockState state = helper.getBlockState(new BlockPos(1, 2, z));
            helper.assertTrue(state.is(ModBlocks.TRACK.get()), Component.literal("track at z " + z));
            phase = (phase + 1) % 3;
            helper.assertValueEqual(state.getValue(TrackBlock.PHASE), phase, Component.literal("phase at z " + z));
        }
        helper.assertValueEqual(TrackPlacement.countTrack(player.getInventory()), STACK - 10, Component.literal("track left"));
        helper.succeed();
    }

    // A connection comes back the same after the block entity is saved and loaded.
    static void connectionSaves(GameTestHelper helper) {
        ServerPlayer player = curveLayout(helper, GameType.SURVIVAL);
        TrackConnection connection = placeCurve(helper, player);
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(START);
        CompoundTag tag = helper.getBlockEntity(START, TrackBlockEntity.class).saveWithFullMetadata(level.registryAccess());
        BlockEntity loaded = BlockEntity.loadStatic(pos, level.getBlockState(pos), tag, level.registryAccess());
        helper.assertTrue(loaded instanceof TrackBlockEntity, Component.literal("loads as a track block entity"));
        TrackConnection copy = ((TrackBlockEntity) loaded).connections(NodeEnd.FRONT).getFirst();
        helper.assertValueEqual(copy, connection, Component.literal("connection"));
        helper.assertValueEqual(copy.bezier(), connection.bezier(), Component.literal("curve"));
        helper.assertValueEqual(copy.cost(), connection.cost(), Component.literal("cost"));
        helper.succeed();
    }

    // The path leaving a node end: the curve, followed from whichever node it's asked at, or the straight run.
    static void paths(GameTestHelper helper) {
        ServerPlayer player = curveLayout(helper, GameType.SURVIVAL);
        TrackConnection connection = placeCurve(helper, player);
        ServerLevel level = helper.getLevel();
        TrackPath fromStart = TrackPaths.at(level, helper.absolutePos(START), Dir8.SOUTH);
        helper.assertTrue(fromStart == connection, Component.literal("the start's FRONT end leads into the curve"));
        TrackPath fromEnd = TrackPaths.at(level, helper.absolutePos(CURVE_END), Dir8.WEST);
        helper.assertTrue(fromEnd instanceof ReversedPath, Component.literal("followed back from the curve's end"));
        helper.assertTrue(fromEnd.positionAt(0).distanceTo(TrackNodes.anchor(helper.absolutePos(CURVE_END))) < 1e-6,
                Component.literal("starts at the curve end's anchor"));
        TrackPath run = TrackPaths.at(level, helper.absolutePos(CURVE_END), Dir8.EAST);
        helper.assertTrue(run != null && Math.abs(run.length() - 4) < 1e-9, Component.literal("the run to the target is 4 blocks, got " + run));
        helper.assertTrue(TrackPaths.at(level, helper.absolutePos(START), Dir8.EAST) == null, Component.literal("no path across the track"));
        helper.succeed();
    }

    // Lays the curve layout: a stone floor, the two nodes, and a player with a stack of track.
    static ServerPlayer curveLayout(GameTestHelper helper, GameType gameType) {
        floor(helper, 0, 14, 0, 10);
        helper.setBlock(START, track(helper, START, TrackShape.NORTH_SOUTH));
        helper.setBlock(TARGET, track(helper, TARGET, TrackShape.EAST_WEST));
        return player(helper, gameType);
    }

    static TrackConnection placeCurve(GameTestHelper helper, ServerPlayer player) {
        TrackPlacement.Plan plan = TrackPlacement.place(player, helper.absolutePos(START), Dir8.SOUTH, helper.absolutePos(TARGET), Dir8.EAST, CurveFit.Size.WIDE);
        helper.assertTrue(plan instanceof TrackPlacement.Build build && build.connection() != null, Component.literal("expected a curve, got " + plan));
        return ((TrackPlacement.Build) plan).connection();
    }

    private static void floor(GameTestHelper helper, int x0, int x1, int z0, int z1) {
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                helper.setBlock(new BlockPos(x, 1, z), Blocks.STONE);
            }
        }
    }

    private static BlockState track(GameTestHelper helper, BlockPos pos, TrackShape shape) {
        return ModBlocks.TRACK.get().stateFor(helper.getLevel(), helper.absolutePos(pos), shape);
    }

    // A fake player: the game test helper's mock player is always in creative mode, so it would never pay.
    private static ServerPlayer player(GameTestHelper helper, GameType gameType) {
        ServerPlayer player = FakePlayerFactory.getMinecraft(helper.getLevel());
        player.setGameMode(gameType);
        // Within reach of the layout, which the server checks.
        player.setPos(helper.absoluteVec(new Vec3(2, 2, 2)));
        player.getInventory().clearContent();
        player.getInventory().setItem(0, new ItemStack(ModItems.TRACK.get(), STACK));
        return player;
    }

    // The track items lying around the layout.
    static int droppedTrack(GameTestHelper helper) {
        AABB area = AABB.encapsulatingFullBlocks(helper.absolutePos(new BlockPos(-2, 0, -2)), helper.absolutePos(new BlockPos(16, 6, 12)));
        List<ItemEntity> items = helper.getLevel().getEntitiesOfClass(ItemEntity.class, area, item -> item.getItem().is(ModItems.TRACK.get()));
        return items.stream().mapToInt(item -> item.getItem().getCount()).sum();
    }
}
