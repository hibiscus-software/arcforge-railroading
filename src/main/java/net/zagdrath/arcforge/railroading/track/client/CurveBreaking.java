/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.client;

import org.jspecify.annotations.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.zagdrath.arcforge.railroading.network.BreakConnectionPayload;
import net.zagdrath.arcforge.railroading.registry.ModBlocks;
import net.zagdrath.arcforge.railroading.track.TrackBlock;
import net.zagdrath.arcforge.railroading.track.TrackConnection;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// Mining a curve, as a block is mined: holding attack on it fills a progress bar at the speed the held tool mines its
// node's block, slowed by SLOWER as a curve is a lot of track. Hit sounds and particles come off the aimed point, and
// cracks show on the curve (CurveTargeting draws them). When it's full the break request goes to the server, which
// checks the aim again. In creative mode a click breaks it at once, with vanilla's delay between breaks while held.
public final class CurveBreaking {
    // How many times longer a curve takes than its node's block.
    private static final float SLOWER = 4;
    // Ticks between hit sounds, and between creative breaks while attack is held.
    private static final int HIT_SOUND_INTERVAL = 4;
    private static final int CREATIVE_DELAY = 5;

    private static @Nullable TrackConnection breaking;
    private static float progress;
    private static int ticks;
    private static long creativeBrokeAt = Long.MIN_VALUE;

    private CurveBreaking() {}

    // The crack stage (0 to 9) to draw on connection, or -1 when it isn't being mined.
    public static int stage(TrackConnection connection) {
        return connection.equals(breaking) && progress > 0 ? Math.min(9, (int) (progress * 10)) : -1;
    }

    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        ClientLevel level = minecraft.level;
        CurveTargeting.Target target = CurveTargeting.target();
        if (player == null || level == null || target == null || minecraft.gui.screen() != null || !minecraft.options.keyAttack.isDown()
                || !player.getAbilities().mayBuild || player.isCreative()) {
            reset();
            return;
        }
        TrackConnection connection = target.connection();
        if (!connection.equals(breaking)) {
            reset();
            breaking = connection;
        }
        // A curve held by a joint is mined as one held by a track block is: a joint itself can't be.
        BlockState state = TrackNodes.isJoint(level, target.node()) ? ModBlocks.TRACK.get().defaultBlockState() : level.getBlockState(target.node());
        if (!(state.getBlock() instanceof TrackBlock)) {
            reset();
            return;
        }
        Vec3d hit = target.point();
        if (ticks % HIT_SOUND_INTERVAL == 0) {
            SoundType sound = state.getSoundType(level, target.node(), player);
            level.playLocalSound(hit.x(), hit.y(), hit.z(), sound.getHitSound(), SoundSource.BLOCKS, (sound.getVolume() + 1) / 8,
                    sound.getPitch() * 0.5F, false);
        }
        ticks++;
        progress += state.getDestroyProgress(player, level, target.node()) / SLOWER;
        level.addParticle(new BlockParticleOption(ParticleTypes.BLOCK, state), hit.x() + (level.getRandom().nextDouble() - 0.5) * 0.4,
                hit.y() + 0.1, hit.z() + (level.getRandom().nextDouble() - 0.5) * 0.4, 0, 0, 0);
        player.swing(InteractionHand.MAIN_HAND, player.getMainHandItem().getAttackAnimation(), false);
        if (progress >= 1) {
            send(target);
            reset();
        }
    }

    // A left-click on the aimed curve. In creative mode it breaks now; otherwise holding attack mines it (onClientTick).
    public static void onAttack(CurveTargeting.Target target) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || !player.isCreative()) {
            return;
        }
        long time = minecraft.level.getGameTime();
        if (Math.abs(time - creativeBrokeAt) >= CREATIVE_DELAY) {
            creativeBrokeAt = time;
            send(target);
        }
    }

    private static void send(CurveTargeting.Target target) {
        TrackConnection connection = target.connection();
        BlockPos node = target.node(), other = connection.other(node);
        ClientPacketDistributor.sendToServer(new BreakConnectionPayload(node, connection.leavingDir(node), other, connection.leavingDir(other)));
        CurveTargeting.clear();
    }

    private static void reset() {
        breaking = null;
        progress = 0;
        ticks = 0;
    }
}
