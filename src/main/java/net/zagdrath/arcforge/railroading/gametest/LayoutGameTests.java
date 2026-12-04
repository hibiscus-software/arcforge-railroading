/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.gametest;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.zagdrath.arcforge.railroading.registry.ModBlocks;
import net.zagdrath.arcforge.railroading.track.TrackBlock;
import net.zagdrath.arcforge.railroading.track.TrackBlockEntity;
import net.zagdrath.arcforge.railroading.track.TrackConnection;
import net.zagdrath.arcforge.railroading.track.TrackCrossings;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.TrackPlacement;
import net.zagdrath.arcforge.railroading.track.TrackShape;
import net.zagdrath.arcforge.railroading.track.TrackTurnouts;
import net.zagdrath.arcforge.railroading.track.client.DiamondMesher;
import net.zagdrath.arcforge.railroading.track.client.TrackMesher;
import net.zagdrath.arcforge.railroading.track.client.TrackRenderGeometry;
import net.zagdrath.arcforge.railroading.track.client.TurnoutMesher;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// Whole layouts built in the world (a turnout, a three-way, a crossover, scissors), meshed as the renderer would draw
// them (every curve's parts, every turnout piece by its owner, every crossing's diamond, the straight blocks left to their
// models), each mesh checked for its winding. With a trackdump directory in the test server's folder, each layout is
// written there too (quads and blocks), to be rendered and looked at.
final class LayoutGameTests {
    private LayoutGameTests() {}

    // A turnout: the line south from (6, 0), a curve off it to a parallel line 6 east.
    static void turnout(GameTestHelper helper) {
        ground(helper, 20, 22);
        node(helper, 6, 0, TrackShape.NORTH_SOUTH);
        build(helper, 6, 0, Dir8.SOUTH, 6, 22, Dir8.SOUTH);
        build(helper, 6, 0, Dir8.SOUTH, 12, 20, Dir8.SOUTH);
        check(helper, "lay_turnout");
    }

    // A three-way: the line south from (10, 0), curves off it to parallel lines 6 east and west.
    static void threeWay(GameTestHelper helper) {
        ground(helper, 20, 22);
        node(helper, 10, 0, TrackShape.NORTH_SOUTH);
        build(helper, 10, 0, Dir8.SOUTH, 10, 22, Dir8.SOUTH);
        build(helper, 10, 0, Dir8.SOUTH, 16, 20, Dir8.SOUTH);
        build(helper, 10, 0, Dir8.SOUTH, 4, 20, Dir8.SOUTH);
        check(helper, "lay_threeway");
    }

    // A crossover: lines at x 4 and x 8 running south, a curve from the first to the second.
    static void crossover(GameTestHelper helper) {
        ground(helper, 12, 22);
        for (int x : new int[] {4, 8}) {
            node(helper, x, 0, TrackShape.NORTH_SOUTH);
            build(helper, x, 0, Dir8.SOUTH, x, 21, Dir8.SOUTH);
        }
        build(helper, 4, 3, Dir8.SOUTH, 8, 17, Dir8.SOUTH);
        check(helper, "lay_crossover");
    }

    // A wide crossover: lines 6 apart, a long curve between them.
    static void crossoverWide(GameTestHelper helper) {
        ground(helper, 14, 24);
        for (int x : new int[] {3, 9}) {
            node(helper, x, 0, TrackShape.NORTH_SOUTH);
            build(helper, x, 0, Dir8.SOUTH, x, 24, Dir8.SOUTH);
        }
        build(helper, 3, 2, Dir8.SOUTH, 9, 22, Dir8.SOUTH);
        check(helper, "lay_crossover_wide");
    }

