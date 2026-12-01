/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.client;

import java.util.Arrays;

import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.data.AtlasIds;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.zagdrath.arcforge.railroading.track.SwitchStandBlockEntity;
import net.zagdrath.arcforge.railroading.track.SwitchStands;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.TrackTurnouts;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// Draws a switch stand (SwitchStandMesher) on its turnout's head-tie line, its lever over as far as the switch is set
// along its routes (left to right), swinging over smoothly when it's thrown, as the blades do.
public class SwitchStandRenderer implements BlockEntityRenderer<SwitchStandBlockEntity, SwitchStandRenderer.State> {
    // How long the lever takes to swing over, in ticks: as long as the blades take (TrackBlockEntityRenderer).
    private static final double THROW_TICKS = 10;

    public static class State extends BlockEntityRenderState {
        TrackBlockEntityRenderer.@Nullable Part part;
        final TextureAtlasSprite[] sprites = new TextureAtlasSprite[TrackMesher.Texture.values().length];
    }

    public SwitchStandRenderer(BlockEntityRendererProvider.Context context) {}

    @Override
    public State createRenderState() {
        return new State();
    }

    @Override
    public void extractRenderState(SwitchStandBlockEntity stand, State state, float partialTicks, Vec3 cameraPosition,
            ModelFeatureRenderer.@Nullable CrumblingOverlay breakProgress) {
        BlockEntityRenderer.super.extractRenderState(stand, state, partialTicks, cameraPosition, breakProgress);
        state.part = null;
        Level level = stand.getLevel();
        if (level == null) {
            return;
        }
        BlockPos pos = stand.getBlockPos();
        Vec3d anchor = TrackNodes.anchor(pos);
        Vec3d at = new Vec3d(anchor.x(), pos.getY() + TrackNodes.RAIL_BOTTOM, anchor.z());
        Vec3d forward, out;
        double lever = 0, target = 0;
        TrackTurnouts.Turnout turnout = SwitchStands.turnout(level, stand.node(), stand.dir());
        TurnoutMesher.StandPlace place = turnout == null ? null : TrackRenderGeometry.standPlace(turnout);
        if (place != null) {
            // On the head ties' line, as far out as its block.
            double across = at.subtract(place.rod()).dot(place.across());
            at = new Vec3d(place.rod().x(), at.y(), place.rod().z()).add(place.across().scale(across));
            forward = place.forward();
            out = place.across().scale(across >= 0 ? 1 : -1);
            int routes = turnout.routes().size();
            lever = routes < 2 ? 0 : (double) turnout.setIndex() / (routes - 1);
            target = normal(turnout) ? 0 : 1;
        } else {
            forward = stand.dir() == null ? new Vec3d(0, 0, 1) : stand.dir().unit();
            out = TrackMesher.across(forward).scale(stand.out());
        }
        // Swing over from where it was shown.
        double now = level.getGameTime() + partialTicks;
        if (Double.isNaN(stand.leverTo)) {
            stand.leverFrom = stand.leverTo = lever;
            stand.targetFrom = stand.targetTo = target;
        } else if (stand.leverTo != lever || stand.targetTo != target) {
            double t = eased(stand, now);
            stand.leverFrom = stand.leverFrom + (stand.leverTo - stand.leverFrom) * t;
            stand.targetFrom = stand.targetFrom + (stand.targetTo - stand.targetFrom) * t;
            stand.leverTo = lever;
            stand.targetTo = target;
            stand.leverStart = now;
        }
        double t = eased(stand, now);
        TrackMesher.Mesh mesh = SwitchStandMesher.mesh(at, forward, out, stand.leverFrom + (stand.leverTo - stand.leverFrom) * t,
                stand.targetFrom + (stand.targetTo - stand.targetFrom) * t, TrackRenderGeometry.origin(pos));
        int[] lights = new int[mesh.lightPoints().length];
        Arrays.fill(lights, LightCoordsUtil.getLightCoords(level, pos));
        state.part = new TrackBlockEntityRenderer.Part(mesh, lights, 0, 0, 0);
        var atlas = Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(AtlasIds.BLOCKS);
        for (TrackMesher.Texture texture : TrackMesher.Texture.values()) {
            state.sprites[texture.ordinal()] = atlas.getSprite(TrackBlockEntityRenderer.texture(texture));
        }
    }

    // How far through its swing the stand is at time now, eased in and out.
    private static double eased(SwitchStandBlockEntity stand, double now) {
        double t = Math.clamp((now - stand.leverStart) / THROW_TICKS, 0, 1);
        return t * t * (3 - 2 * t);
    }

    // Whether the turnout is set for its normal route: straight on, or with no straight route its first.
    static boolean normal(TrackTurnouts.Turnout turnout) {
        boolean straight = turnout.routes().stream().anyMatch(TrackTurnouts.Route::straight);
        return straight ? turnout.set().straight() : turnout.setIndex() == 0;
    }

    @Override
    public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        TrackBlockEntityRenderer.Part part = state.part;
        if (part == null) {
            return;
        }
        TextureAtlasSprite[] sprites = state.sprites.clone();
        collector.submitCustomGeometry(poseStack, RenderTypes.entitySolid(sprites[0].atlasLocation()),
                (pose, buffer) -> TrackBlockEntityRenderer.emit(pose, buffer, part, sprites));
    }

    // It sits on its turnout's head-tie line, up to a block along from its own.
    @Override
    public AABB getRenderBoundingBox(SwitchStandBlockEntity stand) {
        return new AABB(stand.getBlockPos()).inflate(1, 1, 1);
    }
}
