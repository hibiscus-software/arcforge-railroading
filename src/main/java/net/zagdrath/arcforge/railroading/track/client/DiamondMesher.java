/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.client;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.core.BlockPos;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.TrackShape;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.StraightPath;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// A diamond crossing, drawn by the crossing block for itself and its neighbours on both lines (which leave their drawing
// to it, TrackBlock.TURNOUT), laid the way a crossing's casting is (TurnoutMesher): the first line's ties under the
// whole square; where the rails meet, solid, the first line running through and each slotted a flangeway wide for the
// other's flanges; and guard rails a flangeway inside each running rail through the square.
public final class DiamondMesher {
    private DiamondMesher() {}

    // The crossing at pos: its first line (the one it was laid as) and second, and how many blocks of each line it
    // draws on each side of itself (0 or 1: the neighbour, when there's track there).
    public record Spec(BlockPos pos, TrackShape first, TrackShape second, int firstBack, int firstAhead, int secondBack, int secondAhead) {}

    public static TrackMesher.Mesh mesh(Spec spec, Vec3d origin) {
        return TurnoutMesher.mesh(pieceSpec(spec), origin);
    }

    // The diamond as a piece: the two lines' stretches (the first ranked first, so it runs through), and the first line's
    // ties block by block as its straight models lay them.
    static TurnoutMesher.Spec pieceSpec(Spec spec) {
        Dir8 first = spec.first().positive(), second = spec.second().positive();
        TrackRenderGeometry.Through through = new TrackRenderGeometry.Through(track(spec.pos(), spec.first(), spec.firstBack(), spec.firstAhead()), reach -> {
            List<TurnoutMesher.Timber> ties = new ArrayList<>();
            for (int k = -spec.firstBack(); k <= spec.firstAhead(); k++) {
                ties.addAll(ties(TrackNodes.step(spec.pos(), first, k), spec.first(), reach));
            }
            return ties;
        });
        // The second line keeps its own ties where they clear the first's: out past the square.
        List<TurnoutMesher.Timber> secondTies = new ArrayList<>();
        for (int k = -spec.secondBack(); k <= spec.secondAhead(); k++) {
            secondTies.addAll(ties(TrackNodes.step(spec.pos(), second, k), spec.second(), 1.2));
        }
        return TrackRenderGeometry.crossPiece(List.of(through), track(spec.pos(), spec.second(), spec.secondBack(), spec.secondAhead()), secondTies);
    }

    // A line's stretch over the blocks drawn, from back's far edge to ahead's.
    static TurnoutMesher.Track track(BlockPos pos, TrackShape line, int back, int ahead) {
        Dir8 dir = line.positive();
        double half = TrackNodes.halfStep(dir), step = dir.stepLength();
        Vec3d from = TrackNodes.anchor(pos).offsetXZ(dir.unit(), -half - back * step);
        double length = 2 * half + (back + ahead) * step;
        return new TurnoutMesher.Track(new StraightPath(from, dir.unit(), length), 0, length);
    }

    // A track block's ties as its model (or a diagonal's segment) lays them, as timbers looking reach across.
    static List<TurnoutMesher.Timber> ties(BlockPos pos, TrackShape line, double reach) {
        TrackMesher.Spec block = TrackRenderGeometry.block(pos, line);
        List<TurnoutMesher.Timber> timbers = new ArrayList<>();
        for (int t = 0; t < block.ties().count(); t++) {
            double s = block.ties().at(t);
            timbers.add(new TurnoutMesher.Timber(block.path().positionAt(s), block.path().tangentAt(s), reach));
        }
        return timbers;
    }
}
