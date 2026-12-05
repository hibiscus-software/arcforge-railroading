/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.train;

import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LightBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.zagdrath.arcforge.railroading.stock.StockDefinition;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// A locomotive's lit lamps light the world. The game has no light that moves, so they do it with its light blocks:
// unseen, in the air the way a lamp faces, put there while the lamp is lit and taken away when the locomotive has
// moved on, its lamp is switched off, or it's gone. A headlight, front or rear, lights the track ahead of it: dim, a
// little way; bright, a long way, with a block of light every few blocks out. A ditch light lights the ground just
// ahead and to its own side.
//
// Only air is ever taken for one, and only a light block is ever taken away: nothing a player built is touched, and a
// lamp that faces a wall lights nothing. Where each one is is kept with the trains (Trains.lit) and saved, so none is
// left behind, whatever happens to the locomotive.
public final class TrainLights {
    // A headlight's blocks of light: how far out from its lens each is, in blocks, and how bright, dim and bright.
    private static final double[] DIM_REACH = {2.5}, BRIGHT_REACH = {2.5, 8, 14, 20};
    private static final int[] DIM_LEVELS = {10}, BRIGHT_LEVELS = {15, 15, 15, 14};
    // How high above the rail a headlight's blocks of light are, at the most, in blocks.
    private static final double BEAM = 2.5;
    // A ditch light's one: how far ahead of its lens and how far out to its side, in blocks, and how bright.
    private static final double DITCH_AHEAD = 2, DITCH_ASIDE = 1.5;
    private static final int DITCH_DIM = 8, DITCH_BRIGHT = 13;
    // Where a block of light goes when where it's wanted isn't air: as far above or below as this, the nearest first.
    private static final int[] SHIFTS = {0, 1, -1, 2};

    private TrainLights() {}

    // One tick: works out where light is wanted, takes away what's lit and no longer wanted, and lights what's wanted
    // and isn't lit. What's in a chunk that isn't loaded waits until it is. Says whether lit changed.
    public static boolean tick(ServerLevel level, Collection<Train> trains, Map<Long, Integer> lit) {
        Map<Long, Integer> wanted = new HashMap<>();
        for (Train train : trains) {
            for (Vehicle vehicle : train.vehicles()) {
                StockDefinition definition = vehicle.lights() == 0 || vehicle.entity() == null ? null : vehicle.definition(level.registryAccess());
                if (definition != null) {
                    wanted(level, vehicle, definition, lit, wanted);
                }
            }
        }
        boolean changed = false;
        for (Iterator<Map.Entry<Long, Integer>> each = lit.entrySet().iterator(); each.hasNext();) {
            Map.Entry<Long, Integer> entry = each.next();
            BlockPos pos = BlockPos.of(entry.getKey());
            if (wanted.containsKey(entry.getKey()) || !level.isLoaded(pos)) {
                continue;
            }
            if (level.getBlockState(pos).is(Blocks.LIGHT)) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
            each.remove();
            changed = true;
        }
        for (Map.Entry<Long, Integer> entry : wanted.entrySet()) {
            BlockPos pos = BlockPos.of(entry.getKey());
            Integer now = lit.get(entry.getKey());
            if (entry.getValue().equals(now) || !level.isLoaded(pos)) {
                continue;
            }
            BlockState state = level.getBlockState(pos);
            if (now != null ? state.is(Blocks.LIGHT) : state.isAir()) {
                level.setBlock(pos, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, entry.getValue()), Block.UPDATE_CLIENTS);
                lit.put(entry.getKey(), entry.getValue());
            } else if (now != null) {
                // (Something else has taken its place.)
                lit.remove(entry.getKey());
            }
            changed |= now != null || lit.containsKey(entry.getKey());
        }
        return changed;
    }

    // Adds where a vehicle's lit lamps want light, and how bright: the brightest, where two want the same block.
    private static void wanted(ServerLevel level, Vehicle vehicle, StockDefinition definition, Map<Long, Integer> lit, Map<Long, Integer> wanted) {
        for (StockDefinition.Light light : definition.lights()) {
            int to = vehicle.light(light.set());
            if (to == StockDefinition.Lights.OFF) {
                continue;
            }
            boolean bright = to == StockDefinition.Lights.BRIGHT;
            if (light.set() == StockDefinition.Lights.DITCH) {
                // Out to its own side: the left one's to the left.
                Vec3d aside = new Vec3d(Math.signum(light.at().x()), 0, 0);
                Vec3d at = light.at().add(light.facing().scale(DITCH_AHEAD / StockDefinition.PX)).add(aside.scale(DITCH_ASIDE / StockDefinition.PX));
                want(level, vehicle.pose().point(at), bright ? DITCH_BRIGHT : DITCH_DIM, lit, wanted);
                continue;
            }
            double[] reach = bright ? BRIGHT_REACH : DIM_REACH;
            int[] levels = bright ? BRIGHT_LEVELS : DIM_LEVELS;
            for (int i = 0; i < reach.length; i++) {
                // (No higher than BEAM: a headlight is high on the locomotive, and it's the track it lights.)
                Vec3d out = light.at().add(light.facing().scale(reach[i] / StockDefinition.PX));
                want(level, vehicle.pose().point(new Vec3d(out.x(), Math.min(out.y(), BEAM / StockDefinition.PX), out.z())), levels[i], lit, wanted);
            }
        }
    }

    // Wants light at a point: in the block it's in, or the nearest above or below that's air (or is lit already).
    private static void want(ServerLevel level, Vec3d point, int brightness, Map<Long, Integer> lit, Map<Long, Integer> wanted) {
        BlockPos at = BlockPos.containing(point.x(), point.y(), point.z());
        if (!level.isLoaded(at)) {
            return;
        }
        for (int shift : SHIFTS) {
            BlockPos pos = at.above(shift);
            long key = pos.asLong();
            BlockState state = level.getBlockState(pos);
            if (lit.containsKey(key) ? state.is(Blocks.LIGHT) : state.isAir()) {
                wanted.merge(key, brightness, Math::max);
                return;
            }
        }
    }
}
