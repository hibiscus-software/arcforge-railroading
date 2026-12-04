/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.data.AtlasIds;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.SubmitCustomGeometryEvent;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.zagdrath.arcforge.railroading.network.PlaceTrackPayload;
import net.zagdrath.arcforge.railroading.registry.ModItems;
import net.zagdrath.arcforge.railroading.track.TrackConnection;
import net.zagdrath.arcforge.railroading.track.TrackItem;
import net.zagdrath.arcforge.railroading.track.TrackJoints;
import net.zagdrath.arcforge.railroading.track.TrackMessages;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.TrackPaving;
import net.zagdrath.arcforge.railroading.track.TrackPlacement;
import net.zagdrath.arcforge.railroading.track.TrackSelection;
import net.zagdrath.arcforge.railroading.track.TrackSettings;
import net.zagdrath.arcforge.railroading.track.TrackTurnouts;
import net.zagdrath.arcforge.railroading.track.TrackTargeting;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit;
import net.zagdrath.arcforge.railroading.track.geom.CurveHit;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// The ghost of the track the player would build: while they hold track with a start selected, every frame works out
// where their aim ends (TrackTargeting, up to maxLength away), plans it as the server will (TrackPlacement.plan) and
// draws the result see-through, green when it can be built and red with the reason when not, the block in the way
// outlined. Aimed at a curve, the track ends on it (TrackTargeting.onCurve), travelling whichever way along it can be
// built, the way the player looks if both can; a joint it would make shows as the turnout there.
// The plan and mesh are kept while the aim stays on the same target, and planned again now and then in case
// the world changed. Using the item sends exactly what the ghost shows. The curve is the tightest the limits allow, with
// straight track filling the rest; holding the Widest Curve key (RailroadingKeys) shows the widest instead (CurveFit.Size). Aiming at the ground, a
// grid of the blocks around the aim shows which would be valid ends too, green or red, as Create's placement hints do.
// A paving block in the offhand (TrackPaving) shows as see-through boxes where it would be laid.
public final class TrackGhost {
    private static final int VALID = 0x6CFF8A;
    private static final int INVALID = 0xFF6464;
    private static final int ALPHA = Math.round(0.55F * 255);
    private static final int FULL_BRIGHT = 0xF000F0;
    // How often (ticks) a still aim is planned again, and the action bar shown again.
    private static final int REPLAN_INTERVAL = 10;
    private static final int MESSAGE_INTERVAL = 20;
    // The hint grid: how far it reaches each way from the aim, how far each tile is inset from its block's edges, and
    // the tiles' opacity.
    private static final int HINT_RADIUS = 2;
    private static final float HINT_INSET = 1 / 16F;
    private static final int HINT_ALPHA = Math.round(0.3F * 255);
    private static final int PAVING = 0xFFFFFF;
    private static final int PAVING_ALPHA = Math.round(0.2F * 255);

    // What the current aim builds, meshed from the start node's block corner, and the hint grid around it.
    // aims are the ends the aim could mean (one, or on a curve the two ways of joining it), and target the one planned.
    private record Shown(TrackSelection selection, List<TrackTargeting.Target> aims, TrackTargeting.Target target, CurveFit.Size size,
            TrackPlacement.Plan plan, boolean valid, List<TrackMesher.Mesh> meshes, @Nullable BlockPos obstruction, Component message, Hints hints,
            List<BlockPos> paving, long plannedAt) {}

    // The blocks around a ground aim that would be valid ends, and those that wouldn't, arriving the same way.
    private record Hints(List<BlockPos> valid, List<BlockPos> invalid) {
        static final Hints NONE = new Hints(List.of(), List.of());

        boolean isEmpty() {
            return valid.isEmpty() && invalid.isEmpty();
        }
    }

    private static @Nullable Shown shown;
    private static @Nullable Component lastMessage;
    private static long messageAt;

    private TrackGhost() {}

