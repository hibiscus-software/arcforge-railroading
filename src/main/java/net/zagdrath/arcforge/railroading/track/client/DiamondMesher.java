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
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// A diamond crossing, drawn by the crossing block for itself and its neighbours on both lines (which leave their drawing
// to it, TrackBlock.TURNOUT): the first line's ties under the whole square, and both lines' rails, each cut a flangeway
// clear of the other line's rails where they cross, so the wheels of either line can pass.
public final class DiamondMesher {
    private static final double STEP = 1 / 16.0;

    private DiamondMesher() {}

    // The crossing at pos: its first line (the one it was laid as) and second, and how many blocks of each line it
    // draws on each side of itself (0 or 1: the neighbour, when there's track there).
    public record Spec(BlockPos pos, TrackShape first, TrackShape second, int firstBack, int firstAhead, int secondBack, int secondAhead) {}

    public static TrackMesher.Mesh mesh(Spec spec, Vec3d origin) {
        TrackMesher.Builder builder = new TrackMesher.Builder(origin);
        // The first line's ties, block by block as its straight models lay them.
        List<Vec3d> lightPoints = new ArrayList<>();
        Dir8 first = spec.first().positive();
        for (int k = -spec.firstBack(); k <= spec.firstAhead(); k++) {
            TrackMesher.Spec block = TrackRenderGeometry.block(TrackNodes.step(spec.pos(), first, k), spec.first());
            for (int t = 0; t < block.ties().count(); t++) {
                double s = block.ties().at(t);
                Vec3d p = block.path().positionAt(s);
                TrackMesher.Frame frame = TrackMesher.Frame.at(p, block.path().tangentAt(s));
                int light = lightPoints.size();
                lightPoints.add(p);
                builder.box(frame, -24, 24, 0, 1.9, -2, 2, TrackMesher.Texture.TIE, TrackMesher.Texture.TIE, light);
                for (double rail : new double[] {-17, 17}) {
                    builder.box(frame, rail - 3, rail + 3, 1.5, 2.5, -1, 1, TrackMesher.Texture.PLATE, TrackMesher.Texture.PLATE, light);
                }
            }
        }
        if (lightPoints.isEmpty()) {
            lightPoints.add(TrackNodes.anchor(spec.pos()));
        }
        List<TrackMesher.RailLine> firstRails = rails(spec.pos(), spec.first(), spec.firstBack(), spec.firstAhead(), 0);
        List<TrackMesher.RailLine> secondRails = rails(spec.pos(), spec.second(), spec.secondBack(), spec.secondAhead(), 1);
        List<Double> chords = new ArrayList<>();
        sweep(builder, firstRails, secondRails, 0, lightPoints.size(), chords);
        sweep(builder, secondRails, firstRails, 1, lightPoints.size(), chords);
        return builder.build(lightPoints.toArray(Vec3d[]::new), chords.stream().mapToDouble(Double::doubleValue).toArray());
    }

    // A line's two rails over the blocks drawn, as straight lines, ranked rank.
    private static List<TrackMesher.RailLine> rails(BlockPos pos, TrackShape line, int back, int ahead, int rank) {
        Dir8 dir = line.positive();
        double half = TrackNodes.halfStep(dir), step = dir.stepLength();
        Vec3d anchor = TrackNodes.anchor(pos);
        Vec3d from = anchor.offsetXZ(dir.unit(), -half - back * step), to = anchor.offsetXZ(dir.unit(), half + ahead * step);
        Vec3d across = TrackMesher.across(dir.unit());
        List<TrackMesher.RailLine> rails = new ArrayList<>();
        for (int side : new int[] {-1, 1}) {
            Vec3d offset = across.scale(side * TrackMesher.GAUGE);
            rails.add(new TrackMesher.RailLine(from.add(offset), to.add(offset), across.scale(-side), rank));
        }
        return rails;
    }

    // Each rail (ranked rank), slotted and cut where the other line's rails cross it (TrackMesher.crossed): the first line
    // runs through, the second gives way to it.
    private static void sweep(TrackMesher.Builder builder, List<TrackMesher.RailLine> rails, List<TrackMesher.RailLine> crossing, int rank,
            int lights, List<Double> chords) {
        for (TrackMesher.RailLine rail : rails) {
            Vec3d dir = rail.to().subtract(rail.from());
            double length = dir.length();
            dir = dir.normalize();
            int n = Math.max(2, (int) Math.ceil(length / STEP));
            List<TrackMesher.RailPoint> points = new ArrayList<>();
            int[] light = new int[n + 1];
            for (int i = 0; i <= n; i++) {
                Vec3d p = rail.from().lerp(rail.to(), (double) i / n);
                boolean cut = TrackMesher.crossed(p, dir, crossing, rank);
                points.add(new TrackMesher.RailPoint(p, dir, cut ? 0 : -TrackMesher.HEAD, cut ? 0 : TrackMesher.HEAD));
                light[i] = Math.min(lights - 1, (int) ((double) i / n * lights));
            }
            TrackMesher.sweep(builder, points, light, chords, i -> false);
        }
    }
}
