/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.train;

import java.util.ArrayList;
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
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.registry.ModEntityTypes;
import net.zagdrath.arcforge.railroading.registry.ModSounds;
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
//
// Trains are coupled into one, and parted again, here: a train is never changed, its vehicles go into new ones. One
// that runs into another couples to it there.
public final class Trains extends SavedData {
    public static final Codec<Trains> CODEC = RecordCodecBuilder.create(i -> i.group(
            Train.CODEC.listOf().fieldOf("trains").forGetter(trains -> List.copyOf(trains.trains.values()))
    ).apply(i, Trains::new));
    public static final SavedDataType<Trains> TYPE = new SavedDataType<>(ArcforgeRailroading.id("trains"), Trains::new, CODEC);

    // Stock is in the way of other stock when their centre lines, each from a block inside one coupler's face to a
    // block inside the other's, come within two blocks: so end to end they may touch but not overlap, on lines side by
    // side (3 blocks apart at the least) they pass, and on lines that cross they don't.
    private static final double END_INSET = 1;
    // How far apart two couplers' faces may be and still couple, in blocks, and how nearly in line the two vehicles have
    // to be (the cosine of the angle between them).
    private static final double COUPLING_REACH = 0.5, COUPLING_LINE = 0.9;
    // How far apart they are at the most when one has run into the other.
    private static final double CONTACT = 0.05;
    // How often the track under a vehicle is checked, in ticks, and how many checks in a row have to find it gone: track
    // the graph hasn't caught up with (it joins a tick after its chunk loads) is only missing once.
    private static final int TRACK_CHECK_INTERVAL = 20;
    private static final int TRACK_CHECKS = 2;

