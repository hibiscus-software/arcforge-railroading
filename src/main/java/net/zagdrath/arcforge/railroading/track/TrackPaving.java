/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// Paving: a block held in the offhand while building is laid under the new track, as in Create, filling the free space
// (air, water, plants) across the track's three-block width under its new blocks and its curve, following the curve's
// height. Nothing solid is replaced. Each block laid costs one of the held blocks. Since the paving is a floor, track can
// be laid over a gap that it fills.
public final class TrackPaving {
    // How often the footprint samples the centre line, in blocks, and how far to either side it reaches.
    private static final double STEP = 0.25;
    private static final int[] ACROSS = {-1, 0, 1};
    // From a point on the rails' bottom down into the block under the track.
    private static final double DOWN = TrackNodes.RAIL_BOTTOM + 0.5;

    private TrackPaving() {}

    // The block to lay and where.
    public record Paving(BlockState state, List<BlockPos> positions) {
        public Item item() {
            return state.getBlock().asItem();
        }
    }

    // The paving block a stack lays: a plain full block (no block entity, nothing that falls, not track), or null.
    public static @Nullable BlockState from(ItemStack stack) {
        if (!(stack.getItem() instanceof BlockItem blockItem)) {
            return null;
        }
        Block block = blockItem.getBlock();
        if (block instanceof EntityBlock || block instanceof FallingBlock || block instanceof TrackBlock) {
            return null;
        }
        BlockState state = block.defaultBlockState();
        return state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO) ? state : null;
    }

    // Whether the block under pos is free for paving to fill.
    public static boolean canPaveUnder(LevelReader level, BlockPos pos) {
        return level.getBlockState(pos.below()).canBeReplaced();
    }

    // Where paving goes for a build: under its blocks that are new track (not lines laid across existing track) and
    // under its curve, wherever the space is free. Never at the build's own track blocks.
    public static List<BlockPos> footprint(LevelReader level, List<TrackPlacement.NewBlock> blocks, CurveFit.@Nullable Curve curve,
            Set<BlockPos> track) {
        Set<BlockPos> found = new LinkedHashSet<>();
        for (TrackPlacement.NewBlock block : blocks) {
            if (TrackNodes.shapeAt(level, block.pos()) != null) {
                continue;
            }
            Vec3d dir = block.shape().positive().unit();
            Vec3d centre = TrackNodes.anchor(block.pos());
            // To just short of the block's edges along the track, so the next block's paving is its own.
            double reach = (block.shape().isDiagonal() ? Math.sqrt(2) / 2 : 0.5) - 0.01;
            for (double s = -reach; s <= reach; s += STEP) {
                across(found, centre.offsetXZ(dir, s), dir);
            }
            across(found, centre.offsetXZ(dir, reach), dir);
        }
        if (curve != null) {
            double length = curve.path().length();
            for (double s = 0; s <= length; s += STEP) {
                across(found, curve.path().positionAt(s), curve.path().tangentAt(s));
            }
        }
        List<BlockPos> free = new ArrayList<>();
        for (BlockPos pos : found) {
            if (!track.contains(pos) && level.getBlockState(pos).canBeReplaced()) {
                free.add(pos);
            }
        }
        return free;
    }

    // The blocks under a point on the centre line and a block to either side of it, across the track.
    private static void across(Set<BlockPos> found, Vec3d p, Vec3d tangent) {
        Vec3d side = new Vec3d(-tangent.z(), 0, tangent.x()).normalize();
        for (int k : ACROSS) {
            found.add(BlockPos.containing(p.x() + side.x() * k, p.y() - DOWN, p.z() + side.z() * k));
        }
    }

    public static int count(Inventory inventory, Item item) {
        int count = 0;
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack stack = inventory.getItem(i);
            if (stack.is(item)) {
                count += stack.getCount();
            }
        }
        return count;
    }

    public static void take(Inventory inventory, Item item, int count) {
        for (int i = 0; i < inventory.getContainerSize() && count > 0; i++) {
            ItemStack stack = inventory.getItem(i);
            if (stack.is(item)) {
                int taken = Math.min(count, stack.getCount());
                stack.shrink(taken);
                count -= taken;
            }
        }
        inventory.setChanged();
    }
}
