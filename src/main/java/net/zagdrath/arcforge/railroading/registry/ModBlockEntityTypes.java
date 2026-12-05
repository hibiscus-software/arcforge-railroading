/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.registry;

import java.util.function.Supplier;

import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.terminal.SpotMarkerBlockEntity;
import net.zagdrath.arcforge.railroading.terminal.TerminalBlockEntity;
import net.zagdrath.arcforge.railroading.terminal.TerminalControllerBlockEntity;
import net.zagdrath.arcforge.railroading.track.SwitchStandBlockEntity;
import net.zagdrath.arcforge.railroading.track.TrackBlockEntity;

public final class ModBlockEntityTypes {
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITY_TYPES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE,
            ArcforgeRailroading.MODID);

    public static final Supplier<BlockEntityType<TrackBlockEntity>> TRACK = BLOCK_ENTITY_TYPES.register("track",
            () -> new BlockEntityType<>(TrackBlockEntity::new, ModBlocks.TRACK.get(), ModBlocks.TRACK_JOINT.get()));

    public static final Supplier<BlockEntityType<SwitchStandBlockEntity>> SWITCH_STAND = BLOCK_ENTITY_TYPES.register("switch_stand",
            () -> new BlockEntityType<>(SwitchStandBlockEntity::new, ModBlocks.SWITCH_STAND.get()));

    public static final Supplier<BlockEntityType<TerminalBlockEntity>> TERMINAL = BLOCK_ENTITY_TYPES.register("terminal",
            () -> new BlockEntityType<>(TerminalBlockEntity::new, ModBlocks.TERMINAL.get()));

    public static final Supplier<BlockEntityType<TerminalControllerBlockEntity>> TERMINAL_CONTROLLER = BLOCK_ENTITY_TYPES.register("terminal_controller",
            () -> new BlockEntityType<>(TerminalControllerBlockEntity::new, ModBlocks.TERMINAL_CONTROLLER.get()));

    public static final Supplier<BlockEntityType<SpotMarkerBlockEntity>> SPOT_MARKER = BLOCK_ENTITY_TYPES.register("spot_marker",
            () -> new BlockEntityType<>(SpotMarkerBlockEntity::new, ModBlocks.SPOT_MARKER.get()));

    private ModBlockEntityTypes() {}

    public static void register(IEventBus modEventBus) {
        BLOCK_ENTITY_TYPES.register(modEventBus);
    }
}
