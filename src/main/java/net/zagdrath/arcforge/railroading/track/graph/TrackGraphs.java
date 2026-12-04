/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.graph;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.TrackShape;

// Keeps each dimension's TrackGraph up to date: the track block and its block entity report every change (placed,
// broken, curves added or removed, a line laid across), and track the graph doesn't know reports itself when its chunk
// loads. The changes are applied at the end of the level's tick, after everything that tick has built.
public final class TrackGraphs {
    private TrackGraphs() {}

    public static void register(IEventBus gameBus) {
        gameBus.addListener(TrackGraphs::onLevelTick);
    }

    // The track at pos changed.
    public static void changed(Level level, BlockPos pos) {
        if (level instanceof ServerLevel serverLevel) {
            TrackGraph.get(serverLevel).dirty.add(pos.immutable());
        }
    }

    // The track at pos was loaded: reported as a change when the graph doesn't have it yet.
    public static void loaded(Level level, BlockPos pos) {
        if (level instanceof ServerLevel serverLevel) {
            TrackShape shape = TrackNodes.shapeAt(level, pos);
            TrackGraph graph = TrackGraph.get(serverLevel);
            if (shape != null ? !graph.knows(pos, shape) : TrackNodes.isJoint(level, pos) && !graph.isVertex(pos)) {
                graph.dirty.add(pos.immutable());
            }
        }
    }

    // Applies the changes waiting in a level now (the end of its tick does this too).
    public static void flush(ServerLevel level) {
        TrackGraph graph = TrackGraph.get(level);
        if (graph.dirty.isEmpty()) {
            return;
        }
        List<BlockPos> changes = new ArrayList<>(graph.dirty);
        graph.dirty.clear();
        for (BlockPos pos : changes) {
            if (level.isLoaded(pos)) {
                graph.apply(level, pos);
            }
        }
    }

    private static void onLevelTick(LevelTickEvent.Post event) {
        if (event.getLevel() instanceof ServerLevel level) {
            flush(level);
        }
    }
}
