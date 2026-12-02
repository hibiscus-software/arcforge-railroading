/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock.client;

import java.util.HashMap;
import java.util.Map;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterParticleProvidersEvent;
import net.zagdrath.arcforge.railroading.registry.ModParticles;
import net.zagdrath.arcforge.railroading.stock.LocomotiveEntity;
import net.zagdrath.arcforge.railroading.stock.StockDefinition;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;
import net.zagdrath.arcforge.railroading.train.Vehicle;

// What a locomotive's engine looks and sounds like, on each client, each tick, from what the server says the engine is
// doing (LocomotiveEntity.engine) and where the throttle is:
// - its sound (EngineSound): cranking while it's started, then running, higher and louder notch by notch;
// - its exhaust (ExhaustParticle), out of the top of each stack its definition gives: thick white puffs while it's
//   cranked; a thin white haze at an idle; and with each notch more of it, faster, thicker and greyer, from white
//   through light grey in the middle notches to grey in the last.
public final class StockEffects {
    // The sounds playing, by the locomotive's entity's id.
    private static final Map<Integer, EngineSound> RUNNING = new HashMap<>(), CRANKING = new HashMap<>();
    // Exhaust from one stack: puffs a tick, how fast they leave it (in blocks a tick), how grey (1 white) and how thick,
    // each at an idle and in the last notch; and the same while the engine's being cranked.
    private static final float IDLE_PUFFS = 0.12F, FULL_PUFFS = 1.1F, CRANK_PUFFS = 0.7F;
    private static final float IDLE_RISE = 0.07F, FULL_RISE = 0.27F, CRANK_RISE = 0.1F;
    private static final float IDLE_SHADE = 1.0F, FULL_SHADE = 0.5F, CRANK_SHADE = 1.0F;
    private static final float IDLE_THICKNESS = 0.3F, FULL_THICKNESS = 0.8F, CRANK_THICKNESS = 0.7F;
    // How far a puff may start from the middle of its stack's mouth, in blocks.
    private static final double MOUTH = 0.1;

    private StockEffects() {}

    // The exhaust's sprites come with its particle type; a puff asked for through the type (the particle command) is
    // an idling one.
    public static void registerParticles(RegisterParticleProvidersEvent event) {
        event.registerSpriteSet(ModParticles.EXHAUST.get(), sprites -> {
            ExhaustParticle.setSprites(sprites);
            return (options, level, x, y, z, xSpeed, ySpeed, zSpeed, random) -> {
                ExhaustParticle.spawn(level, new Vec3(x, y, z), new Vec3(xSpeed, ySpeed, zSpeed), IDLE_SHADE, IDLE_THICKNESS);
                return null;
            };
        });
    }

    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        if (level == null) {
            RUNNING.clear();
            CRANKING.clear();
            return;
        }
        if (minecraft.isPaused()) {
            return;
        }
        RUNNING.values().removeIf(sound -> sound.isStopped() || sound.locomotive().isRemoved());
        CRANKING.values().removeIf(sound -> sound.isStopped() || sound.locomotive().isRemoved());
        for (Entity entity : level.entitiesForRendering()) {
            if (entity instanceof LocomotiveEntity locomotive && locomotive.engine() != Vehicle.ENGINE_OFF) {
                boolean cranking = locomotive.engine() == Vehicle.ENGINE_STARTING;
                heard(minecraft.getSoundManager(), cranking ? CRANKING : RUNNING, locomotive, cranking);
                smoke(minecraft, level, locomotive, cranking);
            }
        }
    }

    // Has a locomotive's loop playing: started if it isn't, or again if the sound engine dropped it (one it refused or
    // dropped never ticks again).
    private static void heard(SoundManager sounds, Map<Integer, EngineSound> playing, LocomotiveEntity locomotive, boolean cranking) {
        EngineSound sound = playing.get(locomotive.getId());
        if (sound != null && sound.locomotive() == locomotive && !sound.isStopped() && sounds.isActive(sound)) {
            return;
        }
        sound = new EngineSound(locomotive, cranking);
        playing.put(locomotive.getId(), sound);
        sounds.play(sound);
    }

    // A tick's exhaust from each of a locomotive's stacks.
    private static void smoke(Minecraft minecraft, ClientLevel level, LocomotiveEntity locomotive, boolean cranking) {
        StockDefinition definition = locomotive.definition();
        StockDefinition.Engine engine = definition == null ? null : definition.engine().orElse(null);
        if (engine == null || engine.exhausts().isEmpty()) {
            return;
        }
        float notch = cranking ? 0 : locomotive.throttle() / (float) Vehicle.NOTCHES;
        float puffs = cranking ? CRANK_PUFFS : Mth.lerp(notch, IDLE_PUFFS, FULL_PUFFS);
        float rise = cranking ? CRANK_RISE : Mth.lerp(notch, IDLE_RISE, FULL_RISE);
        float shade = cranking ? CRANK_SHADE : Mth.lerp(notch, IDLE_SHADE, FULL_SHADE);
        float thickness = cranking ? CRANK_THICKNESS : Mth.lerp(notch, IDLE_THICKNESS, FULL_THICKNESS);
        // Fewer for a player who's asked for fewer particles.
        ParticleStatus wanted = minecraft.options.particles().get();
        puffs *= wanted == ParticleStatus.MINIMAL ? 0.25F : wanted == ParticleStatus.DECREASED ? 0.5F : 1;
        // The way the locomotive is going, which its exhaust leaves it with.
        Vec3 carried = new Vec3(locomotive.getX() - locomotive.xo, locomotive.getY() - locomotive.yo, locomotive.getZ() - locomotive.zo);
        RandomSource random = level.getRandom();
        for (Vec3d exhaust : engine.exhausts()) {
            Vec3 mouth = locomotive.bodyPoint(exhaust);
            for (float left = puffs; left > 0 && (left >= 1 || random.nextFloat() < left); left--) {
                Vec3 at = mouth.add((random.nextDouble() - 0.5) * MOUTH, 0.05, (random.nextDouble() - 0.5) * MOUTH);
                Vec3 speed = carried.add((random.nextDouble() - 0.5) * 0.02, rise * (0.8 + random.nextDouble() * 0.4), (random.nextDouble() - 0.5) * 0.02);
                ExhaustParticle.spawn(level, at, speed, Mth.clamp(shade + (random.nextFloat() - 0.5F) * 0.06F, 0, 1), thickness);
            }
        }
    }
}
