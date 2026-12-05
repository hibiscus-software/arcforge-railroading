/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock.client;

import java.util.List;

import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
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
import net.zagdrath.arcforge.railroading.stock.LocomotiveEntity;
import net.zagdrath.arcforge.railroading.stock.StockDefinition;
import net.zagdrath.arcforge.railroading.stock.StockEntity;
import net.zagdrath.arcforge.railroading.stock.StockFrame;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// Draws a piece of stock from its model (StockModel): the body the way the stock faces, each truck turned about its
// pivot to the way it faces on the track, each wheelset turned on its axle by how far the stock has rolled, and each
// coupled coupler swung to the one it's coupled to; its doors, the driver's chair and the control stand's handles where
// they stand, and a locomotive's fans as far round as they've spun. The
// entity's position is the model's origin, and the directions are the ones the entity has eased to (StockEntity).
//
// The whole model is sent each frame, lit by the light above the stock's middle: its solid objects one-sided, the rest
// two-sided.
public class StockRenderer extends EntityRenderer<StockEntity, StockRenderer.State> {
    // How far a knuckle swings between shut and wide open, in radians.
    private static final float KNUCKLE_SWING = (float) Math.toRadians(40);

    public static class State extends EntityRenderState {
        // Null when there's nothing to draw: the stock doesn't know what it is yet, or its model is missing.
        @Nullable StockModel model;
        @Nullable StockDefinition definition;
        Vec3d forward = new Vec3d(0, 0, -1), frontForward = forward, rearForward = forward;
        // How far the wheels have turned, in radians about the model's x: rolling forward is negative.
        float wheelTurn;
        // How far open the front and rear couplers' knuckles are, 0 shut to 1 wide open.
        float frontKnuckle, rearKnuckle;
        // How far along the way it faces it's drawn from where it is: the rocking after a coupler has closed.
        double jolt;
        // The way each coupler points, coupled; zero for one that's free, which stands straight out.
        Vec3d frontAim = Vec3d.ZERO, rearAim = Vec3d.ZERO;
        // How far open each door is, 0 shut to 1 open, and how far the driver's chair is turned, in radians.
        final float[] doors = new float[StockDefinition.MAX_DOORS];
        float chair;
        // How many of its cargo's goods are there.
        int goods;
        // How far each of a locomotive's controls is from its first place to its last, 0 to 1, by the control's number.
        final float[] levers = new float[StockDefinition.Control.values().length];
        // How far round each of a locomotive's fans has turned, in degrees.
        final float[] fans = new float[StockDefinition.MAX_FANS];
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
        state.forward = stock.drawnForward(0, partialTicks);
        state.frontForward = stock.drawnForward(1, partialTicks);
        state.rearForward = stock.drawnForward(2, partialTicks);
        double radius = state.definition == null ? 1 : state.definition.wheelRadius() * StockDefinition.PX;
        state.wheelTurn = (float) -(stock.drawnRoll(partialTicks) / radius % (2 * Math.PI));
        state.frontKnuckle = stock.drawnKnuckle(true, partialTicks);
        state.rearKnuckle = stock.drawnKnuckle(false, partialTicks);
        state.jolt = stock.drawnJolt(partialTicks);
        state.frontAim = stock.drawnForward(3, partialTicks);
        state.rearAim = stock.drawnForward(4, partialTicks);
        for (int door = 0; door < state.doors.length; door++) {
            state.doors[door] = stock.drawnDoor(door, partialTicks);
        }
        state.chair = stock.drawnChair(partialTicks);
        state.goods = stock.goods();
        if (stock instanceof LocomotiveEntity locomotive) {
            for (StockDefinition.Control control : StockDefinition.Control.values()) {
                state.levers[control.ordinal()] = locomotive.drawnLever(control, partialTicks);
            }
        }
        for (int fan = 0; fan < state.fans.length; fan++) {
            state.fans[fan] = stock instanceof LocomotiveEntity locomotive ? locomotive.drawnFan(fan, partialTicks) : 0;
        }
    }

