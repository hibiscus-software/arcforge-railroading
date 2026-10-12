/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.zagdrath.arcforge.railroading.registry.ModBlockEntityTypes;
import net.zagdrath.arcforge.railroading.track.client.TrackBlockEntityRenderer;

// The client side of Arcforge: Railroading. Not loaded on a dedicated server.
@Mod(value = ArcforgeRailroading.MODID, dist = Dist.CLIENT)
public class ArcforgeRailroadingClient {
    public ArcforgeRailroadingClient(IEventBus modEventBus) {
        modEventBus.addListener(ArcforgeRailroadingClient::registerRenderers);
    }

    private static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(ModBlockEntityTypes.TRACK.get(), TrackBlockEntityRenderer::new);
    }
}
