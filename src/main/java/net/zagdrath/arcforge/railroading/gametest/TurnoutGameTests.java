/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.gametest;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.zagdrath.arcforge.railroading.registry.ModBlocks;
import net.zagdrath.arcforge.railroading.track.NodeEnd;
import net.zagdrath.arcforge.railroading.track.TrackBlock;
import net.zagdrath.arcforge.railroading.track.TrackBlockEntity;
import net.zagdrath.arcforge.railroading.track.TrackBreaking;
import net.zagdrath.arcforge.railroading.track.SwitchStandBlockEntity;
import net.zagdrath.arcforge.railroading.track.SwitchStands;
import net.zagdrath.arcforge.railroading.track.TrackConnection;
import net.zagdrath.arcforge.railroading.track.TrackCrossings;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.TrackPlacement;
import net.zagdrath.arcforge.railroading.track.TrackShape;
import net.zagdrath.arcforge.railroading.track.TrackTurnouts;
import net.zagdrath.arcforge.railroading.track.client.TrackMesher;
import net.zagdrath.arcforge.railroading.track.client.TrackRenderGeometry;
import net.zagdrath.arcforge.railroading.track.client.SwitchStandMesher;
import net.zagdrath.arcforge.railroading.track.client.TurnoutMesher;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.StraightPath;
import net.zagdrath.arcforge.railroading.track.geom.TrackPath;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;
import net.zagdrath.arcforge.railroading.track.graph.TrackGraph;
import net.zagdrath.arcforge.railroading.track.graph.TrackGraphs;

// Turnouts. The layout is a north-south node at (8, 2, 0) with a straight line south to (8, 2, 10) and a curve leaving
// it the same way, turning east to (16, 2, 8).
final class TurnoutGameTests {
    private static final BlockPos NODE = new BlockPos(8, 2, 0);

    private TurnoutGameTests() {}

    // The node's south end is a turnout of the line and the curve; the straight blocks it covers draw nothing themselves,
    // the ones past it do; the curve starts where it ends; and its piece has blades and winds the right way.
    static void straightAndCurve(GameTestHelper helper) {
        TrackConnection curve = layout(helper, true);
        ServerLevel level = helper.getLevel();
        TrackTurnouts.Turnout turnout = TrackTurnouts.at(level, helper.absolutePos(NODE), Dir8.SOUTH);
        helper.assertTrue(turnout != null, Component.literal("a turnout"));
        helper.assertTrue(turnout.left().straight() != turnout.right().straight(), Component.literal("one straight route and one curve"));
        helper.assertTrue(turnout.blocks() > 0 && turnout.blocks() < 10, Component.literal("covers some of the line, got " + turnout.blocks()));
        for (int z = 1; z <= 10; z++) {
            boolean covered = helper.getBlockState(new BlockPos(8, 2, z)).getValue(TrackBlock.TURNOUT);
            helper.assertValueEqual(covered, z <= turnout.blocks(), Component.literal("turnout at z " + z));
        }
        helper.assertFalse(helper.getBlockState(NODE).getValue(TrackBlock.TURNOUT), Component.literal("the node draws itself"));
        TrackMesher.Spec spec = TrackRenderGeometry.connection(level, curve);
        helper.assertTrue(spec != null && Math.abs(spec.start() - turnout.length()) < 1e-9, Component.literal("the curve starts where the turnout ends"));
        // Meshed from the node's corner, as the renderer does (the test is far from the world's origin).
        TrackMesher.Mesh mesh = TurnoutMesher.mesh(TrackRenderGeometry.turnout(turnout), TrackRenderGeometry.origin(helper.absolutePos(NODE)));
        boolean blades = false;
        for (boolean blade : mesh.blades()) {
            blades |= blade;
        }
        helper.assertTrue(blades, Component.literal("blades"));
        helper.assertTrue(mesh.chords().length > 4, Component.literal("rails"));
        TrackMesherGameTests.assertWinding(helper, mesh);

        // Without the curve it's plain track again.
        TrackBreaking.remove(level, curve, false);
        for (int z = 1; z <= 10; z++) {
            helper.assertFalse(helper.getBlockState(new BlockPos(8, 2, z)).getValue(TrackBlock.TURNOUT), Component.literal("no turnout at z " + z));
        }
        helper.succeed();
    }

