/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock;

import java.util.List;
import java.util.Optional;

import com.mojang.serialization.Codec;
import org.jspecify.annotations.Nullable;

import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.zagdrath.arcforge.api.gas.GasRegistry;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// One kind of thing that runs on the rails (an EMD MP15DC, say), as data: a file in a data pack at
// data/<namespace>/arcforge_railroading/stock/<name>.json, synced to clients. The server takes the wheels from it, to
// stand the stock on the track; the client takes the model too.
//
// Its numbers are in the model's own units and axes, as Blockbench shows them: px, 16 to a block; x across the track
// (0 on its centre line), y up (0 at the top of the rail head), z along it, the front at the -z end. The model is an
// OBJ whose objects are named in dotted groups: those under a truck's group turn with the truck, those under an axle's
// group roll with its wheels too, those under a coupler's swing with it, those under a door's, the driver's chair's or
// one of the control stand's handles' turn with that, those under a fan's spin, and the rest is the body.
//
// It stands on two trucks, front and rear. Each has a pivot on the body's centre line and one axle or more, front one
// first; its first and last axles are the ones kept on the rails.
//
// How it moves is in real units, a block counting as a metre: its mass in kg, and for a locomotive its engine. What it
// holds is in real units too: a block of a fluid is a cubic metre and a bucket of it, so a mB is a litre; coal is in kg;
// electricity is in FE, which the config gives a size (fePerKwh).
//
// What it holds is in its stores (Hold): a tank of fluid, which is a locomotive's fuel or water or a wagon's load; a
// steam locomotive's bunker of coal; an electric one's battery. Players open each by looking at it on the stock and
// using it (StockStoreMenu). A wagon may hold items instead, in slots, as a chest does (Cargo, StockCargoMenu).
public record StockDefinition(Kind kind, Identifier model, Identifier texture, Bounds bounds, double bodyWidth, double wheelRadius, Trucks trucks,
        Couplers couplers, double mass, Optional<Engine> engine, Optional<Cab> cab, List<Door> doors, Optional<Store> tank, Optional<Cargo> cargo, List<Fan> fans,
        List<Light> lights) {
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

    // The stores a stock may have, each one thing held in it: a tank of fluid, in mB; a bunker of coal, in kg; a battery,
    // in FE.
    public enum Hold {
        TANK, BUNKER, BATTERY
    }

    // What a tank that's a load is built to carry: liquids, or gases, which want a pressure vessel.
    public enum Contents implements StringRepresentable {
        LIQUID("liquid"),
        GAS("gas");

        public static final Codec<Contents> CODEC = StringRepresentable.fromEnum(Contents::values);

        private final String name;

        Contents(String name) {
            this.name = name;
        }

        @Override
        public String getSerializedName() {
            return name;
        }
    }

    // A store on a stock that players open by looking at it and using it: the name it goes by (see
    // StockEntity.partName), the box in the model that's looked at, and how much it holds, in its hold's units. And
    // for a tank that holds more mB than the real one has litres, the litres the real one has: full, it weighs as
    // that much (left out, a mB is a litre). For a tank that's a load, what it carries, liquids (left out) or gases;
    // and what a litre of that weighs in it, in kg, when that isn't the fluid's own density: a gas has none to weigh
    // by, and goes in a pressure car as a liquid (left out, the fluid's own, which for a gas is nothing).
    // A tank may have ports, where a terminal fills it and empties it (the liquid terminal's loading rack and unloading
    // line, TerminalSpot).
    public record Store(String name, Bounds box, int capacity, double volume, Contents holds, Optional<Double> density, List<Port> ports) {
        static final Codec<Store> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("name").forGetter(Store::name),
                Bounds.CODEC.fieldOf("box").forGetter(Store::box),
                Codec.intRange(1, 2_000_000_000).fieldOf("capacity").forGetter(Store::capacity),
                Codec.doubleRange(0, 2_000_000_000).optionalFieldOf("volume").forGetter(store -> store.volume == store.capacity ? Optional.empty() : Optional.of(store.volume)),
                Contents.CODEC.optionalFieldOf("holds", Contents.LIQUID).forGetter(Store::holds),
                Codec.doubleRange(0, 100).optionalFieldOf("density").forGetter(Store::density),
                Port.CODEC.listOf(0, MAX_PORTS).optionalFieldOf("ports", List.of()).forGetter(Store::ports)
        ).apply(i, (name, box, capacity, volume, holds, density, ports) -> new Store(name, box, capacity, volume.orElse((double) capacity), holds, density, ports)));

        public Store(String name, Bounds box, int capacity, double volume, Contents holds, Optional<Double> density) {
            this(name, box, capacity, volume, holds, density, List.of());
        }

        // Its first port of a kind, by its place among its ports, or -1 when it has none.
        public int port(PortKind kind) {
            for (int i = 0; i < ports.size(); i++) {
                if (ports.get(i).kind() == kind) {
                    return i;
                }
            }
            return -1;
        }

        // The litres a mB in it stands for.
        public double litres() {
            return volume / capacity;
        }

        // What some mB of a fluid weigh in it, in kg: so many litres, at the tank's density or else the fluid's own.
        public double weight(Fluid fluid, int amount) {
            if (amount <= 0 || fluid == Fluids.EMPTY) {
                return 0;
            }
            return amount * litres() * density.orElseGet(() -> Math.max(0, fluid.getFluidType().getDensity()) / 1000.0);
        }
    }

    // A wagon's room for items, opened as a chest is by looking at it on the stock and using it: the name it goes by
    // (see StockEntity.partName), the box in the model that's looked at, how many slots it has, and what it carries
    // with every slot full, in kg: it weighs that share of it that its slots are full (none, left out). And, if the
    // model has them, its goods: what's seen of its load.
    public record Cargo(String name, Bounds box, int slots, double load, Optional<Goods> goods) {
        // The most slots: nine rows of eighteen, which is as much as fits on a screen with the player's own.
        public static final int MAX_SLOTS = 216;

        static final Codec<Cargo> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("name").forGetter(Cargo::name),
                Bounds.CODEC.fieldOf("box").forGetter(Cargo::box),
                Codec.intRange(1, MAX_SLOTS).fieldOf("slots").forGetter(Cargo::slots),
                Codec.doubleRange(0, 1e7).optionalFieldOf("load", 0.0).forGetter(Cargo::load),
                Goods.CODEC.optionalFieldOf("goods").forGetter(Cargo::goods)
        ).apply(i, Cargo::new));

        public Cargo(String name, Bounds box, int slots, double load) {
            this(name, box, slots, load, Optional.empty());
        }

        // How many of its goods are there with so many slots' worth of items in it: none when it's empty, one as soon
        // as there's anything in it, all of them when it's full.
        public int goods(double full) {
            int count = goods.map(Goods::count).orElse(0);
            return full <= 0 || count == 0 ? 0 : Math.clamp((int) Math.ceil(count * full / slots - 1e-9), 1, count);
        }

        // How many slots are in a row of it on screen: nine as a chest's, up to six rows of them; then twelve, up to
        // nine rows; then eighteen, up to nine rows; then twenty-four.
        public int columns() {
            return slots <= 54 ? 9 : slots <= 108 ? 12 : slots <= 162 ? 18 : 24;
        }

        public int rows() {
            return (slots + columns() - 1) / columns();
        }

        // What it weighs with so many slots' worth of items in it, in kg.
        public double weight(double full) {
            return load * Math.clamp(full / slots, 0, 1);
        }
    }

    // What makes a locomotive a diesel-electric: a diesel engine that turns a generator, which feeds the motors on its
    // axles. Its fuel tank; the fluids it burns, as a tag; how much of them it burns an hour, in mB, idling and with the
    // generator giving the engine's whole power; how fast it turns, in rpm, idling and in the last notch; and how long
    // its starter cranks it before it runs, in seconds (3 left out).
    public record Diesel(Store tank, TagKey<Fluid> fuel, double idle, double full, double idleRpm, double maxRpm, double start) {
        static final Codec<Diesel> CODEC = RecordCodecBuilder.<Diesel>create(i -> i.group(
                Store.CODEC.fieldOf("tank").forGetter(Diesel::tank),
                TagKey.hashedCodec(Registries.FLUID).fieldOf("fuel").forGetter(Diesel::fuel),
                Codec.doubleRange(0, 1e6).fieldOf("idle").forGetter(Diesel::idle),
                Codec.doubleRange(0, 1e6).fieldOf("full").forGetter(Diesel::full),
                Codec.doubleRange(1, 1e5).listOf(2, 2).fieldOf("rpm").forGetter(diesel -> List.of(diesel.idleRpm, diesel.maxRpm)),
                Codec.doubleRange(0, 60).optionalFieldOf("start", 3.0).forGetter(Diesel::start)
        ).apply(i, (tank, fuel, idle, full, rpm, start) -> new Diesel(tank, fuel, idle, full, rpm.get(0), rpm.get(1), start))).validate(diesel ->
                diesel.maxRpm < diesel.idleRpm ? DataResult.error(() -> "A diesel engine turns no slower in its last notch than idling")
                        : diesel.full < diesel.idle * diesel.maxRpm / diesel.idleRpm ? DataResult.error(() -> "A diesel engine burns more at full power than turning over at its top speed")
                        : DataResult.success(diesel));

        // How fast it turns with the throttle some share of the way open (0 closed, 1 the last notch), in rpm: evenly
        // from idling to its fastest.
        public double rpm(double throttle) {
            return idleRpm + (maxRpm - idleRpm) * Math.clamp(throttle, 0, 1);
        }

        // What it burns, in mB an hour, turning at that throttle's speed with its generator giving some share of the
        // engine's power. Turning over with no load it burns as it does idling, more the faster it turns; the load adds
        // to that in proportion, up to `full` at the whole power in the last notch.
        public double burn(double throttle, double load) {
            return idle * rpm(throttle) / idleRpm + (full - idle * maxRpm / idleRpm) * Math.clamp(load, 0, 1);
        }
    }

    // What makes a locomotive a steam one: a fire that boils water, whose steam works its cylinders. Its water tank, and
    // the fluids that are water to it, as a tag; its bunker of coal (what counts as coal, and how much each piece is,
    // is the data map LocomotiveFuel); and how it uses them, which left out are a superheated engine's:
    // - steam_rate: the water it boils for each kWh its cylinders give, in mB. 10 for a superheated engine, about 14 for
    //   a saturated one.
    // - evaporation: the water a kg of coal boils, in mB. 7 for good coal well fired, 6 for ordinary.
    // - standby: the share of what it uses at its whole power that it uses standing in steam with the regulator shut:
    //   the fire kept up, the blower, the pumps and what the safety valves let go.
    public record Steam(Store tank, TagKey<Fluid> water, Store bunker, double steamRate, double evaporation, double standby) {
        public static final double STEAM_RATE = 10, EVAPORATION = 7, STANDBY = 0.03;

        static final Codec<Steam> CODEC = RecordCodecBuilder.create(i -> i.group(
                Store.CODEC.fieldOf("tank").forGetter(Steam::tank),
                TagKey.hashedCodec(Registries.FLUID).optionalFieldOf("water", FluidTags.WATER).forGetter(Steam::water),
                Store.CODEC.fieldOf("bunker").forGetter(Steam::bunker),
                Codec.doubleRange(0.1, 1000).optionalFieldOf("steam_rate", STEAM_RATE).forGetter(Steam::steamRate),
                Codec.doubleRange(0.1, 100).optionalFieldOf("evaporation", EVAPORATION).forGetter(Steam::evaporation),
                Codec.doubleRange(0, 1).optionalFieldOf("standby", STANDBY).forGetter(Steam::standby)
        ).apply(i, Steam::new));

        // The water it boils, in mB an hour, for an engine of some power (in W) giving some share of it: what it uses
        // standing in steam, and the rest in proportion to the work.
        public double water(double power, double load) {
            return steamRate * power / 1000 * (standby + (1 - standby) * Math.clamp(load, 0, 1));
        }

        // The coal it burns to boil that, in kg an hour.
        public double coal(double power, double load) {
            return water(power, load) / evaporation;
        }
    }

    // What makes a locomotive an electric one: motors fed from a battery, which is charged from what holds FE. The
    // battery, and the share of the engine's power its auxiliaries draw whenever it's switched on (its compressors,
    // blowers and lights): 0.02 left out. How many FE a kWh is, is the config's (fePerKwh).
    public record Electric(Store battery, double auxiliary) {
        public static final double AUXILIARY = 0.02;

        static final Codec<Electric> CODEC = RecordCodecBuilder.create(i -> i.group(
                Store.CODEC.fieldOf("battery").forGetter(Electric::battery),
                Codec.doubleRange(0, 1).optionalFieldOf("auxiliary", AUXILIARY).forGetter(Electric::auxiliary)
        ).apply(i, Electric::new));
    }

    // A locomotive's engine: its power in W, the most it can pull with in N (from a stand, before its power is the
    // limit), the speed in m/s above which it pulls no more, and what kind it is: a diesel-electric has its diesel, a
    // steam locomotive its steam, an electric one its electric. One that's no kind runs on nothing. And where its
    // exhaust comes out, as points in the model: the tops of its stacks, which smoke while it runs.
    public record Engine(double power, double tractiveEffort, double maxSpeed, Optional<Diesel> diesel, Optional<Steam> steam, Optional<Electric> electric,
            List<Vec3d> exhausts) {
        public static final Codec<Engine> CODEC = RecordCodecBuilder.<Engine>create(i -> i.group(
                Codec.doubleRange(1, 1e9).fieldOf("power").forGetter(Engine::power),
                Codec.doubleRange(1, 1e9).fieldOf("tractive_effort").forGetter(Engine::tractiveEffort),
                Codec.doubleRange(0.1, 200).fieldOf("max_speed").forGetter(Engine::maxSpeed),
                Diesel.CODEC.optionalFieldOf("diesel").forGetter(Engine::diesel),
                Steam.CODEC.optionalFieldOf("steam").forGetter(Engine::steam),
                Electric.CODEC.optionalFieldOf("electric").forGetter(Engine::electric),
                VECTOR.listOf(0, 8).optionalFieldOf("exhausts", List.of()).forGetter(Engine::exhausts)
        ).apply(i, Engine::new)).validate(engine -> (engine.diesel.isPresent() ? 1 : 0) + (engine.steam.isPresent() ? 1 : 0) + (engine.electric.isPresent() ? 1 : 0) > 1
                ? DataResult.error(() -> "An engine is one kind: diesel, steam or electric") : DataResult.success(engine));

        // The share of the motors' hardest pull that's lost in their windings as heat, as a share of the engine's power.
        private static final double WINDINGS = 0.1;

        // The electricity its motors draw, in W, pulling with some force (in N) at a speed (in m/s, the way it pulls):
        // the work they do on the train, and the heat of the current through them, which grows with the square of how
        // hard they pull and is all there is from a stand. Never more than the share of the engine's power the notch
        // gives (`most`, in W): the generator is loaded no further.
        public double draw(double pull, double along, double most) {
            double hard = pull / tractiveEffort;
            return Math.min(most, pull * Math.max(along, 0) + WINDINGS * power * hard * hard);
        }

        // How many ticks it takes to start: a diesel's cranking. The others start at once.
        public int startTicks() {
            return diesel.map(engine -> (int) Math.round(engine.start() * 20)).orElse(0);
        }

        // Its tank, if it has one: a diesel's fuel, a steam engine's water. And the fluids that go in it.
        public Optional<Store> tank() {
            return diesel.map(Diesel::tank).or(() -> steam.map(Steam::tank));
        }

        public Optional<TagKey<Fluid>> fluids() {
            return diesel.map(Diesel::fuel).or(() -> steam.map(Steam::water));
        }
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

    // The controls a locomotive has a handle for on its stand, and how many places each handle has: a throttle's and a
    // brake's are off and their eight notches, a reverser's are reverse, neutral and forward, and a horn's and a bell's
    // are off and on. The first three are moved a place at a time, with the scroll wheel. A horn's and a bell's are
    // pressed, with the use key: the horn sounds while its handle is held, and each press of the bell's turns the bell
    // on or off. (A locomotive has its horn and its bell without them: they have keys.) And a switch for each set of
    // its lights, moved a place at a time as the first three are: off, dim and bright.
    public enum Control implements StringRepresentable {
        THROTTLE("throttle", 9),
        REVERSER("reverser", 3),
        BRAKE("brake", 9),
        HORN("horn", 2),
        BELL("bell", 2),
        FRONT_LIGHT("front_light", 3),
        REAR_LIGHT("rear_light", 3),
        DITCH_LIGHTS("ditch_lights", 3);

        public static final Codec<Control> CODEC = StringRepresentable.fromEnum(Control::values);

        private final String name;
        private final int places;

        Control(String name, int places) {
            this.name = name;
            this.places = places;
        }

        public int places() {
            return places;
        }

        // Whether its handle is pressed, and not moved a place at a time.
        public boolean pressed() {
            return this == HORN || this == BELL;
        }

        // The set of lights it switches, or null when it's no light switch.
        public @Nullable Lights lights() {
            return this == FRONT_LIGHT ? Lights.FRONT : this == REAR_LIGHT ? Lights.REAR : this == DITCH_LIGHTS ? Lights.DITCH : null;
        }

        @Override
        public String getSerializedName() {
            return name;
        }
    }

    // A handle on the control stand: which control it works, the name it goes by, the model group that moves, where
    // its shaft stands, across and along the stock, and how it moves from its first place to its last. It swings: how
    // far round the upright through its shaft it's swung in its first place and in its last, in degrees from where the
    // model has it (seen from above, positive is anticlockwise with the stock's front at the top). And it slides: how
    // far it has moved by its last place from where the model has it, which is where it is in its first, in px (a knob
    // that's pushed in). Either may be left out, and then it doesn't; with both, it's swung and then slid. Between,
    // its places are evenly spaced.
    public record Lever(Control control, String name, String group, double pivotX, double pivotZ, double from, double to, Vec3d slide) {
        static final Codec<Lever> CODEC = RecordCodecBuilder.create(i -> i.group(
                Control.CODEC.fieldOf("control").forGetter(Lever::control),
                Codec.STRING.fieldOf("name").forGetter(Lever::name),
                Codec.STRING.fieldOf("group").forGetter(Lever::group),
                Codec.DOUBLE.listOf(2, 2).fieldOf("pivot").forGetter(lever -> List.of(lever.pivotX, lever.pivotZ)),
                Codec.doubleRange(-180, 180).listOf(2, 2).optionalFieldOf("swing", List.of(0.0, 0.0)).forGetter(lever -> List.of(lever.from, lever.to)),
                VECTOR.optionalFieldOf("slide", Vec3d.ZERO).forGetter(Lever::slide)
        ).apply(i, (control, name, group, pivot, swing, slide) -> new Lever(control, name, group, pivot.get(0), pivot.get(1), swing.get(0), swing.get(1), slide)));

        // How far round it's swung, in degrees, some share of the way from its first place to its last.
        public double angle(double share) {
            return from + (to - from) * Math.clamp(share, 0, 1);
        }

        // And how far it's slid, in px.
        public Vec3d slid(double share) {
            return slide.scale(Math.clamp(share, 0, 1));
        }
    }

    // A locomotive's cab: where its driver sits, as the point in the model the seat is at (the top of its cushion);
    // where they're stood when they get up, if that's somewhere in the model (its floor beside the chair) and not on the
    // ground beside the locomotive; the chair itself, if the model has one; and the handles on its control stand that
    // the model has, one at most for each control.
    public record Cab(Vec3d seat, Optional<Vec3d> exit, Optional<Chair> chair, List<Lever> levers) {
        public static final Codec<Cab> CODEC = RecordCodecBuilder.<Cab>create(i -> i.group(
                VECTOR.fieldOf("seat").forGetter(Cab::seat),
                VECTOR.optionalFieldOf("exit").forGetter(Cab::exit),
                Chair.CODEC.optionalFieldOf("chair").forGetter(Cab::chair),
                Lever.CODEC.listOf(0, Control.values().length).optionalFieldOf("levers", List.of()).forGetter(Cab::levers)
        ).apply(i, Cab::new)).validate(cab -> cab.levers.stream().map(Lever::control).distinct().count() < cab.levers.size()
                ? DataResult.error(() -> "A control has one handle") : DataResult.success(cab));

        // The handle for a control, if the model has one.
        public Optional<Lever> lever(Control control) {
            return levers.stream().filter(lever -> lever.control == control).findFirst();
        }
    }

    // A door a player opens and shuts: the name it goes by, the model group that moves, where its hinge stands, across
    // and along the stock, and how it moves to stand open. It swings: how far, in degrees about the upright through its
    // hinge (seen from above, positive is anticlockwise with the stock's front at the top). And it slides: how far it
    // has moved, open, from where the model has it, shut, in px (a boxcar's door, along its track). Either may be left
    // out, and then it doesn't; with both, it's swung and then slid. A door that only slides has no hinge to swing on,
    // but its hinge is still where a player has to be near to work it: the middle of its doorway. And how long it
    // takes to open or shut, in seconds: a cab door's 0.4 unless it says.
    public record Door(String name, String group, double hingeX, double hingeZ, double swing, Vec3d slide, double time) {
        static final Codec<Door> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("name").forGetter(Door::name),
                Codec.STRING.fieldOf("group").forGetter(Door::group),
                Codec.DOUBLE.listOf(2, 2).fieldOf("hinge").forGetter(door -> List.of(door.hingeX, door.hingeZ)),
                Codec.doubleRange(-180, 180).optionalFieldOf("swing", 0.0).forGetter(Door::swing),
                VECTOR.optionalFieldOf("slide", Vec3d.ZERO).forGetter(Door::slide),
                Codec.doubleRange(0.05, 10).optionalFieldOf("time", 0.4).forGetter(Door::time)
        ).apply(i, (name, group, hinge, swing, slide, time) -> new Door(name, group, hinge.get(0), hinge.get(1), swing, slide, time)));

        // How far round it's swung, in radians, and how far it's slid, in px, when it's open by some share.
        public double angle(double open) {
            return Math.toRadians(swing) * open;
        }

        public Vec3d slid(double open) {
            return slide.scale(open);
        }

        // How many ticks it takes to open or shut.
        public float ticks() {
            return (float) Math.max(1, time * 20);
        }
    }

    // What's seen of a wagon's load (a boxcar's crates): so many model groups, named <group>.0, <group>.1 and on, each
    // there once the cargo is that full, in that order, and solid while it is.
    public record Goods(String group, int count) {
        public static final int MAX = 256;

        static final Codec<Goods> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("group").forGetter(Goods::group),
                Codec.intRange(1, MAX).fieldOf("count").forGetter(Goods::count)
        ).apply(i, Goods::new));
    }

    // The most doors a stock has.
    public static final int MAX_DOORS = 8;

    // A fan whose rotor spins while a locomotive's engine runs (a radiator's, a dynamic brake's): the model group that
    // turns, and where its shaft stands, across and along the stock. The rotor turns about the upright through there.
    // It's only drawn: nothing to stand on, bump into or aim at, and the server has no use for it.
    public record Fan(String group, double pivotX, double pivotZ) {
        static final Codec<Fan> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("group").forGetter(Fan::group),
                Codec.DOUBLE.listOf(2, 2).fieldOf("pivot").forGetter(fan -> List.of(fan.pivotX, fan.pivotZ))
        ).apply(i, (group, pivot) -> new Fan(group, pivot.get(0), pivot.get(1))));
    }

    // The ways into and out of a tank that a terminal works: a hatch on top, which a loading rack's arm fills through,
    // and an outlet underneath, which an unloading line's hose empties through.
    public enum PortKind implements StringRepresentable {
        TOP_HATCH("top_hatch"),
        BOTTOM_OUTLET("bottom_outlet");

        public static final Codec<PortKind> CODEC = StringRepresentable.fromEnum(PortKind::values);

        private final String name;

        PortKind(String name) {
            this.name = name;
        }

        @Override
        public String getSerializedName() {
            return name;
        }
    }

    // A port of a tank: what kind it is, and where in the model (px) its mouth is: the middle of a hatch's rim, the face
    // of an outlet's cap. And, if it has one, its lid.
    public record Port(PortKind kind, Vec3d at, Optional<Lid> lid) {
        static final Codec<Port> CODEC = RecordCodecBuilder.create(i -> i.group(
                PortKind.CODEC.fieldOf("kind").forGetter(Port::kind),
                VECTOR.fieldOf("at").forGetter(Port::at),
                Lid.CODEC.optionalFieldOf("lid").forGetter(Port::lid)
        ).apply(i, Port::new));
    }

    // A port's lid (a manway's cover): the model group that's it, and its hinge, a line along the stock through a point
    // of the model (px), about which it swings open by so many degrees, anticlockwise seen from the front.
    public record Lid(String group, Vec3d hinge, double swing) {
        static final Codec<Lid> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("group").forGetter(Lid::group),
                VECTOR.fieldOf("hinge").forGetter(Lid::hinge),
                Codec.doubleRange(-180, 180).fieldOf("swing").forGetter(Lid::swing)
        ).apply(i, Lid::new));
    }

    // The most ports a tank has.
    public static final int MAX_PORTS = 8;

    // A locomotive's lights go in sets, each switched as one: the headlight at its front, the one at its rear, and the
    // ditch lights, the pair low on its front that light the sides of the track.
    public enum Lights implements StringRepresentable {
        FRONT("front"),
        REAR("rear"),
        DITCH("ditch");

        public static final Codec<Lights> CODEC = StringRepresentable.fromEnum(Lights::values);
        // What a set is switched to.
        public static final int OFF = 0, DIM = 1, BRIGHT = 2;

        private final String name;

        Lights(String name) {
            this.name = name;
        }

        @Override
        public String getSerializedName() {
            return name;
        }
    }

    // A lamp: the set it's in, where the middle of its lens is in the model and which way it faces, and how wide and
    // how high the lens is, in px. Lit, it glows there, and it lights the world the way it faces (TrainLights).
    public record Light(Lights set, Vec3d at, Vec3d facing, double width, double height) {
        static final Codec<Light> CODEC = RecordCodecBuilder.<Light>create(i -> i.group(
                Lights.CODEC.fieldOf("set").forGetter(Light::set),
                VECTOR.fieldOf("at").forGetter(Light::at),
                VECTOR.fieldOf("facing").forGetter(Light::facing),
                Codec.doubleRange(0.5, 64).listOf(2, 2).fieldOf("size").forGetter(light -> List.of(light.width, light.height))
        ).apply(i, (set, at, facing, size) -> new Light(set, at, facing.normalize(), size.get(0), size.get(1))))
                .validate(light -> light.facing.length() < 0.5 ? DataResult.error(() -> "A light faces some way") : DataResult.success(light));
    }

    // The most lamps a stock has.
    public static final int MAX_LIGHTS = 32;

    // The most fans a stock has.
    public static final int MAX_FANS = 16;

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
            Door.CODEC.listOf(0, MAX_DOORS).optionalFieldOf("doors", List.of()).forGetter(StockDefinition::doors),
            Store.CODEC.optionalFieldOf("tank").forGetter(StockDefinition::tank),
            Cargo.CODEC.optionalFieldOf("cargo").forGetter(StockDefinition::cargo),
            Fan.CODEC.listOf(0, MAX_FANS).optionalFieldOf("fans", List.of()).forGetter(StockDefinition::fans),
            Light.CODEC.listOf(0, MAX_LIGHTS).optionalFieldOf("lights", List.of()).forGetter(StockDefinition::lights)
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
        if (definition.tank.isPresent() && definition.engine.flatMap(Engine::tank).isPresent()) {
            return DataResult.error(() -> "Stock has one tank: its engine's, or one for a load");
        }
        if (definition.cargo.isPresent() && definition.kind != Kind.ROLLING_STOCK) {
            return DataResult.error(() -> "Only rolling stock has cargo");
        }
        return DataResult.success(definition);
    }

    // One of its stores, if it has it: its tank (its own, for a load, or its engine's), a steam locomotive's bunker, an
    // electric one's battery.
    public Optional<Store> store(Hold hold) {
        return switch (hold) {
            case TANK -> tank.or(() -> engine.flatMap(Engine::tank));
            case BUNKER -> engine.flatMap(Engine::steam).map(Steam::bunker);
            case BATTERY -> engine.flatMap(Engine::electric).map(Electric::battery);
        };
    }

    // Its tank's ports: only a tank that's a load has any.
    public List<Port> ports() {
        return tank.map(Store::ports).orElse(List.of());
    }

    // Whether a fluid goes in its tank: an engine's takes what the engine runs on; one for a load takes any liquid, but
    // not a gas, or if it's a pressure vessel any gas, but not a liquid.
    public boolean holds(Fluid fluid) {
        if (fluid == Fluids.EMPTY || store(Hold.TANK).isEmpty()) {
            return false;
        }
        return tank.isPresent() ? GasRegistry.isGas(fluid) == (tank.get().holds() == Contents.GAS) : fluid.defaultFluidState().is(engine.flatMap(Engine::fluids).orElseThrow());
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
