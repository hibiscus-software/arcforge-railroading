/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.train;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.zagdrath.arcforge.railroading.registry.ModRegistries;
import net.zagdrath.arcforge.railroading.stock.StockDefinition;
import net.zagdrath.arcforge.railroading.stock.StockEntity;
import net.zagdrath.arcforge.railroading.stock.StockPose;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// One locomotive or piece of rolling stock in a train: which stock it is, how it stands on the track, which way round
// it is in its train, and where its controls are set. It's part of its dimension's Trains, saved there, and is there
// whether or not its chunks are loaded; while they are, a StockEntity shows it and takes what players do to it.
public final class Vehicle {
    // How many notches the throttle and the brake have above off.
    public static final int NOTCHES = 8;

    public static final Codec<Vehicle> CODEC = RecordCodecBuilder.create(i -> i.group(
            UUIDUtil.CODEC.fieldOf("id").forGetter(Vehicle::id),
            ResourceKey.codec(ModRegistries.STOCK).fieldOf("stock").forGetter(Vehicle::stock),
            StockPose.CODEC.fieldOf("pose").forGetter(Vehicle::pose),
            Codec.BOOL.optionalFieldOf("flipped", false).forGetter(Vehicle::flipped),
            Codec.intRange(0, NOTCHES).optionalFieldOf("throttle", 0).forGetter(Vehicle::throttle),
            Codec.intRange(-1, 1).optionalFieldOf("reverser", 0).forGetter(Vehicle::reverser),
            Codec.intRange(0, NOTCHES).optionalFieldOf("brake", NOTCHES).forGetter(Vehicle::brake),
            Codec.INT.optionalFieldOf("doors", 0).forGetter(Vehicle::doors),
            Tank.CODEC.optionalFieldOf("tank", Tank.NONE).forGetter(vehicle -> new Tank(vehicle.fluid, vehicle.fluidAmount, vehicle.fluidUsed)),
            Codec.doubleRange(0, 1e12).optionalFieldOf("coal", 0.0).forGetter(Vehicle::coal),
            Codec.doubleRange(0, 1e12).optionalFieldOf("energy", 0.0).forGetter(Vehicle::energy),
            Stowed.CODEC.listOf().optionalFieldOf("cargo", List.of()).forGetter(Vehicle::stowed),
            Codec.BOOL.optionalFieldOf("started", false).forGetter(vehicle -> vehicle.started),
            Codec.doubleRange(0, 1).optionalFieldOf("warmth", 0.0).forGetter(Vehicle::warmth),
            Codec.BOOL.optionalFieldOf("bell", false).forGetter(Vehicle::bell),
            Codec.intRange(0, 63).optionalFieldOf("lights", 0).forGetter(Vehicle::lights)
    ).apply(i, Vehicle::new));

    // What a locomotive's engine is doing: off, being started (a diesel's starter cranking it), or running.
    public static final int ENGINE_OFF = 0, ENGINE_STARTING = 1, ENGINE_RUNNING = 2;

    // What's in a tank, as it's saved: the fluid, how many mB of it, and how much of the next mB is used already.
    private record Tank(Fluid fluid, int amount, double used) {
        static final Tank NONE = new Tank(Fluids.EMPTY, 0, 0);
        static final Codec<Tank> CODEC = RecordCodecBuilder.create(i -> i.group(
                BuiltInRegistries.FLUID.byNameCodec().fieldOf("fluid").forGetter(Tank::fluid),
                Codec.intRange(0, Integer.MAX_VALUE).fieldOf("amount").forGetter(Tank::amount),
                Codec.doubleRange(0, 1).optionalFieldOf("used", 0.0).forGetter(Tank::used)
        ).apply(i, Tank::new));
    }

