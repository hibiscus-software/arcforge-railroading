/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.network;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.stock.LocomotiveEntity;

// Client to server: the player pressed the bell key in a locomotive's cab, or used the bell's handle on its control
// stand (StockTargets). The locomotive by its entity's id. Its bell starts ringing, or stops, if they're its driver or
// near enough the handle (LocomotiveEntity.bell).
public record BellPayload(int stock) implements CustomPacketPayload {
    public static final Type<BellPayload> TYPE = new Type<>(ArcforgeRailroading.id("bell"));
    public static final StreamCodec<ByteBuf, BellPayload> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, BellPayload::stock,
            BellPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    static void handle(BellPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && player.level().getEntity(payload.stock()) instanceof LocomotiveEntity locomotive) {
            locomotive.bell(player);
        }
    }
}
