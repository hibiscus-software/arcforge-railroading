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
import net.zagdrath.arcforge.railroading.stock.LocomotiveEntity;
import net.zagdrath.arcforge.railroading.track.client.RailroadingKeys;

// The keys a driver has beyond their movement keys, which the server reads for itself (LocomotiveEntity): the couple
// key, sent to the server each time it's pressed in a locomotive's cab.
public final class StockControls {
    private StockControls() {}

    public static void onClientTick(ClientTickEvent.Post event) {
        LocalPlayer player = Minecraft.getInstance().player;
        while (RailroadingKeys.COUPLE.consumeClick()) {
            if (player != null && player.getVehicle() instanceof LocomotiveEntity) {
                ClientPacketDistributor.sendToServer(new CouplePayload());
            }
        }
    }
}
