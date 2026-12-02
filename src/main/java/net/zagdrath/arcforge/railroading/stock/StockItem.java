/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.stats.Stats;
import net.minecraft.util.Util;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.Vec3;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.registry.ModDataComponents;
import net.zagdrath.arcforge.railroading.registry.ModItems;
import net.zagdrath.arcforge.railroading.track.TrackNodes;

// Stock as an item: a locomotive or a piece of rolling stock, whichever its stock component names. Used on a track
// block it stands the stock there, its middle over the block and its front the way the player looks along the track.
public class StockItem extends Item {
    private static final String MESSAGE_PREFIX = "message." + ArcforgeRailroading.MODID + ".stock.";

    public StockItem(Item.Properties properties) {
        super(properties);
    }

    // The item for the stock named by key.
    public static ItemStack stack(ResourceKey<StockDefinition> key) {
        ItemStack stack = new ItemStack(ModItems.STOCK.get());
        stack.set(ModDataComponents.STOCK.get(), key);
        return stack;
    }

    public static @Nullable ResourceKey<StockDefinition> stock(ItemStack stack) {
        return stack.get(ModDataComponents.STOCK.get());
    }

    // Each stock has its own name, at stock.<namespace>.<name> in the language files.
    @Override
    public Component getName(ItemStack stack) {
        ResourceKey<StockDefinition> key = stock(stack);
        return key == null ? super.getName(stack) : Component.translatable(Util.makeDescriptionId("stock", key.identifier()));
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        BlockPos pos = context.getClickedPos();
        Player player = context.getPlayer();
        ItemStack stack = context.getItemInHand();
        ResourceKey<StockDefinition> key = stock(stack);
        if (player == null || key == null || TrackNodes.shapeAt(context.getLevel(), pos) == null) {
            return InteractionResult.PASS;
        }
        if (!(context.getLevel() instanceof ServerLevel level)) {
            return InteractionResult.SUCCESS;
        }
        if (!player.mayBuild() || !level.mayInteract(player, pos)) {
            return InteractionResult.FAIL;
        }
        StockPlacement.Plan plan = StockPlacement.plan(level, key, pos, TrackNodes.toVec3d(player.getLookAngle()));
        if (plan instanceof StockPlacement.Refused refused) {
            player.sendOverlayMessage(Component.translatable(MESSAGE_PREFIX + refused.reason().key()));
            return InteractionResult.FAIL;
        }
        Vec3 at = TrackNodes.toVec3(StockPlacement.place(level, (StockPlacement.Place) plan).pose().origin());
        level.playSound(null, at.x, at.y, at.z, SoundEvents.ANVIL_PLACE, SoundSource.NEUTRAL, 0.6F, 0.7F);
        level.gameEvent(player, GameEvent.ENTITY_PLACE, at);
        stack.consume(1, player);
        player.awardStat(Stats.ITEM_USED.get(this));
        return InteractionResult.SUCCESS;
    }
}
