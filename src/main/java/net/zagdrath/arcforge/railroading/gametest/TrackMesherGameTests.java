/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.zagdrath.arcforge.railroading.track.TrackConnection;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.TrackShape;
import net.zagdrath.arcforge.railroading.track.client.TrackMesher;
import net.zagdrath.arcforge.railroading.track.client.TrackRenderGeometry;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// The track mesher's output, without a client: tie counts, chord lengths, UVs, winding, and how curves meet straights.
final class TrackMesherGameTests {
    private TrackMesherGameTests() {}

    // Meshing a whole path lays round(L / 0.75) ties.
    static void tieCount(GameTestHelper helper) {
        CurveFit.Curve curve = quarterTurn(Vec3d.ZERO);
        TrackMesher.Spec spec = TrackMesher.Spec.whole(curve.path());
        helper.assertValueEqual(spec.ties().count(), (int) Math.round(curve.path().length() / 0.75), Component.literal("ties"));
        TrackMesher.Mesh mesh = TrackMesher.mesh(spec, Vec3d.ZERO);
        helper.assertValueEqual(mesh.lightPoints().length, spec.ties().count(), Component.literal("a light point per tie"));
        helper.succeed();
    }

    // No rail chord is longer than 16 px plus its 0.3 px overlap at each end, every UV is inside its sprite, and every
    // quad winds counter-clockwise seen from the side its normal points to, so face culling keeps it.
    static void meshRules(GameTestHelper helper) {
        for (TrackMesher.Mesh mesh : new TrackMesher.Mesh[] {
                TrackMesher.mesh(TrackMesher.Spec.whole(quarterTurn(Vec3d.ZERO).path()), Vec3d.ZERO),
                TrackMesher.mesh(TrackMesher.Spec.whole(climb().path()), Vec3d.ZERO),
                TrackMesher.mesh(TrackRenderGeometry.diagonal(BlockPos.ZERO, TrackShape.DIAG_NE_SW), Vec3d.ZERO)}) {
            for (double chord : mesh.chords()) {
                helper.assertTrue(chord <= 16.6 + 1e-6, Component.literal("chord of " + chord + " px"));
            }
            float[] v = mesh.vertices();
            helper.assertValueEqual(v.length, mesh.quadCount() * 4 * TrackMesher.STRIDE, Component.literal("four vertices a quad"));
            for (int q = 0; q < mesh.quadCount(); q++) {
                int base = q * 4 * TrackMesher.STRIDE;
                for (int corner = 0; corner < 4; corner++) {
                    int i = base + corner * TrackMesher.STRIDE;
                    helper.assertTrue(v[i + 3] >= -1e-4 && v[i + 3] <= 16 + 1e-4 && v[i + 4] >= -1e-4 && v[i + 4] <= 16 + 1e-4,
                            Component.literal("UV " + v[i + 3] + ", " + v[i + 4] + " outside its sprite"));
                }
                Vec3d p0 = vertex(v, base), p1 = vertex(v, base + TrackMesher.STRIDE), p2 = vertex(v, base + 2 * TrackMesher.STRIDE);
                Vec3d e1 = p1.subtract(p0), e2 = p2.subtract(p0);
                Vec3d cross = new Vec3d(e1.y() * e2.z() - e1.z() * e2.y(), e1.z() * e2.x() - e1.x() * e2.z(), e1.x() * e2.y() - e1.y() * e2.x());
                Vec3d normal = new Vec3d(v[base + 5], v[base + 6], v[base + 7]);
                helper.assertTrue(cross.dot(normal) > 0, Component.literal("quad " + q + " winds the wrong way"));
            }
        }
        helper.succeed();
    }

    // A placed curve is meshed between its nodes' block edges, its rails starting where theirs end, and its first and
    // last ties one tie spacing (12 px) past the nodes' own nearest ties.
    static void joinsStraights(GameTestHelper helper) {
        for (int phase = 0; phase < 3; phase++) {
            // Shift the layout along Z so the start node shows each straight slice.
            BlockPos a = new BlockPos(0, 64, phase), b = new BlockPos(8, 64, phase + 8);
            CurveFit.Curve curve = (CurveFit.Curve) CurveFit.fit(TrackNodes.anchor(a), Dir8.SOUTH.unit(), TrackNodes.anchor(b), Dir8.EAST.unit(),
                    CurveFit.Limits.DEFAULT);
            TrackConnection connection = new TrackConnection(a, Dir8.SOUTH, b, Dir8.EAST, curve.bezier(), 0);
            TrackMesher.Spec spec = TrackRenderGeometry.connection(connection);
            near(helper, spec.start(), 0.5, 1e-9, "starts at the start node's block edge");
            near(helper, connection.length() - spec.end(), 0.5, 1e-9, "ends at the end node's block edge");
            near(helper, spec.railStart().distanceTo(TrackNodes.anchor(a).add(new Vec3d(0, 0, 0.5))), 0, 1e-9, "rails start at the block edge");
            near(helper, spec.railEnd().distanceTo(TrackNodes.anchor(b).add(new Vec3d(-0.5, 0, 0))), 0, 1e-9, "rails end at the block edge");
            // The start node's ties (model +Z is south): {10}, {6} or {2, 14} px into the block; the last before the
            // edge at 16 px is the largest.
            int lastTiePx = new int[] {10, 6, 14}[TrackShape.NORTH_SOUTH.phaseAt(a)];
            near(helper, spec.ties().first() - (lastTiePx / 16.0 - 0.5), 0.75, 1e-9, "first tie 12 px past the node's, phase " + phase);
            double spacing = (spec.ties().last() - spec.ties().first()) / (spec.ties().count() - 1);
            helper.assertTrue(spacing > 0.6 && spacing < 0.9, Component.literal("tie spacing " + spacing));
        }
        helper.succeed();
    }

    private static CurveFit.Curve quarterTurn(Vec3d from) {
        return (CurveFit.Curve) CurveFit.fit(from, Dir8.SOUTH.unit(), from.add(new Vec3d(12, 0, 12)), Dir8.EAST.unit(), CurveFit.Limits.DEFAULT);
    }

    private static CurveFit.Curve climb() {
        return (CurveFit.Curve) CurveFit.fit(Vec3d.ZERO, Dir8.SOUTH.unit(), new Vec3d(6, 3, 24), Dir8.SOUTH.unit(), CurveFit.Limits.DEFAULT);
    }

    private static Vec3d vertex(float[] v, int i) {
        return new Vec3d(v[i], v[i + 1], v[i + 2]);
    }

    private static void near(GameTestHelper helper, double actual, double expected, double tolerance, String what) {
        helper.assertTrue(Math.abs(actual - expected) <= tolerance, Component.literal(what + ": expected " + expected + ", got " + actual));
    }
}
