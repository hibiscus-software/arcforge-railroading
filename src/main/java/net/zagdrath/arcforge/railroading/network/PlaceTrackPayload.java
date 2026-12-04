/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.network;

import java.util.Optional;

import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.registry.ModDataComponents;
import net.zagdrath.arcforge.railroading.registry.ModItems;
import net.zagdrath.arcforge.railroading.track.TrackPlacement;
import net.zagdrath.arcforge.railroading.track.TrackItem;
import net.zagdrath.arcforge.railroading.track.TrackJoints;
import net.zagdrath.arcforge.railroading.track.TrackSelection;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;

// Client to server: the player confirmed the track their ghost shows, from the selected start node end (leaving along
// startDir) to target (arriving travelling targetDir), with a curve of the size it shows. Either end may be a point on
// a curve instead (startPoint, targetPoint), where a joint is to be made. The server plans it again from its own state
// (TrackPlacement).
public record PlaceTrackPayload(BlockPos start, Dir8 startDir, Optional<TrackJoints.CurvePoint> startPoint, BlockPos target, Dir8 targetDir,
        Optional<TrackJoints.CurvePoint> targetPoint, CurveFit.Size size) implements CustomPacketPayload {
    private static final StreamCodec<ByteBuf, CurveFit.Size> SIZE = ByteBufCodecs.BOOL.map(wide -> wide ? CurveFit.Size.WIDE : CurveFit.Size.TIGHT,
            size -> size == CurveFit.Size.WIDE);
    public static final Type<PlaceTrackPayload> TYPE = new Type<>(ArcforgeRailroading.id("place_track"));
    public static final StreamCodec<ByteBuf, PlaceTrackPayload> STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC, PlaceTrackPayload::start,
            TrackSelection.DIR8_STREAM_CODEC, PlaceTrackPayload::startDir,
            ByteBufCodecs.optional(TrackSelection.POINT_STREAM_CODEC), PlaceTrackPayload::startPoint,
            BlockPos.STREAM_CODEC, PlaceTrackPayload::target,
            TrackSelection.DIR8_STREAM_CODEC, PlaceTrackPayload::targetDir,
            ByteBufCodecs.optional(TrackSelection.POINT_STREAM_CODEC), PlaceTrackPayload::targetPoint,
            SIZE, PlaceTrackPayload::size,
            PlaceTrackPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    // Builds, then clears the selection on the track in hand.
    static void handle(PlaceTrackPayload payload, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player)) {
            return;
        }
        ItemStack held = heldTrack(player);
        if (held.isEmpty()) {
            return;
        }
        TrackPlacement.End start = payload.startPoint().map(TrackPlacement.End::on).orElseGet(() -> TrackPlacement.End.node(payload.start(), payload.startDir()));
        TrackPlacement.End target = payload.targetPoint().map(TrackPlacement.End::on)
                .orElseGet(() -> TrackPlacement.End.node(payload.target(), payload.targetDir()));
        TrackPlacement.Plan plan = TrackPlacement.place(player, start, target, payload.size());
        if (plan instanceof TrackPlacement.Build) {
            held.remove(ModDataComponents.TRACK_SELECTION.get());
            TrackItem.built(player);
        }
    }

    // The track stack in the player's hand, main hand first; empty when they hold none.
    private static ItemStack heldTrack(ServerPlayer player) {
        for (InteractionHand hand : InteractionHand.values()) {
            ItemStack stack = player.getItemInHand(hand);
            if (stack.is(ModItems.TRACK.get())) {
                return stack;
            }
        }
        return ItemStack.EMPTY;
    }
}
