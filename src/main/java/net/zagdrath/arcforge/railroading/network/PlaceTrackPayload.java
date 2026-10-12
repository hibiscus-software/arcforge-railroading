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
import net.zagdrath.arcforge.railroading.registry.ModItems;
import net.zagdrath.arcforge.railroading.track.TrackPlacement;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;

// Client to server: the player confirmed the track their ghost shows, from the selected start node end (leaving along
// startDir) to target (arriving travelling targetDir). The server plans it again from its own state (TrackPlacement).
public record PlaceTrackPayload(BlockPos start, Dir8 startDir, BlockPos target, Dir8 targetDir) implements CustomPacketPayload {
    public static final Type<PlaceTrackPayload> TYPE = new Type<>(ArcforgeRailroading.id("place_track"));
    private static final StreamCodec<ByteBuf, Dir8> DIR8 = ByteBufCodecs.VAR_INT.map(i -> Dir8.values()[Math.floorMod(i, 8)], Dir8::ordinal);
    public static final StreamCodec<ByteBuf, PlaceTrackPayload> STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC, PlaceTrackPayload::start,
            DIR8, PlaceTrackPayload::startDir,
            BlockPos.STREAM_CODEC, PlaceTrackPayload::target,
            DIR8, PlaceTrackPayload::targetDir,
            PlaceTrackPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    static void handle(PlaceTrackPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && isHoldingTrack(player)) {
            TrackPlacement.place(player, payload.start(), payload.startDir(), payload.target(), payload.targetDir());
        }
    }

    private static boolean isHoldingTrack(ServerPlayer player) {
        return player.getItemInHand(InteractionHand.MAIN_HAND).is(ModItems.TRACK.get())
                || player.getItemInHand(InteractionHand.OFF_HAND).is(ModItems.TRACK.get());
    }
}