    // The switch: set for the straight line to start with; clicking a block the turnout covers sets it for the curve,
    // which the turnout, the track graph and the saved node all agree on; clicking the node flips it back.
    static void switchFlips(GameTestHelper helper) {
        TrackConnection curve = layout(helper, true);
        ServerLevel level = helper.getLevel();
        BlockPos node = helper.absolutePos(NODE);
        helper.assertTrue(TrackTurnouts.at(level, node, Dir8.SOUTH).set().straight(), Component.literal("set straight to start with"));
        BlockPos covered = helper.absolutePos(new BlockPos(8, 2, 1));
        String set = TrackTurnouts.flip(level, covered, TrackNodes.anchor(covered));
        helper.assertTrue("left".equals(set) || "right".equals(set), Component.literal("set for the curve's side, got " + set));
        helper.assertValueEqual(TrackTurnouts.at(level, node, Dir8.SOUTH).set().curve(), curve, Component.literal("the turnout is set for the curve"));
        TrackGraphs.flush(level);
        TrackGraph.Route route = TrackGraph.get(level).route(node, Dir8.SOUTH);
        helper.assertTrue(route != null && route.far().equals(curve.other(node)), Component.literal("the graph's switch takes the curve"));
        TrackBlockEntity entity = helper.getBlockEntity(NODE, TrackBlockEntity.class);
        CompoundTag tag = entity.saveWithFullMetadata(level.registryAccess());
        BlockEntity loaded = BlockEntity.loadStatic(node, level.getBlockState(node), tag, level.registryAccess());
        helper.assertValueEqual(((TrackBlockEntity) loaded).switchAt(NodeEnd.FRONT), TrackBlockEntity.SwitchSet.of(curve, node),
                Component.literal("saved"));
        helper.assertValueEqual(TrackTurnouts.flip(level, node, TrackNodes.anchor(node).add(new Vec3d(0, 0, 0.3))), "straight",
                Component.literal("clicking the node's south half flips it back"));
        helper.succeed();
    }

    // The ghost's view: before the curve is built, counting it in gives the turnout it will make.
    static void planned(GameTestHelper helper) {
        for (int x = 0; x <= 16; x++) {
            for (int z = 0; z <= 10; z++) {
                helper.setBlock(new BlockPos(x, 1, z), Blocks.STONE);
            }
        }
        helper.setBlock(NODE, ModBlocks.TRACK.get().stateFor(helper.getLevel(), helper.absolutePos(NODE), TrackShape.NORTH_SOUTH));
        build(helper, NODE, new BlockPos(8, 2, 10), Dir8.SOUTH);
        TrackPlacement.Plan plan = TrackPlacement.plan(helper.getLevel(), helper.absolutePos(NODE), Dir8.SOUTH, helper.absolutePos(new BlockPos(16, 2, 8)),
                Dir8.EAST, CurveFit.Size.WIDE, CurveFit.Limits.DEFAULT, 1.0);
        TrackConnection curve = ((TrackPlacement.Build) plan).connection();
        helper.assertTrue(TrackTurnouts.at(helper.getLevel(), helper.absolutePos(NODE), Dir8.SOUTH) == null, Component.literal("no turnout yet"));
        TrackTurnouts.Turnout turnout = TrackTurnouts.at(helper.getLevel(), helper.absolutePos(NODE), Dir8.SOUTH, curve);
        helper.assertTrue(turnout != null && (curve.equals(turnout.left().curve()) || curve.equals(turnout.right().curve())),
                Component.literal("the planned curve makes a turnout"));
        helper.succeed();
    }

    // Three ways: the junction layout (the line, and curves east and west) is one turnout, the line in the middle; its
    // switch starts set straight on and steps through the routes in turn; its piece winds the right way.
    static void threeWay(GameTestHelper helper) {
        JunctionGameTests.layout(helper);
        ServerLevel level = helper.getLevel();
        BlockPos node = helper.absolutePos(JunctionGameTests.NODE);
        TrackTurnouts.Turnout turnout = TrackTurnouts.at(level, node, Dir8.SOUTH);
        helper.assertTrue(turnout != null && turnout.routes().size() == 3, Component.literal("a three-way turnout"));
        helper.assertTrue(turnout.routes().get(1).straight(), Component.literal("the line in the middle"));
        helper.assertTrue(turnout.set().straight(), Component.literal("set straight on to start with"));
        List<String> order = new ArrayList<>();
        for (int k = 0; k < 3; k++) {
            order.add(TrackTurnouts.flip(level, node, TrackNodes.anchor(node).add(new Vec3d(0, 0, 0.3))));
        }
        helper.assertValueEqual(order, List.of("left", "right", "straight"), Component.literal("flips in turn"));
        TrackMesher.Mesh mesh = TurnoutMesher.mesh(TrackRenderGeometry.turnout(TrackTurnouts.at(level, node, Dir8.SOUTH)),
                TrackRenderGeometry.origin(node));
        helper.assertTrue(mesh.quadCount() > 0, Component.literal("meshed"));
        TrackMesherGameTests.assertWinding(helper, mesh);
        helper.succeed();
    }

