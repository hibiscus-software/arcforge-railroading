/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.zagdrath.arcforge.railroading.registry.ModBlocks;
import net.zagdrath.arcforge.railroading.registry.ModItems;
import net.zagdrath.arcforge.railroading.track.geom.CurveHit;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// Removing curves: from both of their nodes, giving back the track they cost.
public final class TrackBreaking {
    // How far past their block reach the server lets a player's aim be from a curve they break, for lag.
    private static final double REACH_MARGIN = 1;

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

    // A player breaks a curve by aiming at it (BreakConnectionPayload): the curve joining the end of the node at pos
    // leaving along dir to the end of the node at other leaving along otherDir. The
    // server checks they may build there and that their own aim reaches the curve, then removes it, refunding its cost
    // unless they're in creative mode. Says whether it did.
    public static boolean breakByPlayer(ServerPlayer player, BlockPos pos, Dir8 dir, BlockPos other, Dir8 otherDir) {
        ServerLevel level = player.level();
        if (!level.isLoaded(pos) || !player.mayBuild() || !level.mayInteract(player, pos)) {
            return false;
        }
        TrackBlockEntity node = TrackNodes.nodeAt(level, pos);
        TrackConnection connection = node == null ? null
                : node.connections().stream().filter(c -> c.joins(pos, dir, other, otherDir)).findFirst().orElse(null);
        if (connection == null) {
            return false;
        }
        Vec3d eye = TrackNodes.toVec3d(player.getEyePosition());
        Vec3d look = TrackNodes.toVec3d(player.getViewVector(1.0F));
        double reach = player.blockInteractionRange() + REACH_MARGIN;
        double distance = CurveHit.raycast(connection, eye, look, reach, CurveHit.RADIUS);
        if (Double.isNaN(distance)) {
            return false;
        }
        remove(level, connection, !player.isCreative());
        Vec3d hit = eye.add(look.scale(distance));
        level.playSound(null, hit.x(), hit.y(), hit.z(), ModBlocks.TRACK.get().defaultBlockState().getSoundType().getBreakSound(),
                SoundSource.BLOCKS, 1.0F, 0.8F);
        return true;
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
