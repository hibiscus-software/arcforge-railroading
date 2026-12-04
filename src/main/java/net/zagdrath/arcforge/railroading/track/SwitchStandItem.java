/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.zagdrath.arcforge.railroading.registry.ModDataComponents;

// The switch stand item. Used on a turnout's track (its node, or a block it covers) it selects that turnout's switch;
// then used on the ground beside its points, in line with them (SwitchStands), it places the stand there, which throws
// that switch. Sneaking clears the selection.
public class SwitchStandItem extends BlockItem {
    public SwitchStandItem(SwitchStandBlock block, Item.Properties properties) {
        super(block, properties);
    }

    public static @Nullable TrackSelection selection(ItemStack stack) {
        return stack.get(ModDataComponents.SWITCH_SELECTION.get());
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Level level = context.getLevel();
        Player player = context.getPlayer();
        ItemStack stack = context.getItemInHand();
        if (player == null) {
            return InteractionResult.FAIL;
        }
        TrackSelection selection = selection(stack);
        if (player.isSecondaryUseActive() && selection != null) {
            if (!level.isClientSide()) {
                stack.remove(ModDataComponents.SWITCH_SELECTION.get());
                player.sendOverlayMessage(TrackMessages.message("cleared"));
            }
            return InteractionResult.SUCCESS;
        }
        BlockPos clicked = context.getClickedPos();
        // On track: select the switch there.
        if (TrackNodes.shapeAt(level, clicked) != null) {
            TrackTurnouts.Turnout turnout = TrackTurnouts.clicked(level, clicked, TrackNodes.toVec3d(context.getClickLocation()));
            if (level.isClientSide()) {
                return turnout == null ? InteractionResult.FAIL : InteractionResult.SUCCESS;
            }
            if (turnout == null) {
                player.sendOverlayMessage(TrackMessages.message("stand.no_switch"));
                return InteractionResult.FAIL;
            }
            if (turnout.stand() != null && level.getBlockEntity(turnout.stand()) instanceof SwitchStandBlockEntity) {
                player.sendOverlayMessage(TrackMessages.message("stand.has_stand"));
                return InteractionResult.FAIL;
            }
            stack.set(ModDataComponents.SWITCH_SELECTION.get(), new TrackSelection(turnout.node(), turnout.dir(), level.dimension()));
            level.playSound(null, clicked, SoundEvents.STONE_BUTTON_CLICK_ON, SoundSource.BLOCKS, 0.6F, 1.4F);
            player.sendOverlayMessage(TrackMessages.message("stand.selected"));
            return InteractionResult.SUCCESS;
        }
        // On the ground: place the stand for the selected switch, if it's in line with its points.
        if (selection == null) {
            if (!level.isClientSide()) {
                player.sendOverlayMessage(TrackMessages.message("stand.first"));
            }
            return InteractionResult.FAIL;
        }
        TrackTurnouts.Turnout turnout = TrackTurnouts.at(level, selection.pos(), selection.dir());
        if (turnout == null) {
            if (!level.isClientSide()) {
                stack.remove(ModDataComponents.SWITCH_SELECTION.get());
                player.sendOverlayMessage(TrackMessages.message("stand.gone"));
            }
            return InteractionResult.FAIL;
        }
        BlockPos target = new BlockPlaceContext(context).getClickedPos();
        double out = SwitchStands.out(level, turnout, target);
        if (Double.isNaN(out)) {
            if (!level.isClientSide()) {
                player.sendOverlayMessage(TrackMessages.message("stand.line"));
            }
            return InteractionResult.FAIL;
        }
        InteractionResult placed = super.useOn(context);
        if (!level.isClientSide() && level.getBlockEntity(target) instanceof SwitchStandBlockEntity stand
                && TrackNodes.nodeAt(level, turnout.node()) instanceof TrackBlockEntity node) {
            stand.throwing(turnout.node(), turnout.dir(), out >= 0 ? 1 : -1);
            node.setStand(node.endFacing(turnout.dir()), target);
            stack.remove(ModDataComponents.SWITCH_SELECTION.get());
        }
        return placed;
    }

    // Whether a use of this stack at a curve the player aims at is the stand's (CurveTargeting), to select the switch
    // there, and not left to the block behind the curve: sneaking or not, as on a turnout's track block, but that
    // sneaking with a switch selected clears the selection.
    public static boolean usedOnCurve(ItemStack stack, boolean sneaking) {
        return stack.getItem() instanceof SwitchStandItem && !(sneaking && selection(stack) != null);
    }

    // Used on a curve the player aims at, along blocks from its first node (TrackJoints.useByPlayer): selects the
    // switch of the turnout there (TrackTurnouts.on), as using it on a turnout's track block does. A joint's turnout
    // has no block to click.
    public static boolean selectOnCurve(ServerPlayer player, ItemStack stack, TrackConnection curve, double along) {
        ServerLevel level = player.level();
        TrackTurnouts.Turnout turnout = TrackTurnouts.on(level, curve, along);
        if (turnout == null) {
            player.sendOverlayMessage(TrackMessages.message("stand.no_switch"));
            return false;
        }
        if (turnout.stand() != null && level.getBlockEntity(turnout.stand()) instanceof SwitchStandBlockEntity) {
            player.sendOverlayMessage(TrackMessages.message("stand.has_stand"));
            return false;
        }
        stack.set(ModDataComponents.SWITCH_SELECTION.get(), new TrackSelection(turnout.node(), turnout.dir(), level.dimension()));
        level.playSound(null, turnout.toe().x(), turnout.toe().y(), turnout.toe().z(), SoundEvents.STONE_BUTTON_CLICK_ON, SoundSource.BLOCKS, 0.6F, 1.4F);
        player.sendOverlayMessage(TrackMessages.message("stand.selected"));
        return true;
    }

    // A selection that can't be placed for any more goes: another dimension, or the switch gone.
    @Override
    public void inventoryTick(ItemStack stack, ServerLevel level, Entity owner, @Nullable EquipmentSlot slot) {
        super.inventoryTick(stack, level, owner, slot);
        TrackSelection selection = selection(stack);
        if (selection != null && (selection.dimension() != level.dimension()
                || level.isLoaded(selection.pos()) && TrackTurnouts.at(level, selection.pos(), selection.dir()) == null)) {
            stack.remove(ModDataComponents.SWITCH_SELECTION.get());
        }
    }
}
