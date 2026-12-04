/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.client;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.resources.model.ModelBakery;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.ARGB;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ExtractBlockOutlineRenderStateEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.SubmitCustomGeometryEvent;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.zagdrath.arcforge.railroading.network.UseCurvePayload;
import net.zagdrath.arcforge.railroading.registry.ModItems;
import net.zagdrath.arcforge.railroading.track.TrackBlockEntity;
import net.zagdrath.arcforge.railroading.track.SwitchStandItem;
import net.zagdrath.arcforge.railroading.track.TrackConnection;
import net.zagdrath.arcforge.railroading.track.TrackItem;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.geom.CurveHit;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// Aiming at a curve itself, as at a block: when the player's look ray, within their reach, meets a curve before any block
// or entity, that curve is what they aim at. It's outlined (both rail lines and the tie ends), left-clicking breaks it
// (BreakConnectionPayload), middle-clicking picks the track item, and using track or a switch stand on it selects a
// start on the curve or the switch there (UseCurvePayload). Curves are looked for on the nodes within 64 blocks,
// gathered again every few ticks.
public final class CurveTargeting {
    private static final int NODE_RANGE = 64;
    private static final int GATHER_INTERVAL = 10;
    // Across from the centre line (px): the tie ends and the rails, the lines the outline follows.
    private static final double[] OUTLINE_OFFSETS = {-24, -17, 17, 24};
    // The outline's step along the curve, in blocks.
    private static final double OUTLINE_STEP = 0.25;

    // A curve within range, and the node that holds it (the one a break request names).
    private record Candidate(TrackConnection connection, BlockPos node) {}

    // The aimed curve, the node it's held by, and where along the look ray it's met.
    public record Target(TrackConnection connection, BlockPos node, double distance, Vec3d point) {}

    private static final List<Candidate> candidates = new ArrayList<>();
    private static long gatheredAt = Long.MIN_VALUE;
    private static @Nullable Target target;
    private static @Nullable TrackConnection outlined;
    private static float[] outline = new float[0];
    // The outlined curve's mesh, for the cracks while it's mined, from its primary node's block corner.
    private static TrackMesher.@Nullable Mesh crackMesh;

    private CurveTargeting() {}

    // Forgets the aimed curve until it's looked for again next frame (it was just broken).
    public static void clear() {
        target = null;
    }

    public static @Nullable Target target() {
        return target;
    }

