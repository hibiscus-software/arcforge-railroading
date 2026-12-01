/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.gametest;

import java.util.UUID;

import com.mojang.authlib.GameProfile;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.zagdrath.arcforge.railroading.registry.ModBlocks;
import net.zagdrath.arcforge.railroading.registry.ModItems;
import net.zagdrath.arcforge.railroading.track.TrackItem;
import net.zagdrath.arcforge.railroading.track.TrackPlacement;
import net.zagdrath.arcforge.railroading.track.TrackSelection;
import net.zagdrath.arcforge.railroading.track.TrackShape;
import net.zagdrath.arcforge.railroading.track.TrackTargeting;
import net.zagdrath.arcforge.railroading.track.client.TrackMesher;
import net.zagdrath.arcforge.railroading.track.client.TrackRenderGeometry;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// Choosing where track starts and ends: the selection on the item, the target the aim picks, and the ghost's pieces.
final class TrackSelectionGameTests {
    private TrackSelectionGameTests() {}

    // Using track on a track block selects it, leaving by the end the player looks towards; sneaking clears it.
    static void selectAndClear(GameTestHelper helper) {
        BlockPos node = new BlockPos(1, 2, 1);
        helper.setBlock(node.below(), Blocks.STONE);
        helper.setBlock(node, ModBlocks.TRACK.get().stateFor(helper.getLevel(), helper.absolutePos(node), TrackShape.NORTH_SOUTH));
        ServerPlayer player = player(helper);
        ItemStack stack = player.getMainHandItem();

        // Looking north (yaw 180): the node's north end.
        player.setYRot(180);
        use(helper, player, node);
        TrackSelection selection = TrackItem.selection(stack);
        helper.assertTrue(selection != null && selection.pos().equals(helper.absolutePos(node)) && selection.dir() == Dir8.NORTH,
                Component.literal("selected the north end, got " + selection));

        player.setShiftKeyDown(true);
        use(helper, player, node);
        helper.assertTrue(TrackItem.selection(stack) == null, Component.literal("sneaking cleared the selection"));
        player.setShiftKeyDown(false);

        // Looking south: the south end.
        player.setYRot(0);
        use(helper, player, node);
        helper.assertValueEqual(TrackItem.selection(stack).dir(), Dir8.SOUTH, Component.literal("selected end"));
        helper.succeed();
    }

    // An end that already has a curve can be selected again: another curve from it makes a junction.
    static void selectConnectedEnd(GameTestHelper helper) {
        for (int x = 0; x <= 10; x++) {
            for (int z = 0; z <= 10; z++) {
                helper.setBlock(new BlockPos(x, 1, z), Blocks.STONE);
            }
        }
        BlockPos node = new BlockPos(1, 2, 1);
        helper.setBlock(node, ModBlocks.TRACK.get().stateFor(helper.getLevel(), helper.absolutePos(node), TrackShape.NORTH_SOUTH));
        TrackPlacement.Plan plan = TrackPlacement.plan(helper.getLevel(), helper.absolutePos(node), Dir8.SOUTH, helper.absolutePos(new BlockPos(9, 2, 9)),
                Dir8.EAST, CurveFit.Size.WIDE, CurveFit.Limits.DEFAULT, 1.0);
        TrackPlacement.build(helper.getLevel(), null, (TrackPlacement.Build) plan);

        ServerPlayer player = player(helper);
        player.setYRot(0);
        use(helper, player, node);
        TrackSelection selection = TrackItem.selection(player.getMainHandItem());
        helper.assertTrue(selection != null && selection.dir() == Dir8.SOUTH, Component.literal("the connected end is selected, for a junction"));
        helper.succeed();
    }

    // The selection goes when its node is broken.
    static void clearedWhenBroken(GameTestHelper helper) {
        BlockPos node = new BlockPos(1, 2, 1);
        helper.setBlock(node.below(), Blocks.STONE);
        helper.setBlock(node, ModBlocks.TRACK.get().stateFor(helper.getLevel(), helper.absolutePos(node), TrackShape.NORTH_SOUTH));
        ServerPlayer player = player(helper);
        ItemStack stack = player.getMainHandItem();
        use(helper, player, node);
        helper.assertTrue(TrackItem.selection(stack) != null, Component.literal("selected"));
        helper.setBlock(node, Blocks.AIR);
        stack.inventoryTick(helper.getLevel(), player, EquipmentSlot.MAINHAND);
        helper.assertTrue(TrackItem.selection(stack) == null, Component.literal("cleared once the node is gone"));
        helper.succeed();
    }

