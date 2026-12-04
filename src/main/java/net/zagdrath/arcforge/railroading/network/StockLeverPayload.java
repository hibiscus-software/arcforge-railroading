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
import net.zagdrath.arcforge.railroading.stock.StockDefinition;

// Client to server: the player turned the scroll wheel while looking at a handle on a locomotive's control stand
// (StockTargets). The locomotive by its entity's id; which control, by its number; and which way, 1 up a place or -1
// down. The locomotive checks they're near enough (LocomotiveEntity.lever). A horn's and a bell's handles aren't moved
// so: HornPayload, BellPayload.
public record StockLeverPayload(int stock, int control, int steps) implements CustomPacketPayload {
    public static final Type<StockLeverPayload> TYPE = new Type<>(ArcforgeRailroading.id("stock_lever"));
    public static final StreamCodec<ByteBuf, StockLeverPayload> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, StockLeverPayload::stock,
            ByteBufCodecs.VAR_INT, StockLeverPayload::control,
            ByteBufCodecs.INT, StockLeverPayload::steps,
            StockLeverPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    static void handle(StockLeverPayload payload, IPayloadContext context) {
        StockDefinition.Control[] controls = StockDefinition.Control.values();
        if (context.player() instanceof ServerPlayer player && !player.isSpectator() && payload.control() >= 0 && payload.control() < controls.length
                && player.level().getEntity(payload.stock()) instanceof LocomotiveEntity locomotive) {
            locomotive.lever(player, controls[payload.control()], Math.clamp(payload.steps(), -1, 1));
        }
    }
}
