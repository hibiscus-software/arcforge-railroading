/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.zagdrath.arcforge.railroading.registry.ModBlockEntityTypes;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;

// A switch stand's block entity: which turnout it throws (its node, and the end of it facing dir), and which side of the
// track it's on (out: 1 right of dir, -1 left), for drawing it when the turnout's gone. The client keeps how far over its
// lever is shown, to swing it smoothly.
public class SwitchStandBlockEntity extends BlockEntity {
    private @Nullable BlockPos node;
    private @Nullable Dir8 dir;
    private int out = 1;

    // The lever's swing (client only): from where, to where, and when it started, in ticks.
    public double leverFrom = Double.NaN, leverTo = Double.NaN, leverStart;
    // The target's turn (0 green, 1 red), likewise.
    public double targetFrom, targetTo;

    public SwitchStandBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntityTypes.SWITCH_STAND.get(), pos, state);
    }

    public @Nullable BlockPos node() {
        return node;
    }

    public @Nullable Dir8 dir() {
        return dir;
    }

    public int out() {
        return out;
    }

    public void throwing(BlockPos node, Dir8 dir, int out) {
        this.node = node.immutable();
        this.dir = dir;
        this.out = out >= 0 ? 1 : -1;
        setChanged();
        if (level != null && !level.isClientSide()) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        if (node != null && dir != null) {
            output.putLong("node", node.subtract(worldPosition).asLong());
            output.putInt("dir", dir.ordinal());
            output.putInt("out", out);
        }
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        long at = input.getLongOr("node", Long.MIN_VALUE);
        node = at == Long.MIN_VALUE ? null : BlockPos.of(at).offset(worldPosition);
        dir = node == null ? null : Dir8.values()[Math.floorMod(input.getIntOr("dir", 0), 8)];
        out = input.getIntOr("out", 1) >= 0 ? 1 : -1;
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