    // Two curves leaving an end with no straight line on: a wye, with no straight blocks to cover.
    static void wye(GameTestHelper helper) {
        layout(helper, false);
        ServerLevel level = helper.getLevel();
        build(helper, NODE, new BlockPos(0, 2, 8), Dir8.WEST);
        TrackTurnouts.Turnout turnout = TrackTurnouts.at(level, helper.absolutePos(NODE), Dir8.SOUTH);
        helper.assertTrue(turnout != null && turnout.left().curve() != null && turnout.right().curve() != null, Component.literal("a wye"));
        helper.assertValueEqual(turnout.blocks(), 0, Component.literal("no blocks covered"));
        TrackMesher.Mesh mesh = TurnoutMesher.mesh(TrackRenderGeometry.turnout(turnout), TrackRenderGeometry.origin(helper.absolutePos(NODE)));
        helper.assertTrue(mesh.quadCount() > 0, Component.literal("meshed"));
        TrackMesherGameTests.assertWinding(helper, mesh);
        helper.succeed();
    }

    // A scissors crossover: lines at x 2 and x 6 running south from z 2, and curves from each one's node at z 2 to the
    // other line at z 16, crossing in the middle. Its four turnouts are one piece, drawn by the first of them, and the
    // curves draw nothing themselves.
    static void scissors(GameTestHelper helper) {
        for (int x = 0; x <= 8; x++) {
            for (int z = 0; z <= 18; z++) {
                helper.setBlock(new BlockPos(x, 1, z), Blocks.STONE);
            }
        }
        for (int x : new int[] {2, 6}) {
            BlockPos node = new BlockPos(x, 2, 2);
            helper.setBlock(node, ModBlocks.TRACK.get().stateFor(helper.getLevel(), helper.absolutePos(node), TrackShape.NORTH_SOUTH));
            build(helper, node, new BlockPos(x, 2, 18), Dir8.SOUTH);
        }
        TrackConnection first = build(helper, new BlockPos(2, 2, 2), new BlockPos(6, 2, 16), Dir8.SOUTH);
        TrackConnection second = build(helper, new BlockPos(6, 2, 2), new BlockPos(2, 2, 16), Dir8.SOUTH);
        ServerLevel level = helper.getLevel();
        TrackTurnouts.Turnout turnout = TrackTurnouts.at(level, helper.absolutePos(new BlockPos(2, 2, 2)), Dir8.SOUTH);
        helper.assertTrue(turnout != null, Component.literal("a turnout"));
        TrackRenderGeometry.Complex complex = TrackRenderGeometry.complex(level, turnout);
        helper.assertValueEqual(complex.turnouts().size(), 4, Component.literal("the scissors' turnouts as one piece"));
        for (TrackTurnouts.Turnout other : complex.turnouts()) {
            helper.assertValueEqual(TrackRenderGeometry.complex(level, other).owner(), complex.owner(), Component.literal("one owner"));
        }
        helper.assertTrue(TrackRenderGeometry.connection(level, first) == null && TrackRenderGeometry.connection(level, second) == null,
                Component.literal("the piece draws the curves"));
        TrackMesher.Mesh mesh = TurnoutMesher.mesh(complex.spec(), TrackRenderGeometry.origin(complex.owner().node()));
        helper.assertTrue(mesh.quadCount() > 0, Component.literal("meshed"));
        TrackMesherGameTests.assertWinding(helper, mesh);
        helper.succeed();
    }

