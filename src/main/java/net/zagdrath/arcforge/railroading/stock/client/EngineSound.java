/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock.client;

import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.zagdrath.arcforge.railroading.registry.ModSounds;
import net.zagdrath.arcforge.railroading.stock.LocomotiveEntity;
import net.zagdrath.arcforge.railroading.train.Vehicle;

// A locomotive's engine, heard: one of two sounds that follow it about (StockEffects starts them). Both are made by
// tools/engine_sound_gen.py.
// - Running: a loop, from the moment the engine runs until a little after it's stopped. The loop is the engine at 525
//   rpm; it's played slower and faster by the throttle's notch, from the 315 rpm of an idle to the 900 of the last
//   notch, and quieter and louder with it, easing from one notch to the next as the engine picks up and falls off.
//   Stopped, it runs down and dies away.
// - Cranking: the engine being started, played through once, five seconds: the starter turning it over, its cylinders
//   catching, the starter dropping out, and the engine picking up to its idle. The engine runs from three seconds in,
//   which is how long a diesel takes to start, and the rest is it gathering itself: the running loop is held back
//   until the end of it and comes in under its fading. Opening the throttle before then cuts it short and brings the
//   loop in at once; so does stopping the engine.
public class EngineSound extends AbstractTickableSoundInstance {
    // The running loop's pitch at an idle and in the last notch (315 and 900 rpm of its own 525), its volume at each,
    // and how fast it eases between, as the share of the way there it goes each tick.
    private static final float IDLE_PITCH = 0.6F, FULL_PITCH = 1.714F, IDLE_VOLUME = 0.7F, FULL_VOLUME = 1.0F, EASE = 0.06F;
    // The cranking's volume: at this, its end is as loud as the loop at an idle (engine_sound_gen.py's IDLE_VOLUME is
    // the one over the other). And how fast it dies when it's cut short, as the share of itself it keeps each tick.
    private static final float CRANK_VOLUME = 1.0F, CUT = 0.8F;
    // How long the loop of an engine just started is held back, in ticks: until the cranking's last second.
    static final int HELD = 22;

    private final LocomotiveEntity locomotive;
    private final boolean cranking, own;
    private int held;

    // held: for a running loop, the ticks it waits, silent, for the cranking to play out. own: it's the locomotive
    // this client's player is driving. To its driver an engine isn't somewhere, it's all about them: it's heard at its
    // own loudness wherever they're listening from, which seen from outside is the camera, however far that's drawn
    // back and however fast it's swung round (StockCamera). To everyone else it's at the locomotive, fainter with
    // distance. Which of the two a sound is can't be changed once it's playing: StockEffects starts another.
    EngineSound(LocomotiveEntity locomotive, boolean cranking, int held, boolean own) {
        super((cranking ? ModSounds.ENGINE_CRANK : ModSounds.ENGINE_RUN).get(), SoundSource.NEUTRAL, SoundInstance.createUnseededRandom());
        this.locomotive = locomotive;
        this.cranking = cranking;
        this.held = held;
        this.own = own;
        relative = own;
        attenuation = own ? SoundInstance.Attenuation.NONE : SoundInstance.Attenuation.LINEAR;
        looping = !cranking;
        delay = 0;
        volume = cranking ? CRANK_VOLUME : held > 0 ? 0 : 0.05F;
        pitch = cranking ? 1 : IDLE_PITCH;
        follow();
    }

    LocomotiveEntity locomotive() {
        return locomotive;
    }

    boolean own() {
        return own;
    }

    // Takes up where another sound of the same engine left off, as loud and as high, and ends that one.
    void takeOver(EngineSound from) {
        volume = from.volume;
        pitch = from.pitch;
        held = from.held;
        from.stop();
    }

    // Where it's heard from: the locomotive, or for its driver, where they are (it's placed from the listener then).
    private void follow() {
        x = own ? 0 : locomotive.getX();
        y = own ? 0 : locomotive.getY() + 2;
        z = own ? 0 : locomotive.getZ();
    }

    @Override
    public boolean canStartSilent() {
        return true;
    }

    @Override
    public void tick() {
        int engine = locomotive.engine();
        if (locomotive.isRemoved() || cranking && engine == Vehicle.ENGINE_OFF) {
            stop();
            return;
        }
        follow();
        if (cranking) {
            // Running and given the throttle, it's the loop's to sound.
            if (engine == Vehicle.ENGINE_RUNNING && locomotive.throttle() > 0) {
                volume *= CUT;
                if (volume < 0.02F) {
                    stop();
                }
            }
            return;
        }
        boolean running = engine == Vehicle.ENGINE_RUNNING;
        if (held > 0 && running && locomotive.throttle() == 0) {
            held--;
            return;
        }
        held = 0;
        float notch = running ? locomotive.throttle() / (float) Vehicle.NOTCHES : 0;
        pitch += ((running ? Mth.lerp(notch, IDLE_PITCH, FULL_PITCH) : IDLE_PITCH * 0.85F) - pitch) * EASE;
        volume += ((running ? Mth.lerp(notch, IDLE_VOLUME, FULL_VOLUME) : 0) - volume) * EASE * (running ? 2 : 1);
        if (!running && volume < 0.02F) {
            stop();
        }
    }
}
