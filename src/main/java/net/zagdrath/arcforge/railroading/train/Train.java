/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.train;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.UUIDUtil;
import net.zagdrath.arcforge.railroading.stock.StockDefinition;
import net.zagdrath.arcforge.railroading.stock.StockPose;
import net.zagdrath.arcforge.railroading.track.graph.TrackGraph;
import net.zagdrath.arcforge.railroading.track.graph.TrackStretch;

// Vehicles that move as one, from the front one back, at one speed along the track (for now a train is one vehicle:
// they don't couple yet). Each tick its speed changes with what pulls, holds and slows it, and its vehicles roll that
// far along the track, wherever it leads. It's part of its dimension's Trains.
//
// The physics are in real units, a block counting as a metre: forces in N, masses in kg, speed in m/s, forward (the way
// the front vehicle faces) positive.
public final class Train {
    public static final Codec<Train> CODEC = RecordCodecBuilder.create(i -> i.group(
            UUIDUtil.CODEC.fieldOf("id").forGetter(Train::id),
            Vehicle.CODEC.listOf(1, 1024).fieldOf("vehicles").forGetter(Train::vehicles),
            Codec.DOUBLE.optionalFieldOf("speed", 0.0).forGetter(Train::speed)
    ).apply(i, Train::new));

    // Seconds a tick.
    public static final double TICK = 1 / 20.0;
    private static final double GRAVITY = 9.81;
    // What a vehicle's weight is multiplied by for the drag of its wheels rolling, and for the grip of its brakes full on.
    private static final double ROLLING = 0.002, BRAKING = 0.12;
    // The air's drag on a vehicle, in N at 1 m/s, growing with the square of the speed.
    private static final double AIR = 6;
    // Below this speed, in m/s, a locomotive pulls as hard as from a stand: its power isn't the limit yet.
    private static final double CRAWL = 0.1;
    // How finely the last of a move is found when something stops it short: halved this many times.
    private static final int STOP_STEPS = 12;

    private final UUID id;
    private final List<Vehicle> vehicles;
    private double speed;

    public Train(Vehicle vehicle) {
        this(UUID.randomUUID(), List.of(vehicle), 0);
    }

    private Train(UUID id, List<Vehicle> vehicles, double speed) {
        this.id = id;
        this.vehicles = List.copyOf(vehicles);
        this.speed = speed;
        this.vehicles.forEach(vehicle -> vehicle.train = this);
    }

    public UUID id() {
        return id;
    }

    // Its vehicles, from the front.
    public List<Vehicle> vehicles() {
        return vehicles;
    }

    // Its speed in m/s, forward positive.
    public double speed() {
        return speed;
    }

    public void setSpeed(double speed) {
        this.speed = speed;
    }

    // One tick: the speed changes, and the train rolls. Says whether anything did change. A train with stock no data
    // pack has stays where it is.
    public boolean tick(HolderLookup.Provider registries, TrackGraph graph, Trains trains) {
        List<StockDefinition> definitions = new ArrayList<>();
        for (Vehicle vehicle : vehicles) {
            StockDefinition definition = vehicle.definition(registries);
            if (definition == null) {
                return false;
            }
            definitions.add(definition);
        }
        double before = speed;
        accelerate(definitions);
        if (speed == 0) {
            return before != 0;
        }
        double distance = speed * TICK;
        if (roll(registries, definitions, graph, trains, distance) != distance) {
            // The end of the track, or other stock: it stops there.
            speed = 0;
        }
        return true;
    }

    // Changes the speed by a tick of the forces on the train: its locomotives' pull, its weight on a slope, and against
    // whichever way it's moving (or would start to) its brakes and drag.
    private void accelerate(List<StockDefinition> definitions) {
        double mass = 0, pull = 0, hold = 0;
        for (int i = 0; i < vehicles.size(); i++) {
            Vehicle vehicle = vehicles.get(i);
            StockDefinition definition = definitions.get(i);
            double weight = definition.mass() * GRAVITY;
            mass += definition.mass();
            // The way it faces tips up on a climb, which its weight pulls it back down.
            pull -= weight * vehicle.pose().forward().y();
            hold += weight * (ROLLING + BRAKING * vehicle.brake() / Vehicle.NOTCHES) + AIR * speed * speed;
            if (definition.engine().isPresent() && vehicle.reverser() != 0 && vehicle.throttle() > 0) {
                StockDefinition.Engine engine = definition.engine().get();
                double notch = (double) vehicle.throttle() / Vehicle.NOTCHES;
                // Its speed the way it's pulling: up to a crawl it pulls its hardest, then as hard as its power gives,
                // and not at all above its top speed.
                double along = speed * vehicle.reverser();
                if (along < engine.maxSpeed()) {
                    pull += vehicle.reverser() * notch * Math.min(engine.tractiveEffort(), engine.power() / Math.max(along, CRAWL));
                }
            }
        }
        if (speed == 0) {
            if (Math.abs(pull) > hold) {
                speed = (pull - Math.signum(pull) * hold) / mass * TICK;
            }
            return;
        }
        double next = speed + (pull - Math.signum(speed) * hold) / mass * TICK;
        // Slowed through a stand, it stops: whether it sets off the other way is the next tick's question.
        speed = next * speed < 0 ? 0 : next;
    }

    // Rolls the train distance blocks along the track (back when negative), or as far that way as it can go: until a
    // wheel would leave the track, or it would run into other stock. Says how far it went.
    private double roll(HolderLookup.Provider registries, List<StockDefinition> definitions, TrackGraph graph, Trains trains, double distance) {
        List<StockPose> poses = rolled(registries, definitions, graph, trains, distance);
        double went = distance;
        if (poses == null) {
            went = 0;
            double stopped = distance;
            for (int step = 0; step < STOP_STEPS; step++) {
                double middle = (went + stopped) / 2;
                List<StockPose> shorter = rolled(registries, definitions, graph, trains, middle);
                if (shorter != null) {
                    went = middle;
                    poses = shorter;
                } else {
                    stopped = middle;
                }
            }
        }
        if (poses != null) {
            for (int i = 0; i < vehicles.size(); i++) {
                vehicles.get(i).setPose(poses.get(i));
            }
        }
        return poses == null ? 0 : went;
    }

    // How each vehicle stands after the train has rolled distance blocks, or null when it can't roll that far. Each
    // follows the track through where its own wheels are now, so a switch thrown under it doesn't part its trucks.
    private @Nullable List<StockPose> rolled(HolderLookup.Provider registries, List<StockDefinition> definitions, TrackGraph graph, Trains trains,
            double distance) {
        List<StockPose> poses = new ArrayList<>();
        for (int i = 0; i < vehicles.size(); i++) {
            StockDefinition definition = definitions.get(i);
            double length = definition.trucks().front().lead() - definition.trucks().rear().trail();
            TrackStretch stretch = TrackStretch.through(graph, vehicles.get(i).pose().axles(), 2 * length + Math.abs(distance) + 2,
                    Math.abs(distance) + 2);
            StockPose pose = stretch == null ? null : StockPose.at(stretch, definition, distance);
            if (pose == null || trains.occupied(registries, definition, pose, this)) {
                return null;
            }
            poses.add(pose);
        }
        return poses;
    }
}
