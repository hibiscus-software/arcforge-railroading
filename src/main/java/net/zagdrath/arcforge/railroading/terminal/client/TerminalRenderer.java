/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.terminal.client;

import java.util.List;

import org.joml.Quaternionf;
import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.zagdrath.arcforge.railroading.config.RailroadingConfig;
import net.zagdrath.arcforge.railroading.stock.client.StockModel;
import net.zagdrath.arcforge.railroading.stock.client.StockRenderer;
import net.zagdrath.arcforge.railroading.terminal.TerminalBlockEntity;
import net.zagdrath.arcforge.railroading.terminal.TerminalLayout;
import net.zagdrath.arcforge.railroading.terminal.TerminalPiece;
import net.zagdrath.arcforge.railroading.terminal.TerminalSpot;

// Draws a spot of the liquid terminal from its spot block: each of its pieces where its layout has it (TerminalLayout),
// turned to stand out from the track the way the spot does, and its equipment where it is on its way out or back: the
// rack's arm turned on its column, its boom raised, the sleeve at its end hanging straight down and the pipe let down
// out of it; the line's hose turned on its swivel, its far half reaching out of its near one and its coupling lifted.
// The spot is lit as the air over its platform is, or the ground by its spot block, whichever is lighter.
public class TerminalRenderer implements BlockEntityRenderer<TerminalBlockEntity, TerminalRenderer.State> {
    // How high over the spot block the light is looked at, in blocks: over the rack's platform.
    private static final int LIGHT_UP = 6;

    public static class State extends BlockEntityRenderState {
        @Nullable TerminalLayout layout;
        float[] arm = new float[3], hose = new float[3];
        int light;
    }

    public TerminalRenderer(BlockEntityRendererProvider.Context context) {}

    @Override
    public State createRenderState() {
        return new State();
    }

    @Override
    public void extractRenderState(TerminalBlockEntity entity, State state, float partialTicks, Vec3 cameraPosition,
            ModelFeatureRenderer.@Nullable CrumblingOverlay breakProgress) {
        BlockEntityRenderer.super.extractRenderState(entity, state, partialTicks, cameraPosition, breakProgress);
        TerminalSpot spot = entity.spot();
        Level level = entity.getLevel();
        state.layout = spot == null || level == null ? null : entity.layout();
        if (state.layout == null) {
            return;
        }
        state.arm = spot.arm.pose(partialTicks);
        state.hose = spot.hose.pose(partialTicks);
        BlockPos pos = entity.getBlockPos();
        state.light = lighter(LightCoordsUtil.getLightCoords(level, pos), LightCoordsUtil.getLightCoords(level, pos.above(LIGHT_UP)));
    }

    // The lighter of two lights, block light and sky light each.
    private static int lighter(int a, int b) {
        return Math.max(a & 0xFFFF, b & 0xFFFF) | Math.max(a >>> 16, b >>> 16) << 16;
    }

