/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import java.util.Collection;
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

// The block entity of every track block. It holds the curves (connections) that leave the node, at most one per end:
// FRONT along the shape's +axis and BACK the other way. Each connection is saved on both of its nodes and synced to
// the clients, which render it from its primary node.
public class TrackBlockEntity extends BlockEntity {
    private final Map<NodeEnd, TrackConnection> connections = new EnumMap<>(NodeEnd.class);
    private @Nullable AABB renderBox;

    public TrackBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntityTypes.TRACK.get(), pos, state);
    }

    public boolean hasConnections() {
        return !connections.isEmpty();
    }

    public Collection<TrackConnection> connections() {
        return connections.values();
    }

    public @Nullable TrackConnection connection(NodeEnd end) {
        return connections.get(end);
    }

    public TrackShape shape() {
        return getBlockState().getValue(TrackBlock.SHAPE);
    }

    // The end of this node facing out along dir, or null when dir isn't along its shape.
    public @Nullable NodeEnd endFacing(Dir8 dir) {
        return NodeEnd.facing(shape(), dir);
    }

    // Whether the end facing out along dir exists and has no connection yet.
    public boolean isFree(Dir8 dir) {
        NodeEnd end = endFacing(dir);
        return end != null && !connections.containsKey(end);
    }

    public void setConnection(NodeEnd end, TrackConnection connection) {
        connections.put(end, connection);
        renderBox = null;
        sync();
    }

    // Removes the connection from whichever end holds it, and says whether one did.
    public boolean removeConnection(TrackConnection connection) {
        boolean removed = connections.values().removeIf(connection::equals);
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
        }
    }

    public void removeAll(ServerLevel level, boolean refund) {
        for (TrackConnection connection : List.copyOf(connections.values())) {
            TrackBreaking.remove(level, connection, refund);
        }
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        for (NodeEnd end : NodeEnd.values()) {
            TrackConnection connection = connections.get(end);
            if (connection != null) {
                connection.save(output.child(end.getSerializedName()), worldPosition);
            }
        }
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        connections.clear();
        for (NodeEnd end : NodeEnd.values()) {
            input.child(end.getSerializedName()).ifPresent(child -> connections.put(end, TrackConnection.load(child, worldPosition)));
        }
        renderBox = null;
    }

    // A structure placed this block mirrored and rotated (the block state has been already): turn the curves with it.
    // The ends are found again from the turned directions, as FRONT may now be the other way. Called during world
    // generation too, so it only changes this block entity's own data.
    @Override
    public void applyStructureRotation(Mirror mirror, Rotation rotation) {
        TrackTransform transform = TrackTransform.of(mirror, rotation);
        if (transform.isIdentity() || connections.isEmpty()) {
            return;
        }
        List<TrackConnection> turned = connections.values().stream().map(c -> c.transformed(transform, worldPosition)).toList();
        connections.clear();
        for (TrackConnection connection : turned) {
            Dir8 leaving = connection.leavingDir(worldPosition);
            connections.put(NodeEnd.facing(TrackShape.of(leaving), leaving), connection);
        }
        renderBox = null;
    }

    // Drops curves that no longer fit: this node's shape doesn't run along them, or their other node is loaded but
    // doesn't hold the same curve (a structure or schematic copied only part of it). Nothing is refunded, as nothing
    // was paid for the copy. Curves whose other node isn't loaded are kept.
    public void validateConnections(ServerLevel level) {
        boolean changed = connections.entrySet().removeIf(entry -> {
            TrackConnection connection = entry.getValue();
            BlockPos other = connection.other(worldPosition);
            if (!connection.a().equals(worldPosition) && !connection.b().equals(worldPosition)) {
                return true;
            }
            if (endFacing(connection.leavingDir(worldPosition)) != entry.getKey()) {
                return true;
            }
            if (!level.isLoaded(other)) {
                return false;
            }
            TrackBlockEntity node = TrackNodes.nodeAt(level, other);
            return node == null || !node.connections.containsValue(connection);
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
            for (TrackConnection connection : connections.values()) {
                box = box.minmax(connection.bounds());
            }
            renderBox = box;
        }
        return renderBox;
    }

    // Saves the block entity and sends it to the clients tracking it, for the curve renderer.
    protected void sync() {
        setChanged();
        if (level != null && !level.isClientSide()) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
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
