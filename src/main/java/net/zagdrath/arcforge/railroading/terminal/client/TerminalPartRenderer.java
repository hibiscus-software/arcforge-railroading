/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.terminal.client;

import java.util.List;

import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.zagdrath.arcforge.railroading.stock.client.StockModel;
import net.zagdrath.arcforge.railroading.terminal.SpotMarkerBlock;
import net.zagdrath.arcforge.railroading.terminal.SpotMarkerBlockEntity;
import net.zagdrath.arcforge.railroading.terminal.TerminalControllerBlock;
import net.zagdrath.arcforge.railroading.terminal.TerminalControllerBlockEntity;
import net.zagdrath.arcforge.railroading.terminal.TerminalPiece;

// Draws a terminal controller or a spot marker from its model, turned the way its block faces, with its lamps lit as
// its block's state says: the controller's lamp in Arcforge's accents (teal idle, amber busy, green done), the marker's
// red lens while it shows stop and its green one while it shows clear. A lit lamp glows whatever light it stands in;
// an unlit one is dark.
public class TerminalPartRenderer<E extends BlockEntity> implements BlockEntityRenderer<E, TerminalPartRenderer.State> {
    private static final int FULL_BRIGHT = 0xF000F0;
    private static final int IDLE = 0xFF5FD4C4, BUSY = 0xFFE8913A, DONE = 0xFF2BA066, STOP = 0xFFE5483C, CLEAR = 0xFF2BA066, DARK = 0xFF3A3A3A;

    private final TerminalPiece piece;

    public static class State extends BlockEntityRenderState {
        Direction facing = Direction.NORTH;
        int lamp;
    }

    private TerminalPartRenderer(TerminalPiece piece) {
        this.piece = piece;
    }

    public static TerminalPartRenderer<TerminalControllerBlockEntity> controller(BlockEntityRendererProvider.Context context) {
        return new TerminalPartRenderer<>(TerminalPiece.CONTROLLER);
    }

    public static TerminalPartRenderer<SpotMarkerBlockEntity> marker(BlockEntityRendererProvider.Context context) {
        return new TerminalPartRenderer<>(TerminalPiece.MARKER);
    }

    @Override
    public State createRenderState() {
        return new State();
    }

    @Override
    public void extractRenderState(E entity, State state, float partialTicks, Vec3 cameraPosition, ModelFeatureRenderer.@Nullable CrumblingOverlay breakProgress) {
        BlockEntityRenderer.super.extractRenderState(entity, state, partialTicks, cameraPosition, breakProgress);
        BlockState block = entity.getBlockState();
        if (piece == TerminalPiece.CONTROLLER && block.hasProperty(TerminalControllerBlock.LAMP)) {
            // The screen is on its -x side, which faces the way the block does.
            state.facing = block.getValue(TerminalControllerBlock.FACING).getOpposite();
            state.lamp = block.getValue(TerminalControllerBlock.LAMP);
        } else if (block.hasProperty(SpotMarkerBlock.SIGNAL)) {
            state.facing = block.getValue(SpotMarkerBlock.FACING);
            state.lamp = block.getValue(SpotMarkerBlock.SIGNAL);
        }
    }

    @Override
    public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        List<StockModel.Piece> pieces = TerminalPiece.model(piece);
        if (pieces.isEmpty()) {
            return;
        }
        poseStack.pushPose();
        poseStack.translate(0.5, 0, 0.5);
        poseStack.rotateAround(TerminalRenderer.facing(state.facing), 0, 0, 0);
        if (piece == TerminalPiece.CONTROLLER) {
            TerminalRenderer.still(collector, poseStack, piece, pieces, TerminalPiece.LAMP + 1, state.lightCoords);
            int colour = switch (state.lamp) {
                case TerminalControllerBlockEntity.BUSY -> BUSY;
                case TerminalControllerBlockEntity.DONE -> DONE;
                default -> IDLE;
            };
            TerminalRenderer.draw(collector, poseStack, piece, pieces.get(TerminalPiece.LAMP), FULL_BRIGHT, colour);
        } else {
            TerminalRenderer.still(collector, poseStack, piece, pieces, TerminalPiece.LENS_CLEAR + 1, state.lightCoords);
            boolean stop = state.lamp == SpotMarkerBlock.STOP, clear = state.lamp == SpotMarkerBlock.CLEAR;
            TerminalRenderer.draw(collector, poseStack, piece, pieces.get(TerminalPiece.LENS_STOP), stop ? FULL_BRIGHT : state.lightCoords, stop ? STOP : DARK);
            TerminalRenderer.draw(collector, poseStack, piece, pieces.get(TerminalPiece.LENS_CLEAR), clear ? FULL_BRIGHT : state.lightCoords, clear ? CLEAR : DARK);
        }
        poseStack.popPose();
    }

    // A marker is two blocks high.
    @Override
    public AABB getRenderBoundingBox(E entity) {
        return new AABB(entity.getBlockPos()).expandTowards(0, 1.2, 0);
    }
}