    // A curve built across a line makes a level crossing: the line's blocks in it are given to the curve, which draws them
    // with itself as one piece, the rest of it in segments either side; broken, the line draws itself again.
    static void curveCrossing(GameTestHelper helper) {
        for (int x = 0; x <= 14; x++) {
            for (int z = 0; z <= 16; z++) {
                helper.setBlock(new BlockPos(x, 1, z), Blocks.STONE);
            }
        }
        BlockPos line = new BlockPos(6, 2, 0);
        helper.setBlock(line, ModBlocks.TRACK.get().stateFor(helper.getLevel(), helper.absolutePos(line), TrackShape.NORTH_SOUTH));
        build(helper, line, new BlockPos(6, 2, 16), Dir8.SOUTH);
        BlockPos start = new BlockPos(0, 2, 2);
        helper.setBlock(start, ModBlocks.TRACK.get().stateFor(helper.getLevel(), helper.absolutePos(start), TrackShape.EAST_WEST));
        TrackPlacement.Plan plan = TrackPlacement.plan(helper.getLevel(), helper.absolutePos(start), Dir8.EAST, helper.absolutePos(new BlockPos(12, 2, 14)),
                Dir8.SOUTH, CurveFit.Size.WIDE, CurveFit.Limits.DEFAULT, 1.0);
        helper.assertTrue(plan instanceof TrackPlacement.Build, Component.literal("expected a build, got " + plan));
        TrackPlacement.build(helper.getLevel(), null, (TrackPlacement.Build) plan);
        TrackConnection curve = ((TrackPlacement.Build) plan).connection();
        ServerLevel level = helper.getLevel();
        List<TrackCrossings.Crossing> crossings = TrackCrossings.of(level, curve);
        helper.assertValueEqual(crossings.size(), 1, Component.literal("one crossing"));
        TrackCrossings.Crossing crossing = crossings.getFirst();
        helper.assertValueEqual(crossing.lines().getFirst().line(), TrackShape.NORTH_SOUTH, Component.literal("of the line"));
        for (BlockPos pos : crossing.lines().getFirst().blocks()) {
            helper.assertTrue(level.getBlockState(pos).getValue(TrackBlock.TURNOUT), Component.literal("given to the crossing: " + pos));
        }
        TrackRenderGeometry.CurveParts parts = TrackRenderGeometry.parts(level, curve);
        helper.assertValueEqual(parts.crossings.size(), 1, Component.literal("the curve draws the crossing"));
        helper.assertValueEqual(parts.segments.size(), 2, Component.literal("and itself either side"));
        TrackMesher.Mesh mesh = TurnoutMesher.mesh(TrackRenderGeometry.crossing(crossing), TrackRenderGeometry.origin(curve.primary()));
        helper.assertTrue(mesh.quadCount() > 0, Component.literal("meshed"));
        TrackMesherGameTests.assertWinding(helper, mesh);
        TrackBreaking.remove(level, curve, false);
        for (BlockPos pos : crossing.lines().getFirst().blocks()) {
            helper.assertFalse(level.getBlockState(pos).getValue(TrackBlock.TURNOUT), Component.literal("the line's own again: " + pos));
        }
        helper.succeed();
    }

