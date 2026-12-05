/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.registry;

import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.terminal.SpotMarkerBlock;
import net.zagdrath.arcforge.railroading.terminal.TerminalBlock;
import net.zagdrath.arcforge.railroading.terminal.TerminalControllerBlock;
import net.zagdrath.arcforge.railroading.track.SwitchStandBlock;
import net.zagdrath.arcforge.railroading.track.TrackBlock;
import net.zagdrath.arcforge.railroading.track.TrackJointBlock;

public final class ModBlocks {
    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(ArcforgeRailroading.MODID);

    // As easy to break as a vanilla rail. Pistons can't move it: a curve's nodes would lose their connection.
    public static final DeferredBlock<TrackBlock> TRACK = BLOCKS.registerBlock("track", TrackBlock::new,
            p -> p.mapColor(MapColor.WOOD).strength(0.7F).sound(SoundType.METAL).noOcclusion().pushReaction(PushReaction.IMMOVEABLE));

    // Iron, like an anvil to break; it throws a switch, so pistons can't move it either.
    public static final DeferredBlock<SwitchStandBlock> SWITCH_STAND = BLOCKS.registerBlock("switch_stand", SwitchStandBlock::new,
            p -> p.mapColor(MapColor.METAL).strength(1.5F).sound(SoundType.METAL).noOcclusion().pushReaction(PushReaction.IMMOVEABLE));

    // A point on a curve where other curves leave it: nothing to see, walk into, break or carry, and no item. Its curves
    // hold it there, so nothing moves it or blows it up.
    public static final DeferredBlock<TrackJointBlock> TRACK_JOINT = BLOCKS.registerBlock("track_joint", TrackJointBlock::new,
            p -> p.mapColor(MapColor.NONE).strength(-1.0F, 3600000.0F).noCollision().noOcclusion().noLootTable().pushReaction(PushReaction.IMMOVEABLE));

    // A block of the liquid terminal, where its pieces are solid: as hard to break as iron, and the whole spot's part
    // goes with it; no item of its own (TerminalItem puts the spot up), and nothing moves it or blows it up.
    public static final DeferredBlock<TerminalBlock> TERMINAL = BLOCKS.registerBlock("terminal", TerminalBlock::new,
            p -> p.mapColor(MapColor.METAL).strength(3.0F, 3600000.0F).sound(SoundType.METAL).noOcclusion().dynamicShape().noLootTable()
                    .pushReaction(PushReaction.IMMOVEABLE));

    // The terminal's controller and its spot marker: iron cabinets and posts.
    public static final DeferredBlock<TerminalControllerBlock> TERMINAL_CONTROLLER = BLOCKS.registerBlock("terminal_controller", TerminalControllerBlock::new,
            p -> p.mapColor(MapColor.METAL).strength(2.0F, 6.0F).sound(SoundType.METAL).noOcclusion().requiresCorrectToolForDrops());
    public static final DeferredBlock<SpotMarkerBlock> SPOT_MARKER = BLOCKS.registerBlock("spot_marker", SpotMarkerBlock::new,
            p -> p.mapColor(MapColor.METAL).strength(1.5F, 6.0F).sound(SoundType.METAL).noOcclusion());

    private ModBlocks() {}

    public static void register(IEventBus modEventBus) {
        BLOCKS.register(modEventBus);
    }
}
