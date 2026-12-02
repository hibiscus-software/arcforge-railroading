/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock;

import java.util.Locale;

import net.minecraft.network.chat.Component;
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
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;
import net.zagdrath.arcforge.railroading.train.Trains;
import net.zagdrath.arcforge.railroading.train.Vehicle;

// Stock that moves itself: a locomotive. A player gets into its cab by using it, and drives it from the seat with their
// movement keys, which the server reads as they hold them:
// - forward and back work one handle, a notch every few ticks: forward lets the brake off notch by notch and then opens
//   the throttle; back closes the throttle and then puts the brake on;
// - left and right move the reverser a step, towards reverse and towards forward, with the throttle closed.
// The controls stay as they're left when the driver gets out (sneak).
public class LocomotiveEntity extends StockEntity {
    // How many ticks a held key takes to move its handle another notch.
    private static final int REPEAT = 4;
    // How often the driver is shown the controls while nothing changes, in ticks.
    private static final int STATUS_INTERVAL = 20;

    // Server side, of the driver's keys: how long forward or back has been held, and whether left or right was down.
    private int held;
    private boolean levered;

    public LocomotiveEntity(EntityType<? extends LocomotiveEntity> type, Level level) {
        super(type, level);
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
        if (level() instanceof ServerLevel && getFirstPassenger() instanceof ServerPlayer driver && vehicle() != null) {
            if (drive(driver.getLastClientInput()) || tickCount % STATUS_INTERVAL == 0) {
                driver.sendOverlayMessage(status(vehicle()));
            }
        } else {
            held = 0;
            levered = false;
        }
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

    // What the driver is shown: the controls and the speed.
    private static Component status(Vehicle vehicle) {
        String prefix = "message." + ArcforgeRailroading.MODID + ".stock.";
        Component reverser = Component.translatable(prefix + (vehicle.reverser() > 0 ? "forward" : vehicle.reverser() < 0 ? "reverse" : "neutral"));
        return Component.translatable(prefix + "controls", vehicle.throttle(), reverser, vehicle.brake(),
                String.format(Locale.ROOT, "%.0f", Math.abs(vehicle.train().speed()) * 3.6));
    }
}