    // A switch stand: it goes beside the points, in line with them and 2 to 4 blocks out, and nowhere else; placed, the
    // turnout knows it, its piece gains the rods out to it, it throws the switch, and broken the turnout forgets it.
    static void switchStand(GameTestHelper helper) {
        layout(helper, true);
        ServerLevel level = helper.getLevel();
        BlockPos node = helper.absolutePos(NODE);
        TrackTurnouts.Turnout turnout = TrackTurnouts.at(level, node, Dir8.SOUTH);
        TurnoutMesher.StandPlace place = TrackRenderGeometry.standPlace(turnout);
        helper.assertTrue(place != null, Component.literal("a place for a stand"));
        // On the left of the points as they leave (the curve goes off to the right), 3 blocks out.
        BlockPos stand = BlockPos.containing(place.rod().x() - 3 * place.across().x(), node.getY(), place.rod().z() - 3 * place.across().z());
        helper.assertFalse(Double.isNaN(SwitchStands.out(level, turnout, stand)), Component.literal("in line, 3 out: allowed"));
        BlockPos near = BlockPos.containing(place.rod().x() - 1 * place.across().x(), node.getY(), place.rod().z() - 1 * place.across().z());
        helper.assertTrue(Double.isNaN(SwitchStands.out(level, turnout, near)), Component.literal("1 out: on the ties"));
        helper.assertTrue(Double.isNaN(SwitchStands.out(level, turnout, stand.offset(0, 0, 3))), Component.literal("3 along: not in line"));

        level.setBlockAndUpdate(stand, ModBlocks.SWITCH_STAND.get().defaultBlockState());
        ((SwitchStandBlockEntity) level.getBlockEntity(stand)).throwing(node, Dir8.SOUTH, -1);
        TrackBlockEntity entity = helper.getBlockEntity(NODE, TrackBlockEntity.class);
        entity.setStand(NodeEnd.FRONT.equals(entity.endFacing(Dir8.SOUTH)) ? NodeEnd.FRONT : NodeEnd.BACK, stand);
        turnout = TrackTurnouts.at(level, node, Dir8.SOUTH);
        helper.assertValueEqual(turnout.stand(), stand, Component.literal("the turnout knows its stand"));
        TrackMesher.Mesh mesh = TurnoutMesher.mesh(TrackRenderGeometry.turnout(turnout), TrackRenderGeometry.origin(node));
        boolean rods = false;
        for (TrackMesher.Texture texture : mesh.textures()) {
            rods |= texture == TrackMesher.Texture.STEEL;
        }
        helper.assertTrue(rods, Component.literal("rods out to the stand"));
        TrackMesherGameTests.assertWinding(helper, mesh);
        TrackMesher.Mesh standMesh = SwitchStandMesher.mesh(place.rod().add(place.across().scale(-3)), place.forward(), place.across().scale(-1), 0.5,
                TrackRenderGeometry.origin(stand));
        TrackMesherGameTests.assertWinding(helper, standMesh);

        int before = turnout.setIndex();
        helper.assertTrue(TrackTurnouts.flip(level, turnout) != null, Component.literal("thrown"));
        helper.assertTrue(TrackTurnouts.at(level, node, Dir8.SOUTH).setIndex() != before, Component.literal("set the other way"));
        level.removeBlock(stand, false);
        helper.assertTrue(TrackTurnouts.at(level, node, Dir8.SOUTH).stand() == null, Component.literal("broken, forgotten"));
        helper.succeed();
    }

