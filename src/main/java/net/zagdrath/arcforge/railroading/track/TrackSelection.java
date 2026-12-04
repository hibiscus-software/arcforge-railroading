/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import java.util.Optional;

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
// node), and the dimension it's in. Or a point on a curve (TrackJoints), where a joint will be made: then pos is the
// block the point lies in and dir the nearest direction to the way it faces.
public record TrackSelection(BlockPos pos, Dir8 dir, ResourceKey<Level> dimension, Optional<TrackJoints.CurvePoint> point) {
    public static final Codec<Dir8> DIR8_CODEC = Codec.INT.xmap(i -> Dir8.values()[Math.floorMod(i, 8)], Dir8::ordinal);
    public static final StreamCodec<ByteBuf, Dir8> DIR8_STREAM_CODEC = ByteBufCodecs.VAR_INT.map(i -> Dir8.values()[Math.floorMod(i, 8)], Dir8::ordinal);

    public static final Codec<TrackJoints.CurvePoint> POINT_CODEC = RecordCodecBuilder.create(instance -> instance.group(
            BlockPos.CODEC.fieldOf("from").forGetter(TrackJoints.CurvePoint::from),
            DIR8_CODEC.fieldOf("from_dir").forGetter(TrackJoints.CurvePoint::fromDir),
            BlockPos.CODEC.fieldOf("to").forGetter(TrackJoints.CurvePoint::to),
            DIR8_CODEC.fieldOf("to_dir").forGetter(TrackJoints.CurvePoint::toDir),
            Codec.DOUBLE.fieldOf("s").forGetter(TrackJoints.CurvePoint::s)
    ).apply(instance, TrackJoints.CurvePoint::new));

    public static final StreamCodec<ByteBuf, TrackJoints.CurvePoint> POINT_STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC, TrackJoints.CurvePoint::from,
            DIR8_STREAM_CODEC, TrackJoints.CurvePoint::fromDir,
            BlockPos.STREAM_CODEC, TrackJoints.CurvePoint::to,
            DIR8_STREAM_CODEC, TrackJoints.CurvePoint::toDir,
            ByteBufCodecs.DOUBLE, TrackJoints.CurvePoint::s,
            TrackJoints.CurvePoint::new);

    public static final Codec<TrackSelection> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            BlockPos.CODEC.fieldOf("pos").forGetter(TrackSelection::pos),
            DIR8_CODEC.fieldOf("dir").forGetter(TrackSelection::dir),
            Level.RESOURCE_KEY_CODEC.fieldOf("dimension").forGetter(TrackSelection::dimension),
            POINT_CODEC.optionalFieldOf("point").forGetter(TrackSelection::point)
    ).apply(instance, TrackSelection::new));

    public static final StreamCodec<ByteBuf, TrackSelection> STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC, TrackSelection::pos,
            DIR8_STREAM_CODEC, TrackSelection::dir,
            ResourceKey.streamCodec(Registries.DIMENSION), TrackSelection::dimension,
            ByteBufCodecs.optional(POINT_STREAM_CODEC), TrackSelection::point,
            TrackSelection::new);

    public TrackSelection(BlockPos pos, Dir8 dir, ResourceKey<Level> dimension) {
        this(pos, dir, dimension, Optional.empty());
    }

    // The start as an end to build from (TrackPlacement).
    public TrackPlacement.End start() {
        return point.map(TrackPlacement.End::on).orElseGet(() -> TrackPlacement.End.node(pos, dir));
    }
}
