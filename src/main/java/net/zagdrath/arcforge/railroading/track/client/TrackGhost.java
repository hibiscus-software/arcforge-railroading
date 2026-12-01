/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.client;

import java.util.ArrayList;
import java.util.List;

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
import net.zagdrath.arcforge.railroading.track.TrackMessages;
import net.zagdrath.arcforge.railroading.track.TrackPlacement;
import net.zagdrath.arcforge.railroading.track.TrackSelection;
import net.zagdrath.arcforge.railroading.track.TrackSettings;
import net.zagdrath.arcforge.railroading.track.TrackTargeting;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// The ghost of the track the player would build: while they hold track with a start selected, every frame works out
// where their aim ends (TrackTargeting, up to maxLength away), plans it as the server will (TrackPlacement.plan) and
// draws the result see-through, green when it can be built and red with the reason when not, the block in the way
// outlined. The plan and mesh are kept while the aim stays on the same target, and planned again now and then in case
// the world changed. Using the item sends exactly what the ghost shows. The curve is the tightest the limits allow, with
// straight track filling the rest; holding sprint shows the widest instead (CurveFit.Size).
public final class TrackGhost {
    private static final int VALID = 0x6CFF8A;
    private static final int INVALID = 0xFF6464;
    private static final int ALPHA = Math.round(0.55F * 255);
    private static final int FULL_BRIGHT = 0xF000F0;
    // How often (ticks) a still aim is planned again, and the action bar shown again.
    private static final int REPLAN_INTERVAL = 10;
    private static final int MESSAGE_INTERVAL = 20;

    // What the current aim builds, meshed from the start node's block corner.
    private record Shown(TrackSelection selection, TrackTargeting.Target target, CurveFit.Size size, TrackPlacement.Plan plan, boolean valid,
            List<TrackMesher.Mesh> meshes, @Nullable BlockPos obstruction, Component message, long plannedAt) {}

    private static @Nullable Shown shown;
    private static @Nullable Component lastMessage;
    private static long messageAt;

    private TrackGhost() {}

    // Sends the shown track to the server when it can be built; otherwise its reason is already on the action bar.
    public static void confirm() {
        Shown current = shown;
        if (current != null && current.valid()) {
            ClientPacketDistributor.sendToServer(new PlaceTrackPayload(current.selection().pos(), current.selection().dir(),
                    current.target().pos(), current.target().dir(), current.size()));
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
        TrackTargeting.Target target = TrackTargeting.target(level, selection, hit, player.getYRot());
        if (target == null) {
            shown = null;
            return;
        }
        CurveFit.Size size = minecraft.options.keySprint.isDown() ? CurveFit.Size.WIDE : CurveFit.Size.TIGHT;
        Shown current = shown;
        long time = level.getGameTime();
        if (current == null || !current.selection().equals(selection) || !current.target().equals(target) || current.size() != size
                || Math.abs(time - current.plannedAt()) >= REPLAN_INTERVAL) {
            current = plan(level, player, selection, target, size, time);
            shown = current;
        }
        draw(event, current);
    }

    private static Shown plan(Level level, LocalPlayer player, TrackSelection selection, TrackTargeting.Target target, CurveFit.Size size,
            long time) {
        TrackPlacement.Plan plan = TrackPlacement.plan(level, selection.pos(), selection.dir(), target.pos(), target.dir(), size,
                TrackSettings.limits(), TrackSettings.blocksPerTrack());
        // The server also checks the player can pay; so does the ghost, to go red before they click.
        if (plan instanceof TrackPlacement.Build build && !player.isCreative() && TrackPlacement.countTrack(player.getInventory()) < build.items()) {
            plan = new TrackPlacement.Refused(new CurveFit.Invalid(CurveFit.Reason.ITEMS, build.items(), 0), null,
                    build.fit() instanceof CurveFit.Curve curve ? curve : null);
        }
        Vec3d origin = TrackRenderGeometry.origin(selection.pos());
        List<TrackMesher.Mesh> meshes = new ArrayList<>();
        return switch (plan) {
            case TrackPlacement.Build build -> {
                TrackConnection connection = build.connection();
                if (connection != null) {
                    meshes.add(TrackMesher.mesh(TrackRenderGeometry.connection(connection), origin));
                }
                build.blocks().forEach(block -> meshes.add(TrackMesher.mesh(TrackRenderGeometry.block(block.pos(), block.shape()), origin)));
                yield new Shown(selection, target, size, plan, true, meshes, null, TrackMessages.build(build, size), time);
            }
            case TrackPlacement.Refused refused -> {
                if (refused.curve() != null) {
                    meshes.add(TrackMesher.mesh(TrackMesher.Spec.whole(refused.curve().path()), origin));
                }
                yield new Shown(selection, target, size, plan, false, meshes, refused.at(), TrackMessages.refused(refused), time);
            }
        };
    }

    private static void draw(SubmitCustomGeometryEvent event, Shown current) {
        if (current.meshes().isEmpty() && current.obstruction() == null) {
            return;
        }
        SubmitNodeCollector collector = event.getSubmitNodeCollector();
        PoseStack poseStack = event.getPoseStack();
        Vec3 camera = event.getLevelRenderState().cameraRenderState.pos;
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

    private static void emit(PoseStack.Pose pose, VertexConsumer buffer, TrackMesher.Mesh mesh, TextureAtlasSprite[] sprites, int color) {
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
