/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.terminal;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.zagdrath.arcforge.railroading.registry.ModBlockEntityTypes;

// A block of the liquid terminal (TerminalBlock): which spot it's part of (where that spot's spot block is from it) and
// what that spot is made of (TerminalLayout, packed), which give its shape. The spot block keeps the spot's state too
// (TerminalSpot), and draws the whole spot (TerminalRenderer).
public class TerminalBlockEntity extends BlockEntity {
    private BlockPos fromSpot = BlockPos.ZERO;
    private int layout;
    private @Nullable TerminalSpot spot;

    public TerminalBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntityTypes.TERMINAL.get(), pos, state);
        if (state.getValue(TerminalBlock.SPOT)) {
            spot = new TerminalSpot(this);
        }
    }

    // Where it is from its spot block, and that block.
    public BlockPos fromSpot() {
        return fromSpot;
    }

    public BlockPos spotPos() {
        return worldPosition.subtract(fromSpot);
    }

    public TerminalLayout layout() {
        return TerminalLayout.unpack(layout);
    }

    // The spot's state, on its spot block; null on any other.
    public @Nullable TerminalSpot spot() {
        return spot;
    }

    // Makes it part of a spot, made as layout says, from that spot's block. A change of shape is told to clients.
    void setCell(BlockPos fromSpot, TerminalLayout layout) {
        int packed = layout.pack();
        if (fromSpot.equals(this.fromSpot) && packed == this.layout) {
            return;
        }
        this.fromSpot = fromSpot.immutable();
        this.layout = packed;
        sync();
    }

    // Saved, and told to clients.
    void sync() {
        setChanged();
        if (level != null && !level.isClientSide()) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    // A header's store, if it's one of the blocks a header runs through: those at the header's height straight along
    // from the spot block.
    public @Nullable ResourceHandler<FluidResource> header(@Nullable Direction side) {
        TerminalLayout made = layout();
        int across = fromSpot.getX() * made.out().getStepX() + fromSpot.getZ() * made.out().getStepZ();
        if (across != 0 || level == null || !level.isLoaded(spotPos()) || !(level.getBlockEntity(spotPos()) instanceof TerminalBlockEntity home)
                || home.spot() == null) {
            return null;
        }
        if (made.rack() && fromSpot.getY() == TerminalLayout.RACK_HEADER) {
            return home.spot().rackHeader;
        }
        if (made.unloading() && fromSpot.getY() == TerminalLayout.UNLOADING_HEADER) {
            return home.spot().unloadingHeader;
        }
        return null;
    }

    static void serverTick(Level level, BlockPos pos, BlockState state, TerminalBlockEntity entity) {
        if (entity.spot != null && level instanceof ServerLevel server && entity.spot.tick(server, entity.layout())) {
            entity.sync();
        }
    }

    static void clientTick(Level level, BlockPos pos, BlockState state, TerminalBlockEntity entity) {
        if (entity.spot != null) {
            entity.spot.clientTick();
        }
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.putLong("from_spot", fromSpot.asLong());
        output.putInt("layout", layout);
        if (spot != null) {
            spot.save(output.child("spot"));
        }
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        fromSpot = BlockPos.of(input.getLongOr("from_spot", 0));
        layout = input.getIntOr("layout", 0);
        if (spot != null) {
            input.child("spot").ifPresent(spot::load);
        }
    }

    // A client is told its place and, on the spot block, where the equipment is: not what's in the headers.
    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        TagValueOutput output = TagValueOutput.createWithContext(net.minecraft.util.ProblemReporter.DISCARDING, registries);
        output.putLong("from_spot", fromSpot.asLong());
        output.putInt("layout", layout);
        if (spot != null) {
            spot.saveForClient(output.child("spot"));
        }
        return output.buildResult();
    }

    @Override
    public @Nullable Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
