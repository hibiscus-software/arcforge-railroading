/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;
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
// standing against that end, or lets go of what's coupled there.
public class LocomotiveEntity extends StockEntity {
    // How many ticks a held key takes to move its handle another notch.
    private static final int REPEAT = 4;
    // What a driver's client shows them (StockHud): the controls, packed as the throttle's notch, then the reverser, then
    // the brake's notch, four bits each; the train's speed in km/h; and what the coupler last did, which changes each time
    // it's worked (the low two bits say what: 1 coupled, 2 let go, 3 nothing there).
    private static final EntityDataAccessor<Integer> DATA_CONTROLS = SynchedEntityData.defineId(LocomotiveEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_SPEED = SynchedEntityData.defineId(LocomotiveEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_COUPLER = SynchedEntityData.defineId(LocomotiveEntity.class, EntityDataSerializers.INT);

    // Server side, of the driver's keys: how long forward or back has been held, and whether left or right was down.
    private int held;
    private boolean levered;

    public LocomotiveEntity(EntityType<? extends LocomotiveEntity> type, Level level) {
        super(type, level);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder entityData) {
        super.defineSynchedData(entityData);
        entityData.define(DATA_CONTROLS, 0);
        entityData.define(DATA_SPEED, 0);
        entityData.define(DATA_COUPLER, 0);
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

    // What the coupler last did: a number that changes each time it's worked, whose low two bits are 1 for coupled, 2
    // for let go and 3 for nothing there to couple to. 0 before it's ever worked.
    public int couplerNotice() {
        return entityData.get(DATA_COUPLER);
    }

    // Used with an empty seat, it's got into.
    @Override
    public InteractionResult interact(Player player, InteractionHand hand, Vec3 location) {
        StockDefinition definition = definition();
        if (definition == null || definition.cab().isEmpty() || player.isSecondaryUseActive() || !getPassengers().isEmpty()) {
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

    // Out of the cab, the driver is put down beside it, on the seat's side if there's room and the other if not.
    @Override
    public Vec3 getDismountLocationForPassenger(LivingEntity passenger) {
        StockDefinition definition = definition();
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
        int did = switch (Trains.get(level).work(level, vehicle, front)) {
            case COUPLED -> 1;
            case UNCOUPLED -> 2;
            case NOTHING -> 3;
        };
        entityData.set(DATA_COUPLER, (entityData.get(DATA_COUPLER) >> 2) + 1 << 2 | did);
    }
}
