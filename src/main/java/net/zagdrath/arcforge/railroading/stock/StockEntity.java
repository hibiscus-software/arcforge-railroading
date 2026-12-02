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
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.vehicle.VehicleEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.entity.PartEntity;
import net.zagdrath.arcforge.railroading.registry.ModItems;
import net.zagdrath.arcforge.railroading.registry.ModRegistries;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;
import net.zagdrath.arcforge.railroading.track.graph.TrackGraph;
import net.zagdrath.arcforge.railroading.track.graph.TrackPosition;

// Something standing on the rails: a locomotive (LocomotiveEntity) or a piece of rolling stock (RollingStockEntity).
// Which one it is, down to its model and wheels, is its StockDefinition; the entity holds where it stands.
//
// Its position is its model's origin: on the track's centre line at the top of the rails, midway along it. Its pose
// (StockPose) is worked out on the server from the track under it and synced as three directions, the way its body and
// each truck face. The entity's own yaw and pitch follow the body but aren't what it's drawn from: they reach clients
// in steps of 1.4 degrees, which is a quarter of a block at the end of a locomotive. It also keeps where each axle is on
// the track, and when that track is gone it comes off as its item.
//
// A long thing on a diagonal doesn't fit in one upright box, so it's clicked, hit and bumped into by its parts
// (StockPart), a row of boxes along the body. Its own box is the one around all of it, for drawing and for finding it.
public abstract class StockEntity extends VehicleEntity {
    // The boxes along the body. Their ids follow the entity's own, which is how the client knows them (as the ender
    // dragon's do), so every stock has the same number whatever its length.
    public static final int PARTS = 8;
    // How often the track under it is checked, in ticks, and how many checks in a row have to find it gone: track the
    // graph hasn't caught up with (it joins a tick after its chunk loads) is only missing once.
    private static final int TRACK_CHECK_INTERVAL = 20;
    private static final int TRACK_CHECKS = 2;

    private static final EntityDataAccessor<String> DATA_STOCK = SynchedEntityData.defineId(StockEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Vector3fc> DATA_FORWARD = SynchedEntityData.defineId(StockEntity.class, EntityDataSerializers.VECTOR3);
    private static final EntityDataAccessor<Vector3fc> DATA_FRONT_FORWARD = SynchedEntityData.defineId(StockEntity.class,
            EntityDataSerializers.VECTOR3);
    private static final EntityDataAccessor<Vector3fc> DATA_REAR_FORWARD = SynchedEntityData.defineId(StockEntity.class,
            EntityDataSerializers.VECTOR3);
    // Until it's placed it faces north, as its model does.
    private static final Vector3fc NORTH = new Vector3f(0, 0, -1);

    private final StockPart[] parts = new StockPart[PARTS];
    // Where each axle is on the track, from the front. Server side.
    private List<TrackPosition> axles = List.of();
    // The definition DATA_STOCK names, looked up when first asked for.
    private @Nullable StockDefinition definition;
    private boolean definitionLooked;
    private int trackChecksFailed;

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
    }

    // What it is and how it stands.

    // Makes this the stock named by key, standing as pose says. Server side, before it's added to the level.
    public void place(ResourceKey<StockDefinition> key, StockPose pose) {
        entityData.set(DATA_STOCK, key.identifier().toString());
        forgetDefinition();
        axles = pose.axles();
        entityData.set(DATA_FORWARD, vector(pose.forward()));
        entityData.set(DATA_FRONT_FORWARD, vector(pose.frontForward()));
        entityData.set(DATA_REAR_FORWARD, vector(pose.rearForward()));
        setRot(yaw(pose.forward()), pitch(pose.forward()));
        setPos(pose.origin().x(), pose.origin().y(), pose.origin().z());
        setOldPosAndRot();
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

    // The way the body faces (its front), and each truck.
    public Vec3d forward() {
        return vector(entityData.get(DATA_FORWARD));
    }

    public Vec3d frontForward() {
        return vector(entityData.get(DATA_FRONT_FORWARD));
    }

    public Vec3d rearForward() {
        return vector(entityData.get(DATA_REAR_FORWARD));
    }

    // Where each axle is on the track, from the front. Only the server knows.
    public List<TrackPosition> axles() {
        return axles;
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
    private static float yaw(Vec3d forward) {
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

    // Standing there.

    @Override
    public void tick() {
        super.tick();
        if (getHurtTime() > 0) {
            setHurtTime(getHurtTime() - 1);
        }
        if (getDamage() > 0) {
            setDamage(getDamage() - 1);
        }
        if (level() instanceof ServerLevel level && (tickCount + getId()) % TRACK_CHECK_INTERVAL == 0) {
            checkTrack(level);
        }
    }

    // With the track gone from under an axle, it comes off as its item: at the second check in a row that finds it
    // gone. Stock whose definition is missing is left as it is, for the data pack to come back. Run every
    // TRACK_CHECK_INTERVAL ticks; public for tests.
    public void checkTrack(ServerLevel level) {
        if (definition() == null || axles.isEmpty()) {
            return;
        }
        TrackGraph graph = TrackGraph.get(level);
        if (axles.stream().allMatch(axle -> graph.locate(axle) != null)) {
            trackChecksFailed = 0;
        } else if (++trackChecksFailed >= TRACK_CHECKS) {
            destroy(level, damageSources().generic());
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

    // Its light is taken above the rails at its middle, clear of the track block it stands in.
    @Override
    public Vec3 getLightProbePosition(float partialTicks) {
        return getPosition(partialTicks).add(0, 2, 0);
    }

    // Saved with where its axles are, and the way it stands so it needn't be fitted to the track again.

    @Override
    protected void addAdditionalSaveData(ValueOutput output) {
        output.putString("stock", entityData.get(DATA_STOCK));
        output.store("axles", TrackPosition.CODEC.listOf(), axles);
        output.store("forward", StockDefinition.VECTOR, forward());
        output.store("front_forward", StockDefinition.VECTOR, frontForward());
        output.store("rear_forward", StockDefinition.VECTOR, rearForward());
    }

    @Override
    protected void readAdditionalSaveData(ValueInput input) {
        entityData.set(DATA_STOCK, input.getStringOr("stock", ""));
        forgetDefinition();
        axles = input.read("axles", TrackPosition.CODEC.listOf()).orElse(List.of());
        Vec3d north = vector(NORTH);
        entityData.set(DATA_FORWARD, vector(input.read("forward", StockDefinition.VECTOR).orElse(north)));
        entityData.set(DATA_FRONT_FORWARD, vector(input.read("front_forward", StockDefinition.VECTOR).orElse(north)));
        entityData.set(DATA_REAR_FORWARD, vector(input.read("rear_forward", StockDefinition.VECTOR).orElse(north)));
        reapplyPosition();
    }
}
