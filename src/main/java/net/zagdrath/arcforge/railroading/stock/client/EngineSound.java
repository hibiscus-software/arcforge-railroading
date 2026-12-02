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
// - Cranking: the engine being started, played through once: three seconds of the starter turning it over and its
//   cylinders catching, which is how long a diesel takes to start, and then a tail that fades as the running loop comes
//   in under it. An engine stopped before it has started cuts it short.
public class EngineSound extends AbstractTickableSoundInstance {
    // The running loop's pitch at an idle and in the last notch (315 and 900 rpm of its own 525), its volume at each,
    // and how fast it eases between, as the share of the way there it goes each tick.
    private static final float IDLE_PITCH = 0.6F, FULL_PITCH = 1.714F, IDLE_VOLUME = 0.45F, FULL_VOLUME = 1.0F, EASE = 0.06F;
    // The cranking's volume: at this, its last second is as loud as the loop at an idle.
    private static final float CRANK_VOLUME = 0.9F;

    private final LocomotiveEntity locomotive;
    private final boolean cranking;

    EngineSound(LocomotiveEntity locomotive, boolean cranking) {
        super((cranking ? ModSounds.ENGINE_CRANK : ModSounds.ENGINE_RUN).get(), SoundSource.NEUTRAL, SoundInstance.createUnseededRandom());
        this.locomotive = locomotive;
        this.cranking = cranking;
        looping = !cranking;
        delay = 0;
        volume = cranking ? CRANK_VOLUME : 0.05F;
        pitch = cranking ? 1 : IDLE_PITCH;
        follow();
    }

    LocomotiveEntity locomotive() {
        return locomotive;
    }

    private void follow() {
        x = locomotive.getX();
        y = locomotive.getY() + 2;
        z = locomotive.getZ();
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
            return;
        }
        boolean running = engine == Vehicle.ENGINE_RUNNING;
        float notch = running ? locomotive.throttle() / (float) Vehicle.NOTCHES : 0;
        pitch += ((running ? Mth.lerp(notch, IDLE_PITCH, FULL_PITCH) : IDLE_PITCH * 0.85F) - pitch) * EASE;
        volume += ((running ? Mth.lerp(notch, IDLE_VOLUME, FULL_VOLUME) : 0) - volume) * EASE * (running ? 2 : 1);
        if (!running && volume < 0.02F) {
            stop();
        }
    }
}
