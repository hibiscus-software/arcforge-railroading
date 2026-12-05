/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.terminal;

import java.util.List;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.zagdrath.arcforge.railroading.registry.ModBlockEntityTypes;

// A spot marker: a post beside the track, two blocks high, with a lamp box whose lenses face along the track. It shows
// the nearest spot of the liquid terminal (within REACH blocks): stop (red) while that spot's arm or hose is out, so a
// train isn't to move, and clear (green) while both are put away. With no spot near, it's dark. FACING is the way out
// from the track, away from whoever put it down; SIGNAL is dark, stop or clear.
public class SpotMarkerBlock extends BaseEntityBlock {
    public static final EnumProperty<Direction> FACING = HorizontalDirectionalBlock.FACING;
    public static final int DARK = 0, STOP = 1, CLEAR = 2;
    public static final IntegerProperty SIGNAL = IntegerProperty.create("signal", 0, 2);
    private static final VoxelShape SHAPE = Block.box(5, 0, 5, 11, 24, 11);
    private static final int REACH = 24, LOOK_TICKS = 10;

    public SpotMarkerBlock(BlockBehaviour.Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH).setValue(SIGNAL, DARK));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, SIGNAL);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection());
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.INVISIBLE;
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new SpotMarkerBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> @Nullable BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide() ? null : createTickerHelper(type, ModBlockEntityTypes.SPOT_MARKER.get(), SpotMarkerBlock::tick);
    }

    // Every LOOK_TICKS ticks: what the nearest spot is doing.
    private static void tick(Level level, BlockPos pos, BlockState state, SpotMarkerBlockEntity marker) {
        if (!(level instanceof ServerLevel server) || (server.getGameTime() + pos.hashCode()) % LOOK_TICKS != 0) {
            return;
        }
        int signal = DARK;
        List<BlockPos> near = TerminalSpots.get(server).near(pos, REACH);
        if (!near.isEmpty() && server.isLoaded(near.getFirst()) && server.getBlockEntity(near.getFirst()) instanceof TerminalBlockEntity entity
                && entity.spot() != null) {
            signal = entity.spot().arm.busy() || entity.spot().hose.busy() ? STOP : CLEAR;
        }
        if (state.getValue(SIGNAL) != signal) {
            server.setBlock(pos, state.setValue(SIGNAL, signal), 3);
        }
    }
}
