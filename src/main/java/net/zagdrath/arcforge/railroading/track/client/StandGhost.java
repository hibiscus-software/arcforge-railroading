/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.client;

import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.data.AtlasIds;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.SubmitCustomGeometryEvent;
import net.zagdrath.arcforge.railroading.registry.ModItems;
import net.zagdrath.arcforge.railroading.track.SwitchStandItem;
import net.zagdrath.arcforge.railroading.track.SwitchStands;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.TrackSelection;
import net.zagdrath.arcforge.railroading.track.TrackTurnouts;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// While a player holds a switch stand with a switch selected (SwitchStandItem): a tile on the floor of every block the
// stand can go in (beside the switch's points, in line with them, on ground, SwitchStands), and a see-through stand in
// the one they aim at.
public final class StandGhost {
    private static final int VALID = 0x6CFF8A;
    private static final int TILE_ALPHA = Math.round(0.3F * 255);
    private static final int GHOST_ALPHA = Math.round(0.55F * 255);
    // How often the allowed blocks are worked out again, in ticks.
    private static final int REFRESH = 10;

    private record Allowed(TrackSelection selection, long at, List<BlockPos> blocks, TrackTurnouts.@Nullable Turnout turnout) {}

    private static @Nullable Allowed allowed;

    private StandGhost() {}

    public static void onSubmitGeometry(SubmitCustomGeometryEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        Level level = minecraft.level;
        TrackSelection selection = player == null ? null : selection(player);
        if (player == null || level == null || selection == null || selection.dimension() != level.dimension()) {
            allowed = null;
            return;
        }
        long time = level.getGameTime();
        Allowed current = allowed;
        if (current == null || !current.selection().equals(selection) || Math.abs(time - current.at()) >= REFRESH) {
            current = allowed(level, selection, time);
            allowed = current;
        }
        if (current.blocks().isEmpty() || current.turnout() == null) {
            return;
        }
        SubmitNodeCollector collector = event.getSubmitNodeCollector();
        PoseStack poseStack = event.getPoseStack();
        Vec3 camera = event.getLevelRenderState().cameraRenderState.pos;
        BlockPos origin = current.blocks().getFirst();
        List<BlockPos> blocks = current.blocks();
        poseStack.pushPose();
        poseStack.translate(origin.getX() - camera.x, origin.getY() - camera.y, origin.getZ() - camera.z);
        collector.submitCustomGeometry(poseStack, RenderTypes.debugQuads(), (pose, buffer) -> {
            for (BlockPos pos : blocks) {
                TrackGhost.tile(pose, buffer, pos.subtract(origin), TILE_ALPHA << 24 | VALID);
            }
        });
        poseStack.popPose();

        // The stand, see-through, in the allowed block aimed at.
        HitResult hit = minecraft.hitResult;
        if (!(hit instanceof BlockHitResult blockHit) || hit.getType() != HitResult.Type.BLOCK) {
            return;
        }
        BlockPos aimed = blockHit.getBlockPos();
        BlockPos target = level.getBlockState(aimed).canBeReplaced() ? aimed : aimed.relative(blockHit.getDirection());
        if (blockHit.getDirection() != Direction.UP && !level.getBlockState(aimed).canBeReplaced() || !blocks.contains(target)) {
            return;
        }
        TurnoutMesher.StandPlace place = TrackRenderGeometry.standPlace(current.turnout());
        if (place == null) {
            return;
        }
        Vec3d anchor = TrackNodes.anchor(target);
        double out = new Vec3d(anchor.x() - place.rod().x(), 0, anchor.z() - place.rod().z()).dot(place.across());
        Vec3d at = new Vec3d(place.rod().x(), target.getY() + TrackNodes.RAIL_BOTTOM, place.rod().z()).add(place.across().scale(out));
        int routes = current.turnout().routes().size();
        double lever = routes < 2 ? 0 : (double) current.turnout().setIndex() / (routes - 1);
        TrackMesher.Mesh mesh = SwitchStandMesher.mesh(at, place.forward(), place.across().scale(out >= 0 ? 1 : -1), lever,
                SwitchStandRenderer.normal(current.turnout()) ? 0 : 1, TrackRenderGeometry.origin(target));
        var atlas = minecraft.getAtlasManager().getAtlasOrThrow(AtlasIds.BLOCKS);
        TextureAtlasSprite[] sprites = new TextureAtlasSprite[TrackMesher.Texture.values().length];
        for (TrackMesher.Texture texture : TrackMesher.Texture.values()) {
            sprites[texture.ordinal()] = atlas.getSprite(TrackBlockEntityRenderer.texture(texture));
        }
        int color = GHOST_ALPHA << 24 | VALID;
        poseStack.pushPose();
        poseStack.translate(target.getX() - camera.x, target.getY() - camera.y, target.getZ() - camera.z);
        collector.submitCustomGeometry(poseStack, RenderTypes.entityTranslucent(sprites[0].atlasLocation()),
                (pose, buffer) -> TrackGhost.emit(pose, buffer, mesh, sprites, color));
        poseStack.popPose();
    }

    // The blocks a stand for the selected switch can go in: along the line through its head ties, both sides, where
    // SwitchStands allows it, the block is free and the ground under it will carry it.
    private static Allowed allowed(Level level, TrackSelection selection, long time) {
        TrackTurnouts.Turnout turnout = level.isLoaded(selection.pos()) ? TrackTurnouts.at(level, selection.pos(), selection.dir()) : null;
        TurnoutMesher.StandPlace place = turnout == null ? null : TrackRenderGeometry.standPlace(turnout);
        List<BlockPos> blocks = new ArrayList<>();
        if (place != null) {
            for (int side : new int[] {-1, 1}) {
                for (double out = SwitchStands.MIN_OUT; out <= SwitchStands.MAX_OUT + 1e-9; out += 0.25) {
                    for (double along = -0.75; along <= 0.75 + 1e-9; along += 0.25) {
                        Vec3d p = place.rod().add(place.across().scale(side * out)).add(place.forward().scale(along));
                        BlockPos pos = BlockPos.containing(p.x(), selection.pos().getY(), p.z());
                        if (!blocks.contains(pos) && !Double.isNaN(SwitchStands.out(level, turnout, pos)) && level.getBlockState(pos).canBeReplaced()
                                && level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)) {
                            blocks.add(pos);
                        }
                    }
                }
            }
        }
        return new Allowed(selection, time, blocks, turnout);
    }

    private static @Nullable TrackSelection selection(LocalPlayer player) {
        for (InteractionHand hand : InteractionHand.values()) {
            ItemStack stack = player.getItemInHand(hand);
            if (stack.is(ModItems.SWITCH_STAND.get())) {
                return SwitchStandItem.selection(stack);
            }
        }
        return null;
    }
}