    // What using a coupler did.
    public enum Coupling {
        COUPLED,
        UNCOUPLED,
        // Nothing was coupled there, and there's nothing near enough to couple to.
        NOTHING
    }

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
        put(List.of(vehicle), 0);
        show(level, vehicle);
        return vehicle;
    }

    // Takes one vehicle off the track. Those that were coupled ahead of it and behind it carry on as trains of their own.
    // Its entity goes too.
    public void remove(HolderLookup.Provider registries, Vehicle vehicle) {
        Train train = vehicle.train();
        if (trains.remove(train.id()) == null) {
            return;
        }
        int index = train.vehicles().indexOf(vehicle);
        park(registries, put(train.vehicles().subList(0, index), train.speed()));
        park(registries, put(train.vehicles().subList(index + 1, train.vehicles().size()), train.speed()));
        StockEntity entity = vehicle.entity;
        vehicle.entity = null;
        if (entity != null && !entity.isRemoved()) {
            entity.discard();
        }
        setDirty();
    }

    // Makes these vehicles, front first, a train, with speed along the list as it's given. A list whose vehicles at both
    // ends face backwards is turned end for end, so that a train's front is the way its vehicles face where it can be.
    // Null for no vehicles.
    private @Nullable Train put(List<Vehicle> vehicles, double speed) {
        if (vehicles.isEmpty()) {
            return null;
        }
        List<Vehicle> ordered = new ArrayList<>(vehicles);
        if (ordered.getFirst().flipped() && ordered.getLast().flipped()) {
            ordered = new ArrayList<>(ordered.reversed());
            ordered.forEach(vehicle -> vehicle.setFlipped(!vehicle.flipped()));
            speed = -speed;
        }
        Train train = new Train(ordered, speed);
        trains.put(train.id(), train);
        setDirty();
        return train;
    }

    // A train left without a locomotive has no air for its brakes, and they go full on.
    private static void park(HolderLookup.Provider registries, @Nullable Train train) {
        if (train == null) {
            return;
        }
        for (Vehicle vehicle : train.vehicles()) {
            StockDefinition definition = vehicle.definition(registries);
            if (definition != null && definition.engine().isPresent()) {
                return;
            }
        }
        train.vehicles().forEach(vehicle -> vehicle.setControls(0, 0, Vehicle.NOTCHES));
    }

    // Coupling.

    // Works the coupler at one end of a vehicle, its front or its rear: coupled to the next vehicle of its train, it
    // lets go, and the train parts there; free, it couples to stock standing against it, and the two trains become one.
    // Each is heard where the couplers are.
    public Coupling work(ServerLevel level, Vehicle vehicle, boolean front) {
        HolderLookup.Provider registries = level.registryAccess();
        StockDefinition definition = vehicle.definition(registries);
        if (definition == null) {
            return Coupling.NOTHING;
        }
        Train train = vehicle.train();
        int index = train.vehicles().indexOf(vehicle);
        // Whether this end of the vehicle is towards its train's front.
        boolean ahead = front != vehicle.flipped();
        Vec3d at = vehicle.face(definition, front);
        if (train.coupled(vehicle, front)) {
            uncouple(registries, train, ahead ? index : index + 1);
            sound(level, at, ModSounds.UNCOUPLE.get());
            return Coupling.UNCOUPLED;
        }
        Meeting meeting = meeting(registries, train, at, vehicle.pose().forward(), COUPLING_REACH);
        if (meeting == null) {
            return Coupling.NOTHING;
        }
        couple(registries, train, ahead, meeting.train(), meeting.front());
        sound(level, at, ModSounds.COUPLE.get());
        return Coupling.COUPLED;
    }

    // Works the coupler nearest a point, within reach of it: for a player on foot, who has no locomotive's end to mean.
    public Coupling workNear(ServerLevel level, Vec3d point, double reach) {
        Vehicle nearest = null;
        boolean nearestFront = false;
        double nearestDistance = reach;
        for (Train train : trains.values()) {
            for (Vehicle vehicle : train.vehicles()) {
                StockDefinition definition = vehicle.definition(level.registryAccess());
                for (boolean front : new boolean[] {true, false}) {
                    // A coupler is a little over a block above the rail top.
                    double distance = definition == null ? reach : vehicle.face(definition, front).add(new Vec3d(0, 1.1, 0)).distanceTo(point);
                    if (distance < nearestDistance) {
                        nearest = vehicle;
                        nearestFront = front;
                        nearestDistance = distance;
                    }
                }
            }
        }
        return nearest == null ? Coupling.NOTHING : work(level, nearest, nearestFront);
    }

    // Another train's end: the train, and whether it's its front.
    private record Meeting(Train train, boolean front) {}

    // The end of another train that's against a coupler's face, within reach of it and in line with the vehicle facing
    // forward there. Null when there's none.
    private @Nullable Meeting meeting(HolderLookup.Provider registries, Train train, Vec3d at, Vec3d forward, double reach) {
        for (Train other : trains.values()) {
            if (other == train) {
                continue;
            }
            for (boolean otherFront : new boolean[] {true, false}) {
                Vehicle end = otherFront ? other.vehicles().getFirst() : other.vehicles().getLast();
                StockDefinition endDefinition = end.definition(registries);
                // The train's front end is its first vehicle's own front, its rear end its last one's own rear, unless
                // that vehicle is flipped.
                if (endDefinition != null && end.face(endDefinition, otherFront != end.flipped()).distanceTo(at) <= reach
                        && Math.abs(end.pose().forward().dot(forward)) >= COUPLING_LINE) {
                    return new Meeting(other, otherFront);
                }
            }
        }
        return null;
    }

    // A train has been stopped short, going at struck: if it was by running into another train's end, the two couple
    // there, as couplers do when they meet, and go on together with what the one brought to both.
    private void meet(ServerLevel level, Train train, double struck) {
        HolderLookup.Provider registries = level.registryAccess();
        boolean front = struck > 0;
        Vehicle end = front ? train.vehicles().getFirst() : train.vehicles().getLast();
        StockDefinition definition = end.definition(registries);
        if (definition == null) {
            return;
        }
        Vec3d at = end.face(definition, front != end.flipped());
        Meeting meeting = meeting(registries, train, at, end.pose().forward(), CONTACT);
        if (meeting != null) {
            train.setSpeed(struck);
            couple(registries, train, front, meeting.train(), meeting.front());
            sound(level, at, ModSounds.COUPLE.get());
        }
    }

    private static void sound(ServerLevel level, Vec3d at, SoundEvent sound) {
        level.playSound(null, at.x(), at.y() + 1, at.z(), sound, SoundSource.NEUTRAL, 1.0F, 1.0F);
    }

    // Joins two trains into one, by an end of each (its front or its rear). The new train's speed is what the two, as
    // heavy as they are, had between them.
    public Train couple(HolderLookup.Provider registries, Train a, boolean aFront, Train b, boolean bFront) {
        trains.remove(a.id());
        trains.remove(b.id());
        // From a's far end to the ends that meet, then on to b's far end: a turned round if it's its front that meets,
        // b if it's its rear.
        List<Vehicle> vehicles = new ArrayList<>(turned(a, aFront));
        vehicles.addAll(turned(b, !bFront));
        double massA = mass(registries, a), massB = mass(registries, b);
        double speed = ((aFront ? -a.speed() : a.speed()) * massA + (bFront ? b.speed() : -b.speed()) * massB) / (massA + massB);
        Train train = put(vehicles, speed);
        return train;
    }

    // A train's vehicles in order, or with turn from its rear to its front, each then facing the other way.
    private static List<Vehicle> turned(Train train, boolean turn) {
        if (!turn) {
            return train.vehicles();
        }
        List<Vehicle> vehicles = train.vehicles().reversed();
        vehicles.forEach(vehicle -> vehicle.setFlipped(!vehicle.flipped()));
        return vehicles;
    }

    private static double mass(HolderLookup.Provider registries, Train train) {
        double mass = 0;
        for (Vehicle vehicle : train.vehicles()) {
            StockDefinition definition = vehicle.definition(registries);
            mass += definition == null ? 1 : definition.mass();
        }
        return mass;
    }

    // Parts a train in two before its vehicle at index, each part keeping its speed.
    public void uncouple(HolderLookup.Provider registries, Train train, int index) {
        if (index <= 0 || index >= train.vehicles().size() || trains.remove(train.id()) == null) {
            return;
        }
        park(registries, put(train.vehicles().subList(0, index), train.speed()));
        park(registries, put(train.vehicles().subList(index, train.vehicles().size()), train.speed()));
    }

    // Whether stock standing as pose says would be in the way of stock that's there (not counting the train except, when
    // it's the one moving).
    public boolean occupied(HolderLookup.Provider registries, StockDefinition definition, StockPose pose, @Nullable Train except) {
        Vec3d[] line = line(definition, pose);
        for (Train train : trains.values()) {
            if (train == except) {
                continue;
            }
            for (Vehicle other : train.vehicles()) {
                StockDefinition otherDefinition = other.definition(registries);
                if (otherDefinition == null) {
                    continue;
                }
                Vec3d[] otherLine = line(otherDefinition, other.pose());
                if (CurveHit.segmentDistance(line[0], line[1], otherLine[0], otherLine[1]) < 2 * END_INSET) {
                    return true;
                }
            }
        }
        return false;
    }

    // A stock's centre line, from END_INSET inside its front coupler's face to as far inside its rear one's.
    private static Vec3d[] line(StockDefinition definition, StockPose pose) {
        double inset = Math.min(END_INSET, (definition.frontAhead() - definition.rearAhead()) / 2);
        return new Vec3d[] {pose.origin().add(pose.forward().scale(definition.frontAhead() - inset)),
                pose.origin().add(pose.forward().scale(definition.rearAhead() + inset))};
    }

    // One tick of every train, and of what shows them.
    public void tick(ServerLevel level) {
        TrackGraph graph = TrackGraph.get(level);
        for (Train train : trains()) {
            if (!trains.containsKey(train.id())) {
                // Coupled onto another this tick.
                continue;
            }
            if (train.tick(level.registryAccess(), graph, this)) {
                setDirty();
            }
            double struck = train.takeStruck();
            if (struck != 0) {
                meet(level, train, struck);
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
            entity.show(vehicle);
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
        if (vehicle.definition(level.registryAccess()) == null || vehicle.train == null || !trains.containsKey(vehicle.train.id())) {
            return;
        }
        TrackGraph graph = TrackGraph.get(level);
        if (vehicle.pose().axles().stream().allMatch(axle -> graph.locate(axle) != null)) {
            vehicle.trackChecksFailed = 0;
        } else if (++vehicle.trackChecksFailed >= TRACK_CHECKS) {
            remove(level.registryAccess(), vehicle);
            Vec3d at = vehicle.pose().origin();
            level.addFreshEntity(new ItemEntity(level, at.x(), at.y(), at.z(), StockItem.stack(vehicle.stock())));
        }
    }
}
