/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock.client;

import java.util.HashMap;
import java.util.Map;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RegisterParticleProvidersEvent;
import net.zagdrath.arcforge.railroading.registry.ModParticles;
import net.zagdrath.arcforge.railroading.stock.LocomotiveEntity;
import net.zagdrath.arcforge.railroading.stock.StockDefinition;
import net.zagdrath.arcforge.railroading.stock.StockFrame;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;
import net.zagdrath.arcforge.railroading.train.Vehicle;

// What a locomotive's engine looks and sounds like, on each client, each tick, from what the server says of the engine
// (what it's doing, how warm it is, how long it's been idling) and where the throttle is:
// - its sound (EngineSound): cranking while it's started, then running, higher and louder notch by notch;
// - its horn and its bell (SignalSound), while the server says the one is sounding and the other ringing;
// - its exhaust (ExhaustParticle), out of the top of each stack its definition gives. How much there is, and how fast
//   it leaves, goes with the throttle's notch. Its colour says how the engine's burning:
//   - white, and thick, from a cold engine: started cold, or idling cold. It thins and greys as the engine warms;
//   - a light grey haze from a warm engine at a steady load, in whatever notch;
//   - black for a couple of seconds whenever the throttle is opened a notch or more, the engine given more fuel than
//     it has air for yet: the more notches at once, the blacker;
//   - a slightly blue grey from a warm engine that's been left idling a long while, oil getting past its rings: it
//     comes on after a minute's idling and is all there after three.
//   What it's like is worked out each tick, but it's let out each frame, from where the stacks are drawn that frame:
//   a locomotive at speed goes a block or more in a tick, and puffs put down a tick apart would be a row of them
//   strung out behind it, not smoke out of its stacks. Moving, it lets out more of them too, enough to lie close
//   along its path.
public final class StockEffects {
    // The sounds playing, by the locomotive's entity's id.
    private static final Map<Integer, EngineSound> RUNNING = new HashMap<>(), CRANKING = new HashMap<>();
    // And each horn's held chord, while the horn sounds, and each bell.
    private static final Map<Integer, SignalSound> HORNS = new HashMap<>(), BELLS = new HashMap<>();
    // And each locomotive's throttle as it was last tick, and how black its exhaust is from having been opened.
    private static final Map<Integer, float[]> SURGES = new HashMap<>();
    // Each locomotive's exhaust as last worked out, and the part of a puff each owes from the frames before.
    private static final Map<Integer, Plume> PLUMES = new HashMap<>();

    // A locomotive's exhaust: puffs a tick from each stack, how fast they leave it, their colour and how thick they
    // are; and how much of a puff is owed.
    private static final class Plume {
        float puffs, rise, thickness, owed;
        final float[] colour = new float[3];
    }
    // Exhaust from one stack: puffs a tick and how fast they leave it (in blocks a tick), at an idle and in the last
    // notch; and the same while the engine's being cranked.
    private static final float IDLE_PUFFS = 0.12F, FULL_PUFFS = 1.1F, CRANK_PUFFS = 0.7F;
    private static final float IDLE_RISE = 0.07F, FULL_RISE = 0.27F, CRANK_RISE = 0.1F;
    // Its colours, as red, green and blue.
    private static final float[] WHITE = {1.0F, 1.0F, 1.0F}, LIGHT_GREY = {0.76F, 0.76F, 0.76F}, BLACK = {0.07F, 0.07F, 0.07F}, BLUE_GREY = {0.60F, 0.65F, 0.74F};
    // How thick it is: from a cold engine; from a warm one at an idle and in the last notch, a haze; after long idling;
    // and at its blackest.
    private static final float COLD_THICKNESS = 0.6F, IDLE_THICKNESS = 0.2F, FULL_THICKNESS = 0.38F, LONG_IDLE_THICKNESS = 0.4F, BLACK_THICKNESS = 0.9F;
    // How black each notch the throttle is opened makes it, what's left of that each tick after, and how many more
    // puffs there are at its blackest.
    private static final float SURGE = 0.6F, SURGE_FADES = 0.95F, SURGE_PUFFS = 1.5F;
    // Long idling: when its blue starts to show, and when it's all there, in seconds.
    private static final float LONG_IDLE = 60, LONGEST_IDLE = 180;
    // How far a puff may start from the middle of its stack's mouth, in blocks.
    private static final double MOUTH = 0.1;
    // Moving: how far apart along its path a stack's puffs are at most, in blocks, and the most a stack lets out in a
    // tick to keep them so.
    private static final float SPACING = 0.3F, MOST_PUFFS = 4;

