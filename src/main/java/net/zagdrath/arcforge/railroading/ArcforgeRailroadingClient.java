/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;
import net.zagdrath.arcforge.railroading.registry.ModBlockEntityTypes;
import net.zagdrath.arcforge.railroading.track.client.CurveBreaking;
import net.zagdrath.arcforge.railroading.track.client.CurveTargeting;
import net.zagdrath.arcforge.railroading.track.client.RailroadingKeys;
import net.zagdrath.arcforge.railroading.track.client.StandGhost;
import net.zagdrath.arcforge.railroading.track.client.SwitchStandRenderer;
import net.zagdrath.arcforge.railroading.track.client.TrackBlockEntityRenderer;
import net.zagdrath.arcforge.railroading.track.client.TrackGhost;

// The client side of Arcforge: Railroading. Not loaded on a dedicated server.
@Mod(value = ArcforgeRailroading.MODID, dist = Dist.CLIENT)
public class ArcforgeRailroadingClient {
    public ArcforgeRailroadingClient(IEventBus modEventBus, ModContainer container) {
        // The config screen, from the mod list.
        container.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);
        modEventBus.addListener(ArcforgeRailroadingClient::registerRenderers);
        modEventBus.addListener(RailroadingKeys::register);
        NeoForge.EVENT_BUS.addListener(TrackGhost::onSubmitGeometry);
        NeoForge.EVENT_BUS.addListener(StandGhost::onSubmitGeometry);
        NeoForge.EVENT_BUS.addListener(TrackGhost::onClientTick);
        NeoForge.EVENT_BUS.addListener(CurveTargeting::onClientTick);
        NeoForge.EVENT_BUS.addListener(CurveBreaking::onClientTick);
        NeoForge.EVENT_BUS.addListener(CurveTargeting::onSubmitGeometry);
        NeoForge.EVENT_BUS.addListener(CurveTargeting::onExtractBlockOutline);
        NeoForge.EVENT_BUS.addListener(CurveTargeting::onInteraction);
    }

    private static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(ModBlockEntityTypes.TRACK.get(), TrackBlockEntityRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntityTypes.SWITCH_STAND.get(), SwitchStandRenderer::new);
    }
}