    // Aiming at a node ends there, arriving along its shape into it; aiming at the ground ends on the block above,
    // arriving along the player's facing.
    static void target(GameTestHelper helper) {
        BlockPos start = new BlockPos(1, 2, 1), node = new BlockPos(9, 2, 9);
        helper.setBlock(start.below(), Blocks.STONE);
        helper.setBlock(node.below(), Blocks.STONE);
        helper.setBlock(start, ModBlocks.TRACK.get().stateFor(helper.getLevel(), helper.absolutePos(start), TrackShape.NORTH_SOUTH));
        helper.setBlock(node, ModBlocks.TRACK.get().stateFor(helper.getLevel(), helper.absolutePos(node), TrackShape.EAST_WEST));
        TrackSelection selection = new TrackSelection(helper.absolutePos(start), Dir8.SOUTH, helper.getLevel().dimension());

        TrackTargeting.Target atNode = TrackTargeting.target(helper.getLevel(), selection, hit(helper, node, Direction.UP), 0);
        helper.assertValueEqual(atNode, new TrackTargeting.Target(helper.absolutePos(node), Dir8.EAST), Component.literal("target at a node"));

        BlockPos ground = new BlockPos(5, 1, 9);
        helper.setBlock(ground, Blocks.STONE);
        TrackTargeting.Target onGround = TrackTargeting.target(helper.getLevel(), selection, hit(helper, ground, Direction.UP), 270);
        helper.assertValueEqual(onGround, new TrackTargeting.Target(helper.absolutePos(ground.above()), Dir8.EAST), Component.literal("target on the ground"));

        helper.assertTrue(TrackTargeting.target(helper.getLevel(), selection, hit(helper, start, Direction.UP), 0) == null,
                Component.literal("no target on the start itself"));
        helper.succeed();
    }

    // A ghost track block puts its ties where that block's model does, for every phase of both straight shapes.
    static void ghostBlockTies(GameTestHelper helper) {
        int[][] modelTies = {{10}, {6}, {2, 14}};
        for (TrackShape shape : new TrackShape[] {TrackShape.NORTH_SOUTH, TrackShape.EAST_WEST}) {
            for (int i = 0; i < 3; i++) {
                BlockPos pos = shape == TrackShape.NORTH_SOUTH ? new BlockPos(0, 0, i) : new BlockPos(-i, 0, 0);
                int phase = shape.phaseAt(pos);
                TrackMesher.Spec spec = TrackRenderGeometry.block(pos, shape);
                helper.assertValueEqual(spec.ties().count(), modelTies[phase].length, Component.literal(shape + " phase " + phase + " ties"));
                for (int k = 0; k < spec.ties().count(); k++) {
                    Vec3d tie = spec.path().positionAt(spec.ties().at(k));
                    // The model's +Z is south for north-south and west for east-west.
                    double modelZ = shape == TrackShape.NORTH_SOUTH ? (tie.z() - pos.getZ()) * 16 : (1 - (tie.x() - pos.getX())) * 16;
                    boolean matches = false;
                    for (int m : modelTies[phase]) {
                        matches |= Math.abs(modelZ - m) < 1e-6;
                    }
                    helper.assertTrue(matches, Component.literal(shape + " phase " + phase + " tie at model z " + modelZ));
                }
            }
        }
        helper.succeed();
    }

    // The click that follows a build (it reaches the server after the build) doesn't start a new selection on the track
    // it lands on. Its own fake player, as the others share one and this marks it as having just built.
    static void noSelectAfterBuild(GameTestHelper helper) {
        BlockPos node = new BlockPos(1, 2, 1);
        helper.setBlock(node.below(), Blocks.STONE);
        helper.setBlock(node, ModBlocks.TRACK.get().stateFor(helper.getLevel(), helper.absolutePos(node), TrackShape.NORTH_SOUTH));
        ServerPlayer player = FakePlayerFactory.get(helper.getLevel(), new GameProfile(UUID.randomUUID(), "track_builder"));
        player.setGameMode(GameType.SURVIVAL);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(ModItems.TRACK.get(), 8));
        TrackItem.built(player);
        use(helper, player, node);
        helper.assertTrue(TrackItem.selection(player.getMainHandItem()) == null, Component.literal("no new selection"));
        helper.assertValueEqual(player.getMainHandItem().getCount(), 8, Component.literal("nothing placed"));
        helper.succeed();
    }

    private static ServerPlayer player(GameTestHelper helper) {
        ServerPlayer player = FakePlayerFactory.getMinecraft(helper.getLevel());
        player.setGameMode(GameType.SURVIVAL);
        player.setShiftKeyDown(false);
        player.setXRot(0);
        player.setPos(helper.absoluteVec(new Vec3(2, 2, 2)));
        player.getInventory().clearContent();
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(ModItems.TRACK.get(), 64));
        return player;
    }

    private static void use(GameTestHelper helper, ServerPlayer player, BlockPos pos) {
        player.getMainHandItem().useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit(helper, pos, Direction.UP)));
    }

    private static BlockHitResult hit(GameTestHelper helper, BlockPos pos, Direction face) {
        BlockPos absolute = helper.absolutePos(pos);
        return new BlockHitResult(Vec3.atCenterOf(absolute).relative(face, 0.5), face, absolute, false);
    }
}
