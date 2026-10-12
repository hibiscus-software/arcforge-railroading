/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.zagdrath.arcforge.railroading.registry.ModItems;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// Removing curves: from both of their nodes, giving back the track they cost.
public final class TrackBreaking {
    private TrackBreaking() {}

    // Removes the connection from both nodes. With refund, its cost drops as track items at the curve's midpoint.
    public static void remove(ServerLevel level, TrackConnection connection, boolean refund) {
        for (BlockPos node : new BlockPos[] {connection.a(), connection.b()}) {
            TrackBlockEntity entity = TrackNodes.nodeAt(level, node);
            if (entity != null) {
                entity.removeConnection(connection);
            }
        }
        if (refund) {
            dropTrack(level, connection.midpoint(), connection.cost());
        }
    }

    // Drops count track items at a point, in full stacks.
    public static void dropTrack(ServerLevel level, Vec3d at, int count) {
        BlockPos pos = BlockPos.containing(at.x(), at.y(), at.z());
        int stackSize = ModItems.TRACK.get().getDefaultMaxStackSize();
        for (int left = count; left > 0; left -= stackSize) {
            Block.popResource(level, pos, new ItemStack(ModItems.TRACK.get(), Math.min(left, stackSize)));
        }
    }
}