    // Scissors whose curves cross near 35 degrees, where a crossing's rails could be laid two different ways.
    static void scissorsLong(GameTestHelper helper) {
        ground(helper, 16, 34);
        for (int x : new int[] {4, 10}) {
            node(helper, x, 0, TrackShape.NORTH_SOUTH);
            build(helper, x, 0, Dir8.SOUTH, x, 34, Dir8.SOUTH);
        }
        build(helper, 4, 2, Dir8.SOUTH, 10, 32, Dir8.SOUTH);
        build(helper, 10, 2, Dir8.SOUTH, 4, 32, Dir8.SOUTH);
        check(helper, "lay_scissors_long");
    }

    // The same between lines 5 apart, where the diamond's side corners land on the lines' inner rails.
    static void scissorsFive(GameTestHelper helper) {
        ground(helper, 14, 34);
        for (int x : new int[] {4, 9}) {
            node(helper, x, 0, TrackShape.NORTH_SOUTH);
            build(helper, x, 0, Dir8.SOUTH, x, 34, Dir8.SOUTH);
        }
        build(helper, 4, 2, Dir8.SOUTH, 9, 32, Dir8.SOUTH);
        build(helper, 9, 2, Dir8.SOUTH, 4, 32, Dir8.SOUTH);
        check(helper, "lay_scissors_five");
    }

    // A curve across a diagonal line, and a second curve across the first.
    static void crossings(GameTestHelper helper) {
        ground(helper, 30, 30);
        node(helper, 4, 4, TrackShape.DIAG_NW_SE);
        build(helper, 4, 4, Dir8.SOUTH_EAST, 22, 22, Dir8.SOUTH_EAST);
        node(helper, 2, 16, TrackShape.EAST_WEST);
        build(helper, 2, 16, Dir8.EAST, 6, 16, Dir8.EAST);
        build(helper, 6, 16, Dir8.EAST, 24, 8, Dir8.EAST);
        node(helper, 16, 1, TrackShape.NORTH_SOUTH);
        build(helper, 16, 1, Dir8.SOUTH, 16, 3, Dir8.SOUTH);
        build(helper, 16, 3, Dir8.SOUTH, 26, 20, Dir8.SOUTH);
        check(helper, "lay_crossings");
    }

    // Scissors between lines 8 apart on sharp curves: its turnouts' frogs are near 35 degrees.
    static void scissorsSharp(GameTestHelper helper) {
        ground(helper, 16, 22);
        for (int x : new int[] {3, 11}) {
            node(helper, x, 0, TrackShape.NORTH_SOUTH);
            build(helper, x, 0, Dir8.SOUTH, x, 22, Dir8.SOUTH);
        }
        build(helper, 3, 2, Dir8.SOUTH, 11, 18, Dir8.SOUTH);
        build(helper, 11, 2, Dir8.SOUTH, 3, 18, Dir8.SOUTH);
        check(helper, "lay_scissors_sharp");
    }

    // Two curves joined end to end at a node, and a line across them right beside the node; and a curve across the same.
    static void crossingAtJoin(GameTestHelper helper) {
        ground(helper, 30, 30);
        node(helper, 2, 14, TrackShape.EAST_WEST);
        build(helper, 2, 14, Dir8.EAST, 14, 12, Dir8.EAST);
        build(helper, 14, 12, Dir8.EAST, 26, 14, Dir8.EAST);
        node(helper, 16, 2, TrackShape.NORTH_SOUTH);
        build(helper, 16, 2, Dir8.SOUTH, 16, 4, Dir8.SOUTH);
        build(helper, 16, 4, Dir8.SOUTH, 14, 24, Dir8.SOUTH);
        check(helper, "lay_cross_join");
    }

