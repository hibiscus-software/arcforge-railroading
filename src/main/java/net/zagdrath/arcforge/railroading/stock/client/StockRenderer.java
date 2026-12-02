/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock.client;

import org.joml.Matrix4f;
import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.zagdrath.arcforge.railroading.stock.StockDefinition;
import net.zagdrath.arcforge.railroading.stock.StockEntity;
import net.zagdrath.arcforge.railroading.stock.StockFrame;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// Draws a piece of stock from its model (StockModel): the body the way the stock faces, and each truck, with its
// wheelsets, turned about its pivot to the way it faces on the track. The entity's position is the model's origin.
//
// The whole model is sent each frame, lit by the light above the stock's middle.
public class StockRenderer extends EntityRenderer<StockEntity, StockRenderer.State> {
    public static class State extends EntityRenderState {
        // Null when there's nothing to draw: the stock doesn't know what it is yet, or its model is missing.
        @Nullable StockModel model;
        @Nullable StockDefinition definition;
        Vec3d forward = new Vec3d(0, 0, -1), frontForward = forward, rearForward = forward;
    }

    public StockRenderer(EntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    public State createRenderState() {
        return new State();
    }

    @Override
    public void extractRenderState(StockEntity stock, State state, float partialTicks) {
        super.extractRenderState(stock, state, partialTicks);
        state.definition = stock.definition();
        state.model = state.definition == null ? null : StockModels.get(state.definition);
        state.forward = stock.forward();
        state.frontForward = stock.frontForward();
        state.rearForward = stock.rearForward();
    }

    @Override
    public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        StockModel model = state.model;
        StockDefinition definition = state.definition;
        if (model != null && definition != null) {
            // Not culled: a model's thin parts may be single faces, seen from both sides.
            RenderType type = RenderTypes.entityCutout(definition.texture());
            int light = state.lightCoords;
            StockFrame body = StockFrame.of(state.forward);
            poseStack.pushPose();
            poseStack.mulPose(matrix(body));
            submit(collector, poseStack, type, model.body(), light);
            poseStack.popPose();
            submit(collector, poseStack, type, model.front(), body, definition.trucks().front(), state.frontForward, light);
            submit(collector, poseStack, type, model.rear(), body, definition.trucks().rear(), state.rearForward, light);
        }
        super.submit(state, poseStack, collector, camera);
    }

    // A truck: carried by the body at its pivot, down at the rails, and turned there to face its own way. Its wheelsets
    // go with it (they'll roll once stock moves).
    private static void submit(SubmitNodeCollector collector, PoseStack poseStack, RenderType type, StockModel.Truck truck, StockFrame body,
            StockDefinition.Truck definition, Vec3d forward, int light) {
        double pivot = definition.pivot() * StockDefinition.PX;
        Vec3d at = body.point(0, 0, pivot);
        poseStack.pushPose();
        poseStack.translate(at.x(), at.y(), at.z());
        poseStack.mulPose(matrix(StockFrame.of(forward)));
        poseStack.translate(0, 0, -pivot);
        submit(collector, poseStack, type, truck.frame(), light);
        for (StockModel.Mesh axle : truck.axles()) {
            submit(collector, poseStack, type, axle, light);
        }
        poseStack.popPose();
    }

    private static void submit(SubmitNodeCollector collector, PoseStack poseStack, RenderType type, StockModel.Mesh mesh, int light) {
        if (mesh.quads() > 0) {
            collector.submitCustomGeometry(poseStack, type, (pose, buffer) -> emit(pose, buffer, mesh, light));
        }
    }

    private static void emit(PoseStack.Pose pose, VertexConsumer buffer, StockModel.Mesh mesh, int light) {
        float[] v = mesh.vertices();
        for (int i = 0; i < v.length; i += StockModel.STRIDE) {
            buffer.addVertex(pose, v[i], v[i + 1], v[i + 2])
                    .setColor(-1)
                    .setUv(v[i + 3], v[i + 4])
                    .setOverlay(OverlayTexture.NO_OVERLAY)
                    .setLight(light)
                    .setNormal(pose, v[i + 5], v[i + 6], v[i + 7]);
        }
    }

    // The turn that stands a model as a frame says: its x to the right, its y up, its z to the back.
    private static Matrix4f matrix(StockFrame frame) {
        Vec3d r = frame.right(), u = frame.up(), f = frame.forward();
        return new Matrix4f(
                (float) r.x(), (float) r.y(), (float) r.z(), 0,
                (float) u.x(), (float) u.y(), (float) u.z(), 0,
                (float) -f.x(), (float) -f.y(), (float) -f.z(), 0,
                0, 0, 0, 1);
    }
}
