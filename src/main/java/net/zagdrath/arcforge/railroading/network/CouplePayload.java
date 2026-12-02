/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.network;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.stock.LocomotiveEntity;

// Client to server: the player pressed the couple key. In a locomotive's cab, that works the coupler at the end of the
// locomotive they're looking towards (LocomotiveEntity.couple); anywhere else it does nothing.
public record CouplePayload() implements CustomPacketPayload {
    public static final Type<CouplePayload> TYPE = new Type<>(ArcforgeRailroading.id("couple"));
    public static final StreamCodec<ByteBuf, CouplePayload> STREAM_CODEC = StreamCodec.unit(new CouplePayload());

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    static void handle(CouplePayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && player.getVehicle() instanceof LocomotiveEntity locomotive) {
            locomotive.couple(player);
        }
    }
}
