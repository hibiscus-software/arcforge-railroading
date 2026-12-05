/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock;

import java.util.List;

import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.Containers;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.InterpolationHandler;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.LinearInterpolationHandler;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.VehicleEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.entity.PartEntity;
import net.neoforged.neoforge.fluids.FluidStack;
import net.zagdrath.arcforge.railroading.config.RailroadingConfig;
import net.zagdrath.arcforge.railroading.registry.ModItems;
import net.zagdrath.arcforge.railroading.registry.ModSounds;
import net.zagdrath.arcforge.railroading.registry.ModRegistries;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;
import net.zagdrath.arcforge.railroading.train.Trains;
import net.zagdrath.arcforge.railroading.train.Vehicle;

// Something standing on the rails, as players see and touch it: a locomotive (LocomotiveEntity) or a piece of rolling
// stock (RollingStockEntity). It's only the look of a Vehicle, which is the thing itself and lives in its dimension's
// Trains: the Trains make an entity for a vehicle while its chunk is loaded, move it as the vehicle moves, and drop it
// when the chunk goes. So it isn't saved, and one without a vehicle (from a world saved before there were trains)
// removes itself. What's done to the entity is done to the vehicle: broken, the vehicle comes off the track.
//
// Its position is its model's origin: on the track's centre line at the top of the rails, midway along it. How it
// stands is synced as three directions, the way its body and each truck face. The entity's own yaw and pitch follow the
// body but aren't what it's drawn from: they reach clients in steps of 1.4 degrees, which is a quarter of a block at the
// end of a locomotive. A client eases its position and those directions towards the server's over the same few ticks,
// turns the wheels by how far it has seen the stock roll, swings a coupler's knuckle shut when it couples, and rocks the
// stock back and forth a little as it does.
//
// What its vehicle holds (its tank's fluid, its coal, its charge) is synced to every client too, for the screens of its
// stores: each is opened by looking at it on the stock and using it (StockTargets, StockStoreMenu). A wagon's cargo is
// opened the same way, as a chest (StockCargoMenu), and isn't synced but to whoever has it open; destroyed, the stock
// drops what's in it.
//
// A long thing on a diagonal doesn't fit in one upright box, so it's clicked and hit by its parts (StockPart), a row of
// boxes along the body, which creatures bump into too. Players are stopped by its real shape, on their own clients
// (StockCollider). Its own box is the one around all of it, for drawing and for finding it.
public abstract class StockEntity extends VehicleEntity {
    // The boxes along the body. Their ids follow the entity's own, which is how the client knows them (as the ender
    // dragon's do), so every stock has the same number whatever its length.
    public static final int PARTS = 8;
    // How many ticks a client takes to catch up with where the server says it is.
    private static final int EASE_TICKS = 3;

