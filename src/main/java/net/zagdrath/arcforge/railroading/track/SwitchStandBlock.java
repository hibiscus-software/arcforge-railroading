/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

// A switch stand: placed beside a turnout's points (SwitchStandItem), it throws that turnout's switch when used, its
// lever swinging over and its target turning (SwitchStandRenderer draws it all; TurnoutMesher draws the head ties it
// sits on and its throw rod). Needs ground under it.
public class SwitchStandBlock extends BaseEntityBlock {
    private static final VoxelShape SHAPE = Block.box(3, 0, 3, 13, 9, 13);

    public SwitchStandBlock(BlockBehaviour.Properties properties) {
        super(properties);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return InteractionResult.SUCCESS;
        }
        if (!player.mayBuild() || !level.mayInteract(player, pos) || !(level.getBlockEntity(pos) instanceof SwitchStandBlockEntity stand)) {
            return InteractionResult.PASS;
        }
        TrackTurnouts.Turnout turnout = SwitchStands.turnout(level, stand.node(), stand.dir());
        String set = turnout == null ? null : TrackTurnouts.flip(serverLevel, turnout);
        if (set == null) {
            player.sendOverlayMessage(TrackMessages.message("stand.gone"));
            return InteractionResult.FAIL;
        }
        level.playSound(null, pos, SoundEvents.IRON_TRAPDOOR_OPEN, SoundSource.BLOCKS, 0.7F, 0.7F);
        // Which side it's set for is told as the player sees it, looking the way they are.
        player.sendOverlayMessage(TrackMessages.message("switch", TrackMessages.message("route."
                + TrackTurnouts.seen(set, turnout.heading(), player.getLookAngle().x, player.getLookAngle().z))));
        return InteractionResult.SUCCESS;
    }

    // Gone, the turnout no longer has a stand.
    @Override
    protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean movedByPiston) {
        super.affectNeighborsAfterRemoval(state, level, pos, movedByPiston);
        for (BlockPos node : BlockPos.betweenClosed(pos.offset(-6, 0, -6), pos.offset(6, 0, 6))) {
            if (TrackNodes.nodeAt(level, node) instanceof TrackBlockEntity entity) {
                for (NodeEnd end : NodeEnd.values()) {
                    if (pos.equals(entity.standAt(end))) {
                        entity.setStand(end, null);
                    }
                }
            }
        }
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        BlockPos below = pos.below();
        return level.getBlockState(below).isFaceSturdy(level, below, Direction.UP);
    }

    @Override
    protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks, BlockPos pos, Direction direction,
            BlockPos neighbourPos, BlockState neighbourState, RandomSource random) {
        return direction == Direction.DOWN && !state.canSurvive(level, pos) ? Blocks.AIR.defaultBlockState()
                : super.updateShape(state, level, ticks, pos, direction, neighbourPos, neighbourState, random);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    // Drawn by its block entity renderer, which swings its lever.
    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.INVISIBLE;
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new SwitchStandBlockEntity(pos, state);
    }
}
