/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.registry;

import net.minecraft.core.registries.Registries;
import net.minecraft.sounds.SoundEvent;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;

// The mod's sounds. What each plays is in assets/arcforge_railroading/sounds.json: for now they're made of the game's
// own sounds, so a resource pack can give them recordings of the real thing.
public final class ModSounds {
    public static final DeferredRegister<SoundEvent> SOUND_EVENTS = DeferredRegister.create(Registries.SOUND_EVENT, ArcforgeRailroading.MODID);

    // Two couplers' knuckles closing on each other, and one being let go.
    public static final DeferredHolder<SoundEvent, SoundEvent> COUPLE = register("stock.couple");
    public static final DeferredHolder<SoundEvent, SoundEvent> UNCOUPLE = register("stock.uncouple");
    // A door of a stock swinging open, and shutting.
    public static final DeferredHolder<SoundEvent, SoundEvent> DOOR_OPEN = register("stock.door_open");
    public static final DeferredHolder<SoundEvent, SoundEvent> DOOR_CLOSE = register("stock.door_close");

    // A locomotive's engine running, a loop, and being started, three seconds of its starter cranking it and its
    // cylinders catching: heard a good way off. The clients play them, by what the engine is doing (the client's
    // EngineSound). tools/engine_sound_gen.py makes them.
    public static final DeferredHolder<SoundEvent, SoundEvent> ENGINE_RUN = SOUND_EVENTS.register("stock.engine_run",
            () -> SoundEvent.createFixedRangeEvent(ArcforgeRailroading.id("stock.engine_run"), 48));
    public static final DeferredHolder<SoundEvent, SoundEvent> ENGINE_CRANK = SOUND_EVENTS.register("stock.engine_crank",
            () -> SoundEvent.createFixedRangeEvent(ArcforgeRailroading.id("stock.engine_crank"), 32));

    // A locomotive's horn, which is three sounds: coming on, held (a loop), and let go, with its echo; and its bell
    // ringing, a loop. The clients play them, by what the server says of each locomotive (the client's SignalSound).
    // The horn is heard from as far off as a locomotive is seen from, the bell from a few dozen blocks: how far is
    // each sound's attenuation_distance in sounds.json, which these ranges repeat. tools/horn_bell_sound_gen.py makes
    // them.
    public static final DeferredHolder<SoundEvent, SoundEvent> HORN_START = SOUND_EVENTS.register("stock.horn_start",
            () -> SoundEvent.createFixedRangeEvent(ArcforgeRailroading.id("stock.horn_start"), 192));
    public static final DeferredHolder<SoundEvent, SoundEvent> HORN = SOUND_EVENTS.register("stock.horn",
            () -> SoundEvent.createFixedRangeEvent(ArcforgeRailroading.id("stock.horn"), 192));
    public static final DeferredHolder<SoundEvent, SoundEvent> HORN_END = SOUND_EVENTS.register("stock.horn_end",
            () -> SoundEvent.createFixedRangeEvent(ArcforgeRailroading.id("stock.horn_end"), 192));
    public static final DeferredHolder<SoundEvent, SoundEvent> BELL = SOUND_EVENTS.register("stock.bell",
            () -> SoundEvent.createFixedRangeEvent(ArcforgeRailroading.id("stock.bell"), 48));

    // A handle on a locomotive's control stand going into its next place.
    public static final DeferredHolder<SoundEvent, SoundEvent> LEVER = register("stock.lever");

    private ModSounds() {}

    private static DeferredHolder<SoundEvent, SoundEvent> register(String name) {
        return SOUND_EVENTS.register(name, () -> SoundEvent.createVariableRangeEvent(ArcforgeRailroading.id(name)));
    }

    public static void register(IEventBus modEventBus) {
        SOUND_EVENTS.register(modEventBus);
    }
}
