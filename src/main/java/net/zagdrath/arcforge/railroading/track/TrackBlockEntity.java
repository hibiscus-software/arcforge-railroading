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
import net.zagdrath.arcforge.railroading.track.graph.TrackGraphs;

// The block entity of every track block. It holds the curves (connections) that leave the node, on either end: FRONT
// along the shape's +axis and BACK the other way. An end can take any number of curves, which makes it a junction. Each
// connection is saved on both of its nodes and synced to the clients, which render it from its primary node.
public class TrackBlockEntity extends BlockEntity {
    private final List<TrackConnection> connections = new ArrayList<>();
    private @Nullable AABB renderBox;
    // The client renderer's meshes of the turnouts at this node's ends.
    private final Map<Dir8, Object> turnoutCache = new EnumMap<>(Dir8.class);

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

    public Map<Dir8, Object> turnoutCache() {
        return turnoutCache;
    }

    public TrackShape shape() {
        return getBlockState().getValue(TrackBlock.SHAPE);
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
        return true;
    }

    // Removes the connection, and says whether the node held it.
    public boolean removeConnection(TrackConnection connection) {
        boolean removed = connections.remove(connection);
        if (removed) {
            renderBox = null;
            sync();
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
        for (TrackConnection connection : List.copyOf(connections)) {
            TrackBreaking.remove(level, connection, refund);
        }
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        if (!connections.isEmpty()) {
            ValueOutput.ValueOutputList list = output.childrenList("connections");
            connections.forEach(connection -> connection.save(list.addChild(), worldPosition));
        }
    }

    // Before junctions a node saved at most one connection per end, under "front" and "back"; those load too.
    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        connections.clear();
        for (ValueInput child : input.childrenListOrEmpty("connections")) {
            connections.add(TrackConnection.load(child, worldPosition));
        }
        for (NodeEnd end : NodeEnd.values()) {
            input.child(end.getSerializedName()).ifPresent(child -> connections.add(TrackConnection.load(child, worldPosition)));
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
        renderBox = null;
    }

    // Drops curves that no longer fit: this node's shape doesn't run along them, or their other node is loaded but
    // doesn't hold the same curve (a structure or schematic copied only part of it). Nothing is refunded, as nothing
    // was paid for the copy. Curves whose other node isn't loaded are kept.
    public void validateConnections(ServerLevel level) {
        boolean changed = connections.removeIf(connection -> {
            if (!connection.a().equals(worldPosition) && !connection.b().equals(worldPosition) || endOf(connection) == null) {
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
            TrackTurnouts.refresh(level, worldPosition, shape());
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
