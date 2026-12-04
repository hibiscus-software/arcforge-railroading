/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.zagdrath.arcforge.railroading.network.BellPayload;
import net.zagdrath.arcforge.railroading.network.CouplePayload;
import net.zagdrath.arcforge.railroading.network.EnginePayload;
import net.zagdrath.arcforge.railroading.network.HornPayload;
import net.zagdrath.arcforge.railroading.network.ThrowSwitchPayload;
import net.zagdrath.arcforge.railroading.stock.LocomotiveEntity;
import net.zagdrath.arcforge.railroading.track.client.RailroadingKeys;

// The keys a player has for stock beyond their movement keys, which the server reads for itself (LocomotiveEntity):
// the couple key, sent to the server each time it's pressed, in a locomotive's cab or on foot; and the switch key, the
// engine key and the bell key, sent each time they're pressed in a locomotive's cab. And the horn, which sounds while
// it's held: by its key in a locomotive's cab, or by the use key on the horn's handle on a control stand
// (StockTargets). The server is told when the player begins to sound it and when they let go.
public final class StockControls {
    // The locomotive whose horn this player is sounding, by its entity's id; -1 when they aren't sounding one.
    private static int sounding = -1;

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
        while (RailroadingKeys.BELL.consumeClick()) {
            if (player != null && player.getVehicle() instanceof LocomotiveEntity locomotive) {
                ClientPacketDistributor.sendToServer(new BellPayload(locomotive.getId()));
            }
        }
        int wanted = player == null ? -1
                : player.getVehicle() instanceof LocomotiveEntity locomotive && RailroadingKeys.HORN.isDown() ? locomotive.getId() : StockTargets.horn();
        if (wanted != sounding) {
            if (sounding != -1 && player != null) {
                ClientPacketDistributor.sendToServer(new HornPayload(sounding, false));
            }
            if (wanted != -1) {
                ClientPacketDistributor.sendToServer(new HornPayload(wanted, true));
            }
            sounding = wanted;
        }
    }
}
