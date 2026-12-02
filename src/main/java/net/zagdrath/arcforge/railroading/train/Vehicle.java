/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.train;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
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
            Fuel.CODEC.optionalFieldOf("fuel", Fuel.NONE).forGetter(vehicle -> new Fuel(vehicle.fuel, vehicle.fuelAmount, vehicle.fuelBurnt))
    ).apply(i, Vehicle::new));

    // What's in a fuel tank, as it's saved: the fluid, how many mB of it, and how much of the next mB is burnt already.
    private record Fuel(Fluid fluid, int amount, double burnt) {
        static final Fuel NONE = new Fuel(Fluids.EMPTY, 0, 0);
        static final Codec<Fuel> CODEC = RecordCodecBuilder.create(i -> i.group(
                BuiltInRegistries.FLUID.byNameCodec().fieldOf("fluid").forGetter(Fuel::fluid),
                Codec.intRange(0, Integer.MAX_VALUE).fieldOf("amount").forGetter(Fuel::amount),
                Codec.doubleRange(0, 1).optionalFieldOf("burnt", 0.0).forGetter(Fuel::burnt)
        ).apply(i, Fuel::new));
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
    // A locomotive's fuel tank: the fluid in it (none when it's empty), how many mB, and how much of the next mB is
    // burnt already.
    private Fluid fuel;
    private int fuelAmount;
    private double fuelBurnt;
    // Not saved: the train it's in, the entity showing it, and how many checks in a row have found its track gone.
    @Nullable Train train;
    @Nullable StockEntity entity;
    int trackChecksFailed;
    // Nor what a locomotive's engine was doing last tick: the electricity its generator gave, in W, and the fuel it was
    // burning, in mB an hour.
    private double output, burning;

    // New stock stands with its brake on.
    public Vehicle(ResourceKey<StockDefinition> stock, StockPose pose) {
        this(UUID.randomUUID(), stock, pose, false, 0, 0, NOTCHES, 0, Fuel.NONE);
    }

    private Vehicle(UUID id, ResourceKey<StockDefinition> stock, StockPose pose, boolean flipped, int throttle, int reverser, int brake, int doors,
            Fuel fuel) {
        this.doors = doors;
        setFuel(fuel.fluid, fuel.amount);
        this.fuelBurnt = this.fuelAmount > 0 ? fuel.burnt : 0;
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

    void setPose(StockPose pose) {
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

    // The fluid in its fuel tank (Fluids.EMPTY when there's none), and how many mB of it.
    public Fluid fuel() {
        return fuel;
    }

    public int fuelAmount() {
        return fuelAmount;
    }

    // Puts this in its fuel tank, in place of what's there. Whoever does marks the Trains changed.
    public void setFuel(Fluid fluid, int amount) {
        boolean none = amount <= 0 || fluid == Fluids.EMPTY;
        if (none || fluid != fuel) {
            fuelBurnt = 0;
        }
        fuel = none ? Fluids.EMPTY : fluid;
        fuelAmount = none ? 0 : amount;
    }

    // Burns some of its fuel, in mB (a small part of one, most ticks). Says whether a whole mB went from the tank.
    boolean burn(double amount) {
        if (fuelAmount <= 0 || amount <= 0) {
            return false;
        }
        fuelBurnt += amount;
        int whole = (int) Math.min(Math.floor(fuelBurnt), fuelAmount);
        if (whole == 0) {
            return false;
        }
        fuelBurnt -= whole;
        setFuel(fuel, fuelAmount - whole);
        return true;
    }

    // What its engine was doing last tick: the electricity its generator gave, in W, and the fuel it was burning, in mB
    // an hour. Nothing for stock without an engine that burns fuel, or one that isn't running.
    public double output() {
        return output;
    }

    public double burning() {
        return burning;
    }

    void setPlant(double output, double burning) {
        this.output = output;
        this.burning = burning;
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