    // Gathers the curves on the track nodes near the player.
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        LocalPlayer player = minecraft.player;
        if (level == null || player == null) {
            candidates.clear();
            target = null;
            return;
        }
        long time = level.getGameTime();
        if (Math.abs(time - gatheredAt) < GATHER_INTERVAL) {
            return;
        }
        gatheredAt = time;
        candidates.clear();
        Set<TrackConnection> seen = new HashSet<>();
        int chunks = SectionPos.blockToSectionCoord(NODE_RANGE) + 1;
        int cx = SectionPos.blockToSectionCoord(player.getBlockX()), cz = SectionPos.blockToSectionCoord(player.getBlockZ());
        for (int x = cx - chunks; x <= cx + chunks; x++) {
            for (int z = cz - chunks; z <= cz + chunks; z++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(x, z);
                if (chunk == null) {
                    continue;
                }
                for (BlockEntity entity : chunk.getBlockEntities().values()) {
                    if (entity instanceof TrackBlockEntity node && node.hasConnections()
                            && node.getBlockPos().distSqr(player.blockPosition()) <= NODE_RANGE * NODE_RANGE) {
                        for (TrackConnection connection : node.connections()) {
                            if (seen.add(connection)) {
                                candidates.add(new Candidate(connection, node.getBlockPos()));
                            }
                        }
                    }
                }
            }
        }
    }

    // Every frame: what the player aims at, and its outline.
    public static void onSubmitGeometry(SubmitCustomGeometryEvent event) {
        target = find();
        Target current = target;
        if (current == null) {
            return;
        }
        if (outlined != current.connection()) {
            outlined = current.connection();
            outline = outline(current.connection());
            crackMesh = null;
        }
        Vec3 camera = event.getLevelRenderState().cameraRenderState.pos;
        var gameRenderer = Minecraft.getInstance().gameRenderer;
        RenderType lines = gameRenderer.useImprovedTransparency() ? RenderTypes.linesTranslucentNoDepthWrite() : RenderTypes.linesTranslucent();
        float width = gameRenderer.gameRenderState().windowRenderState.appropriateLineWidth;
        int color = ARGB.black(102);
        float[] points = outline;
        PoseStack poseStack = event.getPoseStack();
        poseStack.pushPose();
        poseStack.translate(-camera.x, -camera.y, -camera.z);
        event.getSubmitNodeCollector().submitCustomGeometry(poseStack, lines, (pose, buffer) -> emitLines(pose, buffer, points, color, width));
        poseStack.popPose();
        int stage = CurveBreaking.stage(current.connection());
        if (stage >= 0) {
            submitCracks(event, current.connection(), stage, camera);
        }
    }

    // The crack texture of a stage over the curve's own faces, as vanilla draws it over a block being mined.
    private static void submitCracks(SubmitCustomGeometryEvent event, TrackConnection connection, int stage, Vec3 camera) {
        BlockPos primary = connection.primary();
        if (crackMesh == null) {
            crackMesh = TrackMesher.mesh(TrackRenderGeometry.connection(connection), TrackRenderGeometry.origin(primary));
        }
        TrackMesher.Mesh mesh = crackMesh;
        PoseStack poseStack = event.getPoseStack();
        poseStack.pushPose();
        poseStack.translate(primary.getX() - camera.x, primary.getY() - camera.y, primary.getZ() - camera.z);
        event.getSubmitNodeCollector().submitCustomGeometry(poseStack, ModelBakery.DESTROY_TYPES.get(stage), (pose, buffer) -> {
            float[] v = mesh.vertices();
            for (int q = 0; q < mesh.quadCount(); q++) {
                for (int corner = 0; corner < 4; corner++) {
                    int i = (q * 4 + corner) * TrackMesher.STRIDE;
                    buffer.addVertex(pose, v[i], v[i + 1], v[i + 2])
                            .setColor(-1)
                            .setUv(v[i + 3] / 16, v[i + 4] / 16)
                            .setOverlay(OverlayTexture.NO_OVERLAY)
                            .setLight(LightCoordsUtil.FULL_BRIGHT)
                            .setNormal(pose, v[i + 5], v[i + 6], v[i + 7]);
                }
            }
        });
        poseStack.popPose();
    }

    // The nearest curve along a look ray, up to maxDistance, and where the ray meets it, or null when there's none: for
    // the ghost, which aims further than the player reaches.
    public static @Nullable Target along(Vec3d eye, Vec3d look, double maxDistance) {
        Vec3 from = TrackNodes.toVec3(eye);
        AABB ray = new AABB(from, from.add(TrackNodes.toVec3(look).scale(maxDistance))).inflate(CurveHit.RADIUS);
        Target best = null;
        for (Candidate candidate : candidates) {
            if (!candidate.connection().bounds().intersects(ray)) {
                continue;
            }
            double distance = CurveHit.raycast(candidate.connection().path(), eye, look, maxDistance, CurveHit.RADIUS);
            if (!Double.isNaN(distance) && (best == null || distance < best.distance())) {
                best = new Target(candidate.connection(), candidate.node(), distance, eye.add(look.scale(distance)));
            }
        }
        return best;
    }

    private static @Nullable Target find() {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || candidates.isEmpty()) {
            return null;
        }
        float partialTick = minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(true);
        Vec3 eyeVec = player.getEyePosition(partialTick);
        Vec3 lookVec = player.getViewVector(partialTick);
        double reach = player.blockInteractionRange();
        // Only nearer than the block or entity the crosshair is on.
        HitResult hit = minecraft.hitResult;
        if (hit != null && hit.getType() != HitResult.Type.MISS) {
            reach = Math.min(reach, hit.getLocation().distanceTo(eyeVec));
        }
        AABB ray = new AABB(eyeVec, eyeVec.add(lookVec.scale(reach))).inflate(CurveHit.RADIUS);
        Vec3d eye = TrackNodes.toVec3d(eyeVec), look = TrackNodes.toVec3d(lookVec);
        Target best = null;
        for (Candidate candidate : candidates) {
            if (!candidate.connection().bounds().intersects(ray)) {
                continue;
            }
            double distance = CurveHit.raycast(candidate.connection().path(), eye, look, reach, CurveHit.RADIUS);
            if (!Double.isNaN(distance) && (best == null || distance < best.distance())) {
                best = new Target(candidate.connection(), candidate.node(), distance, eye.add(look.scale(distance)));
            }
        }
        return best;
    }

    // Vanilla's outline would show on the block behind the curve.
    public static void onExtractBlockOutline(ExtractBlockOutlineRenderStateEvent event) {
        if (target != null) {
            event.setCanceled(true);
        }
    }

    // Left-click on the aimed curve starts mining it (CurveBreaking), and keeps vanilla from mining the block behind;
    // middle-click picks the track item; and using track or a switch stand on it selects a start on the curve, or the
    // switch there (use).
    public static void onInteraction(InputEvent.InteractionKeyMappingTriggered event) {
        Target current = target;
        if (current == null) {
            return;
        }
        if (event.isAttack()) {
            CurveBreaking.onAttack(current);
            event.setSwingHand(true);
            event.setCanceled(true);
        } else if (event.isPickBlock()) {
            pickTrack();
            event.setCanceled(true);
        } else if (event.isUseItem() && use(current, event.getHand())) {
            event.setSwingHand(true);
            event.setCanceled(true);
        }
    }

    // Uses what's in a hand on the aimed curve (UseCurvePayload), when that's track with no start selected yet (with
    // one, using it builds what the ghost shows) or a switch stand; the server selects the start, or the switch. Not
    // while sneaking, which clears a selection. Says whether it did.
    private static boolean use(Target target, InteractionHand hand) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || player.isSecondaryUseActive()) {
            return false;
        }
        ItemStack stack = player.getItemInHand(hand);
        if (!(stack.is(ModItems.TRACK.get()) && TrackItem.selection(stack) == null) && !(stack.getItem() instanceof SwitchStandItem)) {
            return false;
        }
        TrackConnection connection = target.connection();
        BlockPos node = target.node(), other = connection.other(node);
        ClientPacketDistributor.sendToServer(new UseCurvePayload(hand == InteractionHand.MAIN_HAND, node, connection.leavingDir(node), other,
                connection.leavingDir(other)));
        return true;
    }

    // Selects track in the hotbar; in creative mode, puts some there when there's none.
    private static void pickTrack() {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.gameMode == null) {
            return;
        }
        Inventory inventory = player.getInventory();
        for (int slot = 0; slot < Inventory.getSelectionSize(); slot++) {
            if (inventory.getItem(slot).is(ModItems.TRACK.get())) {
                inventory.setSelectedSlot(slot);
                return;
            }
        }
        if (player.isCreative()) {
            int slot = inventory.getSuitableHotbarSlot();
            inventory.setSelectedSlot(slot);
            ItemStack track = new ItemStack(ModItems.TRACK.get());
            inventory.setItem(slot, track);
            // The creative inventory's slot numbers put the hotbar after the 36 others.
            minecraft.gameMode.handleCreativeModeItemAdd(track, 36 + slot);
        }
    }

    // The outline as line segments (x, y, z pairs, world coordinates): lines along the curve at each outline offset,
    // and across at both ends, just above the ties.
    private static float[] outline(TrackConnection connection) {
        double length = connection.path().length();
        int steps = Math.max(1, (int) Math.ceil(length / OUTLINE_STEP));
        Vec3d[][] lines = new Vec3d[OUTLINE_OFFSETS.length][steps + 1];
        for (int i = 0; i <= steps; i++) {
            double s = length * i / steps;
            Vec3d centre = connection.path().positionAt(s).add(new Vec3d(0, 0.01, 0));
            Vec3d across = TrackMesher.across(connection.path().tangentAt(s));
            for (int k = 0; k < OUTLINE_OFFSETS.length; k++) {
                lines[k][i] = centre.add(across.scale(OUTLINE_OFFSETS[k] / 16));
            }
        }
        List<Vec3d> segments = new ArrayList<>();
        for (Vec3d[] line : lines) {
            for (int i = 0; i < steps; i++) {
                segments.add(line[i]);
                segments.add(line[i + 1]);
            }
        }
        int last = OUTLINE_OFFSETS.length - 1;
        segments.add(lines[0][0]);
        segments.add(lines[last][0]);
        segments.add(lines[0][steps]);
        segments.add(lines[last][steps]);
        float[] out = new float[segments.size() * 3];
        for (int i = 0; i < segments.size(); i++) {
            out[i * 3] = (float) segments.get(i).x();
            out[i * 3 + 1] = (float) segments.get(i).y();
            out[i * 3 + 2] = (float) segments.get(i).z();
        }
        return out;
    }

    private static void emitLines(PoseStack.Pose pose, VertexConsumer buffer, float[] points, int color, float width) {
        for (int i = 0; i + 5 < points.length; i += 6) {
            float dx = points[i + 3] - points[i], dy = points[i + 4] - points[i + 1], dz = points[i + 5] - points[i + 2];
            float l = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (l < 1e-6F) {
                continue;
            }
            dx /= l;
            dy /= l;
            dz /= l;
            buffer.addVertex(pose, points[i], points[i + 1], points[i + 2]).setColor(color).setNormal(pose, dx, dy, dz).setLineWidth(width);
            buffer.addVertex(pose, points[i + 3], points[i + 4], points[i + 5]).setColor(color).setNormal(pose, dx, dy, dz).setLineWidth(width);
        }
    }
}