    // Sends the shown track to the server when it can be built; otherwise its reason is already on the action bar.
    public static void confirm() {
        Shown current = shown;
        if (current != null && current.valid()) {
            ClientPacketDistributor.sendToServer(new PlaceTrackPayload(current.selection().pos(), current.selection().dir(), current.selection().point(),
                    current.target().pos(), current.target().dir(), Optional.ofNullable(current.target().point()), current.size()));
        }
    }

    // Keeps the action bar showing what the aim would build.
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        Shown current = shown;
        if (player == null || current == null || selection(player) == null) {
            lastMessage = null;
            return;
        }
        long time = player.level().getGameTime();
        if (!current.message().equals(lastMessage) || Math.abs(time - messageAt) >= MESSAGE_INTERVAL) {
            player.sendOverlayMessage(current.message());
            lastMessage = current.message();
            messageAt = time;
        }
    }

    public static void onSubmitGeometry(SubmitCustomGeometryEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        Level level = minecraft.level;
        TrackSelection selection = player == null ? null : selection(player);
        if (player == null || level == null || selection == null || selection.dimension() != level.dimension()) {
            shown = null;
            return;
        }
        float partialTick = minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(true);
        HitResult hit = player.pick(TrackSettings.limits().maxLength(), partialTick, false);
        // Aimed at a curve before any block: the track ends on the curve, joining it one way or the other.
        Vec3d eye = TrackNodes.toVec3d(player.getEyePosition(partialTick)), look = TrackNodes.toVec3d(player.getViewVector(partialTick));
        double reach = hit.getType() == HitResult.Type.MISS ? TrackSettings.limits().maxLength() : hit.getLocation().distanceTo(player.getEyePosition(partialTick));
        CurveTargeting.Target onCurve = CurveTargeting.along(eye, look, reach);
        List<TrackTargeting.Target> aims;
        if (onCurve != null) {
            TrackConnection curve = onCurve.connection();
            aims = TrackTargeting.onCurve(level, curve, CurveHit.nearest(curve.path(), onCurve.point()), look);
        } else {
            TrackTargeting.Target target = TrackTargeting.target(level, selection, hit, player.getYRot());
            if (target == null) {
                shown = null;
                return;
            }
            aims = List.of(target);
        }
        CurveFit.Size size = RailroadingKeys.WIDE_CURVE.isDown() ? CurveFit.Size.WIDE : CurveFit.Size.TIGHT;
        Shown current = shown;
        long time = level.getGameTime();
        boolean same = current != null && current.selection().equals(selection) && current.aims().equals(aims) && current.size() == size;
        if (!same || Math.abs(time - current.plannedAt()) >= REPLAN_INTERVAL) {
            // The grid is 25 plans, so it's only worked out again when the aim moves.
            Hints hints = same ? current.hints() : hints(level, player, selection, aims.getFirst(), size);
            current = plan(level, player, selection, aims, size, hints, time);
            shown = current;
        }
        draw(event, current);
    }

    // The plan for track from the selection to a target. The server also checks the player can pay; so does the ghost,
    // to go red before they click.
    private static TrackPlacement.Plan planTo(Level level, LocalPlayer player, TrackSelection selection, TrackTargeting.Target target, CurveFit.Size size) {
        TrackPlacement.Plan plan = TrackPlacement.plan(level, selection.start(), target.end(), size, TrackSettings.limits(),
                TrackSettings.blocksPerTrack(), TrackPaving.from(player.getOffhandItem()));
        if (plan instanceof TrackPlacement.Build build) {
            TrackPlacement.Refused unpaid = TrackPlacement.payment(player, build);
            if (unpaid != null) {
                return unpaid;
            }
        }
        return plan;
    }

    // The grid around an aim at the ground (a new node, not existing track): each block within HINT_RADIUS that has a
    // sturdy floor, planned as an end arriving the same way as the aim. There's none for track from a curve or a
    // joint, whose curves are searched for and take too long to plan 25 of whenever the aim moves.
    private static Hints hints(Level level, LocalPlayer player, TrackSelection selection, TrackTargeting.Target target, CurveFit.Size size) {
        if (TrackNodes.shapeAt(level, target.pos()) != null || target.point() != null || TrackNodes.isJoint(level, target.pos())
                || selection.point().isPresent() || TrackNodes.isJoint(level, selection.pos())) {
            return Hints.NONE;
        }
        List<BlockPos> valid = new ArrayList<>(), invalid = new ArrayList<>();
        for (int dx = -HINT_RADIUS; dx <= HINT_RADIUS; dx++) {
            for (int dz = -HINT_RADIUS; dz <= HINT_RADIUS; dz++) {
                BlockPos pos = target.pos().offset(dx, 0, dz);
                BlockPos below = pos.below();
                if (!level.getBlockState(below).isFaceSturdy(level, below, Direction.UP)) {
                    continue;
                }
                (planTo(level, player, selection, new TrackTargeting.Target(pos, target.dir()), size) instanceof TrackPlacement.Build ? valid : invalid).add(pos);
            }
        }
        return new Hints(valid, invalid);
    }

    // The first of the aims that can be built, or why the first can't.
    private static Shown plan(Level level, LocalPlayer player, TrackSelection selection, List<TrackTargeting.Target> aims, CurveFit.Size size,
            Hints hints, long time) {
        TrackTargeting.Target aimed = aims.getFirst();
        TrackPlacement.Plan first = planTo(level, player, selection, aimed, size);
        for (int k = 1; k < aims.size() && !(first instanceof TrackPlacement.Build); k++) {
            TrackPlacement.Plan other = planTo(level, player, selection, aims.get(k), size);
            if (other instanceof TrackPlacement.Build) {
                first = other;
                aimed = aims.get(k);
            }
        }
        TrackPlacement.Plan plan = first;
        TrackTargeting.Target target = aimed;
        Vec3d origin = TrackRenderGeometry.origin(selection.pos());
        List<TrackMesher.Mesh> meshes = new ArrayList<>();
        return switch (plan) {
            case TrackPlacement.Build build -> {
                TrackConnection connection = build.connection();
                if (connection != null) {
                    // The turnouts it would make at its ends, and the curve beyond them. At a joint it makes, the curve
                    // it's on counts as its two halves.
                    List<TrackConnection> made = new ArrayList<>(), gone = new ArrayList<>();
                    for (TrackJoints.Split split : build.joints()) {
                        made.remove(split.curve());
                        made.add(split.first());
                        made.add(split.second());
                        gone.add(split.curve());
                    }
                    made.add(connection);
                    TrackTurnouts.Turnout atA = TrackTurnouts.at(level, connection.a(), connection.aDir(), made, gone);
                    TrackTurnouts.Turnout atB = TrackTurnouts.at(level, connection.b(), connection.bDir().opposite(), made, gone);
                    for (TrackTurnouts.Turnout turnout : new TrackTurnouts.Turnout[] {atA, atB}) {
                        if (turnout != null) {
                            meshes.add(TurnoutMesher.mesh(TrackRenderGeometry.turnout(turnout), origin));
                        }
                    }
                    TrackMesher.Spec spec = TrackRenderGeometry.connection(connection, atA == null ? 0 : atA.length(), atB == null ? 0 : atB.length());
                    if (spec != null) {
                        TrackRenderGeometry.Surroundings surroundings = TrackRenderGeometry.surroundings(level, connection, spec);
                        boolean[] hidden = surroundings.hiddenTies();
                        meshes.add(TrackMesher.mesh(spec, origin, k -> !hidden[k], surroundings.others()));
                    }
                }
                build.blocks().forEach(block -> meshes.add(TrackMesher.mesh(TrackRenderGeometry.block(block.pos(), block.shape()), origin)));
                List<BlockPos> paving = build.paving() == null ? List.of() : build.paving().positions();
                yield new Shown(selection, aims, target, size, plan, true, meshes, null,
                        TrackMessages.build(build, size, RailroadingKeys.WIDE_CURVE.getTranslatedKeyMessage()), hints, paving, time);
            }
            case TrackPlacement.Refused refused -> {
                if (refused.curve() != null) {
                    meshes.add(TrackMesher.mesh(TrackMesher.Spec.whole(refused.curve().path()), origin));
                }
                yield new Shown(selection, aims, target, size, plan, false, meshes, refused.at(), TrackMessages.refused(refused), hints, List.of(),
                        time);
            }
        };
    }

    private static void draw(SubmitCustomGeometryEvent event, Shown current) {
        if (current.meshes().isEmpty() && current.obstruction() == null && current.hints().isEmpty() && current.paving().isEmpty()) {
            return;
        }
        SubmitNodeCollector collector = event.getSubmitNodeCollector();
        PoseStack poseStack = event.getPoseStack();
        Vec3 camera = event.getLevelRenderState().cameraRenderState.pos;
        if (!current.hints().isEmpty()) {
            drawHints(collector, poseStack, camera, current.hints());
        }
        if (!current.paving().isEmpty()) {
            drawPaving(collector, poseStack, camera, current.paving());
        }
        int color = ALPHA << 24 | (current.valid() ? VALID : INVALID);
        if (!current.meshes().isEmpty()) {
            var atlas = Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(AtlasIds.BLOCKS);
            TextureAtlasSprite[] sprites = new TextureAtlasSprite[TrackMesher.Texture.values().length];
            for (TrackMesher.Texture texture : TrackMesher.Texture.values()) {
                sprites[texture.ordinal()] = atlas.getSprite(TrackBlockEntityRenderer.texture(texture));
            }
            BlockPos origin = current.selection().pos();
            List<TrackMesher.Mesh> meshes = current.meshes();
            poseStack.pushPose();
            poseStack.translate(origin.getX() - camera.x, origin.getY() - camera.y, origin.getZ() - camera.z);
            collector.submitCustomGeometry(poseStack, RenderTypes.entityTranslucent(sprites[0].atlasLocation()), (pose, buffer) -> {
                for (TrackMesher.Mesh mesh : meshes) {
                    emit(pose, buffer, mesh, sprites, color);
                }
            });
            poseStack.popPose();
        }
        BlockPos obstruction = current.obstruction();
        if (obstruction != null) {
            var gameRenderer = Minecraft.getInstance().gameRenderer;
            RenderType lines = gameRenderer.useImprovedTransparency() ? RenderTypes.linesTranslucentNoDepthWrite() : RenderTypes.linesTranslucent();
            float width = gameRenderer.gameRenderState().windowRenderState.appropriateLineWidth;
            poseStack.pushPose();
            poseStack.translate(obstruction.getX() - camera.x, obstruction.getY() - camera.y, obstruction.getZ() - camera.z);
            collector.submitShapeOutline(poseStack, Shapes.block(), lines, 0xFF << 24 | INVALID, width * 2, true);
            poseStack.popPose();
        }
    }

    // A see-through tile on the floor of each hint block, a little in from its edges so the grid reads as tiles.
    private static void drawHints(SubmitNodeCollector collector, PoseStack poseStack, Vec3 camera, Hints hints) {
        BlockPos centre = hints.valid().isEmpty() ? hints.invalid().getFirst() : hints.valid().getFirst();
        poseStack.pushPose();
        poseStack.translate(centre.getX() - camera.x, centre.getY() - camera.y, centre.getZ() - camera.z);
        collector.submitCustomGeometry(poseStack, RenderTypes.debugQuads(), (pose, buffer) -> {
            for (BlockPos pos : hints.valid()) {
                tile(pose, buffer, pos.subtract(centre), HINT_ALPHA << 24 | VALID);
            }
            for (BlockPos pos : hints.invalid()) {
                tile(pose, buffer, pos.subtract(centre), HINT_ALPHA << 24 | INVALID);
            }
        });
        poseStack.popPose();
    }

    // A see-through box in each block the paving would fill.
    private static void drawPaving(SubmitNodeCollector collector, PoseStack poseStack, Vec3 camera, List<BlockPos> paving) {
        BlockPos origin = paving.getFirst();
        int color = PAVING_ALPHA << 24 | PAVING;
        poseStack.pushPose();
        poseStack.translate(origin.getX() - camera.x, origin.getY() - camera.y, origin.getZ() - camera.z);
        collector.submitCustomGeometry(poseStack, RenderTypes.debugQuads(), (pose, buffer) -> {
            for (BlockPos pos : paving) {
                BlockPos o = pos.subtract(origin);
                float x0 = o.getX() + 0.02F, y0 = o.getY() + 0.02F, z0 = o.getZ() + 0.02F;
                float x1 = o.getX() + 0.98F, y1 = o.getY() + 0.98F, z1 = o.getZ() + 0.98F;
                quad(pose, buffer, color, x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0);
                quad(pose, buffer, color, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1);
                quad(pose, buffer, color, x0, y0, z0, x0, y1, z0, x1, y1, z0, x1, y0, z0);
                quad(pose, buffer, color, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1);
                quad(pose, buffer, color, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0);
                quad(pose, buffer, color, x1, y0, z0, x1, y1, z0, x1, y1, z1, x1, y0, z1);
            }
        });
        poseStack.popPose();
    }

    private static void quad(PoseStack.Pose pose, VertexConsumer buffer, int color, float... v) {
        for (int i = 0; i < 12; i += 3) {
            buffer.addVertex(pose, v[i], v[i + 1], v[i + 2]).setColor(color);
        }
    }

    static void tile(PoseStack.Pose pose, VertexConsumer buffer, BlockPos offset, int color) {
        float x0 = offset.getX() + HINT_INSET, x1 = offset.getX() + 1 - HINT_INSET;
        float z0 = offset.getZ() + HINT_INSET, z1 = offset.getZ() + 1 - HINT_INSET;
        float y = offset.getY() + 1 / 128F;
        buffer.addVertex(pose, x0, y, z0).setColor(color);
        buffer.addVertex(pose, x0, y, z1).setColor(color);
        buffer.addVertex(pose, x1, y, z1).setColor(color);
        buffer.addVertex(pose, x1, y, z0).setColor(color);
    }

    static void emit(PoseStack.Pose pose, VertexConsumer buffer, TrackMesher.Mesh mesh, TextureAtlasSprite[] sprites, int color) {
        float[] v = mesh.vertices();
        for (int q = 0; q < mesh.quadCount(); q++) {
            TextureAtlasSprite sprite = sprites[mesh.textures()[q].ordinal()];
            for (int corner = 0; corner < 4; corner++) {
                int i = (q * 4 + corner) * TrackMesher.STRIDE;
                buffer.addVertex(pose, v[i], v[i + 1], v[i + 2])
                        .setColor(color)
                        .setUv(sprite.getU(v[i + 3] / 16), sprite.getV(v[i + 4] / 16))
                        .setOverlay(OverlayTexture.NO_OVERLAY)
                        .setLight(FULL_BRIGHT)
                        .setNormal(pose, v[i + 5], v[i + 6], v[i + 7]);
            }
        }
    }

    // The selection on the track the player holds, main hand first.
    private static @Nullable TrackSelection selection(LocalPlayer player) {
        for (InteractionHand hand : InteractionHand.values()) {
            ItemStack stack = player.getItemInHand(hand);
            if (stack.is(ModItems.TRACK.get())) {
                return TrackItem.selection(stack);
            }
        }
        return null;
    }
}
