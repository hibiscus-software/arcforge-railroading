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
import net.zagdrath.arcforge.railroading.config.RailroadingConfig;
import net.zagdrath.arcforge.railroading.stock.StockDefinition;
import net.zagdrath.arcforge.railroading.stock.StockPose;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;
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
    // How fast an engine warms to its working heat, as the share of the way from cold it goes each tick: idling, which
    // takes it five minutes, and working at its whole power, which takes one. And how fast one that's off cools: twenty
    // minutes from its working heat to cold.
    private static final double WARMS_IDLING = 1.0 / 6000, WARMS_WORKING = 1.0 / 1200, COOLS = 1.0 / 24000;
    // How finely the last of a move is found when something stops it short: halved this many times.
    private static final int STOP_STEPS = 12;
    // How closely a vehicle is drawn up to the one ahead of it, in blocks; how many steps that's given; and how far
    // along the track from where it was it may be moved to do it.
    private static final double DRAWN = 1e-7, DRAW_REACH = 2;
    // How far a vehicle is moved to see which way its coupler goes, in blocks.
    private static final double WAY = 1e-3;
    private static final int DRAW_STEPS = 12;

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

    // Where its leading wheel is going forward, or going back, facing that way. Null when the graph doesn't have the
    // track it's on.
    public @Nullable TrackPosition leading(TrackGraph graph, boolean forward) {
        Vehicle vehicle = forward ? vehicles.getFirst() : vehicles.getLast();
        List<TrackPosition> axles = vehicle.pose().axles();
        // Its own front axle leads when its front is that way, and faces that way already; otherwise its rear one, which
        // faces the other.
        return vehicle.flipped() != forward ? axles.getFirst() : graph.turned(axles.getLast());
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
        boolean burnt = accelerate(definitions);
        if (speed == 0) {
            return before != 0 || burnt;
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
    // locomotives is braking is how hard every vehicle brakes; without one, each has its own brake. Its locomotives' engines
    // run for the tick too: says whether any burnt fuel out of its tank.
    private boolean accelerate(List<StockDefinition> definitions) {
        int trainBrake = -1;
        for (int i = 0; i < vehicles.size(); i++) {
            if (definitions.get(i).engine().isPresent()) {
                trainBrake = Math.max(trainBrake, vehicles.get(i).brake());
            }
        }
        double mass = 0, pull = 0, hold = 0;
        boolean burnt = false;
        for (int i = 0; i < vehicles.size(); i++) {
            Vehicle vehicle = vehicles.get(i);
            StockDefinition definition = definitions.get(i);
            // A tank for a load weighs what's in it too, and so does cargo. (A locomotive's weight is with its fuel and
            // water aboard.)
            double loaded = definition.mass() + definition.tank().map(tank -> tank.weight(vehicle.fluid(), vehicle.fluidAmount())).orElse(0.0)
                    + definition.cargo().map(cargo -> cargo.weight(vehicle.cargoFull())).orElse(0.0);
            double weight = loaded * GRAVITY;
            int brake = trainBrake < 0 ? vehicle.brake() : trainBrake;
            mass += loaded;
            // The way it faces tips up on a climb, which its weight pulls it back down.
            pull -= weight * vehicle.pose().forward().y() * vehicle.facing();
            hold += weight * (ROLLING + BRAKING * brake / Vehicle.NOTCHES) + AIR * speed * speed;
            if (definition.engine().isPresent()) {
                // The way it's pulling, along the train, and how hard at the train's speed that way.
                int way = vehicle.reverser() * vehicle.facing();
                StockDefinition.Engine engine = definition.engine().get();
                int was = vehicle.engine();
                pull += way * run(vehicle, engine, speed * way);
                burnt |= consume(vehicle, engine) | vehicle.engine() != was;
            }
        }
        if (speed == 0) {
            if (Math.abs(pull) > hold) {
                speed = (pull - Math.signum(pull) * hold) / mass * TICK;
            }
            return burnt;
        }
        double next = speed + (pull - Math.signum(speed) * hold) / mass * TICK;
        // Slowed through a stand, it stops: whether it sets off the other way is the next tick's question.
        speed = next * speed < 0 ? 0 : next;
        return burnt;
    }

    // Whether a locomotive has what its engine runs on: a diesel-electric fuel in its tank, a steam locomotive water in
    // its tank and coal in its bunker, an electric one charge in its battery.
    public static boolean fed(Vehicle vehicle, StockDefinition.Engine engine) {
        return (engine.diesel().isEmpty() || vehicle.fluidAmount() > 0) && (engine.steam().isEmpty() || vehicle.fluidAmount() > 0 && vehicle.coal() > 0)
                && (engine.electric().isEmpty() || vehicle.energy() > 0);
    }

    // Takes from a locomotive what its engine used in the tick it has just run (see run): fuel or water from its tank,
    // coal from its bunker, charge from its battery, each as fast as the engine was using it, times the config's
    // fuelUse. Says whether anything went.
    public static boolean consume(Vehicle vehicle, StockDefinition.Engine engine) {
        // An hour's worth is 72,000 ticks'.
        double hours = RailroadingConfig.FUEL_USE.get() * TICK / 3600;
        return vehicle.use(vehicle.using() * hours, vehicle.firing() * hours,
                engine.electric().isPresent() ? vehicle.output() / 1000 * RailroadingConfig.FE_PER_KWH.get() * hours : 0);
    }

    // A tick of a locomotive's engine, at the train's speed the way its reverser is set (in m/s): says how hard it
    // pulls, in N, and leaves with the vehicle what the engine is doing (Vehicle.output, Vehicle.burning).
    //
    // An engine runs once it's been started (Vehicle.start: a diesel's takes a few seconds of cranking) until it's stopped,
    // and while it has what it runs on (fed): out of that it stops, and has to be started again. Off or starting it
    // uses nothing and pulls nothing. Running, it works as hard as pulling at this speed takes, up to its notch's share
    // of its power (nothing, with the reverser centred or the throttle closed), and uses what that takes. It warms as
    // it runs and cools while it's off (Vehicle.warmth), which its exhaust shows:
    // - a diesel-electric turns at its notch's speed, loaded by what its motors draw, and burns fuel by both;
    // - a steam locomotive boils water for the work, on top of what it uses standing in steam, and burns the coal that
    //   boils it;
    // - an electric one draws what its motors do and its auxiliaries on top.
    // An engine that's no kind runs on nothing.
    public static double run(Vehicle vehicle, StockDefinition.Engine engine, double along) {
        StockDefinition.Diesel diesel = engine.diesel().orElse(null);
        StockDefinition.Steam steam = engine.steam().orElse(null);
        StockDefinition.Electric electric = engine.electric().orElse(null);
        vehicle.turnOver(fed(vehicle, engine));
        if (vehicle.engine() != Vehicle.ENGINE_RUNNING) {
            vehicle.setPlant(0, 0, 0);
            vehicle.warm(-COOLS, false);
            return 0;
        }
        // In neutral the throttle still speeds the engine up, but nothing is asked of it: it pulls nothing.
        int notch = Math.clamp(vehicle.throttle(), 0, Vehicle.NOTCHES), pulling = vehicle.reverser() == 0 ? 0 : notch;
        double pulls = pull(engine, pulling, along);
        double output = engine.draw(pulls, along, engine.power() * NOTCH_POWER[pulling]);
        double load = output / engine.power();
        // It warms as it runs, the faster the harder it works; and with the throttle closed it's idling.
        vehicle.warm(WARMS_IDLING + (WARMS_WORKING - WARMS_IDLING) * Math.clamp(load, 0, 1), notch == 0);
        if (diesel != null) {
            vehicle.setPlant(output, diesel.burn((double) notch / Vehicle.NOTCHES, load), 0);
        } else if (steam != null) {
            vehicle.setPlant(output, steam.water(engine.power(), load), steam.coal(engine.power(), load));
        } else {
            vehicle.setPlant(output + (electric == null ? 0 : electric.auxiliary() * engine.power()), 0, 0);
        }
        return pulls;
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

    // Stands the train as its couplers hold it, where it is: after it's been coupled together, each vehicle is drawn up
    // to the one ahead. Says whether anything moved.
    boolean settle(HolderLookup.Provider registries, TrackGraph graph, Trains trains) {
        List<StockDefinition> definitions = new ArrayList<>();
        for (Vehicle vehicle : vehicles) {
            StockDefinition definition = vehicle.definition(registries);
            if (definition == null) {
                return false;
            }
            definitions.add(definition);
        }
        List<StockPose> poses = rolled(registries, definitions, graph, trains, 0);
        if (poses == null) {
            return false;
        }
        for (int i = 0; i < vehicles.size(); i++) {
            vehicles.get(i).setPose(poses.get(i));
        }
        return true;
    }

    // How each vehicle stands after the train has rolled distance blocks, or null when it can't roll that far. The
    // whole train follows one way through the track: on from its front wheel as the switches are set, and back from
    // there through where every other wheel is now, so a switch thrown under it parts neither a vehicle's trucks nor the
    // train. The front vehicle rolls the distance. Each one behind is drawn after the one ahead of it by their couplers:
    // it's stood on the track where its coupler's pivot is the two couplers' length from the other's, which on a curve
    // isn't the same length of track as on the straight.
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
            Vehicle vehicle = vehicles.get(i);
            // Where its own front axle is along the stretch, towards the train's front.
            double at = stretch.offset(lead[i]) + distance;
            StockPose pose = Double.isNaN(at) ? null : stand(stretch, back, definition, vehicle.flipped(), at);
            if (i > 0 && pose != null) {
                // The couplers between it and the one ahead: that one's towards the rear (its own front one when it's
                // flipped), this one's towards the front (its own front one unless it's flipped).
                StockDefinition.Coupler ahead = definitions.get(i - 1).coupler(vehicles.get(i - 1).flipped()), own = definition.coupler(!vehicle.flipped());
                pose = drawn(stretch, back, definition, vehicle.flipped(), at, pose, own, poses.get(i - 1).point(ahead.pivot()), ahead.reach() + own.reach());
            }
            if (pose == null || trains.occupied(registries, definition, pose, this)) {
                return null;
            }
            poses.add(pose);
        }
        return poses;
    }

    // A vehicle drawn up behind the one ahead of it: stood where its coupler's pivot is drawbar behind hook, the other
    // coupler's pivot, starting from where it stands at at. Being too far behind by some distance, it's moved up by as
    // much, which on anything but a tight curve is all it takes; a step that goes past is halved back. Where the
    // couplers can't reach at all (at the end of a curve too tight for the stock, whose ends swing wider than its
    // couplers are long) it's left as near as it gets, and never past the place it's nearest: the couplers are drawn
    // out to meet. Null when the track ends before it's drawn up.
    private static @Nullable StockPose drawn(TrackStretch stretch, TrackStretch back, StockDefinition definition, boolean flipped, double at, StockPose pose,
            StockDefinition.Coupler own, Vec3d hook, double drawbar) {
        double from = at, behind = behind(stretch, back, definition, flipped, at, pose, own, hook, drawbar);
        StockPose best = pose;
        double bestBehind = behind;
        // The last place it was too far behind, and the last it was too close: the right place is between them.
        double low = Double.NaN, high = Double.NaN;
        for (int step = 0; step < DRAW_STEPS && Math.abs(bestBehind) > DRAWN; step++) {
            if (behind > 0) {
                low = at;
            } else {
                high = at;
            }
            double next = Double.isNaN(low) || Double.isNaN(high) ? at + behind : (low + high) / 2;
            // A plain step lands in the gap when there is one; halving it takes over once both sides are known.
            if (!Double.isNaN(low) && !Double.isNaN(high) && at + behind > Math.min(low, high) && at + behind < Math.max(low, high)) {
                next = at + behind;
            }
            next = Math.clamp(next, from - DRAW_REACH, from + DRAW_REACH);
            StockPose stood = stand(stretch, back, definition, flipped, next);
            if (stood == null) {
                // The track ends before it's drawn up: the train can't stand like this.
                return null;
            }
            double nextBehind = behind(stretch, back, definition, flipped, next, stood, own, hook, drawbar);
            if (behind > 0 && nextBehind > behind && Double.isNaN(high)) {
                // Moved up, and further off than before: it's past the nearest it can get.
                break;
            }
            at = next;
            behind = nextBehind;
            if (Math.abs(behind) < Math.abs(bestBehind)) {
                best = stood;
                bestBehind = behind;
            }
        }
        return best;
    }

    // How much too far behind the vehicle ahead a vehicle standing at at is: how far its coupler's pivot is from hook,
    // less the two couplers' length. Less than nothing when it's too close, and all the more so when it has come past
    // the place it's nearest the hook, where moving it on takes its coupler further from the hook and not nearer: there
    // it's too close by the whole way back to the hook and the couplers' length again. (Told only by how far apart the
    // two are, a vehicle as far past the hook as it should be short of it would count as drawn up, and stand through
    // the one ahead: which is where one could be left by a reverse curve, where the couplers swing too wide of each
    // other to meet and the vehicle is brought up beside the hook.)
    private static double behind(TrackStretch stretch, TrackStretch back, StockDefinition definition, boolean flipped, double at, StockPose pose,
            StockDefinition.Coupler own, Vec3d hook, double drawbar) {
        Vec3d pivot = pose.point(own.pivot()), to = hook.subtract(pivot);
        // The way its coupler goes as it's moved up: found by moving it a little. (Its own heading where the track ends.)
        StockPose on = stand(stretch, back, definition, flipped, at + WAY);
        Vec3d way = on != null ? on.point(own.pivot()).subtract(pivot) : pose.forward().scale(flipped ? -1 : 1);
        return (to.dot(way) < 0 ? -to.length() : to.length()) - drawbar;
    }

    // A vehicle stood on the train's stretch with its own front axle at a place along it: on the stretch as it is, or
    // turned round for a vehicle that faces the train's rear.
    private static @Nullable StockPose stand(TrackStretch stretch, TrackStretch back, StockDefinition definition, boolean flipped, double at) {
        return flipped ? StockPose.at(back, definition, -at) : StockPose.at(stretch, definition, at);
    }
}