    // A wye between two lines: a middle line from the south splits two ways, each leg joining a line either side. (Each
    // leg shifts 7 across over 15 along; over 13 it would turn tighter than radius 6 part way round.)
    static void wyeJoin(GameTestHelper helper) {
        ground(helper, 18, 26);
        for (int x : new int[] {2, 16}) {
            node(helper, x, 0, TrackShape.NORTH_SOUTH);
            build(helper, x, 0, Dir8.SOUTH, x, 26, Dir8.SOUTH);
        }
        node(helper, 9, 16, TrackShape.NORTH_SOUTH);
        build(helper, 9, 16, Dir8.SOUTH, 9, 26, Dir8.SOUTH);
        build(helper, 9, 16, Dir8.NORTH, 2, 1, Dir8.NORTH);
        build(helper, 9, 16, Dir8.NORTH, 16, 1, Dir8.NORTH);
        check(helper, "lay_wye");
    }

    // Scissors: lines at x 4 and x 4 + gap, curves each way between them.
    static void scissors(GameTestHelper helper) {
        ground(helper, 14, 22);
        for (int x : new int[] {4, 9}) {
            node(helper, x, 0, TrackShape.NORTH_SOUTH);
            build(helper, x, 0, Dir8.SOUTH, x, 21, Dir8.SOUTH);
        }
        build(helper, 4, 3, Dir8.SOUTH, 9, 18, Dir8.SOUTH);
        build(helper, 9, 3, Dir8.SOUTH, 4, 18, Dir8.SOUTH);
        check(helper, "lay_scissors");
    }

    private static void ground(GameTestHelper helper, int w, int d) {
        for (int x = 0; x <= w; x++) {
            for (int z = 0; z <= d; z++) {
                helper.setBlock(new BlockPos(x, 1, z), Blocks.STONE);
            }
        }
    }

    private static void node(GameTestHelper helper, int x, int z, TrackShape shape) {
        BlockPos pos = new BlockPos(x, 2, z);
        helper.setBlock(pos, ModBlocks.TRACK.get().stateFor(helper.getLevel(), helper.absolutePos(pos), shape));
    }

    private static void build(GameTestHelper helper, int x0, int z0, Dir8 from, int x1, int z1, Dir8 arriving) {
        TrackPlacement.Plan plan = TrackPlacement.plan(helper.getLevel(), helper.absolutePos(new BlockPos(x0, 2, z0)), from,
                helper.absolutePos(new BlockPos(x1, 2, z1)), arriving, CurveFit.Size.WIDE, CurveFit.Limits.DEFAULT, 1.0);
        helper.assertTrue(plan instanceof TrackPlacement.Build, Component.literal("expected a build, got " + plan));
        TrackPlacement.build(helper.getLevel(), null, (TrackPlacement.Build) plan);
    }

