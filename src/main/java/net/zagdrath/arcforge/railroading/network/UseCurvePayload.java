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
import net.minecraft.world.InteractionHand;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.track.TrackJoints;
import net.zagdrath.arcforge.railroading.track.TrackSelection;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;

// Client to server: the player used what's in a hand (the main hand, or the other) on the curve they aim at, the one
// joining the end of the node at pos that leaves along dir to the end of the node at other leaving along otherDir.
// Track selects a start on the curve, a switch stand the switch there. The server checks their aim reaches the curve
// again, and works out where along it they aim itself (TrackJoints.useByPlayer).
public record UseCurvePayload(boolean mainHand, BlockPos pos, Dir8 dir, BlockPos other, Dir8 otherDir) implements CustomPacketPayload {
    public static final Type<UseCurvePayload> TYPE = new Type<>(ArcforgeRailroading.id("use_curve"));
    public static final StreamCodec<ByteBuf, UseCurvePayload> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.BOOL, UseCurvePayload::mainHand,
            BlockPos.STREAM_CODEC, UseCurvePayload::pos,
            TrackSelection.DIR8_STREAM_CODEC, UseCurvePayload::dir,
            BlockPos.STREAM_CODEC, UseCurvePayload::other,
            TrackSelection.DIR8_STREAM_CODEC, UseCurvePayload::otherDir,
            UseCurvePayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    static void handle(UseCurvePayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            TrackJoints.useByPlayer(player, payload.mainHand() ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND, payload.pos(), payload.dir(),
                    payload.other(), payload.otherDir());
        }
    }
}
