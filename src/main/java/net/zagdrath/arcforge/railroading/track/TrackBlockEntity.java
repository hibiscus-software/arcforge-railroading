/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.zagdrath.arcforge.railroading.registry.ModBlockEntityTypes;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;
import net.zagdrath.arcforge.railroading.track.graph.TrackGraphs;

// The block entity of every track block, and of every joint (TrackJointBlock). It holds the curves (connections) that
// leave the node, on either end: FRONT
// along the shape's +axis and BACK the other way. An end can take any number of curves, which makes it a junction. Each
// connection is saved on both of its nodes and synced to the clients, which render it from its primary node.
public class TrackBlockEntity extends BlockEntity {
    private final List<TrackConnection> connections = new ArrayList<>();
    private @Nullable AABB renderBox;
    // What each end's switch is set for, where the end is a turnout (TrackTurnouts); an end not set takes the default.
    private final Map<NodeEnd, SwitchSet> switches = new EnumMap<>(NodeEnd.class);
    // How many times track has changed on this client (built, broken, its curves or stands, or a block's state): the
    // renderer works out the curves' and turnouts' pieces again only when it has. A switch thrown isn't a change: the
    // renderer sees that itself.
    private static volatile long changes;

    public static long changes() {
        return changes;
    }

    private void changed() {
        if (level != null && level.isClientSide()) {
            changes++;
        }
    }

    // The switch stand (SwitchStandBlock) beside each end's points, if it has one.
    private final Map<NodeEnd, BlockPos> stands = new EnumMap<>(NodeEnd.class);
    // The client renderer's meshes of the turnouts at this node's ends.
    private final Map<Dir8, Object> turnoutCache = new EnumMap<>(Dir8.class);
    private boolean leaving;