    private static final EntityDataAccessor<String> DATA_STOCK = SynchedEntityData.defineId(StockEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Vector3fc> DATA_FORWARD = SynchedEntityData.defineId(StockEntity.class, EntityDataSerializers.VECTOR3);
    private static final EntityDataAccessor<Vector3fc> DATA_FRONT_FORWARD = SynchedEntityData.defineId(StockEntity.class,
            EntityDataSerializers.VECTOR3);
    private static final EntityDataAccessor<Vector3fc> DATA_REAR_FORWARD = SynchedEntityData.defineId(StockEntity.class,
            EntityDataSerializers.VECTOR3);
    // The way each coupler points when it's coupled: at the pivot of the one it's coupled to. Zero for one that's free.
    private static final EntityDataAccessor<Vector3fc> DATA_FRONT_AIM = SynchedEntityData.defineId(StockEntity.class, EntityDataSerializers.VECTOR3);
    private static final EntityDataAccessor<Vector3fc> DATA_REAR_AIM = SynchedEntityData.defineId(StockEntity.class, EntityDataSerializers.VECTOR3);
    // Which of its couplers are coupled: 1 the front one, 2 the rear.
    // How many slots' worth of items are in its cargo.
    private static final EntityDataAccessor<Float> DATA_CARGO = SynchedEntityData.defineId(StockEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Byte> DATA_COUPLED = SynchedEntityData.defineId(StockEntity.class, EntityDataSerializers.BYTE);
    // Which of its doors stand open, a bit each.
    private static final EntityDataAccessor<Integer> DATA_DOORS = SynchedEntityData.defineId(StockEntity.class, EntityDataSerializers.INT);
    // Which of its tank's ports' lids stand open, a bit each (Vehicle.lids).
    private static final EntityDataAccessor<Integer> DATA_LIDS = SynchedEntityData.defineId(StockEntity.class, EntityDataSerializers.INT);
    // What its vehicle holds: its tank's fluid, how many mB and of which fluid, by its number in the registry; its
    // coal, in kg; and its charge, in FE. The last two rounded up, so there's none only when there is none.
    private static final EntityDataAccessor<Integer> DATA_TANK = SynchedEntityData.defineId(StockEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_TANK_FLUID = SynchedEntityData.defineId(StockEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_COAL = SynchedEntityData.defineId(StockEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_ENERGY = SynchedEntityData.defineId(StockEntity.class, EntityDataSerializers.INT);
    // How far from one of its stores a player's eyes may be for them to open it, and keep it open, in blocks.
    private static final double STORE_REACH = 7;
    // How many ticks a door takes to swing open or shut, unless its definition says; how far a player may be from a
    // door's hinge to work it, across the ground, in blocks; and how fast an empty chair turns back to face the front,
    // in degrees a tick.
    private static final int DOOR_TICKS = 8;
    // How long a port's lid takes to swing open or shut, in ticks.
    public static final int LID_TICKS = 16;
    private static final double DOOR_REACH = 7;
    private static final float CHAIR_RETURN = 15;
    // How many ticks a knuckle takes to swing shut or open.
    private static final int KNUCKLE_TICKS = 8;
    // When a coupler closes the stock rocks back and forth along the track: for this many ticks, at first this far, in
    // blocks, each swing less than the last.
    private static final int JOLT_TICKS = 24;
    private static final double JOLT = 0.1;
    // Until it's told how it stands it faces north, as its model does.
    private static final Vector3fc NORTH = new Vector3f(0, 0, -1);

    private final StockPart[] parts = new StockPart[PARTS];
    // Server side: the vehicle this shows, and the pose of it last shown.
    private @Nullable Vehicle vehicle;
    private @Nullable StockPose shown;
    // The definition DATA_STOCK names, looked up when first asked for.
    private @Nullable StockDefinition definition;
    private boolean definitionLooked;
    // Client side: the directions as drawn this tick and last (the body's, the front truck's, the rear's, then the way
    // the front coupler points and the rear one, zero for straight out), how many ticks they have left to reach the
    // synced ones (less than none before its first tick), and how far the stock has been seen to roll, in blocks.
    // Which of the directions a client draws are couplers' aims: those from this one on.
    private static final int AIMS = 3;
    private final Vec3d[] drawn = {vector(NORTH), vector(NORTH), vector(NORTH), Vec3d.ZERO, Vec3d.ZERO}, drawnBefore = drawn.clone();
    private int easing = -1;
    private double rolled, rolledBefore;
    // And how far shut each coupler's knuckle is drawn, the front one's and the rear's, this tick and last: 0 open, 1
    // shut.
    private final float[] knuckles = new float[2], knucklesBefore = new float[2];
    // And the jolt of a coupler closing: which couplers were coupled last tick, how many ticks ago one last closed, and
    // which way it sent the stock first (-1 back, from its front coupler; 1 forward, from its rear).
    private int coupledBefore, jolted = JOLT_TICKS, joltWay;
    // And how far open each door is drawn, 0 shut to 1 open, and how far round the driver's chair is turned from facing
    // the front, in degrees clockwise seen from above, this tick and last.
    private final float[] doors = new float[StockDefinition.MAX_DOORS], doorsBefore = new float[StockDefinition.MAX_DOORS];
    private float chair, chairBefore;
    // And how far open each port's lid is drawn, 0 shut to 1 open, this tick and last.
    private final float[] lids = new float[StockDefinition.MAX_PORTS], lidsBefore = new float[StockDefinition.MAX_PORTS];

    protected StockEntity(EntityType<? extends StockEntity> type, Level level) {
        super(type, level);
        for (int i = 0; i < PARTS; i++) {
            parts[i] = new StockPart(this);
        }
        noPhysics = true;
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder entityData) {
        super.defineSynchedData(entityData);
        entityData.define(DATA_STOCK, "");
        entityData.define(DATA_FORWARD, NORTH);
        entityData.define(DATA_FRONT_FORWARD, NORTH);
        entityData.define(DATA_REAR_FORWARD, NORTH);
        entityData.define(DATA_COUPLED, (byte) 0);
        entityData.define(DATA_FRONT_AIM, new Vector3f());
        entityData.define(DATA_REAR_AIM, new Vector3f());
        entityData.define(DATA_DOORS, 0);
        entityData.define(DATA_LIDS, 0);
        entityData.define(DATA_CARGO, 0F);
        entityData.define(DATA_TANK, 0);
        entityData.define(DATA_TANK_FLUID, BuiltInRegistries.FLUID.getId(Fluids.EMPTY));
        entityData.define(DATA_COAL, 0);
        entityData.define(DATA_ENERGY, 0);
    }

    // What it shows.

    // Makes this the look of a vehicle, standing as it does. Server side, before it's added to the level.
    public void bind(Vehicle vehicle) {
        this.vehicle = vehicle;
        entityData.set(DATA_STOCK, vehicle.stock().identifier().toString());
        forgetDefinition();
        show(vehicle, Vec3d.ZERO, Vec3d.ZERO);
        setOldPosAndRot();
    }

    // Shows a vehicle as it is now: where it stands, which of its couplers are coupled, and the way each of those
    // points.
    public void show(Vehicle vehicle, Vec3d frontAim, Vec3d rearAim) {
        entityData.set(DATA_DOORS, vehicle.doors());
        entityData.set(DATA_LIDS, vehicle.lids());
        entityData.set(DATA_CARGO, (float) vehicle.cargoFull());
        entityData.set(DATA_COUPLED, (byte) ((vehicle.train().coupled(vehicle, true) ? 1 : 0) | (vehicle.train().coupled(vehicle, false) ? 2 : 0)));
        entityData.set(DATA_FRONT_AIM, vector(frontAim));
        entityData.set(DATA_REAR_AIM, vector(rearAim));
        StockPose pose = vehicle.pose();
        if (pose == shown) {
            return;
        }
        shown = pose;
        entityData.set(DATA_FORWARD, vector(pose.forward()));
        entityData.set(DATA_FRONT_FORWARD, vector(pose.frontForward()));
        entityData.set(DATA_REAR_FORWARD, vector(pose.rearForward()));
        setRot(yaw(pose.forward()), pitch(pose.forward()));
        setPos(pose.origin().x(), pose.origin().y(), pose.origin().z());
    }

    // The vehicle it shows, on the server while it's that vehicle's entity; otherwise null.
    public @Nullable Vehicle vehicle() {
        return vehicle != null && vehicle.entity() == this ? vehicle : null;
    }

    // Which stock this is, or null when it hasn't been told yet (a client just hearing of it).
    public @Nullable ResourceKey<StockDefinition> stockKey() {
        Identifier id = Identifier.tryParse(entityData.get(DATA_STOCK));
        return id == null || entityData.get(DATA_STOCK).isEmpty() ? null : ModRegistries.stock(id);
    }

    // Its definition, or null when it isn't known: not told yet, or the data pack that had it is gone.
    public @Nullable StockDefinition definition() {
        if (!definitionLooked) {
            ResourceKey<StockDefinition> key = stockKey();
            definition = key == null ? null : ModRegistries.stock(registryAccess(), key);
            definitionLooked = key != null;
        }
        return definition;
    }

    private void forgetDefinition() {
        definition = null;
        definitionLooked = false;
    }

    // The way the body faces (its front), and each truck, as the server has them.
    public Vec3d forward() {
        return vector(entityData.get(DATA_FORWARD));
    }

    public Vec3d frontForward() {
        return vector(entityData.get(DATA_FRONT_FORWARD));
    }

    public Vec3d rearForward() {
        return vector(entityData.get(DATA_REAR_FORWARD));
    }

    // The same as a client draws them part way through a tick (0 the body, 1 the front truck, 2 the rear; 3 the way from
    // the front coupler's pivot to its pulling face and 4 the rear one's, zero when it's free), and how far its wheels
    // have rolled, in blocks, forward positive.
    public Vec3d drawnForward(int which, float partialTicks) {
        Vec3d drawnNow = drawnBefore[which].lerp(drawn[which], partialTicks);
        return which < AIMS ? drawnNow.normalize() : drawnNow;
    }

    public double drawnRoll(float partialTicks) {
        return Mth.lerp(partialTicks, rolledBefore, rolled);
    }

    // Whether its front or rear coupler is coupled to the next vehicle of its train.
    public boolean coupled(boolean front) {
        return (entityData.get(DATA_COUPLED) & (front ? 1 : 2)) != 0;
    }

    // How far along the way it faces a client draws it from where it is, part way through a tick: the rocking after a
    // coupler has closed, in blocks.
    public double drawnJolt(float partialTicks) {
        if (jolted >= JOLT_TICKS) {
            return 0;
        }
        double ticks = jolted + partialTicks;
        return joltWay * JOLT * Math.exp(-ticks / 6) * Math.sin(ticks * 0.75);
    }

    // How far open a client draws that coupler's knuckle part way through a tick: 0 shut, 1 wide open.
    public float drawnKnuckle(boolean front, float partialTicks) {
        int which = front ? 0 : 1;
        return 1 - Mth.lerp(partialTicks, knucklesBefore[which], knuckles[which]);
    }

    // Whether one of its doors stands open (or is on its way there).
    public boolean doorOpen(int door) {
        return (entityData.get(DATA_DOORS) >> door & 1) != 0;
    }

    // Whether one of its ports' lids stands open (or is on its way there), and how far open a client draws it part way
    // through a tick: 0 shut, 1 open.
    public boolean lidOpen(int port) {
        return (entityData.get(DATA_LIDS) >> port & 1) != 0;
    }

    public float drawnLid(int port, float partialTicks) {
        return Mth.lerp(partialTicks, lidsBefore[port], lids[port]);
    }

    // How many of its cargo's goods are there: as many as it's full (StockDefinition.Cargo.goods).
    public int goods() {
        StockDefinition definition = definition();
        return definition == null ? 0 : definition.cargo().map(cargo -> cargo.goods(entityData.get(DATA_CARGO))).orElse(0);
    }

    // How far open a client draws a door part way through a tick: 0 shut, 1 open.
    public float drawnDoor(int door, float partialTicks) {
        return Mth.lerp(partialTicks, doorsBefore[door], doors[door]);
    }

    // How far a client draws the driver's chair turned from facing the front, part way through a tick: in radians about
    // the upright as the model's axes have it, which is anticlockwise seen from above.
    public float drawnChair(float partialTicks) {
        return (float) -Math.toRadians(Mth.rotLerp(partialTicks, chairBefore, chair));
    }

    // What a named part of this stock (a door, the chair) is called: "stock.<namespace>.<stock>.<part>" in the language
    // file.
    public Component partName(String part) {
        ResourceKey<StockDefinition> key = stockKey();
        return key == null ? Component.literal(part) : Component.translatable("stock." + key.identifier().getNamespace() + "." + key.identifier().getPath() + "." + part);
    }

    // A player opens or shuts one of its doors, by its place in the definition: it swings, with its sound. Says whether
    // it did: the player has to be near it.
    public boolean useDoor(Player player, int door) {
        StockDefinition definition = definition();
        Vehicle vehicle = vehicle();
        if (definition == null || vehicle == null || door < 0 || door >= definition.doors().size() || !(level() instanceof ServerLevel level)) {
            return false;
        }
        Vec3 hinge = bodyPoint(new Vec3d(definition.doors().get(door).hingeX(), 0, definition.doors().get(door).hingeZ()));
        Vec3 eye = player.getEyePosition();
        AABB box = getBoundingBox();
        if (Math.hypot(eye.x - hinge.x, eye.z - hinge.z) > DOOR_REACH + slack() || eye.y < box.minY - 2 || eye.y > box.maxY + 2) {
            return false;
        }
        boolean open = !vehicle.doorOpen(door);
        vehicle.setDoorOpen(door, open);
        Trains.get(level).setDirty();
        entityData.set(DATA_DOORS, vehicle.doors());
        level.playSound(null, hinge.x, eye.y, hinge.z, (open ? ModSounds.DOOR_OPEN : ModSounds.DOOR_CLOSE).get(), SoundSource.NEUTRAL, 1.0F, 1.0F);
        return true;
    }

    // One of its stores, or null when it hasn't that one.
    public StockDefinition.@Nullable Store store(StockDefinition.Hold hold) {
        StockDefinition definition = definition();
        return definition == null ? null : definition.store(hold).orElse(null);
    }

    // What's in its tank, as a client has it from the server.
    public FluidStack tankFluid() {
        int amount = entityData.get(DATA_TANK);
        Fluid fluid = BuiltInRegistries.FLUID.byId(entityData.get(DATA_TANK_FLUID));
        return amount <= 0 || fluid == Fluids.EMPTY ? FluidStack.EMPTY : new FluidStack(fluid, amount);
    }

    // How much is in one of its stores, as a client has it: mB in its tank, kg of coal in its bunker, FE in its battery.
    public int stored(StockDefinition.Hold hold) {
        return entityData.get(switch (hold) {
            case TANK -> DATA_TANK;
            case BUNKER -> DATA_COAL;
            case BATTERY -> DATA_ENERGY;
        });
    }

    // Tells the clients what its vehicle holds.
    private void syncStores(Vehicle vehicle) {
        entityData.set(DATA_TANK, vehicle.fluidAmount());
        entityData.set(DATA_TANK_FLUID, BuiltInRegistries.FLUID.getId(vehicle.fluid()));
        entityData.set(DATA_COAL, (int) Math.min(Integer.MAX_VALUE, Math.ceil(vehicle.coal())));
        entityData.set(DATA_ENERGY, (int) Math.min(Integer.MAX_VALUE, Math.ceil(vehicle.energy())));
    }

    // Whether a player is near enough one of its stores to have it open: their eyes within reach of its box.
    public boolean storeReached(Player player, StockDefinition.Hold hold) {
        StockDefinition.Store store = store(hold);
        return store != null && reached(player, store.box());
    }

    // Its cargo, or null when it has none; and whether a player is near enough it to have it open.
    public StockDefinition.@Nullable Cargo cargo() {
        StockDefinition definition = definition();
        return definition == null ? null : definition.cargo().orElse(null);
    }

    public boolean cargoReached(Player player) {
        StockDefinition.Cargo cargo = cargo();
        return cargo != null && reached(player, cargo.box());
    }

    // A player opens its cargo, which they have to be near. Says whether it's theirs to open.
    public boolean useCargo(Player player) {
        StockDefinition.Cargo cargo = cargo();
        Vehicle vehicle = vehicle();
        if (cargo == null || vehicle == null || !cargoReached(player)) {
            return false;
        }
        player.openMenu(new SimpleMenuProvider((containerId, inventory, opener) -> new StockCargoMenu(containerId, inventory, this, new StockCargo(this, vehicle, cargo.slots()),
                cargo.columns()), partName(cargo.name())), buffer -> buffer.writeVarInt(getId()).writeVarInt(cargo.slots()).writeVarInt(cargo.columns()));
        return true;
    }

    // Whether a player's eyes are within a store's reach of a box in the model.
    private boolean reached(Player player, StockDefinition.Bounds box) {
        Vec3d eye = TrackNodes.toVec3d(player.getEyePosition().subtract(position()));
        StockFrame frame = frame();
        double[] at = {eye.dot(frame.right()), eye.dot(frame.up()), -eye.dot(frame.forward())};
        Vec3d min = box.min().scale(StockDefinition.PX), max = box.max().scale(StockDefinition.PX);
        double[] low = {min.x(), min.y(), min.z()}, high = {max.x(), max.y(), max.z()};
        double square = 0;
        for (int axis = 0; axis < 3; axis++) {
            double off = Math.max(0, Math.max(low[axis] - at[axis], at[axis] - high[axis]));
            square += off * off;
        }
        return square <= Mth.square(STORE_REACH + slack());
    }

    // A player opens one of its stores, which they have to be near. Says whether it's theirs to open.
    public boolean useStore(Player player, StockDefinition.Hold hold) {
        StockDefinition.Store store = store(hold);
        if (store == null || vehicle() == null || !storeReached(player, hold)) {
            return false;
        }
        player.openMenu(new SimpleMenuProvider((containerId, inventory, opener) -> new StockStoreMenu(containerId, inventory, this, hold), partName(store.name())),
                buffer -> buffer.writeVarInt(getId()).writeByte(hold.ordinal()));
        return true;
    }

    // The frame its body stands in: on a client as drawn now, on the server as it is.
    protected StockFrame frame() {
        return StockFrame.of(level().isClientSide() && easing >= 0 ? drawn[0] : forward());
    }

    // How much further off than its reach a part of the stock is still reached, in blocks: half a second's worth of
    // its speed. A player aboard is where their own client has them, on the stock where their client has it, which
    // is some ticks behind where the server does: at speed, blocks behind.
    protected double slack() {
        Vehicle vehicle = vehicle();
        return vehicle == null || vehicle.train() == null ? 0 : Math.abs(vehicle.train().speed()) * 0.5;
    }

    // Where a point of the body's model (in px) is in the world now.
    public Vec3 bodyPoint(Vec3d point) {
        return position().add(TrackNodes.toVec3(frame().point(point.x() * StockDefinition.PX, point.y() * StockDefinition.PX, point.z() * StockDefinition.PX)));
    }

    // The stock as an item, to give back or to pick; empty when it doesn't know what it is.
    public ItemStack stack() {
        ResourceKey<StockDefinition> key = stockKey();
        return key == null ? ItemStack.EMPTY : StockItem.stack(key);
    }

    private static Vector3f vector(Vec3d v) {
        return new Vector3f((float) v.x(), (float) v.y(), (float) v.z());
    }

    private static Vec3d vector(Vector3fc v) {
        return new Vec3d(v.x(), v.y(), v.z()).normalize();
    }

    // A direction as Minecraft's yaw (0 faces south, 90 west) and pitch (down is positive), in degrees.
    protected static float yaw(Vec3d forward) {
        return (float) (Mth.atan2(-forward.x(), forward.z()) * Mth.RAD_TO_DEG);
    }

    private static float pitch(Vec3d forward) {
        return (float) (-Math.asin(Math.clamp(forward.y(), -1, 1)) * Mth.RAD_TO_DEG);
    }

    // Its shape: the box around it and the parts along it.

    @Override
    public void onSyncedDataUpdated(EntityDataAccessor<?> accessor) {
        super.onSyncedDataUpdated(accessor);
        if (DATA_STOCK.equals(accessor)) {
            forgetDefinition();
        }
        if (DATA_STOCK.equals(accessor) || DATA_FORWARD.equals(accessor)) {
            // The box and the parts are worked out again where it stands.
            reapplyPosition();
        }
        if (easing >= 0 && (DATA_FORWARD.equals(accessor) || DATA_FRONT_FORWARD.equals(accessor) || DATA_REAR_FORWARD.equals(accessor)
                || DATA_FRONT_AIM.equals(accessor) || DATA_REAR_AIM.equals(accessor))) {
            easing = EASE_TICKS;
        }
    }

    @Override
    public void setPos(double x, double y, double z) {
        super.setPos(x, y, z);
        // The first call comes from Entity's constructor, before there are parts.
        if (parts != null && parts[PARTS - 1] != null) {
            layoutParts();
        }
    }

    // The upright box around the whole model as it stands.
    @Override
    protected AABB makeBoundingBox(Vec3 position) {
        StockDefinition definition = entityData == null ? null : definition();
        if (definition == null) {
            return super.makeBoundingBox(position);
        }
        StockFrame frame = StockFrame.of(forward());
        Vec3d min = definition.bounds().min().scale(StockDefinition.PX), max = definition.bounds().max().scale(StockDefinition.PX);
        double minX = Double.POSITIVE_INFINITY, minY = minX, minZ = minX, maxX = Double.NEGATIVE_INFINITY, maxY = maxX, maxZ = maxX;
        for (int corner = 0; corner < 8; corner++) {
            Vec3d p = frame.point((corner & 1) == 0 ? min.x() : max.x(), (corner & 2) == 0 ? min.y() : max.y(), (corner & 4) == 0 ? min.z() : max.z());
            minX = Math.min(minX, p.x());
            minY = Math.min(minY, p.y());
            minZ = Math.min(minZ, p.z());
            maxX = Math.max(maxX, p.x());
            maxY = Math.max(maxY, p.y());
            maxZ = Math.max(maxZ, p.z());
        }
        return new AABB(position.x + minX, position.y + minY, position.z + minZ, position.x + maxX, position.y + maxY, position.z + maxZ);
    }

    // The parts, evenly along the body from end to end: each as wide as the body, or as wide as their spacing on stock
    // too long for that to leave no gaps.
    private void layoutParts() {
        StockDefinition definition = definition();
        if (definition == null) {
            for (StockPart part : parts) {
                part.put(position(), 0, 0);
            }
            return;
        }
        Vec3d min = definition.bounds().min().scale(StockDefinition.PX), max = definition.bounds().max().scale(StockDefinition.PX);
        double length = max.z() - min.z();
        double width = Math.min(definition.bodyWidth() * StockDefinition.PX, length);
        double spacing = (length - width) / (PARTS - 1);
        width = Math.max(width, spacing);
        StockFrame frame = StockFrame.of(forward());
        for (int i = 0; i < PARTS; i++) {
            Vec3d centre = frame.point(0, min.y(), min.z() + width / 2 + i * (length - width) / (PARTS - 1));
            parts[i].put(position().add(centre.x(), centre.y(), centre.z()), (float) width, (float) (max.y() - min.y()));
        }
    }

    @Override
    public boolean isMultipartEntity() {
        return true;
    }

    @Override
    public PartEntity<?>[] getParts() {
        return parts;
    }

    // The parts' ids follow this one's on the server, where they were made straight after it.
    @Override
    public void recreateFromPacket(ClientboundAddEntityPacket packet) {
        super.recreateFromPacket(packet);
        for (int i = 0; i < PARTS; i++) {
            parts[i].setId(packet.getId() + 1 + i);
        }
    }

    // Moving: the server puts it where its vehicle is; a client eases there.

    @Override
    protected InterpolationHandler createInterpolationHandler() {
        return LinearInterpolationHandler.create(this, EASE_TICKS);
    }

    @Override
    public void tick() {
        super.tick();
        if (getHurtTime() > 0) {
            setHurtTime(getHurtTime() - 1);
        }
        if (getDamage() > 0) {
            setDamage(getDamage() - 1);
        }
        if (level().isClientSide()) {
            ease();
        } else if (vehicle() == null) {
            // Not a vehicle's entity (any more): one loaded from a world saved before there were trains, or a stray.
            discard();
        } else if (level() instanceof ServerLevel level) {
            syncStores(vehicle);
            // A player standing on it is standing on something, though the server has no block to show for it: it isn't
            // to throw them out for flying.
            AABB near = getBoundingBox().inflate(1);
            for (ServerPlayer player : level.players()) {
                if (near.contains(player.position())) {
                    player.connection.resetFlyingTicks();
                }
            }
        }
    }

    // A client's tick: the directions it draws move towards the synced ones as its position moves towards the server's,
    // and its wheels roll by how far it went along the way it faces.
    private void ease() {
        Vector3fc frontAim = entityData.get(DATA_FRONT_AIM), rearAim = entityData.get(DATA_REAR_AIM);
        Vec3d[] synced = {forward(), frontForward(), rearForward(), new Vec3d(frontAim.x(), frontAim.y(), frontAim.z()),
                new Vec3d(rearAim.x(), rearAim.y(), rearAim.z())};
        for (int i = 0; i < drawn.length; i++) {
            drawnBefore[i] = drawn[i];
            if (i < AIMS) {
                drawn[i] = easing <= 1 ? synced[i] : drawn[i].lerp(synced[i], 1.0 / easing).normalize();
            } else {
                // A coupler's aim has its length too, and a coupler just coupled or let go has nothing to ease from.
                boolean jump = easing <= 1 || drawn[i].length() < 1e-6 || synced[i].length() < 1e-6;
                drawn[i] = jump ? synced[i] : drawn[i].lerp(synced[i], 1.0 / easing);
                drawnBefore[i] = drawnBefore[i].length() < 1e-6 || drawn[i].length() < 1e-6 ? drawn[i] : drawnBefore[i];
            }
        }
        System.arraycopy(doors, 0, doorsBefore, 0, doors.length);
        for (int which = 0; which < 2; which++) {
            float shut = coupled(which == 0) ? 1 : 0;
            knucklesBefore[which] = knuckles[which];
            knuckles[which] = easing < 0 ? shut : Mth.clamp(shut, knuckles[which] - 1F / KNUCKLE_TICKS, knuckles[which] + 1F / KNUCKLE_TICKS);
        }
        List<StockDefinition.Door> hung = definition() == null ? List.of() : definition().doors();
        for (int door = 0; door < doors.length; door++) {
            float open = doorOpen(door) ? 1 : 0, step = 1F / (door < hung.size() ? hung.get(door).ticks() : DOOR_TICKS);
            doors[door] = easing < 0 ? open : Mth.clamp(open, doors[door] - step, doors[door] + step);
            doorsBefore[door] = easing < 0 ? doors[door] : doorsBefore[door];
        }
        for (int port = 0; port < lids.length; port++) {
            float open = lidOpen(port) ? 1 : 0;
            lidsBefore[port] = lids[port];
            lids[port] = easing < 0 ? open : Mth.clamp(open, lids[port] - 1F / LID_TICKS, lids[port] + 1F / LID_TICKS);
            lidsBefore[port] = easing < 0 ? lids[port] : lidsBefore[port];
        }
        // The chair turns as whoever sits in it does, and back to the front once they've got up.
        chairBefore = chair;
        chair = getFirstPassenger() instanceof LivingEntity rider ? Mth.wrapDegrees(rider.yBodyRot - yaw(drawn[0]))
                : chair + Mth.clamp(Mth.wrapDegrees(-chair), -CHAIR_RETURN, CHAIR_RETURN);
        int coupled = entityData.get(DATA_COUPLED);
        int closed = coupled & ~coupledBefore;
        coupledBefore = coupled;
        if (jolted < JOLT_TICKS) {
            jolted++;
        }
        if (easing < 0) {
            // Its first tick: it starts as it stands.
            System.arraycopy(drawn, 0, drawnBefore, 0, drawn.length);
            System.arraycopy(knuckles, 0, knucklesBefore, 0, knuckles.length);
        } else if (closed != 0) {
            jolted = 0;
            joltWay = (closed & 1) != 0 ? -1 : 1;
        }
        easing = Math.max(0, easing - 1);
        rolledBefore = rolled;
        rolled += (getX() - xo) * drawn[0].x() + (getY() - yo) * drawn[0].y() + (getZ() - zo) * drawn[0].z();
    }

    // Taking it off the track.

    // However it's destroyed (hit, killed by a command), its vehicle comes off the track with it, and what's in its
    // cargo is dropped where it stood, as a chest's is; unloaded with its chunk, the vehicle stays.
    @Override
    public void remove(RemovalReason reason) {
        Vehicle bound = vehicle();
        super.remove(reason);
        if (bound != null && reason.shouldDestroy() && level() instanceof ServerLevel level) {
            Trains.get(level).remove(level.registryAccess(), bound);
            for (ItemStack stack : bound.emptyCargo()) {
                Containers.dropItemStack(level, getX(), getY() + 1, getZ(), stack);
            }
        }
    }

    // Broken, it drops as the item that placed it.
    @Override
    protected void destroy(ServerLevel level, DamageSource source) {
        kill(level);
        ItemStack stack = stack();
        if (!stack.isEmpty() && level.getGameRules().get(GameRules.ENTITY_DROPS)) {
            stack.set(DataComponents.CUSTOM_NAME, getCustomName());
            spawnAtLocation(level, stack);
        }
    }

    @Override
    protected Item getDropItem() {
        return ModItems.STOCK.get();
    }

    @Override
    public @Nullable ItemStack getPickResult() {
        ItemStack stack = stack();
        return stack.isEmpty() ? null : stack;
    }

    // Nothing moves it but the rails: not pistons, portals or riding something else.
    @Override
    public PushReaction getPistonPushReaction() {
        return PushReaction.IGNORE_ENTITY;
    }

    @Override
    public boolean canUsePortal(boolean ignorePassenger) {
        return false;
    }

    @Override
    protected boolean canRide(Entity vehicle) {
        return false;
    }

    // A client draws it from as far off as its config says, whatever its size.
    @Override
    public boolean shouldRenderAtSqrDistance(double distance) {
        double far = RailroadingConfig.VIEW_DISTANCE.get();
        return distance < far * far;
    }

    // Its light is taken above the rails at its middle, clear of the track block it stands in.
    @Override
    public Vec3 getLightProbePosition(float partialTicks) {
        return getPosition(partialTicks).add(0, 2, 0);
    }

    // The trains are saved, not their entities.
    @Override
    public boolean shouldBeSaved() {
        return false;
    }

    @Override
    protected void addAdditionalSaveData(ValueOutput output) {}

    @Override
    protected void readAdditionalSaveData(ValueInput input) {}
}
