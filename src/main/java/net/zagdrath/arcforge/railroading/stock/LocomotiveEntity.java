/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock;

import java.util.List;

import net.minecraft.util.Mth;
import org.jspecify.annotations.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.fluids.FluidStack;
import net.zagdrath.arcforge.railroading.config.RailroadingConfig;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.TrackTurnouts;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;
import net.zagdrath.arcforge.railroading.track.graph.TrackGraph;
import net.zagdrath.arcforge.railroading.track.graph.TrackPosition;
import net.zagdrath.arcforge.railroading.train.Train;
import net.zagdrath.arcforge.railroading.train.Trains;
import net.zagdrath.arcforge.railroading.train.Vehicle;

// Stock that moves itself: a locomotive. A player gets into its cab by using it, and drives it from the seat with their
// movement keys, which the server reads as they hold them, while their client shows them the controls (StockHud):
// - forward and back work one handle, a notch every few ticks: forward lets the brake off notch by notch and then opens
//   the throttle; back closes the throttle and then puts the brake on;
// - left and right move the reverser a step, towards reverse and towards forward, with the throttle closed.
// The controls stay as they're left when the driver gets out (sneak).
//
// The couple key works the coupler at the end of the locomotive the driver is looking towards: it couples to stock
// standing against that end, or lets go of what's coupled there. The switch key throws the next switch ahead of the
// train.
//
// A diesel-electric's fuel tank is opened by looking at it on the locomotive and using it (StockTargets): FuelTankMenu.
// What it holds and what the engine is doing are synced to every client, for that screen and the driver's.
public class LocomotiveEntity extends StockEntity {
    // How many ticks a held key takes to move its handle another notch.
    private static final int REPEAT = 4;
    // What a driver's client shows them (StockHud): the controls, packed as the throttle's notch, then the reverser, then
    // the brake's notch, four bits each; the train's speed in km/h; and what the couple or switch key last did, which
    // changes each time one is pressed (see notice).
    private static final EntityDataAccessor<Integer> DATA_CONTROLS = SynchedEntityData.defineId(LocomotiveEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_SPEED = SynchedEntityData.defineId(LocomotiveEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_NOTICE = SynchedEntityData.defineId(LocomotiveEntity.class, EntityDataSerializers.INT);
    // What's in its fuel tank: how many mB, and of which fluid, by its number in the registry. And what its engine is
    // doing: the electricity its generator is giving, in kW, in the low sixteen bits, and above them the fuel it's
    // burning, in mB an hour.
    private static final EntityDataAccessor<Integer> DATA_FUEL = SynchedEntityData.defineId(LocomotiveEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_FUEL_FLUID = SynchedEntityData.defineId(LocomotiveEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_PLANT = SynchedEntityData.defineId(LocomotiveEntity.class, EntityDataSerializers.INT);

    // What a notice says: the coupler coupled, let go, or had nothing to couple to; there's no switch ahead, or the
    // driver may not throw it; and from NOTICE_SWITCH on, a switch thrown, to the route that many along SWITCH_ROUTES.
    public static final int NOTICE_COUPLED = 1, NOTICE_UNCOUPLED = 2, NOTICE_NOTHING_TO_COUPLE = 3, NOTICE_NO_SWITCH = 4, NOTICE_SWITCH_REFUSED = 5,
            NOTICE_SWITCH = 8;
    // A turnout's routes, as TrackTurnouts names them.
    public static final List<String> SWITCH_ROUTES = List.of("straight", "left", "middle", "right");
    // How far from the seat a player's eyes may be for them to sit down in it, in blocks.
    private static final double SIT_REACH = 6;
    // How far ahead of the train along the track the switch key reaches, in blocks.
    private static final double SWITCH_REACH = 128;
    // How far from the fuel tank a player's eyes may be for them to open it, and keep it open, in blocks.
    private static final double TANK_REACH = 7;

    // Server side, of the driver's keys: how long forward or back has been held, and whether left or right was down.
    private int held;
    private boolean levered;
    // The rider last put in their seat, when, and the way the locomotive faced then (as yaw): they're turned as it turns
    // from one tick to the next.
    private @Nullable Entity turnedWith;
    private int turnedAt;
    private float facingBefore;

    public LocomotiveEntity(EntityType<? extends LocomotiveEntity> type, Level level) {
        super(type, level);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder entityData) {
        super.defineSynchedData(entityData);
        entityData.define(DATA_CONTROLS, 0);
        entityData.define(DATA_SPEED, 0);
        entityData.define(DATA_NOTICE, 0);
        entityData.define(DATA_FUEL, 0);
        entityData.define(DATA_FUEL_FLUID, BuiltInRegistries.FLUID.getId(Fluids.EMPTY));
        entityData.define(DATA_PLANT, 0);
    }

    // Its fuel tank, or null when it hasn't one.
    public StockDefinition.@Nullable Tank tank() {
        StockDefinition definition = definition();
        return definition == null ? null : definition.engine().flatMap(StockDefinition.Engine::tank).orElse(null);
    }

    // What's in its fuel tank, as a client has it from the server.
    public FluidStack fuel() {
        int amount = entityData.get(DATA_FUEL);
        Fluid fluid = BuiltInRegistries.FLUID.byId(entityData.get(DATA_FUEL_FLUID));
        return amount <= 0 || fluid == Fluids.EMPTY ? FluidStack.EMPTY : new FluidStack(fluid, amount);
    }

    // Whether it has a fuel tank with nothing in it: its engine won't run.
    public boolean outOfFuel() {
        return tank() != null && entityData.get(DATA_FUEL) <= 0;
    }

    // What its engine is doing, as a client has it: the electricity its generator is giving, in kW, and the fuel it's
    // burning, in mB an hour of play (so with the config's fuelUse in it). Neither while it's shut down.
    public int outputKw() {
        return entityData.get(DATA_PLANT) & 0xFFFF;
    }

    public int burning() {
        return entityData.get(DATA_PLANT) >>> 16;
    }

    // Whether a player is near enough the fuel tank to have it open: their eyes within reach of its box.
    public boolean tankReached(Player player) {
        StockDefinition.Tank tank = tank();
        if (tank == null) {
            return false;
        }
        Vec3d eye = TrackNodes.toVec3d(player.getEyePosition().subtract(position()));
        StockFrame frame = frame();
        double[] at = {eye.dot(frame.right()), eye.dot(frame.up()), -eye.dot(frame.forward())};
        Vec3d min = tank.box().min().scale(StockDefinition.PX), max = tank.box().max().scale(StockDefinition.PX);
        double[] low = {min.x(), min.y(), min.z()}, high = {max.x(), max.y(), max.z()};
        double square = 0;
        for (int axis = 0; axis < 3; axis++) {
            double off = Math.max(0, Math.max(low[axis] - at[axis], at[axis] - high[axis]));
            square += off * off;
        }
        return square <= TANK_REACH * TANK_REACH;
    }

    // A player opens the fuel tank, which they have to be near. Says whether it's theirs to open.
    public boolean useTank(Player player) {
        StockDefinition.Tank tank = tank();
        if (tank == null || vehicle() == null || !tankReached(player)) {
            return false;
        }
        player.openMenu(new SimpleMenuProvider((containerId, inventory, opener) -> new FuelTankMenu(containerId, inventory, this), partName(tank.name())),
                buffer -> buffer.writeVarInt(getId()));
        return true;
    }

    // The controls and the speed, as a client has them from the server.
    public int throttle() {
        return entityData.get(DATA_CONTROLS) & 15;
    }

    public int reverser() {
        return (entityData.get(DATA_CONTROLS) >> 4 & 15) - 1;
    }

    public int brake() {
        return entityData.get(DATA_CONTROLS) >> 8 & 15;
    }

    public int speedKmh() {
        return entityData.get(DATA_SPEED);
    }

    // What the couple or switch key last did: a number that changes each time one is pressed, 0 before either ever was.
    // Its low four bits say what (noticeCode), the next eight how far ahead the switch was (noticeDistance).
    public int notice() {
        return entityData.get(DATA_NOTICE);
    }

    // What the last notice says: one of the NOTICE_ numbers, or for a switch thrown, NOTICE_SWITCH and on from it, by the
    // route it's now set for (straight on, the left, the middle, the right).
    public int noticeCode() {
        return notice() & 15;
    }

    // How far ahead of the train the switch last thrown was, in blocks along the track.
    public int noticeDistance() {
        return notice() >> 4 & 255;
    }

    // Tells the driver's client what a key did.
    private void notice(int code, int distance) {
        entityData.set(DATA_NOTICE, (notice() >>> 12) + 1 << 12 | Math.clamp(distance, 0, 255) << 4 | code);
    }

    // A player sits down in the driver's chair, which has to be empty and within their reach. Says whether they did.
    public boolean sit(Player player) {
        StockDefinition definition = definition();
        if (definition == null || definition.cab().isEmpty() || !getPassengers().isEmpty() || player.isPassenger() || level().isClientSide()) {
            return false;
        }
        return player.getEyePosition().distanceTo(bodyPoint(definition.cab().get().seat())) <= SIT_REACH && player.startRiding(this);
    }

    // Used with an empty seat, it's got into: unless its model has the driver's chair, when it's the chair that's used
    // (StockTargets), from inside the cab.
    @Override
    public InteractionResult interact(Player player, InteractionHand hand, Vec3 location) {
        StockDefinition definition = definition();
        if (definition == null || definition.cab().isEmpty() || definition.cab().get().chair().isPresent() || player.isSecondaryUseActive()
                || !getPassengers().isEmpty()) {
            return InteractionResult.PASS;
        }
        if (level().isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        return player.startRiding(this) ? InteractionResult.SUCCESS : InteractionResult.PASS;
    }

    // One seat, for a player.
    @Override
    protected boolean canAddPassenger(Entity passenger) {
        return getPassengers().isEmpty() && passenger instanceof Player;
    }

    @Override
    public Vec3 getPassengerRidingPosition(Entity passenger) {
        StockDefinition definition = definition();
        return definition == null || definition.cab().isEmpty() ? super.getPassengerRidingPosition(passenger) : bodyPoint(definition.cab().get().seat());
    }

    // The driver turns with the locomotive as it goes round a curve, as someone sitting in it would: what was ahead of
    // them stays ahead. (Their own client does the turning: it's theirs to say which way they look.)
    @Override
    protected void positionRider(Entity passenger, Entity.MoveFunction moveFunction) {
        super.positionRider(passenger, moveFunction);
        float facing = yaw(frame().forward());
        if (passenger == turnedWith && tickCount - turnedAt <= 1 && passenger.isLocalInstanceAuthoritative()) {
            float turned = Mth.wrapDegrees(facing - facingBefore);
            // (Only where they look now: where they looked last tick stays, so the frames between turn them as evenly
            // as the locomotive is drawn turning.)
            passenger.setYRot(passenger.getYRot() + turned);
            passenger.setYHeadRot(passenger.getYHeadRot() + turned);
            if (passenger instanceof LivingEntity living) {
                living.yBodyRot += turned;
            }
        }
        turnedWith = passenger;
        turnedAt = tickCount;
        facingBefore = facing;
    }

    // Getting up, the driver is stood where the cab says (on its floor, beside the chair); or where it doesn't, put down
    // on the ground beside the locomotive, on the seat's side if there's room and the other if not.
    @Override
    public Vec3 getDismountLocationForPassenger(LivingEntity passenger) {
        StockDefinition definition = definition();
        if (definition != null && definition.cab().isPresent() && definition.cab().get().exit().isPresent()) {
            return bodyPoint(definition.cab().get().exit().get());
        }
        if (definition != null && definition.cab().isPresent()) {
            Vec3d seat = definition.cab().get().seat();
            double beside = definition.bodyWidth() / 2 + 16;
            for (double side : new double[] {seat.x() < 0 ? -beside : beside, seat.x() < 0 ? beside : -beside}) {
                // Down on the ground the track is laid on: the rail top is 5 px above it.
                Vec3 at = bodyPoint(new Vec3d(side, -5, seat.z()));
                AABB box = passenger.getDimensions(passenger.getPose()).makeBoundingBox(at).deflate(1e-3);
                if (level().noCollision(passenger, box)) {
                    return at;
                }
            }
        }
        return super.getDismountLocationForPassenger(passenger);
    }

    @Override
    public void tick() {
        super.tick();
        Vehicle vehicle = vehicle();
        if (vehicle == null) {
            return;
        }
        if (getFirstPassenger() instanceof ServerPlayer driver) {
            drive(driver.getLastClientInput());
        } else {
            held = 0;
            levered = false;
        }
        entityData.set(DATA_CONTROLS, vehicle.throttle() | vehicle.reverser() + 1 << 4 | vehicle.brake() << 8);
        entityData.set(DATA_SPEED, (int) Math.round(Math.abs(vehicle.train().speed()) * 3.6));
        entityData.set(DATA_FUEL, vehicle.fuelAmount());
        entityData.set(DATA_FUEL_FLUID, BuiltInRegistries.FLUID.getId(vehicle.fuel()));
        entityData.set(DATA_PLANT, (int) Math.clamp(Math.round(vehicle.output() / 1000), 0, 0xFFFF)
                | (int) Math.clamp(Math.round(vehicle.burning() * RailroadingConfig.FUEL_USE.get()), 0, 0x7FFF) << 16);
    }

    // A tick of the driver's keys on the controls. Says whether it moved any. Public for tests.
    public boolean drive(Input input) {
        Vehicle vehicle = vehicle();
        if (vehicle == null) {
            return false;
        }
        int throttle = vehicle.throttle(), reverser = vehicle.reverser(), brake = vehicle.brake();
        int handle = (input.forward() ? 1 : 0) - (input.backward() ? 1 : 0);
        if (handle == 0) {
            held = 0;
        } else if (held++ % REPEAT == 0) {
            if (handle > 0) {
                if (brake > 0) {
                    brake--;
                } else if (reverser != 0) {
                    throttle++;
                }
            } else if (throttle > 0) {
                throttle--;
            } else {
                brake++;
            }
        }
        int lever = (input.right() ? 1 : 0) - (input.left() ? 1 : 0);
        if (lever != 0 && !levered && throttle == 0) {
            reverser += lever;
        }
        levered = lever != 0;
        if (Math.clamp(throttle, 0, Vehicle.NOTCHES) == vehicle.throttle() && Math.clamp(reverser, -1, 1) == vehicle.reverser()
                && Math.clamp(brake, 0, Vehicle.NOTCHES) == vehicle.brake()) {
            return false;
        }
        vehicle.setControls(throttle, reverser, brake);
        if (level() instanceof ServerLevel level) {
            Trains.get(level).setDirty();
        }
        return true;
    }

    // The driver pressed the couple key: the coupler at the end they're looking towards is worked, and their client is
    // told what it did.
    public void couple(ServerPlayer driver) {
        Vehicle vehicle = vehicle();
        if (vehicle == null || !(level() instanceof ServerLevel level)) {
            return;
        }
        Vec3 look = driver.getLookAngle();
        Vec3d forward = vehicle.pose().forward();
        boolean front = look.x * forward.x() + look.z * forward.z() >= 0;
        notice(switch (Trains.get(level).work(level, vehicle, front)) {
            case COUPLED -> NOTICE_COUPLED;
            case UNCOUPLED -> NOTICE_UNCOUPLED;
            case NOTHING -> NOTICE_NOTHING_TO_COUPLE;
        }, 0);
    }

    // The driver pressed the switch key: the next switch ahead of the train is thrown to its next route, as its stand
    // would throw it (it needn't have one), and their client is told which way it's set now. Ahead is the way the train
    // is going; standing, the way the reverser is set; and with that in neutral, the way the driver is looking. It's the
    // train's leading wheel the switch is ahead of, so not one the train is standing over. A driver who couldn't throw
    // the switch at its stand (the world's spawn protection, adventure mode) can't from here either.
    public void throwSwitch(Player driver) {
        Vehicle vehicle = vehicle();
        if (vehicle == null || !(level() instanceof ServerLevel level)) {
            return;
        }
        Train train = vehicle.train();
        // Along the train: its own front is the train's unless it's flipped.
        int own = vehicle.flipped() ? -1 : 1;
        double way = train.speed();
        if (way == 0) {
            way = vehicle.reverser() * own;
        }
        if (way == 0) {
            Vec3 look = driver.getLookAngle();
            Vec3d forward = vehicle.pose().forward();
            way = look.x * forward.x() + look.z * forward.z() >= 0 ? own : -own;
        }
        TrackPosition from = train.leading(TrackGraph.get(level), way > 0);
        TrackTurnouts.Ahead ahead = from == null ? null : TrackTurnouts.ahead(level, from, SWITCH_REACH);
        if (ahead == null) {
            notice(NOTICE_NO_SWITCH, 0);
            return;
        }
        TrackTurnouts.Turnout turnout = ahead.turnout();
        String set = driver.mayBuild() && level.mayInteract(driver, turnout.node()) ? TrackTurnouts.flip(level, turnout) : null;
        if (set == null) {
            notice(NOTICE_SWITCH_REFUSED, 0);
            return;
        }
        BlockPos heard = turnout.stand() != null ? turnout.stand() : turnout.node();
        level.playSound(null, heard, SoundEvents.IRON_TRAPDOOR_OPEN, SoundSource.BLOCKS, 0.7F, 0.7F);
        notice(NOTICE_SWITCH + SWITCH_ROUTES.indexOf(set), (int) Math.round(ahead.distance()));
    }
}
