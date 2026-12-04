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

// Client to server: the player began to sound a locomotive's horn, or let go of it: with the horn key in its cab, or
// with the use key held on the horn's handle on its control stand (the client's StockControls). The locomotive by its
// entity's id. The locomotive checks they're its driver, or near enough the handle (LocomotiveEntity.horn).
public record HornPayload(int stock, boolean sound) implements CustomPacketPayload {
    public static final Type<HornPayload> TYPE = new Type<>(ArcforgeRailroading.id("horn"));
    public static final StreamCodec<ByteBuf, HornPayload> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, HornPayload::stock,
            ByteBufCodecs.BOOL, HornPayload::sound,
            HornPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    static void handle(HornPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && player.level().getEntity(payload.stock()) instanceof LocomotiveEntity locomotive) {
            locomotive.horn(player, payload.sound());
        }
    }
}