    // Stands at a scissors crossover between lines 6 apart, whose four turnouts are drawn as one piece: each keeps its
    // own two head ties, reaching out to its stand, and its own rods, on the line the stand itself stands on. (The
    // piece's timbers in a row under both lines are one long timber, its middle between the lines, 3 blocks from each.)
    static void switchStandJoined(GameTestHelper helper) {
        for (int x = 0; x <= 12; x++) {
            for (int z = 0; z <= 20; z++) {
                helper.setBlock(new BlockPos(x, 1, z), Blocks.STONE);
            }
        }
        for (int x : new int[] {3, 9}) {
            BlockPos node = new BlockPos(x, 2, 2);
            helper.setBlock(node, ModBlocks.TRACK.get().stateFor(helper.getLevel(), helper.absolutePos(node), TrackShape.NORTH_SOUTH));
            build(helper, node, new BlockPos(x, 2, 20), Dir8.SOUTH);
        }
        build(helper, new BlockPos(3, 2, 2), new BlockPos(9, 2, 18), Dir8.SOUTH);
        build(helper, new BlockPos(9, 2, 2), new BlockPos(3, 2, 18), Dir8.SOUTH);
        ServerLevel level = helper.getLevel();
        TrackTurnouts.Turnout first = TrackTurnouts.at(level, helper.absolutePos(new BlockPos(3, 2, 2)), Dir8.SOUTH);
        helper.assertTrue(first != null, Component.literal("a turnout"));
        TrackRenderGeometry.Complex bare = TrackRenderGeometry.complex(level, first);
        helper.assertValueEqual(bare.turnouts().size(), 4, Component.literal("the scissors' turnouts as one piece"));
        int steelBare = count(TurnoutMesher.mesh(bare.spec(), TrackRenderGeometry.origin(bare.owner().node())), TrackMesher.Texture.STEEL);
        double middle = helper.absolutePos(new BlockPos(6, 2, 0)).getX() + 0.5;
        int steelAlone = 0;
        for (TrackTurnouts.Turnout turnout : bare.turnouts()) {
            TurnoutMesher.StandPlace place = TrackRenderGeometry.standPlace(turnout);
            helper.assertTrue(place != null, Component.literal("a place for a stand at " + turnout.node()));
            // 3 blocks out, on the side away from the other line.
            double side = (place.rod().x() - middle) * place.across().x() > 0 ? 3 : -3;
            BlockPos stand = BlockPos.containing(place.rod().x() + side * place.across().x(), turnout.node().getY(), place.rod().z() + side * place.across().z());
            helper.assertFalse(Double.isNaN(SwitchStands.out(level, turnout, stand)), Component.literal("a stand may go at " + stand));
            int without = count(TurnoutMesher.mesh(TrackRenderGeometry.turnout(turnout), TrackRenderGeometry.origin(turnout.node())), TrackMesher.Texture.STEEL);
            level.setBlockAndUpdate(stand, ModBlocks.SWITCH_STAND.get().defaultBlockState());
            ((SwitchStandBlockEntity) level.getBlockEntity(stand)).throwing(turnout.node(), turnout.dir(), side > 0 ? 1 : -1);
            TrackBlockEntity entity = (TrackBlockEntity) level.getBlockEntity(turnout.node());
            entity.setStand(entity.endFacing(turnout.dir()), stand);
            TrackTurnouts.Turnout stood = TrackTurnouts.at(level, turnout.node(), turnout.dir());
            steelAlone += count(TurnoutMesher.mesh(TrackRenderGeometry.turnout(stood), TrackRenderGeometry.origin(turnout.node())), TrackMesher.Texture.STEEL) - without;
        }
        helper.assertTrue(steelAlone > 0, Component.literal("a turnout on its own has rods out to its stand"));

        TrackRenderGeometry.Complex complex = TrackRenderGeometry.complex(level, TrackTurnouts.at(level, first.node(), first.dir()));
        TurnoutMesher.Spec spec = complex.spec();
        for (int t = 0; t < complex.turnouts().size(); t++) {
            TrackTurnouts.Turnout turnout = complex.turnouts().get(t);
            helper.assertTrue(turnout.stand() != null, Component.literal("the turnout at " + turnout.node() + " knows its stand"));
            TurnoutMesher.StandPlace own = TrackRenderGeometry.standPlace(turnout), joined = TurnoutMesher.headTies(spec, t);
            helper.assertTrue(joined != null, Component.literal("head ties in the piece for the turnout at " + turnout.node()));
            helper.assertTrue(joined.rod().distanceTo(own.rod()) < 1e-6, Component.literal("the rod's line is the turnout's own: " + joined.rod()
                    + ", not " + own.rod()));
            TurnoutMesher.Spec alone = TrackRenderGeometry.turnout(turnout);
            for (int k = 0; k < 2; k++) {
                Vec3d mine = alone.timbers().get(own.ties()[k]).at(), laid = spec.timbers().get(joined.ties()[k]).at();
                helper.assertTrue(Math.abs(laid.subtract(mine).dot(own.forward())) < 0.05, Component.literal("head tie " + k + " of the turnout at "
                        + turnout.node() + " is in its own row: " + laid + ", not " + mine));
            }
        }
        TrackMesher.Mesh mesh = TurnoutMesher.mesh(spec, TrackRenderGeometry.origin(complex.owner().node()));
        helper.assertValueEqual(count(mesh, TrackMesher.Texture.STEEL) - steelBare, steelAlone, Component.literal("every stand's rods are in the piece"));
        TrackMesherGameTests.assertWinding(helper, mesh);
        helper.succeed();
    }

    private static int count(TrackMesher.Mesh mesh, TrackMesher.Texture texture) {
        int count = 0;
        for (TrackMesher.Texture each : mesh.textures()) {
            count += each == texture ? 1 : 0;
        }
        return count;
    }

