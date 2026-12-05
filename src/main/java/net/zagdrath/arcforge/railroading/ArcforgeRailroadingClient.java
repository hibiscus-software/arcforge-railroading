/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading;

import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.AddClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;
import net.zagdrath.arcforge.railroading.registry.ModBlockEntityTypes;
import net.zagdrath.arcforge.railroading.registry.ModEntityTypes;
import net.zagdrath.arcforge.railroading.registry.ModMenuTypes;
import net.zagdrath.arcforge.railroading.stock.client.StockCargoScreen;
import net.zagdrath.arcforge.railroading.stock.client.StockStoreScreen;
import net.zagdrath.arcforge.railroading.stock.client.StockCollider;
import net.zagdrath.arcforge.railroading.stock.client.StockControls;
import net.zagdrath.arcforge.railroading.stock.client.StockCamera;
import net.zagdrath.arcforge.railroading.stock.client.StockEffects;
import net.zagdrath.arcforge.railroading.stock.client.StockHud;
import net.zagdrath.arcforge.railroading.stock.client.StockModels;
import net.zagdrath.arcforge.railroading.stock.client.StockRenderer;
import net.zagdrath.arcforge.railroading.stock.client.StockTargets;
import net.zagdrath.arcforge.railroading.terminal.client.TerminalControllerScreen;
import net.zagdrath.arcforge.railroading.terminal.client.TerminalPartRenderer;
import net.zagdrath.arcforge.railroading.terminal.client.TerminalRenderer;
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
        modEventBus.addListener(ArcforgeRailroadingClient::registerScreens);
        modEventBus.addListener(StockEffects::registerParticles);
        modEventBus.addListener(RailroadingKeys::register);
        modEventBus.addListener(ArcforgeRailroadingClient::addReloadListeners);
        modEventBus.addListener(StockHud::register);
        NeoForge.EVENT_BUS.addListener(TrackGhost::onSubmitGeometry);
        NeoForge.EVENT_BUS.addListener(StandGhost::onSubmitGeometry);
        NeoForge.EVENT_BUS.addListener(TrackGhost::onClientTick);
        NeoForge.EVENT_BUS.addListener(CurveTargeting::onClientTick);
        NeoForge.EVENT_BUS.addListener(CurveBreaking::onClientTick);
        NeoForge.EVENT_BUS.addListener(StockControls::onClientTick);
        NeoForge.EVENT_BUS.addListener(StockEffects::onClientTick);
        NeoForge.EVENT_BUS.addListener(StockEffects::onRenderFrame);
        NeoForge.EVENT_BUS.addListener(StockCollider::onClientTick);
        NeoForge.EVENT_BUS.addListener(StockTargets::onClientTick);
        NeoForge.EVENT_BUS.addListener(StockTargets::onInteraction);
        if (StockCamera.ready()) {
            ArcforgeRailroading.LOGGER.debug("The view from outside a driven locomotive is about its middle");
        }
        NeoForge.EVENT_BUS.addListener(StockCamera::onScroll);
        NeoForge.EVENT_BUS.addListener(StockCamera::onDistance);
        NeoForge.EVENT_BUS.addListener(StockTargets::onScroll);
        NeoForge.EVENT_BUS.addListener(CurveTargeting::onSubmitGeometry);
        NeoForge.EVENT_BUS.addListener(CurveTargeting::onExtractBlockOutline);
        NeoForge.EVENT_BUS.addListener(CurveTargeting::onInteraction);
    }

    private static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(ModBlockEntityTypes.TRACK.get(), TrackBlockEntityRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntityTypes.SWITCH_STAND.get(), SwitchStandRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntityTypes.TERMINAL.get(), TerminalRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntityTypes.TERMINAL_CONTROLLER.get(), TerminalPartRenderer::controller);
        event.registerBlockEntityRenderer(ModBlockEntityTypes.SPOT_MARKER.get(), TerminalPartRenderer::marker);
        event.registerEntityRenderer(ModEntityTypes.LOCOMOTIVE.get(), StockRenderer::new);
        event.registerEntityRenderer(ModEntityTypes.ROLLING_STOCK.get(), StockRenderer::new);
    }

    private static void registerScreens(RegisterMenuScreensEvent event) {
        event.register(ModMenuTypes.STOCK_STORE.get(), StockStoreScreen::new);
        event.register(ModMenuTypes.STOCK_CARGO.get(), StockCargoScreen::new);
        event.register(ModMenuTypes.TERMINAL_CONTROLLER.get(), TerminalControllerScreen::new);
    }

    // Stock models are read from the resource packs as they're needed, so they're dropped when the packs reload.
    private static void addReloadListeners(AddClientReloadListenersEvent event) {
        event.addListener(ArcforgeRailroading.id("stock_models"), (ResourceManagerReloadListener) manager -> StockModels.clear());
    }
}
