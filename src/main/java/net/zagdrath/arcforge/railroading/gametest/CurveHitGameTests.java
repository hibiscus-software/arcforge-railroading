/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.gametest;

import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.AABB;
import net.zagdrath.arcforge.railroading.track.NodeEnd;
import net.zagdrath.arcforge.railroading.track.TrackBlockEntity;
import net.zagdrath.arcforge.railroading.track.TrackBreaking;
import net.zagdrath.arcforge.railroading.track.TrackConnection;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit;
import net.zagdrath.arcforge.railroading.track.geom.CurveHit;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.TrackPath;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// Aiming at curves: the ray test, and breaking a curve by aiming at it.
final class CurveHitGameTests {
    private static final Vec3d DOWN = new Vec3d(0, -1, 0);

    private CurveHitGameTests() {}

    // A ray down onto the curve hits it near the top of the capsule; one beside it misses; one along the curve's
    // middle from the side hits too.
    static void raycast(GameTestHelper helper) {
        TrackPath path = ((CurveFit.Curve) CurveFit.fit(Vec3d.ZERO, Dir8.SOUTH.unit(), new Vec3d(12, 0, 12), Dir8.EAST.unit(),
                CurveFit.Limits.DEFAULT)).path();
        Vec3d middle = path.positionAt(path.length() / 2);
        double down = CurveHit.raycast(path, middle.add(new Vec3d(0, 3, 0)), DOWN, 5, CurveHit.RADIUS);
        helper.assertTrue(Math.abs(down - (3 - CurveHit.RADIUS)) < 0.05, Component.literal("hit from above at " + down));
        helper.assertTrue(Double.isNaN(CurveHit.raycast(path, middle.add(new Vec3d(2, 3, -2)), DOWN, 5, CurveHit.RADIUS)),
                Component.literal("a ray two blocks off misses"));
        helper.assertTrue(Double.isNaN(CurveHit.raycast(path, middle.add(new Vec3d(0, 6, 0)), DOWN, 5, CurveHit.RADIUS)),
                Component.literal("a ray too short misses"));
        Vec3d across = new Vec3d(1, 0, -1).normalize();
        double side = CurveHit.raycast(path, middle.subtract(across.scale(3)), across, 5, CurveHit.RADIUS);
        helper.assertTrue(!Double.isNaN(side) && side < 3, Component.literal("hit from the side at " + side));
        helper.succeed();
    }

    // Looking down at the curve within reach, a break request removes it from both nodes and refunds its cost.
    static void breakByAim(GameTestHelper helper) {
        ServerPlayer player = TrackPlacementGameTests.curveLayout(helper, GameType.SURVIVAL);
        TrackConnection connection = TrackPlacementGameTests.placeCurve(helper, player);
        lookDownAt(player, connection.midpoint());
        boolean broken = breakCurve(helper, player);
        helper.assertTrue(broken, Component.literal("broken"));
        helper.assertFalse(helper.getBlockEntity(TrackPlacementGameTests.START, TrackBlockEntity.class).hasConnections(), Component.literal("start node"));
        helper.assertFalse(helper.getBlockEntity(TrackPlacementGameTests.CURVE_END, TrackBlockEntity.class).hasConnections(), Component.literal("end node"));
        helper.assertValueEqual(TrackPlacementGameTests.droppedTrack(helper), TrackPlacementGameTests.CURVE_COST, Component.literal("refund"));
        // Spread along the curve, not in one pile: some lands near each end.
        AABB area = AABB.encapsulatingFullBlocks(helper.absolutePos(new BlockPos(-2, 0, -2)), helper.absolutePos(new BlockPos(16, 6, 12)));
        List<ItemEntity> items = helper.getLevel().getEntitiesOfClass(ItemEntity.class, area);
        for (Vec3d end : new Vec3d[] {connection.positionAt(0), connection.positionAt(connection.length())}) {
            helper.assertTrue(items.stream().anyMatch(item -> TrackNodes.toVec3d(item.position()).distanceTo(end) < 3),
                    Component.literal("track dropped near " + end));
        }
        helper.succeed();
    }

    // The server checks the player's own aim: looking away from the curve, the request does nothing.
    static void breakNeedsAim(GameTestHelper helper) {
        ServerPlayer player = TrackPlacementGameTests.curveLayout(helper, GameType.SURVIVAL);
        TrackConnection connection = TrackPlacementGameTests.placeCurve(helper, player);
        lookDownAt(player, connection.midpoint());
        player.setXRot(-90);
        boolean broken = breakCurve(helper, player);
        helper.assertFalse(broken, Component.literal("not broken while looking up"));
        helper.assertValueEqual(helper.getBlockEntity(TrackPlacementGameTests.START, TrackBlockEntity.class).connections(NodeEnd.FRONT), List.of(connection),
                Component.literal("the curve stays"));
        helper.assertValueEqual(TrackPlacementGameTests.droppedTrack(helper), 0, Component.literal("nothing dropped"));
        helper.succeed();
    }

    // Asks to break the layout's curve: from the start's end facing south to the curve end's facing west.
    private static boolean breakCurve(GameTestHelper helper, ServerPlayer player) {
        return TrackBreaking.breakByPlayer(player, helper.absolutePos(TrackPlacementGameTests.START), Dir8.SOUTH,
                helper.absolutePos(TrackPlacementGameTests.CURVE_END), Dir8.WEST);
    }

    // Stands the player with their eyes two blocks above a point, looking straight down at it.
    static void lookDownAt(ServerPlayer player, Vec3d point) {
        player.setPos(point.x(), point.y() + 2 - player.getEyeHeight(), point.z());
        player.setYRot(0);
        player.setXRot(90);
    }
}
