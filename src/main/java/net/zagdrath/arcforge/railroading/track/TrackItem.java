/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// The track item. Used on the ground it places one track block, its shape the player's facing snapped to 8 directions.
// Used on a track block it selects that node as the start of a curve, the end facing the way the player looks; used on
// a curve, a point on that curve, leaving the way the player looks (selectOnCurve). Then a ghost of the track follows
// their aim (TrackGhost), and using the item again builds what the ghost shows. Using it while sneaking clears the
// selection; so does going to another dimension, or the start being broken.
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

    // Whether a use of this stack at a curve the player aims at is the track's (CurveTargeting), to select a start on
    // the curve: with no start selected yet (with one, using it builds what the ghost shows), and not sneaking, which
    // lays a block of track.
    public static boolean usedOnCurve(ItemStack stack, boolean sneaking) {
        return stack.getItem() instanceof TrackItem && selection(stack) == null && !sneaking;
    }

    // Used on a curve the player aims at, along blocks from its first node (TrackJoints.useByPlayer): selects a start
    // on the curve, taken to somewhere tidy along it (TrackJoints.snap) and leaving the way the player looks, where a
    // joint will be made; or, aimed near a joint at the curve's end, that joint. Where no joint can be made, says why.
    public static boolean selectOnCurve(ServerPlayer player, ItemStack stack, TrackConnection curve, double along) {
        ServerLevel level = player.level();
        if (selection(stack) != null || player.isSecondaryUseActive()) {
            return false;
        }
        TrackJoints.Aim aim = TrackJoints.aim(level, curve, along);
        Vec3d way = curve.path().tangentAt(aim.along()), at = curve.path().positionAt(aim.along());
        boolean forward = way.x() * player.getLookAngle().x + way.z() * player.getLookAngle().z >= 0;
        TrackSelection selection;
        if (aim.joint() != null) {
            // The joint's end this curve is on heads along the curve from its first node, or back along it from its
            // second.
            Dir8 onto = curve.leavingDir(aim.joint());
            selection = new TrackSelection(aim.joint(), forward == aim.joint().equals(curve.a()) ? onto : onto.opposite(), level.dimension());
        } else {
            TrackJoints.CurvePoint point = TrackJoints.CurvePoint.of(curve, aim.along(), forward);
            switch (TrackJoints.split(level, point, List.of())) {
                case TrackJoints.Refusal refusal -> {
                    player.sendOverlayMessage(TrackMessages.refused(TrackPlacement.refused(refusal)));
                    return false;
                }
                case TrackJoints.Split split -> selection = new TrackSelection(split.joint(), split.facing(), level.dimension(), Optional.of(point));
            }
        }
        stack.set(ModDataComponents.TRACK_SELECTION.get(), selection);
        level.playSound(null, at.x(), at.y(), at.z(), SoundEvents.STONE_BUTTON_CLICK_ON, SoundSource.BLOCKS, 0.6F, 1.4F);
        player.sendOverlayMessage(TrackMessages.message("start"));
        return true;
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

    // A selection that can't be built from any more goes: another dimension, or the start node gone, or the curve a
    // start on a curve is on.
    @Override
    public void inventoryTick(ItemStack stack, ServerLevel level, Entity owner, @Nullable EquipmentSlot slot) {
        super.inventoryTick(stack, level, owner, slot);
        TrackSelection selection = selection(stack);
        if (selection != null && (selection.dimension() != level.dimension() || gone(level, selection))) {
            stack.remove(ModDataComponents.TRACK_SELECTION.get());
        }
    }

    private static boolean gone(ServerLevel level, TrackSelection selection) {
        if (selection.point().isPresent()) {
            TrackJoints.CurvePoint point = selection.point().get();
            return level.isLoaded(point.from()) && TrackJoints.curve(level, point, List.of()) == null;
        }
        return level.isLoaded(selection.pos()) && TrackNodes.shapeAt(level, selection.pos()) == null && !TrackNodes.isJoint(level, selection.pos());
    }
}
