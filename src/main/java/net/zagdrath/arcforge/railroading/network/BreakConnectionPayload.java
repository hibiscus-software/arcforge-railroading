/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.network;

import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.track.NodeEnd;
import net.zagdrath.arcforge.railroading.track.TrackBreaking;

// Client to server: the player left-clicked the curve they aim at, the one on this end of the node at pos. The server
// checks their aim reaches it again (TrackBreaking.breakByPlayer).
public record BreakConnectionPayload(BlockPos pos, NodeEnd end) implements CustomPacketPayload {
    public static final Type<BreakConnectionPayload> TYPE = new Type<>(ArcforgeRailroading.id("break_connection"));
    private static final StreamCodec<ByteBuf, NodeEnd> END = ByteBufCodecs.BOOL.map(back -> back ? NodeEnd.BACK : NodeEnd.FRONT, end -> end == NodeEnd.BACK);
    public static final StreamCodec<ByteBuf, BreakConnectionPayload> STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC, BreakConnectionPayload::pos,
            END, BreakConnectionPayload::end,
            BreakConnectionPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    static void handle(BreakConnectionPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            TrackBreaking.breakByPlayer(player, payload.pos(), payload.end());
        }
    }
}
