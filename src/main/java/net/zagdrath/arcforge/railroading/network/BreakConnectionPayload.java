/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.network;

import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.track.TrackBreaking;
import net.zagdrath.arcforge.railroading.track.TrackSelection;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;

// Client to server: the player left-clicked the curve they aim at, the one joining the end of the node at pos that
// leaves along dir to the end of the node at other leaving along otherDir (a junction's end can hold several). The
// server checks their aim reaches it again (TrackBreaking.breakByPlayer).
public record BreakConnectionPayload(BlockPos pos, Dir8 dir, BlockPos other, Dir8 otherDir) implements CustomPacketPayload {
    public static final Type<BreakConnectionPayload> TYPE = new Type<>(ArcforgeRailroading.id("break_connection"));
    public static final StreamCodec<ByteBuf, BreakConnectionPayload> STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC, BreakConnectionPayload::pos,
            TrackSelection.DIR8_STREAM_CODEC, BreakConnectionPayload::dir,
            BlockPos.STREAM_CODEC, BreakConnectionPayload::other,
            TrackSelection.DIR8_STREAM_CODEC, BreakConnectionPayload::otherDir,
            BreakConnectionPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    static void handle(BreakConnectionPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            TrackBreaking.breakByPlayer(player, payload.pos(), payload.dir(), payload.other(), payload.otherDir());
        }
    }
}