    // What's in one of its cargo's slots, as it's saved. One whose item is no longer known (its mod is gone) is read as
    // nothing, and the rest of the trains with it are still read.
    private record Stowed(int slot, Optional<ItemStack> stack) {
        static final Codec<Stowed> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.intRange(0, StockDefinition.Cargo.MAX_SLOTS - 1).fieldOf("slot").forGetter(Stowed::slot),
                ItemStack.CODEC.lenientOptionalFieldOf("item").forGetter(Stowed::stack)
        ).apply(i, Stowed::new));
    }

    private final UUID id;
    private final ResourceKey<StockDefinition> stock;
    private StockPose pose;
    // Whether its front faces the back of its train.
    private boolean flipped;
    // A locomotive's controls: the throttle's notch, the reverser (1 forward, towards its own front; 0 neutral; -1
    // reverse), and the brake's notch. Rolling stock has only the brake, which is its own (a handbrake): in a train with
    // a locomotive the locomotive's brake works the whole train's.
    private int throttle, reverser, brake;
    // Which of its doors stand open: a bit each, in its definition's order.
    private int doors;
    // What it holds (see StockDefinition.Hold, and Cargo below). Its tank, which is a locomotive's fuel or water or a wagon's load: the
    // fluid in it (none when it's empty), how many mB, and how much of the next mB is used already. A steam
    // locomotive's coal, in kg. An electric one's charge, in FE.
    private Fluid fluid;
    private int fluidAmount;
    private double fluidUsed;
    private double coal, energy;
    // A wagon's cargo: the items in its slots, as far along them as any has been used (a slot beyond is empty). And
    // how many slots' worth that is, each stack counting as the share of a full one it is: worked out when it's asked
    // for after the cargo has changed.
    private final List<ItemStack> cargo = new ArrayList<>();
    private double cargoFull;
    private boolean cargoCounted;
    // A locomotive's engine: whether it's started, and running; and how many ticks of starting it has left, which isn't
    // saved (one saved part way through starting is off).
    private boolean started;
    private int cranking;
    // And how warm it is, from 0, stone cold, to 1, at its working heat; and how many ticks it has been idling, running
    // with nothing asked of it, which isn't saved.
    private double warmth;
    private int idled;
    // Whether a locomotive's bell is ringing: it rings until it's turned off.
    private boolean bell;
    // What each set of a locomotive's lights is switched to (StockDefinition.Lights' OFF, DIM or BRIGHT): two bits a
    // set, in the sets' order.
    private int lights;
    // Not saved: the train it's in, the entity showing it, and how many checks in a row have found its track gone.
    @Nullable Train train;
    @Nullable StockEntity entity;
    int trackChecksFailed;
    // Nor what a locomotive's engine was doing last tick: the power it gave, in W; what it was using from its tank, in mB
    // an hour; and the coal it was burning, in kg an hour.
    private double output, using, firing;
    // Nor which of its tank's ports' lids a terminal has open, a bit each, by the port's place: the terminal working it
    // opens it again each tick it needs it open (TerminalSpot).
    private int lids;

    // New stock stands with its brake on.
    public Vehicle(ResourceKey<StockDefinition> stock, StockPose pose) {
        this(UUID.randomUUID(), stock, pose, false, 0, 0, NOTCHES, 0, Tank.NONE, 0, 0, List.of(), false, 0, false, 0);
    }

    private Vehicle(UUID id, ResourceKey<StockDefinition> stock, StockPose pose, boolean flipped, int throttle, int reverser, int brake, int doors,
            Tank tank, double coal, double energy, List<Stowed> cargo, boolean started, double warmth, boolean bell,
            int lights) {
        this.bell = bell;
        this.lights = lights;
        this.doors = doors;
        this.started = started;
        this.warmth = warmth;
        setFluid(tank.fluid, tank.amount);
        this.fluidUsed = this.fluidAmount > 0 ? tank.used : 0;
        this.coal = coal;
        this.energy = energy;
        for (Stowed stowed : cargo) {
            stowed.stack.ifPresent(stack -> setCargo(stowed.slot, stack));
        }
        this.id = id;
        this.stock = stock;
        this.pose = pose;
        this.flipped = flipped;
        this.throttle = throttle;
        this.reverser = reverser;
        this.brake = brake;
    }

    public UUID id() {
        return id;
    }

    public ResourceKey<StockDefinition> stock() {
        return stock;
    }

    // Its definition, or null when no data pack here has it.
    public @Nullable StockDefinition definition(HolderLookup.Provider registries) {
        return ModRegistries.stock(registries, stock);
    }

    public StockPose pose() {
        return pose;
    }

    // (Its train stands it; public for tests.)
    public void setPose(StockPose pose) {
        this.pose = pose;
    }

    // Whether its front faces the back of its train.
    public boolean flipped() {
        return flipped;
    }

    void setFlipped(boolean flipped) {
        this.flipped = flipped;
    }

    // 1 when it faces the way its train does, -1 when it's the other way round.
    int facing() {
        return flipped ? -1 : 1;
    }

    // Where the pulling face of its front or rear coupler is, at the top of the rails.
    public Vec3d face(StockDefinition definition, boolean front) {
        return pose.origin().add(pose.forward().scale(front ? definition.frontAhead() : definition.rearAhead()));
    }

    // Where its front or rear coupler swings about, and how long that coupler is from there to its pulling face.
    public Vec3d pivot(StockDefinition definition, boolean front) {
        return pose.point(definition.coupler(front).pivot());
    }

    public int throttle() {
        return throttle;
    }

    public int reverser() {
        return reverser;
    }

    public int brake() {
        return brake;
    }

    // Sets the controls, each kept within its range. Whoever sets them marks the Trains changed.
    public void setControls(int throttle, int reverser, int brake) {
        this.throttle = Math.clamp(throttle, 0, NOTCHES);
        this.reverser = Math.clamp(reverser, -1, 1);
        this.brake = Math.clamp(brake, 0, NOTCHES);
    }

    // Which of its doors stand open, a bit each.
    public int doors() {
        return doors;
    }

    public boolean doorOpen(int door) {
        return (doors >> door & 1) != 0;
    }

    // Opens or shuts a door. Whoever does marks the Trains changed.
    public void setDoorOpen(int door, boolean open) {
        doors = open ? doors | 1 << door : doors & ~(1 << door);
    }

    // Which of its ports' lids stand open, a bit each.
    public int lids() {
        return lids;
    }

    public boolean lidOpen(int port) {
        return (lids >> port & 1) != 0;
    }

    public void setLidOpen(int port, boolean open) {
        lids = open ? lids | 1 << port : lids & ~(1 << port);
    }

    // Whether a locomotive's bell is ringing.
    public boolean bell() {
        return bell;
    }

    // What its sets of lights are switched to, two bits a set.
    public int lights() {
        return lights;
    }

    // What one set of its lights is switched to: off, dim or bright.
    public int light(StockDefinition.Lights set) {
        return Math.min(lights >> 2 * set.ordinal() & 3, StockDefinition.Lights.BRIGHT);
    }

    // Switches a set of its lights. Whoever does marks the Trains changed.
    public void setLight(StockDefinition.Lights set, int to) {
        lights = lights & ~(3 << 2 * set.ordinal()) | Math.clamp(to, StockDefinition.Lights.OFF, StockDefinition.Lights.BRIGHT) << 2 * set.ordinal();
    }

    // Starts its bell ringing, or stops it. Whoever does marks the Trains changed.
    public void setBell(boolean bell) {
        this.bell = bell;
    }

    // The fluid in its tank (Fluids.EMPTY when there's none), and how many mB of it.
    public Fluid fluid() {
        return fluid;
    }

    public int fluidAmount() {
        return fluidAmount;
    }

    // Puts this in its tank, in place of what's there. Whoever does marks the Trains changed.
    public void setFluid(Fluid fluid, int amount) {
        boolean none = amount <= 0 || fluid == Fluids.EMPTY;
        if (none || fluid != this.fluid) {
            fluidUsed = 0;
        }
        this.fluid = none ? Fluids.EMPTY : fluid;
        fluidAmount = none ? 0 : amount;
    }

    // What its tank's fluid weighs, in kg, a mB being a litre, at the fluid's own density. (A tank that holds more mB
    // than it has litres weighs less, and one with a density of its own weighs by that: StockDefinition.Store.weight.)
    public double load() {
        return fluidAmount <= 0 ? 0 : fluidAmount * Math.max(0, fluid.getFluidType().getDensity()) / 1000.0;
    }

    // The coal in its bunker, in kg, and the charge in its battery, in FE.
    public double coal() {
        return coal;
    }

    public double energy() {
        return energy;
    }

    // Sets them. Whoever does marks the Trains changed.
    public void setCoal(double coal) {
        this.coal = Math.max(0, coal);
    }

    public void setEnergy(double energy) {
        this.energy = Math.max(0, energy);
    }

    // What's in one of its cargo's slots: the stack itself, which whoever changes it says so of (cargoChanged).
    public ItemStack cargo(int slot) {
        return slot >= 0 && slot < cargo.size() ? cargo.get(slot) : ItemStack.EMPTY;
    }

    // Puts this in one of its cargo's slots, in place of what's there. Whoever does marks the Trains changed.
    public void setCargo(int slot, ItemStack stack) {
        if (slot < 0 || slot >= StockDefinition.Cargo.MAX_SLOTS) {
            return;
        }
        while (cargo.size() <= slot) {
            cargo.add(ItemStack.EMPTY);
        }
        cargo.set(slot, stack);
        cargoCounted = false;
    }

    // What's in its cargo's slots has changed (a stack in one has grown or shrunk).
    public void cargoChanged() {
        cargoCounted = false;
    }

    // How many slots' worth of items its cargo holds: a full stack is one, half a stack a half.
    public double cargoFull() {
        if (!cargoCounted) {
            cargoFull = 0;
            for (ItemStack stack : cargo) {
                if (!stack.isEmpty()) {
                    cargoFull += Math.min(1, (double) stack.getCount() / stack.getMaxStackSize());
                }
            }
            cargoCounted = true;
        }
        return cargoFull;
    }

    // Takes everything out of its cargo, and gives it.
    public List<ItemStack> emptyCargo() {
        List<ItemStack> taken = cargo.stream().filter(stack -> !stack.isEmpty()).toList();
        cargo.clear();
        cargoCounted = false;
        return taken;
    }

    private List<Stowed> stowed() {
        List<Stowed> stowed = new ArrayList<>();
        for (int slot = 0; slot < cargo.size(); slot++) {
            if (!cargo.get(slot).isEmpty()) {
                stowed.add(new Stowed(slot, Optional.of(cargo.get(slot))));
            }
        }
        return stowed;
    }

    // Uses some of what's in its tank, in mB (a small part of one, most ticks), some of its coal, in kg, and some of
    // its charge, in FE. Says whether any of them went.
    boolean use(double fluid, double coal, double energy) {
        boolean used = false;
        if (fluidAmount > 0 && fluid > 0) {
            fluidUsed += fluid;
            int whole = (int) Math.min(Math.floor(fluidUsed), fluidAmount);
            fluidUsed -= whole;
            setFluid(this.fluid, fluidAmount - whole);
            used = true;
        }
        if (this.coal > 0 && coal > 0) {
            this.coal = Math.max(0, this.coal - coal);
            used = true;
        }
        if (this.energy > 0 && energy > 0) {
            this.energy = Math.max(0, this.energy - energy);
            used = true;
        }
        return used;
    }

    // What its engine is doing: one of the ENGINE_ numbers.
    public int engine() {
        return started ? ENGINE_RUNNING : cranking > 0 ? ENGINE_STARTING : ENGINE_OFF;
    }

    // Starts its engine, if it's off: after that many ticks of starting it runs, or at once for none. Whether it has
    // what it runs on is for whoever starts it to see to (Train.fed): without, it stops again. Whoever does marks the
    // Trains changed.
    public void start(int ticks) {
        if (engine() == ENGINE_OFF) {
            started = ticks <= 0;
            cranking = Math.max(0, ticks);
        }
    }

    // Stops its engine. Whoever does marks the Trains changed.
    public void stop() {
        started = false;
        cranking = 0;
    }

    // How warm its engine is, from 0, stone cold, to 1, at its working heat; and how many ticks it has been idling.
    public double warmth() {
        return warmth;
    }

    public int idled() {
        return idled;
    }

    public void setWarmth(double warmth) {
        this.warmth = Math.clamp(warmth, 0, 1);
    }

    // A tick of its engine warming (or, by less than nothing, cooling), and of its idling or not.
    void warm(double by, boolean idling) {
        setWarmth(warmth + by);
        idled = idling ? idled + 1 : 0;
    }

    // A tick of its engine's own: one being started is a tick nearer running, and one without what it runs on stops.
    void turnOver(boolean fed) {
        if (!fed) {
            stop();
        } else if (cranking > 0 && --cranking == 0) {
            started = true;
        }
    }

    // What its engine was doing last tick: the power it gave, in W (a diesel-electric's generator, a steam engine's
    // cylinders, what an electric one drew); what it was using from its tank, in mB an hour (fuel, or water); and the
    // coal it was burning, in kg an hour. Nothing for stock without an engine, or one that isn't running.
    public double output() {
        return output;
    }

    public double using() {
        return using;
    }

    public double firing() {
        return firing;
    }

    void setPlant(double output, double using, double firing) {
        this.output = output;
        this.using = using;
        this.firing = firing;
    }

    // The train it's in.
    public Train train() {
        if (train == null) {
            throw new IllegalStateException("A vehicle outside a train");
        }
        return train;
    }

    // The entity showing it, or null while it isn't shown (its chunks aren't loaded).
    public @Nullable StockEntity entity() {
        return entity;
    }
}
