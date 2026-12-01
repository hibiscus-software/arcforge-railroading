/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.gametest;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Blocks;
import net.zagdrath.arcforge.railroading.registry.ModBlocks;
import net.zagdrath.arcforge.railroading.track.TrackConnection;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.TrackPlacement;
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

    // No rail chord is longer than 16 px, every UV is inside its sprite, and every quad winds counter-clockwise seen from
    // the side its normal points to, so face culling keeps it.
    static void meshRules(GameTestHelper helper) {
        for (TrackMesher.Mesh mesh : new TrackMesher.Mesh[] {
                TrackMesher.mesh(TrackMesher.Spec.whole(quarterTurn(Vec3d.ZERO).path()), Vec3d.ZERO),
                TrackMesher.mesh(TrackMesher.Spec.whole(climb().path()), Vec3d.ZERO),
                TrackMesher.mesh(TrackRenderGeometry.diagonal(BlockPos.ZERO, TrackShape.DIAG_NE_SW), Vec3d.ZERO)}) {
            for (double chord : mesh.chords()) {
                helper.assertTrue(chord <= 16 + 1e-6, Component.literal("chord of " + chord + " px"));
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
            near(helper, spec.start(), 0, 1e-9, "meshed from the curve's start");
            near(helper, connection.path().length() - spec.end(), 0, 1e-9, "to its end");
            near(helper, connection.bezier().derivative(0).normalize().distanceTo(Dir8.SOUTH.unit()), 0, 1e-9, "the curve leaves in line with the start node");
            near(helper, connection.bezier().derivative(1).normalize().distanceTo(Dir8.EAST.unit()), 0, 1e-9, "and arrives in line with the end node");
            near(helper, spec.railStart().distanceTo(TrackNodes.anchor(a).add(new Vec3d(0, 0, 0.5))), 0, 1e-9, "rails start at the block edge");
            near(helper, spec.railEnd().distanceTo(TrackNodes.anchor(b).add(new Vec3d(-0.5, 0, 0))), 0, 1e-9, "rails end at the block edge");
            // The start node's ties (model +Z is south): {10}, {6} or {2, 14} px into the block; the last before the
            // edge at 16 px is the largest.
            int lastTiePx = new int[] {10, 6, 14}[TrackShape.NORTH_SOUTH.phaseAt(a)];
            near(helper, spec.ties().first() - (lastTiePx / 16.0 - 1), 0.75, 1e-9, "first tie 12 px past the node's, phase " + phase);
            double spacing = (spec.ties().last() - spec.ties().first()) / (spec.ties().count() - 1);
            helper.assertTrue(spacing > 0.6 && spacing < 0.9, Component.literal("tie spacing " + spacing));
            railsMeetStraights(helper, spec);
        }
        helper.succeed();
    }

    // The curve's rails stop exactly at the block edges, not reaching into the straight rails (they'd overlap and
    // flicker), and end in the straight rail's own profile: every rail vertex is on the curve's side of each edge, and
    // the corners of both rails' profiles are there in the edge's plane.
    private static void railsMeetStraights(GameTestHelper helper, TrackMesher.Spec spec) {
        TrackMesher.Mesh mesh = TrackMesher.mesh(spec, Vec3d.ZERO);
        float[] v = mesh.vertices();
        Vec3d startDir = spec.startDir().normalize(), endDir = spec.endDir().normalize();
        List<Vec3d> rails = new ArrayList<>();
        for (int q = 0; q < mesh.quadCount(); q++) {
            TrackMesher.Texture texture = mesh.textures()[q];
            if (texture != TrackMesher.Texture.RAIL && texture != TrackMesher.Texture.RUNNING) {
                continue;
            }
            for (int corner = 0; corner < 4; corner++) {
                Vec3d p = vertex(v, (q * 4 + corner) * TrackMesher.STRIDE);
                rails.add(p);
                helper.assertTrue(p.subtract(spec.railStart()).dot(startDir) >= -1e-5, Component.literal("rail behind the start edge at " + p));
                helper.assertTrue(spec.railEnd().subtract(p).dot(endDir) >= -1e-5, Component.literal("rail past the end edge at " + p));
            }
        }
        for (Vec3d edge : new Vec3d[] {spec.railStart(), spec.railEnd()}) {
            Vec3d dir = edge == spec.railStart() ? startDir : endDir;
            Vec3d across = new Vec3d(dir.z(), 0, -dir.x());
            for (int side : new int[] {-1, 1}) {
                // The head's outer top corner: 17 + 2 px across, 5 - 2 px above the rail bottom.
                Vec3d corner = edge.add(across.scale(side * 19 / 16.0)).add(new Vec3d(0, 3 / 16.0, 0));
                Vec3d corner2 = edge.add(across.scale(side * 15 / 16.0)).add(new Vec3d(0, 3 / 16.0, 0));
                helper.assertTrue(rails.stream().anyMatch(p -> p.distanceTo(corner) < 1e-4) && rails.stream().anyMatch(p -> p.distanceTo(corner2) < 1e-4),
                        Component.literal("the rail head's corners at the edge " + edge + ", side " + side));
            }
        }
    }

    // Ties a filter leaves out have no ties or plates in the mesh, but still light the rails.
    static void tieFilter(GameTestHelper helper) {
        TrackMesher.Spec spec = TrackMesher.Spec.whole(quarterTurn(Vec3d.ZERO).path());
        TrackMesher.Mesh mesh = TrackMesher.mesh(spec, Vec3d.ZERO, k -> false);
        for (TrackMesher.Texture texture : mesh.textures()) {
            helper.assertTrue(texture != TrackMesher.Texture.TIE && texture != TrackMesher.Texture.PLATE, Component.literal("a tie part was meshed"));
        }
        helper.assertValueEqual(mesh.lightPoints().length, spec.ties().count(), Component.literal("a light point per tie"));
        helper.succeed();
    }

    // At a junction, the curve's ties over the straight line's blocks are the ones left out: its first, by the junction,
    // and not its last, out by the far node.
    static void junctionTies(GameTestHelper helper) {
        TrackConnection east = JunctionGameTests.layout(helper);
        boolean[] over = TrackRenderGeometry.tiesOverTrack(helper.getLevel(), TrackRenderGeometry.connection(east));
        helper.assertTrue(over[0], Component.literal("the first tie is over the straight line"));
        helper.assertFalse(over[over.length - 1], Component.literal("the last tie is clear of it"));
        helper.succeed();
    }

    // A turnout: the junction's east curve gives way to the straight line it leaves. Its running surface never lies on
    // the straight rails' heads (it grows out beside them as a blade), it has blade quads, and its tapered faces still
    // wind the right way.
    static void turnout(GameTestHelper helper) {
        TrackConnection east = JunctionGameTests.layout(helper);
        TrackMesher.Spec spec = TrackRenderGeometry.connection(east);
        TrackRenderGeometry.Surroundings around = TrackRenderGeometry.surroundings(helper.getLevel(), east, spec);
        helper.assertFalse(around.others().isEmpty(), Component.literal("the straight line's rails are there to give way to"));
        BlockPos node = helper.absolutePos(JunctionGameTests.NODE);
        // Meshed from the node's corner, as the renderer does: the game test is far from the world's origin, and the
        // mesh's floats couldn't hold positions there.
        Vec3d origin = TrackRenderGeometry.origin(node);
        TrackMesher.Mesh mesh = TrackMesher.mesh(spec, origin, k -> !around.hiddenTies()[k], around.others());
        double centre = node.getX() + 0.5, zFrom = node.getZ() + 1, zTo = node.getZ() + 9;
        float[] v = mesh.vertices();
        boolean blades = false;
        for (int q = 0; q < mesh.quadCount(); q++) {
            blades |= mesh.blades()[q];
            if (mesh.textures()[q] != TrackMesher.Texture.RUNNING) {
                continue;
            }
            for (int corner = 0; corner < 4; corner++) {
                Vec3d p = vertex(v, (q * 4 + corner) * TrackMesher.STRIDE).add(origin);
                if (p.z() < zFrom || p.z() > zTo) {
                    continue;
                }
                for (int side : new int[] {-1, 1}) {
                    double gap = Math.abs(p.x() - (centre + side * TrackMesher.GAUGE)) * 16;
                    // 2 px less the chords' tolerances: 0.2 px off the curve and 0.1 px off an even taper.
                    helper.assertTrue(gap >= 2 - 0.35, Component.literal("running surface " + gap + " px from a straight rail's middle at " + p));
                }
            }
        }
        helper.assertTrue(blades, Component.literal("blade quads"));
        assertWinding(helper, mesh);
        helper.succeed();
    }

    // Two curves leaving the same end: the later one (by curveOrder) leaves out its ties beside the earlier and gives way
    // to its rails; the earlier draws in full.
    static void curveOnCurve(GameTestHelper helper) {
        for (int x = 0; x <= 20; x++) {
            for (int z = 0; z <= 12; z++) {
                helper.setBlock(new BlockPos(x, 1, z), Blocks.STONE);
            }
        }
        BlockPos node = new BlockPos(8, 2, 0);
        helper.setBlock(node, ModBlocks.TRACK.get().stateFor(helper.getLevel(), helper.absolutePos(node),
                TrackShape.NORTH_SOUTH));
        TrackConnection near = build(helper, node, new BlockPos(16, 2, 8));
        TrackConnection far = build(helper, node, new BlockPos(20, 2, 12));
        boolean nearFirst = TrackRenderGeometry.curveOrder(near, far) < 0;
        TrackConnection earlier = nearFirst ? near : far, later = nearFirst ? far : near;
        TrackMesher.Spec laterSpec = TrackRenderGeometry.connection(later);
        TrackRenderGeometry.Surroundings laterAround = TrackRenderGeometry.surroundings(helper.getLevel(), later, laterSpec);
        helper.assertTrue(laterAround.hiddenTies()[0], Component.literal("the later curve's first tie is left out"));
        TrackMesher.Mesh laterMesh = TrackMesher.mesh(laterSpec, TrackRenderGeometry.origin(helper.absolutePos(node)), k -> !laterAround.hiddenTies()[k],
                laterAround.others());
        boolean blades = false;
        for (boolean blade : laterMesh.blades()) {
            blades |= blade;
        }
        helper.assertTrue(blades, Component.literal("the later curve has blades"));
        assertWinding(helper, laterMesh);
        TrackRenderGeometry.Surroundings earlierAround = TrackRenderGeometry.surroundings(helper.getLevel(), earlier, TrackRenderGeometry.connection(earlier));
        for (boolean hidden : earlierAround.hiddenTies()) {
            helper.assertFalse(hidden, Component.literal("the earlier curve keeps its ties"));
        }
        helper.succeed();
    }

    private static TrackConnection build(GameTestHelper helper, BlockPos start, BlockPos target) {
        var plan = TrackPlacement.plan(helper.getLevel(), helper.absolutePos(start), Dir8.SOUTH,
                helper.absolutePos(target), Dir8.EAST, CurveFit.Size.WIDE, CurveFit.Limits.DEFAULT, 1.0);
        helper.assertTrue(plan instanceof TrackPlacement.Build build && build.connection() != null,
                Component.literal("expected a curve, got " + plan));
        TrackPlacement.build(helper.getLevel(), null,
                (TrackPlacement.Build) plan);
        return ((TrackPlacement.Build) plan).connection();
    }

    // Every quad winds counter-clockwise seen from the side its normal points to (its first three corners show it).
    static void assertWinding(GameTestHelper helper, TrackMesher.Mesh mesh) {
        float[] v = mesh.vertices();
        for (int q = 0; q < mesh.quadCount(); q++) {
            int base = q * 4 * TrackMesher.STRIDE;
            Vec3d p0 = vertex(v, base), p1 = vertex(v, base + TrackMesher.STRIDE), p2 = vertex(v, base + 2 * TrackMesher.STRIDE);
            Vec3d e1 = p1.subtract(p0), e2 = p2.subtract(p0);
            Vec3d cross = new Vec3d(e1.y() * e2.z() - e1.z() * e2.y(), e1.z() * e2.x() - e1.x() * e2.z(), e1.x() * e2.y() - e1.y() * e2.x());
            Vec3d normal = new Vec3d(v[base + 5], v[base + 6], v[base + 7]);
            double area = cross.length();
            helper.assertTrue(area < 1e-9 || cross.dot(normal) > 0, Component.literal("quad " + q + " winds the wrong way"));
        }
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
