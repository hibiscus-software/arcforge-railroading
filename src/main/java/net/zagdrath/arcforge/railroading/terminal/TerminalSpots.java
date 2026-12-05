/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.terminal;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.mojang.serialization.Codec;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;

// Where the spot blocks of a dimension's liquid terminals are, saved with it: so a new spot finds the rack it joins, and
// a controller and a marker find the spots they work.
public final class TerminalSpots extends SavedData {
    public static final Codec<TerminalSpots> CODEC = Codec.LONG.listOf().xmap(TerminalSpots::new, spots -> List.copyOf(spots.spots));
    public static final SavedDataType<TerminalSpots> TYPE = new SavedDataType<>(ArcforgeRailroading.id("terminal_spots"), TerminalSpots::new, CODEC);

    private final Set<Long> spots = new LinkedHashSet<>();

    public TerminalSpots() {}

    private TerminalSpots(List<Long> spots) {
        this.spots.addAll(spots);
    }

    public static TerminalSpots get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(TYPE);
    }

    public void add(BlockPos spot) {
        if (spots.add(spot.asLong())) {
            setDirty();
        }
    }

    public void remove(BlockPos spot) {
        if (spots.remove(spot.asLong())) {
            setDirty();
        }
    }

    // Those within so many blocks of a place, across and along (and 16 up or down), nearest first.
    public List<BlockPos> near(BlockPos at, int reach) {
        List<BlockPos> near = new ArrayList<>();
        for (long packed : spots) {
            BlockPos spot = BlockPos.of(packed);
            if (Math.abs(spot.getX() - at.getX()) <= reach && Math.abs(spot.getZ() - at.getZ()) <= reach && Math.abs(spot.getY() - at.getY()) <= 16) {
                near.add(spot);
            }
        }
        near.sort((a, b) -> Double.compare(a.distSqr(at), b.distSqr(at)));
        return near;
    }

    public List<BlockPos> all() {
        return spots.stream().map(BlockPos::of).toList();
    }
}
