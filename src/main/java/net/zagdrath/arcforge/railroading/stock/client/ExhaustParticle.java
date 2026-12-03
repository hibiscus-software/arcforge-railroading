/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock.client;

import org.jspecify.annotations.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

// A puff of a locomotive's exhaust. It leaves the stack with the gas's own speed upward and the locomotive's along the
// track, and the air it's blown into takes both off it within a second or so: a plume from a moving locomotive lies
// back along the train. Hot, it goes on rising, slower as it cools, while the air stirs it about; and it spreads, fast
// at first, thinning as it does until it's gone. Its colour and how thick it is are what the engine was doing when it
// left (StockEffects): they don't change after.
//
// It's made straight into the particle engine, not through a particle type's options, which have no room for those; the
// type (ModParticles.EXHAUST) is there to bring its sprites, the game's own big smoke.
public class ExhaustParticle extends SingleQuadParticle {
    // The air's hold on it: what's left each tick of its speed across, and of its speed up.
    private static final double DRAG = 0.88, DRAG_UP = 0.93;
    // How hard the air stirs it, in blocks a tick each tick.
    private static final double STIR = 0.006;
    // How much thicker it is just out of the stack than once it has spread, and how many ticks that takes to pass.
    private static final float FRESH = 1.0F, FRESH_TICKS = 8;

    // The sprites it's drawn with, once the resource packs have loaded.
    private static @Nullable SpriteSet sprites;

    private final float startSize, endSize, startAlpha, spin;
    // How hard its heat lifts it when it's new, in blocks a tick each tick.
    private final double lift;

    // born: how far through a tick it's put in, 0 to 1. The game doesn't draw a new particle until its next tick, so
    // what's put where it is now is first seen a tick's travel behind what let it out: at a locomotive's speed, a block
    // behind the stack. So it's put where it will be at that tick, having gone on with its own speed for the rest of
    // this one, and it's drawn through the tick after as moving on from there.
    private ExhaustParticle(ClientLevel level, Vec3 at, Vec3 speed, float born, float red, float green, float blue, float thickness, TextureAtlasSprite sprite) {
        super(level, at.x, at.y, at.z, sprite);
        Vec3 first = at.add(speed.scale(1 - born));
        setPos(first.x + speed.x, first.y + speed.y, first.z + speed.z);
        xo = first.x;
        yo = first.y;
        zo = first.z;
        xd = speed.x;
        yd = speed.y;
        zd = speed.z;
        setColor(red, green, blue);
        startAlpha = thickness;
        alpha = Math.min(1, thickness * (1 + FRESH));
        lifetime = 70 + random.nextInt(50);
        // (A quad's size is half its width.) Out of a stack 6 px across, to a cloud two or three blocks wide.
        startSize = 0.16F + random.nextFloat() * 0.06F;
        endSize = 1.1F + random.nextFloat() * 0.7F;
        quadSize = startSize;
        lift = 0.0035 + random.nextDouble() * 0.002;
        roll = random.nextFloat() * Mth.TWO_PI;
        oRoll = roll;
        spin = (random.nextFloat() - 0.5F) * 0.04F;
        setSize(0.2F, 0.2F);
    }

    static void setSprites(SpriteSet set) {
        sprites = set;
    }

    // Puts a puff in the world: where, how fast it's going (in blocks a tick), how far through the tick it's put in (0
    // for one put in on the tick), its colour (each of red, green and blue from 0 to 1) and how thick (its opacity
    // once it's out of the stack).
    public static void spawn(ClientLevel level, Vec3 at, Vec3 speed, float born, float red, float green, float blue, float thickness) {
        if (sprites != null) {
            Minecraft.getInstance().particleEngine.add(new ExhaustParticle(level, at, speed, born, red, green, blue, thickness, sprites.get(level.getRandom())));
        }
    }

    @Override
    public void tick() {
        xo = x;
        yo = y;
        zo = z;
        oRoll = roll;
        if (age++ >= lifetime) {
            remove();
            return;
        }
        float life = (float) age / lifetime;
        xd = xd * DRAG + (random.nextDouble() - 0.5) * STIR;
        zd = zd * DRAG + (random.nextDouble() - 0.5) * STIR;
        yd = yd * DRAG_UP + lift * (1 - life);
        move(xd, yd, zd);
        roll += spin;
        // Spreading: most of it early. And thinning with the spreading, to nothing at the end.
        quadSize = Mth.lerp(1 - (1 - life) * (1 - life), startSize, endSize);
        // And at the stack's mouth, before it's spread at all, it's as thick again.
        alpha = Math.min(1, startAlpha * (1 - life) * (1 - life) * (1 + FRESH * Math.max(0, 1 - age / FRESH_TICKS)));
    }

    @Override
    public SingleQuadParticle.Layer getLayer() {
        return SingleQuadParticle.Layer.TRANSLUCENT;
    }
}