    public TrackBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntityTypes.TRACK.get(), pos, state);
    }

    public boolean hasConnections() {
        return !connections.isEmpty();
    }

    public List<TrackConnection> connections() {
        return Collections.unmodifiableList(connections);
    }

    // The curves leaving by one end, in the order they were built.
    public List<TrackConnection> connections(NodeEnd end) {
        return connections.stream().filter(connection -> endOf(connection) == end).toList();
    }

    public boolean has(TrackConnection connection) {
        return connections.contains(connection);
    }

    // A switch setting: the curve a route takes, by the node it reaches and the way it leaves that node, or straight on
    // (both null).
    public record SwitchSet(@Nullable BlockPos other, @Nullable Dir8 otherDir) {
        public static final SwitchSet STRAIGHT = new SwitchSet(null, null);

        public boolean straight() {
            return other == null;
        }

        public static SwitchSet of(@Nullable TrackConnection curve, BlockPos node) {
            if (curve == null) {
                return STRAIGHT;
            }
            BlockPos other = curve.other(node);
            return new SwitchSet(other, curve.leavingDir(other));
        }
    }

    public @Nullable SwitchSet switchAt(NodeEnd end) {
        return switches.get(end);
    }

    // Only the setting changes, so only the clients need telling (the track graph is set by whoever throws it).
    public void setSwitch(NodeEnd end, SwitchSet set) {
        switches.put(end, set);
        setChanged();
        if (level != null && !level.isClientSide()) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    public @Nullable BlockPos standAt(@Nullable NodeEnd end) {
        return end == null ? null : stands.get(end);
    }

    public void setStand(NodeEnd end, @Nullable BlockPos stand) {
        if (stand == null) {
            stands.remove(end);
        } else {
            stands.put(end, stand.immutable());
        }
        sync();
    }

    @Override
    public void setBlockState(BlockState state) {
        if (state != getBlockState()) {
            changed();
        }
        super.setBlockState(state);
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        changed();
    }

    public Map<Dir8, Object> turnoutCache() {
        return turnoutCache;
    }

    public TrackShape shape() {
        return getBlockState().getValue(TrackBlock.SHAPE);
    }

    // Whether this node is a joint: a point on a curve, with no track block of its own.
    public boolean isJoint() {
        return getBlockState().getBlock() instanceof TrackJointBlock;
    }

    // Where the node's track is: the middle of a track block, or the point a joint was made at, which its curves end
    // at (a joint always has one).
    public Vec3d anchor() {
        return isJoint() && !connections.isEmpty() ? connections.getFirst().end(worldPosition) : TrackNodes.anchor(worldPosition);
    }

    // The way the node's end facing dir heads, out of the node: along dir, or at a joint whichever way its curves run
    // there.
    public Vec3d heading(Dir8 dir) {
        if (!isJoint() || connections.isEmpty()) {
            return dir.unit();
        }
        TrackConnection first = connections.getFirst();
        Vec3d heading = first.heading(worldPosition);
        return first.leavingDir(worldPosition) == dir ? heading : heading.scale(-1);
    }

    // The end of this node facing out along dir, or null when dir isn't along its shape.
    public @Nullable NodeEnd endFacing(Dir8 dir) {
        return NodeEnd.facing(shape(), dir);
    }

    // The end a connection of this node leaves by, or null when it doesn't run along the node's shape.
    public @Nullable NodeEnd endOf(TrackConnection connection) {
        return endFacing(connection.leavingDir(worldPosition));
    }

    // Adds a connection, unless the node holds it already. Says whether it did.
    public boolean addConnection(TrackConnection connection) {
        if (connections.contains(connection)) {
            return false;
        }
        connections.add(connection);
        renderBox = null;
        sync();
        if (level != null) {
            TrackCrossings.refresh(level, connection);
        }
        return true;
    }

    // Removes the connection, and says whether the node held it.
    public boolean removeConnection(TrackConnection connection) {
        boolean removed = connections.remove(connection);
        if (removed) {
            renderBox = null;
            sync();
            if (level != null) {
                TrackCrossings.refresh(level, connection);
            }
        }
        return removed;
    }

    // Breaking a node removes its connections from both ends. A player in creative mode gets nothing back (see
    // TrackBlock.playerWillDestroy, which removes them first); otherwise each refunds its cost.
    @Override
    public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        super.preRemoveSideEffects(pos, state);
        if (level instanceof ServerLevel serverLevel) {
            removeAll(serverLevel, true);
            TrackGraphs.changed(serverLevel, pos);
        }
    }

    // Track from before the graph, or placed by world generation, joins it as its chunk loads.
    @Override
    public void onLoad() {
        super.onLoad();
        changed();
        if (level != null && !level.isClientSide()) {
            TrackGraphs.loaded(level, worldPosition);
            // Its turnouts are checked a tick later (TrackBlock.tick), once loading is done: for junctions built before
            // turnouts, or by world generation.
            if (hasConnections()) {
                level.scheduleTick(worldPosition, getBlockState().getBlock(), 1);
            }
        }
    }

    public void removeAll(ServerLevel level, boolean refund) {
        leaving = true;
        try {
            for (TrackConnection connection : List.copyOf(connections)) {
                TrackBreaking.remove(level, connection, refund);
            }
        } finally {
            leaving = false;
        }
    }

    // Whether the node is having all its curves removed (it's being broken): what's put in order after a curve goes
    // (TrackJoints.tidy) leaves it alone.
    public boolean leaving() {
        return leaving;
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        if (!connections.isEmpty()) {
            ValueOutput.ValueOutputList list = output.childrenList("connections");
            connections.forEach(connection -> connection.save(list.addChild(), worldPosition));
        }
        if (!stands.isEmpty()) {
            ValueOutput.ValueOutputList list = output.childrenList("stands");
            stands.forEach((end, stand) -> {
                ValueOutput child = list.addChild();
                child.putString("end", end.getSerializedName());
                child.putLong("at", stand.subtract(worldPosition).asLong());
            });
        }
        if (!switches.isEmpty()) {
            ValueOutput.ValueOutputList list = output.childrenList("switches");
            switches.forEach((end, set) -> {
                ValueOutput child = list.addChild();
                child.putString("end", end.getSerializedName());
                if (!set.straight()) {
                    child.putLong("other", set.other().subtract(worldPosition).asLong());
                    child.putInt("other_dir", set.otherDir().ordinal());
                }
            });
        }
    }

    // Before junctions a node saved at most one connection per end, under "front" and "back"; those load too.
    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        List<TrackConnection> before = List.copyOf(connections);
        Map<NodeEnd, BlockPos> standsBefore = new EnumMap<>(stands);
        connections.clear();
        for (ValueInput child : input.childrenListOrEmpty("connections")) {
            connections.add(TrackConnection.load(child, worldPosition));
        }
        for (NodeEnd end : NodeEnd.values()) {
            input.child(end.getSerializedName()).ifPresent(child -> connections.add(TrackConnection.load(child, worldPosition)));
        }
        stands.clear();
        for (ValueInput child : input.childrenListOrEmpty("stands")) {
            NodeEnd end = child.getStringOr("end", "").equals(NodeEnd.BACK.getSerializedName()) ? NodeEnd.BACK : NodeEnd.FRONT;
            stands.put(end, BlockPos.of(child.getLongOr("at", 0)).offset(worldPosition));
        }
        switches.clear();
        for (ValueInput child : input.childrenListOrEmpty("switches")) {
            NodeEnd end = child.getStringOr("end", "").equals(NodeEnd.BACK.getSerializedName()) ? NodeEnd.BACK : NodeEnd.FRONT;
            long other = child.getLongOr("other", Long.MIN_VALUE);
            switches.put(end, other == Long.MIN_VALUE ? SwitchSet.STRAIGHT
                    : new SwitchSet(BlockPos.of(other).offset(worldPosition), Dir8.values()[Math.floorMod(child.getIntOr("other_dir", 0), 8)]));
        }
        if (!connections.equals(before) || !stands.equals(standsBefore)) {
            changed();
        }
        renderBox = null;
    }

    // A structure placed this block mirrored and rotated (the block state has been already): turn the curves with it.
    // Called during world generation too, so it only changes this block entity's own data.
    @Override
    public void applyStructureRotation(Mirror mirror, Rotation rotation) {
        TrackTransform transform = TrackTransform.of(mirror, rotation);
        if (transform.isIdentity() || connections.isEmpty()) {
            return;
        }
        connections.replaceAll(connection -> connection.transformed(transform, worldPosition));
        // Switch settings name nodes and ends that have moved; the copy starts with them at their defaults. Stands are
        // their own blocks, and say which switch they throw themselves.
        switches.clear();
        stands.clear();
        renderBox = null;
    }

    // Drops curves that no longer fit: this node's shape doesn't run along them, or their other node is loaded but
    // doesn't hold the same curve (a structure or schematic copied only part of it). Nothing is refunded, as nothing
    // was paid for the copy. Curves whose other node isn't loaded are kept.
    public void validateConnections(ServerLevel level) {
        boolean changed = connections.removeIf(connection -> {
            if (!connection.a().equals(worldPosition) && !connection.b().equals(worldPosition) || endOf(connection) == null
                    || connection.jointAt(worldPosition) != isJoint()) {
                return true;
            }
            BlockPos other = connection.other(worldPosition);
            if (!level.isLoaded(other)) {
                return false;
            }
            TrackBlockEntity node = TrackNodes.nodeAt(level, other);
            return node == null || !node.has(connection);
        });
        if (changed) {
            renderBox = null;
            sync();
        }
    }

    // What the renderer may draw from this block: the track's three-block width, and the curves leaving it.
    public AABB renderBox() {
        if (renderBox == null) {
            AABB box = new AABB(worldPosition).inflate(1.5, 0.5, 1.5);
            for (TrackConnection connection : connections) {
                box = box.minmax(connection.bounds());
            }
            renderBox = box;
        }
        return renderBox;
    }

    // Saves the block entity and sends it to the clients tracking it, for the curve renderer. Its curves changed, so
    // the track graph has to know.
    protected void sync() {
        setChanged();
        if (level != null && !level.isClientSide()) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
            TrackGraphs.changed(level, worldPosition);
            if (!isJoint()) {
                TrackTurnouts.refresh(level, worldPosition, shape());
            }
        }
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return saveCustomOnly(registries);
    }

    @Override
    public @Nullable Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
