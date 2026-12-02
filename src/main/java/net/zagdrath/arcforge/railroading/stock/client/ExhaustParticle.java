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

    // The sprites it's drawn with, once the resource packs have loaded.
    private static @Nullable SpriteSet sprites;

    private final float startSize, endSize, startAlpha, spin;
    // How hard its heat lifts it when it's new, in blocks a tick each tick.
    private final double lift;
    // How much of its first tick it has: one let out part way through a tick goes only the rest of that tick's way.
    private final double first;

    private ExhaustParticle(ClientLevel level, Vec3 at, Vec3 speed, float first, float red, float green, float blue, float thickness, TextureAtlasSprite sprite) {
        super(level, at.x, at.y, at.z, sprite);
        this.first = first;
        xd = speed.x;
        yd = speed.y;
        zd = speed.z;
        setColor(red, green, blue);
        startAlpha = thickness;
        alpha = thickness;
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

    // Puts a puff in the world: where, how fast it's going (in blocks a tick), how much of the tick it's put in is left
    // (1 for one put in on the tick), its colour (each of red, green and blue from 0 to 1) and how thick (its opacity
    // when new).
    public static void spawn(ClientLevel level, Vec3 at, Vec3 speed, float first, float red, float green, float blue, float thickness) {
        if (sprites != null) {
            Minecraft.getInstance().particleEngine.add(new ExhaustParticle(level, at, speed, first, red, green, blue, thickness, sprites.get(level.getRandom())));
        }
    }

    @Override
    public void tick() {
        xo = x;
        yo = y;
        zo = z;
        oRoll = roll;
        double share = age == 0 ? first : 1;
        if (age++ >= lifetime) {
            remove();
            return;
        }
        float life = (float) age / lifetime;
        xd = xd * DRAG + (random.nextDouble() - 0.5) * STIR;
        zd = zd * DRAG + (random.nextDouble() - 0.5) * STIR;
        yd = yd * DRAG_UP + lift * (1 - life);
        move(xd * share, yd * share, zd * share);
        roll += spin;
        // Spreading: most of it early. And thinning with the spreading, to nothing at the end.
        quadSize = Mth.lerp(1 - (1 - life) * (1 - life), startSize, endSize);
        alpha = startAlpha * (1 - life) * (1 - life);
    }

    @Override
    public SingleQuadParticle.Layer getLayer() {
        return SingleQuadParticle.Layer.TRANSLUCENT;
    }
}