    // A frog at a steep angle, as a tight curve leaving a line makes (here 34 degrees): past the crossing, the wing rail
    // beside the line's vee rail runs alongside it a flangeway off, where a wheel's flange passes between them, and
    // doesn't close in on it.
    static void steepFrog(GameTestHelper helper) {
        Vec3d toe = new Vec3d(8, 0, 1), south = new Vec3d(0, 0, 1);
        double radius = 12, turn = Math.toRadians(45), gauge = TrackMesher.GAUGE, px = 1 / 16.0;
        CurveFit.Result fit = CurveFit.fit(toe, south, toe.add(new Vec3d(-radius * (1 - Math.cos(turn)), 0, radius * Math.sin(turn))),
                new Vec3d(-Math.sin(turn), 0, Math.cos(turn)), CurveFit.Limits.DEFAULT, CurveFit.Size.WIDE);
        helper.assertTrue(fit instanceof CurveFit.Curve, Component.literal("expected a curve, got " + fit));
        TrackPath curved = ((CurveFit.Curve) fit).path(), straight = new StraightPath(toe, south, 14);
        TrackMesher.Mesh mesh = TurnoutMesher.mesh(TurnoutMesher.turnout(List.of(curved, straight), 9, 9, 0.5, 0.75, straight, 1, null), Vec3d.ZERO);
        TrackMesherGameTests.assertWinding(helper, mesh);

        // The frog is where the curve's east rail crosses the line's west one.
        double line = toe.x() - gauge, crossing = Double.NaN;
        for (double s = 0; s <= curved.length() && Double.isNaN(crossing); s += 1 / 64.0) {
            Vec3d at = curved.positionAt(s), dir = curved.tangentAt(s);
            double flat = Math.hypot(dir.x(), dir.z());
            if (at.x() + dir.z() / flat * gauge <= line) {
                crossing = at.z() - dir.x() / flat * gauge;
            }
        }
        helper.assertTrue(!Double.isNaN(crossing), Component.literal("the curve's rail crosses the line's"));
        for (double past : new double[] {0.2, 0.35, 0.5}) {
            double z = crossing + past;
            helper.assertTrue(railAt(mesh, line + px, z), Component.literal("the vee rail, " + past + " past the crossing"));
            helper.assertFalse(railAt(mesh, line + 2.75 * px, z), Component.literal("a flangeway beside it, " + past + " past the crossing"));
            helper.assertTrue(railAt(mesh, line + 5.5 * px, z), Component.literal("and the wing rail beyond that, " + past + " past the crossing"));
        }
        helper.succeed();
    }

    // Whether a mesh has a rail's top over a point (x, z).
    private static boolean railAt(TrackMesher.Mesh mesh, double x, double z) {
        float[] v = mesh.vertices();
        for (int quad = 0; quad < mesh.quadCount(); quad++) {
            int base = quad * 4 * TrackMesher.STRIDE;
            if (mesh.textures()[quad] != TrackMesher.Texture.RAIL || v[base + 6] < 0.5) {
                continue;
            }
            // Inside a quad: on the same side of all four of its edges.
            int sides = 0;
            for (int corner = 0; corner < 4; corner++) {
                int a = base + corner * TrackMesher.STRIDE, b = base + (corner + 1) % 4 * TrackMesher.STRIDE;
                double cross = (v[b] - v[a]) * (z - v[a + 2]) - (v[b + 2] - v[a + 2]) * (x - v[a]);
                sides += cross > 0 ? 1 : cross < 0 ? -1 : 0;
            }
            if (Math.abs(sides) == 4) {
                return true;
            }
        }
        return false;
    }

    // Lays the layout (with or without the straight line) and returns the curve.
    private static TrackConnection layout(GameTestHelper helper, boolean straight) {
        for (int x = 0; x <= 16; x++) {
            for (int z = 0; z <= 10; z++) {
                helper.setBlock(new BlockPos(x, 1, z), Blocks.STONE);
            }
        }
        helper.setBlock(NODE, ModBlocks.TRACK.get().stateFor(helper.getLevel(), helper.absolutePos(NODE), TrackShape.NORTH_SOUTH));
        if (straight) {
            build(helper, NODE, new BlockPos(8, 2, 10), Dir8.SOUTH);
        }
        return build(helper, NODE, new BlockPos(16, 2, 8), Dir8.EAST);
    }

    private static TrackConnection build(GameTestHelper helper, BlockPos start, BlockPos target, Dir8 arriving) {
        TrackPlacement.Plan plan = TrackPlacement.plan(helper.getLevel(), helper.absolutePos(start), Dir8.SOUTH, helper.absolutePos(target), arriving,
                CurveFit.Size.WIDE, CurveFit.Limits.DEFAULT, 1.0);
        helper.assertTrue(plan instanceof TrackPlacement.Build, Component.literal("expected a build, got " + plan));
        TrackPlacement.build(helper.getLevel(), null, (TrackPlacement.Build) plan);
        return ((TrackPlacement.Build) plan).connection();
    }
}
