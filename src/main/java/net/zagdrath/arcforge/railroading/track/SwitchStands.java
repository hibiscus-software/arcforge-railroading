/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.zagdrath.arcforge.railroading.track.client.TrackRenderGeometry;
import net.zagdrath.arcforge.railroading.track.client.TurnoutMesher;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// Where switch stands can go: beside a turnout's points, on the line square to the track through its head ties (the
// two ties under the points, which reach out to carry the stand), between MIN_OUT and MAX_OUT blocks from the track's
// middle, level with it.
public final class SwitchStands {
    // How far out from the track's middle a stand can be, blocks: clear of the ties' ends, and not so far its rod would
    // be absurd.
    public static final double MIN_OUT = 2.0, MAX_OUT = 4.6;
    // How far along the track from the head ties' line a block can be and still count as in line with it.
    private static final double IN_LINE = 0.75;

    private SwitchStands() {}

    // How far out (blocks, signed: positive to the right of the track leaving the toe) a stand at pos would be from the
    // turnout's track, or NaN when it can't go there.
    public static double out(BlockGetter level, TrackTurnouts.Turnout turnout, BlockPos pos) {
        TurnoutMesher.StandPlace place = TrackRenderGeometry.standPlace(turnout);
        if (place == null || pos.getY() != turnout.node().getY() || TrackNodes.shapeAt(level, pos) != null) {
            return Double.NaN;
        }
        Vec3d anchor = TrackNodes.anchor(pos), rel = new Vec3d(anchor.x() - place.rod().x(), 0, anchor.z() - place.rod().z());
        double along = rel.dot(place.forward()), out = rel.dot(place.across());
        return Math.abs(along) <= IN_LINE && Math.abs(out) >= MIN_OUT && Math.abs(out) <= MAX_OUT ? out : Double.NaN;
    }

    // The turnout a stand at pos throws (whose node and end it names), when it's still there.
    public static TrackTurnouts.@Nullable Turnout turnout(BlockGetter level, @Nullable BlockPos node, @Nullable Dir8 dir) {
        return node == null || dir == null ? null : TrackTurnouts.at(level, node, dir);
    }
}
