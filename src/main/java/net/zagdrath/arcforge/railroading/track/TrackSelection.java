/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;

// The start a track item builds from, kept on the item stack: a node, the end of it the track leaves (dir, out of the
// node), and the dimension it's in.
public record TrackSelection(BlockPos pos, Dir8 dir, ResourceKey<Level> dimension) {
    public static final Codec<Dir8> DIR8_CODEC = Codec.INT.xmap(i -> Dir8.values()[Math.floorMod(i, 8)], Dir8::ordinal);
    public static final StreamCodec<ByteBuf, Dir8> DIR8_STREAM_CODEC = ByteBufCodecs.VAR_INT.map(i -> Dir8.values()[Math.floorMod(i, 8)], Dir8::ordinal);

    public static final Codec<TrackSelection> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            BlockPos.CODEC.fieldOf("pos").forGetter(TrackSelection::pos),
            DIR8_CODEC.fieldOf("dir").forGetter(TrackSelection::dir),
            Level.RESOURCE_KEY_CODEC.fieldOf("dimension").forGetter(TrackSelection::dimension)
    ).apply(instance, TrackSelection::new));

    public static final StreamCodec<ByteBuf, TrackSelection> STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC, TrackSelection::pos,
            DIR8_STREAM_CODEC, TrackSelection::dir,
            ResourceKey.streamCodec(Registries.DIMENSION), TrackSelection::dimension,
            TrackSelection::new);
}
