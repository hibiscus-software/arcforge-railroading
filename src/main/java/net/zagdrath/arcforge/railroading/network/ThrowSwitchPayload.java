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

// Client to server: the player pressed the switch key in a locomotive's cab. The next switch ahead of their train is
// thrown (LocomotiveEntity.throwSwitch).
public record ThrowSwitchPayload() implements CustomPacketPayload {
    public static final Type<ThrowSwitchPayload> TYPE = new Type<>(ArcforgeRailroading.id("throw_switch"));
    public static final StreamCodec<ByteBuf, ThrowSwitchPayload> STREAM_CODEC = StreamCodec.unit(new ThrowSwitchPayload());

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    static void handle(ThrowSwitchPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && player.getVehicle() instanceof LocomotiveEntity locomotive) {
            locomotive.throwSwitch(player);
        }
    }
}