    private StockEffects() {}

    // The exhaust's sprites come with its particle type; a puff asked for through the type (the particle command) is
    // a warm engine's haze.
    public static void registerParticles(RegisterParticleProvidersEvent event) {
        event.registerSpriteSet(ModParticles.EXHAUST.get(), sprites -> {
            ExhaustParticle.setSprites(sprites);
            return (options, level, x, y, z, xSpeed, ySpeed, zSpeed, random) -> {
                ExhaustParticle.spawn(level, new Vec3(x, y, z), new Vec3(xSpeed, ySpeed, zSpeed), 0, LIGHT_GREY[0], LIGHT_GREY[1], LIGHT_GREY[2], FULL_THICKNESS);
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
            HORNS.clear();
            BELLS.clear();
            SURGES.clear();
            PLUMES.clear();
            return;
        }
        if (minecraft.isPaused()) {
            return;
        }
        RUNNING.values().removeIf(sound -> sound.isStopped() || sound.locomotive().isRemoved());
        CRANKING.values().removeIf(sound -> sound.isStopped() || sound.locomotive().isRemoved());
        HORNS.values().removeIf(sound -> sound.isStopped() || sound.locomotive().isRemoved());
        BELLS.values().removeIf(sound -> sound.isStopped() || sound.locomotive().isRemoved());
        SURGES.keySet().removeIf(id -> level.getEntity(id) == null);
        PLUMES.keySet().removeIf(id -> !(level.getEntity(id) instanceof LocomotiveEntity locomotive) || locomotive.engine() == Vehicle.ENGINE_OFF);
        for (Entity entity : level.entitiesForRendering()) {
            if (!(entity instanceof LocomotiveEntity locomotive)) {
                continue;
            }
            signals(minecraft.getSoundManager(), locomotive);
            float surge = surge(locomotive);
            if (locomotive.engine() != Vehicle.ENGINE_OFF) {
                boolean cranking = locomotive.engine() == Vehicle.ENGINE_STARTING;
                heard(minecraft.getSoundManager(), cranking ? CRANKING : RUNNING, locomotive, cranking);
                smoke(minecraft, locomotive, cranking, surge);
            }
        }
    }

    // How black a locomotive's exhaust is this tick from its throttle having been opened: each notch it has just been
    // opened adds to it, and it fades. Nothing while the engine isn't running.
    private static float surge(LocomotiveEntity locomotive) {
        float[] state = SURGES.computeIfAbsent(locomotive.getId(), id -> new float[] {locomotive.throttle(), 0});
        int throttle = locomotive.throttle();
        boolean running = locomotive.engine() == Vehicle.ENGINE_RUNNING;
        state[1] = !running ? 0 : Math.min(1, state[1] * SURGE_FADES + SURGE * Math.max(0, throttle - state[0]));
        state[0] = throttle;
        return state[1];
    }

    // Has a locomotive's sound playing: started if it isn't, or again if the sound engine dropped it (one it refused or
    // dropped never ticks again).
    private static void heard(SoundManager sounds, Map<Integer, EngineSound> playing, LocomotiveEntity locomotive, boolean cranking) {
        LocalPlayer player = Minecraft.getInstance().player;
        boolean own = player != null && player.getVehicle() == locomotive;
        EngineSound sound = playing.get(locomotive.getId());
        boolean alive = sound != null && sound.locomotive() == locomotive && !sound.isStopped() && sounds.isActive(sound);
        // (Its driver hears it one way and everyone else another: when the player sits down in it or gets up, the
        // running loop is started over as the other, as loud and as high as it was. A start plays out as it began.)
        if (alive && (cranking || sound.own() == own)) {
            return;
        }
        // An engine heard being started has its running held back while that plays out.
        EngineSound started = cranking ? null : CRANKING.get(locomotive.getId());
        EngineSound next = new EngineSound(locomotive, cranking, started != null && !started.isStopped() && sounds.isActive(started) ? EngineSound.HELD : 0, own);
        if (alive) {
            next.takeOver(sound);
        }
        playing.put(locomotive.getId(), next);
        sounds.play(next);
    }

    // Has a locomotive's horn and its bell heard while they're going. The horn comes on with its start, and the loop of
    // its held chord with it, which waits for the start; let go, its end is played, and the loop dies away under that
    // by itself. The bell is a loop, which dies away by itself once the bell is turned off. As with the engine, a loop
    // the sound engine dropped is started again, and one whose locomotive the player has sat down in or got up from
    // is started over as its driver hears it, or as everyone else does.
    private static void signals(SoundManager sounds, LocomotiveEntity locomotive) {
        LocalPlayer player = Minecraft.getInstance().player;
        boolean own = player != null && player.getVehicle() == locomotive;
        int id = locomotive.getId();
        SignalSound horn = HORNS.get(id);
        boolean alive = horn != null && horn.locomotive() == locomotive && !horn.isStopped() && sounds.isActive(horn);
        if (locomotive.hornSounding()) {
            if (!alive || horn.own() != own) {
                SignalSound next = new SignalSound(locomotive, SignalSound.Part.HORN, own, horn == null);
                if (horn == null) {
                    sounds.play(new SignalSound(locomotive, SignalSound.Part.HORN_START, own, false));
                } else if (alive) {
                    next.takeOver(horn);
                }
                HORNS.put(id, next);
                sounds.play(next);
            }
        } else if (horn != null) {
            HORNS.remove(id);
            if (alive) {
                sounds.play(new SignalSound(locomotive, SignalSound.Part.HORN_END, own, false));
            }
        }
        SignalSound bell = BELLS.get(id);
        alive = bell != null && bell.locomotive() == locomotive && !bell.isStopped() && sounds.isActive(bell);
        if (locomotive.bellRinging() && (!alive || bell.own() != own)) {
            SignalSound next = new SignalSound(locomotive, SignalSound.Part.BELL, own, false);
            if (alive) {
                next.takeOver(bell);
            }
            BELLS.put(id, next);
            sounds.play(next);
        }
    }

    // What a locomotive's exhaust is like this tick.
    private static void smoke(Minecraft minecraft, LocomotiveEntity locomotive, boolean cranking, float surge) {
        StockDefinition definition = locomotive.definition();
        StockDefinition.Engine engine = definition == null ? null : definition.engine().orElse(null);
        if (engine == null || engine.exhausts().isEmpty()) {
            return;
        }
        Plume plume = PLUMES.computeIfAbsent(locomotive.getId(), id -> new Plume());
        float notch = cranking ? 0 : locomotive.throttle() / (float) Vehicle.NOTCHES;
        float warmth = locomotive.warmth();
        // How far into long idling it is: only a warm engine's shows, a cold one's being white whatever else.
        float idled = cranking || notch > 0 ? 0 : warmth * Mth.clamp((locomotive.idledSeconds() - LONG_IDLE) / (LONGEST_IDLE - LONG_IDLE), 0, 1);
        float puffs = (cranking ? CRANK_PUFFS : Mth.lerp(notch, IDLE_PUFFS, FULL_PUFFS)) * (1 + SURGE_PUFFS * surge);
        float rise = cranking ? CRANK_RISE : Mth.lerp(notch, IDLE_RISE, FULL_RISE);
        // Warm, a haze, bluer and thicker for long idling; cold, white and thick; and over both, the black of the
        // throttle just opened.
        float thickness = Mth.lerp(surge, Mth.lerp(warmth, COLD_THICKNESS, Mth.lerp(idled, Mth.lerp(notch, IDLE_THICKNESS, FULL_THICKNESS), LONG_IDLE_THICKNESS)), BLACK_THICKNESS);
        for (int channel = 0; channel < 3; channel++) {
            plume.colour[channel] = Mth.lerp(surge, Mth.lerp(warmth, WHITE[channel], Mth.lerp(idled, LIGHT_GREY[channel], BLUE_GREY[channel])), BLACK[channel]);
        }
        // Fewer for a player who's asked for fewer particles.
        ParticleStatus wanted = minecraft.options.particles().get();
        float share = wanted == ParticleStatus.MINIMAL ? 0.25F : wanted == ParticleStatus.DECREASED ? 0.5F : 1;
        // The way the locomotive is going, in blocks a tick: enough puffs to lie close along it.
        float moved = (float) Math.sqrt(Mth.square(locomotive.getX() - locomotive.xo) + Mth.square(locomotive.getY() - locomotive.yo) + Mth.square(locomotive.getZ() - locomotive.zo));
        plume.puffs = Math.max(puffs, Math.min(MOST_PUFFS, moved / SPACING)) * share;
        plume.rise = rise;
        plume.thickness = thickness;
    }

    // A frame's exhaust: from each stack of each locomotive with its engine going, what the time since the last frame
    // comes to, out of the stack's mouth where it's drawn this frame.
    public static void onRenderFrame(RenderFrameEvent.Pre event) {
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        float ticks = event.getPartialTick().getGameTimeDeltaTicks();
        if (level == null || minecraft.isPaused() || ticks <= 0 || PLUMES.isEmpty()) {
            return;
        }
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        // A frame that took long (the game held up) isn't made up for with a cloud.
        ticks = Math.min(ticks, 2);
        RandomSource random = level.getRandom();
        for (Map.Entry<Integer, Plume> entry : PLUMES.entrySet()) {
            Plume plume = entry.getValue();
            StockDefinition.Engine engine = level.getEntity(entry.getKey()) instanceof LocomotiveEntity locomotive && locomotive.definition() != null
                    ? locomotive.definition().engine().orElse(null) : null;
            if (engine == null) {
                continue;
            }
            LocomotiveEntity locomotive = (LocomotiveEntity) level.getEntity(entry.getKey());
            plume.owed += plume.puffs * ticks;
            int count = (int) plume.owed;
            plume.owed -= count;
            if (count == 0) {
                continue;
            }
            // The way the locomotive is going, which its exhaust leaves it with.
            Vec3 carried = new Vec3(locomotive.getX() - locomotive.xo, locomotive.getY() - locomotive.yo, locomotive.getZ() - locomotive.zo);
            Vec3 origin = locomotive.getPosition(partial);
            StockFrame frame = StockFrame.of(locomotive.drawnForward(0, partial));
            for (Vec3d exhaust : engine.exhausts()) {
                Vec3 mouth = origin.add(TrackNodes.toVec3(frame.point(exhaust.x() * StockDefinition.PX, exhaust.y() * StockDefinition.PX, exhaust.z() * StockDefinition.PX)));
                for (int puff = 0; puff < count; puff++) {
                    // Let out at some moment of the frame: that much risen since. (It left with the locomotive's own
                    // speed, so it's still over the stack.)
                    double since = random.nextDouble() * ticks;
                    Vec3 speed = carried.add((random.nextDouble() - 0.5) * 0.02, plume.rise * (0.8 + random.nextDouble() * 0.4), (random.nextDouble() - 0.5) * 0.02);
                    Vec3 at = mouth.add((random.nextDouble() - 0.5) * MOUTH, 0.05 + plume.rise * since, (random.nextDouble() - 0.5) * MOUTH);
                    // No two puffs quite the same shade.
                    float shade = 1 + (random.nextFloat() - 0.5F) * 0.08F;
                    ExhaustParticle.spawn(level, at, speed, partial, Math.min(1, plume.colour[0] * shade), Math.min(1, plume.colour[1] * shade),
                            Math.min(1, plume.colour[2] * shade), plume.thickness);
                }
            }
        }
    }
}
