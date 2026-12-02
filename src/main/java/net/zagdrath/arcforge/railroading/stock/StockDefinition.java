/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock;

import java.util.List;
import java.util.Optional;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.resources.Identifier;
import net.minecraft.util.StringRepresentable;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// One kind of thing that runs on the rails (an EMD MP15DC, say), as data: a file in a data pack at
// data/<namespace>/arcforge_railroading/stock/<name>.json, synced to clients. The server takes the wheels from it, to
// stand the stock on the track; the client takes the model too.
//
// Its numbers are in the model's own units and axes, as Blockbench shows them: px, 16 to a block; x across the track
// (0 on its centre line), y up (0 at the top of the rail head), z along it, the front at the -z end. The model is an
// OBJ whose objects are named in dotted groups: those under a truck's group turn with the truck, those under an axle's
// group roll with its wheels too, those under a coupler's swing with it, those under a door's or the driver's chair's
// turn with that, and the rest is the body.
//
// It stands on two trucks, front and rear. Each has a pivot on the body's centre line and one axle or more, front one
// first; its first and last axles are the ones kept on the rails.
//
// How it moves is in real units, a block counting as a metre: its mass in kg, and for a locomotive its engine.
public record StockDefinition(Kind kind, Identifier model, Identifier texture, Bounds bounds, double bodyWidth, double wheelRadius, Trucks trucks,
        Couplers couplers, double mass, Optional<Engine> engine, Optional<Cab> cab, List<Door> doors) {
    // Blocks per px.
    public static final double PX = 1 / 16.0;

    // The two kinds of stock: locomotives move themselves, rolling stock is pulled or pushed.
    public enum Kind implements StringRepresentable {
        LOCOMOTIVE("locomotive"),
        ROLLING_STOCK("rolling_stock");

        public static final Codec<Kind> CODEC = StringRepresentable.fromEnum(Kind::values);

        private final String name;

        Kind(String name) {
            this.name = name;
        }

        @Override
        public String getSerializedName() {
            return name;
        }
    }

    // A point as [x, y, z].
    public static final Codec<Vec3d> VECTOR = Codec.DOUBLE.listOf(3, 3).xmap(l -> new Vec3d(l.get(0), l.get(1), l.get(2)),
            v -> List.of(v.x(), v.y(), v.z()));

    // The box around the whole model.
    public record Bounds(Vec3d min, Vec3d max) {
        static final Codec<Bounds> CODEC = RecordCodecBuilder.create(i -> i.group(
                VECTOR.fieldOf("min").forGetter(Bounds::min),
                VECTOR.fieldOf("max").forGetter(Bounds::max)
        ).apply(i, Bounds::new));
    }

    // A wheelset: the model group that rolls, and where its axle is along the stock.
    public record Axle(String group, double z) {
        static final Codec<Axle> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("group").forGetter(Axle::group),
                Codec.DOUBLE.fieldOf("z").forGetter(Axle::z)
        ).apply(i, Axle::new));
    }

    // A truck: the model group that turns, where its pivot is along the stock, and its axles from the front.
    public record Truck(String group, double pivot, List<Axle> axles) {
        static final Codec<Truck> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("group").forGetter(Truck::group),
                Codec.DOUBLE.fieldOf("pivot").forGetter(Truck::pivot),
                Axle.CODEC.listOf(1, 16).fieldOf("axles").forGetter(Truck::axles)
        ).apply(i, Truck::new));

        // Its first and last axles and its pivot, in blocks ahead of the stock's middle.
        public double lead() {
            return ahead(axles.getFirst().z());
        }

        public double trail() {
            return ahead(axles.getLast().z());
        }

        public double pivotAhead() {
            return ahead(pivot);
        }
    }

    public record Trucks(Truck front, Truck rear) {
        static final Codec<Trucks> CODEC = RecordCodecBuilder.create(i -> i.group(
                Truck.CODEC.fieldOf("front").forGetter(Trucks::front),
                Truck.CODEC.fieldOf("rear").forGetter(Trucks::rear)
        ).apply(i, Trucks::new));
    }

    // A coupler's knuckle, which swings shut on the other coupler's: the model groups it's made of (each a group of its
    // own, not what's under it), and where its pin is, across and along the stock, which it swings about.
    public record Knuckle(List<String> groups, double pinX, double pinZ) {
        static final Codec<Knuckle> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.listOf(1, 16).fieldOf("groups").forGetter(Knuckle::groups),
                Codec.DOUBLE.listOf(2, 2).fieldOf("pin").forGetter(knuckle -> List.of(knuckle.pinX, knuckle.pinZ))
        ).apply(i, (groups, pin) -> new Knuckle(groups, pin.get(0), pin.get(1))));
    }

    // A coupler: the model group that swings (what's under it, but for its knuckle), the point in the model it swings
    // about, where its pulling face is along the stock, and its knuckle if the model has one to move. Coupled, it's held
    // by its pivot the length of the two couplers from the other's, and swings to point at it.
    public record Coupler(String group, Vec3d pivot, double face, Optional<Knuckle> knuckle) {
        static final Codec<Coupler> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("group").forGetter(Coupler::group),
                VECTOR.fieldOf("pivot").forGetter(Coupler::pivot),
                Codec.DOUBLE.fieldOf("face").forGetter(Coupler::face),
                Knuckle.CODEC.optionalFieldOf("knuckle").forGetter(Coupler::knuckle)
        ).apply(i, Coupler::new));

        // How long it is from its pivot to its pulling face, in blocks.
        public double reach() {
            return Math.abs(face - pivot.z()) * PX;
        }
    }

    // The couplers at its two ends. From one's pulling face to the other's is the length of track it takes up.
    public record Couplers(Coupler front, Coupler rear) {
        static final Codec<Couplers> CODEC = RecordCodecBuilder.create(i -> i.group(
                Coupler.CODEC.fieldOf("front").forGetter(Couplers::front),
                Coupler.CODEC.fieldOf("rear").forGetter(Couplers::rear)
        ).apply(i, Couplers::new));
    }

    // A locomotive's engine: its power in W, the most it can pull with in N (from a stand, before its power is the
    // limit), and the speed in m/s above which it pulls no more.
    public record Engine(double power, double tractiveEffort, double maxSpeed) {
        static final Codec<Engine> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.doubleRange(1, 1e9).fieldOf("power").forGetter(Engine::power),
                Codec.doubleRange(1, 1e9).fieldOf("tractive_effort").forGetter(Engine::tractiveEffort),
                Codec.doubleRange(0.1, 200).fieldOf("max_speed").forGetter(Engine::maxSpeed)
        ).apply(i, Engine::new));
    }

    // The driver's chair, when the model has one: the name it goes by (see StockEntity.partName), the model group it's
    // made of, and where its post stands, across and along the stock, which it turns on as whoever sits in it looks
    // round. A locomotive with a chair is driven by sitting in it; one without, by using the locomotive.
    public record Chair(String name, String group, double pivotX, double pivotZ) {
        static final Codec<Chair> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("name").forGetter(Chair::name),
                Codec.STRING.fieldOf("group").forGetter(Chair::group),
                Codec.DOUBLE.listOf(2, 2).fieldOf("pivot").forGetter(chair -> List.of(chair.pivotX, chair.pivotZ))
        ).apply(i, (name, group, pivot) -> new Chair(name, group, pivot.get(0), pivot.get(1))));
    }

    // A locomotive's cab: where its driver sits, as the point in the model the seat is at (the top of its cushion);
    // where they're stood when they get up, if that's somewhere in the model (its floor beside the chair) and not on the
    // ground beside the locomotive; and the chair itself, if the model has one.
    public record Cab(Vec3d seat, Optional<Vec3d> exit, Optional<Chair> chair) {
        static final Codec<Cab> CODEC = RecordCodecBuilder.create(i -> i.group(
                VECTOR.fieldOf("seat").forGetter(Cab::seat),
                VECTOR.optionalFieldOf("exit").forGetter(Cab::exit),
                Chair.CODEC.optionalFieldOf("chair").forGetter(Cab::chair)
        ).apply(i, Cab::new));
    }

    // A door a player opens and shuts: the name it goes by, the model group that swings, where its hinge stands, across
    // and along the stock, and how far it swings to stand open, in degrees about the upright (seen from above, positive
    // is anticlockwise with the stock's front at the top).
    public record Door(String name, String group, double hingeX, double hingeZ, double swing) {
        static final Codec<Door> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("name").forGetter(Door::name),
                Codec.STRING.fieldOf("group").forGetter(Door::group),
                Codec.DOUBLE.listOf(2, 2).fieldOf("hinge").forGetter(door -> List.of(door.hingeX, door.hingeZ)),
                Codec.doubleRange(-180, 180).fieldOf("swing").forGetter(Door::swing)
        ).apply(i, (name, group, hinge, swing) -> new Door(name, group, hinge.get(0), hinge.get(1), swing)));
    }

    // The most doors a stock has.
    public static final int MAX_DOORS = 8;

    public static final Codec<StockDefinition> CODEC = RecordCodecBuilder.<StockDefinition>create(i -> i.group(
            Kind.CODEC.fieldOf("kind").forGetter(StockDefinition::kind),
            Identifier.CODEC.fieldOf("model").forGetter(StockDefinition::model),
            Identifier.CODEC.fieldOf("texture").forGetter(StockDefinition::texture),
            Bounds.CODEC.fieldOf("bounds").forGetter(StockDefinition::bounds),
            Codec.doubleRange(1, 1024).fieldOf("body_width").forGetter(StockDefinition::bodyWidth),
            Codec.doubleRange(0.5, 256).fieldOf("wheel_radius").forGetter(StockDefinition::wheelRadius),
            Trucks.CODEC.fieldOf("trucks").forGetter(StockDefinition::trucks),
            Couplers.CODEC.fieldOf("couplers").forGetter(StockDefinition::couplers),
            Codec.doubleRange(100, 1e7).fieldOf("mass").forGetter(StockDefinition::mass),
            Engine.CODEC.optionalFieldOf("engine").forGetter(StockDefinition::engine),
            Cab.CODEC.optionalFieldOf("cab").forGetter(StockDefinition::cab),
            Door.CODEC.listOf(0, MAX_DOORS).optionalFieldOf("doors", List.of()).forGetter(StockDefinition::doors)
    ).apply(i, StockDefinition::new)).validate(StockDefinition::check);

    // z in the model, as blocks ahead of the stock's middle: the front is at -z.
    public static double ahead(double z) {
        return -z * PX;
    }

    // The stock has to be the right way round for the track fitting: front first, and the trucks clear of each other;
    // and a locomotive, and only a locomotive, has an engine.
    private static DataResult<StockDefinition> check(StockDefinition definition) {
        Truck front = definition.trucks.front, rear = definition.trucks.rear;
        for (Truck truck : new Truck[] {front, rear}) {
            for (int k = 1; k < truck.axles.size(); k++) {
                if (truck.axles.get(k).z() <= truck.axles.get(k - 1).z()) {
                    return DataResult.error(() -> "The axles of " + truck.group + " must go from the front (least z) to the rear");
                }
            }
        }
        if (front.axles.getLast().z() >= rear.axles.getFirst().z() || front.pivot >= rear.pivot) {
            return DataResult.error(() -> "The front truck must be wholly ahead of the rear truck (at lesser z)");
        }
        if (definition.couplers.front.face >= definition.couplers.rear.face) {
            return DataResult.error(() -> "The front coupler must be ahead of the rear coupler (at lesser z)");
        }
        Vec3d min = definition.bounds.min, max = definition.bounds.max;
        if (min.x() >= max.x() || min.y() >= max.y() || min.z() >= max.z()) {
            return DataResult.error(() -> "The bounds' min must be less than their max");
        }
        if (definition.kind == Kind.LOCOMOTIVE && (definition.engine.isEmpty() || definition.cab.isEmpty())) {
            return DataResult.error(() -> "A locomotive needs an engine and a cab");
        }
        if (definition.kind == Kind.ROLLING_STOCK && definition.engine.isPresent()) {
            return DataResult.error(() -> "Only a locomotive has an engine");
        }
        return DataResult.success(definition);
    }

    // Its front coupler, or its rear one.
    public Coupler coupler(boolean front) {
        return front ? couplers.front : couplers.rear;
    }

    // How far its couplers' pulling faces are ahead of its middle and behind it (negative), in blocks.
    public double frontAhead() {
        return ahead(couplers.front.face);
    }

    public double rearAhead() {
        return ahead(couplers.rear.face);
    }
}
