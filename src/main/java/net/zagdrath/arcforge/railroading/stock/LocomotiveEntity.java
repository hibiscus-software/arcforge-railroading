/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import net.minecraft.util.Mth;
import org.jspecify.annotations.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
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
import net.zagdrath.arcforge.railroading.config.RailroadingConfig;
import net.zagdrath.arcforge.railroading.registry.ModSounds;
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
// train. The engine key starts the engine, and stops it.
//
// The same controls have handles on the control stand in the cab, where the model has them: each stands where its
// control is set, however it was moved, and anyone in reach of one moves it a place at a time (lever), which the
// client asks for with the scroll wheel while they look at it (StockTargets).
//
// Its horn and its bell are its driver's too, each by its own key: the horn sounds for as long as its key is held, and
// the bell rings from one press of its key to the next. Where the control stand has handles for them, anyone in reach
// works those the same way, with the use key. The horn stops when whoever is sounding it lets go, gets up or goes. The
// bell is the vehicle's, as its controls are, and rings on with nobody aboard until it's turned off. Every client is
// told of both, and plays them (StockEffects).
//
// What its engine is doing is synced to every client, for the screens of its stores (StockStoreMenu) and the driver's
// panel. Each client turns its fans' rotors by it, where its model has them (StockDefinition.Fan): they spin while the
// engine runs, faster as it's opened up.
public class LocomotiveEntity extends StockEntity {
    // How many ticks a held key takes to move its handle another notch.
    private static final int REPEAT = 4;
    // What a driver's client shows them (StockHud): the controls, packed as the throttle's notch, then the reverser, then
    // the brake's notch, four bits each, and then of the engine: what it's doing (Vehicle's ENGINE_ numbers), two bits;
    // how warm it is, in 255ths; and how long it's been idling, in couples of seconds up to 510, eight bits each; the train's speed in km/h; and what the couple or switch key last did, which
    // changes each time one is pressed (see notice).
    private static final EntityDataAccessor<Integer> DATA_CONTROLS = SynchedEntityData.defineId(LocomotiveEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_SPEED = SynchedEntityData.defineId(LocomotiveEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_NOTICE = SynchedEntityData.defineId(LocomotiveEntity.class, EntityDataSerializers.INT);
    // What its engine is doing: the power it's giving, in kW, in the low sixteen bits, and above them what it's using
    // from its tank, in mB an hour; and the coal it's burning, in kg an hour.
    private static final EntityDataAccessor<Integer> DATA_PLANT = SynchedEntityData.defineId(LocomotiveEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_FIRING = SynchedEntityData.defineId(LocomotiveEntity.class, EntityDataSerializers.INT);
    // Whether its horn is sounding and its bell ringing, a bit each.
    // What each set of its lights is switched to, two bits a set (Vehicle.lights).
    private static final EntityDataAccessor<Byte> DATA_LIGHTS = SynchedEntityData.defineId(LocomotiveEntity.class, EntityDataSerializers.BYTE);
    private static final EntityDataAccessor<Byte> DATA_SIGNALS = SynchedEntityData.defineId(LocomotiveEntity.class, EntityDataSerializers.BYTE);
    private static final int SIGNAL_HORN = 1, SIGNAL_BELL = 2;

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
    // How far from a handle on the control stand a player's eyes may be for them to move it, in blocks; and how far a
    // client draws a handle moving each tick, as a share of its whole swing: one that's moved a place at a time, and
    // one that's pressed, which is quicker.
    private static final double LEVER_REACH = 6;
    private static final float LEVER_EASE = 0.05F, PRESS_EASE = 0.25F;
    // How fast its fans' rotors turn, in degrees a tick: with the engine idling, about 33 turns a minute, and in the
    // last notch, 100. (Nothing like as fast as a real fan, which would only flicker: slow enough to be seen turning,
    // and turning the way it does, a frame at a time.)
    private static final float FAN_IDLE = 10, FAN_FULL = 30;
    // How much faster they turn each tick while they spin up, and how much slower while they run down: three seconds
    // from rest to their fastest, and six back.
    private static final float FAN_UP = 0.5F, FAN_DOWN = 0.25F;
    // How far round each fan stands from the one before it, in degrees: no two are in step, whatever the number of
    // their blades.
    private static final float FAN_STEP = 47;

    // Server side, of the driver's keys: how long forward or back has been held, and whether left or right was down.
    private int held;
    private boolean levered;
    // The rider last put in their seat, when, and the way the locomotive faced then (as yaw): they're turned as it turns
    // from one tick to the next.
    // And the players sounding the horn.
    private final Set<Player> sounding = new HashSet<>();
    private @Nullable Entity turnedWith;
    private int turnedAt;
    private float facingBefore;
    // Client side: how far each control's handle is drawn from its first place to its last, 0 to 1, this tick and last,
    // by the control's number; and whether they've been set yet.
    private final float[] levers = new float[StockDefinition.Control.values().length], leversBefore = new float[levers.length];
    private boolean leversSet;
    // And how fast its fans' rotors are turning, in degrees a tick, and how far round they've turned, in degrees.
    private float fanSpin, fanSpun;

    public LocomotiveEntity(EntityType<? extends LocomotiveEntity> type, Level level) {
        super(type, level);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder entityData) {
        super.defineSynchedData(entityData);
        entityData.define(DATA_CONTROLS, 0);
        entityData.define(DATA_SPEED, 0);
        entityData.define(DATA_NOTICE, 0);
        entityData.define(DATA_PLANT, 0);
        entityData.define(DATA_FIRING, 0);
        entityData.define(DATA_SIGNALS, (byte) 0);
        entityData.define(DATA_LIGHTS, (byte) 0);
    }

    // What its engine can't run for want of, as a client has it: "fuel", "water", "coal" or "power"; or null when it has
    // what it runs on.
    public @Nullable String outOf() {
        StockDefinition definition = definition();
        StockDefinition.Engine engine = definition == null ? null : definition.engine().orElse(null);
        if (engine == null) {
            return null;
        }
        if (engine.diesel().isPresent()) {
            return stored(StockDefinition.Hold.TANK) <= 0 ? "fuel" : null;
        }
        if (engine.steam().isPresent()) {
            return stored(StockDefinition.Hold.TANK) <= 0 ? "water" : stored(StockDefinition.Hold.BUNKER) <= 0 ? "coal" : null;
        }
        return engine.electric().isPresent() && stored(StockDefinition.Hold.BATTERY) <= 0 ? "power" : null;
    }

    // What its engine is doing, as a client has it: the power it's giving, in kW (a diesel-electric's generator, a steam
    // engine's cylinders, what an electric one draws); what it's using from its tank, in mB an hour of play (so with the
    // config's fuelUse in it); and the coal it's burning, in kg an hour of play. None of them while it's shut down.
    public int outputKw() {
        return entityData.get(DATA_PLANT) & 0xFFFF;
    }

    public int using() {
        return entityData.get(DATA_PLANT) >>> 16;
    }

    public int firing() {
        return entityData.get(DATA_FIRING);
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

    // Whether its horn is sounding, and its bell ringing, as a client has them.
    public boolean hornSounding() {
        return (entityData.get(DATA_SIGNALS) & SIGNAL_HORN) != 0;
    }

    public boolean bellRinging() {
        return (entityData.get(DATA_SIGNALS) & SIGNAL_BELL) != 0;
    }

    // Which of its places a control is in, as a client has it: a throttle's or a brake's notch; for a reverser 0 for
    // reverse, 1 for neutral, 2 for forward; and for a horn or a bell 0 for off, 1 for on.
    public int place(StockDefinition.Control control) {
        return switch (control) {
            case THROTTLE -> throttle();
            case REVERSER -> reverser() + 1;
            case BRAKE -> brake();
            case HORN -> hornSounding() ? 1 : 0;
            case BELL -> bellRinging() ? 1 : 0;
            case FRONT_LIGHT, REAR_LIGHT, DITCH_LIGHTS -> light(control.lights());
        };
    }

    // What a set of its lights is switched to, as a client has it: off, dim or bright (StockDefinition.Lights).
    public int light(StockDefinition.Lights set) {
        return Math.min(entityData.get(DATA_LIGHTS) >> 2 * set.ordinal() & 3, StockDefinition.Lights.BRIGHT);
    }

    // How far a client draws a control's handle from its first place to its last, 0 to 1, part way through a tick.
    public float drawnLever(StockDefinition.Control control, float partialTicks) {
        return Mth.lerp(partialTicks, leversBefore[control.ordinal()], levers[control.ordinal()]);
    }

    // A client's tick of the handles: each moves towards where its control is set.
    private void easeLevers() {
        for (StockDefinition.Control control : StockDefinition.Control.values()) {
            int i = control.ordinal();
            float set = (float) place(control) / (control.places() - 1), ease = control.pressed() || control.lights() != null ? PRESS_EASE : LEVER_EASE;
            leversBefore[i] = leversSet ? levers[i] : set;
            levers[i] = leversSet ? Mth.clamp(set, levers[i] - ease, levers[i] + ease) : set;
        }
        leversSet = true;
    }

    // How fast a locomotive's fans turn once they're up to speed, in degrees a tick: not at all unless its engine is
    // running (engine is one of Vehicle's ENGINE_ numbers), and then faster notch by notch, as the engine turns.
    public static float fanSpeed(int engine, int throttle) {
        return engine != Vehicle.ENGINE_RUNNING ? 0 : FAN_IDLE + (FAN_FULL - FAN_IDLE) * Math.clamp(throttle, 0, Vehicle.NOTCHES) / Vehicle.NOTCHES;
    }

    // Their speed a tick on, from what it is towards what it's to be: they take a few seconds to spin up, and longer to
    // run down.
    public static float fanEased(float speed, float wanted) {
        return wanted > speed ? Math.min(wanted, speed + FAN_UP) : Math.max(wanted, speed - FAN_DOWN);
    }

    // How far round they've turned a tick on, in degrees, kept under a whole turn.
    public static float fanTurned(float turned, float speed) {
        return (turned + speed) % 360;
    }

    // How far round a fan is drawn, in degrees from where the model has it (seen from above, positive is
    // anticlockwise), part way through the tick that turned them all this far at this speed. The fans are told apart
    // by their place among the definition's, and each is a little out of step with the others.
    public static float fanAngle(float turned, float speed, int fan, float partialTicks) {
        return Mth.positiveModulo(turned - (1 - partialTicks) * speed + fan * FAN_STEP, 360);
    }

    // How far round a client draws one of its fans, part way through a tick.
    public float drawnFan(int fan, float partialTicks) {
        return fanAngle(fanSpun, fanSpin, fan, partialTicks);
    }

    // A client's tick of the fans.
    private void turnFans() {
        fanSpin = fanEased(fanSpin, fanSpeed(engine(), throttle()));
        fanSpun = fanTurned(fanSpun, fanSpin);
    }

    // A player moves one of the handles on the control stand some places, up or down: they have to be in reach of it.
    // The handles keep the rules the keys do: the throttle opens only with the reverser set, and the reverser moves
    // only with the throttle closed. Says whether the handle moved. (A horn's and a bell's aren't moved so: horn, bell.)
    public boolean lever(Player player, StockDefinition.Control control, int steps) {
        Vehicle vehicle = vehicle();
        StockDefinition definition = definition();
        StockDefinition.Lever lever = definition == null ? null : definition.cab().flatMap(cab -> cab.lever(control)).orElse(null);
        if (vehicle == null || lever == null || steps == 0 || control.pressed() || !reaches(player, definition, lever)) {
            return false;
        }
        StockDefinition.Lights lights = control.lights();
        if (lights != null) {
            // A light switch: a place at a time, between off and bright.
            int to = Math.clamp(vehicle.light(lights) + steps, StockDefinition.Lights.OFF, StockDefinition.Lights.BRIGHT);
            if (to == vehicle.light(lights)) {
                return false;
            }
            vehicle.setLight(lights, to);
            entityData.set(DATA_LIGHTS, (byte) vehicle.lights());
            if (level() instanceof ServerLevel level) {
                Trains.get(level).setDirty();
                Vec3 heard = bodyPoint(definition.cab().get().seat());
                level.playSound(null, heard.x, heard.y, heard.z, ModSounds.LEVER.get(), SoundSource.NEUTRAL, 0.5F, 1.4F);
            }
            return true;
        }
        int throttle = vehicle.throttle(), reverser = vehicle.reverser(), brake = vehicle.brake();
        switch (control) {
            case THROTTLE -> throttle += steps;
            case REVERSER -> reverser = throttle == 0 ? reverser + steps : reverser;
            case BRAKE -> brake += steps;
            default -> {}
        }
        return set(vehicle, throttle, reverser, brake);
    }

    // Whether a player is in reach of a handle on the control stand.
    private boolean reaches(Player player, StockDefinition definition, StockDefinition.Lever lever) {
        return player.getEyePosition().distanceTo(bodyPoint(new Vec3d(lever.pivotX(), definition.cab().get().seat().y(), lever.pivotZ()))) <= LEVER_REACH + slack();
    }

    // Whether a player may work the horn or the bell of a locomotive that's this stock: its driver may, from the seat,
    // with the key for it; and so may anyone in reach of the handle for it, where the control stand has one. Public
    // for tests, which have stock with handles that no data pack has.
    public boolean works(Player player, StockDefinition definition, StockDefinition.Control control) {
        if (player.isSpectator() || !player.isAlive()) {
            return false;
        }
        return player.getVehicle() == this || definition.cab().flatMap(cab -> cab.lever(control)).filter(lever -> reaches(player, definition, lever)).isPresent();
    }

    // A player sounds the horn, or lets go of it: it sounds while anyone who may sound it is. Says whether they're
    // sounding it now.
    public boolean horn(Player player, boolean sound) {
        StockDefinition definition = definition();
        if (sound && vehicle() != null && definition != null && works(player, definition, StockDefinition.Control.HORN)) {
            sounding.add(player);
        } else {
            sounding.remove(player);
        }
        signal();
        return sounding.contains(player);
    }

    // A player starts the bell ringing, or stops it, with a click. Says whether they did.
    public boolean bell(Player player) {
        Vehicle vehicle = vehicle();
        StockDefinition definition = definition();
        if (vehicle == null || definition == null || !(level() instanceof ServerLevel level) || !works(player, definition, StockDefinition.Control.BELL)) {
            return false;
        }
        vehicle.setBell(!vehicle.bell());
        Trains.get(level).setDirty();
        click(level);
        signal();
        return true;
    }

    // Tells the clients whether the horn is sounding and the bell ringing. The horn is let go of for anyone who was
    // sounding it and no longer may: who has got up, gone out of reach of its handle, died or left.
    private void signal() {
        Vehicle vehicle = vehicle();
        StockDefinition definition = definition();
        sounding.removeIf(player -> vehicle == null || definition == null || player.isRemoved() || player.level() != level()
                || !works(player, definition, StockDefinition.Control.HORN));
        entityData.set(DATA_SIGNALS, (byte) ((sounding.isEmpty() ? 0 : SIGNAL_HORN) | (vehicle != null && vehicle.bell() ? SIGNAL_BELL : 0)));
    }

    // A handle going into its place, heard at the seat.
    private void click(ServerLevel level) {
        StockDefinition definition = definition();
        Vec3 heard = definition == null || definition.cab().isEmpty() ? position() : bodyPoint(definition.cab().get().seat());
        level.playSound(null, heard.x, heard.y, heard.z, ModSounds.LEVER.get(), SoundSource.NEUTRAL, 0.5F, 1.0F);
    }

    // Puts the controls where they're asked to go, each kept within its range. Says whether any moved: one that did
    // clicks into its place.
    private boolean set(Vehicle vehicle, int throttle, int reverser, int brake) {
        if (Math.clamp(throttle, 0, Vehicle.NOTCHES) == vehicle.throttle() && Math.clamp(reverser, -1, 1) == vehicle.reverser()
                && Math.clamp(brake, 0, Vehicle.NOTCHES) == vehicle.brake()) {
            return false;
        }
        vehicle.setControls(throttle, reverser, brake);
        if (level() instanceof ServerLevel level) {
            Trains.get(level).setDirty();
            click(level);
        }
        return true;
    }

    // What its engine is doing, as a client has it: one of Vehicle's ENGINE_ numbers.
    public int engine() {
        return entityData.get(DATA_CONTROLS) >> 12 & 3;
    }

    // How warm its engine is, as a client has it, from 0, stone cold, to 1; and how long it's been idling, in seconds
    // (up to 510).
    public float warmth() {
        return (entityData.get(DATA_CONTROLS) >> 14 & 255) / 255F;
    }

    public int idledSeconds() {
        return (entityData.get(DATA_CONTROLS) >> 22 & 255) * 2;
    }

    // The driver pressed the engine key: an engine that's off is started, if it has what it runs on (a diesel's starter
    // cranks it for a few seconds first), and one that's running is stopped. One being started is left to it.
    public void ignition() {
        Vehicle vehicle = vehicle();
        StockDefinition definition = definition();
        if (vehicle == null || definition == null || definition.engine().isEmpty() || !(level() instanceof ServerLevel level)) {
            return;
        }
        StockDefinition.Engine engine = definition.engine().get();
        if (vehicle.engine() == Vehicle.ENGINE_RUNNING) {
            vehicle.stop();
        } else if (vehicle.engine() == Vehicle.ENGINE_OFF && Train.fed(vehicle, engine)) {
            vehicle.start(engine.startTicks());
        }
        Trains.get(level).setDirty();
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
        return player.getEyePosition().distanceTo(bodyPoint(definition.cab().get().seat())) <= SIT_REACH + slack() && player.startRiding(this);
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
        if (level().isClientSide()) {
            easeLevers();
            turnFans();
        }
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
        entityData.set(DATA_CONTROLS, vehicle.throttle() | vehicle.reverser() + 1 << 4 | vehicle.brake() << 8 | vehicle.engine() << 12
                | (int) Math.round(vehicle.warmth() * 255) << 14 | Math.min(255, vehicle.idled() / 40) << 22);
        entityData.set(DATA_SPEED, (int) Math.round(Math.abs(vehicle.train().speed()) * 3.6));
        entityData.set(DATA_LIGHTS, (byte) vehicle.lights());
        double fuelUse = RailroadingConfig.FUEL_USE.get();
        entityData.set(DATA_PLANT, (int) Math.clamp(Math.round(vehicle.output() / 1000), 0, 0xFFFF)
                | (int) Math.clamp(Math.round(vehicle.using() * fuelUse), 0, 0x7FFF) << 16);
        entityData.set(DATA_FIRING, (int) Math.clamp(Math.round(vehicle.firing() * fuelUse), 0, Integer.MAX_VALUE));
        signal();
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
                } else {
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
        return set(vehicle, throttle, reverser, brake);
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
        // Which side it's set for is told as the driver sees it, looking the way they are: backing up to it with their
        // eyes ahead, its left is on their right.
        Vec3 facing = driver.getLookAngle();
        notice(NOTICE_SWITCH + SWITCH_ROUTES.indexOf(TrackTurnouts.seen(set, turnout.heading(), facing.x, facing.z)), (int) Math.round(ahead.distance()));
    }
}