    @Override
    public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        TerminalLayout layout = state.layout;
        if (layout == null) {
            return;
        }
        double[] origin = layout.fromSpotBlock(0, 0, 0);
        poseStack.pushPose();
        poseStack.translate(origin[0], origin[1], origin[2]);
        poseStack.rotateAround(facing(layout.out()), 0, 0, 0);
        for (TerminalLayout.Placed placed : layout.pieces()) {
            poseStack.pushPose();
            poseStack.translate(0, 0, placed.z0() / 16);
            TerminalPiece piece = placed.piece();
            List<StockModel.Piece> pieces = TerminalPiece.model(piece);
            switch (piece) {
                case RACK_22, RACK_21 -> {
                    still(collector, poseStack, piece, pieces, TerminalPiece.ARM + 1, state.light);
                    arm(collector, poseStack, piece, pieces, state.arm, state.light);
                }
                case UNLOADING_22, UNLOADING_21 -> {
                    still(collector, poseStack, piece, pieces, TerminalPiece.HOSE + 1, state.light);
                    hose(collector, poseStack, piece, pieces, state.hose, state.light);
                }
                default -> still(collector, poseStack, piece, pieces, 0, state.light);
            }
            poseStack.popPose();
        }
        poseStack.popPose();
    }

    // The turn that stands a piece's +x the way out says (and its +z out's clockwise).
    static Quaternionf facing(Direction out) {
        return new Quaternionf().rotationY((float) Math.toRadians(270 - out.toYRot()));
    }

    // The arm, posed (yaw, pitch, slide): each part carried by the one before.
    private static void arm(SubmitNodeCollector collector, PoseStack poseStack, TerminalPiece piece, List<StockModel.Piece> pieces, float[] pose, int light) {
        if (pieces.size() <= TerminalPiece.ARM) {
            return;
        }
        poseStack.pushPose();
        poseStack.rotateAround(new Quaternionf().rotationY((float) Math.toRadians(pose[0])), 64 / 16F, 0, 0);
        draw(collector, poseStack, piece, pieces.get(TerminalPiece.ARM), light, -1);
        poseStack.rotateAround(new Quaternionf().rotationZ((float) Math.toRadians(-pose[1])), 64 / 16F, 104 / 16F, 0);
        draw(collector, poseStack, piece, pieces.get(TerminalPiece.ARM_BOOM), light, -1);
        poseStack.rotateAround(new Quaternionf().rotationZ((float) Math.toRadians(pose[1])), -6 / 16F, 104 / 16F, 0);
        draw(collector, poseStack, piece, pieces.get(TerminalPiece.ARM_DROP), light, -1);
        poseStack.translate(0, -pose[2] / 16, 0);
        draw(collector, poseStack, piece, pieces.get(TerminalPiece.ARM_PIPE), light, -1);
        poseStack.popPose();
    }

    // The hose, posed (yaw, reach, rise). Its torn stub isn't shown: nothing tears it.
    private static void hose(SubmitNodeCollector collector, PoseStack poseStack, TerminalPiece piece, List<StockModel.Piece> pieces, float[] pose, int light) {
        if (pieces.size() <= TerminalPiece.HOSE) {
            return;
        }
        poseStack.pushPose();
        poseStack.rotateAround(new Quaternionf().rotationY((float) Math.toRadians(pose[0])), 47 / 16F, 0, 0);
        draw(collector, poseStack, piece, pieces.get(TerminalPiece.HOSE), light, -1);
        poseStack.translate(-pose[1] / 16, 0, 0);
        draw(collector, poseStack, piece, pieces.get(TerminalPiece.HOSE_FAR), light, -1);
        poseStack.translate(0, pose[2] / 16, 0);
        draw(collector, poseStack, piece, pieces.get(TerminalPiece.HOSE_COUPLING), light, -1);
        poseStack.popPose();
    }

    // The pieces of a model from the first on, as they stand.
    static void still(SubmitNodeCollector collector, PoseStack poseStack, TerminalPiece piece, List<StockModel.Piece> pieces, int first, int light) {
        for (int i = first; i < pieces.size(); i++) {
            draw(collector, poseStack, piece, pieces.get(i), light, -1);
        }
    }

    // One piece of a model, its solid faces one-sided and its open ones two-sided, tinted by colour (ARGB).
    static void draw(SubmitNodeCollector collector, PoseStack poseStack, TerminalPiece model, StockModel.Piece piece, int light, int colour) {
        RenderType[] types = {RenderTypes.entityCutoutCull(model.texture()), RenderTypes.entityCutout(model.texture())};
        for (int i = 0; i < 2; i++) {
            StockModel.Mesh mesh = piece.meshes().get(i);
            if (mesh.quads() > 0) {
                collector.submitCustomGeometry(poseStack, types[i], (pose, buffer) -> StockRenderer.emit(pose, buffer, mesh, light, colour));
            }
        }
    }

    // The whole spot: its ends' pieces, and the arm raised over the platform.
    @Override
    public AABB getRenderBoundingBox(TerminalBlockEntity entity) {
        TerminalLayout layout = entity.layout();
        double[] a = layout.fromSpotBlock(-16, -8, -TerminalLayout.FRONT * 16 - 96), b = layout.fromSpotBlock(96, 160, layout.rearZ() + 96);
        BlockPos pos = entity.getBlockPos();
        return new AABB(pos.getX() + Math.min(a[0], b[0]), pos.getY() + Math.min(a[1], b[1]), pos.getZ() + Math.min(a[2], b[2]),
                pos.getX() + Math.max(a[0], b[0]), pos.getY() + Math.max(a[1], b[1]), pos.getZ() + Math.max(a[2], b[2]));
    }

    @Override
    public boolean shouldRenderOffScreen() {
        return true;
    }

    @Override
    public int getViewDistance() {
        return RailroadingConfig.VIEW_DISTANCE.get();
    }
}
