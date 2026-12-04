/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.network;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

// The mod's packets: building track from the ghost, breaking a curve by aiming at it, using track or a switch stand on
// one, the couple, switch and engine
// keys, using a stock's doors, chair and stores, moving the handles on a locomotive's control stand, and its horn and
// its bell.
public final class RailroadingNetwork {
    private static final String VERSION = "1";

    private RailroadingNetwork() {}

    public static void register(IEventBus modEventBus) {
        modEventBus.addListener(RailroadingNetwork::registerPayloads);
    }

    private static void registerPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(VERSION);
        registrar.playToServer(PlaceTrackPayload.TYPE, PlaceTrackPayload.STREAM_CODEC, PlaceTrackPayload::handle);
        registrar.playToServer(BreakConnectionPayload.TYPE, BreakConnectionPayload.STREAM_CODEC, BreakConnectionPayload::handle);
        registrar.playToServer(UseCurvePayload.TYPE, UseCurvePayload.STREAM_CODEC, UseCurvePayload::handle);
        registrar.playToServer(CouplePayload.TYPE, CouplePayload.STREAM_CODEC, CouplePayload::handle);
        registrar.playToServer(ThrowSwitchPayload.TYPE, ThrowSwitchPayload.STREAM_CODEC, ThrowSwitchPayload::handle);
        registrar.playToServer(EnginePayload.TYPE, EnginePayload.STREAM_CODEC, EnginePayload::handle);
        registrar.playToServer(StockUsePayload.TYPE, StockUsePayload.STREAM_CODEC, StockUsePayload::handle);
        registrar.playToServer(StockLeverPayload.TYPE, StockLeverPayload.STREAM_CODEC, StockLeverPayload::handle);
        registrar.playToServer(HornPayload.TYPE, HornPayload.STREAM_CODEC, HornPayload::handle);
        registrar.playToServer(BellPayload.TYPE, BellPayload.STREAM_CODEC, BellPayload::handle);
    }
}
