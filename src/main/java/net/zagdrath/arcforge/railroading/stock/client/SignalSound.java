/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock.client;

import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.zagdrath.arcforge.railroading.registry.ModSounds;
import net.zagdrath.arcforge.railroading.stock.LocomotiveEntity;

// A locomotive's horn and its bell, heard: sounds that follow it about (StockEffects starts them). All are made by
// tools/horn_bell_sound_gen.py.
// - The horn is three sounds. Its start, played through once as it comes on: its chimes speaking one after another
//   and climbing to their notes, twelve ticks, the last four fading. Its held chord, a loop, which waits silent
//   through the start's first eight ticks and comes in under its fading, and sounds for as long as the horn does. And
//   its end, played through once when the horn is let go, the chord sagging and dying away and its echo coming back,
//   while the loop (or the start, if that's as far as it had got) dies away under it.
// - The bell is a loop, for as long as the bell rings; turned off, it rings down in half a second.
// To the locomotive's own driver they're all about them, at one loudness wherever the camera is, as its engine is
// (EngineSound); to everyone else they're at the locomotive, fainter with distance: the horn to 192 blocks, the bell
// to 48 (sounds.json).
public class SignalSound extends AbstractTickableSoundInstance {
    // Which sound it is.
    enum Part {
        HORN_START, HORN, HORN_END, BELL
    }

    // How many ticks the horn's loop waits for its start, and how many it takes to come in.
    private static final int HORN_HELD = 8, HORN_RISE = 4;
    // How loud they are, at the locomotive and to its own driver: the horn as loud as the game plays anything, and
    // the bell well under it.
    private static final float HORN_VOLUME = 1.0F, BELL_VOLUME = 0.6F, OWN_HORN_VOLUME = 1.0F, OWN_BELL_VOLUME = 0.4F;
    // How fast they die away, as the share of itself each keeps a tick: the horn let go, and the bell turned off.
    private static final float HORN_CUT = 0.55F, BELL_CUT = 0.8F;

    private final LocomotiveEntity locomotive;
    private final Part part;
    private final boolean own;
    // How loud it is at its loudest, how many ticks a horn's loop has left to wait, and whether the horn has been let
    // go: once it has, this sound of it only dies away, though the horn sounds again.
    private final float full;
    private int held;
    private boolean letGo;

    // own: it's the locomotive this client's player is driving (see EngineSound). held: a horn's loop that waits for
    // the horn's start to play.
    SignalSound(LocomotiveEntity locomotive, Part part, boolean own, boolean held) {
        super(event(part), SoundSource.NEUTRAL, SoundInstance.createUnseededRandom());
        this.locomotive = locomotive;
        this.part = part;
        this.own = own;
        this.held = held ? HORN_HELD : 0;
        full = part == Part.BELL ? own ? OWN_BELL_VOLUME : BELL_VOLUME : own ? OWN_HORN_VOLUME : HORN_VOLUME;
        relative = own;
        attenuation = own ? SoundInstance.Attenuation.NONE : SoundInstance.Attenuation.LINEAR;
        looping = part == Part.HORN || part == Part.BELL;
        delay = 0;
        volume = held ? 0 : full;
        pitch = 1;
        follow();
    }

    private static SoundEvent event(Part part) {
        return (switch (part) {
            case HORN_START -> ModSounds.HORN_START;
            case HORN -> ModSounds.HORN;
            case HORN_END -> ModSounds.HORN_END;
            case BELL -> ModSounds.BELL;
        }).get();
    }

    LocomotiveEntity locomotive() {
        return locomotive;
    }

    boolean own() {
        return own;
    }

    // Takes up where another sound of the same horn or bell left off, as far in and as loud for what it is, and ends
    // that one.
    void takeOver(SignalSound from) {
        volume = from.volume / from.full * full;
        held = from.held;
        letGo = from.letGo;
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
        if (part == Part.HORN_END) {
            // It plays out where the horn was let go.
            return;
        }
        if (locomotive.isRemoved()) {
            stop();
            return;
        }
        follow();
        if (part == Part.BELL) {
            if (locomotive.bellRinging()) {
                volume = full;
            } else {
                volume *= BELL_CUT;
                if (volume < 0.02F) {
                    stop();
                }
            }
            return;
        }
        letGo |= !locomotive.hornSounding();
        if (letGo) {
            volume *= HORN_CUT;
            if (volume < 0.02F) {
                stop();
            }
        } else if (part == Part.HORN && held > 0) {
            held--;
        } else if (part == Part.HORN) {
            volume = Math.min(full, volume + full / HORN_RISE);
        }
    }
}
