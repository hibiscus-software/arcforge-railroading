/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Mob;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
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
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.graph.TrackGraphs;

// A track block. Its shape is the axis it runs along, and its phase picks which of the three straight model slices it
// shows (see TrackShape.phaseAt). The models reach a block to either side, as the track is 3 blocks wide, but the block
// itself is a 2 px slab for collision and the outline. Every track has a TrackBlockEntity, which holds the curves that
// leave it. A crossing is a track block with a second line laid across it (CROSS); the block entity renderer draws that
// line.
public class TrackBlock extends BaseEntityBlock implements SimpleWaterloggedBlock {
    public static final EnumProperty<TrackShape> SHAPE = EnumProperty.create("shape", TrackShape.class);
    public static final IntegerProperty PHASE = IntegerProperty.create("phase", 0, 2);
    public static final BooleanProperty WATERLOGGED = BlockStateProperties.WATERLOGGED;
    public static final EnumProperty<TrackCross> CROSS = EnumProperty.create("cross", TrackCross.class);
    // False for a block of a crossing's second line next to the crossing: the track is three blocks wide, so this block
    // lies in the square where the two lines overlap, and only the first line's ties belong there. It draws its rails.
    public static final BooleanProperty TIES = BooleanProperty.create("ties");
    // True for a block another draws (TrackTurnouts): one inside a turnout, which its node draws; or a crossing, or a
    // block next to one on either of its lines, which the crossing draws as one diamond. It draws nothing itself.
    public static final BooleanProperty TURNOUT = BooleanProperty.create("turnout");

    private static final VoxelShape OUTLINE = Block.box(0, 0, 0, 16, 2, 16);

    public TrackBlock(BlockBehaviour.Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(SHAPE, TrackShape.NORTH_SOUTH).setValue(PHASE, 0).setValue(WATERLOGGED, false)
                .setValue(CROSS, TrackCross.NONE).setValue(TIES, true).setValue(TURNOUT, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(SHAPE, PHASE, WATERLOGGED, CROSS, TIES, TURNOUT);
    }

    // The state for a track of this shape at pos, with its phase, its ties, and whether the water there waterlogs it.
    public BlockState stateFor(LevelReader level, BlockPos pos, TrackShape shape) {
        return defaultBlockState().setValue(SHAPE, shape).setValue(PHASE, shape.phaseAt(pos))
                .setValue(WATERLOGGED, level.getFluidState(pos).is(Fluids.WATER)).setValue(TIES, !besideCrossing(level, pos, shape));
    }

    // Whether the block at pos, carrying a line of this shape, is next along that line to a crossing whose second line
    // it is (so it lies in the crossing's square, see TIES).
    public static boolean besideCrossing(BlockGetter level, BlockPos pos, TrackShape shape) {
        for (Dir8 dir : new Dir8[] {shape.positive(), shape.positive().opposite()}) {
            BlockState next = level.getBlockState(TrackNodes.step(pos, dir, 1));
            if (next.getBlock() instanceof TrackBlock && next.getValue(CROSS).shape() == shape) {
                return true;
            }
        }
        return false;
    }

    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        return stateFor(context.getLevel(), context.getClickedPos(), TrackShape.fromYaw(context.getRotation()));
    }

