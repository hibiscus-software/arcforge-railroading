/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.zagdrath.arcforge.railroading.registry.ModDataComponents;
import net.zagdrath.arcforge.railroading.track.client.TrackGhost;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;

// The track item. Used on the ground it places one track block, its shape the player's facing snapped to 8 directions.
// Used on a track block it selects that node as the start of a curve, the end facing the way the player looks; then a
// ghost of the track follows their aim (TrackGhost), and using the item again builds what the ghost shows. Using it
// while sneaking clears the selection; so does going to another dimension, or the start node being broken.
public class TrackItem extends BlockItem {
    public TrackItem(TrackBlock block, Item.Properties properties) {
        super(block, properties);
    }

    public static @Nullable TrackSelection selection(ItemStack stack) {
        return stack.get(ModDataComponents.TRACK_SELECTION.get());
    }

    // When each player last built from a selection (server side, by game time). The client sends what to build
    // (PlaceTrackPayload) while it handles the click, so that arrives first; the click itself comes after, finds the
    // selection gone and, aiming at track, would select it as a new start (or, on the ground, place a block).
    private static final Map<UUID, Long> builtAt = new HashMap<>();
    // How long after a build its click is ignored, in ticks.
    private static final int BUILT_GRACE = 5;

    public static void built(ServerPlayer player) {
        builtAt.put(player.getUUID(), player.level().getGameTime());
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Player player = context.getPlayer();
        if (player == null) {
            return super.useOn(context);
        }
        Long built = context.getLevel().isClientSide() ? null : builtAt.get(player.getUUID());
        if (built != null && Math.abs(context.getLevel().getGameTime() - built) <= BUILT_GRACE) {
            return InteractionResult.SUCCESS;
        }
        ItemStack stack = context.getItemInHand();
        TrackSelection selection = selection(stack);
        if (selection != null) {
            return player.isSecondaryUseActive() ? clear(context.getLevel(), player, stack) : confirm(context.getLevel());
        }
        BlockPos pos = context.getClickedPos();
        if (!player.isSecondaryUseActive() && TrackNodes.shapeAt(context.getLevel(), pos) != null) {
            return select(context.getLevel(), player, stack, pos);
        }
        return super.useOn(context);
    }

    // Using it at the air (or beyond reach) with a start selected builds or clears too: the ghost reaches further than
    // the player's hand.
    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (selection(stack) == null) {
            return super.use(level, player, hand);
        }
        return player.isSecondaryUseActive() ? clear(level, player, stack) : confirm(level);
    }

    // Selects the node at pos, leaving by its end facing the way the player looks.
    private static InteractionResult select(Level level, Player player, ItemStack stack, BlockPos pos) {
        if (level.isClientSide() || !(TrackNodes.nodeAt(level, pos) instanceof TrackBlockEntity node)) {
            return InteractionResult.SUCCESS;
        }
        if (TrackNodes.isCrossing(level, pos)) {
            player.sendOverlayMessage(TrackMessages.message("crossing"));
            return InteractionResult.FAIL;
        }
        Dir8 positive = node.shape().positive();
        var look = player.getLookAngle();
        Dir8 dir = positive.unit().x() * look.x + positive.unit().z() * look.z >= 0 ? positive : positive.opposite();
        stack.set(ModDataComponents.TRACK_SELECTION.get(), new TrackSelection(pos, dir, level.dimension()));
        level.playSound(null, pos, SoundEvents.STONE_BUTTON_CLICK_ON, SoundSource.BLOCKS, 0.6F, 1.4F);
        player.sendOverlayMessage(TrackMessages.message("start"));
        return InteractionResult.SUCCESS;
    }

    private static InteractionResult clear(Level level, Player player, ItemStack stack) {
        if (!level.isClientSide()) {
            stack.remove(ModDataComponents.TRACK_SELECTION.get());
            player.sendOverlayMessage(TrackMessages.message("cleared"));
        }
        return InteractionResult.SUCCESS;
    }

    // The client sends what its ghost shows, if the ghost is valid (PlaceTrackPayload); the server builds from that.
    private static InteractionResult confirm(Level level) {
        if (level.isClientSide()) {
            TrackGhost.confirm();
        }
        return InteractionResult.SUCCESS;
    }

    // A selection that can't be built from any more goes: another dimension, or the start node gone.
    @Override
    public void inventoryTick(ItemStack stack, ServerLevel level, Entity owner, @Nullable EquipmentSlot slot) {
        super.inventoryTick(stack, level, owner, slot);
        TrackSelection selection = selection(stack);
        if (selection != null && (selection.dimension() != level.dimension()
                || level.isLoaded(selection.pos()) && TrackNodes.shapeAt(level, selection.pos()) == null)) {
            stack.remove(ModDataComponents.TRACK_SELECTION.get());
        }
    }
}
