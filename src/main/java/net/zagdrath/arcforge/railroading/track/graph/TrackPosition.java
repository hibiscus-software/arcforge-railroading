/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.graph;

import java.util.Optional;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;
import net.zagdrath.arcforge.railroading.track.TrackSelection;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;

// A place on the track, as a train's wheel has one: s blocks from the anchor of the track block at pos, along the track
// that leaves its end facing dir. That track is the straight line through the block, unless curve names a curve leaving
// that end. It faces dir: forward from it is towards greater s.
//
// On straight track pos is the block the place is in, so s is less than one block step and the position holds whatever
// happens to the rest of the line. On a curve pos is one of its two nodes and s runs from that node's anchor to the
// other's, as TrackConnection measures itself. TrackGraph.locate finds the track a position is on, TrackStretch the
// track around it.
public record TrackPosition(BlockPos pos, Dir8 dir, Optional<Curve> curve, double s) {
    // The curve a position is on: the one that reaches the node at to, leaving that node along toDir (as a switch names
    // its route).
    public record Curve(BlockPos to, Dir8 toDir) {
        public static final Codec<Curve> CODEC = RecordCodecBuilder.create(i -> i.group(
                BlockPos.CODEC.fieldOf("to").forGetter(Curve::to),
                TrackSelection.DIR8_CODEC.fieldOf("to_dir").forGetter(Curve::toDir)
        ).apply(i, Curve::new));
    }

    public static final Codec<TrackPosition> CODEC = RecordCodecBuilder.create(i -> i.group(
            BlockPos.CODEC.fieldOf("pos").forGetter(TrackPosition::pos),
            TrackSelection.DIR8_CODEC.fieldOf("dir").forGetter(TrackPosition::dir),
            Curve.CODEC.optionalFieldOf("curve").forGetter(TrackPosition::curve),
            Codec.DOUBLE.fieldOf("s").forGetter(TrackPosition::s)
    ).apply(i, TrackPosition::new));

    public TrackPosition {
        pos = pos.immutable();
    }

    // On the straight track through the block at pos.
    public static TrackPosition straight(BlockPos pos, Dir8 dir, double s) {
        return new TrackPosition(pos, dir, Optional.empty(), s);
    }

    // On the curve from the node end at pos facing dir to the node at to, which it leaves along toDir.
    public static TrackPosition curve(BlockPos pos, Dir8 dir, BlockPos to, Dir8 toDir, double s) {
        return new TrackPosition(pos, dir, Optional.of(new Curve(to.immutable(), toDir)), s);
    }
}
