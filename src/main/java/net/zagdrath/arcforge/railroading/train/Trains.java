/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.train;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.registry.ModEntityTypes;
import net.zagdrath.arcforge.railroading.stock.StockDefinition;
import net.zagdrath.arcforge.railroading.stock.StockEntity;
import net.zagdrath.arcforge.railroading.stock.StockItem;
import net.zagdrath.arcforge.railroading.stock.StockPose;
import net.zagdrath.arcforge.railroading.track.geom.CurveHit;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;
import net.zagdrath.arcforge.railroading.track.graph.TrackGraph;

// The trains of one dimension, saved with it, as its track graph is: they run on the graph, so they keep going where no
// chunk is loaded. Every tick each train moves (Train.tick), and each vehicle whose chunk is loaded is given an entity to
// show it (StockEntity), which goes again when the chunk does. The entities aren't saved: the trains are.
public final class Trains extends SavedData {
    public static final Codec<Trains> CODEC = RecordCodecBuilder.create(i -> i.group(
            Train.CODEC.listOf().fieldOf("trains").forGetter(trains -> List.copyOf(trains.trains.values()))
    ).apply(i, Trains::new));
    public static final SavedDataType<Trains> TYPE = new SavedDataType<>(ArcforgeRailroading.id("trains"), Trains::new, CODEC);

    // How close two stocks' centre lines may come: nearer than this and they're on the same track, or on tracks that
    // cross. Lines side by side are 3 blocks apart at the least.
    private static final double CLEARANCE = 2;
    // How often the track under a vehicle is checked, in ticks, and how many checks in a row have to find it gone: track
    // the graph hasn't caught up with (it joins a tick after its chunk loads) is only missing once.
    private static final int TRACK_CHECK_INTERVAL = 20;
    private static final int TRACK_CHECKS = 2;

    private final Map<UUID, Train> trains = new LinkedHashMap<>();

    public Trains() {}

    private Trains(List<Train> trains) {
        trains.forEach(train -> this.trains.put(train.id(), train));
    }

    public static Trains get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(TYPE);
    }

    public static void register(IEventBus gameBus) {
        gameBus.addListener(Trains::onLevelTick);
    }

    // After the track graph has taken in the tick's changes (TrackGraphs listens first).
    private static void onLevelTick(LevelTickEvent.Post event) {
        if (event.getLevel() instanceof ServerLevel level) {
            get(level).tick(level);
        }
    }

    public Collection<Train> trains() {
        return List.copyOf(trains.values());
    }

    // Stands new stock on the track as a train of its own, and shows it if its chunk is loaded.
    public Vehicle add(ServerLevel level, ResourceKey<StockDefinition> stock, StockPose pose) {
        Vehicle vehicle = new Vehicle(stock, pose);
        Train train = new Train(vehicle);
        trains.put(train.id(), train);
        setDirty();
        show(level, vehicle);
        return vehicle;
    }

    // Takes a vehicle, and with it its train, off the track. Its entity goes too.
    public void remove(Vehicle vehicle) {
        if (trains.remove(vehicle.train().id()) == null) {
            return;
        }
        for (Vehicle each : vehicle.train().vehicles()) {
            StockEntity entity = each.entity;
            each.entity = null;
            if (entity != null && !entity.isRemoved()) {
                entity.discard();
            }
        }
        setDirty();
    }

    // Whether stock standing as pose says would be in the way of stock that's there (not counting the train except, when
    // it's the one moving): the two measured as the lines between their couplers' faces.
    public boolean occupied(HolderLookup.Provider registries, StockDefinition definition, StockPose pose, @Nullable Train except) {
        Vec3d front = pose.origin().add(pose.forward().scale(definition.frontAhead()));
        Vec3d rear = pose.origin().add(pose.forward().scale(definition.rearAhead()));
        for (Train train : trains.values()) {
            if (train == except) {
                continue;
            }
            for (Vehicle other : train.vehicles()) {
                StockDefinition otherDefinition = other.definition(registries);
                StockPose stands = other.pose();
                if (otherDefinition != null && CurveHit.segmentDistance(front, rear, stands.origin().add(stands.forward().scale(otherDefinition.frontAhead())),
                        stands.origin().add(stands.forward().scale(otherDefinition.rearAhead()))) < CLEARANCE) {
                    return true;
                }
            }
        }
        return false;
    }

    // One tick of every train, and of what shows them.
    public void tick(ServerLevel level) {
        TrackGraph graph = TrackGraph.get(level);
        for (Train train : trains()) {
            if (train.tick(level.registryAccess(), graph, this)) {
                setDirty();
            }
            for (Vehicle vehicle : train.vehicles()) {
                if (show(level, vehicle) && (level.getGameTime() + vehicle.id().hashCode()) % TRACK_CHECK_INTERVAL == 0) {
                    checkTrack(level, vehicle);
                }
            }
        }
    }

    // Keeps a vehicle's entity in step with it: there, standing as the vehicle does, while the vehicle's chunk is
    // loaded, and gone while it isn't. Says whether the chunk is loaded.
    private boolean show(ServerLevel level, Vehicle vehicle) {
        Vec3d at = vehicle.pose().origin();
        boolean loaded = level.areEntitiesLoaded(ChunkPos.pack(BlockPos.containing(at.x(), at.y(), at.z())));
        StockEntity entity = vehicle.entity;
        if (entity != null && (entity.isRemoved() || entity.level() != level)) {
            entity = vehicle.entity = null;
        }
        if (!loaded) {
            if (entity != null) {
                vehicle.entity = null;
                entity.discard();
            }
            return false;
        }
        if (entity != null) {
            entity.show(vehicle.pose());
            return true;
        }
        StockDefinition definition = vehicle.definition(level.registryAccess());
        entity = definition == null ? null : ModEntityTypes.of(definition.kind()).create(level, EntitySpawnReason.LOAD);
        if (entity != null) {
            vehicle.entity = entity;
            entity.bind(vehicle);
            level.addFreshEntity(entity);
        }
        return true;
    }

    // With the track gone from under an axle, a vehicle comes off as its item: at the second check in a row that finds
    // it gone. Stock whose definition is missing is left as it is, for the data pack to come back. Run every
    // TRACK_CHECK_INTERVAL ticks for vehicles in loaded chunks; public for tests.
    public void checkTrack(ServerLevel level, Vehicle vehicle) {
        if (vehicle.definition(level.registryAccess()) == null) {
            return;
        }
        TrackGraph graph = TrackGraph.get(level);
        if (vehicle.pose().axles().stream().allMatch(axle -> graph.locate(axle) != null)) {
            vehicle.trackChecksFailed = 0;
        } else if (++vehicle.trackChecksFailed >= TRACK_CHECKS) {
            remove(vehicle);
            Vec3d at = vehicle.pose().origin();
            level.addFreshEntity(new ItemEntity(level, at.x(), at.y(), at.z(), StockItem.stack(vehicle.stock())));
        }
    }
}
