/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.zagdrath.arcforge.railroading.track.graph.TrackGraphs;

// A joint: a point on a curve where other curves leave it or join it (TrackJoints). It's a node as a track block is, in
// the block the point lies in, with a TrackBlockEntity holding the curves that end there: the two halves of the curve
// it was made on, one at each of its ends, and the curves built from it. But it's no track block: there's no straight
// track in it, nothing follows a line through it, and its curves end at the point itself, not at the block's edge.
// Its shape only names its two ends (the nearest of the eight directions to the way the curve ran there), so that its
// curves, switches and stands are kept by end as a track block's are; a structure turns it as it turns a track block's.
//
// There's nothing to it but its curves: no model, no outline and nothing to walk into, so a player aims at the curves
// through it. It can't be mined or blown up, and drops nothing. It goes when its last curve does, or when the two curves
// left at it are the halves of one, which becomes one curve again.
public class TrackJointBlock extends BaseEntityBlock implements SimpleWaterloggedBlock {
    public static final EnumProperty<TrackShape> SHAPE = TrackBlock.SHAPE;
    public static final BooleanProperty WATERLOGGED = BlockStateProperties.WATERLOGGED;

    public TrackJointBlock(BlockBehaviour.Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(SHAPE, TrackShape.NORTH_SOUTH).setValue(WATERLOGGED, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(SHAPE, WATERLOGGED);
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(SHAPE, TrackTransform.of(Mirror.NONE, rotation).apply(state.getValue(SHAPE)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return state.setValue(SHAPE, TrackTransform.of(mirror, Rotation.NONE).apply(state.getValue(SHAPE)));
    }

    // A joint that arrives with its curves (a structure, a schematic) checks them a tick later, as a track block does.
    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
        super.onPlace(state, level, pos, oldState, movedByPiston);
        if (!level.isClientSide() && !oldState.is(this)) {
            level.scheduleTick(pos, this, 1);
            TrackGraphs.changed(level, pos);
        }
    }

    // Curves a copy left part of behind are dropped, and a joint with nothing left to join goes.
    @Override
    protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (TrackNodes.nodeAt(level, pos) instanceof TrackBlockEntity node) {
            node.validateConnections(level);
        }
        TrackJoints.tidy(level, pos);
    }

    // A player in creative mode gets no track back for its curves, as with a track block.
    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (player.isCreative() && level instanceof ServerLevel serverLevel && TrackNodes.nodeAt(level, pos) instanceof TrackBlockEntity node) {
            node.removeAll(serverLevel, false);
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks, BlockPos pos, Direction direction,
            BlockPos neighbourPos, BlockState neighbourState, RandomSource random) {
        if (state.getValue(WATERLOGGED)) {
            ticks.scheduleTick(pos, Fluids.WATER, Fluids.WATER.getTickDelay(level));
        }
        return state;
    }

    @Override
    protected FluidState getFluidState(BlockState state) {
        return state.getValue(WATERLOGGED) ? Fluids.WATER.getSource(false) : super.getFluidState(state);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return Shapes.empty();
    }

    // Its block entity's renderer draws its curves and turnouts.
    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.INVISIBLE;
    }

    @Override
    protected boolean propagatesSkylightDown(BlockState state) {
        return !state.getValue(WATERLOGGED);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new TrackBlockEntity(pos, state);
    }
}
