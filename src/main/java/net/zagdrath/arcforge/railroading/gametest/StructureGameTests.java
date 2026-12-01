/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.gametest;

import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.zagdrath.arcforge.railroading.track.TrackBlock;
import net.zagdrath.arcforge.railroading.track.TrackBlockEntity;
import net.zagdrath.arcforge.railroading.track.TrackConnection;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.TrackShape;
import net.zagdrath.arcforge.railroading.track.TrackTransform;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

import static net.zagdrath.arcforge.railroading.gametest.TrackPlacementGameTests.CURVE_END;
import static net.zagdrath.arcforge.railroading.gametest.TrackPlacementGameTests.START;

// Track copied by a structure template, as structure blocks, jigsaw structures and schematic tools do.
final class StructureGameTests {
    // The curve layout, floor included, and where the copy goes: above it, so the two don't touch.
    private static final BlockPos FROM = new BlockPos(0, 1, 0);
    private static final Vec3i SIZE = new Vec3i(15, 2, 11);
    private static final BlockPos TO = new BlockPos(0, 5, 0);

    private StructureGameTests() {}

    // Mirrored and turned, the copy's curve still joins its two copied nodes: it starts and ends at their anchors,
    // leaves along the turned direction, and both nodes hold it on the ends facing it.
    static void rotatedCopy(GameTestHelper helper) {
        TrackPlacementGameTests.placeCurve(helper, TrackPlacementGameTests.curveLayout(helper, GameType.CREATIVE));
        Mirror mirror = Mirror.LEFT_RIGHT;
        Rotation rotation = Rotation.CLOCKWISE_90;
        BlockPos pivot = new BlockPos(7, 0, 5);
        copy(helper, FROM, SIZE, new StructurePlaceSettings().setMirror(mirror).setRotation(rotation).setRotationPivot(pivot));
        BlockPos start = StructureTemplate.transform(START.subtract(FROM), mirror, rotation, pivot).offset(TO);
        BlockPos end = StructureTemplate.transform(CURVE_END.subtract(FROM), mirror, rotation, pivot).offset(TO);
        Dir8 leaving = TrackTransform.of(mirror, rotation).apply(Dir8.SOUTH);

        helper.assertValueEqual(helper.getBlockState(start).getValue(TrackBlock.SHAPE), TrackShape.of(leaving), Component.literal("copied start's shape"));
        TrackBlockEntity startNode = helper.getBlockEntity(start, TrackBlockEntity.class);
        List<TrackConnection> held = startNode.connections(startNode.endFacing(leaving));
        helper.assertTrue(held.size() == 1, Component.literal("the copied start holds the curve on the end facing " + leaving));
        TrackConnection connection = held.getFirst();
        helper.assertValueEqual(connection.a(), helper.absolutePos(start), Component.literal("curve's start node"));
        helper.assertValueEqual(connection.b(), helper.absolutePos(end), Component.literal("curve's end node"));
        helper.assertTrue(connection.bezier().p0().distanceTo(TrackNodes.edge(helper.absolutePos(start), leaving)) < 1e-9,
                Component.literal("starts at the copied start's block edge"));
        helper.assertTrue(connection.bezier().p3().distanceTo(TrackNodes.edge(helper.absolutePos(end), connection.bDir().opposite())) < 1e-9,
                Component.literal("ends at the copied end's block edge"));
        Vec3d tangent = connection.bezier().p1().subtract(connection.bezier().p0()).normalize();
        helper.assertTrue(tangent.distanceTo(leaving.unit()) < 1e-9, Component.literal("leaves along " + leaving + ", got " + tangent));
        TrackBlockEntity endNode = helper.getBlockEntity(end, TrackBlockEntity.class);
        helper.assertValueEqual(endNode.connections(endNode.endFacing(connection.leavingDir(connection.b()))), List.of(connection),
                Component.literal("the copied end holds the same curve"));
        // The check a tick after placing keeps it, as both ends came along.
        helper.runAfterDelay(2, () -> {
            helper.assertTrue(helper.getBlockEntity(start, TrackBlockEntity.class).hasConnections(), Component.literal("kept after the check"));
            helper.succeed();
        });
    }

    // A copy of the start node without the curve's other end drops the curve a tick later.
    static void partialCopy(GameTestHelper helper) {
        TrackPlacementGameTests.placeCurve(helper, TrackPlacementGameTests.curveLayout(helper, GameType.CREATIVE));
        copy(helper, FROM, new Vec3i(3, 2, 3), new StructurePlaceSettings());
        BlockPos start = START.subtract(FROM).offset(TO);
        helper.assertTrue(helper.getBlockEntity(start, TrackBlockEntity.class).hasConnections(), Component.literal("copied with its curve"));
        helper.runAfterDelay(2, () -> {
            helper.assertFalse(helper.getBlockEntity(start, TrackBlockEntity.class).hasConnections(), Component.literal("dropped by the check"));
            helper.assertTrue(helper.getBlockEntity(START, TrackBlockEntity.class).hasConnections(), Component.literal("the original keeps it"));
            helper.succeed();
        });
    }

    private static void copy(GameTestHelper helper, BlockPos from, Vec3i size, StructurePlaceSettings settings) {
        StructureTemplate template = new StructureTemplate();
        template.fillFromWorld(helper.getLevel(), helper.absolutePos(from), size, false, List.<Block>of());
        BlockPos to = helper.absolutePos(TO);
        template.placeInWorld(helper.getLevel(), to, to, settings, helper.getLevel().getRandom(), Block.UPDATE_ALL);
    }
}
