/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.terminal;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.stats.Stats;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.gameevent.GameEvent;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.TrackShape;

// A Liquid Loading Rack or a Liquid Unloading Station: used on straight track where the middle of a car is to stand, it
// puts up a whole spot of the terminal on the side of the track the player is on (TerminalPlacement).
public class TerminalItem extends Item {
    private final boolean rack;

    public TerminalItem(boolean rack, Item.Properties properties) {
        super(properties);
        this.rack = rack;
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        BlockPos pos = context.getClickedPos();
        Player player = context.getPlayer();
        TrackShape shape = TrackNodes.shapeAt(context.getLevel(), pos);
        if (player == null || shape == null) {
            return InteractionResult.PASS;
        }
        if (!(context.getLevel() instanceof ServerLevel level)) {
            return InteractionResult.SUCCESS;
        }
        if (!player.mayBuild() || !level.mayInteract(player, pos)) {
            return InteractionResult.FAIL;
        }
        if (shape.isDiagonal()) {
            player.sendOverlayMessage(Component.translatable(TerminalPlacement.PREFIX + "straight"));
            return InteractionResult.FAIL;
        }
        // Out from the track towards the player.
        double off = shape == TrackShape.NORTH_SOUTH ? player.getX() - (pos.getX() + 0.5) : player.getZ() - (pos.getZ() + 0.5);
        Direction out = shape == TrackShape.NORTH_SOUTH ? (off >= 0 ? Direction.EAST : Direction.WEST) : (off >= 0 ? Direction.SOUTH : Direction.NORTH);
        Component refused = TerminalPlacement.place(level, pos, out, rack);
        if (refused != null) {
            player.sendOverlayMessage(refused);
            return InteractionResult.FAIL;
        }
        level.playSound(null, pos, SoundEvents.ANVIL_PLACE, SoundSource.BLOCKS, 0.6F, 0.8F);
        level.gameEvent(player, GameEvent.BLOCK_PLACE, pos);
        context.getItemInHand().consume(1, player);
        player.awardStat(Stats.ITEM_USED.get(this));
        return InteractionResult.SUCCESS;
    }
}
