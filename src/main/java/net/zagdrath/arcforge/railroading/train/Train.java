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
import net.zagdrath.arcforge.railroading.track.graph.TrackPosition;
import net.zagdrath.arcforge.railroading.track.graph.TrackStretch;

// Vehicles coupled together, from the front one back, moving as one at one speed along the track. Forward is from the
// last towards the first; each vehicle may stand either way round in it (Vehicle.flipped). Each tick its speed changes with what
// pulls, holds and slows it, and its vehicles all roll that far along the one way through the track, wherever it
// leads. It's part of its dimension's Trains, which couple trains into one and part them again: a train's vehicles
// never change, a new train is made.
//
// The physics are in real units, a block counting as a metre: forces in N, masses in kg, speed in m/s, forward
// positive.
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
    // The share of its engine's power a locomotive has in each throttle notch, from closed to notch 8: little in the low
    // notches, as a diesel-electric's are.
    private static final double[] NOTCH_POWER = {0, 0.05, 0.12, 0.23, 0.36, 0.51, 0.67, 0.84, 1};
    // A notch stops pulling at its own top speed (see pull); over this last share of the way there its pull falls away.
    private static final double FADE = 0.25;
    // How finely the last of a move is found when something stops it short: halved this many times.
    private static final int STOP_STEPS = 12;

    private final UUID id;
    private final List<Vehicle> vehicles;
    private double speed;
    // Not saved: the speed it had when it was last stopped short, by the end of the track or by other stock, until
    // that's been asked for.
    private double struck;

    Train(List<Vehicle> vehicles, double speed) {
        this(UUID.randomUUID(), vehicles, speed);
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

    // The speed it had when it was stopped short since this was last asked, or 0 when it wasn't.
    double takeStruck() {
        double was = struck;
        struck = 0;
        return was;
    }

    // Whether one of its vehicles' couplers, its front one or its rear one, is coupled to the next vehicle in the train.
    public boolean coupled(Vehicle vehicle, boolean front) {
        int index = vehicles.indexOf(vehicle);
        // Its front faces the train's front unless it's flipped: that way its neighbour is the one before it.
        return front != vehicle.flipped() ? index > 0 : index >= 0 && index < vehicles.size() - 1;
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
            // The end of the track, or other stock: it stops there. (Against stock, the Trains couple it on.)
            struck = speed;
            speed = 0;
        }
        return true;
    }

    // Changes the speed by a tick of the forces on the train: its locomotives' pull, its weight on a slope, and against
    // whichever way it's moving (or would start to) its brakes and drag. With a locomotive in it, the hardest any of its
    // locomotives is braking is how hard every vehicle brakes; without one, each has its own brake.
    private void accelerate(List<StockDefinition> definitions) {
        int trainBrake = -1;
        for (int i = 0; i < vehicles.size(); i++) {
            if (definitions.get(i).engine().isPresent()) {
                trainBrake = Math.max(trainBrake, vehicles.get(i).brake());
            }
        }
        double mass = 0, pull = 0, hold = 0;
        for (int i = 0; i < vehicles.size(); i++) {
            Vehicle vehicle = vehicles.get(i);
            StockDefinition definition = definitions.get(i);
            double weight = definition.mass() * GRAVITY;
            int brake = trainBrake < 0 ? vehicle.brake() : trainBrake;
            mass += definition.mass();
            // The way it faces tips up on a climb, which its weight pulls it back down.
            pull -= weight * vehicle.pose().forward().y() * vehicle.facing();
            hold += weight * (ROLLING + BRAKING * brake / Vehicle.NOTCHES) + AIR * speed * speed;
            if (definition.engine().isPresent() && vehicle.reverser() != 0) {
                // The way it's pulling, along the train, and how hard at the train's speed that way.
                int way = vehicle.reverser() * vehicle.facing();
                pull += way * pull(definition.engine().get(), vehicle.throttle(), speed * way);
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

    // How hard an engine pulls, in N, in a throttle notch at a speed (in m/s, the way it's pulling). Each notch is a
    // share of the engine's hardest pull, a smaller share of its power, and a speed it won't pull beyond, an eighth of
    // the engine's top speed a notch: as on the real thing, where a notch sets how hard the engine works and how fast its
    // motors will turn, a locomotive on its own settles at a speed for its notch, a crawl in the first and its top speed
    // only in the last, and a train behind it, or a climb, settles it lower. From a stand it pulls its notch's hardest;
    // once it's moving, as hard as the notch's power gives at that speed; and near the notch's speed its pull falls away
    // to nothing.
    public static double pull(StockDefinition.Engine engine, int notch, double along) {
        if (notch <= 0) {
            return 0;
        }
        double share = (double) Math.min(notch, Vehicle.NOTCHES) / Vehicle.NOTCHES;
        double top = engine.maxSpeed() * share;
        if (along >= top) {
            return 0;
        }
        double effort = Math.min(engine.tractiveEffort() * share, engine.power() * NOTCH_POWER[Math.min(notch, Vehicle.NOTCHES)] / Math.max(along, CRAWL));
        return effort * Math.min(1, (top - along) / (FADE * top));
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

    // How each vehicle stands after the train has rolled distance blocks, or null when it can't roll that far. The
    // whole train follows one way through the track: on from its front wheel as the switches are set, and back from
    // there through where every other wheel is now, so a switch thrown under it parts neither a vehicle's trucks nor the
    // train. Each vehicle keeps its place along that way, and is stood on the track there.
    private @Nullable List<StockPose> rolled(HolderLookup.Provider registries, List<StockDefinition> definitions, TrackGraph graph, Trains trains,
            double distance) {
        // Every wheel from the front of the train back, facing forward, and which of them is each vehicle's own front
        // one.
        List<TrackPosition> wheels = new ArrayList<>();
        int[] lead = new int[vehicles.size()];
        double length = 0, longest = 0;
        for (int i = 0; i < vehicles.size(); i++) {
            Vehicle vehicle = vehicles.get(i);
            List<TrackPosition> axles = vehicle.pose().axles();
            if (!vehicle.flipped()) {
                lead[i] = wheels.size();
                wheels.addAll(axles);
            } else {
                for (TrackPosition axle : axles.reversed()) {
                    TrackPosition turned = graph.turned(axle);
                    if (turned == null) {
                        return null;
                    }
                    wheels.add(turned);
                }
                lead[i] = wheels.size() - 1;
            }
            double span = definitions.get(i).frontAhead() - definitions.get(i).rearAhead();
            length += span;
            longest = Math.max(longest, span);
        }
        TrackStretch stretch = TrackStretch.through(graph, wheels, length + 2 * longest + Math.abs(distance) + 4, Math.abs(distance) + 2);
        if (stretch == null) {
            return null;
        }
        TrackStretch back = stretch.turned();
        List<StockPose> poses = new ArrayList<>();
        for (int i = 0; i < vehicles.size(); i++) {
            StockDefinition definition = definitions.get(i);
            double at = stretch.offset(lead[i]) + distance;
            StockPose pose = Double.isNaN(at) ? null
                    : vehicles.get(i).flipped() ? StockPose.at(back, definition, -at) : StockPose.at(stretch, definition, at);
            if (pose == null || trains.occupied(registries, definition, pose, this)) {
                return null;
            }
            poses.add(pose);
        }
        return poses;
    }
}
