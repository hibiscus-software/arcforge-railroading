/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.zagdrath.arcforge.railroading.network.CouplePayload;
import net.zagdrath.arcforge.railroading.network.EnginePayload;
import net.zagdrath.arcforge.railroading.network.ThrowSwitchPayload;
import net.zagdrath.arcforge.railroading.stock.LocomotiveEntity;
import net.zagdrath.arcforge.railroading.track.client.RailroadingKeys;

// The keys a player has for stock beyond their movement keys, which the server reads for itself (LocomotiveEntity):
// the couple key, sent to the server each time it's pressed, in a locomotive's cab or on foot; and the switch key and
// the engine key, sent each time they're pressed in a locomotive's cab.
public final class StockControls {
    private StockControls() {}

    public static void onClientTick(ClientTickEvent.Post event) {
        LocalPlayer player = Minecraft.getInstance().player;
        while (RailroadingKeys.COUPLE.consumeClick()) {
            if (player != null) {
                ClientPacketDistributor.sendToServer(new CouplePayload());
            }
        }
        while (RailroadingKeys.THROW_SWITCH.consumeClick()) {
            if (player != null && player.getVehicle() instanceof LocomotiveEntity) {
                ClientPacketDistributor.sendToServer(new ThrowSwitchPayload());
            }
        }
        while (RailroadingKeys.ENGINE.consumeClick()) {
            if (player != null && player.getVehicle() instanceof LocomotiveEntity) {
                ClientPacketDistributor.sendToServer(new EnginePayload());
            }
        }
    }
}