    // Structures turn and mirror the lines; the phase is set again by updateShape once the block is in place.
    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return transform(state, TrackTransform.of(Mirror.NONE, rotation));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return transform(state, TrackTransform.of(mirror, Rotation.NONE));
    }

    private static BlockState transform(BlockState state, TrackTransform transform) {
        TrackShape cross = state.getValue(CROSS).shape();
        return state.setValue(SHAPE, transform.apply(state.getValue(SHAPE)))
                .setValue(CROSS, TrackCross.of(cross == null ? null : transform.apply(cross)));
    }

    // A track that arrives with curves (a structure, a schematic) checks them a tick later, once the blocks around it
    // and its block entity's data are in place. New track, or a line laid across it, changes the track graph.
    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
        super.onPlace(state, level, pos, oldState, movedByPiston);
        if (level.isClientSide()) {
            return;
        }
        if (!oldState.is(this)) {
            level.scheduleTick(pos, this, 1);
            TrackGraphs.changed(level, pos);
            TrackTurnouts.refresh(level, pos, state.getValue(SHAPE));
        } else if (oldState.getValue(SHAPE) != state.getValue(SHAPE) || oldState.getValue(CROSS) != state.getValue(CROSS)) {
            TrackGraphs.changed(level, pos);
            // A line laid across makes a crossing, drawn as a diamond with its neighbours on both lines.
            TrackTurnouts.refresh(level, pos, state.getValue(SHAPE));
            TrackShape cross = state.getValue(CROSS).shape();
            if (cross != null) {
                TrackTurnouts.refresh(level, pos, cross);
            }
        }
    }

    @Override
    protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (TrackNodes.nodeAt(level, pos) instanceof TrackBlockEntity node) {
            node.validateConnections(level);
            TrackTurnouts.refresh(level, pos, state.getValue(SHAPE));
        }
    }

    // Using a turnout with an empty hand flips its switch.
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return state.getValue(TURNOUT) || TrackNodes.nodeAt(level, pos) instanceof TrackBlockEntity node && node.hasConnections()
                    ? InteractionResult.SUCCESS : InteractionResult.PASS;
        }
        if (!player.mayBuild() || !level.mayInteract(player, pos)) {
            return InteractionResult.PASS;
        }
        TrackTurnouts.Turnout clicked = TrackTurnouts.clicked(level, pos, TrackNodes.toVec3d(hit.getLocation()));
        if (clicked != null && clicked.stand() != null && level.getBlockEntity(clicked.stand()) instanceof SwitchStandBlockEntity) {
            player.sendOverlayMessage(TrackMessages.message("stand.use"));
            return InteractionResult.FAIL;
        }
        String set = TrackTurnouts.flip(serverLevel, pos, TrackNodes.toVec3d(hit.getLocation()));
        if (set == null) {
            return InteractionResult.PASS;
        }
        level.playSound(null, pos, SoundEvents.LEVER_CLICK, SoundSource.BLOCKS, 0.6F, 0.8F);
        player.sendOverlayMessage(TrackMessages.message("switch", TrackMessages.message("route." + set)));
        return InteractionResult.SUCCESS;
    }

    // Track gone from a line can shorten a turnout on it, or end one.
    @Override
    protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean movedByPiston) {
        super.affectNeighborsAfterRemoval(state, level, pos, movedByPiston);
        TrackTurnouts.refresh(level, pos, state.getValue(SHAPE));
        TrackShape cross = state.getValue(CROSS).shape();
        if (cross != null) {
            TrackTurnouts.refresh(level, pos, cross);
        }
    }

    // Rail to mobs, as vanilla rails are: one that isn't on track already won't step onto it, so animals keep off the line.
    @Override
    public @Nullable PathType getBlockPathType(BlockState state, BlockGetter level, BlockPos pos, @Nullable Mob mob) {
        return PathType.RAIL;
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        BlockPos below = pos.below();
        return level.getBlockState(below).isFaceSturdy(level, below, Direction.UP);
    }

    // Track without a sturdy face below breaks. The phase and the ties are set again too, so they're right however the
    // block got here and whatever its neighbours become (a diagonal's neighbours along it are corner ones, which don't
    // update it; the renderer checks those itself).
    @Override
    protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks, BlockPos pos, Direction direction,
            BlockPos neighbourPos, BlockState neighbourState, RandomSource random) {
        if (direction == Direction.DOWN && !state.canSurvive(level, pos)) {
            return Blocks.AIR.defaultBlockState();
        }
        if (state.getValue(WATERLOGGED)) {
            ticks.scheduleTick(pos, Fluids.WATER, Fluids.WATER.getTickDelay(level));
        }
        TrackShape shape = state.getValue(SHAPE);
        return state.setValue(PHASE, shape.phaseAt(pos)).setValue(TIES, !besideCrossing(level, pos, shape));
    }

    @Override
    protected FluidState getFluidState(BlockState state) {
        return state.getValue(WATERLOGGED) ? Fluids.WATER.getSource(false) : super.getFluidState(state);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return OUTLINE;
    }

    // Drawn with its block model; the block entity renderer adds curves and diagonal segments.
    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Override
    protected boolean propagatesSkylightDown(BlockState state) {
        return !state.getValue(WATERLOGGED);
    }

    // A player in creative mode gets no track back for the curves of a node they break: they're removed here, before
    // the block entity would refund them.
    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (player.isCreative() && level instanceof ServerLevel serverLevel && TrackNodes.nodeAt(level, pos) instanceof TrackBlockEntity node) {
            node.removeAll(serverLevel, false);
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new TrackBlockEntity(pos, state);
    }
}
