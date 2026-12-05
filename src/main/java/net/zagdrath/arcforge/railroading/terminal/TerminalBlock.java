/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.terminal;

import java.util.Locale;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.fluids.FluidStack;
import net.zagdrath.arcforge.railroading.registry.ModBlockEntityTypes;
import net.zagdrath.arcforge.railroading.registry.ModItems;

// A block of the liquid terminal: where one of a spot's pieces is solid, as much of it as is in the block
// (TerminalLayout). Nothing of it is drawn as a block: its spot block draws the whole spot (TerminalRenderer). One of
// them, SPOT, is the spot block, which keeps the spot's state and works it.
//
// Breaking one takes away the part of the spot it's part of, the rack (where it's part of both) or the line, and gives
// back its item: the rest of that part's blocks go with it (TerminalPlacement.remove). Using one says what that part's
// header holds.
public class TerminalBlock extends BaseEntityBlock {
    public static final BooleanProperty SPOT = BooleanProperty.create("spot");

    public TerminalBlock(BlockBehaviour.Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(SPOT, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(SPOT);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return level.getBlockEntity(pos) instanceof TerminalBlockEntity entity ? entity.layout().shape(entity.fromSpot()) : Shapes.empty();
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.INVISIBLE;
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new TerminalBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> @Nullable BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (!state.getValue(SPOT)) {
            return null;
        }
        return createTickerHelper(type, ModBlockEntityTypes.TERMINAL.get(), level.isClientSide() ? TerminalBlockEntity::clientTick : TerminalBlockEntity::serverTick);
    }

    // Which part of its spot a block is: the rack, if it's part of that, or else the line.
    static boolean rackPart(TerminalBlockEntity entity) {
        TerminalLayout.Cell cell = entity.layout().cells().get(entity.fromSpot());
        int parts = cell == null ? 0 : cell.parts();
        return (parts & TerminalLayout.RACK_BIT) != 0 || parts == 0 && entity.layout().rack() && !entity.layout().unloading();
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!(level.getBlockEntity(pos) instanceof TerminalBlockEntity entity)) {
            return InteractionResult.PASS;
        }
        if (!(level instanceof ServerLevel)) {
            return InteractionResult.SUCCESS;
        }
        TerminalSpot spot = level.getBlockEntity(entity.spotPos()) instanceof TerminalBlockEntity home ? home.spot() : null;
        if (spot == null) {
            return InteractionResult.PASS;
        }
        boolean rack = rackPart(entity);
        FluidStack held = spot.header(rack).fluid();
        String part = rack ? "rack" : "line";
        Component what = held.isEmpty() ? Component.translatable(TerminalPlacement.PREFIX + "empty") : held.getHoverName();
        player.sendOverlayMessage(Component.translatable(TerminalPlacement.PREFIX + "holds." + part, what,
                String.format(Locale.ROOT, "%,d", held.getAmount()), String.format(Locale.ROOT, "%,d", TerminalSpot.CAPACITY)));
        return InteractionResult.SUCCESS;
    }

    // Broken by a player: its part of the spot goes, and the item for it is given back (to a player not in creative).
    // The block itself is taken away with the rest, unless the other part of the spot still has it.
    @Override
    public boolean onDestroyedByPlayer(BlockState state, Level level, BlockPos pos, Player player, ItemStack tool, boolean willHarvest, FluidState fluid) {
        if (!(level instanceof ServerLevel server) || !(level.getBlockEntity(pos) instanceof TerminalBlockEntity entity)) {
            return super.onDestroyedByPlayer(state, level, pos, player, tool, willHarvest, fluid);
        }
        boolean rack = rackPart(entity);
        if (!TerminalPlacement.remove(server, entity.spotPos(), rack)) {
            // Not part of any spot: just this block goes.
            return super.onDestroyedByPlayer(state, level, pos, player, tool, willHarvest, fluid);
        }
        if (!player.isCreative()) {
            Block.popResource(level, pos, new ItemStack(rack ? ModItems.LIQUID_LOADING_RACK.get() : ModItems.LIQUID_UNLOADING_STATION.get()));
        }
        return true;
    }

    @Override
    public ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state, boolean includeData, Player player) {
        return level.getBlockEntity(pos) instanceof TerminalBlockEntity entity && !rackPart(entity) ? new ItemStack(ModItems.LIQUID_UNLOADING_STATION.get())
                : new ItemStack(ModItems.LIQUID_LOADING_RACK.get());
    }
}
