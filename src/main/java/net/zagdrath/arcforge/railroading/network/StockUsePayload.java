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
import net.minecraft.world.entity.Entity;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.stock.LocomotiveEntity;
import net.zagdrath.arcforge.railroading.stock.StockDefinition;
import net.zagdrath.arcforge.railroading.stock.StockEntity;

// Client to server: the player used a part of a stock they were looking at (StockTargets). The stock by its entity's
// id; the part is one of its doors, by its place in the definition, which opens or shuts; or CHAIR, the driver's chair,
// which they sit down in; or CARGO, its cargo, or one of its stores (see store), which they open. The stock checks
// they're near enough.
public record StockUsePayload(int stock, int part) implements CustomPacketPayload {
    public static final int CHAIR = -1, CARGO = -2;
    // The stores come after those, in Hold's order.
    private static final int STORES = -3;

    // The part that's one of a stock's stores.
    public static int store(StockDefinition.Hold hold) {
        return STORES - hold.ordinal();
    }
    public static final Type<StockUsePayload> TYPE = new Type<>(ArcforgeRailroading.id("stock_use"));
    public static final StreamCodec<ByteBuf, StockUsePayload> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, StockUsePayload::stock,
            ByteBufCodecs.INT, StockUsePayload::part,
            StockUsePayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    static void handle(StockUsePayload payload, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player) || player.isSpectator()) {
            return;
        }
        Entity entity = player.level().getEntity(payload.stock());
        if (payload.part() == CHAIR) {
            if (entity instanceof LocomotiveEntity locomotive) {
                locomotive.sit(player);
            }
        } else if (payload.part() == CARGO) {
            if (entity instanceof StockEntity stock) {
                stock.useCargo(player);
            }
        } else if (payload.part() <= STORES) {
            StockDefinition.Hold[] holds = StockDefinition.Hold.values();
            if (entity instanceof StockEntity stock && STORES - payload.part() < holds.length) {
                stock.useStore(player, holds[STORES - payload.part()]);
            }
        } else if (entity instanceof StockEntity stock) {
            stock.useDoor(player, payload.part());
        }
    }
}
