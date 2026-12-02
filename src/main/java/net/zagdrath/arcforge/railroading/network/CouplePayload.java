/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.network;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.stock.LocomotiveEntity;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.train.Trains;

// Client to server: the player pressed the couple key. In a locomotive's cab, that works the coupler at the end of the
// locomotive they're looking towards (LocomotiveEntity.couple); on foot, the coupler nearest them, if one is within
// reach, and they're told what it did. With no coupler in reach nothing is said: the key may be doing something else.
public record CouplePayload() implements CustomPacketPayload {
    public static final Type<CouplePayload> TYPE = new Type<>(ArcforgeRailroading.id("couple"));
    public static final StreamCodec<ByteBuf, CouplePayload> STREAM_CODEC = StreamCodec.unit(new CouplePayload());
    // How far from a player's eyes a coupler may be for them to work it on foot, in blocks.
    private static final double REACH = 4;

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    static void handle(CouplePayload payload, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player)) {
            return;
        }
        if (player.getVehicle() instanceof LocomotiveEntity locomotive) {
            locomotive.couple(player);
        } else if (!player.isPassenger() && !player.isSpectator()) {
            Trains.Coupling did = Trains.get(player.level()).workNear(player.level(), TrackNodes.toVec3d(player.getEyePosition()), REACH);
            if (did != Trains.Coupling.NOTHING) {
                player.sendOverlayMessage(Component.translatable(
                        "message." + ArcforgeRailroading.MODID + ".stock." + (did == Trains.Coupling.COUPLED ? "coupled" : "uncoupled")));
            }
        }
    }
}