    // Meshes the layout as the renderer would, checks each mesh, and dumps it when asked to.
    private static void check(GameTestHelper helper, String name) {
        ServerLevel level = helper.getLevel();
        BlockPos base = helper.absolutePos(BlockPos.ZERO);
        Vec3d origin = TrackRenderGeometry.origin(base);
        List<TrackMesher.Mesh> meshes = new ArrayList<>();
        List<String> blocks = new ArrayList<>();
        Set<TrackConnection> done = new HashSet<>();
        for (BlockPos rel : BlockPos.betweenClosed(BlockPos.ZERO.offset(-2, 2, -2), new BlockPos(24, 2, 24))) {
            BlockPos pos = helper.absolutePos(rel);
            BlockState state = level.getBlockState(pos);
            if (!(state.getBlock() instanceof TrackBlock)) {
                continue;
            }
            TrackShape shape = state.getValue(TrackBlock.SHAPE);
            if (TrackNodes.nodeAt(level, pos) instanceof TrackBlockEntity node) {
                for (TrackConnection connection : node.connections()) {
                    if (!done.add(connection)) {
                        continue;
                    }
                    TrackRenderGeometry.CurveParts parts = TrackRenderGeometry.parts(level, connection);
                    for (int k = 0; k < parts.segments.size(); k++) {
                        boolean[] hidden = parts.surroundings.get(k).hiddenTies();
                        meshes.add(TrackMesher.mesh(parts.segments.get(k), origin, t -> !hidden[t], parts.surroundings.get(k).others()));
                    }
                    for (TrackCrossings.Crossing crossing : parts.crossings) {
                        meshes.add(TurnoutMesher.mesh(TrackRenderGeometry.crossing(crossing), origin));
                    }
                    for (TrackRenderGeometry.CurveCross cross : parts.curveCrossings) {
                        meshes.add(TurnoutMesher.mesh(TrackRenderGeometry.curveCrossing(cross), origin));
                    }
                }
                for (Dir8 dir : new Dir8[] {shape.positive(), shape.positive().opposite()}) {
                    TrackTurnouts.Turnout turnout = node.hasConnections() ? TrackTurnouts.at(level, pos, dir) : null;
                    TrackRenderGeometry.Complex complex = turnout == null ? null : TrackRenderGeometry.complex(level, turnout);
                    if (turnout != null && Files.isDirectory(Path.of("trackdump"))) {
                        System.out.println("DUMP " + name + " " + pos.subtract(base) + " " + dir + " len " + turnout.length() + " blocks " + turnout.blocks()
                                + " complex " + complex.turnouts().size() + " tracks " + complex.spec().tracks().size());
                    }
                    if (complex != null && complex.owner().node().equals(pos) && complex.owner().dir() == dir) {
                        if (Files.isDirectory(Path.of("trackdump"))) {
                            TurnoutMesher.mesh(complex.spec(), origin);
                        }
                        long t0 = System.nanoTime();
                        meshes.add(TurnoutMesher.mesh(complex.spec(), origin));
                        if (Files.isDirectory(Path.of("trackdump"))) {
                            System.out.println("DUMPTIME " + name + " " + (System.nanoTime() - t0) / 1e6 + " ms");
                        }
                    }
                }
            }
            TrackShape cross = state.getValue(TrackBlock.CROSS).shape();
            if (cross != null) {
                meshes.add(DiamondMesher.mesh(new DiamondMesher.Spec(pos, shape, cross, 1, 1, 1, 1), origin));
            }
            if (!state.getValue(TrackBlock.TURNOUT)) {
                if (shape.isDiagonal()) {
                    meshes.add(TrackMesher.mesh(TrackRenderGeometry.diagonal(pos, shape), origin));
                } else {
                    String model = "track_straight_" + shape.phaseAt(pos) + (state.getValue(TrackBlock.TIES) ? "" : "_rails");
                    blocks.add(rel.getX() + " 64 " + rel.getZ() + " " + shape.name() + " " + model);
                }
            }
        }
        Path dir = Path.of("trackdump");
        if (Files.isDirectory(dir)) {
            try (PrintWriter quads = new PrintWriter(Files.newBufferedWriter(dir.resolve(name + ".quads")));
                    PrintWriter out = new PrintWriter(Files.newBufferedWriter(dir.resolve(name + ".blocks")))) {
                for (TrackMesher.Mesh mesh : meshes) {
                    float[] v = mesh.vertices();
                    for (int q = 0; q < mesh.quadCount(); q++) {
                        int b = q * 4 * TrackMesher.STRIDE;
                        StringBuilder sb = new StringBuilder(mesh.textures()[q].name());
                        sb.append(' ').append(v[b + 5]).append(' ').append(v[b + 6]).append(' ').append(v[b + 7]);
                        for (int k = 0; k < 4; k++) {
                            int i = b + k * TrackMesher.STRIDE;
                            sb.append(' ').append(v[i]).append(' ').append(v[i + 1] + 62).append(' ').append(v[i + 2]).append(' ').append(v[i + 3])
                                    .append(' ').append(v[i + 4]);
                        }
                        quads.println(sb);
                    }
                }
                blocks.forEach(out::println);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }
        for (TrackMesher.Mesh mesh : meshes) {
            TrackMesherGameTests.assertWinding(helper, mesh);
        }
        helper.succeed();
    }
}
