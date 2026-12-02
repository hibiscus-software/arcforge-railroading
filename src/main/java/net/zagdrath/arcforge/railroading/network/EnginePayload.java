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

// Client to server: the player pressed the engine key in a locomotive's cab. Its engine is started, or stopped
// (LocomotiveEntity.ignition).
public record EnginePayload() implements CustomPacketPayload {
    public static final Type<EnginePayload> TYPE = new Type<>(ArcforgeRailroading.id("engine"));
    public static final StreamCodec<ByteBuf, EnginePayload> STREAM_CODEC = StreamCodec.unit(new EnginePayload());

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    static void handle(EnginePayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && player.getVehicle() instanceof LocomotiveEntity locomotive) {
            locomotive.ignition();
        }
    }
}