    @Override
    public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        StockModel model = state.model;
        StockDefinition definition = state.definition;
        if (model != null && definition != null) {
            RenderType[] types = {RenderTypes.entityCutoutCull(definition.texture()), RenderTypes.entityCutout(definition.texture())};
            int light = state.lightCoords;
            StockFrame body = StockFrame.of(state.forward);
            poseStack.pushPose();
            poseStack.translate(body.forward().x() * state.jolt, body.forward().y() * state.jolt, body.forward().z() * state.jolt);
            poseStack.pushPose();
            poseStack.mulPose(matrix(body));
            submit(collector, poseStack, types, model.body(), light);
            submit(collector, poseStack, types, model.frontCoupler(), model.frontKnuckle(), definition.couplers().front(), body, state.frontAim, true,
                    state.frontKnuckle, light);
            submit(collector, poseStack, types, model.rearCoupler(), model.rearKnuckle(), definition.couplers().rear(), body, state.rearAim, false,
                    state.rearKnuckle, light);
            // Each door, swung on its hinge and slid along its track as far as it's open; and the driver's chair, turned
            // on its post.
            for (int door = 0; door < model.doors().size() && door < definition.doors().size(); door++) {
                StockDefinition.Door hung = definition.doors().get(door);
                Vec3d slid = hung.slid(state.doors[door]).scale(StockDefinition.PX);
                poseStack.pushPose();
                poseStack.translate(slid.x(), slid.y(), slid.z());
                turned(collector, poseStack, types, model.doors().get(door), (float) hung.angle(state.doors[door]), hung.hingeX(), hung.hingeZ(), light);
                poseStack.popPose();
            }
            // What's there of its cargo's goods, all in one go.
            int goods = Math.min(state.goods, model.goods().size());
            for (int i = 0; i < 2 && goods > 0; i++) {
                int which = i;
                collector.submitCustomGeometry(poseStack, types[i], (pose, buffer) -> {
                    for (int piece = 0; piece < goods; piece++) {
                        emit(pose, buffer, model.goods().get(piece).meshes().get(which), light);
                    }
                });
            }
            StockDefinition.Chair chair = definition.cab().flatMap(StockDefinition.Cab::chair).orElse(null);
            if (chair != null) {
                turned(collector, poseStack, types, model.chair(), state.chair, chair.pivotX(), chair.pivotZ(), light);
            }
            // And each handle on the control stand, swung on its shaft and slid to where it's set.
            List<StockDefinition.Lever> levers = definition.cab().map(StockDefinition.Cab::levers).orElse(List.of());
            for (int i = 0; i < levers.size() && i < model.levers().size(); i++) {
                StockDefinition.Lever lever = levers.get(i);
                float share = state.levers[lever.control().ordinal()];
                Vec3d slid = lever.slid(share).scale(StockDefinition.PX);
                poseStack.pushPose();
                poseStack.translate(slid.x(), slid.y(), slid.z());
                turned(collector, poseStack, types, model.levers().get(i), (float) Math.toRadians(lever.angle(share)), lever.pivotX(), lever.pivotZ(), light);
                poseStack.popPose();
            }
            // And each fan's rotor, turned on its shaft. (One the model hasn't is a piece of nothing.)
            for (int fan = 0; fan < model.fans().size() && fan < definition.fans().size() && fan < state.fans.length; fan++) {
                StockDefinition.Fan rotor = definition.fans().get(fan);
                turned(collector, poseStack, types, model.fans().get(fan), (float) Math.toRadians(state.fans[fan]), rotor.pivotX(), rotor.pivotZ(), light);
            }
            poseStack.popPose();
            submit(collector, poseStack, types, model.front(), body, definition, definition.trucks().front(), state.frontForward, state.wheelTurn, light);
            submit(collector, poseStack, types, model.rear(), body, definition, definition.trucks().rear(), state.rearForward, state.wheelTurn, light);
            poseStack.popPose();
        }
        super.submit(state, poseStack, collector, camera);
    }

    // A truck: carried by the body at its pivot, down at the rails, and turned there to face its own way. Each of its
    // wheelsets is turned on its own axle.
    private static void submit(SubmitNodeCollector collector, PoseStack poseStack, RenderType[] types, StockModel.Truck truck, StockFrame body,
            StockDefinition definition, StockDefinition.Truck truckDefinition, Vec3d forward, float wheelTurn, int light) {
        double pivot = truckDefinition.pivot() * StockDefinition.PX;
        Vec3d at = body.point(0, 0, pivot);
        poseStack.pushPose();
        poseStack.translate(at.x(), at.y(), at.z());
        poseStack.mulPose(matrix(StockFrame.of(forward)));
        poseStack.translate(0, 0, -pivot);
        submit(collector, poseStack, types, truck.frame(), light);
        Quaternionf turn = new Quaternionf().rotationX(wheelTurn);
        float axleHeight = (float) (definition.wheelRadius() * StockDefinition.PX);
        for (int i = 0; i < truck.axles().size(); i++) {
            poseStack.pushPose();
            poseStack.rotateAround(turn, 0, axleHeight, (float) (truckDefinition.axles().get(i).z() * StockDefinition.PX));
            submit(collector, poseStack, types, truck.axles().get(i), light);
            poseStack.popPose();
        }
        poseStack.popPose();
    }

    // A coupler, with the body: coupled, swung about its pivot from straight out of its end to point at the coupler
    // it's coupled to, and its pulling face put where aim says it is from the pivot. Its knuckle goes with it, swung open about its pin, which stands upright. Open, the knuckle's nose
    // points out along the coupler; shut, across it, hooked behind the other's. The same turn opens both ends' knuckles,
    // as the rear coupler is the front one turned half round.
    private static void submit(SubmitNodeCollector collector, PoseStack poseStack, RenderType[] types, StockModel.Piece coupler, StockModel.Piece knuckle,
            StockDefinition.Coupler definition, StockFrame body, Vec3d aim, boolean front, float open, int light) {
        poseStack.pushPose();
        if (aim.length() > 1e-3) {
            // The way it points, in the model's own axes.
            Vector3f to = new Vector3f((float) aim.dot(body.right()), (float) aim.dot(body.up()), (float) -aim.dot(body.forward()));
            Vec3d pivot = definition.pivot().scale(StockDefinition.PX);
            poseStack.rotateAround(new Quaternionf().rotationTo(new Vector3f(0, 0, front ? -1 : 1), to.normalize(new Vector3f())),
                    (float) pivot.x(), (float) pivot.y(), (float) pivot.z());
            // And out along itself as far as its pulling face is from where it would be: on a curve too tight for the
            // two couplers to reach each other, each is drawn out to meet the other.
            poseStack.translate(0, 0, (front ? -1 : 1) * (aim.length() - definition.reach()));
        }
        submit(collector, poseStack, types, coupler, light);
        if (definition.knuckle().isPresent()) {
            StockDefinition.Knuckle pin = definition.knuckle().get();
            poseStack.pushPose();
            poseStack.rotateAround(new Quaternionf().rotationY(-open * KNUCKLE_SWING), (float) (pin.pinX() * StockDefinition.PX), 0,
                    (float) (pin.pinZ() * StockDefinition.PX));
            submit(collector, poseStack, types, knuckle, light);
            poseStack.popPose();
        }
        poseStack.popPose();
    }

    // A piece turned about an upright through a point of the model (px): a door on its hinge, the chair on its post, a
    // handle or a fan on its shaft.
    private static void turned(SubmitNodeCollector collector, PoseStack poseStack, RenderType[] types, StockModel.Piece piece, float angle, double x, double z,
            int light) {
        poseStack.pushPose();
        poseStack.rotateAround(new Quaternionf().rotationY(angle), (float) (x * StockDefinition.PX), 0, (float) (z * StockDefinition.PX));
        submit(collector, poseStack, types, piece, light);
        poseStack.popPose();
    }

    // A piece: its solid faces one-sided, its open ones two-sided.
    private static void submit(SubmitNodeCollector collector, PoseStack poseStack, RenderType[] types, StockModel.Piece piece, int light) {
        for (int i = 0; i < 2; i++) {
            StockModel.Mesh mesh = piece.meshes().get(i);
            if (mesh.quads() > 0) {
                collector.submitCustomGeometry(poseStack, types[i], (pose, buffer) -> emit(pose, buffer, mesh, light));
            }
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
