/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.gametest;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.Map;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.ToDoubleFunction;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LightBlock;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.entity.PartEntity;
import net.neoforged.neoforge.transfer.access.ItemAccess;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.item.ItemStacksResourceHandler;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.zagdrath.arcforge.api.gas.Gas;
import net.zagdrath.arcforge.api.gas.GasRegistry;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.registry.ModBlocks;
import net.zagdrath.arcforge.railroading.registry.ModRegistries;
import net.zagdrath.arcforge.railroading.stock.StockCargo;
import net.zagdrath.arcforge.railroading.stock.StockCargoMenu;
import net.zagdrath.arcforge.railroading.stock.StockStoreMenu;
import net.zagdrath.arcforge.railroading.stock.client.DriverPanel;
import net.zagdrath.arcforge.railroading.stock.client.LeverAim;
import net.zagdrath.arcforge.railroading.stock.LocomotiveEntity;
import net.zagdrath.arcforge.railroading.stock.RollingStockEntity;
import net.zagdrath.arcforge.railroading.stock.StockCollision;
import net.zagdrath.arcforge.railroading.stock.StockDefinition;
import net.zagdrath.arcforge.railroading.stock.StockEntity;
import net.zagdrath.arcforge.railroading.stock.StockFrame;
import net.zagdrath.arcforge.railroading.stock.StockItem;
import net.zagdrath.arcforge.railroading.stock.StockPlacement;
import net.zagdrath.arcforge.railroading.stock.StockPose;
import net.zagdrath.arcforge.railroading.stock.client.StockModel;
import net.zagdrath.arcforge.railroading.track.TrackConnection;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.TrackPlacement;
import net.zagdrath.arcforge.railroading.track.TrackShape;
import net.zagdrath.arcforge.railroading.track.TrackTurnouts;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;
import net.zagdrath.arcforge.railroading.track.graph.TrackGraph;
import net.zagdrath.arcforge.railroading.track.graph.TrackGraphs;
import net.zagdrath.arcforge.railroading.track.graph.TrackPosition;
import net.zagdrath.arcforge.railroading.track.graph.TrackStretch;
import net.zagdrath.arcforge.railroading.train.Train;
import net.zagdrath.arcforge.railroading.train.TrainLights;
import net.zagdrath.arcforge.railroading.train.Trains;
import net.zagdrath.arcforge.railroading.train.Vehicle;

// Stock and trains: a stock's definition and model, standing it on the track, how it rolls and is driven, and taking it
// off again. The stock is the EMD MP15DC, a locomotive, but for the tests of the DOT-111 tank car, the rolling stock.
//
// The line layout is an east-west run of track from (0, 2, 1) to (19, 2, 1), just longer than the locomotive, which
// goes with its middle at (10, 2, 1); the long line runs on to (22, 2, 1), for it to roll along. The curve layout is
// TrackPlacementGameTests' quarter turn, from (1, 2, 1) going south to (9, 2, 9) going east, with its straight carried
// on east to (17, 2, 9).
//
// Trains are ticked by hand here, their own train only, so a test doesn't depend on how many ticks it takes; and each
// test takes its trains off the track again, as the test world keeps what's left on it.
final class StockGameTests {
    private static final ResourceKey<StockDefinition> MP15DC = ModRegistries.stock(ArcforgeRailroading.id("mp15dc"));
    private static final ResourceKey<StockDefinition> TANK_CAR = ModRegistries.stock(ArcforgeRailroading.id("dot-111_tank_car_23000_gal"));
    private static final ResourceKey<StockDefinition> PRESSURE_CAR = ModRegistries.stock(ArcforgeRailroading.id("dot-112_tank_car_33700_gal"));
    private static final ResourceKey<StockDefinition> COVERED_HOPPER = ModRegistries.stock(ArcforgeRailroading.id("covered_hopper_3bay"));
    private static final ResourceKey<StockDefinition> BOXCAR = ModRegistries.stock(ArcforgeRailroading.id("boxcar_50ft"));
    private static final ResourceKey<StockDefinition> GP38_2 = ModRegistries.stock(ArcforgeRailroading.id("gp38-2"));
    private static final ResourceKey<StockDefinition> SD9043MAC = ModRegistries.stock(ArcforgeRailroading.id("sd9043mac"));
    private static final ResourceKey<StockDefinition> SD60M = ModRegistries.stock(ArcforgeRailroading.id("sd60m"));
    private static final BlockPos MIDDLE = new BlockPos(10, 2, 1);
    private static final Vec3d EAST = new Vec3d(1, 0, 0);
    // The MP15DC's axles and truck pivots, in blocks ahead of its middle, and how far apart each truck's axles are.
    private static final double[] AXLES = {105.5 / 16, 48.5 / 16, -48.5 / 16, -105.5 / 16};
    private static final double WHEELBASE = 57 / 16.0, PIVOT_SPACING = 154 / 16.0;
    private static final Input NO_KEYS = new Input(false, false, false, false, false, false, false);
    private static final Input FORWARD = new Input(true, false, false, false, false, false, false);
    private static final Input BACK = new Input(false, true, false, false, false, false, false);
    private static final Input LEFT = new Input(false, false, true, false, false, false, false);
    private static final Input RIGHT = new Input(false, false, false, true, false, false, false);

    private StockGameTests() {}

    // The MP15DC is in the stock registry, a locomotive with its engine and cab, and the tank car, rolling stock with
    // neither. Each one's model splits into the body, two trucks and four wheelsets, all inside the bounds the definition
    // gives, with the wheels' flanges a pixel below the rail top; most of it is solid objects.
    static void definition(GameTestHelper helper) {
        StockDefinition locomotive = mp15dc(helper);
        helper.assertValueEqual(locomotive.kind(), StockDefinition.Kind.LOCOMOTIVE, Component.literal("the MP15DC's kind"));
        helper.assertTrue(locomotive.engine().isPresent() && locomotive.cab().isPresent(), Component.literal("an engine and a cab"));
        checkModel(helper, locomotive);
        StockDefinition tankCar = ModRegistries.stock(helper.getLevel().registryAccess(), TANK_CAR);
        helper.assertTrue(tankCar != null && tankCar.kind() == StockDefinition.Kind.ROLLING_STOCK, Component.literal("the tank car is rolling stock"));
        helper.assertTrue(tankCar.engine().isEmpty() && tankCar.cab().isEmpty(), Component.literal("with no engine or cab"));
        checkModel(helper, tankCar);
        helper.succeed();
    }

    private static void checkModel(GameTestHelper helper, StockDefinition definition) {
        checkModel(helper, definition, true);
    }

    // solid: whether most of its body is closed objects. (The pressure car's isn't: its rails, rungs and rods are bars
    // without ends, which are drawn two-sided.)
    private static void checkModel(GameTestHelper helper, StockDefinition definition, boolean solid) {
        StockModel model = model(helper, definition);
        helper.assertTrue(model.body().quads() > 1000, Component.literal("the body has most of the faces, got " + model.body().quads()));
        helper.assertTrue(!solid || model.body().solid().quads() > 2 * model.body().open().quads() && model.body().open().quads() > 0,
                Component.literal("most of the body is solid, got " + model.body().solid().quads() + " solid and " + model.body().open().quads() + " open"));
        List<StockModel.Piece> pieces = new ArrayList<>(List.of(model.body()));
        for (StockModel.Truck truck : new StockModel.Truck[] {model.front(), model.rear()}) {
            helper.assertTrue(truck.frame().quads() > 100, Component.literal("a truck's frame, got " + truck.frame().quads()));
            helper.assertValueEqual(truck.axles().size(), 2, Component.literal("axles to a truck"));
            pieces.add(truck.frame());
            for (StockModel.Piece axle : truck.axles()) {
                helper.assertTrue(axle.quads() > 0, Component.literal("a wheelset has faces"));
                helper.assertTrue(Math.abs(lowest(axle) + StockDefinition.PX) < 1e-4, Component.literal("flanges 1 px below the rail top, got " + lowest(axle)));
                pieces.add(axle);
            }
        }
        Vec3d min = definition.bounds().min().scale(StockDefinition.PX), max = definition.bounds().max().scale(StockDefinition.PX);
        double[] lo = {min.x(), min.y(), min.z()}, hi = {max.x(), max.y(), max.z()};
        for (StockModel.Piece piece : pieces) {
            for (StockModel.Mesh mesh : piece.meshes()) {
                float[] v = mesh.vertices();
                for (int i = 0; i < v.length; i += StockModel.STRIDE) {
                    for (int axis = 0; axis < 3; axis++) {
                        helper.assertTrue(v[i + axis] >= lo[axis] - 1e-3 && v[i + axis] <= hi[axis] + 1e-3,
                                Component.literal("the model is inside its bounds, got " + v[i + axis] + " on axis " + axis));
                    }
                }
            }
        }
    }

    // On straight track it stands square: its origin at the top of the rails over the block, facing along the line, its
    // axles their own distances ahead and behind. Its entity is there to show it, with its box and parts as long as it
    // is.
    static void placeStraight(GameTestHelper helper) {
        line(helper, 0, 19, 1);
        ServerLevel level = helper.getLevel();
        Vehicle vehicle = place(helper, MIDDLE, new Vec3d(1, 0, 0.3));
        StockPose pose = vehicle.pose();
        Vec3d anchor = TrackNodes.anchor(helper.absolutePos(MIDDLE));
        helper.assertTrue(pose.origin().distanceTo(new Vec3d(anchor.x(), anchor.y() + TrackNodes.RAIL_HEIGHT, anchor.z())) < 1e-6,
                Component.literal("stands on the rail top over the block, at " + pose.origin()));
        for (Vec3d forward : new Vec3d[] {pose.forward(), pose.frontForward(), pose.rearForward()}) {
            helper.assertTrue(forward.distanceTo(EAST) < 1e-6, Component.literal("faces east, got " + forward));
        }
        List<Vec3d> axles = axlePoints(helper, vehicle);
        helper.assertValueEqual(axles.size(), 4, Component.literal("axles"));
        for (int i = 0; i < 4; i++) {
            helper.assertTrue(axles.get(i).distanceTo(anchor.add(EAST.scale(AXLES[i]))) < 1e-6, Component.literal("axle " + i + " at " + axles.get(i)));
        }
        helper.assertTrue(vehicle.brake() == Vehicle.NOTCHES && vehicle.throttle() == 0 && vehicle.train().speed() == 0,
                Component.literal("it stands with its brake on"));

        StockEntity stock = entity(helper, vehicle);
        helper.assertTrue(stock instanceof LocomotiveEntity, Component.literal("a locomotive, got " + stock));
        helper.assertTrue(TrackNodes.toVec3d(stock.position()).distanceTo(pose.origin()) < 1e-9 && stock.forward().distanceTo(EAST) < 1e-6,
                Component.literal("its entity stands as it does"));
        AABB box = stock.getBoundingBox();
        helper.assertTrue(Math.abs(box.getXsize() - 311.6 / 16) < 1e-4 && Math.abs(box.getZsize() - 83 / 16.0) < 1e-4
                && Math.abs(box.minY - (pose.origin().y() - StockDefinition.PX)) < 1e-4, Component.literal("its box is the model's, got " + box));
        PartEntity<?>[] parts = stock.getParts();
        helper.assertValueEqual(parts.length, StockEntity.PARTS, Component.literal("parts"));
        for (int i = 0; i < parts.length; i++) {
            helper.assertTrue(parts[i].isPickable() && parts[i].getId() == stock.getId() + 1 + i, Component.literal("part " + i + " can be clicked"));
            helper.assertTrue(level.getEntityOrPart(parts[i].getId()) == parts[i], Component.literal("part " + i + " is found by its id"));
        }
        helper.assertTrue(Math.abs(parts[0].getBoundingBox().maxX - box.maxX) < 1e-4 && Math.abs(parts[parts.length - 1].getBoundingBox().minX - box.minX) < 1e-4,
                Component.literal("the parts run from end to end"));
        done(helper, vehicle);
    }

    // With its rear truck on a curve, every axle is still on the track, each truck lies along the chord between its
    // axles, and the body along the chord between the truck pivots, cutting the curve's inside.
    static void placeCurve(GameTestHelper helper) {
        curve(helper);
        Vehicle vehicle = place(helper, TrackPlacementGameTests.CURVE_END, EAST);
        StockPose pose = vehicle.pose();
        List<Vec3d> axles = axlePoints(helper, vehicle);
        helper.assertTrue(pose.frontForward().distanceTo(EAST) < 1e-6, Component.literal("the front truck is on the straight, facing " + pose.frontForward()));
        helper.assertTrue(pose.rearForward().dot(EAST) < 0.99 && pose.rearForward().z() > 0,
                Component.literal("the rear truck is turned to the curve it's coming round, facing " + pose.rearForward()));
        for (int truck = 0; truck < 2; truck++) {
            Vec3d first = axles.get(truck * 2), last = axles.get(truck * 2 + 1);
            helper.assertTrue(Math.abs(first.distanceTo(last) - WHEELBASE) < 1e-6, Component.literal("truck " + truck + "'s axles are " + first.distanceTo(last) + " apart"));
            Vec3d facing = truck == 0 ? pose.frontForward() : pose.rearForward();
            helper.assertTrue(first.subtract(last).normalize().distanceTo(facing) < 1e-6, Component.literal("truck " + truck + " lies along its axles"));
        }
        Vec3d frontPivot = axles.get(0).lerp(axles.get(1), 0.5), rearPivot = axles.get(2).lerp(axles.get(3), 0.5);
        helper.assertTrue(Math.abs(frontPivot.distanceTo(rearPivot) - PIVOT_SPACING) < 1e-6, Component.literal("pivots " + frontPivot.distanceTo(rearPivot) + " apart"));
        helper.assertTrue(frontPivot.subtract(rearPivot).normalize().distanceTo(pose.forward()) < 1e-6, Component.literal("the body lies along its pivots"));
        Vec3d middle = frontPivot.lerp(rearPivot, 0.5);
        Vec3d origin = pose.origin();
        helper.assertTrue(origin.distanceTo(new Vec3d(middle.x(), middle.y() + TrackNodes.RAIL_HEIGHT, middle.z())) < 1e-6,
                Component.literal("its origin is midway between the pivots, at " + origin));
        // The curve comes from the north, so its inside is to the north of the track at the node.
        Vec3d anchor = TrackNodes.anchor(helper.absolutePos(TrackPlacementGameTests.CURVE_END));
        helper.assertTrue(Math.abs(origin.x() - anchor.x()) < 1e-5 && origin.z() < anchor.z() - 0.01 && origin.z() > anchor.z() - 1,
                Component.literal("its middle is over the node, inside the curve, at " + origin + " by " + anchor));

        List<List<double[]>> pieces = posed(pose, mp15dc(helper), model(helper, mp15dc(helper)));
        onRails(helper, pieces, axles);
        dump(helper, "stock_curve", vehicle, pieces);
        done(helper, vehicle);
    }

    // The track either side of a position is one line through the graph: back round the curve to its dead end, and on
    // along the straight to its end.
    static void stretch(GameTestHelper helper) {
        TrackConnection connection = curve(helper);
        ServerLevel level = helper.getLevel();
        TrackGraph graph = TrackGraph.get(level);
        BlockPos node = helper.absolutePos(TrackPlacementGameTests.CURVE_END), start = helper.absolutePos(TrackPlacementGameTests.START);
        TrackPosition at = graph.positionAt(node, Dir8.EAST);
        helper.assertValueEqual(at, TrackPosition.straight(node, Dir8.EAST, 0), Component.literal("the position at the node"));
        TrackStretch stretch = TrackStretch.around(graph, at, 30, 30);
        helper.assertTrue(stretch != null, Component.literal("a stretch"));
        helper.assertTrue(Math.abs(stretch.max() - 8) < 1e-9, Component.literal("8 blocks on to the end of the straight, got " + stretch.max()));
        helper.assertTrue(Math.abs(stretch.min() + connection.length()) < 1e-9, Component.literal("the curve's length back, got " + stretch.min()));
        helper.assertTrue(stretch.positionAt(stretch.min()).distanceTo(TrackNodes.anchor(start)) < 1e-6, Component.literal("back to the start node"));
        helper.assertTrue(stretch.tangentAt(stretch.min()).distanceTo(Dir8.SOUTH.unit()) < 1e-6, Component.literal("forward from the start is south"));
        helper.assertTrue(stretch.tangentAt(1).distanceTo(EAST) < 1e-6, Component.literal("forward on the straight is east"));

        helper.assertValueEqual(stretch.at(2.25), TrackPosition.straight(node.east(2), Dir8.EAST, 0.25), Component.literal("a place on the straight"));
        TrackPosition onCurve = stretch.at(-1);
        helper.assertValueEqual(onCurve, TrackPosition.curve(start, Dir8.SOUTH, node, Dir8.WEST, connection.length() - 1),
                Component.literal("a place on the curve"));
        TrackGraph.Route route = graph.locate(onCurve);
        helper.assertTrue(route != null && route.path().positionAt(onCurve.s()).distanceTo(stretch.positionAt(-1)) < 1e-6,
                Component.literal("the place is where the stretch has it"));
        helper.assertTrue(graph.locate(TrackPosition.straight(node.east(8), Dir8.EAST, 0)) != null, Component.literal("the very end of the line is on it"));
        helper.assertTrue(graph.locate(TrackPosition.straight(node.east(8), Dir8.EAST, 0.5)) == null, Component.literal("past the end isn't"));
        helper.assertTrue(graph.locate(TrackPosition.straight(node.north(3), Dir8.EAST, 0)) == null, Component.literal("nor is where there's no track"));
        helper.succeed();
    }

    // Behind its front wheel a train's stretch goes back by way of its other wheels, not as the switch is set: with the
    // straight carried on west of the curve's end, that end is a turnout whose switch is set for the curve, and a wheel
    // on the straight west of it keeps the stretch on the straight.
    static void stretchThroughSwitch(GameTestHelper helper) {
        TrackConnection connection = curve(helper);
        line(helper, 2, 8, 9);
        TrackGraph graph = TrackGraph.get(helper.getLevel());
        BlockPos node = helper.absolutePos(TrackPlacementGameTests.CURVE_END);
        TrackPosition front = TrackPosition.straight(node.east(3), Dir8.EAST, 0);
        TrackGraph.Route set = graph.route(node, Dir8.WEST);
        helper.assertTrue(set != null && set.far().equals(helper.absolutePos(TrackPlacementGameTests.START)), Component.literal("the switch is set for the curve"));

        TrackStretch bySwitch = TrackStretch.around(graph, front, 30, 0);
        helper.assertTrue(bySwitch != null && Math.abs(bySwitch.min() + 3 + connection.length()) < 1e-9,
                Component.literal("with no other wheels it goes back round the curve, got " + (bySwitch == null ? null : bySwitch.min())));

        TrackPosition rear = TrackPosition.straight(node.west(4), Dir8.EAST, 0);
        TrackStretch byWheels = TrackStretch.through(graph, List.of(front, rear), 30, 0);
        helper.assertTrue(byWheels != null && Math.abs(byWheels.min() + 10) < 1e-9,
                Component.literal("with a wheel on the straight it goes back along it to its end, got " + (byWheels == null ? null : byWheels.min())));
        helper.assertTrue(byWheels.positionAt(-7).distanceTo(TrackNodes.anchor(node.west(4))) < 1e-6 && byWheels.tangentAt(-7).distanceTo(EAST) < 1e-6,
                Component.literal("through where that wheel is"));
        helper.assertValueEqual(byWheels.at(-7), rear, Component.literal("which is the same place on it"));

        // A wheel on the curve keeps it on the curve whatever the switch says.
        helper.assertTrue(graph.setSwitchTo(node, Dir8.WEST, null), Component.literal("the switch set straight"));
        TrackPosition onCurve = bySwitch.at(-6);
        TrackStretch round = TrackStretch.through(graph, List.of(front, onCurve), 30, 0);
        helper.assertTrue(round != null && round.positionAt(-6).distanceTo(bySwitch.positionAt(-6)) < 1e-6,
                Component.literal("with a wheel on the curve it goes back round the curve"));
        helper.succeed();
    }

    // It's refused where there's no track, where the track is too short for its wheels, and where stock already stands;
    // the next line over, 3 blocks away, is free.
    static void refused(GameTestHelper helper) {
        line(helper, 0, 19, 1);
        line(helper, 0, 19, 4);
        line(helper, 0, 7, 8);
        ServerLevel level = helper.getLevel();
        helper.assertValueEqual(reason(helper, new BlockPos(10, 1, 1)), StockPlacement.Reason.NOT_TRACK, Component.literal("on stone"));
        helper.assertValueEqual(reason(helper, new BlockPos(4, 2, 8)), StockPlacement.Reason.NO_ROOM, Component.literal("on 8 blocks of track"));
        helper.assertValueEqual(reason(helper, new BlockPos(3, 2, 1)), StockPlacement.Reason.NO_ROOM, Component.literal("too near the end of the line"));
        StockPlacement.Plan unknown = StockPlacement.plan(level, ModRegistries.stock(ArcforgeRailroading.id("no_such_stock")), helper.absolutePos(MIDDLE), EAST);
        helper.assertValueEqual(unknown, new StockPlacement.Refused(StockPlacement.Reason.UNKNOWN), Component.literal("stock no data pack has"));
        Vehicle vehicle = place(helper, MIDDLE, EAST);
        helper.assertValueEqual(reason(helper, MIDDLE.east(2)), StockPlacement.Reason.OCCUPIED, Component.literal("where stock stands"));
        helper.assertTrue(StockPlacement.plan(level, MP15DC, helper.absolutePos(new BlockPos(10, 2, 4)), EAST) instanceof StockPlacement.Place,
                Component.literal("the next line is free"));
        done(helper, vehicle);
    }

    // The item stands the stock where it's used, facing the way the player looks, and is used up. Hit by a player in
    // survival it comes off the track and drops as its item again; in creative it's just gone.
    static void useAndBreak(GameTestHelper helper) {
        line(helper, 0, 19, 1);
        ServerLevel level = helper.getLevel();
        Trains trains = Trains.get(level);
        for (GameType gameType : new GameType[] {GameType.SURVIVAL, GameType.CREATIVE}) {
            ServerPlayer player = FakePlayerFactory.getMinecraft(level);
            player.setGameMode(gameType);
            player.setShiftKeyDown(false);
            player.setPos(helper.absoluteVec(new Vec3(10, 2, 3)));
            // Looking west.
            player.setYRot(90);
            player.setXRot(0);
            ItemStack stack = StockItem.stack(MP15DC);
            player.setItemInHand(InteractionHand.MAIN_HAND, stack);
            BlockPos pos = helper.absolutePos(MIDDLE);
            InteractionResult result = stack.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND,
                    new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false)));
            helper.assertTrue(result.consumesAction(), Component.literal("used in " + gameType + ", got " + result));
            List<LocomotiveEntity> placed = level.getEntitiesOfClass(LocomotiveEntity.class, area(helper), StockEntity::isAlive);
            helper.assertValueEqual(placed.size(), 1, Component.literal("locomotives placed in " + gameType));
            StockEntity stock = placed.getFirst();
            Vehicle vehicle = stock.vehicle();
            helper.assertTrue(vehicle != null && trains.trains().contains(vehicle.train()), Component.literal("it shows a vehicle on the track"));
            helper.assertTrue(vehicle.pose().forward().distanceTo(EAST.scale(-1)) < 1e-6,
                    Component.literal("faces west as the player does, got " + vehicle.pose().forward()));
            helper.assertValueEqual(stack.isEmpty(), gameType == GameType.SURVIVAL, Component.literal("the item is used up in " + gameType));

            stock.getParts()[3].hurtServer(level, level.damageSources().playerAttack(player), 10);
            helper.assertTrue(stock.isRemoved(), Component.literal("broken in " + gameType));
            helper.assertFalse(trains.trains().contains(vehicle.train()), Component.literal("its vehicle is off the track in " + gameType));
            helper.assertValueEqual(dropped(helper), gameType == GameType.SURVIVAL ? 1 : 0, Component.literal("items dropped in " + gameType));
            clearDropped(helper);
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        }
        helper.succeed();
    }

    // With the track gone from under a wheel, it comes off as its item, at the second check that finds it gone: one
    // check failing, then the track back, leaves it standing.
    static void trackGone(GameTestHelper helper) {
        line(helper, 0, 19, 1);
        ServerLevel level = helper.getLevel();
        Trains trains = Trains.get(level);
        Vehicle vehicle = place(helper, MIDDLE, EAST);
        StockEntity stock = entity(helper, vehicle);
        BlockPos underWheel = MIDDLE.east(6);
        for (int round = 0; round < 3; round++) {
            trains.checkTrack(level, vehicle);
        }
        helper.assertTrue(trains.trains().contains(vehicle.train()), Component.literal("it stays while its track does"));

        helper.setBlock(underWheel, Blocks.AIR);
        TrackGraphs.flush(level);
        trains.checkTrack(level, vehicle);
        helper.assertTrue(trains.trains().contains(vehicle.train()), Component.literal("one check finding the track gone isn't enough"));
        line(helper, 16, 16, 1);
        trains.checkTrack(level, vehicle);
        helper.setBlock(underWheel, Blocks.AIR);
        TrackGraphs.flush(level);
        trains.checkTrack(level, vehicle);
        helper.assertTrue(trains.trains().contains(vehicle.train()), Component.literal("the track coming back starts the count again"));
        trains.checkTrack(level, vehicle);
        helper.assertFalse(trains.trains().contains(vehicle.train()), Component.literal("it comes off when the track under a wheel stays gone"));
        helper.assertTrue(stock.isRemoved(), Component.literal("and its entity goes"));
        helper.assertValueEqual(dropped(helper), 1, Component.literal("items dropped"));
        clearDropped(helper);
        helper.succeed();
    }

    // The trains are saved with what each vehicle is, how it stands, its controls and the train's speed.
    static void saves(GameTestHelper helper) {
        curve(helper);
        ServerLevel level = helper.getLevel();
        Trains trains = Trains.get(level);
        Vehicle vehicle = place(helper, TrackPlacementGameTests.CURVE_END, EAST);
        vehicle.setControls(3, 1, 2);
        vehicle.train().setSpeed(1.5);
        Tag tag = Trains.CODEC.encodeStart(NbtOps.INSTANCE, trains).getOrThrow();
        vehicle.train().setSpeed(0);
        Trains loaded = Trains.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
        Train train = loaded.trains().stream().filter(each -> each.id().equals(vehicle.train().id())).findFirst().orElse(null);
        helper.assertTrue(train != null && train.vehicles().size() == 1, Component.literal("the train is saved"));
        Vehicle copy = train.vehicles().getFirst();
        helper.assertValueEqual(copy.id(), vehicle.id(), Component.literal("its vehicle"));
        helper.assertValueEqual(copy.stock(), MP15DC, Component.literal("what it is"));
        helper.assertValueEqual(copy.pose(), vehicle.pose(), Component.literal("how it stands"));
        helper.assertTrue(copy.throttle() == 3 && copy.reverser() == 1 && copy.brake() == 2, Component.literal("its controls"));
        helper.assertTrue(train.speed() == 1.5 && copy.train() == train, Component.literal("the train's speed"));
        done(helper, vehicle);
    }

    // Under power it gathers speed and rolls along the track, its entity with it; at the end of the track it stops with
    // its front wheels there; reversed, it runs back to the other end; and its brake stops it.
    static void rolls(GameTestHelper helper) {
        line(helper, 0, 22, 1);
        ServerLevel level = helper.getLevel();
        TrackGraph graph = TrackGraph.get(level);
        Trains trains = Trains.get(level);
        Vehicle vehicle = place(helper, new BlockPos(8, 2, 1), EAST);
        Train train = vehicle.train();
        double start = vehicle.pose().origin().x(), west = helper.absolutePos(BlockPos.ZERO).getX() + 0.5, east = west + 22;
        // (Its engine is idling, which is a change too: stopped, a tick changes nothing.)
        train.tick(level.registryAccess(), graph, trains);
        helper.assertTrue(train.speed() == 0 && vehicle.pose().origin().x() == start, Component.literal("with its brake on, it stands"));
        vehicle.stop();
        helper.assertFalse(train.tick(level.registryAccess(), graph, trains), Component.literal("and with its engine off too, nothing happens"));
        vehicle.start(0);

        // Brake off, forward, full throttle: a second of it.
        vehicle.setControls(Vehicle.NOTCHES, 1, 0);
        for (int tick = 0; tick < 20; tick++) {
            train.tick(level.registryAccess(), graph, trains);
        }
        double rolled = vehicle.pose().origin().x() - start;
        helper.assertTrue(train.speed() > 2 && train.speed() < 2.6, Component.literal("after a second it's doing about 2.4 m/s, got " + train.speed()));
        helper.assertTrue(rolled > 1 && rolled < 1.4, Component.literal("and has rolled about 1.2 blocks, got " + rolled));
        helper.assertTrue(vehicle.pose().forward().distanceTo(EAST) < 1e-6, Component.literal("still facing east"));
        List<Vec3d> axles = axlePoints(helper, vehicle);
        for (int i = 0; i < 4; i++) {
            helper.assertTrue(Math.abs(axles.get(i).x() - (vehicle.pose().origin().x() + AXLES[i])) < 1e-6, Component.literal("axle " + i + " rolled with it"));
        }
        trains.tick(level);
        helper.assertTrue(TrackNodes.toVec3d(entity(helper, vehicle).position()).distanceTo(vehicle.pose().origin()) < 1e-9,
                Component.literal("its entity is moved with it"));

        // On to the end of the track.
        run(helper, train, 200);
        helper.assertTrue(Math.abs(axlePoints(helper, vehicle).getFirst().x() - east) < 1e-3,
                Component.literal("it stops with its front axle at the end of the track, at " + axlePoints(helper, vehicle).getFirst().x() + " for " + east));

        // Back to the other end.
        vehicle.setControls(0, -1, 0);
        vehicle.setControls(Vehicle.NOTCHES, -1, 0);
        train.tick(level.registryAccess(), graph, trains);
        helper.assertTrue(train.speed() < 0, Component.literal("reversed, it sets off backwards"));
        run(helper, train, 400);
        helper.assertTrue(Math.abs(axlePoints(helper, vehicle).getLast().x() - west) < 1e-3,
                Component.literal("it stops with its rear axle at the other end, at " + axlePoints(helper, vehicle).getLast().x() + " for " + west));

        // Rolling at 3 m/s with the throttle closed, the brake full on stops it in about 3.7 blocks.
        vehicle.setControls(0, 0, Vehicle.NOTCHES);
        train.setSpeed(3);
        double from = vehicle.pose().origin().x();
        run(helper, train, 100);
        double braked = vehicle.pose().origin().x() - from;
        helper.assertTrue(braked > 3.2 && braked < 4.2, Component.literal("it brakes to a stand in about 3.7 blocks, got " + braked));
        done(helper, vehicle);
    }

    // The MP15DC's solid parts, taken from its model, are there to be walked on: its deck holds a player up, its hood
    // and its handrails stop them, and its end steps are climbed from the ground to the deck by walking at them. The
    // tank car has its top walkways.
    static void walks(GameTestHelper helper) {
        double px = StockDefinition.PX, halfWidth = StockCollision.HALF_WIDTH, height = 1.8;
        List<StockCollision.Box> boxes = model(helper, mp15dc(helper)).body().boxes();
        helper.assertTrue(boxes.stream().anyMatch(box -> Math.abs(box.maxY() - 33 * px) < 1e-6 && box.minX() < -32 * px && box.maxX() > 32 * px),
                Component.literal("the deck is a solid part, 33 px above the rails"));
        helper.assertTrue(boxes.stream().anyMatch(box -> Math.abs(box.minX() - 32.5 * px) < 1e-6 && Math.abs(box.maxX() - 33.5 * px) < 1e-6
                && Math.abs(box.minY() - 52 * px) < 1e-6 && box.maxZ() - box.minZ() > 10), Component.literal("so is the handrail along its edge"));
        helper.assertTrue(boxes.stream().noneMatch(box -> box.maxX() - box.minX() < 1.05 * px && box.maxZ() - box.minZ() < 1.05 * px),
                Component.literal("the handrails' posts aren't"));

        // On the walkway beside the hood: the deck holds them up, and the hood's side stops them.
        Vec3d onDeck = new Vec3d(-26 * px, 33 * px, 0);
        StockCollision.Move stood = StockCollision.move(boxes, onDeck, halfWidth, height, new Vec3d(0, -0.08, 0), true);
        helper.assertTrue(stood.landed() && stood.moved().y() == 0, Component.literal("the deck holds a player up, got " + stood));
        StockCollision.Move walked = StockCollision.move(boxes, onDeck, halfWidth, height, new Vec3d(0.5, -0.08, 0), true);
        helper.assertTrue(walked.blockedX() && walked.landed() && Math.abs(walked.moved().x() - (26 - 19) * px + halfWidth) < 1e-6,
                Component.literal("the hood stops them at its side, got " + walked));
        StockCollision.Move along = StockCollision.move(boxes, onDeck, halfWidth, height, new Vec3d(0, -0.08, 0.5), true);
        helper.assertTrue(!along.blockedZ() && along.landed() && Math.abs(along.moved().z() - 0.5) < 1e-9, Component.literal("and the walkway is clear along it, got " + along));

        // Standing still, they're still standing; and walking at the deck's edge, the handrail stops them.
        StockCollision.Move still = StockCollision.move(boxes, onDeck, halfWidth, height, Vec3d.ZERO, true);
        helper.assertTrue(still.landed() && still.moved().equals(Vec3d.ZERO), Component.literal("standing still is standing, got " + still));
        StockCollision.Move off = StockCollision.move(boxes, new Vec3d(26 * px, 33 * px, 0), halfWidth, height, new Vec3d(1, -0.0784, 0), true);
        helper.assertTrue(off.blockedX() && off.landed() && Math.abs(off.moved().x() - ((32.5 - 26) * px - halfWidth)) < 1e-6,
                Component.literal("the handrail keeps them on the deck, got " + off));

        // From the ground beside the front left steps, walking at them: up the three treads and onto the end platform.
        // The ground is the track's floor, 5 px below the rail top.
        Vec3d at = new Vec3d(-42 * px, -5 * px, -133.25 * px);
        boolean standing = true;
        for (int tick = 0; tick < 60 && !(Math.abs(at.y() - 33 * px) < 1e-6 && at.x() > -15 * px); tick++) {
            StockCollision.Move move = StockCollision.move(boxes, at, halfWidth, height, new Vec3d(0.1, -0.08, 0), standing);
            at = at.add(move.moved());
            standing = move.landed();
            if (at.y() <= -5 * px) {
                at = new Vec3d(at.x(), -5 * px, at.z());
                standing = true;
            }
        }
        helper.assertTrue(Math.abs(at.y() - 33 * px) < 1e-6 && at.x() > -15 * px, Component.literal("up the end steps to the platform, at " + at));

        // The hood's rungs are a ladder up its right side, not parts to stand on; and the slanted handrails by the cab's
        // rear door are solid, in short lengths.
        StockModel.Piece body = model(helper, mp15dc(helper)).body();
        helper.assertTrue(body.ladders().stream().anyMatch(ladder -> Math.abs(ladder.space().minY() - 40 * px) < 1e-4
                && Math.abs(ladder.space().maxY() - 63.5 * px) < 1e-4 && ladder.axis() == 0 && ladder.out() == 1),
                Component.literal("the rungs up the hood are a ladder, climbed from the walkway"));
        helper.assertTrue(boxes.stream().noneMatch(box -> Math.abs(box.minY() - 47.5 * px) < 1e-4 && Math.abs(box.maxY() - 48.5 * px) < 1e-4),
                Component.literal("and aren't solid"));
        helper.assertTrue(boxes.stream().anyMatch(box -> Math.abs(box.minX() - 7.8 * px) < 1e-4 && Math.abs(box.maxX() - 8.8 * px) < 1e-4
                && box.minY() > 59 * px && box.maxY() < 72.5 * px && box.minZ() > 118.5 * px && box.maxZ() < 131.5 * px && box.maxZ() - box.minZ() < 2.5 * px),
                Component.literal("the slanted handrail by the rear door is solid, a short length at a time"));

        // It has no fan on its roof to turn: the radiator's is inside the hood, behind the radiator.
        helper.assertTrue(mp15dc(helper).fans().isEmpty(), Component.literal("the MP15DC has no roof fans, got " + mp15dc(helper).fans()));

        // The tank car: its tank is solid, though the model has it as shells open at their ends, and round, so its
        // sides stop a player lower down than its top holds them up; its top walkways are solid; and it has a ladder
        // up each side.
        StockModel.Piece tankCar = model(helper, ModRegistries.stock(helper.getLevel().registryAccess(), TANK_CAR)).body();
        helper.assertTrue(tankCar.boxes().stream().anyMatch(box -> Math.abs(box.maxY() - 79.1 * px) < 1e-4 && box.maxZ() - box.minZ() > 3),
                Component.literal("the tank car's top walkways are solid parts"));
        helper.assertTrue(tankCar.boxes().stream().anyMatch(box -> box.maxZ() - box.minZ() > 8 && Math.abs(box.maxY() - 83.2 * px) < 1e-3 && box.maxX() < 14 * px),
                Component.literal("the tank's top is solid along its middle"));
        helper.assertTrue(tankCar.boxes().stream().anyMatch(box -> box.maxZ() - box.minZ() > 8 && Math.abs(box.maxX() - 30.4 * px) < 1e-3 && box.maxY() < 66 * px),
                Component.literal("and its sides only about its middle height"));
        helper.assertValueEqual(tankCar.ladders().size(), 2, Component.literal("the tank car's ladders"));
        StockCollision.Ladder left = null;
        for (StockCollision.Ladder ladder : tankCar.ladders()) {
            helper.assertTrue(Math.abs(ladder.space().minY() - 11 * px) < 1e-4 && Math.abs(ladder.space().maxY() - 72.1 * px) < 1e-4 && ladder.axis() == 0,
                    Component.literal("a ladder from its first rung to its last, got " + ladder.space()));
            // The rail along the tank's side passes behind it at a rung's height, and is no rung: the ladder is as
            // wide as its rungs, 8.5 px, not as long as the car.
            helper.assertTrue(ladder.heights().length == 9 && ladder.space().maxZ() - ladder.space().minZ() < 12 * px,
                    Component.literal("nine rungs, as wide as they are, got " + ladder.heights().length + " in " + ladder.space()));
            left = ladder.out() < 0 ? ladder : left;
        }
        helper.assertTrue(left != null && Math.abs(left.face(11 * px) + 31.6 * px) < 1e-4 && Math.abs(left.face(71.1 * px) + 23.5 * px) < 1e-4,
                Component.literal("one on the left, turning in at the top"));

        // Up the left ladder from the ground, holding forward at it as a player does: it keeps them out from under the
        // tank, takes them up its rungs and in over the tank's shoulder, and they end on the walkway on top.
        at = new Vec3d(-44 * px, -5 * px, -13 * px);
        standing = true;
        double rise = 0;
        int ticks = 0;
        for (; ticks < 400 && !(standing && at.y() > 79 * px); ticks++) {
            StockCollision.Hold hold = StockCollision.hold(left, at, halfWidth, height);
            StockCollision.Move move = StockCollision.move(tankCar.boxes(), at, halfWidth, height, new Vec3d(0.1, rise, 0), standing || hold != null);
            at = at.add(move.moved());
            standing = move.landed();
            if (at.y() <= -5 * px) {
                at = new Vec3d(at.x(), -5 * px, at.z());
                standing = true;
            }
            hold = StockCollision.hold(left, at, halfWidth, height);
            if (hold != null) {
                at = hold.at();
                helper.assertTrue(at.y() >= left.space().maxY() || at.x() + halfWidth <= left.face(at.y()) + 1e-9,
                        Component.literal("the ladder keeps them outside its rungs, at " + at));
            }
            rise = hold != null && hold.against() ? 0.15 : standing ? -0.0784 : Math.max(rise - 0.08, hold != null ? -0.15 : -3);
        }
        helper.assertTrue(standing && Math.abs(at.y() - 79.1 * px) < 1e-6 && at.x() + halfWidth > -18.5 * px,
                Component.literal("up the ladder to the walkway in " + ticks + " ticks, at " + at));
        helper.succeed();
    }

    // Each throttle notch pulls its own share of the engine's hardest, and stops pulling at its own speed: an eighth of
    // the MP15DC's 29 m/s a notch, so the first is a crawl and only the last reaches its top speed.
    static void notches(GameTestHelper helper) {
        StockDefinition.Engine engine = mp15dc(helper).engine().get();
        helper.assertTrue(Train.pull(engine, 0, 0) == 0, Component.literal("closed, it doesn't pull"));
        helper.assertTrue(Math.abs(Train.pull(engine, 1, 0) - 276000 / 8.0) < 1e-6, Component.literal("notch 1 from a stand, got " + Train.pull(engine, 1, 0)));
        helper.assertTrue(Train.pull(engine, 1, 3) > 0 && Train.pull(engine, 1, 29 / 8.0) == 0,
                Component.literal("notch 1 pulls up to 13 km/h and no faster"));
        helper.assertTrue(Math.abs(Train.pull(engine, 8, 0) - 276000) < 1e-6 && Train.pull(engine, 8, 29) == 0,
                Component.literal("notch 8 pulls its hardest from a stand, up to its top speed"));
        helper.assertTrue(Math.abs(Train.pull(engine, 8, 20) - 1119000 / 20.0) < 1e-6, Component.literal("at speed its power is the limit, got " + Train.pull(engine, 8, 20)));
        for (int notch = 1; notch < Vehicle.NOTCHES; notch++) {
            for (double speed : new double[] {0, 2, 10, 25}) {
                helper.assertTrue(Train.pull(engine, notch + 1, speed) >= Train.pull(engine, notch, speed),
                        Component.literal("notch " + (notch + 1) + " pulls at least as hard as notch " + notch + " at " + speed + " m/s"));
            }
        }
        helper.succeed();
    }

    // The MP15DC is a diesel-electric: it runs on the Diesel in its tank, 1,100 gallons of it (4,164 mB), and stands
    // dead without. The tank is opened from beside it, and filled and drained through the menu's top slot, with Diesel
    // and nothing else. Running, the engine idles on 15 mB an hour and burns up to 341 in the last notch, by what its
    // generator is giving. It's started with the engine key, which cranks it for three seconds, and stopped with it; and
    // it stops when the tank runs dry. What's in the tank is saved, and whether the engine's running.
    static void fuel(GameTestHelper helper) {
        StockDefinition.Engine engine = mp15dc(helper).engine().get();
        helper.assertTrue(engine.diesel().isPresent(), Component.literal("the MP15DC has its diesel"));
        StockDefinition.Diesel diesel = engine.diesel().get();
        helper.assertValueEqual(diesel.tank().capacity(), 4164, Component.literal("its tank, in mB"));
        helper.assertTrue(near(diesel.burn(0, 0), 15) && near(diesel.burn(1, 1), 341) && near(diesel.burn(1, 0), 15 * 900 / 315.0)
                && diesel.burn(0.5, 0.36) > diesel.burn(0.375, 0.23), Component.literal("what it burns idling, flat out, and turning over at its top speed"));
        helper.assertTrue(engine.draw(276000, 0, 1119000) > 0 && engine.draw(276000, 0, 1119000) < 0.2 * 1119000 && near(engine.draw(55950, 20, 1119000), 1119000)
                && near(engine.draw(1000, 5, 1119000), 5000 + 0.1 * 1119000 * Math.pow(1000 / 276000.0, 2)),
                Component.literal("what its motors draw: their heat from a stand, the work they do at speed, and no more than the notch gives"));
        Fluid dieselFluid = BuiltInRegistries.FLUID.getValue(Identifier.parse("arcforge:diesel"));
        helper.assertTrue(dieselFluid != Fluids.EMPTY, Component.literal("Arcforge's Diesel is there"));

        line(helper, 0, 39, 1);
        ServerLevel level = helper.getLevel();
        TrackGraph graph = TrackGraph.get(level);
        Trains trains = Trains.get(level);
        Vehicle vehicle = place(helper, MP15DC, new BlockPos(8, 2, 1), EAST);
        Train train = vehicle.train();
        LocomotiveEntity locomotive = (LocomotiveEntity) entity(helper, vehicle);
        // Empty, as it's placed: the last notch does nothing.
        helper.assertTrue(vehicle.fluidAmount() == 0 && vehicle.fluid() == Fluids.EMPTY, Component.literal("it's placed with an empty tank"));
        vehicle.setControls(Vehicle.NOTCHES, 1, 0);
        locomotive.ignition();
        helper.assertValueEqual(vehicle.engine(), Vehicle.ENGINE_OFF, Component.literal("the engine, started with no fuel"));
        vehicle.start(60);
        for (int tick = 0; tick < 20; tick++) {
            train.tick(level.registryAccess(), graph, trains);
        }
        helper.assertTrue(train.speed() == 0 && vehicle.using() == 0 && vehicle.output() == 0 && vehicle.engine() == Vehicle.ENGINE_OFF,
                Component.literal("without fuel it stands dead, got " + train.speed()));
        vehicle.setControls(0, 0, Vehicle.NOTCHES);

        // The tank is under the frame between the trucks: opened from the ground beside it, not from far off.
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        Vec3d far = vehicle.pose().point(new Vec3d(200, 0, 0)), by = vehicle.pose().point(new Vec3d(50, 0, 0));
        player.setPos(far.x(), far.y(), far.z());
        helper.assertFalse(locomotive.storeReached(player, StockDefinition.Hold.TANK) || locomotive.useStore(player, StockDefinition.Hold.TANK), Component.literal("the tank isn't opened from far off"));
        player.setPos(by.x(), by.y(), by.z());
        helper.assertTrue(locomotive.storeReached(player, StockDefinition.Hold.TANK), Component.literal("it is from beside it"));

        // A bucket of Diesel in the top slot is emptied into the tank, and the bucket goes to the bottom slot.
        StockStoreMenu menu = new StockStoreMenu(1, player.getInventory(), locomotive, StockDefinition.Hold.TANK);
        menu.getSlot(StockStoreMenu.SLOT_IN).set(new ItemStack(dieselFluid.getBucket()));
        helper.assertTrue(menu.transfer() && vehicle.fluidAmount() == 1000 && vehicle.fluid() == dieselFluid
                && menu.getSlot(StockStoreMenu.SLOT_IN).getItem().isEmpty() && menu.getSlot(StockStoreMenu.SLOT_OUT).getItem().is(Items.BUCKET),
                Component.literal("a bucket of Diesel fills it, got " + vehicle.fluidAmount() + " mB and " + menu.getSlot(StockStoreMenu.SLOT_OUT).getItem()));
        menu.getSlot(StockStoreMenu.SLOT_IN).set(new ItemStack(Items.WATER_BUCKET));
        helper.assertTrue(!menu.transfer() && vehicle.fluidAmount() == 1000 && menu.getSlot(StockStoreMenu.SLOT_IN).getItem().is(Items.WATER_BUCKET),
                Component.literal("water isn't fuel"));
        helper.assertFalse(menu.getSlot(StockStoreMenu.SLOT_IN).mayPlace(new ItemStack(Items.STONE)) || menu.getSlot(StockStoreMenu.SLOT_OUT).mayPlace(new ItemStack(Items.BUCKET)),
                Component.literal("only what holds fluid goes in the top slot, and nothing in the bottom"));
        // An empty bucket is filled from it: not while the bottom slot holds something else, and then it is.
        menu.getSlot(StockStoreMenu.SLOT_IN).set(new ItemStack(Items.BUCKET, 2));
        helper.assertFalse(menu.transfer(), Component.literal("the bottom slot is in the way"));
        menu.getSlot(StockStoreMenu.SLOT_OUT).set(ItemStack.EMPTY);
        helper.assertTrue(menu.transfer() && vehicle.fluidAmount() == 0 && vehicle.fluid() == Fluids.EMPTY && menu.getSlot(StockStoreMenu.SLOT_IN).getItem().getCount() == 1
                && menu.getSlot(StockStoreMenu.SLOT_OUT).getItem().is(dieselFluid.getBucket()), Component.literal("an empty bucket drains it"));
        helper.assertFalse(menu.transfer(), Component.literal("and there's nothing for the second"));
        // It holds four buckets and a bit: a fifth doesn't go in.
        vehicle.setFluid(dieselFluid, 4000);
        menu.getSlot(StockStoreMenu.SLOT_IN).set(new ItemStack(dieselFluid.getBucket()));
        menu.getSlot(StockStoreMenu.SLOT_OUT).set(ItemStack.EMPTY);
        helper.assertTrue(!menu.transfer() && vehicle.fluidAmount() == 4000, Component.literal("a fifth bucket doesn't fit"));
        menu.getSlot(StockStoreMenu.SLOT_IN).set(ItemStack.EMPTY);

        // Saved with what's in the tank.
        Vehicle saved = Vehicle.CODEC.parse(NbtOps.INSTANCE, Vehicle.CODEC.encodeStart(NbtOps.INSTANCE, vehicle).getOrThrow()).getOrThrow();
        helper.assertTrue(saved.fluid() == dieselFluid && saved.fluidAmount() == 4000, Component.literal("the fuel is saved, got " + saved.fluidAmount()));

        // Off, it burns nothing. The engine key starts it: three seconds of cranking, burning nothing yet, and then it
        // idles, whichever way the reverser is. The key again stops it.
        vehicle.setControls(0, 1, Vehicle.NOTCHES);
        train.tick(level.registryAccess(), graph, trains);
        helper.assertTrue(vehicle.using() == 0 && vehicle.engine() == Vehicle.ENGINE_OFF && engine.startTicks() == 60, Component.literal("off, it burns nothing"));
        locomotive.ignition();
        helper.assertValueEqual(vehicle.engine(), Vehicle.ENGINE_STARTING, Component.literal("the engine, after the key"));
        for (int tick = 0; tick < 59; tick++) {
            train.tick(level.registryAccess(), graph, trains);
            // The key does nothing while it's cranking.
            locomotive.ignition();
            helper.assertTrue(vehicle.engine() == Vehicle.ENGINE_STARTING && vehicle.using() == 0, Component.literal("cranking, on tick " + tick));
        }
        train.tick(level.registryAccess(), graph, trains);
        helper.assertTrue(vehicle.engine() == Vehicle.ENGINE_RUNNING && near(vehicle.using(), 15) && vehicle.output() == 0,
                Component.literal("after three seconds it idles on 15 mB an hour, got " + vehicle.using()));
        // From cold it starts to warm, at an idle five minutes' worth a tick, and it's idling.
        helper.assertTrue(Math.abs(vehicle.warmth() - 1 / 6000.0) < 1e-9 && vehicle.idled() == 1, Component.literal("a tick's warming, idling: " + vehicle.warmth()));
        helper.assertValueEqual(Vehicle.CODEC.parse(NbtOps.INSTANCE, Vehicle.CODEC.encodeStart(NbtOps.INSTANCE, vehicle).getOrThrow()).getOrThrow().engine(),
                Vehicle.ENGINE_RUNNING, Component.literal("the engine, saved running"));
        vehicle.setControls(0, 0, Vehicle.NOTCHES);
        train.tick(level.registryAccess(), graph, trains);
        helper.assertTrue(near(vehicle.using(), 15) && vehicle.idled() == 2, Component.literal("in neutral it idles too"));
        locomotive.ignition();
        double warm = vehicle.warmth();
        train.tick(level.registryAccess(), graph, trains);
        helper.assertTrue(vehicle.engine() == Vehicle.ENGINE_OFF && vehicle.using() == 0, Component.literal("the key again stops it"));
        helper.assertTrue(vehicle.warmth() < warm && vehicle.idled() == 0, Component.literal("off, it cools, and isn't idling"));
        vehicle.start(0);
        vehicle.setWarmth(0);
        // The last notch: it pulls away, burning more as its generator is loaded, and never more than flat out.
        vehicle.setControls(Vehicle.NOTCHES, 1, 0);
        train.tick(level.registryAccess(), graph, trains);
        double first = vehicle.using(), most = first;
        for (int tick = 0; tick < 60; tick++) {
            train.tick(level.registryAccess(), graph, trains);
            most = Math.max(most, vehicle.using());
            helper.assertTrue(vehicle.using() <= 341 + 1e-6 && vehicle.output() <= 1119000 + 1e-6, Component.literal("no more than flat out, got " + vehicle.using()));
        }
        // Working, it warms faster than idling (which would be 0.01 by now), and isn't idling. Its warmth is saved.
        helper.assertTrue(vehicle.warmth() > 0.03 && vehicle.idled() == 0, Component.literal("a few seconds' work warms it to " + vehicle.warmth()));
        helper.assertTrue(Math.abs(Vehicle.CODEC.parse(NbtOps.INSTANCE, Vehicle.CODEC.encodeStart(NbtOps.INSTANCE, vehicle).getOrThrow()).getOrThrow().warmth()
                - vehicle.warmth()) < 1e-9, Component.literal("its warmth is saved"));
        helper.assertTrue(train.speed() > 2 && first > 15 * 900 / 315.0 && most > 2 * first, Component.literal("it pulls away, loading up: from " + first + " to " + most
                + " mB an hour, at " + train.speed()));
        // A notch pulls only as fast as its own speed: beyond it the engine turns over unloaded.
        helper.assertTrue(Train.run(vehicle, engine, 29) == 0 && near(vehicle.using(), 15 * 900 / 315.0) && vehicle.output() == 0,
                Component.literal("past the notch's speed it's unloaded, got " + vehicle.using()));
        // And so it does opened up in neutral: it turns as fast as the notch has it, and pulls nothing.
        vehicle.setControls(Vehicle.NOTCHES, 0, 0);
        helper.assertTrue(Train.run(vehicle, engine, 0) == 0 && near(vehicle.using(), 15 * 900 / 315.0) && vehicle.output() == 0 && vehicle.idled() == 0,
                Component.literal("in neutral in the last notch it's unloaded, got " + vehicle.using()));
        vehicle.setControls(Vehicle.NOTCHES, 1, 0);

        // The last mB: it runs the tank dry, and stops pulling.
        vehicle.setFluid(dieselFluid, 1);
        int ticks = 0;
        while (vehicle.fluidAmount() > 0 && ticks++ < 2400) {
            train.tick(level.registryAccess(), graph, trains);
        }
        helper.assertTrue(vehicle.fluidAmount() == 0 && vehicle.fluid() == Fluids.EMPTY, Component.literal("the last of it is burnt"));
        helper.assertTrue(Train.run(vehicle, engine, 0) == 0 && vehicle.using() == 0 && vehicle.engine() == Vehicle.ENGINE_OFF,
                Component.literal("and dry, it stops and pulls nothing"));
        vehicle.setControls(0, 0, Vehicle.NOTCHES);
        run(helper, train, 4000);
        done(helper, vehicle);
    }

    // The DOT-111's tank is its load: 512,000 mB of any liquid, but not a gas, filled and drained through the same menu
    // as a locomotive's tank. What's in it is weight the train has to move: full, the 23,000 gallons (87,064 litres)
    // the real car carries.
    static void tankCarTank(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        StockDefinition definition = ModRegistries.stock(level.registryAccess(), TANK_CAR);
        helper.assertTrue(definition != null && definition.tank().isPresent() && definition.tank().get().capacity() == 512000 && near(definition.tank().get().volume(), 87064)
                && definition.store(StockDefinition.Hold.TANK).equals(definition.tank()) && definition.store(StockDefinition.Hold.BUNKER).isEmpty()
                && definition.store(StockDefinition.Hold.BATTERY).isEmpty(), Component.literal("the tank car's tank, and nothing else"));
        Fluid diesel = BuiltInRegistries.FLUID.getValue(Identifier.parse("arcforge:diesel"));
        helper.assertTrue(definition.holds(Fluids.WATER) && definition.holds(Fluids.LAVA) && definition.holds(diesel) && !definition.holds(Fluids.EMPTY),
                Component.literal("it takes any liquid"));
        BuiltInRegistries.FLUID.stream().filter(GasRegistry::isGas).findFirst().ifPresent(gas ->
                helper.assertFalse(definition.holds(gas), Component.literal("but not a gas: " + BuiltInRegistries.FLUID.getKey(gas))));
        helper.assertTrue(mp15dc(helper).holds(diesel) && !mp15dc(helper).holds(Fluids.WATER), Component.literal("a locomotive's tank takes only what it runs on"));

        line(helper, 0, 55, 1);
        TrackGraph graph = TrackGraph.get(level);
        Trains trains = Trains.get(level);
        Vehicle vehicle = place(helper, TANK_CAR, new BlockPos(13, 2, 1), EAST);
        StockEntity stock = entity(helper, vehicle);
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        Vec3d by = vehicle.pose().point(new Vec3d(50, 0, 0));
        player.setPos(by.x(), by.y(), by.z());
        helper.assertTrue(stock.storeReached(player, StockDefinition.Hold.TANK) && !stock.storeReached(player, StockDefinition.Hold.BUNKER)
                && !stock.useStore(player, StockDefinition.Hold.BATTERY), Component.literal("its tank is opened from beside it, and it has no other store"));
        StockStoreMenu menu = new StockStoreMenu(1, player.getInventory(), stock, StockDefinition.Hold.TANK);
        menu.getSlot(StockStoreMenu.SLOT_IN).set(new ItemStack(Items.WATER_BUCKET));
        helper.assertTrue(menu.transfer() && vehicle.fluid() == Fluids.WATER && vehicle.fluidAmount() == 1000
                && menu.getSlot(StockStoreMenu.SLOT_OUT).getItem().is(Items.BUCKET), Component.literal("a bucket of water goes in, got " + vehicle.fluidAmount()));
        menu.getSlot(StockStoreMenu.SLOT_IN).set(new ItemStack(Items.LAVA_BUCKET));
        helper.assertTrue(!menu.transfer() && vehicle.fluidAmount() == 1000, Component.literal("lava doesn't go in on top of it"));
        menu.getSlot(StockStoreMenu.SLOT_IN).set(ItemStack.EMPTY);
        helper.assertTrue(near(vehicle.load(), 1000) && near(definition.tank().get().litres() * 512, 87.064),
                Component.literal("a bucket of water is a tonne where a mB is a litre, and 170 kg here, got " + vehicle.load()));

        // Full of water it's 87 t heavier, and the air slows it less than it slows the empty car.
        Train train = vehicle.train();
        vehicle.setControls(0, 0, 0);
        vehicle.setFluid(Fluids.WATER, 512000);
        Vehicle saved = Vehicle.CODEC.parse(NbtOps.INSTANCE, Vehicle.CODEC.encodeStart(NbtOps.INSTANCE, vehicle).getOrThrow()).getOrThrow();
        helper.assertTrue(saved.fluid() == Fluids.WATER && saved.fluidAmount() == 512000, Component.literal("its load is saved"));
        train.setSpeed(10);
        for (int tick = 0; tick < 20; tick++) {
            train.tick(level.registryAccess(), graph, trains);
        }
        double full = train.speed();
        vehicle.setFluid(Fluids.EMPTY, 0);
        train.setSpeed(10);
        for (int tick = 0; tick < 20; tick++) {
            train.tick(level.registryAccess(), graph, trains);
        }
        helper.assertTrue(full > train.speed() + 0.005 && train.speed() > 9.9, Component.literal("full it runs on further: " + full + " against " + train.speed()));
        train.setSpeed(0);
        vehicle.setControls(0, 0, Vehicle.NOTCHES);
        done(helper, vehicle);
    }

    // The DOT-112 is a pressure car, rolling stock as the DOT-111 is, on the same trucks set further apart, with a
    // ladder up each side. Its tank is its load too: 750,000 mB of any gas, but not a liquid, filled and drained through
    // the same menu from what holds gas (a Gas Cartridge). A gas has no weight of its own to go by, so the tank says
    // what a litre of its load weighs: full, the 33,700 gallons (127,568 litres) of liquefied petroleum gas the real
    // car carries, 65 t.
    static void pressureCarTank(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        StockDefinition definition = ModRegistries.stock(level.registryAccess(), PRESSURE_CAR);
        helper.assertTrue(definition != null && definition.kind() == StockDefinition.Kind.ROLLING_STOCK && definition.engine().isEmpty() && definition.cab().isEmpty(),
                Component.literal("the pressure car is rolling stock"));
        checkModel(helper, definition, false);
        StockModel.Piece body = model(helper, definition).body();
        helper.assertValueEqual(body.ladders().size(), 2, Component.literal("the pressure car's ladders"));
        double px = StockDefinition.PX, halfWidth = StockCollision.HALF_WIDTH, height = 1.8;
        StockCollision.Ladder left = null;
        for (StockCollision.Ladder ladder : body.ladders()) {
            // Its eighth rung, in over the tank's shoulder, is too far in from the seventh to be the ladder's: it's a
            // bar to step on.
            helper.assertTrue(ladder.heights().length == 7 && ladder.axis() == 0 && Math.abs(ladder.space().minY() - 17.55 * px) < 1e-4
                    && Math.abs(ladder.space().maxY() - 70 * px) < 1e-4, Component.literal("a ladder of seven rungs up its side, got " + ladder.heights().length + " in " + ladder.space()));
            left = ladder.out() < 0 ? ladder : left;
        }
        helper.assertTrue(left != null, Component.literal("one on the left"));
        // Up the left ladder from the ground, holding forward at it: up its rungs, in over the tank's shoulder and onto
        // the running board on top. Its foot is under the tank's belly and it leans out round it: it holds them out
        // as far as it is at their head, so the tank's side isn't in their way.
        Vec3d at = new Vec3d(-46 * px, -5 * px, -88.3 * px);
        boolean standing = true;
        double rise = 0;
        int ticks = 0;
        for (; ticks < 400 && !(standing && at.y() > 81 * px); ticks++) {
            StockCollision.Hold hold = StockCollision.hold(left, at, halfWidth, height);
            StockCollision.Move move = StockCollision.move(body.boxes(), at, halfWidth, height, new Vec3d(0.1, rise, 0), standing || hold != null);
            at = at.add(move.moved());
            standing = move.landed();
            if (at.y() <= -5 * px) {
                at = new Vec3d(at.x(), -5 * px, at.z());
                standing = true;
            }
            hold = StockCollision.hold(left, at, halfWidth, height);
            if (hold != null) {
                at = hold.at();
            }
            rise = hold != null && hold.against() ? 0.15 : standing ? -0.0784 : Math.max(rise - 0.08, hold != null ? -0.15 : -3);
        }
        helper.assertTrue(standing && at.y() > 81 * px && at.x() > -24 * px, Component.literal("up the ladder to the top in " + ticks + " ticks, at " + at));
        helper.assertTrue(body.boxes().stream().anyMatch(box -> box.maxZ() - box.minZ() > 8 && Math.abs(box.maxY() - 81.2 * px) < 1e-3 && box.maxX() < 14 * px),
                Component.literal("the tank's top is solid along its middle"));
        helper.assertTrue(body.boxes().stream().anyMatch(box -> box.maxZ() - box.minZ() > 8 && Math.abs(box.minX() - 8.4 * px) < 1e-3 && box.maxY() > 81.2 * px),
                Component.literal("and so are the running boards on it"));
        StockDefinition.Store tank = definition.tank().orElse(null);
        helper.assertTrue(tank != null && tank.capacity() == 750000 && near(tank.volume(), 127568) && tank.holds() == StockDefinition.Contents.GAS
                && definition.store(StockDefinition.Hold.BUNKER).isEmpty() && definition.store(StockDefinition.Hold.BATTERY).isEmpty(),
                Component.literal("the pressure car's tank, for gas, and nothing else"));
        StockDefinition liquids = ModRegistries.stock(level.registryAccess(), TANK_CAR);
        helper.assertTrue(liquids.tank().get().holds() == StockDefinition.Contents.LIQUID && liquids.tank().get().density().isEmpty(),
                Component.literal("the DOT-111's is for liquids, at their own weight"));

        // A Gas Cartridge with some gas in it: the first gas one takes.
        Item cartridge = BuiltInRegistries.ITEM.getValue(Identifier.parse("arcforge:wrought_gas_cartridge"));
        Fluid gas = null;
        ItemStack filled = ItemStack.EMPTY;
        for (Gas candidate : GasRegistry.all()) {
            ItemStacksResourceHandler one = new ItemStacksResourceHandler(1);
            one.set(0, ItemResource.of(new ItemStack(cartridge)), 1);
            ResourceHandler<FluidResource> held = ItemAccess.forHandlerIndexStrict(one, 0).getCapability(Capabilities.Fluid.ITEM);
            helper.assertTrue(held != null, Component.literal("a Gas Cartridge holds fluid, got " + cartridge));
            try (Transaction transaction = Transaction.openRoot()) {
                if (held.insert(FluidResource.of(candidate.fluid()), 1000, transaction) > 0) {
                    transaction.commit();
                    gas = candidate.fluid();
                    filled = one.getResource(0).toStack(1);
                    break;
                }
            }
        }
        helper.assertTrue(gas != null, Component.literal("a Gas Cartridge takes some gas"));
        helper.assertTrue(definition.holds(gas) && !definition.holds(Fluids.WATER) && !definition.holds(Fluids.LAVA) && !definition.holds(Fluids.EMPTY)
                && !liquids.holds(gas), Component.literal("it takes any gas, and no liquid"));
        helper.assertTrue(near(tank.weight(gas, 750000), 127568 * 0.51) && tank.weight(gas, 0) == 0 && tank.weight(Fluids.EMPTY, 1000) == 0
                && near(liquids.tank().get().weight(Fluids.WATER, 512000), 87064),
                Component.literal("full it carries 65 t whatever the gas, got " + tank.weight(gas, 750000)));

        line(helper, 0, 55, 1);
        TrackGraph graph = TrackGraph.get(level);
        Trains trains = Trains.get(level);
        Vehicle vehicle = place(helper, PRESSURE_CAR, new BlockPos(20, 2, 1), EAST);
        StockEntity stock = entity(helper, vehicle);
        helper.assertTrue(stock instanceof RollingStockEntity, Component.literal("rolling stock, got " + stock));
        List<Vec3d> axles = axlePoints(helper, vehicle);
        helper.assertTrue(Math.abs(axles.getFirst().x() - axles.getLast().x() - 2 * 184.28 / 16) < 1e-6, Component.literal("its axles are where its trucks put them"));
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        Vec3d by = vehicle.pose().point(new Vec3d(50, 0, 0));
        player.setPos(by.x(), by.y(), by.z());
        helper.assertTrue(stock.storeReached(player, StockDefinition.Hold.TANK), Component.literal("its tank is opened from beside it"));
        StockStoreMenu menu = new StockStoreMenu(1, player.getInventory(), stock, StockDefinition.Hold.TANK);
        menu.getSlot(StockStoreMenu.SLOT_IN).set(new ItemStack(Items.WATER_BUCKET));
        helper.assertTrue(!menu.transfer() && vehicle.fluidAmount() == 0 && menu.getSlot(StockStoreMenu.SLOT_IN).getItem().is(Items.WATER_BUCKET),
                Component.literal("a bucket of water doesn't go in"));
        menu.getSlot(StockStoreMenu.SLOT_IN).set(filled);
        helper.assertTrue(menu.transfer() && vehicle.fluid() == gas && vehicle.fluidAmount() > 0 && menu.getSlot(StockStoreMenu.SLOT_OUT).getItem().is(cartridge),
                Component.literal("a cartridge of gas does, got " + vehicle.fluidAmount() + " of " + BuiltInRegistries.FLUID.getKey(vehicle.fluid())));
        menu.getSlot(StockStoreMenu.SLOT_OUT).set(ItemStack.EMPTY);

        // Full it's 65 t heavier, and the air slows it less than it slows the empty car.
        Train train = vehicle.train();
        vehicle.setControls(0, 0, 0);
        vehicle.setFluid(gas, 750000);
        train.setSpeed(10);
        for (int tick = 0; tick < 20; tick++) {
            train.tick(level.registryAccess(), graph, trains);
        }
        double full = train.speed();
        vehicle.setFluid(Fluids.EMPTY, 0);
        train.setSpeed(10);
        for (int tick = 0; tick < 20; tick++) {
            train.tick(level.registryAccess(), graph, trains);
        }
        helper.assertTrue(full > train.speed() + 0.005 && train.speed() > 9.9, Component.literal("full it runs on further: " + full + " against " + train.speed()));
        train.setSpeed(0);
        vehicle.setControls(0, 0, Vehicle.NOTCHES);
        done(helper, vehicle);
    }

    // The covered hopper's load is items: 162 slots, three double chests' worth, opened as one big chest of nine rows
    // of eighteen over the player's inventory. The slots are the vehicle's own: saved with it, the same for everyone
    // who has it open, weight the train has to move (full, the 91 t the real car carries), and dropped when the car is
    // destroyed.
    static void coveredHopperCargo(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        StockDefinition definition = ModRegistries.stock(level.registryAccess(), COVERED_HOPPER);
        helper.assertTrue(definition != null && definition.kind() == StockDefinition.Kind.ROLLING_STOCK && definition.engine().isEmpty() && definition.cab().isEmpty(),
                Component.literal("the covered hopper is rolling stock"));
        checkModel(helper, definition, false);
        StockModel.Piece body = model(helper, definition).body();
        helper.assertTrue(body.boxes().stream().anyMatch(box -> box.maxZ() - box.minZ() > 8 && box.maxY() > 90 * StockDefinition.PX),
                Component.literal("its roof is solid, to walk on"));
        StockDefinition.Cargo cargo = definition.cargo().orElse(null);
        helper.assertTrue(cargo != null && cargo.slots() == 162 && cargo.columns() == 18 && cargo.rows() == 9 && cargo.load() == 91100
                && definition.tank().isEmpty() && definition.store(StockDefinition.Hold.TANK).isEmpty(), Component.literal("three double chests of slots and no tank, got " + cargo));
        helper.assertTrue(near(cargo.weight(162), 91100) && cargo.weight(0) == 0 && near(cargo.weight(81), 45550) && near(cargo.weight(500), 91100),
                Component.literal("it weighs the share of its load that its slots are full"));
        StockDefinition.Cargo chest = new StockDefinition.Cargo("cargo", cargo.box(), 27, 0), wide = new StockDefinition.Cargo("cargo", cargo.box(), 100, 0);
        helper.assertTrue(chest.columns() == 9 && chest.rows() == 3 && wide.columns() == 12 && wide.rows() == 9, Component.literal("fewer slots stand in narrower rows"));
        helper.assertTrue(ModRegistries.stock(level.registryAccess(), TANK_CAR).cargo().isEmpty(), Component.literal("a tank car has no cargo"));

        line(helper, 0, 55, 1);
        TrackGraph graph = TrackGraph.get(level);
        Trains trains = Trains.get(level);
        Vehicle vehicle = place(helper, COVERED_HOPPER, new BlockPos(20, 2, 1), EAST);
        StockEntity stock = entity(helper, vehicle);
        helper.assertTrue(stock instanceof RollingStockEntity, Component.literal("rolling stock, got " + stock));
        List<Vec3d> axles = axlePoints(helper, vehicle);
        helper.assertTrue(Math.abs(axles.getFirst().x() - axles.getLast().x() - 2 * 153.72 / 16) < 1e-6, Component.literal("its axles are where its trucks put them"));
        Player player = helper.makeMockPlayer(GameType.SURVIVAL), other = helper.makeMockPlayer(GameType.SURVIVAL);
        Vec3d by = vehicle.pose().point(new Vec3d(50, 0, 0)), far = vehicle.pose().point(new Vec3d(400, 0, 0));
        player.setPos(by.x(), by.y(), by.z());
        other.setPos(far.x(), far.y(), far.z());
        helper.assertTrue(stock.cargoReached(player) && !stock.cargoReached(other) && !stock.storeReached(player, StockDefinition.Hold.TANK),
                Component.literal("its cargo is opened from beside it, and it has no tank to open"));
        StockCargoMenu menu = new StockCargoMenu(1, player.getInventory(), stock, new StockCargo(stock, vehicle, cargo.slots()), cargo.columns());
        helper.assertTrue(menu.stillValid(player) && !menu.stillValid(other), Component.literal("and stays open while they're near"));

        // A big chest: nine rows of eighteen, and the player's inventory under the middle of them.
        helper.assertTrue(menu.cargoSlots() == 162 && menu.slots.size() == 162 + 36 && menu.columns() == 18 && menu.rows() == 9 && menu.width() == 338 && menu.height() == 276,
                Component.literal("162 slots and the player's 36 on a panel of 338 by 276, got " + menu.slots.size() + " on " + menu.width() + " by " + menu.height()));
        helper.assertTrue(menu.getSlot(0).x == 8 && menu.getSlot(0).y == 18 && menu.getSlot(17).x == 8 + 17 * 18 && menu.getSlot(18).x == 8 && menu.getSlot(18).y == 36
                && menu.getSlot(161).x == 8 + 17 * 18 && menu.getSlot(161).y == 18 + 8 * 18, Component.literal("its slots in rows of eighteen from the panel's edge"));
        helper.assertTrue(menu.getSlot(162).x == 89 && menu.getSlot(162).y == 194 && menu.getSlot(162 + 27).y == 252 && menu.getSlot(162 + 35).x == 89 + 8 * 18
                && menu.getSlot(0).x + 18 * 18 - menu.getSlot(162 + 8).x - 18 == menu.getSlot(162).x - menu.getSlot(0).x,
                Component.literal("the player's inventory under their middle, got " + menu.getSlot(162).x + ", " + menu.getSlot(162).y));
        StockCargoMenu small = new StockCargoMenu(2, other.getInventory(), stock, new net.minecraft.world.SimpleContainer(27), 9);
        helper.assertTrue(small.width() == 176 && small.height() == 168 && small.getSlot(0).x == 8 && small.getSlot(27).x == 8 && small.getSlot(27).y == 86,
                Component.literal("27 slots make a chest's panel, got " + small.width() + " by " + small.height()));

        // What's put in its slots is the vehicle's, any item in any slot.
        menu.getSlot(0).set(new ItemStack(Items.WHEAT, 64));
        menu.getSlot(161).set(new ItemStack(Items.DIAMOND_PICKAXE));
        helper.assertTrue(vehicle.cargo(0).is(Items.WHEAT) && vehicle.cargo(0).getCount() == 64 && vehicle.cargo(161).is(Items.DIAMOND_PICKAXE) && vehicle.cargo(5).isEmpty()
                && near(vehicle.cargoFull(), 2), Component.literal("a stack of wheat and a pickaxe are two slots' worth, got " + vehicle.cargoFull()));
        // Shift-clicked from the player's inventory it goes to the first slot with room, and back again from there.
        player.getInventory().setItem(9, new ItemStack(Items.ENDER_PEARL, 8));
        menu.quickMoveStack(player, 162);
        helper.assertTrue(vehicle.cargo(1).is(Items.ENDER_PEARL) && vehicle.cargo(1).getCount() == 8 && player.getInventory().getItem(9).isEmpty() && near(vehicle.cargoFull(), 2.5),
                Component.literal("half a stack of pearls is half a slot's worth, got " + vehicle.cargo(1) + " and " + vehicle.cargoFull()));
        menu.quickMoveStack(player, 161);
        helper.assertTrue(vehicle.cargo(161).isEmpty() && player.getInventory().contains(new ItemStack(Items.DIAMOND_PICKAXE)) && near(vehicle.cargoFull(), 1.5),
                Component.literal("the pickaxe comes back out, got " + vehicle.cargoFull()));
        // Someone else who opens it has the same items.
        other.setPos(by.x(), by.y(), by.z());
        StockCargoMenu second = new StockCargoMenu(3, other.getInventory(), stock, new StockCargo(stock, vehicle, cargo.slots()), cargo.columns());
        helper.assertTrue(second.getSlot(0).getItem() == vehicle.cargo(0) && second.getSlot(1).getItem().is(Items.ENDER_PEARL), Component.literal("it's one cargo, whoever opens it"));
        second.getSlot(1).remove(3);
        helper.assertTrue(menu.getSlot(1).getItem().getCount() == 5 && near(vehicle.cargoFull(), 1 + 5 / 16.0), Component.literal("what one takes the other sees gone"));

        // It's saved with the vehicle, slot by slot.
        var ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        Tag saved = Vehicle.CODEC.encodeStart(ops, vehicle).getOrThrow();
        Vehicle read = Vehicle.CODEC.parse(ops, saved).getOrThrow();
        helper.assertTrue(read.cargo(0).is(Items.WHEAT) && read.cargo(0).getCount() == 64 && read.cargo(1).is(Items.ENDER_PEARL) && read.cargo(1).getCount() == 5
                && read.cargo(2).isEmpty() && near(read.cargoFull(), vehicle.cargoFull()), Component.literal("its cargo is saved with it"));
        Vehicle empty = Vehicle.CODEC.parse(ops, Vehicle.CODEC.encodeStart(ops, new Vehicle(COVERED_HOPPER, vehicle.pose())).getOrThrow()).getOrThrow();
        helper.assertTrue(empty.cargoFull() == 0 && empty.cargo(0).isEmpty(), Component.literal("and an empty one is saved empty"));

        // Full it's 91 t heavier, and the air slows it less than it slows the empty car.
        Train train = vehicle.train();
        vehicle.setControls(0, 0, 0);
        for (int slot = 0; slot < cargo.slots(); slot++) {
            menu.getSlot(slot).set(new ItemStack(Items.WHEAT, 64));
        }
        helper.assertTrue(near(vehicle.cargoFull(), 162), Component.literal("full, got " + vehicle.cargoFull()));
        train.setSpeed(10);
        for (int tick = 0; tick < 20; tick++) {
            train.tick(level.registryAccess(), graph, trains);
        }
        double full = train.speed();
        for (int slot = 2; slot < cargo.slots(); slot++) {
            menu.getSlot(slot).set(ItemStack.EMPTY);
        }
        menu.getSlot(1).set(new ItemStack(Items.ENDER_PEARL, 5));
        train.setSpeed(10);
        for (int tick = 0; tick < 20; tick++) {
            train.tick(level.registryAccess(), graph, trains);
        }
        helper.assertTrue(full > train.speed() + 0.005 && train.speed() > 9.9, Component.literal("full it runs on further: " + full + " against " + train.speed()));
        train.setSpeed(0);
        vehicle.setControls(0, 0, Vehicle.NOTCHES);

        // Destroyed, it drops what's in it, and its menu shuts.
        AABB around = stock.getBoundingBox().inflate(3);
        helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, around).isEmpty(), Component.literal("nothing lying about before"));
        stock.discard();
        List<ItemEntity> dropped = level.getEntitiesOfClass(ItemEntity.class, around);
        // (Scattered in a few stacks, as a chest's are.)
        helper.assertTrue(dropped.stream().filter(item -> item.getItem().is(Items.WHEAT)).mapToInt(item -> item.getItem().getCount()).sum() == 64
                && dropped.stream().filter(item -> item.getItem().is(Items.ENDER_PEARL)).mapToInt(item -> item.getItem().getCount()).sum() == 5
                && dropped.stream().allMatch(item -> item.getItem().is(Items.WHEAT) || item.getItem().is(Items.ENDER_PEARL)),
                Component.literal("its wheat and its pearls are dropped, got " + dropped.stream().map(ItemEntity::getItem).toList()));
        helper.assertTrue(vehicle.cargoFull() == 0 && vehicle.cargo(0).isEmpty() && !menu.stillValid(player) && vehicle.entity() == null,
                Component.literal("and it's gone, empty"));
        dropped.forEach(ItemEntity::discard);
        helper.succeed();
    }

    // The boxcar is walked into. Its two doors slide along their tracks, each clear of its doorway when it's open and
    // in the way where it stands; behind them the sides have their doorways, and inside are a floor, lined sides and
    // ends and the roof overhead, all solid. Two steps hang under each doorway, to get in by from the ground. Its load
    // is items: 216 slots, four double chests' worth, in nine rows of twenty-four.
    static void boxcar(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        StockDefinition definition = ModRegistries.stock(level.registryAccess(), BOXCAR);
        helper.assertTrue(definition != null && definition.kind() == StockDefinition.Kind.ROLLING_STOCK && definition.engine().isEmpty() && definition.cab().isEmpty()
                && definition.tank().isEmpty(), Component.literal("the boxcar is rolling stock"));
        checkModel(helper, definition, false);
        StockDefinition.Cargo cargo = definition.cargo().orElse(null);
        helper.assertTrue(cargo != null && cargo.slots() == 216 && cargo.slots() == StockDefinition.Cargo.MAX_SLOTS && cargo.columns() == 24 && cargo.rows() == 9
                && cargo.load() == 71700, Component.literal("four double chests of slots, got " + cargo));
        helper.assertValueEqual(definition.doors().size(), 2, Component.literal("doors"));
        StockDefinition.Door right = definition.doors().get(0), left = definition.doors().get(1);
        helper.assertTrue(right.swing() == 0 && left.swing() == 0 && near(right.slide().z(), -64.41) && near(left.slide().z(), 64.41) && right.slide().x() == 0
                && right.angle(1) == 0 && near(right.slid(0.5).z(), -32.205) && right.ticks() == 30 && left.ticks() == 30,
                Component.literal("its doors slide, each a doorway's width, in a second and a half, got " + right + " and " + left));
        StockDefinition.Door cab = ModRegistries.stock(level.registryAccess(), MP15DC).doors().getFirst();
        helper.assertTrue(cab.swing() != 0 && cab.slide().length() == 0 && cab.ticks() == 8 && near(cab.angle(0.5), Math.toRadians(cab.swing()) / 2),
                Component.literal("a cab door swings, in 8 ticks, and doesn't slide, got " + cab));

        StockModel model = model(helper, definition);
        double px = StockDefinition.PX, halfWidth = StockCollision.HALF_WIDTH, height = 1.8, deck = 22.66 * px;
        StockCollision.Box rightDoor = model.doors().get(0).bounds(), leftDoor = model.doors().get(1).bounds();
        helper.assertTrue(rightDoor != null && leftDoor != null && rightDoor.minX() > 31.9 * px && leftDoor.maxX() < -31.9 * px && !model.doors().get(0).boxes().isEmpty()
                && !model.doors().get(1).boxes().isEmpty(), Component.literal("each door is a piece of its own, outside the posts, and solid, got " + rightDoor + " and " + leftDoor));
        // The car's parts with its doors shut, and with them open: slid to where they stand then.
        List<StockCollision.Box> shut = new ArrayList<>(model.body().boxes()), open = new ArrayList<>(model.body().boxes());
        for (int door = 0; door < 2; door++) {
            Vec3d slid = definition.doors().get(door).slid(1).scale(px);
            for (StockCollision.Box box : model.doors().get(door).boxes()) {
                shut.add(box);
                open.add(new StockCollision.Box(box.minX() + slid.x(), box.minY() + slid.y(), box.minZ() + slid.z(), box.maxX() + slid.x(), box.maxY() + slid.y(),
                        box.maxZ() + slid.z()));
            }
        }
        // From the ground beside the doorway: a shut door keeps them out, on its steps; through an open one they walk up
        // the steps onto the floor, and on across it to the other door.
        Vec3d beside = new Vec3d(45 * px, -5 * px, 0), in = new Vec3d(-0.1, -0.08, 0);
        Vec3d kept = walk(shut, beside, in, 40, halfWidth, height);
        helper.assertTrue(kept.x() - halfWidth > 32.3 * px && kept.y() > 8 * px, Component.literal("a shut door keeps them out, on its steps, got " + kept));
        Vec3d entered = walk(open, beside, in, 30, halfWidth, height);
        helper.assertTrue(entered.x() < 15 * px && entered.x() > -15 * px && about(entered.y(), 22.66),
                Component.literal("they walk in through an open one, up its steps, got " + entered));
        Vec3d across = walk(shut, new Vec3d(0, deck, 0), in, 30, halfWidth, height);
        helper.assertTrue(about(across.x() - halfWidth, -32) && about(across.y(), 22.66),
                Component.literal("a shut door keeps them in, on the floor, got " + across));
        // Inside: the lining at the side, the end sheet at the end, the roof overhead.
        Vec3d atSide = walk(shut, new Vec3d(0, deck, 80 * px), new Vec3d(0.1, -0.08, 0), 30, halfWidth, height);
        helper.assertTrue(about(atSide.x() + halfWidth, 29.6) && about(atSide.y(), 22.66), Component.literal("the side's lining is a wall, got " + atSide));
        Vec3d atEnd = walk(shut, new Vec3d(0, deck, 0), new Vec3d(0, -0.08, 0.25), 50, halfWidth, height);
        helper.assertTrue(about(atEnd.z() + halfWidth, 161.11) && about(atEnd.y(), 22.66), Component.literal("the end is a wall, got " + atEnd));
        StockCollision.Move up = StockCollision.move(shut, new Vec3d(0, deck, 0), halfWidth, height, new Vec3d(0, 5, 0), false);
        helper.assertTrue(up.blockedUp() && up.moved().y() > 2.4, Component.literal("the roof is overhead, well clear of a head, got " + up));

        // Its load is seen: 144 crates, as many there as it's full, from the ends towards the doors, and solid.
        StockDefinition.Goods goods = cargo.goods().orElse(null);
        helper.assertTrue(goods != null && goods.count() == 144 && model.goods().size() == 144
                && model.goods().stream().allMatch(crate -> crate.boxes().size() == 1 && crate.quads() == 6 && crate.solid().quads() == 6),
                Component.literal("144 crates, each a solid box, got " + goods + " and " + model.goods().size()));
        helper.assertTrue(cargo.goods(0) == 0 && cargo.goods(0.01) == 1 && cargo.goods(1.5) == 1 && cargo.goods(1.6) == 2 && cargo.goods(108) == 72
                && cargo.goods(215.9) == 144 && cargo.goods(216) == 144 && cargo.goods(500) == 144 && definition.cargo().get().goods().isPresent()
                && ModRegistries.stock(level.registryAccess(), COVERED_HOPPER).cargo().get().goods(100) == 0,
                Component.literal("as many crates as it's full: one with anything in it, all when it's full"));
        StockCollision.Box first = model.goods().get(0).boxes().getFirst(), second = model.goods().get(9).boxes().getFirst(), last = model.goods().get(143).boxes().getFirst();
        helper.assertTrue(first.minZ() < -150 * px && about(first.minY(), 22.66) && second.maxZ() > 150 * px && Math.abs(last.minZ() + last.maxZ()) < 25 * px
                && last.maxY() < 80 * px && last.minY() > 55 * px, Component.literal("the first at the front end on the floor, the next row at the rear, the last by the doors on top, got "
                + first + ", " + second + " and " + last));
        List<StockCollision.Box> full = new ArrayList<>(open), half = new ArrayList<>(open);
        for (int crate = 0; crate < 144; crate++) {
            full.addAll(model.goods().get(crate).boxes());
            if (crate < 72) {
                half.addAll(model.goods().get(crate).boxes());
            }
        }
        Vec3d crowded = walk(full, beside, in, 30, halfWidth, height);
        helper.assertTrue(crowded.x() - halfWidth > 27 * px, Component.literal("full, there's no room in the doorway, got " + crowded));
        Vec3d room = walk(half, beside, in, 30, halfWidth, height);
        helper.assertTrue(Math.abs(room.x()) < 15 * px && about(room.y(), 22.66), Component.literal("half full, they still walk in, got " + room));
        Vec3d stacked = walk(half, new Vec3d(0, 22.66 * px, 0), new Vec3d(0, -0.08, 0.25), 50, halfWidth, height);
        helper.assertTrue(stacked.z() < 85 * px && stacked.z() > 60 * px, Component.literal("and are stopped by the crates, got " + stacked));

        // On the track: its cargo is a chest of twenty-four by nine, and its doors are worked from beside them and
        // from inside, not from far off.
        line(helper, 0, 55, 1);
        Vehicle vehicle = place(helper, BOXCAR, new BlockPos(20, 2, 1), EAST);
        StockEntity stock = entity(helper, vehicle);
        Player player = helper.makeMockPlayer(GameType.SURVIVAL), other = helper.makeMockPlayer(GameType.SURVIVAL);
        Vec3d by = vehicle.pose().point(new Vec3d(50, 0, 0)), far = vehicle.pose().point(new Vec3d(400, 0, 0)), within = vehicle.pose().point(new Vec3d(0, 23, 40));
        player.setPos(by.x(), by.y(), by.z());
        other.setPos(far.x(), far.y(), far.z());
        StockCargoMenu menu = new StockCargoMenu(1, player.getInventory(), stock, new StockCargo(stock, vehicle, cargo.slots()), cargo.columns());
        helper.assertTrue(menu.stillValid(player) && !menu.stillValid(other) && menu.cargoSlots() == 216 && menu.slots.size() == 216 + 36 && menu.columns() == 24
                && menu.rows() == 9 && menu.width() == 446 && menu.height() == 276,
                Component.literal("216 slots and the player's 36 on a panel of 446 by 276, got " + menu.slots.size() + " on " + menu.width() + " by " + menu.height()));
        helper.assertTrue(menu.getSlot(0).x == 8 && menu.getSlot(23).x == 8 + 23 * 18 && menu.getSlot(24).x == 8 && menu.getSlot(215).x == 8 + 23 * 18
                && menu.getSlot(215).y == 18 + 8 * 18 && menu.getSlot(216).x == 143 && menu.getSlot(216).y == 194,
                Component.literal("its slots in rows of twenty-four, the player's inventory under their middle, got " + menu.getSlot(216).x + ", " + menu.getSlot(216).y));
        menu.getSlot(215).set(new ItemStack(Items.WHEAT, 64));
        helper.assertTrue(vehicle.cargo(215).is(Items.WHEAT) && near(vehicle.cargoFull(), 1) && near(cargo.weight(vehicle.cargoFull()), 71700.0 / 216),
                Component.literal("its last slot is the vehicle's, got " + vehicle.cargo(215)));
        menu.getSlot(215).set(ItemStack.EMPTY);
        helper.assertFalse(stock.useDoor(other, 0) || vehicle.doorOpen(0), Component.literal("a door isn't worked from far off"));
        helper.assertTrue(stock.useDoor(player, 0) && vehicle.doorOpen(0) && stock.doorOpen(0) && !vehicle.doorOpen(1), Component.literal("from beside it the right door opens"));
        player.setPos(within.x(), within.y(), within.z());
        helper.assertTrue(stock.useDoor(player, 1) && vehicle.doorOpen(1) && stock.useDoor(player, 0) && !vehicle.doorOpen(0),
                Component.literal("from inside the left door opens and the right one shuts"));
        done(helper, vehicle);
    }

    // The GP38-2 is a second diesel-electric, a road engine longer and stronger than the MP15DC, and fitted out as it
    // is: a cab that's a room, with a door in its front wall on the left and one in its back wall on the right, the
    // engineer's chair and the control stand with its five handles; a diesel tank under its frame; two exhaust stacks;
    // the dynamic brake's fan and two radiator fans on its roof; and a deck, steps and walkways to walk on.
    static void gp38(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        double px = StockDefinition.PX, halfWidth = StockCollision.HALF_WIDTH, height = 1.8;
        StockDefinition definition = ModRegistries.stock(level.registryAccess(), GP38_2);
        helper.assertTrue(definition != null && definition.kind() == StockDefinition.Kind.LOCOMOTIVE && definition.engine().isPresent()
                && definition.cab().isPresent(), Component.literal("the GP38-2 is a locomotive in the stock registry"));
        StockDefinition.Engine engine = definition.engine().get();
        helper.assertTrue(engine.diesel().isPresent() && engine.steam().isEmpty() && engine.electric().isEmpty() && engine.power() == 1491000
                && engine.diesel().get().tank().capacity() == 6435 && engine.exhausts().size() == 2 && engine.startTicks() == 60,
                Component.literal("a 2,000 hp diesel-electric with a 1,700 gallon tank and two stacks, got " + engine));
        Fluid diesel = BuiltInRegistries.FLUID.getValue(Identifier.parse("arcforge:diesel"));
        helper.assertTrue(definition.holds(diesel) && !definition.holds(Fluids.WATER) && near(Train.pull(engine, Vehicle.NOTCHES, 0), 278000),
                Component.literal("it burns diesel, and pulls 278 kN from a stand"));
        StockDefinition.Cab cab = definition.cab().get();
        helper.assertTrue(definition.doors().size() == 2 && cab.chair().isPresent() && cab.levers().size() == 8 && cab.exit().isPresent(),
                Component.literal("two doors, a chair and eight handles, got " + definition.doors() + " and " + cab));
        helper.assertTrue(cab.levers().stream().map(lever -> lever.group()).toList().equals(List.of("lever_throttle", "lever_reverser", "lever_brake", "lever_horn", "lever_bell",
                "lever_front_light", "lever_rear_light", "lever_ditch_lights")),
                Component.literal("the throttle, the reverser, the dynamic brake, the horn, the bell and the three light switches, got " + cab.levers()));
        helper.assertTrue(definition.fans().stream().map(fan -> fan.group()).toList().equals(List.of("fan_dynamic_brake", "fan_radiator_0", "fan_radiator_1")),
                Component.literal("the dynamic brake's fan and two radiator fans, got " + definition.fans()));

        // Its model has them, each a piece on its own: the doors in their walls, the chair on the floor about its post,
        // the handles out of the stand's faces, the fans' rotors in their shrouds; and glass in its windows.
        StockModel model = model(helper, definition);
        StockCollision.Box front = model.doors().get(0).bounds(), rear = model.doors().get(1).bounds(), chair = model.chair().bounds();
        helper.assertTrue(front != null && near(front.minX(), -32 * px) && near(front.maxX(), -20 * px) && near(front.minY(), 49.5 * px)
                && near(front.maxY(), 82.5 * px) && near(front.minZ(), -127 * px) && near(front.maxZ(), -126 * px), Component.literal("the front door, got " + front));
        helper.assertTrue(rear != null && near(rear.minX(), 20 * px) && near(rear.maxX(), 32 * px) && near(rear.minZ(), -86 * px) && near(rear.maxZ(), -85 * px),
                Component.literal("the rear door, got " + rear));
        helper.assertTrue(chair != null && near(chair.minY(), 49.5 * px) && chair.minX() < 24 * px && chair.maxX() > 24 * px && chair.minZ() < -107 * px
                && chair.maxZ() > -107 * px, Component.literal("the chair stands on the floor about its post, got " + chair));
        // The throttle, the reverser and the dynamic brake are on the controller, the stand's front two thirds; the horn
        // and the bell on the face of the tall box behind it, the horn over the bell.
        helper.assertTrue(model.levers().size() == 8 && model.levers().stream().allMatch(lever -> lever.bounds() != null && lever.bounds().minX() > 8 * px
                && lever.bounds().maxX() < 20 * px), Component.literal("the eight handles are out of the stand's faces"));
        helper.assertTrue(model.levers().subList(0, 3).stream().allMatch(lever -> lever.bounds().maxZ() < -111 * px),
                Component.literal("the throttle, the reverser and the dynamic brake are on the controller"));
        StockCollision.Box horn = model.levers().get(3).bounds(), bell = model.levers().get(4).bounds();
        helper.assertTrue(horn.minZ() > -111 * px && horn.maxZ() < -104 * px && bell.minZ() > -111 * px && bell.maxZ() < -104 * px && horn.minY() > bell.maxY() + 8 * px,
                Component.literal("the horn over the bell on the tall box's face, got " + horn + " and " + bell));
        // Each fan's rotor is about the upright it's spun on, down in its shroud under the guard.
        helper.assertTrue(model.fans().size() == 3, Component.literal("three fans in the model, got " + model.fans().size()));
        for (int fan = 0; fan < 3; fan++) {
            StockCollision.Box rotor = model.fans().get(fan).bounds();
            helper.assertTrue(rotor != null && near((rotor.minX() + rotor.maxX()) / 2, 0) && near((rotor.minZ() + rotor.maxZ()) / 2, new double[] {20, 110, 140}[fan] * px)
                    && rotor.maxX() - rotor.minX() > 20 * px && rotor.minY() > 94 * px && rotor.maxY() < 97.4 * px,
                    Component.literal("the rotor " + definition.fans().get(fan).group() + " about its hub, under its guard, got " + rotor));
        }
        helper.assertTrue(model.body().open().quads() > 0 && model.doors().get(0).open().quads() > 0 && model.doors().get(1).open().quads() > 0,
                Component.literal("the windows have their glass, the doors' too"));

        // Walking on it. From the ground beside the front left steps: up the three treads and onto the end platform.
        List<StockCollision.Box> open = new ArrayList<>(model.body().boxes());
        open.addAll(model.chair().boxes());
        List<StockCollision.Box> shut = new ArrayList<>(open);
        model.doors().forEach(door -> shut.addAll(door.boxes()));
        Vec3d platform = walk(shut, new Vec3d(-42 * px, -5 * px, -172 * px), new Vec3d(0.1, -0.08, 0), 33, halfWidth, height);
        helper.assertTrue(near(platform.y(), 34.5 * px) && platform.x() > 0, Component.literal("up the end steps and across the platform before the short hood, at " + platform));
        // Round the short hood's corner from the platform is the left walkway; and behind the long hood's end the rear
        // platform is walked across too.
        Vec3d round = walk(shut, new Vec3d(-22.5 * px, 34.5 * px, -172 * px), new Vec3d(0, -0.08, 0.125), 6, halfWidth, height);
        helper.assertTrue(near(round.y(), 34.5 * px) && near(round.z(), -160 * px), Component.literal("round the short hood onto the walkway, at " + round));
        Vec3d behindHood = walk(shut, new Vec3d(-22.5 * px, 34.5 * px, 172 * px), new Vec3d(0.1, -0.08, 0), 28, halfWidth, height);
        helper.assertTrue(near(behindHood.y(), 34.5 * px) && behindHood.x() > 15 * px, Component.literal("across the platform behind the long hood, at " + behindHood));
        // Along the left walkway beside the short hood: up the step and onto the battery box, to the front door. Shut,
        // it stops them at its face; open, they walk in onto the cab's floor.
        Vec3d walkway = new Vec3d(-25.5 * px, 34.5 * px, -160 * px);
        Vec3d atFront = walk(shut, walkway, new Vec3d(0, -0.08, 0.25), 12, halfWidth, height);
        helper.assertTrue(near(atFront.y(), 49 * px) && near(atFront.z(), -127 * px - halfWidth), Component.literal("the shut front door is in the way, at " + atFront));
        Vec3d inFront = walk(open, walkway, new Vec3d(0, -0.08, 0.25), 10, halfWidth, height);
        helper.assertTrue(near(inFront.y(), 49.5 * px) && inFront.z() > -122 * px, Component.literal("open, they walk in at the front, at " + inFront));
        // Behind the cab on the right: up the two steps to the back door, and in.
        Vec3d behind = new Vec3d(25.5 * px, 34.5 * px, -60 * px);
        Vec3d atRear = walk(shut, behind, new Vec3d(0, -0.08, -0.25), 10, halfWidth, height);
        helper.assertTrue(near(atRear.y(), 44.5 * px) && near(atRear.z(), -85 * px + halfWidth), Component.literal("the shut rear door is in the way, at " + atRear));
        Vec3d inRear = walk(open, behind, new Vec3d(0, -0.08, -0.25), 8, halfWidth, height);
        helper.assertTrue(near(inRear.y(), 49.5 * px) && near(inRear.z(), -92 * px), Component.literal("open, they walk in at the back, at " + inRear));
        // Inside: the ceiling 33 px over the floor, and the control stand in the way.
        Vec3d inside = new Vec3d(-10 * px, 49.5 * px, -95 * px);
        StockCollision.Move up = StockCollision.move(shut, inside, halfWidth, height, new Vec3d(0, 2, 0), false);
        helper.assertTrue(up.blockedUp() && near(up.moved().y(), 33 * px - height), Component.literal("the ceiling is 33 px over the floor, got " + up));
        StockCollision.Move stand = StockCollision.move(shut, new Vec3d(-8 * px, 49.5 * px, -115 * px), halfWidth, height, new Vec3d(1, -0.08, 0), true);
        helper.assertTrue(stand.blockedX() && near(stand.moved().x(), 8 * px - halfWidth) && near(stand.moved().y(), 0), Component.literal("the control stand is in the way, got " + stand));
        // On the long hood's roof the fans are walked over on their guards as the roof is: up onto the first radiator
        // fan, on across the second; and onto the dynamic brake's. None of them is a ladder: the GP38-2 has none.
        Vec3d overFan = walk(shut, new Vec3d(7 * px, 99 * px, 85 * px), new Vec3d(0, -0.08, 0.1), 16, halfWidth, height);
        helper.assertTrue(near(overFan.y(), 98 * px) && near(overFan.z(), 110.6 * px), Component.literal("over the first radiator fan on its guard, at " + overFan));
        Vec3d overFans = walk(shut, new Vec3d(7 * px, 99 * px, 85 * px), new Vec3d(0, -0.08, 0.1), 34, halfWidth, height);
        helper.assertTrue(near(overFans.y(), 98 * px) && near(overFans.z(), 139.4 * px), Component.literal("on over the second radiator fan, at " + overFans));
        Vec3d overBrake = walk(shut, new Vec3d(7 * px, 99 * px, 0), new Vec3d(0, -0.08, 0.1), 12, halfWidth, height);
        helper.assertTrue(near(overBrake.y(), 98 * px) && near(overBrake.z(), 18.7 * px), Component.literal("over the dynamic brake's fan on its guard, at " + overBrake));
        helper.assertValueEqual(model.body().ladders().size(), 0, Component.literal("the GP38-2's ladders"));
        // The throttle is looked at from the chair with nothing in the way, and not through the side wall or its window.
        List<StockCollision.Box> walls = new ArrayList<>(model.body().boxes());
        model.doors().forEach(door -> walls.addAll(door.boxes()));
        StockCollision.Box throttle = model.levers().get(cab.levers().indexOf(cab.lever(StockDefinition.Control.THROTTLE).orElseThrow())).bounds();
        Vec3d grip = new Vec3d(throttle.maxX() - px, (throttle.minY() + throttle.maxY()) / 2, (throttle.minZ() + throttle.maxZ()) / 2);
        Vec3d seated = new Vec3d(24 * px, 79 * px, -107 * px), outside = new Vec3d(45 * px, 76 * px, -106 * px);
        helper.assertTrue(StockCollision.meets(walls, seated, grip.subtract(seated).normalize(), null) > grip.distanceTo(seated) - px,
                Component.literal("nothing between the chair and the throttle"));
        helper.assertTrue(StockCollision.meets(walls, outside, grip.subtract(outside).normalize(), null) < grip.distanceTo(outside) - 4 * px,
                Component.literal("the side wall's window between a player outside and the throttle"));

        // On the track it's driven as the MP15DC is: started, in the last notch it pulls away, burning no more than its
        // engine does flat out.
        line(helper, 0, 55, 1);
        TrackGraph graph = TrackGraph.get(level);
        Trains trains = Trains.get(level);
        Vehicle vehicle = place(helper, GP38_2, new BlockPos(16, 2, 1), EAST);
        helper.assertTrue(entity(helper, vehicle) instanceof LocomotiveEntity, Component.literal("its entity is a locomotive's"));
        vehicle.setFluid(diesel, 6435);
        vehicle.start(0);
        Train train = vehicle.train();
        vehicle.setControls(0, 0, 0);
        train.tick(level.registryAccess(), graph, trains);
        helper.assertTrue(near(vehicle.using(), 20) && train.speed() == 0, Component.literal("it idles on 20 mB an hour, got " + vehicle.using()));
        vehicle.setControls(Vehicle.NOTCHES, 1, 0);
        for (int tick = 0; tick < 40; tick++) {
            train.tick(level.registryAccess(), graph, trains);
            helper.assertTrue(vehicle.using() <= 455 + 1e-6 && vehicle.output() <= 1491000 + 1e-6, Component.literal("no more than flat out, got " + vehicle.using()));
        }
        helper.assertTrue(train.speed() > 2 && vehicle.using() > 20 * 900 / 315.0, Component.literal("it pulls away, at " + train.speed() + " on " + vehicle.using()));
        train.setSpeed(0);
        vehicle.setControls(0, 0, Vehicle.NOTCHES);
        done(helper, vehicle);
    }

    // The SD9043MAC is the biggest of the diesel-electrics: a wide-cab road engine on two three-axle trucks. Its cab is
    // a room as the others' are, high over the walkway, with a door in its back wall on the right, reached along the
    // raised walk beside the equipment hood, and one in the nose's right front face, off the front platform, into a
    // passage through the nose and up a stairwell in the cab's floor; its windshield is glass in two leaning panes; and
    // it has one exhaust stack.
    static void sd9043mac(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        double px = StockDefinition.PX, halfWidth = StockCollision.HALF_WIDTH, height = 1.8;
        StockDefinition definition = ModRegistries.stock(level.registryAccess(), SD9043MAC);
        helper.assertTrue(definition != null && definition.kind() == StockDefinition.Kind.LOCOMOTIVE && definition.engine().isPresent()
                && definition.cab().isPresent(), Component.literal("the SD9043MAC is a locomotive in the stock registry"));
        StockDefinition.Engine engine = definition.engine().get();
        helper.assertTrue(engine.diesel().isPresent() && engine.power() == 3207000 && engine.diesel().get().tank().capacity() == 21955
                && engine.exhausts().size() == 1 && definition.trucks().front().axles().size() == 3 && definition.trucks().rear().axles().size() == 3,
                Component.literal("a 4,300 hp diesel-electric on two three-axle trucks, with a 5,800 gallon tank and one stack, got " + engine));
        Fluid diesel = BuiltInRegistries.FLUID.getValue(Identifier.parse("arcforge:diesel"));
        helper.assertTrue(definition.holds(diesel) && near(Train.pull(engine, Vehicle.NOTCHES, 0), 823000), Component.literal("it burns diesel, and pulls 823 kN from a stand"));
        StockDefinition.Cab cab = definition.cab().get();
        helper.assertTrue(definition.doors().size() == 2 && definition.doors().get(0).name().equals("rear_cab_door") && definition.doors().get(1).name().equals("nose_door")
                && cab.chair().isPresent() && cab.levers().size() == 8 && cab.exit().isPresent(),
                Component.literal("the cab's back door and the nose's, a chair and eight handles, got " + definition.doors() + " and " + cab));
        helper.assertTrue(cab.levers().stream().map(lever -> lever.group()).toList().equals(List.of("lever_throttle", "lever_reverser", "lever_brake", "lever_horn", "lever_bell",
                "lever_front_light", "lever_rear_light", "lever_ditch_lights")),
                Component.literal("the throttle, the reverser, the dynamic brake, the horn, the bell and the three light switches, got " + cab.levers()));
        helper.assertTrue(definition.fans().stream().map(fan -> fan.group()).toList().equals(List.of("fan_radiator_0", "fan_radiator_1", "fan_radiator_2", "fan_dynamic_brake")),
                Component.literal("three radiator fans and the dynamic brake's, got " + definition.fans()));

        // Its model has them, each a piece on its own, and its six wheelsets; and glass in its windows and windshield.
        StockModel model = model(helper, definition);
        StockCollision.Box rear = model.doors().get(0).bounds(), chair = model.chair().bounds();
        helper.assertTrue(rear != null && near(rear.minX(), 20.4 * px) && near(rear.maxX(), 31.5 * px) && near(rear.minY(), 54.8 * px) && near(rear.maxY(), 94.8 * px)
                && near(rear.minZ(), -148.8 * px) && near(rear.maxZ(), -147.7 * px), Component.literal("the rear door, got " + rear));
        // (The nose's door is a plate standing proud of the nose's right front face, which stands at a slant: wider
        // than the passage behind it, and from the passage's sill to over the doorway's head.)
        StockCollision.Box nose = model.doors().get(1).bounds();
        helper.assertTrue(nose != null && near(nose.minX(), 3.5 * px) && nose.maxX() > 17.4 * px && nose.maxX() < 18 * px && near(nose.minY(), 38.8 * px)
                && near(nose.maxY(), 77.4 * px) && nose.minZ() > -235.5 * px && nose.minZ() < -235 * px && nose.maxZ() < -229 * px,
                Component.literal("the nose's door, got " + nose));
        helper.assertTrue(chair != null && near(chair.minY(), 54.8 * px) && chair.minX() < 20 * px && chair.maxX() > 20 * px && chair.minZ() < -187.5 * px
                && chair.maxZ() > -187.5 * px, Component.literal("the chair stands on the floor about its post, got " + chair));
        helper.assertTrue(model.levers().size() == 8 && model.levers().stream().allMatch(lever -> lever.bounds() != null),
                Component.literal("each of the eight handles is a piece of the model"));
        // The throttle, the reverser and the dynamic brake are on the controller, the front 14 px of the stand's 21:
        // the dynamic brake over the throttle and nearer the engineer, the reverser under the throttle. The horn's lever
        // and the bell's knob are on the face of the tall box by the engineer, its last 7 px, the horn over the bell.
        List<StockCollision.Box> handles = model.levers().stream().map(lever -> lever.bounds()).toList();
        helper.assertTrue(handles.subList(0, 3).stream().allMatch(handle -> handle.minX() > -2 * px && handle.maxX() < 13 * px && handle.maxZ() < -191.9 * px)
                && handles.get(2).minY() > handles.get(0).maxY() && handles.get(2).minZ() > handles.get(0).maxZ() && handles.get(1).maxY() < handles.get(0).minY(),
                Component.literal("the three handles are on the controller, the dynamic brake up and towards the engineer, got " + handles));
        helper.assertTrue(handles.subList(3, 5).stream().allMatch(handle -> handle.minX() > 1 * px && handle.maxX() < 6 * px && handle.minZ() > -191.9 * px
                && handle.maxZ() < -184.9 * px) && handles.get(3).minY() > handles.get(4).maxY(), Component.literal("the horn over the bell on the tall box's face, got " + handles));
        // Each fan's rotor is a piece too, about the upright the definition gives it, under its grille: three over
        // the radiators and one over the dynamic brake.
        double[] fans = {105.85, 138.45, 170.9, 212.2};
        helper.assertTrue(model.fans().size() == 4, Component.literal("four fans in the model, got " + model.fans().size()));
        for (int fan = 0; fan < 4; fan++) {
            StockCollision.Box rotor = model.fans().get(fan).bounds();
            helper.assertTrue(rotor != null && near((rotor.minX() + rotor.maxX()) / 2, 0) && near((rotor.minZ() + rotor.maxZ()) / 2, fans[fan] * px)
                    && rotor.maxX() - rotor.minX() > 23 * px && rotor.maxY() < 100.2 * px, Component.literal("fan " + fan + "'s rotor about its hub, got " + rotor));
        }
        helper.assertTrue(model.front().axles().size() == 3 && model.rear().axles().size() == 3 && model.front().axles().stream().allMatch(axle -> axle.bounds() != null),
                Component.literal("three wheelsets to a truck"));
        helper.assertTrue(model.body().open().quads() > 0 && model.doors().get(0).open().quads() > 0, Component.literal("the windows have their glass, the door's too"));
        helper.assertTrue(!model.doors().get(1).boxes().isEmpty() && model.doors().get(1).boxes().stream().allMatch(box -> box.maxZ() - box.minZ() < 2.5 * px),
                Component.literal("the nose's door is in the way where it stands and no further back, got " + model.doors().get(1).boxes()));

        // Walking on it. From the ground beside any of its four step wells: up the three treads and on, onto the
        // platform at that end, before the nose (the front deck, 37 px above the rails) or beside the end of the
        // dynamic brake hood (the walkway's own height, 38.6 px).
        List<StockCollision.Box> open = new ArrayList<>(model.body().boxes());
        open.addAll(model.chair().boxes());
        List<StockCollision.Box> shut = new ArrayList<>(open);
        model.doors().forEach(door -> shut.addAll(door.boxes()));
        for (int end : new int[] {-1, 1}) {
            double deck = (end < 0 ? 37 : 38.6) * px;
            for (int side : new int[] {-1, 1}) {
                Vec3d platform = walk(shut, new Vec3d(side * 44 * px, -5 * px, end * 238 * px), new Vec3d(-side * 0.1, -0.08, 0), 30, halfWidth, height);
                helper.assertTrue(near(platform.y(), deck) && Math.abs(platform.x()) < 16 * px,
                        Component.literal("up the end steps and on from the top tread onto the platform, at " + platform + " (end " + end + ", side " + side + ")"));
            }
            // The rail across its end keeps them on it. (Beside the rail's middle, where it's open for a walk across to
            // the next unit: this model leaves out the chain that hangs there.)
            Vec3d off = walk(shut, new Vec3d(-end * 9.2 * px, deck, end * 242 * px), new Vec3d(0, -0.08, end * 0.1), 15, halfWidth, height);
            helper.assertTrue(near(off.y(), deck) && Math.abs(off.z()) < 249 * px - halfWidth, Component.literal("the end rail at end " + end + ", at " + off));
        }
        // Across the front platform, from one side's steps to the other's: before the nose, between the headlight on
        // its point and the end rail. (There's no way across the rear one: the hood's end and the rungs up it stand
        // closer to the end rail than a player is wide, so each rear corner's steps are for its own side's walkway.)
        Vec3d across = walk(shut, new Vec3d(-14 * px, 37 * px, -240 * px), new Vec3d(0.1, -0.08, 0), 15, halfWidth, height);
        helper.assertTrue(near(across.y(), 37 * px) && across.x() > 9 * px, Component.literal("across the front platform, at " + across));
        // From the rear right steps' top tread forward along the right walkway (inside the handrail where it comes
        // down to the steps, then further out, past the hood's doors), up the two steps onto the raised walk beside
        // the equipment hood, to the cab's back door. Shut, it stops them at its face; open, they walk in, up onto
        // the cab's floor, 54.8 px above the rails.
        Vec3d walkway = walk(shut, new Vec3d(24 * px, 25.2 * px, 236.5 * px), new Vec3d(0, -0.08, -0.25), 40, halfWidth, height);
        helper.assertTrue(near(walkway.y(), 39.9 * px) && walkway.z() < 100 * px, Component.literal("from the rear steps along the walkway, at " + walkway));
        Vec3d outer = new Vec3d(26.7 * px, walkway.y(), walkway.z());
        Vec3d atDoor = walk(shut, outer, new Vec3d(0, -0.08, -0.25), 70, halfWidth, height);
        helper.assertTrue(near(atDoor.y(), 53.72 * px) && near(atDoor.z(), -147.7 * px + halfWidth), Component.literal("along the walkway to the shut door, at " + atDoor));
        Vec3d inCab = walk(open, outer, new Vec3d(0, -0.08, -0.25), 64, halfWidth, height);
        helper.assertTrue(near(inCab.y(), 54.8 * px) && inCab.z() < -152 * px, Component.literal("open, they walk into the cab, at " + inCab));
        // Along the left walkway and up its two steps onto the raised walk there.
        Vec3d raised = walk(shut, new Vec3d(-27.6 * px, 39.9 * px, -30 * px), new Vec3d(0, -0.08, -0.1), 40, halfWidth, height);
        helper.assertTrue(near(raised.y(), 60 * px) && raised.z() < -80 * px, Component.literal("up the left walkway's steps, at " + raised));
        // Along the radiators' top and over its three fans, and over the dynamic brake's: a fan's grille is walked on
        // as the roof is, and nobody goes down the well under it, where the rotor turns.
        Vec3d overFans = walk(shut, new Vec3d(7 * px, 97.98 * px, 86 * px), new Vec3d(0, -0.08, 0.1), 60, halfWidth, height);
        helper.assertTrue(near(overFans.y(), 100.8 * px) && overFans.z() > 180 * px, Component.literal("over the radiators' fans on their grilles, at " + overFans));
        Vec3d overBrake = walk(shut, new Vec3d(7 * px, 100 * px, 195 * px), new Vec3d(0, -0.08, 0.1), 18, halfWidth, height);
        helper.assertTrue(near(overBrake.y(), 100.8 * px) && overBrake.z() > 220 * px, Component.literal("over the dynamic brake's fan on its grille, at " + overBrake));
        // The nose's door, from the platform before it. Shut, it stops them at its face; open, they walk in through
        // the nose, up its two steps and the one out of the stairwell onto the cab's floor, and on between the
        // control stand and the chair. And back the same way, down and out onto the platform.
        Vec3d atNose = walk(shut, new Vec3d(11 * px, 37 * px, -241 * px), new Vec3d(0, -0.08, 0.1), 30, halfWidth, height);
        helper.assertTrue(near(atNose.y(), 37 * px) && atNose.z() < -236 * px && atNose.z() > -239 * px, Component.literal("the nose's door shut, at " + atNose));
        Vec3d inNose = walk(open, new Vec3d(11 * px, 37 * px, -241 * px), new Vec3d(0, -0.08, 0.1), 17, halfWidth, height);
        helper.assertTrue(near(inNose.y(), 44 * px) && inNose.z() > -218 * px, Component.literal("open, in through the nose and up its first step, at " + inNose));
        Vec3d throughNose = walk(open, new Vec3d(11 * px, 37 * px, -241 * px), new Vec3d(0, -0.08, 0.1), 40, halfWidth, height);
        helper.assertTrue(near(throughNose.y(), 54.8 * px) && throughNose.z() > -185 * px, Component.literal("and up through the stairwell into the cab, at " + throughNose));
        Vec3d outNose = walk(open, new Vec3d(11 * px, 54.8 * px, -190 * px), new Vec3d(0, -0.08, -0.1), 40, halfWidth, height);
        helper.assertTrue(near(outNose.y(), 37 * px) && outNose.z() < -238 * px, Component.literal("and back down through the nose onto the platform, at " + outNose));
        // Getting up from the chair they stand on the cab's floor, where the cab says; and walking at the front wall
        // from there they stay in the cab: the nose's back and the windshield over it stop them.
        Vec3d exit = cab.exit().get().scale(px);
        Vec3d stood = walk(shut, exit, new Vec3d(0, -0.08, 0), 5, halfWidth, height);
        helper.assertTrue(near(stood.y(), 54.8 * px) && near(stood.x(), exit.x()) && near(stood.z(), exit.z()), Component.literal("stood up on the cab's floor, at " + stood));
        for (double beside : new double[] {-24, -14, 24}) {
            Vec3d kept = walk(shut, new Vec3d(beside * px, 54.8 * px, -176 * px), new Vec3d(0, -0.08, -0.1), 40, halfWidth, height);
            helper.assertTrue(near(kept.y(), 54.8 * px) && kept.z() > -206.9 * px + halfWidth - 1e-6, Component.literal("kept in the cab by its front, at " + kept));
        }
        // Inside: the ceiling 38.35 px over the floor, and the control stand in the way.
        StockCollision.Move up = StockCollision.move(shut, new Vec3d(-10 * px, 54.8 * px, -170 * px), halfWidth, height, new Vec3d(0, 2, 0), false);
        helper.assertTrue(up.blockedUp() && near(up.moved().y(), 38.35 * px - height), Component.literal("the ceiling is 38.35 px over the floor, got " + up));
        StockCollision.Move stand = StockCollision.move(shut, new Vec3d(-17 * px, 54.8 * px, -195 * px), halfWidth, height, new Vec3d(1, -0.08, 0), true);
        helper.assertTrue(stand.blockedX() && near(stand.moved().x(), 8 * px - halfWidth) && near(stand.moved().y(), 0), Component.literal("the control stand is in the way, got " + stand));
        // The throttle is looked at from the chair with nothing in the way, and not through the side wall's window.
        List<StockCollision.Box> walls = new ArrayList<>(model.body().boxes());
        model.doors().forEach(door -> walls.addAll(door.boxes()));
        StockCollision.Box throttle = model.levers().get(cab.levers().indexOf(cab.lever(StockDefinition.Control.THROTTLE).orElseThrow())).bounds();
        Vec3d grip = new Vec3d(throttle.maxX() - px, (throttle.minY() + throttle.maxY()) / 2, (throttle.minZ() + throttle.maxZ()) / 2);
        Vec3d seated = new Vec3d(20 * px, 84.3 * px, -187.5 * px), outside = new Vec3d(45 * px, 81 * px, -186 * px);
        helper.assertTrue(StockCollision.meets(walls, seated, grip.subtract(seated).normalize(), null) > grip.distanceTo(seated) - px,
                Component.literal("nothing between the chair and the throttle"));
        helper.assertTrue(StockCollision.meets(walls, outside, grip.subtract(outside).normalize(), null) < grip.distanceTo(outside) - 4 * px,
                Component.literal("the side wall's window between a player outside and the throttle"));

        // On the track it's driven as the others are: started, in the last notch it pulls away, burning no more than
        // its engine does flat out.
        line(helper, 0, 55, 1);
        TrackGraph graph = TrackGraph.get(level);
        Trains trains = Trains.get(level);
        Vehicle vehicle = place(helper, SD9043MAC, new BlockPos(20, 2, 1), EAST);
        helper.assertTrue(entity(helper, vehicle) instanceof LocomotiveEntity && vehicle.pose().axles().size() == 6, Component.literal("a locomotive on six axles"));
        vehicle.setFluid(diesel, 21955);
        vehicle.start(0);
        Train train = vehicle.train();
        vehicle.setControls(0, 0, 0);
        train.tick(level.registryAccess(), graph, trains);
        helper.assertTrue(near(vehicle.using(), 19) && train.speed() == 0, Component.literal("it idles on 19 mB an hour, got " + vehicle.using()));
        vehicle.setControls(Vehicle.NOTCHES, 1, 0);
        for (int tick = 0; tick < 40; tick++) {
            train.tick(level.registryAccess(), graph, trains);
            helper.assertTrue(vehicle.using() <= 757 + 1e-6 && vehicle.output() <= 3207000 + 1e-6, Component.literal("no more than flat out, got " + vehicle.using()));
        }
        helper.assertTrue(train.speed() > 2 && vehicle.using() > 19 * 950 / 269.0, Component.literal("it pulls away, at " + train.speed() + " on " + vehicle.using()));
        train.setSpeed(0);
        vehicle.setControls(0, 0, Vehicle.NOTCHES);
        done(helper, vehicle);
    }

    // The SD60M is the wide-cab road engine before the SD9043MAC, shorter and on the same trucks: 3,800 hp, a 5,000
    // gallon tank, one stack. Its cab is a room on a floor 14 px over the walkway, with a door in its back wall on the
    // right, up two steps from the right walkway, and one in the nose's left front face, off the front platform, into a
    // passage through the nose and up a stairwell in the cab's floor; its windshield is glass in three panes.
    static void sd60m(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        double px = StockDefinition.PX, halfWidth = StockCollision.HALF_WIDTH, height = 1.8;
        StockDefinition definition = ModRegistries.stock(level.registryAccess(), SD60M);
        helper.assertTrue(definition != null && definition.kind() == StockDefinition.Kind.LOCOMOTIVE && definition.engine().isPresent()
                && definition.cab().isPresent(), Component.literal("the SD60M is a locomotive in the stock registry"));
        StockDefinition.Engine engine = definition.engine().get();
        helper.assertTrue(engine.diesel().isPresent() && engine.power() == 2834000 && engine.diesel().get().tank().capacity() == 18927
                && engine.exhausts().size() == 1 && definition.trucks().front().axles().size() == 3 && definition.trucks().rear().axles().size() == 3,
                Component.literal("a 3,800 hp diesel-electric on two three-axle trucks, with a 5,000 gallon tank and one stack, got " + engine));
        Fluid diesel = BuiltInRegistries.FLUID.getValue(Identifier.parse("arcforge:diesel"));
        helper.assertTrue(definition.holds(diesel) && near(Train.pull(engine, Vehicle.NOTCHES, 0), 439000), Component.literal("it burns diesel, and pulls 439 kN from a stand"));
        StockDefinition.Cab cab = definition.cab().get();
        helper.assertTrue(definition.doors().size() == 2 && definition.doors().get(0).name().equals("rear_cab_door") && definition.doors().get(1).name().equals("nose_door")
                && cab.chair().isPresent() && cab.levers().size() == 8 && cab.exit().isPresent(),
                Component.literal("the cab's back door and the nose's, a chair and eight handles, got " + definition.doors() + " and " + cab));
        // Its four fans: the dynamic brake's behind the cab, and the radiators' three in a row at the rear.
        helper.assertTrue(definition.fans().size() == 4 && definition.fans().get(0).group().equals("fan_dynamic_brake")
                && definition.fans().get(3).group().equals("fan_radiator_2"), Component.literal("four fans, got " + definition.fans()));
        // It couples to the others: its couplers are at their height, and its length over their faces is the real
        // one's 71 ft 2 in.
        StockDefinition other = ModRegistries.stock(level.registryAccess(), SD9043MAC);
        helper.assertTrue(near(definition.couplers().front().pivot().y(), other.couplers().front().pivot().y())
                && near(definition.couplers().rear().face() - definition.couplers().front().face(), 453.5),
                Component.literal("couplers at the others' height, 453.5 px between their faces, got " + definition.couplers()));

        // Its model has them, each a piece on its own, and its six wheelsets; and glass in its windows and windshield.
        StockModel model = model(helper, definition);
        StockCollision.Box rear = model.doors().get(0).bounds(), chair = model.chair().bounds();
        helper.assertTrue(rear != null && rear.minX() > 19.3 * px && rear.maxX() < 32.7 * px && rear.maxX() - rear.minX() > 11 * px && about(rear.minY(), 48.4)
                && rear.maxY() > 80 * px && rear.maxY() < 85.6 * px && rear.minZ() > -122.4 * px && rear.maxZ() < -121.2 * px,
                Component.literal("the rear door, in its doorway from the floor up, got " + rear));
        // (The nose's door is in the nose's left front face, which stands at a slant: from the passage's one side to
        // its other, and from the platform to the doorway's head.)
        StockCollision.Box nose = model.doors().get(1).bounds();
        helper.assertTrue(nose != null && about(nose.minX(), -14.25) && about(nose.maxX(), -4.25) && about(nose.minY(), 34.25) && about(nose.maxY(), 69.5)
                && about(nose.minZ(), -207.47) && about(nose.maxZ(), -203.06), Component.literal("the nose's door, got " + nose));
        helper.assertTrue(chair != null && about(chair.minY(), 48.4) && chair.minX() < 20 * px && chair.maxX() > 20 * px && chair.minZ() < -159.5 * px
                && chair.maxZ() > -159.5 * px, Component.literal("the chair stands on the floor about its post, got " + chair));
        // (The throttle, the reverser and the dynamic brake on the stand's wing; the horn's lever and the bell's knob
        // on the face of its tall box, beside the chair.)
        helper.assertTrue(model.levers().size() == 8 && model.levers().stream().allMatch(lever -> lever.bounds() != null && lever.bounds().minX() > 3 * px
                && lever.bounds().maxX() < 19 * px && lever.bounds().minZ() > -186 * px && lever.bounds().maxZ() < -159.5 * px),
                Component.literal("the five handles are on the stand, ahead of the chair's post and left of it, got "
                        + model.levers().stream().map(lever -> lever.bounds()).toList()));
        // Each fan's rotor is a piece of the model on its own, in the hood's top, about the upright it's spun on.
        helper.assertTrue(model.fans().size() == 4, Component.literal("four rotors in the model, got " + model.fans().size()));
        double[] uprights = {-85.3, 109.25, 138.55, 167.75};
        for (int fan = 0; fan < 4; fan++) {
            StockCollision.Box rotor = model.fans().get(fan).bounds();
            helper.assertTrue(rotor != null && rotor.minY() > 93.25 * px && rotor.maxY() < 97.75 * px && about((rotor.minX() + rotor.maxX()) / 2, 0)
                    && about((rotor.minZ() + rotor.maxZ()) / 2, uprights[fan]) && rotor.maxX() - rotor.minX() > 18 * px,
                    Component.literal("the rotor " + definition.fans().get(fan).group() + " in its shroud about its upright, got " + rotor));
        }
        helper.assertTrue(model.front().axles().size() == 3 && model.rear().axles().size() == 3 && model.front().axles().stream().allMatch(axle -> axle.bounds() != null),
                Component.literal("three wheelsets to a truck"));
        helper.assertTrue(model.body().open().quads() > 0 && model.doors().get(0).open().quads() > 0, Component.literal("the windows have their glass, the door's too"));
        helper.assertTrue(!model.doors().get(1).boxes().isEmpty() && model.doors().get(1).boxes().stream().allMatch(box -> box.maxZ() - box.minZ() < 2.5 * px),
                Component.literal("the nose's door is in the way where it stands and no further back, got " + model.doors().get(1).boxes()));

        // Walking on it. From the ground beside any of its four step wells: up the four treads and on, onto the
        // platform at that end, 34.25 px above the rails.
        List<StockCollision.Box> open = new ArrayList<>(model.body().boxes());
        open.addAll(model.chair().boxes());
        List<StockCollision.Box> shut = new ArrayList<>(open);
        model.doors().forEach(door -> shut.addAll(door.boxes()));
        for (int end : new int[] {-1, 1}) {
            for (int side : new int[] {-1, 1}) {
                Vec3d platform = walk(shut, new Vec3d(side * 44 * px, -5 * px, end * 208.2 * px), new Vec3d(-side * 0.1, -0.08, 0), 34, halfWidth, height);
                helper.assertTrue(about(platform.y(), 34.25) && Math.abs(platform.x()) < 21 * px,
                        Component.literal("up the end steps and on from the top tread onto the platform, at " + platform + " (end " + end + ", side " + side + ")"));
            }
        }
        // From the rear platform forward along the right walkway and up its two steps to the cab's back door. Shut, it
        // stops them at its face; open, they walk in onto the cab's floor, 48.4 px above the rails.
        Vec3d atDoor = walk(shut, new Vec3d(26 * px, 34.25 * px, 190 * px), new Vec3d(0, -0.08, -0.25), 90, halfWidth, height);
        helper.assertTrue(about(atDoor.y(), 43.7) && near(atDoor.z(), -121.3 * px + halfWidth), Component.literal("along the walkway to the shut door, at " + atDoor));
        Vec3d inCab = walk(open, new Vec3d(26 * px, 34.25 * px, 190 * px), new Vec3d(0, -0.08, -0.25), 86, halfWidth, height);
        helper.assertTrue(about(inCab.y(), 48.4) && inCab.z() < -125 * px, Component.literal("open, they walk into the cab, at " + inCab));
        // All the way from the ground: up the rear right steps, along the walkway and in.
        Vec3d climbed = walk(open, new Vec3d(44 * px, -5 * px, 208.2 * px), new Vec3d(-0.1, -0.08, 0), 12, halfWidth, height);
        Vec3d fromGround = walk(open, climbed, new Vec3d(0, -0.08, -0.25), 90, halfWidth, height);
        helper.assertTrue(about(fromGround.y(), 48.4) && fromGround.z() < -125 * px, Component.literal("from the ground to the cab by the rear steps, at " + fromGround));
        // The nose's door, from the platform before it. Shut, it stops them at its face; open, they walk in through
        // the nose, up its step and the one out of the stairwell onto the cab's floor, beside the control stand. And
        // back the same way, down and out onto the platform.
        Vec3d atNose = walk(shut, new Vec3d(-9.25 * px, 34.25 * px, -214 * px), new Vec3d(0, -0.08, 0.1), 30, halfWidth, height);
        helper.assertTrue(about(atNose.y(), 34.25) && atNose.z() < -209 * px && atNose.z() > -213 * px, Component.literal("the nose's door shut, at " + atNose));
        Vec3d inNose = walk(open, new Vec3d(-9.25 * px, 34.25 * px, -214 * px), new Vec3d(0, -0.08, 0.1), 16, halfWidth, height);
        helper.assertTrue(about(inNose.y(), 41.3) && inNose.z() > -195 * px, Component.literal("open, in through the nose and up its step, at " + inNose));
        Vec3d throughNose = walk(open, new Vec3d(-9.25 * px, 34.25 * px, -214 * px), new Vec3d(0, -0.08, 0.1), 40, halfWidth, height);
        helper.assertTrue(about(throughNose.y(), 48.4) && throughNose.z() > -160 * px, Component.literal("and up through the stairwell into the cab, at " + throughNose));
        Vec3d outNose = walk(open, new Vec3d(-9.25 * px, 48.4 * px, -160 * px), new Vec3d(0, -0.08, -0.1), 40, halfWidth, height);
        helper.assertTrue(about(outNose.y(), 34.25) && outNose.z() < -210 * px, Component.literal("and back down through the nose onto the platform, at " + outNose));
        // Getting up from the chair they stand on the cab's floor, where the cab says; and walking at the front wall
        // from there they stay in the cab: the windshield and the nose's back stop them.
        Vec3d exit = cab.exit().get().scale(px);
        Vec3d stood = walk(shut, exit, new Vec3d(0, -0.08, 0), 5, halfWidth, height);
        helper.assertTrue(about(stood.y(), 48.4) && near(stood.x(), exit.x()) && near(stood.z(), exit.z()), Component.literal("stood up on the cab's floor, at " + stood));
        for (double across : new double[] {-24, 0, 14, 24}) {
            Vec3d kept = walk(shut, new Vec3d(across * px, 48.4 * px, -150 * px), new Vec3d(0, -0.08, -0.1), 40, halfWidth, height);
            helper.assertTrue(about(kept.y(), 48.4) && kept.z() > -186 * px, Component.literal("kept in the cab by its front, at " + kept));
        }
        // Inside: the ceiling 37.1 px over the floor, and the control stand in the way.
        StockCollision.Move up = StockCollision.move(shut, new Vec3d(-20 * px, 48.4 * px, -150 * px), halfWidth, height, new Vec3d(0, 2, 0), false);
        helper.assertTrue(up.blockedUp() && Math.abs(up.moved().y() - (37.1 * px - height)) < 0.05 * px, Component.literal("the ceiling is 37.1 px over the floor, got " + up));
        StockCollision.Move stand = StockCollision.move(shut, new Vec3d(-11 * px, 48.4 * px, -165 * px), halfWidth, height, new Vec3d(1, -0.08, 0), true);
        helper.assertTrue(stand.blockedX() && Math.abs(stand.moved().x() - (7.75 * px - halfWidth)) < 0.05 * px && near(stand.moved().y(), 0),
                Component.literal("the control stand is in the way, got " + stand));
        // The throttle is looked at from the chair with nothing in the way, and not through the side wall's window.
        List<StockCollision.Box> walls = new ArrayList<>(model.body().boxes());
        model.doors().forEach(door -> walls.addAll(door.boxes()));
        StockCollision.Box throttle = model.levers().get(cab.levers().indexOf(cab.lever(StockDefinition.Control.THROTTLE).orElseThrow())).bounds();
        Vec3d grip = new Vec3d(throttle.maxX() - px, (throttle.minY() + throttle.maxY()) / 2, (throttle.minZ() + throttle.maxZ()) / 2);
        Vec3d seated = new Vec3d(20 * px, 78 * px, -159.5 * px), outside = new Vec3d(45 * px, 76 * px, -158 * px);
        helper.assertTrue(StockCollision.meets(walls, seated, grip.subtract(seated).normalize(), null) > grip.distanceTo(seated) - px,
                Component.literal("nothing between the chair and the throttle"));
        helper.assertTrue(StockCollision.meets(walls, outside, grip.subtract(outside).normalize(), null) < grip.distanceTo(outside) - 4 * px,
                Component.literal("the side wall's window between a player outside and the throttle"));

        // On the track it's driven as the others are: started, in the last notch it pulls away, burning no more than
        // its engine does flat out.
        line(helper, 0, 55, 1);
        TrackGraph graph = TrackGraph.get(level);
        Trains trains = Trains.get(level);
        Vehicle vehicle = place(helper, SD60M, new BlockPos(20, 2, 1), EAST);
        helper.assertTrue(entity(helper, vehicle) instanceof LocomotiveEntity && vehicle.pose().axles().size() == 6, Component.literal("a locomotive on six axles"));
        vehicle.setFluid(diesel, 18927);
        vehicle.start(0);
        Train train = vehicle.train();
        vehicle.setControls(0, 0, 0);
        train.tick(level.registryAccess(), graph, trains);
        helper.assertTrue(near(vehicle.using(), 19) && train.speed() == 0, Component.literal("it idles on 19 mB an hour, got " + vehicle.using()));
        vehicle.setControls(Vehicle.NOTCHES, 1, 0);
        for (int tick = 0; tick < 40; tick++) {
            train.tick(level.registryAccess(), graph, trains);
            helper.assertTrue(vehicle.using() <= 697 + 1e-6 && vehicle.output() <= 2834000 + 1e-6, Component.literal("no more than flat out, got " + vehicle.using()));
        }
        helper.assertTrue(train.speed() > 2 && vehicle.using() > 19 * 904 / 269.0, Component.literal("it pulls away, at " + train.speed() + " on " + vehicle.using()));
        train.setSpeed(0);
        vehicle.setControls(0, 0, Vehicle.NOTCHES);
        done(helper, vehicle);
    }

    // Whether a length in blocks is this many px, to a twentieth of a px.
    private static boolean about(double value, double px) {
        return Math.abs(value - px * StockDefinition.PX) < 0.05 * StockDefinition.PX;
    }

    // Where a box ends up walking among parts: so many ticks of a step, from a place, stepping up what it can. The
    // ground is the track's floor, 5 px below the rail top.
    private static Vec3d walk(List<StockCollision.Box> boxes, Vec3d from, Vec3d step, int ticks, double halfWidth, double height) {
        Vec3d at = from;
        boolean standing = true;
        double ground = -5 * StockDefinition.PX;
        for (int tick = 0; tick < ticks; tick++) {
            StockCollision.Move move = StockCollision.move(boxes, at, halfWidth, height, step, standing);
            at = at.add(move.moved());
            standing = move.landed();
            if (at.y() <= ground) {
                at = new Vec3d(at.x(), ground, at.z());
                standing = true;
            }
        }
        return at;
    }

    // The MP15DC's definition with another engine in it: stock no data pack has, for the kinds of locomotive there's no
    // model of yet.
    private static StockDefinition with(GameTestHelper helper, StockDefinition.Engine engine) {
        StockDefinition base = mp15dc(helper);
        return new StockDefinition(base.kind(), base.model(), base.texture(), base.bounds(), base.bodyWidth(), base.wheelRadius(), base.trucks(), base.couplers(),
                base.mass(), Optional.of(engine), base.cab(), base.doors(), Optional.empty(), base.cargo(), base.fans(), base.lights());
    }

    private static StockDefinition.Engine engine(String json) {
        return StockDefinition.Engine.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(json)).getOrThrow();
    }

    private static final String WATER_TANK = "{\"name\": \"water_tank\", \"box\": {\"min\": [-20, 30, 100], \"max\": [20, 60, 160]}, \"capacity\": 20000}";
    private static final String BUNKER = "{\"name\": \"coal_bunker\", \"box\": {\"min\": [-20, 60, 100], \"max\": [20, 80, 160]}, \"capacity\": 8000}";
    private static final String BATTERY = "{\"name\": \"battery\", \"box\": {\"min\": [-20, 30, 100], \"max\": [20, 60, 160]}, \"capacity\": 600000}";

    // A steam locomotive runs on the water in its tank and the coal in its bunker, and needs both. Left to itself it's a
    // superheated engine: 10 mB of water a kWh, 7 mB boiled by each kg of coal, and 3% of its full rate standing in
    // steam. Coal goes in through the bunker's top slot, a piece 100 kg and a block 900.
    static void steam(GameTestHelper helper) {
        StockDefinition.Engine engine = engine("{\"power\": 1000000, \"tractive_effort\": 200000, \"max_speed\": 25, \"steam\": {\"tank\": " + WATER_TANK
                + ", \"bunker\": " + BUNKER + "}}");
        StockDefinition.Steam steam = engine.steam().get();
        helper.assertTrue(steam.steamRate() == 10 && steam.evaporation() == 7 && steam.standby() == 0.03 && steam.water().equals(FluidTags.WATER),
                Component.literal("what's left out is a superheated engine's, got " + steam));
        helper.assertTrue(near(steam.water(1e6, 1), 10000) && near(steam.coal(1e6, 1), 10000 / 7.0) && near(steam.water(1e6, 0), 300) && near(steam.coal(1e6, 0), 300 / 7.0),
                Component.literal("1,000 kW takes 10,000 mB of water and 1,429 kg of coal an hour, and 3% of that standing"));
        helper.assertTrue(StockDefinition.Engine.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{\"power\": 1000000, \"tractive_effort\": 200000, \"max_speed\": 25,"
                + " \"steam\": {\"tank\": " + WATER_TANK + ", \"bunker\": " + BUNKER + "}, \"electric\": {\"battery\": " + BATTERY + "}}")).isError(),
                Component.literal("an engine is one kind"));
        StockDefinition definition = with(helper, engine);
        Fluid diesel = BuiltInRegistries.FLUID.getValue(Identifier.parse("arcforge:diesel"));
        helper.assertTrue(definition.store(StockDefinition.Hold.TANK).get().name().equals("water_tank") && definition.store(StockDefinition.Hold.BUNKER).get().capacity() == 8000
                && definition.store(StockDefinition.Hold.BATTERY).isEmpty() && definition.holds(Fluids.WATER) && !definition.holds(diesel),
                Component.literal("its stores: a tank that takes water, and a bunker"));

        line(helper, 0, 19, 1);
        Vehicle vehicle = place(helper, MP15DC, MIDDLE, EAST);
        LocomotiveEntity locomotive = (LocomotiveEntity) entity(helper, vehicle);
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        // Cold and empty, then with water and no coal: nothing.
        vehicle.setControls(Vehicle.NOTCHES, 1, 0);
        helper.assertTrue(Train.run(vehicle, engine, 0) == 0, Component.literal("empty, it doesn't pull"));
        vehicle.setFluid(Fluids.WATER, 20000);
        helper.assertTrue(Train.run(vehicle, engine, 0) == 0 && vehicle.using() == 0, Component.literal("nor with water and no fire"));

        // Coal through the bunker's top slot, while there's room for the whole piece; and nothing else.
        helper.assertTrue(StockStoreMenu.accepts(StockDefinition.Hold.BUNKER, new ItemStack(Items.COAL)) && StockStoreMenu.accepts(StockDefinition.Hold.BUNKER, new ItemStack(Items.CHARCOAL))
                && StockStoreMenu.accepts(StockDefinition.Hold.BUNKER, new ItemStack(Items.COAL_BLOCK)) && !StockStoreMenu.accepts(StockDefinition.Hold.BUNKER, new ItemStack(Items.STONE))
                && !StockStoreMenu.accepts(StockDefinition.Hold.BUNKER, new ItemStack(Items.WATER_BUCKET)), Component.literal("coal, charcoal and blocks of coal are coal"));
        StockStoreMenu bunker = new StockStoreMenu(1, player.getInventory(), locomotive, StockDefinition.Hold.BUNKER);
        bunker.getSlot(StockStoreMenu.SLOT_IN).set(new ItemStack(Items.COAL, 3));
        helper.assertTrue(bunker.transfer(vehicle, definition) && near(vehicle.coal(), 100) && bunker.getSlot(StockStoreMenu.SLOT_IN).getItem().getCount() == 2,
                Component.literal("a piece of coal is 100 kg, got " + vehicle.coal()));
        bunker.getSlot(StockStoreMenu.SLOT_IN).set(new ItemStack(Items.COAL_BLOCK));
        helper.assertTrue(bunker.transfer(vehicle, definition) && near(vehicle.coal(), 1000) && bunker.getSlot(StockStoreMenu.SLOT_IN).getItem().isEmpty(),
                Component.literal("a block of it 900, got " + vehicle.coal()));
        vehicle.setCoal(7950);
        bunker.getSlot(StockStoreMenu.SLOT_IN).set(new ItemStack(Items.COAL));
        helper.assertTrue(!bunker.transfer(vehicle, definition) && near(vehicle.coal(), 7950), Component.literal("a piece the bunker has no room for stays out"));
        vehicle.setCoal(7900);
        helper.assertTrue(bunker.transfer(vehicle, definition) && near(vehicle.coal(), 8000), Component.literal("and goes in when it has"));
        helper.assertFalse(bunker.transfer(), Component.literal("the MP15DC itself has no bunker"));
        // Water through the tank's, and not Diesel.
        StockStoreMenu tank = new StockStoreMenu(2, player.getInventory(), locomotive, StockDefinition.Hold.TANK);
        vehicle.setFluid(Fluids.EMPTY, 0);
        tank.getSlot(StockStoreMenu.SLOT_IN).set(new ItemStack(diesel.getBucket()));
        helper.assertFalse(tank.transfer(vehicle, definition), Component.literal("Diesel isn't water"));
        tank.getSlot(StockStoreMenu.SLOT_IN).set(new ItemStack(Items.WATER_BUCKET));
        helper.assertTrue(tank.transfer(vehicle, definition) && vehicle.fluid() == Fluids.WATER && vehicle.fluidAmount() == 1000, Component.literal("a bucket of water fills the tank"));

        // Started (at once: there's no cranking a fire), in steam with the regulator shut: 3% of its full rate. Pulling at
        // its whole power: all of it.
        vehicle.setFluid(Fluids.WATER, 20000);
        vehicle.setControls(0, 1, Vehicle.NOTCHES);
        helper.assertTrue(Train.run(vehicle, engine, 0) == 0 && vehicle.using() == 0 && engine.startTicks() == 0, Component.literal("not started, it uses nothing"));
        vehicle.start(engine.startTicks());
        helper.assertTrue(Train.run(vehicle, engine, 0) == 0 && near(vehicle.using(), 300) && near(vehicle.firing(), 300 / 7.0) && vehicle.output() == 0,
                Component.literal("standing in steam, got " + vehicle.using() + " mB and " + vehicle.firing() + " kg an hour"));
        vehicle.setControls(Vehicle.NOTCHES, 1, 0);
        helper.assertTrue(near(Train.run(vehicle, engine, 10), 100000) && near(vehicle.output(), 1e6) && near(vehicle.using(), 10000) && near(vehicle.firing(), 10000 / 7.0),
                Component.literal("at its whole power, got " + vehicle.using() + " mB and " + vehicle.firing() + " kg an hour"));
        // Eighty ticks of that: 11 mB of water and a little under 1.6 kg of coal.
        for (int tick = 0; tick < 80; tick++) {
            helper.assertTrue(Train.consume(vehicle, engine), Component.literal("it uses them up"));
        }
        helper.assertTrue(vehicle.fluidAmount() == 20000 - 11 && near(8000 - vehicle.coal(), 80 * 10000 / 7.0 / 72000),
                Component.literal("after four seconds, " + vehicle.fluidAmount() + " mB and " + vehicle.coal() + " kg left"));
        // Stopped, it uses nothing. Out of coal or of water, it stops itself.
        vehicle.stop();
        helper.assertTrue(Train.run(vehicle, engine, 0) == 0 && vehicle.using() == 0 && vehicle.firing() == 0, Component.literal("stopped it uses nothing"));
        vehicle.start(0);
        vehicle.setCoal(0);
        helper.assertTrue(Train.run(vehicle, engine, 0) == 0 && vehicle.using() == 0 && vehicle.engine() == Vehicle.ENGINE_OFF, Component.literal("out of coal it stops"));
        vehicle.setCoal(1234.5);
        vehicle.setFluid(Fluids.EMPTY, 0);
        helper.assertTrue(Train.run(vehicle, engine, 0) == 0 && vehicle.firing() == 0, Component.literal("and out of water"));
        Vehicle saved = Vehicle.CODEC.parse(NbtOps.INSTANCE, Vehicle.CODEC.encodeStart(NbtOps.INSTANCE, vehicle).getOrThrow()).getOrThrow();
        helper.assertTrue(near(saved.coal(), 1234.5), Component.literal("its coal is saved, got " + saved.coal()));
        vehicle.setControls(0, 0, Vehicle.NOTCHES);
        done(helper, vehicle);
    }

    // An electric locomotive runs on the FE in its battery: what its motors draw and 2% of its power for its
    // auxiliaries, at the config's 128 FE a kWh. The battery is charged from what holds FE, through its top slot.
    static void electric(GameTestHelper helper) {
        StockDefinition.Engine engine = engine("{\"power\": 4000000, \"tractive_effort\": 300000, \"max_speed\": 40, \"electric\": {\"battery\": " + BATTERY + "}}");
        helper.assertTrue(engine.electric().get().auxiliary() == 0.02, Component.literal("its auxiliaries, left out, are 2%"));
        StockDefinition definition = with(helper, engine);
        helper.assertTrue(definition.store(StockDefinition.Hold.BATTERY).get().capacity() == 600000 && definition.store(StockDefinition.Hold.TANK).isEmpty()
                && definition.store(StockDefinition.Hold.BUNKER).isEmpty() && !definition.holds(Fluids.WATER), Component.literal("its one store is its battery"));

        line(helper, 0, 19, 1);
        Vehicle vehicle = place(helper, MP15DC, MIDDLE, EAST);
        LocomotiveEntity locomotive = (LocomotiveEntity) entity(helper, vehicle);
        vehicle.setControls(Vehicle.NOTCHES, 1, 0);
        helper.assertTrue(Train.run(vehicle, engine, 0) == 0 && vehicle.output() == 0, Component.literal("flat, it doesn't pull"));
        vehicle.setEnergy(1000);
        vehicle.start(engine.startTicks());
        vehicle.setControls(0, 1, Vehicle.NOTCHES);
        helper.assertTrue(Train.run(vehicle, engine, 0) == 0 && near(vehicle.output(), 80000), Component.literal("switched on it draws its auxiliaries' 80 kW, got " + vehicle.output()));
        vehicle.setControls(Vehicle.NOTCHES, 1, 0);
        helper.assertTrue(near(Train.run(vehicle, engine, 20), 200000) && near(vehicle.output(), 4080000) && vehicle.using() == 0 && vehicle.firing() == 0,
                Component.literal("at its whole power it draws that and the motors' 4,000 kW, got " + vehicle.output()));
        // A tick of 4,080 kW at 128 FE a kWh: 522,240 FE an hour, 7.25 a tick.
        helper.assertTrue(Train.consume(vehicle, engine) && near(1000 - vehicle.energy(), 4080 * 128 / 72000.0), Component.literal("a tick of that leaves " + vehicle.energy() + " FE"));
        vehicle.setEnergy(5);
        helper.assertTrue(Train.consume(vehicle, engine) && vehicle.energy() == 0 && Train.run(vehicle, engine, 20) == 0, Component.literal("it runs the battery flat, and stops"));
        vehicle.setEnergy(4321.5);
        Vehicle saved = Vehicle.CODEC.parse(NbtOps.INSTANCE, Vehicle.CODEC.encodeStart(NbtOps.INSTANCE, vehicle).getOrThrow()).getOrThrow();
        helper.assertTrue(near(saved.energy(), 4321.5), Component.literal("its charge is saved, got " + saved.energy()));

        // Something holding FE that gives it up again (one of Arcforge's), with some in it.
        ItemStack charged = ItemStack.EMPTY;
        for (Item item : BuiltInRegistries.ITEM) {
            if (new ItemStack(item).isEmpty()) {
                continue;
            }
            ItemStacksResourceHandler one = new ItemStacksResourceHandler(1);
            one.set(0, ItemResource.of(new ItemStack(item)), 1);
            EnergyHandler held = ItemAccess.forHandlerIndexStrict(one, 0).getCapability(Capabilities.Energy.ITEM);
            if (held == null) {
                continue;
            }
            try (Transaction transaction = Transaction.openRoot()) {
                if (held.insert(2000, transaction) > 0 && held.extract(1, transaction) > 0) {
                    held.insert(1, transaction);
                    transaction.commit();
                    charged = one.getResource(0).toStack(1);
                }
            }
            if (!charged.isEmpty()) {
                break;
            }
        }
        helper.assertFalse(charged.isEmpty(), Component.literal("Arcforge has something that holds FE and gives it back"));
        helper.assertTrue(StockStoreMenu.accepts(StockDefinition.Hold.BATTERY, charged) && !StockStoreMenu.accepts(StockDefinition.Hold.BATTERY, new ItemStack(Items.COAL)),
                Component.literal("what holds FE goes in a battery's top slot"));
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        StockStoreMenu battery = new StockStoreMenu(1, player.getInventory(), locomotive, StockDefinition.Hold.BATTERY);
        vehicle.setEnergy(0);
        battery.getSlot(StockStoreMenu.SLOT_IN).set(charged.copy());
        int ticks = 0;
        while (battery.getSlot(StockStoreMenu.SLOT_OUT).getItem().isEmpty() && ticks++ < 4000) {
            battery.transfer(vehicle, definition);
        }
        helper.assertTrue(vehicle.energy() > 0 && vehicle.energy() <= 2000 && battery.getSlot(StockStoreMenu.SLOT_IN).getItem().isEmpty()
                && ItemStack.isSameItem(battery.getSlot(StockStoreMenu.SLOT_OUT).getItem(), charged),
                Component.literal("it's drained into the battery and passed on: " + vehicle.energy() + " FE from " + charged));
        // A full battery takes no more.
        vehicle.setEnergy(600000);
        battery.getSlot(StockStoreMenu.SLOT_OUT).set(ItemStack.EMPTY);
        battery.getSlot(StockStoreMenu.SLOT_IN).set(charged.copy());
        helper.assertTrue(!battery.transfer(vehicle, definition) && vehicle.energy() == 600000 && !battery.getSlot(StockStoreMenu.SLOT_IN).getItem().isEmpty(),
                Component.literal("a full battery takes no more"));
        vehicle.setControls(0, 0, Vehicle.NOTCHES);
        done(helper, vehicle);
    }

    // A player drives from the chair in the cab: using the locomotive's body does nothing, sitting down in its chair
    // (which the client asks for when the chair is used) puts them at its seat. Their keys work the controls: forward
    // lets the brake off and then, with the reverser set, opens the throttle; back closes it and puts the brake on; left
    // and right move the reverser, with the throttle closed.
    static void drives(GameTestHelper helper) {
        line(helper, 0, 19, 1);
        ServerLevel level = helper.getLevel();
        Vehicle vehicle = place(helper, MIDDLE, EAST);
        LocomotiveEntity locomotive = (LocomotiveEntity) entity(helper, vehicle);
        // The test's own mock player: NeoForge's fake player never rides anything.
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        helper.assertFalse(locomotive.getParts()[6].interact(player, InteractionHand.MAIN_HAND, Vec3.ZERO).consumesAction() || player.isPassenger(),
                Component.literal("using its body doesn't get the player in"));
        player.setPos(locomotive.getX(), locomotive.getY() + 30, locomotive.getZ());
        helper.assertFalse(locomotive.sit(player), Component.literal("nor does the chair from too far off"));
        player.setPos(locomotive.getPassengerRidingPosition(player));
        helper.assertTrue(locomotive.sit(player) && player.getVehicle() == locomotive, Component.literal("sitting in its chair gets the player in"));
        // The seat is 24 px right of the middle, 66 up and 93 back: facing east, that's south, up and west.
        Vec3d seat = vehicle.pose().origin().add(new Vec3d(-93 / 16.0, 66 / 16.0, 24 / 16.0));
        helper.assertTrue(TrackNodes.toVec3d(locomotive.getPassengerRidingPosition(player)).distanceTo(seat) < 1e-6,
                Component.literal("the seat is in the cab, at " + locomotive.getPassengerRidingPosition(player) + " for " + seat));

        // Forward held: the brake comes off a notch every fourth tick.
        for (int tick = 0; tick < 32; tick++) {
            locomotive.drive(FORWARD);
        }
        helper.assertTrue(vehicle.brake() == 0 && vehicle.throttle() == 0, Component.literal("the brake is off, got " + vehicle.brake()));
        locomotive.drive(NO_KEYS);
        // And then the throttle opens, with the reverser in neutral too (the engine speeds up and pulls nothing), which
        // holds the reverser where it is.
        helper.assertTrue(locomotive.drive(FORWARD) && vehicle.throttle() == 1 && vehicle.reverser() == 0, Component.literal("the throttle opens in neutral"));
        locomotive.drive(NO_KEYS);
        helper.assertFalse(locomotive.drive(RIGHT), Component.literal("the reverser doesn't move with the throttle open"));
        locomotive.drive(NO_KEYS);
        helper.assertTrue(locomotive.drive(BACK) && vehicle.throttle() == 0 && vehicle.brake() == 0, Component.literal("back closes it"));
        locomotive.drive(NO_KEYS);
        // Right: the reverser forward, a step a press however long it's held.
        helper.assertTrue(locomotive.drive(RIGHT) && vehicle.reverser() == 1, Component.literal("the reverser goes forward"));
        helper.assertFalse(locomotive.drive(RIGHT), Component.literal("held, it stays there"));
        locomotive.drive(NO_KEYS);
        for (int tick = 0; tick < 9; tick++) {
            locomotive.drive(FORWARD);
        }
        helper.assertValueEqual(vehicle.throttle(), 3, Component.literal("the throttle after nine ticks of forward"));
        locomotive.drive(NO_KEYS);
        helper.assertFalse(locomotive.drive(LEFT), Component.literal("the reverser doesn't move with the throttle open"));
        locomotive.drive(NO_KEYS);
        for (int tick = 0; tick < 20; tick++) {
            locomotive.drive(BACK);
        }
        helper.assertTrue(vehicle.throttle() == 0 && vehicle.brake() == 2, Component.literal("back closes the throttle, then puts the brake on, got "
                + vehicle.throttle() + " and " + vehicle.brake()));
        locomotive.drive(NO_KEYS);
        locomotive.drive(LEFT);
        locomotive.drive(NO_KEYS);
        locomotive.drive(LEFT);
        helper.assertValueEqual(vehicle.reverser(), -1, Component.literal("left twice puts the reverser in reverse"));
        player.stopRiding();
        done(helper, vehicle);
    }

    // The MP15DC's cab is a room: a floor, walls a pixel through with their windows and doorways, a door in its front
    // wall and one in its back, each a piece of the model on its own hinge, and the driver's chair. Shut, a door is in
    // the way; open, a player walks in through its doorway, stands on the floor with room over their head, and is
    // stopped by the walls and the chair. A door is opened and shut by a player near it, and stays as it's left.
    static void cab(GameTestHelper helper) {
        double px = StockDefinition.PX, halfWidth = StockCollision.HALF_WIDTH, height = 1.8;
        StockDefinition definition = mp15dc(helper);
        helper.assertTrue(definition.doors().size() == 2 && definition.doors().get(0).name().equals("front_cab_door")
                && definition.doors().get(1).name().equals("rear_cab_door"), Component.literal("its two doors, got " + definition.doors()));
        StockDefinition.Cab cab = definition.cab().get();
        helper.assertTrue(cab.chair().isPresent() && cab.chair().get().name().equals("engineer_chair") && cab.exit().isPresent(),
                Component.literal("its chair, and where its driver stands up, got " + cab));
        StockModel model = model(helper, definition);
        helper.assertValueEqual(model.doors().size(), 2, Component.literal("the doors in the model"));
        StockCollision.Box front = model.doors().get(0).bounds(), rear = model.doors().get(1).bounds(), chair = model.chair().bounds();
        helper.assertTrue(front != null && near(front.minX(), -32.5 * px) && near(front.maxX(), -18.5 * px) && near(front.minY(), 51 * px)
                && near(front.maxY(), 88 * px) && near(front.minZ(), 73 * px) && near(front.maxZ(), 74 * px), Component.literal("the front door fills its doorway, got " + front));
        helper.assertTrue(rear != null && near(rear.minX(), -7.5 * px) && near(rear.maxX(), 7.5 * px) && near(rear.minY(), 51 * px)
                && near(rear.maxY(), 87 * px) && near(rear.minZ(), 115 * px) && near(rear.maxZ(), 116 * px), Component.literal("and the rear door its own, got " + rear));
        helper.assertTrue(chair != null && near(chair.minY(), 54 * px) && chair.minX() < 24 * px && chair.maxX() > 24 * px && chair.minZ() < 93 * px
                && chair.maxZ() > 93 * px && chair.maxX() < 31.5 * px, Component.literal("the chair stands on its platform about its post, got " + chair));
        helper.assertTrue(model.body().open().quads() > 0 && model.doors().get(1).open().quads() == 6,
                Component.literal("the windows have their glass, the rear door two panes of three parts each, their corners rounded"));

        // Up the steps behind the cab and at the rear door: shut, it stops them at the wall's face; open, they walk in
        // onto the floor, 51 px above the rails.
        List<StockCollision.Box> open = new ArrayList<>(model.body().boxes());
        open.addAll(model.chair().boxes());
        List<StockCollision.Box> shut = new ArrayList<>(open);
        model.doors().forEach(door -> shut.addAll(door.boxes()));
        Vec3d step = new Vec3d(0, 51 * px, 121 * px);
        StockCollision.Move stopped = StockCollision.move(shut, step, halfWidth, height, new Vec3d(0, -0.08, -1), true);
        helper.assertTrue(stopped.blockedZ() && near(stopped.moved().z(), -(5 * px - halfWidth)), Component.literal("the shut rear door is in the way, got " + stopped));
        StockCollision.Move in = StockCollision.move(open, step, halfWidth, height, new Vec3d(0, -0.08, -1), true);
        helper.assertTrue(!in.blockedZ() && in.landed() && near(in.moved().z(), -1) && near(in.moved().y(), 0), Component.literal("open, they walk in, got " + in));

        // Inside: the floor under them, the ceiling 37 px over it, the side wall and the chair in the way. The engineer's
        // side is a platform 3 px up, stepped onto on the way across (behind the control stand and the chair).
        Vec3d inside = new Vec3d(0, 51 * px, 106 * px);
        StockCollision.Move up = StockCollision.move(shut, inside, halfWidth, height, new Vec3d(0, 2, 0), false);
        helper.assertTrue(up.blockedUp() && near(up.moved().y(), 37 * px - height), Component.literal("the ceiling is 37 px over the floor, got " + up));
        StockCollision.Move across = StockCollision.move(shut, inside, halfWidth, height, new Vec3d(4, -0.08, 0), true);
        helper.assertTrue(across.blockedX() && across.landed() && near(across.moved().x(), 31.5 * px - halfWidth) && near(across.moved().y(), 3 * px),
                Component.literal("the side wall stops them, up on the platform, got " + across));
        StockCollision.Move seat = StockCollision.move(shut, new Vec3d(24 * px, 54 * px, 78 * px), halfWidth, height, new Vec3d(0, -0.08, 1), false);
        helper.assertTrue(seat.blockedZ() && seat.moved().z() < 10 * px, Component.literal("and so does the chair, got " + seat));
        // The control stand, right of the cab's middle with its face to the engineer: in the way, and too high to step
        // up onto.
        StockCollision.Move stand = StockCollision.move(shut, new Vec3d(-8 * px, 51 * px, 85 * px), halfWidth, height, new Vec3d(1, -0.08, 0), true);
        helper.assertTrue(stand.blockedX() && near(stand.moved().x(), 8 * px - halfWidth) && near(stand.moved().y(), 0), Component.literal("the control stand is in the way, got " + stand));
        // Its five handles, each a piece of the model on its own. Three are on their shafts, out of the face of the
        // controller (the stand's front two thirds) towards the engineer: the dynamic brake, set to the left, above the
        // throttle above the reverser.
        helper.assertTrue(cab.levers().size() == 8 && model.levers().size() == 8, Component.literal("the stand's eight handles, got " + cab.levers()));
        helper.assertTrue(cab.levers().stream().map(lever -> lever.group()).toList().equals(List.of("lever_throttle", "lever_reverser", "lever_brake", "lever_horn", "lever_bell",
                "lever_front_light", "lever_rear_light", "lever_ditch_lights")),
                Component.literal("the throttle, the reverser, the dynamic brake, the horn, the bell and the three light switches, got " + cab.levers()));
        helper.assertTrue(cab.lever(StockDefinition.Control.BRAKE).orElseThrow().pivotZ() > cab.lever(StockDefinition.Control.THROTTLE).orElseThrow().pivotZ() + 5,
                Component.literal("the dynamic brake's shaft is left of the throttle's as the engineer looks at them"));
        // The other two are on the face of the tall box behind the controller: the horn's lever at the top, the bell's
        // knob at the bottom.
        StockCollision.Box horn = model.levers().get(3).bounds(), bell = model.levers().get(4).bounds();
        helper.assertTrue(horn != null && bell != null && horn.minX() > 10 * px && horn.maxX() < 15 * px && bell.minX() > 10 * px && bell.maxX() < 15 * px
                && horn.minZ() > 89 * px && horn.maxZ() < 96 * px && bell.minZ() > 89 * px && bell.maxZ() < 96 * px && horn.minY() > bell.maxY() + 8 * px,
                Component.literal("the horn over the bell on the tall box's face, got " + horn + " and " + bell));
        double below = Double.NEGATIVE_INFINITY;
        for (StockDefinition.Control control : List.of(StockDefinition.Control.REVERSER, StockDefinition.Control.THROTTLE, StockDefinition.Control.BRAKE)) {
            StockDefinition.Lever lever = cab.lever(control).orElseThrow();
            StockCollision.Box handle = model.levers().get(cab.levers().indexOf(lever)).bounds();
            // The face it's on is turned a little to the engineer, and the handle stands square out of it: out across
            // the cab and a little back.
            helper.assertTrue(handle != null && handle.minX() <= lever.pivotX() * px && handle.minX() > (lever.pivotX() - 1) * px && handle.maxX() > 15 * px
                    && handle.maxX() < 20 * px && handle.minZ() < lever.pivotZ() * px && handle.maxZ() > (lever.pivotZ() + 2) * px && handle.maxZ() < 89 * px
                    && handle.minY() > below,
                    Component.literal("the " + lever.name() + "'s handle stands out of the face from its shaft, got " + handle));
            below = handle.maxY();
            helper.assertTrue(near(lever.angle(0), lever.from()) && near(lever.angle(1), lever.to()) && near(lever.angle(0.5), (lever.from() + lever.to()) / 2),
                    Component.literal("and swings evenly from its first place to its last"));
        }
        // A handle is looked at from the chair with nothing in the way. From outside the cab the side wall is, through
        // its window as much as through its plate; and from out on the hood's walkway, the front wall.
        List<StockCollision.Box> walls = new ArrayList<>(model.body().boxes());
        model.doors().forEach(door -> walls.addAll(door.boxes()));
        StockCollision.Box throttle = model.levers().get(cab.levers().indexOf(cab.lever(StockDefinition.Control.THROTTLE).orElseThrow())).bounds();
        Vec3d grip = new Vec3d(throttle.maxX() - px, (throttle.minY() + throttle.maxY()) / 2, (throttle.minZ() + throttle.maxZ()) / 2);
        Vec3d seated = new Vec3d(24 * px, 82 * px, 93 * px), standing = new Vec3d(20 * px, 78 * px, 104 * px);
        for (Vec3d eye : List.of(seated, standing)) {
            double met = StockCollision.meets(walls, eye, grip.subtract(eye).normalize(), null);
            helper.assertTrue(met > grip.distanceTo(eye) - px, Component.literal("nothing between " + eye + " and the throttle, got " + met + " of " + grip.distanceTo(eye)));
        }
        Vec3d throughWindow = new Vec3d(45 * px, 82 * px, 90 * px), throughPlate = new Vec3d(45 * px, 62 * px, 90 * px), fromHood = new Vec3d(10 * px, 70 * px, 40 * px);
        for (Vec3d eye : List.of(throughWindow, throughPlate, fromHood)) {
            double met = StockCollision.meets(walls, eye, grip.subtract(eye).normalize(), null);
            helper.assertTrue(met < grip.distanceTo(eye) - 4 * px, Component.literal("a wall between " + eye + " and the throttle, got " + met + " of " + grip.distanceTo(eye)));
        }
        // A part's own solid isn't in front of it: the diesel tank is looked at from beside it.
        StockDefinition.Store tank = definition.store(StockDefinition.Hold.TANK).orElseThrow();
        Vec3d tankLow = tank.box().min().scale(px), tankHigh = tank.box().max().scale(px);
        StockCollision.Box tankBox = new StockCollision.Box(tankLow.x(), tankLow.y(), tankLow.z(), tankHigh.x(), tankHigh.y(), tankHigh.z());
        Vec3d tankSide = new Vec3d(60 * px, 20 * px, 0), tankWay = new Vec3d(-1, 0, 0);
        helper.assertTrue(StockCollision.meets(walls, tankSide, tankWay, tankBox) >= StockCollision.enters(tankBox, tankSide, tankWay) - px,
                Component.literal("the tank isn't hidden by itself, got " + StockCollision.meets(walls, tankSide, tankWay, tankBox)));
        Vec3d overhead = new Vec3d(0, 85 * px, 100 * px);
        Vec3d downward = new Vec3d(0, tankLow.y() + px, -3 * px).subtract(overhead).normalize();
        helper.assertTrue(StockCollision.meets(walls, overhead, downward, tankBox) < StockCollision.enters(tankBox, overhead, downward) - 4 * px,
                Component.literal("but it is by the cab's floor, got " + StockCollision.meets(walls, overhead, downward, tankBox) + " of " + StockCollision.enters(tankBox, overhead, downward)));
        // And out at the front: the door beside the hood, shut and open.
        Vec3d byFront = new Vec3d(-25 * px, 51 * px, 80 * px);
        StockCollision.Move frontShut = StockCollision.move(shut, byFront, halfWidth, height, new Vec3d(0, -0.08, -1), true);
        helper.assertTrue(frontShut.blockedZ() && near(frontShut.moved().z(), -(6 * px - halfWidth)), Component.literal("the shut front door is in the way, got " + frontShut));
        StockCollision.Move frontOpen = StockCollision.move(open, byFront, halfWidth, height, new Vec3d(0, -0.08, -1), true);
        helper.assertTrue(!frontOpen.blockedZ() && near(frontOpen.moved().z(), -1), Component.literal("open, they walk out onto its steps, got " + frontOpen));

        // On the track: a player by the rear door opens it, and it stays open in what's saved; one far off can't.
        line(helper, 0, 19, 1);
        Vehicle vehicle = place(helper, MIDDLE, EAST);
        StockEntity stock = entity(helper, vehicle);
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        Vec3d far = vehicle.pose().point(new Vec3d(0, 51, 400)), by = vehicle.pose().point(new Vec3d(0, 51, 121));
        player.setPos(far.x(), far.y(), far.z());
        helper.assertFalse(stock.useDoor(player, 1) || vehicle.doorOpen(1), Component.literal("a door isn't worked from far off"));
        player.setPos(by.x(), by.y(), by.z());
        helper.assertTrue(stock.useDoor(player, 1) && vehicle.doorOpen(1) && stock.doorOpen(1) && !vehicle.doorOpen(0) && !stock.doorOpen(0),
                Component.literal("the rear door opens, and only it"));
        helper.assertFalse(stock.useDoor(player, 2), Component.literal("there's no third door"));
        Vehicle saved = Vehicle.CODEC.parse(NbtOps.INSTANCE, Vehicle.CODEC.encodeStart(NbtOps.INSTANCE, vehicle).getOrThrow()).getOrThrow();
        helper.assertTrue(saved.doorOpen(1) && !saved.doorOpen(0), Component.literal("and is saved open"));
        helper.assertTrue(stock.useDoor(player, 1) && !vehicle.doorOpen(1) && !stock.doorOpen(1), Component.literal("used again, it shuts"));

        // The handles are moved a place at a time by a player within reach, and keep the rules the keys do: the
        // throttle opens only with the reverser set, and the reverser moves only with the throttle closed.
        LocomotiveEntity locomotive = (LocomotiveEntity) stock;
        player.setPos(far.x(), far.y(), far.z());
        helper.assertFalse(locomotive.lever(player, StockDefinition.Control.BRAKE, -1) || vehicle.brake() != Vehicle.NOTCHES, Component.literal("a handle isn't moved from far off"));
        Vec3d beside = vehicle.pose().point(new Vec3d(16, 54, 90));
        player.setPos(beside.x(), beside.y(), beside.z());
        helper.assertTrue(locomotive.lever(player, StockDefinition.Control.BRAKE, -1) && vehicle.brake() == Vehicle.NOTCHES - 1, Component.literal("the brake comes off a notch"));
        helper.assertFalse(locomotive.lever(player, StockDefinition.Control.BRAKE, 0), Component.literal("no way is no move"));
        helper.assertTrue(locomotive.lever(player, StockDefinition.Control.THROTTLE, 1) && vehicle.throttle() == 1 && vehicle.reverser() == 0,
                Component.literal("the throttle opens in neutral too"));
        helper.assertTrue(!locomotive.lever(player, StockDefinition.Control.REVERSER, 1) && vehicle.reverser() == 0, Component.literal("and holds the reverser there while it's open"));
        helper.assertTrue(locomotive.lever(player, StockDefinition.Control.THROTTLE, -1) && vehicle.throttle() == 0, Component.literal("closed again"));
        helper.assertTrue(locomotive.lever(player, StockDefinition.Control.REVERSER, 1) && vehicle.reverser() == 1, Component.literal("the reverser goes forward"));
        helper.assertFalse(locomotive.lever(player, StockDefinition.Control.REVERSER, 1), Component.literal("and no further"));
        helper.assertTrue(locomotive.lever(player, StockDefinition.Control.THROTTLE, 1) && vehicle.throttle() == 1, Component.literal("the throttle opens a notch"));
        helper.assertTrue(!locomotive.lever(player, StockDefinition.Control.REVERSER, -1) && vehicle.reverser() == 1, Component.literal("the reverser doesn't move with the throttle open"));
        helper.assertTrue(locomotive.lever(player, StockDefinition.Control.THROTTLE, -1) && vehicle.throttle() == 0 && !locomotive.lever(player, StockDefinition.Control.THROTTLE, -1),
                Component.literal("the throttle closes, and no further"));
        helper.assertTrue(locomotive.lever(player, StockDefinition.Control.REVERSER, -1) && locomotive.lever(player, StockDefinition.Control.REVERSER, -1) && vehicle.reverser() == -1,
                Component.literal("the reverser goes back through neutral to reverse"));
        vehicle.setControls(0, 0, Vehicle.NOTCHES);

        // Getting up from the chair, the driver stands on the cab's floor behind the control stand.
        player.setPos(locomotive.getPassengerRidingPosition(player));
        helper.assertTrue(locomotive.sit(player), Component.literal("sitting down"));
        Vec3d exit = vehicle.pose().point(cab.exit().get());
        helper.assertTrue(TrackNodes.toVec3d(locomotive.getDismountLocationForPassenger(player)).distanceTo(exit) < 1e-6,
                Component.literal("they get up onto the floor, at " + locomotive.getDismountLocationForPassenger(player) + " for " + exit));
        player.stopRiding();
        done(helper, vehicle);
    }

    private static boolean near(double value, double wanted) {
        return Math.abs(value - wanted) < 1e-4;
    }

    // A locomotive's lights: a headlight at its front and one at its rear, and a pair of ditch lights low on its
    // front, each set switched off, dim or bright by its own switch on the control stand. Lit, a lamp lights the world
    // with light blocks in the air the way it faces: a headlight a little way dim and a long way bright, a ditch light
    // the ground to its own side. They're taken away again when the lamp is switched off or the locomotive is gone,
    // and nothing that isn't air is taken for one.
    static void lights(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<StockDefinition.Control> switches = List.of(StockDefinition.Control.FRONT_LIGHT, StockDefinition.Control.REAR_LIGHT, StockDefinition.Control.DITCH_LIGHTS);
        for (ResourceKey<StockDefinition> key : List.of(MP15DC, GP38_2, SD9043MAC, SD60M)) {
            StockDefinition definition = ModRegistries.stock(level.registryAccess(), key);
            StockDefinition.Cab cab = definition.cab().orElseThrow();
            StockModel model = model(helper, definition);
            for (StockDefinition.Lights set : StockDefinition.Lights.values()) {
                List<StockDefinition.Light> lamps = definition.lights().stream().filter(lamp -> lamp.set() == set).toList();
                helper.assertTrue(lamps.size() == (set == StockDefinition.Lights.DITCH ? 2 : 1) && lamps.stream().allMatch(lamp -> near(lamp.facing().length(), 1)
                        && lamp.facing().z() == (set == StockDefinition.Lights.REAR ? 1 : -1) && lamp.at().z() * lamp.facing().z() > 100 && lamp.width() >= 3 && lamp.height() >= 3),
                        Component.literal(key.identifier() + " has its " + set.getSerializedName() + " lamps at its end, facing out, got " + lamps));
                helper.assertTrue(set != StockDefinition.Lights.DITCH || near(lamps.get(0).at().x(), -lamps.get(1).at().x()) && Math.abs(lamps.get(0).at().x()) > 10
                        && lamps.get(0).at().y() < 45, Component.literal(key.identifier() + " has a ditch light low on each side, got " + lamps));
            }
            for (StockDefinition.Control control : switches) {
                StockDefinition.Lever lever = cab.lever(control).orElse(null);
                helper.assertTrue(control.places() == 3 && !control.pressed() && control.lights() != null && lever != null
                        && model.levers().get(cab.levers().indexOf(lever)).bounds() != null, Component.literal(key.identifier() + " has a switch for " + control.getSerializedName()));
            }
        }
        helper.assertTrue(StockDefinition.Control.THROTTLE.lights() == null && StockDefinition.Control.BELL.lights() == null
                && StockDefinition.Control.FRONT_LIGHT.lights() == StockDefinition.Lights.FRONT && StockDefinition.Control.REAR_LIGHT.lights() == StockDefinition.Lights.REAR
                && StockDefinition.Control.DITCH_LIGHTS.lights() == StockDefinition.Lights.DITCH, Component.literal("each switch has its set"));

        // The lights go up to twenty blocks ahead and to either side, past the test's own structure: the chunks
        // they'd be in are loaded first, or they'd be left out, as in a chunk that isn't.
        loadChunks(helper, new BlockPos(-8, 0, -12), new BlockPos(64, 0, 14));
        line(helper, 0, 55, 1);
        Vehicle vehicle = place(helper, MP15DC, new BlockPos(25, 2, 1), EAST);
        LocomotiveEntity locomotive = (LocomotiveEntity) entity(helper, vehicle);
        StockDefinition definition = locomotive.definition();
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        Vec3d far = vehicle.pose().point(new Vec3d(0, 51, 400)), beside = vehicle.pose().point(new Vec3d(16, 54, 90));
        int off = StockDefinition.Lights.OFF, dim = StockDefinition.Lights.DIM, bright = StockDefinition.Lights.BRIGHT;
        StockDefinition.Lights front = StockDefinition.Lights.FRONT, rear = StockDefinition.Lights.REAR, ditch = StockDefinition.Lights.DITCH;
        helper.assertTrue(vehicle.lights() == 0 && locomotive.light(front) == off, Component.literal("new, its lights are off"));
        player.setPos(far.x(), far.y(), far.z());
        helper.assertFalse(locomotive.lever(player, StockDefinition.Control.FRONT_LIGHT, 1) || vehicle.light(front) != off, Component.literal("a switch isn't worked from far off"));
        player.setPos(beside.x(), beside.y(), beside.z());
        helper.assertFalse(locomotive.lever(player, StockDefinition.Control.FRONT_LIGHT, -1), Component.literal("off is as far down as it goes"));
        helper.assertTrue(locomotive.lever(player, StockDefinition.Control.FRONT_LIGHT, 1) && vehicle.light(front) == dim && locomotive.light(front) == dim
                && locomotive.place(StockDefinition.Control.FRONT_LIGHT) == 1 && vehicle.light(rear) == off && vehicle.light(ditch) == off && locomotive.light(rear) == off,
                Component.literal("up a place, the front light is dim, and only it"));

        // Dim: one block of light a little way ahead of the lens, in the air over the track.
        StockDefinition.Light headlight = definition.lights().stream().filter(lamp -> lamp.set() == front).findFirst().orElseThrow();
        Vec3d lens = vehicle.pose().point(headlight.at()), ahead = vehicle.pose().forward();
        Map<Long, Integer> lit = new HashMap<>();
        List<Train> own = List.of(vehicle.train());
        helper.assertTrue(TrainLights.tick(level, own, lit) && lit.size() == 1, Component.literal("dim, one block of light, got " + lit));
        BlockPos near = BlockPos.of(lit.keySet().iterator().next());
        double out = TrackNodes.toVec3d(net.minecraft.world.phys.Vec3.atCenterOf(near)).subtract(lens).dot(ahead);
        helper.assertTrue(level.getBlockState(near).is(Blocks.LIGHT) && level.getBlockState(near).getValue(LightBlock.LEVEL) == 10 && lit.get(near.asLong()) == 10
                && out > 1.5 && out < 3.5 && near.getY() > vehicle.pose().origin().y(), Component.literal("ahead of the lens, got " + near + ", " + out + " out"));
        helper.assertFalse(TrainLights.tick(level, own, lit), Component.literal("and nothing changes while it stands"));

        // Bright: four, the furthest twenty blocks out, and the near one brighter.
        helper.assertTrue(locomotive.lever(player, StockDefinition.Control.FRONT_LIGHT, 1) && vehicle.light(front) == bright && locomotive.light(front) == bright
                && !locomotive.lever(player, StockDefinition.Control.FRONT_LIGHT, 1), Component.literal("up another, it's bright, and that's as far as it goes"));
        helper.assertTrue(TrainLights.tick(level, own, lit) && lit.size() == 4 && lit.get(near.asLong()) == 15 && level.getBlockState(near).getValue(LightBlock.LEVEL) == 15,
                Component.literal("bright, four blocks of light, got " + lit));
        double furthest = 0;
        for (long key : lit.keySet()) {
            BlockPos pos = BlockPos.of(key);
            helper.assertTrue(level.getBlockState(pos).is(Blocks.LIGHT), Component.literal("each is a light block, got " + level.getBlockState(pos)));
            furthest = Math.max(furthest, TrackNodes.toVec3d(net.minecraft.world.phys.Vec3.atCenterOf(pos)).subtract(lens).dot(ahead));
        }
        helper.assertTrue(furthest > 19 && furthest < 21, Component.literal("the furthest twenty blocks out, got " + furthest));
        Vehicle saved = Vehicle.CODEC.parse(NbtOps.INSTANCE, Vehicle.CODEC.encodeStart(NbtOps.INSTANCE, vehicle).getOrThrow()).getOrThrow();
        helper.assertTrue(saved.light(front) == bright && saved.light(rear) == off && saved.light(ditch) == off, Component.literal("what they're switched to is saved"));

        // Something built where one stands takes its place: it's left alone, and the light goes above it.
        level.setBlockAndUpdate(near, Blocks.STONE.defaultBlockState());
        helper.assertTrue(TrainLights.tick(level, own, lit) && lit.size() == 4 && !lit.containsKey(near.asLong()) && level.getBlockState(near).is(Blocks.STONE)
                && lit.containsKey(near.above().asLong()) && level.getBlockState(near.above()).is(Blocks.LIGHT), Component.literal("a block in its place isn't touched, got " + lit));
        level.setBlockAndUpdate(near, Blocks.AIR.defaultBlockState());

        // The ditch lights: one more each, to its own side of the track. The rear light, dim: one behind.
        helper.assertTrue(locomotive.lever(player, StockDefinition.Control.DITCH_LIGHTS, 1) && locomotive.lever(player, StockDefinition.Control.DITCH_LIGHTS, 1)
                && vehicle.light(ditch) == bright && locomotive.lever(player, StockDefinition.Control.REAR_LIGHT, 1) && vehicle.light(rear) == dim && vehicle.light(front) == bright,
                Component.literal("the ditch lights bright and the rear light dim"));
        Set<Long> before = Set.copyOf(lit.keySet());
        helper.assertTrue(TrainLights.tick(level, own, lit) && lit.size() == 7, Component.literal("three more, got " + lit));
        Vec3d right = cross(ahead, new Vec3d(0, 1, 0));
        int left = 0, rightward = 0, behind = 0;
        for (long key : lit.keySet()) {
            if (!before.contains(key)) {
                Vec3d from = TrackNodes.toVec3d(net.minecraft.world.phys.Vec3.atCenterOf(BlockPos.of(key))).subtract(vehicle.pose().origin());
                behind += from.dot(ahead) < 0 && lit.get(key) == 10 ? 1 : 0;
                left += from.dot(ahead) > 0 && from.dot(right) < -1.5 && lit.get(key) == 13 ? 1 : 0;
                rightward += from.dot(ahead) > 0 && from.dot(right) > 1.5 && lit.get(key) == 13 ? 1 : 0;
            }
        }
        helper.assertTrue(left == 1 && rightward == 1 && behind == 1, Component.literal("one to each side ahead and one behind, got " + left + ", " + rightward + " and " + behind));

        // Switched off, they're taken away; and when the locomotive is gone, so is what's left.
        Set<Long> all = Set.copyOf(lit.keySet());
        helper.assertTrue(locomotive.lever(player, StockDefinition.Control.FRONT_LIGHT, -1) && locomotive.lever(player, StockDefinition.Control.FRONT_LIGHT, -1)
                && locomotive.lever(player, StockDefinition.Control.DITCH_LIGHTS, -1) && locomotive.lever(player, StockDefinition.Control.DITCH_LIGHTS, -1)
                && vehicle.light(front) == off && vehicle.light(ditch) == off && locomotive.light(front) == off, Component.literal("switched off again"));
        helper.assertTrue(TrainLights.tick(level, own, lit) && lit.size() == 1, Component.literal("only the rear light's is left, got " + lit));
        helper.assertTrue(TrainLights.tick(level, List.of(), lit) && lit.isEmpty() && all.stream().allMatch(key -> level.getBlockState(BlockPos.of(key)).isAir()),
                Component.literal("gone, it leaves no light behind, got " + lit));
        helper.assertFalse(TrainLights.tick(level, List.of(), lit), Component.literal("and there's nothing more to do"));
        done(helper, vehicle);
    }

    // The switch key: from the cab of a locomotive standing on a line short of a turnout, it throws that turnout, the
    // next switch ahead of the train's leading wheel, and the driver is told which way it's set and how far off it is.
    // Ahead is the way the reverser is set, or in neutral the way the driver looks: behind this one there's no switch.
    // Driven on, the locomotive takes the curve the switch was thrown for.
    static void throwsSwitch(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        // A line south from (8, 2, 0) to (8, 2, 32), and a curve leaving it at (8, 2, 20), turning east to (16, 2, 28).
        for (int x = 0; x <= 18; x++) {
            for (int z = 0; z <= 34; z++) {
                helper.setBlock(new BlockPos(x, 1, z), Blocks.STONE);
            }
        }
        BlockPos node = new BlockPos(8, 2, 20);
        for (int z = 0; z <= 20; z++) {
            BlockPos pos = new BlockPos(8, 2, z);
            helper.setBlock(pos, ModBlocks.TRACK.get().stateFor(level, helper.absolutePos(pos), TrackShape.NORTH_SOUTH));
        }
        TrackConnection curve = null;
        for (BlockPos[] to : new BlockPos[][] {{new BlockPos(8, 2, 32)}, {new BlockPos(16, 2, 28)}}) {
            boolean turns = to[0].getX() != 8;
            TrackPlacement.Plan plan = TrackPlacement.plan(level, helper.absolutePos(node), Dir8.SOUTH, helper.absolutePos(to[0]),
                    turns ? Dir8.EAST : Dir8.SOUTH, CurveFit.Size.WIDE, CurveFit.Limits.DEFAULT, 1.0);
            helper.assertTrue(plan instanceof TrackPlacement.Build, Component.literal("expected a build to " + to[0] + ", got " + plan));
            TrackPlacement.build(level, null, (TrackPlacement.Build) plan);
            curve = turns ? ((TrackPlacement.Build) plan).connection() : curve;
        }
        TrackGraphs.flush(level);
        TrackGraph graph = TrackGraph.get(level);
        Trains trains = Trains.get(level);

        Vehicle vehicle = place(helper, new BlockPos(8, 2, 8), new Vec3d(0, 0, 1));
        Train train = vehicle.train();
        TrackPosition lead = train.leading(graph, true), tail = train.leading(graph, false);
        helper.assertTrue(lead != null && tail != null, Component.literal("the train's leading wheels are on the track"));
        // Its front wheel is 105.5 px ahead of its middle, the turnout's node 12 blocks ahead of that.
        TrackTurnouts.Ahead ahead = TrackTurnouts.ahead(level, lead, 128);
        helper.assertTrue(ahead != null && ahead.turnout().node().equals(helper.absolutePos(node)) && ahead.turnout().dir() == Dir8.SOUTH,
                Component.literal("the turnout is the switch ahead, got " + ahead));
        helper.assertTrue(Math.abs(ahead.distance() - (12 - 105.5 / 16)) < 1e-6, Component.literal("how far ahead it is, got " + ahead.distance()));
        helper.assertTrue(TrackTurnouts.ahead(level, lead, 4) == null, Component.literal("out of reach, it isn't found"));
        helper.assertTrue(TrackTurnouts.ahead(level, tail, 128) == null, Component.literal("there's no switch behind"));

        LocomotiveEntity locomotive = (LocomotiveEntity) entity(helper, vehicle);
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.setPos(locomotive.getPassengerRidingPosition(player));
        helper.assertTrue(locomotive.sit(player) && player.getVehicle() == locomotive, Component.literal("sitting in its chair gets the player in"));
        helper.assertTrue(TrackTurnouts.at(level, helper.absolutePos(node), Dir8.SOUTH).set().straight(), Component.literal("set straight to start with"));
        // In neutral it's the way the driver looks, which is south, as the locomotive faces.
        player.setYRot(0);
        player.setXRot(0);
        locomotive.throwSwitch(player);
        TrackTurnouts.Turnout thrown = TrackTurnouts.at(level, helper.absolutePos(node), Dir8.SOUTH);
        helper.assertValueEqual(thrown.set().curve(), curve, Component.literal("the switch is thrown for the curve"));
        // The curve turns east, which is on the left of someone looking south.
        helper.assertTrue(thrown.name(thrown.set()).equals("left") && thrown.left().curve() != null && thrown.right().straight(), Component.literal("the curve is its left"));
        helper.assertValueEqual(LocomotiveEntity.SWITCH_ROUTES.get(locomotive.noticeCode() - LocomotiveEntity.NOTICE_SWITCH), "left",
                Component.literal("the driver is told which way it's set"));
        helper.assertTrue(TrackTurnouts.seen("left", Dir8.SOUTH, 0, -1).equals("right") && TrackTurnouts.seen("left", Dir8.SOUTH, 1, 1).equals("left")
                && TrackTurnouts.seen("straight", Dir8.SOUTH, 0, -1).equals("straight"), Component.literal("looking back at it, its left is on the right"));
        helper.assertValueEqual(locomotive.noticeDistance(), 5, Component.literal("and how far ahead it is, in blocks"));
        TrackGraph.Route route = graph.route(helper.absolutePos(node), Dir8.SOUTH);
        helper.assertTrue(route != null && route.far().equals(curve.other(helper.absolutePos(node))), Component.literal("the graph's switch takes the curve"));

        // In reverse, ahead is behind it, where there's no switch: nothing is thrown.
        vehicle.setControls(0, -1, Vehicle.NOTCHES);
        int before = locomotive.notice();
        locomotive.throwSwitch(player);
        helper.assertTrue(locomotive.noticeCode() == LocomotiveEntity.NOTICE_NO_SWITCH && locomotive.notice() != before,
                Component.literal("in reverse there's no switch ahead, got " + locomotive.noticeCode()));
        helper.assertValueEqual(TrackTurnouts.at(level, helper.absolutePos(node), Dir8.SOUTH).set().curve(), curve, Component.literal("and the switch stays"));

        // Forward again, another press throws it back; and one more for the curve, which the locomotive then takes.
        vehicle.setControls(0, 1, Vehicle.NOTCHES);
        locomotive.throwSwitch(player);
        helper.assertTrue(TrackTurnouts.at(level, helper.absolutePos(node), Dir8.SOUTH).set().straight() && locomotive.noticeCode() == LocomotiveEntity.NOTICE_SWITCH,
                Component.literal("thrown back, it's set straight on"));
        locomotive.throwSwitch(player);
        player.stopRiding();
        vehicle.setControls(2, 1, 0);
        Vec3d corner = TrackNodes.toVec3d(Vec3.atLowerCornerOf(helper.absolutePos(BlockPos.ZERO)));
        for (int tick = 0; tick < 600 && vehicle.pose().origin().x() - corner.x() < 11; tick++) {
            trains.tick(level);
        }
        helper.assertTrue(vehicle.pose().origin().x() - corner.x() >= 11, Component.literal("driven on, it takes the curve, to "
                + vehicle.pose().origin().subtract(corner)));
        // Past it, the turnout is behind the leading wheel: no switch ahead on the curve's far side.
        helper.assertTrue(TrackTurnouts.ahead(level, vehicle.train().leading(graph, true), 128) == null, Component.literal("past it, there's none ahead"));
        vehicle.setControls(0, 1, Vehicle.NOTCHES);
        done(helper, vehicle);
    }

    // The tank car stands on the track as rolling stock: nobody gets into it, it doesn't pull itself whatever its
    // controls say, and given a shove with its brake off it rolls and is slowed by its own drag.
    static void tankCar(GameTestHelper helper) {
        line(helper, 0, 22, 1);
        ServerLevel level = helper.getLevel();
        TrackGraph graph = TrackGraph.get(level);
        Trains trains = Trains.get(level);
        Vehicle vehicle = place(helper, TANK_CAR, new BlockPos(11, 2, 1), EAST);
        StockEntity stock = entity(helper, vehicle);
        helper.assertTrue(stock instanceof RollingStockEntity, Component.literal("rolling stock, got " + stock));
        List<Vec3d> axles = axlePoints(helper, vehicle);
        helper.assertTrue(Math.abs(axles.getFirst().x() - axles.getLast().x() - 2 * 145.6 / 16) < 1e-6, Component.literal("its axles are where its trucks put them"));
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        helper.assertFalse(stock.getParts()[4].interact(player, InteractionHand.MAIN_HAND, Vec3.ZERO).consumesAction() || player.isPassenger(),
                Component.literal("nobody gets into a tank car"));

        Train train = vehicle.train();
        vehicle.setControls(Vehicle.NOTCHES, 1, 0);
        helper.assertFalse(train.tick(level.registryAccess(), graph, trains), Component.literal("it doesn't pull itself"));
        train.setSpeed(1);
        double from = vehicle.pose().origin().x();
        for (int tick = 0; tick < 20; tick++) {
            train.tick(level.registryAccess(), graph, trains);
        }
        double rolled = vehicle.pose().origin().x() - from;
        helper.assertTrue(rolled > 0.95 && rolled < 1 && train.speed() > 0.95 && train.speed() < 1,
                Component.literal("shoved, it rolls, slowing a little: " + rolled + " blocks, now at " + train.speed()));
        done(helper, vehicle);
    }

    // A locomotive runs up to a tank car and stops against it, coupler to coupler. Its coupler there couples them into
    // one train, which it pulls and pushes as one, the car's brake working with the locomotive's; worked again the
    // coupler lets go, and the car is left standing with its brake on.
    static void couples(GameTestHelper helper) {
        line(helper, 0, 44, 1);
        ServerLevel level = helper.getLevel();
        TrackGraph graph = TrackGraph.get(level);
        Trains trains = Trains.get(level);
        StockDefinition locomotiveDefinition = mp15dc(helper), carDefinition = ModRegistries.stock(level.registryAccess(), TANK_CAR);
        Vehicle locomotive = place(helper, new BlockPos(8, 2, 1), EAST);
        Vehicle car = place(helper, TANK_CAR, new BlockPos(32, 2, 1), EAST);
        helper.assertValueEqual(trains.work(level, locomotive, true), Trains.Coupling.NOTHING, Component.literal("with the car 3.6 blocks off"));

        // Up to the car: it stops with its front coupler's face on the car's rear one's.
        locomotive.setControls(2, 1, 0);
        run(helper, locomotive.train(), 400);
        locomotive.setControls(0, 1, 0);
        double gap = car.face(carDefinition, false).x() - locomotive.face(locomotiveDefinition, true).x();
        helper.assertTrue(gap > -1e-9 && gap < 1e-3, Component.literal("it stops against the car, the couplers " + gap + " apart"));
        helper.assertValueEqual(trains.work(level, locomotive, false), Trains.Coupling.NOTHING, Component.literal("with nothing behind it"));

        helper.assertValueEqual(trains.work(level, locomotive, true), Trains.Coupling.COUPLED, Component.literal("against the car"));
        Train train = locomotive.train();
        helper.assertTrue(car.train() == train && train.vehicles().equals(List.of(car, locomotive)) && !car.flipped() && !locomotive.flipped(),
                Component.literal("one train, the car ahead of the locomotive, got " + train.vehicles()));
        helper.assertTrue(train.coupled(locomotive, true) && !train.coupled(locomotive, false) && train.coupled(car, false) && !train.coupled(car, true),
                Component.literal("coupled where they meet, and nowhere else"));
        helper.assertValueEqual(trains.trains().stream().filter(each -> each == train).count(), 1L, Component.literal("the train is on the track"));
        trains.tick(level);
        helper.assertTrue(entity(helper, locomotive).coupled(true) && !entity(helper, locomotive).coupled(false) && entity(helper, car).coupled(false),
                Component.literal("their entities show the couplers shut"));

        // Backing away, it takes the car with it: the car's own brake is on, but in a train the locomotive's works both.
        double locomotiveFrom = locomotive.pose().origin().x(), carFrom = car.pose().origin().x();
        locomotive.setControls(4, -1, 0);
        for (int tick = 0; tick < 40; tick++) {
            train.tick(level.registryAccess(), graph, trains);
        }
        double pulled = locomotiveFrom - locomotive.pose().origin().x();
        helper.assertTrue(pulled > 0.5 && Math.abs(carFrom - car.pose().origin().x() - pulled) < 1e-6,
                Component.literal("it pulls the car west with it, " + pulled + " blocks and " + (carFrom - car.pose().origin().x())));
        helper.assertTrue(train.speed() < 0, Component.literal("the train is running backwards, as the car faces"));
        locomotive.setControls(0, -1, Vehicle.NOTCHES);
        run(helper, train, 200);

        // A vehicle is drawn up behind the one ahead of it, never through it. Stood with its coupler as far past the
        // car's as it should be short of it (where a reverse curve could leave it, and where the two couplers' pivots
        // are just as far apart), the locomotive is drawn back to its place as soon as the train rolls.
        double drawbar = carDefinition.coupler(false).reach() + locomotiveDefinition.coupler(true).reach();
        TrackStretch under = TrackStretch.around(graph, locomotive.pose().axles().getFirst(), 40, 40);
        StockPose through = under == null ? null : StockPose.at(under, locomotiveDefinition, 2 * drawbar);
        helper.assertTrue(through != null, Component.literal("the locomotive can be stood two couplers' lengths on"));
        locomotive.setPose(through);
        helper.assertTrue(Math.abs(car.pivot(carDefinition, false).distanceTo(locomotive.pivot(locomotiveDefinition, true)) - drawbar) < 1e-6
                && locomotive.face(locomotiveDefinition, true).x() > car.face(carDefinition, false).x() + 1, Component.literal("it stands through the car's end"));
        locomotive.setControls(2, -1, 0);
        for (int tick = 0; tick < 10; tick++) {
            train.tick(level.registryAccess(), graph, trains);
        }
        gap = car.face(carDefinition, false).x() - locomotive.face(locomotiveDefinition, true).x();
        helper.assertTrue(Math.abs(gap) < 2e-3, Component.literal("it's drawn back behind the car, coupler to coupler, " + gap + " apart"));
        locomotive.setControls(0, -1, Vehicle.NOTCHES);
        run(helper, train, 200);

        // Pushing, the car reaches the end of the track first, and the whole train stops there.
        locomotive.setControls(4, 1, 0);
        train.tick(level.registryAccess(), graph, trains);
        run(helper, train, 600);
        double end = helper.absolutePos(BlockPos.ZERO).getX() + 44.5;
        helper.assertTrue(Math.abs(axlePoints(helper, car).getFirst().x() - end) < 1e-3,
                Component.literal("it pushes the car to the end of the track, to " + axlePoints(helper, car).getFirst().x() + " for " + end));
        gap = car.face(carDefinition, false).x() - locomotive.face(locomotiveDefinition, true).x();
        helper.assertTrue(Math.abs(gap) < 2e-3, Component.literal("still coupler to coupler, " + gap + " apart"));
        axlePoints(helper, locomotive);

        // Let go, the car stands with its brake on and the locomotive leaves it.
        locomotive.setControls(0, 1, 0);
        car.setControls(0, 0, 0);
        helper.assertValueEqual(trains.work(level, locomotive, true), Trains.Coupling.UNCOUPLED, Component.literal("coupled to the car"));
        helper.assertTrue(car.train() != locomotive.train() && car.train().vehicles().equals(List.of(car)) && locomotive.train().vehicles().equals(List.of(locomotive)),
                Component.literal("two trains again"));
        helper.assertValueEqual(car.brake(), Vehicle.NOTCHES, Component.literal("the car's brake, left without a locomotive"));
        carFrom = car.pose().origin().x();
        locomotiveFrom = locomotive.pose().origin().x();
        locomotive.setControls(4, -1, 0);
        for (int tick = 0; tick < 20; tick++) {
            locomotive.train().tick(level.registryAccess(), graph, trains);
            car.train().tick(level.registryAccess(), graph, trains);
        }
        helper.assertTrue(locomotive.pose().origin().x() < locomotiveFrom - 0.2 && car.pose().origin().x() == carFrom,
                Component.literal("the locomotive leaves, the car stays"));
        done(helper, locomotive, car);
    }

    // Left to the trains' own ticks, a locomotive that runs into a car couples to it there, and the two go on together
    // with the speed the locomotive brought, shared out by their weights. A coupler is also worked from near it, as a
    // player on foot does.
    static void couplesOnContact(GameTestHelper helper) {
        line(helper, 0, 44, 1);
        ServerLevel level = helper.getLevel();
        Trains trains = Trains.get(level);
        Vehicle locomotive = place(helper, new BlockPos(8, 2, 1), EAST);
        Vehicle car = place(helper, TANK_CAR, new BlockPos(32, 2, 1), EAST);
        locomotive.setControls(2, 1, 0);
        double before = 0;
        for (int tick = 0; tick < 400 && locomotive.train() != car.train(); tick++) {
            before = locomotive.train().speed();
            trains.tick(level);
        }
        Train train = locomotive.train();
        helper.assertTrue(car.train() == train && train.coupled(locomotive, true) && train.coupled(car, false),
                Component.literal("running into the car couples to it"));
        // 112 t at the speed it had (and a tick's pull more) is 141.5 t at this.
        helper.assertTrue(before > 1 && train.speed() > before * 0.75 && train.speed() < before * 0.85,
                Component.literal("the two go on together, slower: " + before + " m/s, then " + train.speed()));
        locomotive.setControls(0, 1, Vehicle.NOTCHES);
        for (int tick = 0; tick < 200 && train.speed() != 0; tick++) {
            trains.tick(level);
        }
        helper.assertTrue(train.speed() == 0 && locomotive.train() == train, Component.literal("and brake to a stand, still coupled"));

        StockDefinition definition = mp15dc(helper);
        Vec3d beside = locomotive.face(definition, true).add(new Vec3d(0, 1.5, 2));
        helper.assertValueEqual(trains.workNear(level, beside.add(new Vec3d(0, 0, 8)), 4), Trains.Coupling.NOTHING, Component.literal("from 10 blocks off"));
        helper.assertValueEqual(trains.workNear(level, beside, 4), Trains.Coupling.UNCOUPLED, Component.literal("from beside the couplers"));
        helper.assertTrue(locomotive.train() != car.train(), Component.literal("parted"));
        helper.assertValueEqual(trains.workNear(level, beside, 4), Trains.Coupling.COUPLED, Component.literal("and from beside them again"));
        helper.assertTrue(locomotive.train() == car.train(), Component.literal("coupled again"));
        done(helper, locomotive, car);
    }

    // Round a curve the two stay coupled: the locomotive runs along the straight, round a quarter turn of 21 blocks'
    // radius and into the car standing beyond it, and backs away again with the car in tow. All the way round, the two
    // couplers' pivots are the length of the two couplers apart, and every wheel is on the track.
    static void couplesRoundCurve(GameTestHelper helper) {
        double worst = roundCurve(helper, 21);
        helper.assertTrue(worst < 1e-5, Component.literal("the couplers' pivots stay their length apart all the way, within " + worst));
        helper.succeed();
    }

    // A quarter turn of 10 blocks' radius is too tight for the two: where one is on the curve and the other on the
    // straight, their ends are further apart than their couplers are long. The train goes round all the same, the
    // couplers as near as they get, and closed up again once it's round.
    static void couplesRoundTightCurve(GameTestHelper helper) {
        double worst = roundCurve(helper, 10);
        helper.assertTrue(worst > 1e-3 && worst < 1.5, Component.literal("the couplers' pivots are drawn apart on the curve, by no more than " + worst));
        helper.succeed();
    }

    // The locomotive round a quarter turn of a radius onto the car, and back with it to the end of the first straight.
    // Says how far from their couplers' length apart the two couplers' pivots got on the way back.
    private static double roundCurve(GameTestHelper helper, int radius) {
        ServerLevel level = helper.getLevel();
        Trains trains = Trains.get(level);
        // A line east from (0, 2, 1), a quarter turn from its end south, and a line on south for 28 blocks.
        int start = 41 - radius, x = start + radius, end = 1 + radius;
        line(helper, 0, start, 1);
        for (int bx = start - 2; bx <= x + 2; bx++) {
            for (int bz = 0; bz <= end + 2; bz++) {
                helper.setBlock(new BlockPos(bx, 1, bz), Blocks.STONE);
            }
        }
        for (int z = end; z <= end + 28; z++) {
            BlockPos pos = new BlockPos(x, 2, z);
            helper.setBlock(pos.below(), Blocks.STONE);
            helper.setBlock(pos, ModBlocks.TRACK.get().stateFor(level, helper.absolutePos(pos), TrackShape.NORTH_SOUTH));
        }
        TrackPlacement.Plan plan = TrackPlacement.plan(level, helper.absolutePos(new BlockPos(start, 2, 1)), Dir8.EAST, helper.absolutePos(new BlockPos(x, 2, end)),
                Dir8.SOUTH, CurveFit.Size.WIDE, CurveFit.Limits.DEFAULT, 1.0);
        helper.assertTrue(plan instanceof TrackPlacement.Build, Component.literal("expected the curve to be built, got " + plan));
        TrackPlacement.build(level, null, (TrackPlacement.Build) plan);
        TrackGraphs.flush(level);

        StockDefinition locomotiveDefinition = mp15dc(helper), carDefinition = ModRegistries.stock(level.registryAccess(), TANK_CAR);
        Vehicle locomotive = place(helper, new BlockPos(9, 2, 1), EAST);
        Vehicle car = place(helper, TANK_CAR, new BlockPos(x, 2, end + 18), new Vec3d(0, 0, 1));
        double drawbar = locomotiveDefinition.coupler(true).reach() + carDefinition.coupler(false).reach();
        locomotive.setControls(2, 1, 0);
        for (int tick = 0; tick < 900 && locomotive.train() != car.train(); tick++) {
            trains.tick(level);
        }
        Vec3d corner = TrackNodes.toVec3d(Vec3.atLowerCornerOf(helper.absolutePos(BlockPos.ZERO)));
        helper.assertTrue(locomotive.train() == car.train(), Component.literal("round the curve and onto the car: the locomotive got to "
                + locomotive.pose().origin().subtract(corner) + " at " + locomotive.train().speed() + " m/s, the pivots "
                + locomotive.pivot(locomotiveDefinition, true).distanceTo(car.pivot(carDefinition, false)) + " apart"));
        double apart = locomotive.pivot(locomotiveDefinition, true).distanceTo(car.pivot(carDefinition, false));
        helper.assertTrue(Math.abs(apart - drawbar) < 1e-5, Component.literal("coupled, the pivots are " + apart + " apart for " + drawbar));

        // Back the way it came, the car after it, until the locomotive is at the end of the first straight: the car is
        // then on the curve, or back round it.
        locomotive.setControls(3, -1, 0);
        double worst = 0, bent = 1;
        for (int tick = 0; tick < 900 && !(locomotive.train().speed() == 0 && locomotive.pose().origin().x() - corner.x() < 8); tick++) {
            trains.tick(level);
            worst = Math.max(worst, Math.abs(locomotive.pivot(locomotiveDefinition, true).distanceTo(car.pivot(carDefinition, false)) - drawbar));
            bent = Math.min(bent, locomotive.pose().forward().dot(car.pose().forward()));
            axlePoints(helper, locomotive);
            axlePoints(helper, car);
        }
        helper.assertTrue(car.pose().origin().z() - corner.z() < end - 8 && car.pose().origin().x() - corner.x() < x - 5 && locomotive.train() == car.train(),
                Component.literal("it draws the car back round the curve, to " + car.pose().origin().subtract(corner)));
        helper.assertTrue(bent < 0.9, Component.literal("the two were at an angle on the curve, as little in line as " + bent));
        apart = locomotive.pivot(locomotiveDefinition, true).distanceTo(car.pivot(carDefinition, false));
        helper.assertTrue(Math.abs(apart - drawbar) < (radius < 15 ? 1.5 : 1e-5), Component.literal("stopped, the pivots are " + apart + " apart for " + drawbar));
        locomotive.setControls(0, -1, Vehicle.NOTCHES);
        for (Vehicle vehicle : List.of(locomotive, car)) {
            trains.remove(level.registryAccess(), vehicle);
        }
        return worst;
    }

    // Nose to nose, the locomotive stands the other way round in the train from the car, and the train still moves as
    // one both ways, each on its own wheels. Taken off the track, the locomotive leaves the car a train of its own.
    static void couplesNoseToNose(GameTestHelper helper) {
        line(helper, 0, 44, 1);
        ServerLevel level = helper.getLevel();
        TrackGraph graph = TrackGraph.get(level);
        Trains trains = Trains.get(level);
        StockDefinition locomotiveDefinition = mp15dc(helper), carDefinition = ModRegistries.stock(level.registryAccess(), TANK_CAR);
        Vec3d west = EAST.scale(-1);
        Vehicle car = place(helper, TANK_CAR, new BlockPos(12, 2, 1), EAST);
        Vehicle locomotive = place(helper, new BlockPos(36, 2, 1), west);
        locomotive.setControls(2, 1, 0);
        run(helper, locomotive.train(), 400);
        locomotive.setControls(0, 1, 0);
        double gap = locomotive.face(locomotiveDefinition, true).x() - car.face(carDefinition, true).x();
        helper.assertTrue(gap > -1e-9 && gap < 1e-3, Component.literal("it runs west up to the car's front, the couplers " + gap + " apart"));
        helper.assertValueEqual(trains.work(level, locomotive, true), Trains.Coupling.COUPLED, Component.literal("front to front"));
        Train train = locomotive.train();
        helper.assertTrue(car.train() == train && locomotive.flipped() != car.flipped(), Component.literal("one train, its two vehicles facing each other"));
        helper.assertTrue(train.coupled(locomotive, true) && train.coupled(car, true) && !train.coupled(locomotive, false) && !train.coupled(car, false),
                Component.literal("coupled by their fronts"));

        // Saved and loaded, each is still the way round it was.
        Tag tag = Trains.CODEC.encodeStart(NbtOps.INSTANCE, trains).getOrThrow();
        Train loaded = Trains.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow().trains().stream().filter(each -> each.id().equals(train.id())).findFirst().orElse(null);
        helper.assertTrue(loaded != null && loaded.vehicles().size() == 2 && loaded.vehicles().getFirst().flipped() == train.vehicles().getFirst().flipped()
                && loaded.vehicles().getLast().flipped() == train.vehicles().getLast().flipped(), Component.literal("the train saves as it's coupled"));

        // The locomotive in reverse backs east, pulling the car by its nose, to the end of the track.
        locomotive.setControls(4, -1, 0);
        train.tick(level.registryAccess(), graph, trains);
        run(helper, train, 600);
        double origin = helper.absolutePos(BlockPos.ZERO).getX();
        helper.assertTrue(Math.abs(axlePoints(helper, locomotive).getLast().x() - (origin + 44.5)) < 1e-3,
                Component.literal("backing, the locomotive's rear axle reaches the east end, at " + axlePoints(helper, locomotive).getLast().x()));
        gap = locomotive.face(locomotiveDefinition, true).x() - car.face(carDefinition, true).x();
        helper.assertTrue(Math.abs(gap) < 2e-3, Component.literal("the car came with it, " + gap + " apart"));
        helper.assertTrue(locomotive.pose().forward().distanceTo(west) < 1e-6 && car.pose().forward().distanceTo(EAST) < 1e-6,
                Component.literal("each still facing its own way"));

        // Forward, it pushes the car west to the other end.
        locomotive.setControls(0, 1, 0);
        locomotive.setControls(4, 1, 0);
        train.tick(level.registryAccess(), graph, trains);
        run(helper, train, 600);
        helper.assertTrue(Math.abs(axlePoints(helper, car).getLast().x() - (origin + 0.5)) < 1e-3,
                Component.literal("pushed, the car's rear axle reaches the west end, at " + axlePoints(helper, car).getLast().x()));
        gap = locomotive.face(locomotiveDefinition, true).x() - car.face(carDefinition, true).x();
        helper.assertTrue(Math.abs(gap) < 2e-3, Component.literal("still coupler to coupler, " + gap + " apart"));

        trains.remove(level.registryAccess(), locomotive);
        helper.assertTrue(trains.trains().contains(car.train()) && car.train().vehicles().equals(List.of(car)) && car.brake() == Vehicle.NOTCHES,
                Component.literal("with the locomotive taken off, the car is a train of its own, braked"));
        helper.assertFalse(trains.trains().contains(train), Component.literal("and the old train is gone"));
        done(helper, car);
    }

    // The handles on a control stand are aimed at by their own shapes, not by the boxes round them, which overlap. Two
    // bars one above the other, 2.5 px apart: a look that meets one is on it; one that passes between them is on the
    // nearer, if it passes within the margin; and a bar that's swung is found where it stands. Then every locomotive's
    // own handles, from the driver's eyes in the chair and from standing on the cab's floor: a look at any part of a
    // handle that's to be seen from there, in each of the handle's places and wherever the others are set, is on the
    // handle it meets first, and each handle is to be seen in each of its places.
    static void leverAim(GameTestHelper helper) {
        double px = StockDefinition.PX, margin = 1.5 * px, far = 4.5;
        StockDefinition.Lever low = new StockDefinition.Lever(StockDefinition.Control.THROTTLE, "low", "lever_low", 0, 0.5, 0, 90, Vec3d.ZERO);
        StockDefinition.Lever high = new StockDefinition.Lever(StockDefinition.Control.REVERSER, "high", "lever_high", 0, 0.5, 0, 0, Vec3d.ZERO);
        List<StockDefinition.Lever> bars = List.of(low, high);
        StockDefinition stand = withLevers(helper, bars);
        List<StockModel.Piece> barPieces = model(stand, box("lever_low.bar", 0, 10, 0, 6, 11, 1) + box("lever_high.bar", 0, 13.5, 0, 6, 14.5, 1)).levers();
        ToDoubleFunction<StockDefinition.Lever> first = lever -> 0, last = lever -> 1;
        Vec3d back = new Vec3d(0, 0, -1);
        LeverAim.Aim met = LeverAim.find(bars, barPieces, first, new Vec3d(3 * px, 10.5 * px, 20 * px), back, far, margin);
        helper.assertTrue(met != null && met.lever() == 0 && near(met.at(), 19 * px), Component.literal("a look at the lower bar is on it, at its face, got " + met));
        met = LeverAim.find(bars, barPieces, first, new Vec3d(3 * px, 14 * px, 20 * px), back, far, margin);
        helper.assertTrue(met != null && met.lever() == 1 && near(met.at(), 19 * px), Component.literal("and one at the upper bar on that, got " + met));
        // Between them: 2.5 px, so some of it is within the margin of both.
        for (double[] between : new double[][] {{11.4, 0}, {11.9, 0}, {12.2, 0}, {12.3, 1}, {13.1, 1}, {15.9, 1}}) {
            LeverAim.Aim passed = LeverAim.find(bars, barPieces, first, new Vec3d(3 * px, between[0] * px, 20 * px), back, far, margin);
            helper.assertTrue(passed != null && passed.lever() == (int) between[1], Component.literal("a look past them at " + between[0] + " px is on the nearer, got " + passed));
        }
        helper.assertTrue(LeverAim.find(bars, barPieces, first, new Vec3d(3 * px, 16.1 * px, 20 * px), back, far, margin) == null
                && LeverAim.find(bars, barPieces, first, new Vec3d(3 * px, 8.4 * px, 20 * px), back, far, margin) == null
                && LeverAim.find(bars, barPieces, first, new Vec3d(8 * px, 10.5 * px, 20 * px), back, far, margin) == null,
                Component.literal("a look that passes further off than the margin is on neither"));
        helper.assertTrue(LeverAim.find(bars, barPieces, first, new Vec3d(3 * px, 10.5 * px, 20 * px), back, 17 * px, margin) == null,
                Component.literal("nor is one that stops short of them by more than the margin"));
        met = LeverAim.find(bars, barPieces, first, new Vec3d(3 * px, 10.5 * px, 20 * px), back, 18 * px, margin);
        helper.assertTrue(met != null && met.lever() == 0 && near(met.at(), 18 * px), Component.literal("one that stops within the margin of a bar is on it, got " + met));
        // A look that passes close over the lower bar and meets the upper one is on the one it meets.
        Vec3d under = new Vec3d(3 * px, 11.5 * px, 6 * px);
        met = LeverAim.find(bars, barPieces, first, under, new Vec3d(3 * px, 14 * px, px).subtract(under).normalize(), far, margin);
        helper.assertTrue(met != null && met.lever() == 1, Component.literal("a look that meets a bar is on it, however near it passes another, got " + met));
        // In its last place the lower bar is swung a quarter turn about its shaft, to stand out forward: it's found
        // there, and not where it was.
        helper.assertTrue(LeverAim.find(bars, barPieces, last, new Vec3d(3 * px, 10.5 * px, 20 * px), back, far, margin) == null,
                Component.literal("swung, the bar isn't where it was"));
        met = LeverAim.find(bars, barPieces, last, new Vec3d(20 * px, 10.5 * px, -3 * px), new Vec3d(-1, 0, 0), far, margin);
        helper.assertTrue(met != null && met.lever() == 0 && near(met.at(), 19.5 * px), Component.literal("it's where it's swung to, got " + met));
        helper.assertTrue(LeverAim.find(bars, barPieces, first, new Vec3d(20 * px, 10.5 * px, -3 * px), new Vec3d(-1, 0, 0), far, margin) == null,
                Component.literal("and wasn't there before"));

        for (ResourceKey<StockDefinition> stock : List.of(MP15DC, GP38_2, SD9043MAC, SD60M)) {
            StockDefinition definition = ModRegistries.stock(helper.getLevel().registryAccess(), stock);
            helper.assertTrue(definition != null && definition.cab().isPresent(), Component.literal(stock.identifier() + " has a cab"));
            StockDefinition.Cab cab = definition.cab().get();
            StockModel model = model(helper, definition);
            List<StockDefinition.Lever> levers = cab.levers();
            List<StockModel.Piece> pieces = model.levers();
            helper.assertTrue(!levers.isEmpty() && pieces.size() == levers.size(), Component.literal(stock.identifier() + " has handles"));
            List<StockCollision.Box> walls = new ArrayList<>(model.body().boxes());
            model.doors().forEach(door -> walls.addAll(door.boxes()));
            // The driver's eyes, a block above the seat; those of someone stood by the chair, higher and nearer the cab's
            // middle; and those of someone standing where the driver gets up, which can be behind the stand.
            List<Vec3d> eyes = new ArrayList<>(List.of(cab.seat().add(new Vec3d(0, 16, 0)).scale(px),
                    cab.seat().add(new Vec3d(cab.seat().x() < 0 ? 8 : -8, 24, 0)).scale(px)));
            cab.exit().ifPresent(exit -> eyes.add(exit.scale(px).add(new Vec3d(0, 1.62, 0))));
            for (int where = 0; where < eyes.size(); where++) {
                Vec3d eye = eyes.get(where);
                int seenFrom = 0;
                for (int i = 0; i < levers.size(); i++) {
                    StockDefinition.Lever lever = levers.get(i);
                    for (int place = 0; place < lever.control().places(); place++) {
                        double set = place / (lever.control().places() - 1.0);
                        int seen = 0;
                        for (double others : new double[] {0, 0.5, 1}) {
                            ToDoubleFunction<StockDefinition.Lever> shares = other -> other == lever ? set : others;
                            for (StockModel.Mesh mesh : pieces.get(i).meshes()) {
                                float[] v = mesh.vertices();
                                for (int quad = 0; quad + 4 * StockModel.STRIDE <= v.length; quad += 4 * StockModel.STRIDE) {
                                    // Looks at one of the handle's faces, where the handle stands: at its middle, and at a
                                    // point of it nearer its first corners.
                                    for (double[] weights : new double[][] {{0.25, 0.25, 0.25, 0.25}, {0.4, 0.3, 0.2, 0.1}}) {
                                        Vec3d spot = Vec3d.ZERO;
                                        for (int corner = 0; corner < 4; corner++) {
                                            int at = quad + corner * StockModel.STRIDE;
                                            spot = spot.add(new Vec3d(v[at], v[at + 1], v[at + 2]).scale(weights[corner]));
                                        }
                                        Vec3d way = stood(lever, set, spot).subtract(eye).normalize();
                                        double[] truly = firstMet(levers, pieces, shares, eye, way);
                                        double clear = Math.min(far, StockCollision.meets(walls, eye, way, null) + px);
                                        if (truly[1] > clear) {
                                            // Behind the stand's own face, or a wall: not to be seen.
                                            continue;
                                        }
                                        // (To a thousandth of a px: the model's corners are rounded off, and a face of four
                                        // isn't quite flat.)
                                        LeverAim.Aim aim = LeverAim.find(levers, pieces, shares, eye, way, clear, margin);
                                        helper.assertTrue(aim != null && aim.lever() == (int) truly[0] && Math.abs(aim.at() - truly[1]) < 1e-4,
                                                Component.literal("a look from " + eye + " at the " + lever.name() + " of " + stock.identifier() + " in place " + place
                                                        + " is on the " + levers.get((int) truly[0]).name() + " at " + truly[1] + ", got " + aim));
                                        seen += (int) truly[0] == i ? 1 : 0;
                                    }
                                }
                            }
                        }
                        // From the seat every handle is seen, wherever it's set.
                        helper.assertTrue(seen > 0 || where > 0, Component.literal("the " + lever.name() + " of " + stock.identifier() + " in place " + place
                                + " is seen from the seat, " + eye));
                        seenFrom += seen;
                    }
                }
                // And by someone stood by the chair, some of them are.
                helper.assertTrue(seenFrom > 0 || where > 1, Component.literal("the handles of " + stock.identifier() + " are seen from " + eye));
            }
        }
        helper.succeed();
    }

    // Every locomotive has a horn and a bell, which its driver works from the seat: the horn sounds while they sound
    // it, and stops when they let go or get up; the bell rings from one press to the next, is saved ringing, and rings
    // on when they've got out. A control stand can have handles for the two, which anyone in reach of them works, as
    // no data pack's stock has yet: in the definition they've two places and are pressed, not moved a place at a time,
    // and a handle may slide as well as swing, or instead, and is aimed at where it has slid to.
    static void hornAndBell(GameTestHelper helper) {
        double px = StockDefinition.PX, margin = 1.5 * px, far = 4.5;
        String horn = "{\"control\": \"horn\", \"name\": \"horn\", \"group\": \"lever_horn\", \"pivot\": [8, 80], \"swing\": [0, -30]}";
        String bell = "{\"control\": \"bell\", \"name\": \"bell\", \"group\": \"lever_bell\", \"pivot\": [8, 80], \"slide\": [-1.5, 0, 0]}";
        String throttle = "{\"control\": \"throttle\", \"name\": \"throttle\", \"group\": \"lever_throttle\", \"pivot\": [0, 0.5], \"swing\": [0, 90],"
                + " \"slide\": [4, 0, 0]}";
        StockDefinition.Cab cab = StockDefinition.Cab.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{\"seat\": [24, 66, 93], \"levers\": [" + horn + ", " + bell
                + ", " + throttle + "]}")).getOrThrow();
        StockDefinition.Lever hornLever = cab.lever(StockDefinition.Control.HORN).orElseThrow(), bellLever = cab.lever(StockDefinition.Control.BELL).orElseThrow();
        StockDefinition.Lever both = cab.lever(StockDefinition.Control.THROTTLE).orElseThrow();
        helper.assertTrue(StockDefinition.Control.HORN.places() == 2 && StockDefinition.Control.BELL.places() == 2 && StockDefinition.Control.HORN.pressed()
                && StockDefinition.Control.BELL.pressed() && !StockDefinition.Control.THROTTLE.pressed() && !StockDefinition.Control.REVERSER.pressed()
                && !StockDefinition.Control.BRAKE.pressed(), Component.literal("a horn's and a bell's handles have two places, and are pressed"));
        helper.assertTrue(hornLever.from() == 0 && hornLever.to() == -30 && hornLever.slide().equals(Vec3d.ZERO) && near(hornLever.angle(0.5), -15),
                Component.literal("a handle that swings and doesn't slide, got " + hornLever));
        helper.assertTrue(bellLever.from() == 0 && bellLever.to() == 0 && bellLever.slide().equals(new Vec3d(-1.5, 0, 0)) && bellLever.angle(1) == 0
                && bellLever.slid(0).length() == 0 && near(bellLever.slid(0.5).x(), -0.75) && near(bellLever.slid(2).x(), -1.5),
                Component.literal("a knob that slides and doesn't swing, got " + bellLever));
        String written = StockDefinition.Cab.CODEC.encodeStart(JsonOps.INSTANCE, cab).getOrThrow().toString();
        helper.assertTrue(StockDefinition.Cab.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(written)).getOrThrow().equals(cab),
                Component.literal("a cab is read back as it was written, from " + written));
        helper.assertTrue(StockDefinition.Cab.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{\"seat\": [24, 66, 93], \"levers\": [" + bell + ", " + bell + "]}"))
                .isError(), Component.literal("a bell has one handle"));

        // The knob is aimed at where it's slid to: pushed in, it's 1.5 px further off.
        StockDefinition handled = withLevers(helper, cab.levers());
        List<StockModel.Piece> pieces = model(handled, box("lever_bell.knob", 6, 10, 79, 8, 12, 81) + box("lever_throttle.bar", 0, 10, 0, 6, 11, 1)).levers();
        helper.assertTrue(pieces.size() == 3 && pieces.get(0).bounds() == null && pieces.get(1).quads() == 6, Component.literal("the model has the knob, and no horn handle"));
        Vec3d left = new Vec3d(-1, 0, 0);
        LeverAim.Aim out = LeverAim.find(cab.levers(), pieces, lever -> 0, new Vec3d(20 * px, 11 * px, 80 * px), left, far, margin);
        LeverAim.Aim in = LeverAim.find(cab.levers(), pieces, lever -> 1, new Vec3d(20 * px, 11 * px, 80 * px), left, far, margin);
        helper.assertTrue(out != null && out.lever() == 1 && near(out.at(), 12 * px) && in != null && in.lever() == 1 && near(in.at(), 13.5 * px),
                Component.literal("the knob out and pushed in, got " + out + " and " + in));
        // A handle with both is swung and then slid: the bar, swung a quarter turn to stand out forward, is 4 px to the
        // right of where that leaves it.
        LeverAim.Aim swungAndSlid = LeverAim.find(cab.levers(), pieces, lever -> 1, new Vec3d(20 * px, 10.5 * px, -3 * px), left, far, margin);
        helper.assertTrue(swungAndSlid != null && swungAndSlid.lever() == 2 && near(swungAndSlid.at(), 15.5 * px), Component.literal("swung, then slid, got " + swungAndSlid));
        helper.assertTrue(near(stood(both, 1, new Vec3d(6 * px, 10 * px, 0.5 * px)).x(), 4 * px) && near(stood(both, 1, new Vec3d(6 * px, 10 * px, 0.5 * px)).z(), -5.5 * px),
                Component.literal("as it's drawn"));

        // On the track. From far off nobody works either. Standing by the control stand, a player works the handles
        // of a stand that has them, and nothing of one that hasn't.
        line(helper, 0, 19, 1);
        Vehicle vehicle = place(helper, MIDDLE, EAST);
        LocomotiveEntity locomotive = (LocomotiveEntity) entity(helper, vehicle);
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        StockDefinition plain = withLevers(helper, List.of());
        Vec3d away = vehicle.pose().point(new Vec3d(0, 51, 400)), beside = vehicle.pose().point(new Vec3d(16, 54, 90));
        player.setPos(away.x(), away.y(), away.z());
        helper.assertFalse(locomotive.works(player, handled, StockDefinition.Control.HORN) || locomotive.works(player, handled, StockDefinition.Control.BELL)
                || locomotive.horn(player, true) || locomotive.hornSounding() || locomotive.bell(player) || vehicle.bell() || locomotive.bellRinging(),
                Component.literal("the horn and the bell aren't worked from far off"));
        player.setPos(beside.x(), beside.y(), beside.z());
        helper.assertTrue(locomotive.works(player, handled, StockDefinition.Control.HORN) && locomotive.works(player, handled, StockDefinition.Control.BELL),
                Component.literal("in reach of their handles, they are"));
        helper.assertFalse(locomotive.works(player, plain, StockDefinition.Control.HORN) || locomotive.works(player, plain, StockDefinition.Control.BELL),
                Component.literal("but not where the stand has no handles for them"));
        helper.assertFalse(locomotive.lever(player, StockDefinition.Control.HORN, 1) || locomotive.lever(player, StockDefinition.Control.BELL, 1),
                Component.literal("and they aren't moved a place at a time"));

        // From the seat, on any locomotive: the horn sounds while its driver sounds it.
        player.setPos(locomotive.getPassengerRidingPosition(player));
        helper.assertTrue(locomotive.sit(player) && locomotive.works(player, plain, StockDefinition.Control.HORN) && locomotive.works(player, plain, StockDefinition.Control.BELL),
                Component.literal("the driver works both from the seat"));
        helper.assertTrue(locomotive.horn(player, true) && locomotive.hornSounding() && locomotive.place(StockDefinition.Control.HORN) == 1,
                Component.literal("the horn sounds"));
        helper.assertTrue(!locomotive.horn(player, false) && !locomotive.hornSounding() && locomotive.place(StockDefinition.Control.HORN) == 0,
                Component.literal("and stops when it's let go"));
        // The bell rings from one press to the next, and is saved ringing.
        helper.assertTrue(locomotive.bell(player) && vehicle.bell() && locomotive.bellRinging() && locomotive.place(StockDefinition.Control.BELL) == 1,
                Component.literal("the bell rings"));
        Vehicle saved = Vehicle.CODEC.parse(NbtOps.INSTANCE, Vehicle.CODEC.encodeStart(NbtOps.INSTANCE, vehicle).getOrThrow()).getOrThrow();
        helper.assertTrue(saved.bell(), Component.literal("and is saved ringing"));
        // The driver gets up and goes with the horn sounding: it stops, and the bell rings on.
        helper.assertTrue(locomotive.horn(player, true) && locomotive.hornSounding(), Component.literal("the horn sounds again"));
        player.stopRiding();
        player.setPos(away.x(), away.y(), away.z());
        locomotive.tick();
        helper.assertTrue(!locomotive.hornSounding() && locomotive.bellRinging() && vehicle.bell(), Component.literal("the horn stops with its driver gone, and the bell rings on"));
        helper.assertFalse(locomotive.bell(player) || !vehicle.bell(), Component.literal("nor is the bell stopped from far off"));
        player.setPos(locomotive.getPassengerRidingPosition(player));
        helper.assertTrue(locomotive.sit(player) && locomotive.bell(player) && !vehicle.bell() && !locomotive.bellRinging() && locomotive.place(StockDefinition.Control.BELL) == 0,
                Component.literal("back in the seat, another press stops it"));
        player.stopRiding();
        vehicle.setControls(0, 0, Vehicle.NOTCHES);
        done(helper, vehicle);
    }

    // A stock's definition can name fans: the model groups that are their rotors, and where each one's shaft stands.
    // The model has each as a piece of its own, with nothing to stand on, and a group the model hasn't is a piece of
    // nothing, which is drawn as nothing. They spin while the engine runs, faster notch by notch, taking a few seconds
    // to spin up and to run down; each is drawn turning smoothly from one tick to the next, and a little out of step
    // with the others.
    static void fans(GameTestHelper helper) {
        var ops = helper.getLevel().registryAccess().createSerializationContext(JsonOps.INSTANCE);
        JsonObject json = StockDefinition.CODEC.encodeStart(ops, mp15dc(helper)).getOrThrow().getAsJsonObject();
        json.remove("fans");
        StockDefinition bare = StockDefinition.CODEC.parse(ops, json).getOrThrow();
        helper.assertTrue(bare.fans().isEmpty(), Component.literal("a definition needn't have fans"));
        json.add("fans", JsonParser.parseString("[{\"group\": \"fan_test_0\", \"pivot\": [0, -60]}, {\"group\": \"fan_test_1\", \"pivot\": [0.5, -30.25]}]"));
        StockDefinition fanned = StockDefinition.CODEC.parse(ops, json).getOrThrow();
        helper.assertTrue(fanned.fans().equals(List.of(new StockDefinition.Fan("fan_test_0", 0, -60), new StockDefinition.Fan("fan_test_1", 0.5, -30.25))),
                Component.literal("its fans are read, got " + fanned.fans()));
        JsonObject written = StockDefinition.CODEC.encodeStart(ops, fanned).getOrThrow().getAsJsonObject();
        helper.assertTrue(written.has("fans") && StockDefinition.CODEC.parse(ops, written).getOrThrow().fans().equals(fanned.fans()),
                Component.literal("and read back as they're written"));
        json.add("fans", JsonParser.parseString("[{\"group\": \"fan_test_0\", \"pivot\": [0, -60, 3]}]"));
        helper.assertTrue(StockDefinition.CODEC.parse(ops, json).isError(), Component.literal("a fan's shaft is a place across and along"));
        JsonArray many = new JsonArray();
        for (int i = 0; i <= StockDefinition.MAX_FANS; i++) {
            many.add(JsonParser.parseString("{\"group\": \"fan_test_" + i + "\", \"pivot\": [0, " + i + "]}"));
        }
        json.add("fans", many);
        helper.assertTrue(StockDefinition.CODEC.parse(ops, json).isError(), Component.literal("there's a most fans a stock has"));

        // The MP15DC's own model has no such groups: its fans are pieces of nothing, and the rest of it is as it was.
        StockModel real = model(helper, fanned), plain = model(helper, bare);
        helper.assertTrue(real.fans().size() == 2 && real.fans().stream().allMatch(fan -> fan.quads() == 0 && fan.bounds() == null && fan.boxes().isEmpty()),
                Component.literal("fans the model hasn't are pieces of nothing"));
        helper.assertTrue(plain.fans().isEmpty() && real.body().quads() == plain.body().quads() && real.body().boxes().equals(plain.body().boxes()),
                Component.literal("and the body is whole"));
        // A model that has one: its rotor and its hub are the fan's, and not the body's, and nothing to stand on.
        String obj = box("fan_test_0.rotor", -4, 90, -64, 4, 91, -56) + box("fan_test_0.hub", -1, 90, -61, 1, 92, -59) + box("hood", -10, 60, -70, 10, 90, -50);
        StockModel split = model(fanned, obj), whole = model(bare, obj);
        helper.assertTrue(split.fans().size() == 2 && split.fans().get(0).quads() == 12 && split.fans().get(0).boxes().isEmpty()
                && split.fans().get(0).ladders().isEmpty() && split.fans().get(1).quads() == 0, Component.literal("a fan's rotor is a piece of its own"));
        helper.assertTrue(split.body().quads() == 6 && whole.body().quads() == 18 && whole.body().boxes().size() == split.body().boxes().size() + 2,
                Component.literal("taken out of the body, with its boxes"));

        // How fast they turn: not at all unless the engine's running, and faster each notch.
        float idle = LocomotiveEntity.fanSpeed(Vehicle.ENGINE_RUNNING, 0), full = LocomotiveEntity.fanSpeed(Vehicle.ENGINE_RUNNING, Vehicle.NOTCHES);
        helper.assertTrue(LocomotiveEntity.fanSpeed(Vehicle.ENGINE_OFF, Vehicle.NOTCHES) == 0 && LocomotiveEntity.fanSpeed(Vehicle.ENGINE_STARTING, Vehicle.NOTCHES) == 0
                && idle > 0 && full > idle && full <= 45, Component.literal("fans turn with a running engine, from " + idle + " to " + full + " degrees a tick"));
        for (int notch = 1; notch <= Vehicle.NOTCHES; notch++) {
            helper.assertTrue(LocomotiveEntity.fanSpeed(Vehicle.ENGINE_RUNNING, notch) > LocomotiveEntity.fanSpeed(Vehicle.ENGINE_RUNNING, notch - 1),
                    Component.literal("faster in notch " + notch));
        }
        // Spinning up from rest to their fastest, and running down again: a few seconds each, a little at a time, and
        // never past where they're going.
        float speed = 0;
        int up = 0, down = 0;
        for (; speed < full && up < 1000; up++) {
            float next = LocomotiveEntity.fanEased(speed, full);
            helper.assertTrue(next > speed && next <= full && next - speed <= full / 20, Component.literal("spinning up from " + speed + ", got " + next));
            speed = next;
        }
        for (; speed > 0 && down < 1000; down++) {
            float next = LocomotiveEntity.fanEased(speed, 0);
            helper.assertTrue(next < speed && next >= 0 && speed - next <= full / 20, Component.literal("running down from " + speed + ", got " + next));
            speed = next;
        }
        helper.assertTrue(up >= 40 && up <= 200 && down >= 40 && down <= 400 && speed == 0 && LocomotiveEntity.fanEased(0, 0) == 0
                && LocomotiveEntity.fanEased(full, full) == full, Component.literal("fans take a few seconds to spin up and to run down, took " + up + " and " + down + " ticks"));
        // Turning: through each tick a fan is drawn going as far as it turns that tick, from where the tick before left
        // it, and where it is stays under a whole turn.
        float turned = 350, spin = 0;
        for (int tick = 0; tick < 200; tick++) {
            for (int fan = 0; fan < 3; fan++) {
                float before = LocomotiveEntity.fanAngle(turned, spin, fan, 1);
                float faster = LocomotiveEntity.fanEased(spin, tick < 120 ? full : 0), next = LocomotiveEntity.fanTurned(turned, faster);
                float start = LocomotiveEntity.fanAngle(next, faster, fan, 0), half = LocomotiveEntity.fanAngle(next, faster, fan, 0.5F);
                float end = LocomotiveEntity.fanAngle(next, faster, fan, 1);
                helper.assertTrue(next >= 0 && next < 360 && start >= 0 && start < 360 && half >= 0 && half < 360 && end >= 0 && end < 360,
                        Component.literal("a fan's turn is kept under a whole one, got " + next + ", " + start + ", " + half + ", " + end));
                helper.assertTrue(turnsApart(start, before) < 1e-3 && turnsApart(half, start + faster / 2) < 1e-3 && turnsApart(end, start + faster) < 1e-3,
                        Component.literal("a fan turns smoothly through tick " + tick + ", got " + before + ", " + start + ", " + half + ", " + end + " at " + faster));
            }
            spin = LocomotiveEntity.fanEased(spin, tick < 120 ? full : 0);
            turned = LocomotiveEntity.fanTurned(turned, spin);
        }
        // No two are in step, even counting a rotor of six blades or of eight as the same a blade on.
        for (int fan = 0; fan < StockDefinition.MAX_FANS; fan++) {
            for (int other = 0; other < fan; other++) {
                float apart = LocomotiveEntity.fanAngle(turned, spin, fan, 0.3F) - LocomotiveEntity.fanAngle(turned, spin, other, 0.3F);
                helper.assertTrue(turnsApart(apart, 0) > 1 && Math.abs(Mth.positiveModulo(apart + 30, 60) - 30) > 1 && Math.abs(Mth.positiveModulo(apart + 22.5F, 45) - 22.5F) > 1,
                        Component.literal("fans " + other + " and " + fan + " are out of step, by " + apart));
            }
        }
        helper.succeed();
    }

    // The driver's panel stands in the bottom right corner of the screen, all of it on the screen and clear of the
    // hotbar and what's beside and over it, whatever the window's size and the GUI's scale, and whatever the words on it
    // measure; everything on it is inside it, in its own place; a ladder has a rung to a notch, lit from the bottom up
    // to the notch it's in; a gauge stands beside the ladders for each thing the engine runs on, as tall as they are
    // and filled from its foot as far as its store is full; and the reverser's place is forward at the top, reverse at
    // the bottom.
    static void driverPanel(GameTestHelper helper) {
        // The panel's words as the game's font has them in English, and as long as another language might: a
        // diesel's, with its fuel gauge, a steam engine's, with two, and one's with no gauge.
        DriverPanel.Words english = new DriverPanel.Words(9, 17, 17, 17, 5, 34, 22, 52, 23, 23, List.of(23), 24);
        DriverPanel.Words steam = new DriverPanel.Words(9, 17, 17, 17, 5, 34, 22, 52, 23, 23, List.of(17, 23), 24);
        DriverPanel.Words wordy = new DriverPanel.Words(9, 48, 60, 44, 9, 34, 30, 110, 40, 44, List.of(40, 36), 24);
        DriverPanel.Words bare = new DriverPanel.Words(9, 17, 17, 17, 5, 34, 22, 52, 23, 23, List.of(), 24);
        for (DriverPanel.Words words : List.of(english, steam, wordy, bare)) {
            for (int[] window : new int[][] {{854, 480}, {640, 480}, {1280, 720}, {1366, 768}, {1920, 1080}, {2560, 1440}, {480, 854}, {320, 240}}) {
                for (int asked = 1; asked <= 4; asked++) {
                    // (The game brings the GUI's scale down until the screen is 320 by 240 of its px or more.)
                    int scale = asked;
                    while (scale > 1 && (window[0] / scale < 320 || window[1] / scale < 240)) {
                        scale--;
                    }
                    int width = (window[0] + scale - 1) / scale, height = (window[1] + scale - 1) / scale;
                    String on = " on a screen " + width + " by " + height;
                    DriverPanel.Layout layout = DriverPanel.layout(width, height, words);
                    DriverPanel.Box panel = layout.panel(), throttle = layout.throttle(), brake = layout.brake(), side = layout.side();
                    helper.assertTrue(new DriverPanel.Box(4, 4, width - 8, height - 8).holds(panel), Component.literal("the panel is on the screen, in from its edges, at "
                            + panel + on));
                    helper.assertTrue(panel.right() == width - 4, Component.literal("on the right, at " + panel + on));
                    DriverPanel.Box hotbar = new DriverPanel.Box(width / 2 - 91, height - 22, 182, 22), beside = new DriverPanel.Box(width / 2 - 120, height - 24, 240, 24);
                    DriverPanel.Box bars = new DriverPanel.Box(width / 2 - 91, height - 50, 182, 50);
                    helper.assertFalse(panel.meets(hotbar) || panel.meets(beside) || panel.meets(bars), Component.literal("clear of the hotbar and what's by it, at " + panel + on));
                    helper.assertTrue(panel.bottom() == height - 4 || panel.x() < width / 2 + 122, Component.literal("at the foot of the screen where there's room, at "
                            + panel + on));

                    // Everything on it is inside it.
                    for (DriverPanel.Box box : List.of(throttle, brake, side, layout.marker(throttle), layout.marker(brake), layout.place(0), layout.place(1), layout.place(2),
                            layout.speed(), layout.lamp(), new DriverPanel.Box(layout.statusX(), layout.statusY(), words.status(), words.line()),
                            new DriverPanel.Box(throttle.x(), layout.heads(), throttle.width(), words.line()),
                            new DriverPanel.Box(side.x(), layout.unit(), side.width(), words.line()))) {
                        helper.assertTrue(panel.holds(box) && box.width() > 0 && box.height() > 0, Component.literal(box + " is on the panel " + panel + on));
                    }
                    // A gauge for each head, side by side between the ladders and the reverser's column, as tall as the
                    // ladders and wide enough for its head and its number; filled from its foot.
                    helper.assertValueEqual(layout.gauges().size(), words.gauges().size(), Component.literal("gauges"));
                    DriverPanel.Box before = brake;
                    for (int i = 0; i < layout.gauges().size(); i++) {
                        DriverPanel.Box gauge = layout.gauges().get(i);
                        helper.assertTrue(panel.holds(gauge) && before.right() < gauge.x() && gauge.right() < side.x() && gauge.y() == throttle.y()
                                && gauge.height() == throttle.height() && gauge.width() >= Math.max(words.gauges().get(i), words.percent()),
                                Component.literal("the gauge " + gauge + " stands after " + before + on));
                        DriverPanel.Box half = layout.filled(gauge, 0.5), full = layout.filled(gauge, 1), drop = layout.filled(gauge, 0.0001), none = layout.filled(gauge, 0);
                        helper.assertTrue(full.equals(gauge) && half.bottom() == gauge.bottom() && half.height() == gauge.height() / 2 && half.width() == gauge.width()
                                && drop.height() == 1 && drop.bottom() == gauge.bottom() && none.height() == 0 && layout.filled(gauge, 3).equals(gauge),
                                Component.literal("a gauge fills from its foot, got " + half + " of " + gauge));
                        before = gauge;
                    }
                    // The ladders stand side by side, the reverser's column beside them, each wide enough for its words.
                    helper.assertTrue(throttle.right() < brake.x() && brake.right() < side.x() && throttle.y() == brake.y() && throttle.height() == brake.height()
                            && throttle.width() == brake.width(), Component.literal("the ladders are side by side, at " + throttle + " and " + brake));
                    helper.assertTrue(throttle.width() >= Math.max(Math.max(words.throttle(), words.brake()), Math.max(words.horn(), words.bell()))
                            && side.width() >= Math.max(Math.max(words.reverser(), words.place()), Math.max(words.speed(), words.unit())),
                            Component.literal("the columns are wide enough for their words"));
                    // Down the ladders: head, rungs, number, marker. Down the column: head, places, speed, unit. Then the
                    // engine, under both.
                    DriverPanel.Box marker = layout.marker(throttle);
                    helper.assertTrue(layout.heads() + words.line() <= throttle.y() && throttle.bottom() < layout.numbers() && layout.numbers() + words.line() - 1 <= marker.y()
                            && marker.y() < layout.markers() && layout.markers() + words.line() - 1 <= marker.bottom() && marker.bottom() <= layout.statusY(),
                            Component.literal("the ladders' rows are one under another"));
                    helper.assertTrue(layout.heads() + words.line() <= layout.place(0).y() && layout.place(2).bottom() < layout.speed().y()
                            && layout.speed().bottom() <= layout.unit() && layout.unit() + words.line() <= layout.statusY() && layout.lamp().y() >= layout.statusY()
                            && layout.lamp().bottom() <= layout.statusY() + words.line() && layout.lamp().right() < layout.statusX(),
                            Component.literal("the column's rows are one under another"));

                    // A rung to a notch, the first at the ladder's foot and the last at its top, apart from each other.
                    for (DriverPanel.Box ladder : List.of(throttle, brake)) {
                        helper.assertTrue(layout.rung(ladder, 1).bottom() == ladder.bottom() && layout.rung(ladder, Vehicle.NOTCHES).y() == ladder.y(),
                                Component.literal("a ladder's rungs fill it"));
                        for (int notch = 1; notch <= Vehicle.NOTCHES; notch++) {
                            DriverPanel.Box rung = layout.rung(ladder, notch);
                            helper.assertTrue(ladder.holds(rung) && rung.width() == ladder.width() && rung.height() > 0
                                    && (notch == 1 || rung.bottom() < layout.rung(ladder, notch - 1).y()), Component.literal("the rung for notch " + notch + " is over the one before"));
                        }
                    }
                    // The reverser's places, one over another.
                    helper.assertTrue(layout.place(0).bottom() <= layout.place(1).y() && layout.place(1).bottom() <= layout.place(2).y()
                            && layout.place(0).width() >= words.place() + 2, Component.literal("the reverser's places are one over another"));
                }
            }
        }
        // On a screen with room beside the hotbar it's at the foot of the screen; on a narrower one, above the hotbar.
        // It's taller than the hotbar and its bars together, and a gauge makes it wider.
        helper.assertTrue(DriverPanel.layout(854, 480, english).panel().height() > 100 && DriverPanel.layout(854, 480, english).panel().width()
                > DriverPanel.layout(854, 480, bare).panel().width() && DriverPanel.layout(854, 480, steam).panel().width() > DriverPanel.layout(854, 480, english).panel().width(),
                Component.literal("the panel's size, got " + DriverPanel.layout(854, 480, english).panel()));
        helper.assertTrue(DriverPanel.percent(0) == 0 && DriverPanel.percent(0.001) == 1 && DriverPanel.percent(0.5) == 50 && DriverPanel.percent(0.999) == 99
                && DriverPanel.percent(1) == 100 && DriverPanel.percent(2) == 100, Component.literal("how full a gauge says it is"));
        DriverPanel.Box roomy = DriverPanel.layout(854, 480, english).panel(), narrow = DriverPanel.layout(427, 240, english).panel();
        helper.assertTrue(roomy.bottom() == 476 && narrow.bottom() <= 240 - 24 && narrow.y() >= 4, Component.literal("the panel is at " + roomy + " and " + narrow));
        // A screen too small for it, which the game never has: what fits of it is on, from its top left.
        DriverPanel.Box small = DriverPanel.layout(60, 40, english).panel();
        helper.assertTrue(small.x() == 0 && small.y() == 0, Component.literal("on a screen too small for it the panel is at " + small));

        // The rungs lit: those up to the notch the control is in.
        for (int set = 0; set <= Vehicle.NOTCHES; set++) {
            int lit = 0;
            for (int notch = 1; notch <= Vehicle.NOTCHES; notch++) {
                helper.assertTrue(DriverPanel.lit(notch, set) == (notch <= set), Component.literal("rung " + notch + " in notch " + set));
                lit += DriverPanel.lit(notch, set) ? 1 : 0;
            }
            helper.assertTrue(lit == set, Component.literal("in notch " + set + " that many rungs are lit, got " + lit));
        }
        // And the reverser's place: forward at the top, neutral in the middle, reverse at the bottom.
        helper.assertTrue(DriverPanel.row(1) == 0 && DriverPanel.row(0) == 1 && DriverPanel.row(-1) == 2, Component.literal("the reverser's places"));
        helper.succeed();
    }

    // How far apart two angles are, in degrees, whole turns aside.
    private static float turnsApart(float a, float b) {
        return Math.abs(Mth.wrapDegrees(a - b));
    }

    // The MP15DC's definition with other handles on its control stand: stock no data pack has.
    private static StockDefinition withLevers(GameTestHelper helper, List<StockDefinition.Lever> levers) {
        StockDefinition base = mp15dc(helper);
        StockDefinition.Cab cab = base.cab().get();
        return new StockDefinition(base.kind(), base.model(), base.texture(), base.bounds(), base.bodyWidth(), base.wheelRadius(), base.trucks(), base.couplers(),
                base.mass(), base.engine(), Optional.of(new StockDefinition.Cab(cab.seat(), cab.exit(), cab.chair(), levers)), base.doors(), base.tank(),
                base.cargo(), base.fans(), base.lights());
    }

    // A model made of what a test writes for it, split up as a definition says.
    private static StockModel model(StockDefinition definition, String obj) {
        try {
            return StockModel.read(new BufferedReader(new StringReader(obj)), definition);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    // A box as an OBJ object, in px: its eight corners and its six faces, wound anticlockwise seen from outside.
    private static String box(String name, double x0, double y0, double z0, double x1, double y1, double z1) {
        StringBuilder obj = new StringBuilder("o " + name + "\n");
        for (double z : new double[] {z0, z1}) {
            obj.append("v " + x0 + " " + y0 + " " + z + "\nv " + x1 + " " + y0 + " " + z + "\nv " + x1 + " " + y1 + " " + z + "\nv " + x0 + " " + y1 + " " + z + "\n");
        }
        return obj.append("f -8 -5 -6 -7\nf -4 -3 -2 -1\nf -8 -4 -1 -5\nf -7 -6 -2 -3\nf -8 -7 -3 -4\nf -5 -1 -2 -6\n").toString();
    }

    // Where a point of a handle's model is with the handle some share of the way from its first place to its last:
    // swung about its shaft and then slid, as the renderer draws it.
    private static Vec3d stood(StockDefinition.Lever lever, double share, Vec3d point) {
        double angle = Math.toRadians(lever.angle(share)), cos = Math.cos(angle), sin = Math.sin(angle);
        double x = point.x() - lever.pivotX() * StockDefinition.PX, z = point.z() - lever.pivotZ() * StockDefinition.PX;
        return new Vec3d(lever.pivotX() * StockDefinition.PX + x * cos + z * sin, point.y(), lever.pivotZ() * StockDefinition.PX - x * sin + z * cos)
                .add(lever.slid(share).scale(StockDefinition.PX));
    }

    // The handle a look meets first, and how far along the look: found the plain way, every face of every handle put
    // where it stands and cut in two triangles, for LeverAim to be checked against. No handle is -1.
    private static double[] firstMet(List<StockDefinition.Lever> levers, List<StockModel.Piece> pieces, ToDoubleFunction<StockDefinition.Lever> shares, Vec3d from,
            Vec3d way) {
        double[] first = {-1, Double.POSITIVE_INFINITY};
        for (int i = 0; i < levers.size(); i++) {
            StockDefinition.Lever lever = levers.get(i);
            double share = shares.applyAsDouble(lever);
            for (StockModel.Mesh mesh : pieces.get(i).meshes()) {
                float[] v = mesh.vertices();
                for (int quad = 0; quad + 4 * StockModel.STRIDE <= v.length; quad += 4 * StockModel.STRIDE) {
                    Vec3d[] corners = new Vec3d[4];
                    for (int corner = 0; corner < 4; corner++) {
                        int at = quad + corner * StockModel.STRIDE;
                        corners[corner] = stood(lever, share, new Vec3d(v[at], v[at + 1], v[at + 2]));
                    }
                    for (int[] triangle : new int[][] {{0, 1, 2}, {0, 2, 3}}) {
                        Vec3d a = corners[triangle[0]], ab = corners[triangle[1]].subtract(a), ac = corners[triangle[2]].subtract(a);
                        Vec3d p = cross(way, ac);
                        double det = ab.dot(p);
                        if (Math.abs(det) < 1e-15) {
                            continue;
                        }
                        Vec3d to = from.subtract(a), q = cross(to, ab);
                        double u = to.dot(p) / det, w = way.dot(q) / det, at = ac.dot(q) / det;
                        // (A look at the middle of a face is along the line its two triangles meet at: on both.)
                        if (u >= -1e-9 && w >= -1e-9 && u + w <= 1 + 1e-9 && at >= 0 && at < first[1]) {
                            first = new double[] {i, at};
                        }
                    }
                }
            }
        }
        return first;
    }

    private static Vec3d cross(Vec3d a, Vec3d b) {
        return new Vec3d(a.y() * b.z() - a.z() * b.y(), a.z() * b.x() - a.x() * b.z(), a.x() * b.y() - a.y() * b.x());
    }

    // Ticks a train until it stands, which it has to within the ticks given.
    private static void run(GameTestHelper helper, Train train, int ticks) {
        ServerLevel level = helper.getLevel();
        TrackGraph graph = TrackGraph.get(level);
        Trains trains = Trains.get(level);
        for (int tick = 0; tick < ticks; tick++) {
            train.tick(level.registryAccess(), graph, trains);
            if (train.speed() == 0) {
                return;
            }
        }
        helper.fail(Component.literal("the train is still moving after " + ticks + " ticks, at " + train.speed()));
    }

    // Takes a test's vehicles off the track again, and passes it.
    private static void done(GameTestHelper helper, Vehicle... vehicles) {
        for (Vehicle vehicle : vehicles) {
            Trains.get(helper.getLevel()).remove(helper.getLevel().registryAccess(), vehicle);
        }
        helper.succeed();
    }

    private static StockDefinition mp15dc(GameTestHelper helper) {
        StockDefinition definition = ModRegistries.stock(helper.getLevel().registryAccess(), MP15DC);
        helper.assertTrue(definition != null, Component.literal("the MP15DC is in the stock registry"));
        return definition;
    }

    // A definition's model, read from the mod's own files as the client reads it from its resource packs.
    private static StockModel model(GameTestHelper helper, StockDefinition definition) {
        String path = "/assets/" + definition.model().getNamespace() + "/" + definition.model().getPath();
        try (InputStream in = StockGameTests.class.getResourceAsStream(path)) {
            helper.assertTrue(in != null, Component.literal("the model is at " + path));
            return StockModel.read(new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)), definition);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    // Lays an east-west line of track from x0 to x1 at z, on stone, and has the graph take it in.
    // Loads the chunks a box of the test's (from a to b, its own coordinates) is in, now.
    static void loadChunks(GameTestHelper helper, BlockPos a, BlockPos b) {
        BlockPos from = helper.absolutePos(a), to = helper.absolutePos(b);
        for (int x = Math.min(from.getX(), to.getX()) >> 4; x <= Math.max(from.getX(), to.getX()) >> 4; x++) {
            for (int z = Math.min(from.getZ(), to.getZ()) >> 4; z <= Math.max(from.getZ(), to.getZ()) >> 4; z++) {
                helper.getLevel().getChunk(x, z);
            }
        }
    }

    private static void line(GameTestHelper helper, int x0, int x1, int z) {
        for (int x = x0; x <= x1; x++) {
            BlockPos pos = new BlockPos(x, 2, z);
            helper.setBlock(pos.below(), Blocks.STONE);
            helper.setBlock(pos, ModBlocks.TRACK.get().stateFor(helper.getLevel(), helper.absolutePos(pos), TrackShape.EAST_WEST));
        }
        TrackGraphs.flush(helper.getLevel());
    }

    // Lays the curve layout and carries its straight on east to x 17.
    private static TrackConnection curve(GameTestHelper helper) {
        ServerPlayer player = TrackPlacementGameTests.curveLayout(helper, GameType.CREATIVE);
        TrackConnection connection = TrackPlacementGameTests.placeCurve(helper, player);
        line(helper, 14, 17, 9);
        return connection;
    }

    // Stands an MP15DC with its middle at pos, which has to work, with a full tank of Diesel and its engine running.
    static Vehicle place(GameTestHelper helper, BlockPos pos, Vec3d facing) {
        Vehicle vehicle = place(helper, MP15DC, pos, facing);
        vehicle.setFluid(BuiltInRegistries.FLUID.getValue(Identifier.parse("arcforge:diesel")), mp15dc(helper).engine().get().diesel().get().tank().capacity());
        vehicle.start(0);
        return vehicle;
    }

    private static Vehicle place(GameTestHelper helper, ResourceKey<StockDefinition> stock, BlockPos pos, Vec3d facing) {
        StockPlacement.Plan plan = StockPlacement.plan(helper.getLevel(), stock, helper.absolutePos(pos), facing);
        helper.assertTrue(plan instanceof StockPlacement.Place, Component.literal("expected to place, got " + plan));
        return StockPlacement.place(helper.getLevel(), (StockPlacement.Place) plan);
    }

    // Why an MP15DC can't go with its middle at pos, which has to be refused.
    private static StockPlacement.Reason reason(GameTestHelper helper, BlockPos pos) {
        StockPlacement.Plan plan = StockPlacement.plan(helper.getLevel(), MP15DC, helper.absolutePos(pos), EAST);
        helper.assertTrue(plan instanceof StockPlacement.Refused, Component.literal("expected a refusal at " + pos + ", got " + plan));
        return ((StockPlacement.Refused) plan).reason();
    }

    // The entity showing a vehicle, which there has to be.
    private static StockEntity entity(GameTestHelper helper, Vehicle vehicle) {
        StockEntity entity = vehicle.entity();
        helper.assertTrue(entity != null && entity.isAlive() && entity.vehicle() == vehicle, Component.literal("the vehicle has an entity showing it"));
        return entity;
    }

    // Where each of a vehicle's axles is in the world, at the bottom of the rails, each found again through the graph.
    private static List<Vec3d> axlePoints(GameTestHelper helper, Vehicle vehicle) {
        TrackGraph graph = TrackGraph.get(helper.getLevel());
        List<Vec3d> points = new ArrayList<>();
        for (TrackPosition axle : vehicle.pose().axles()) {
            TrackGraph.Route route = graph.locate(axle);
            helper.assertTrue(route != null, Component.literal("an axle is on the track at " + axle));
            points.add(route.path().positionAt(axle.s()));
        }
        return points;
    }

    // Drawn as the renderer stands it, each wheelset is over its place on the track with its flanges a pixel below the
    // rail top.
    private static void onRails(GameTestHelper helper, List<List<double[]>> pieces, List<Vec3d> axles) {
        for (int axle = 0; axle < 4; axle++) {
            double x = 0, z = 0, lowest = Double.POSITIVE_INFINITY;
            List<double[]> wheelset = pieces.get(3 + axle);
            for (double[] vertex : wheelset) {
                x += vertex[0] / wheelset.size();
                z += vertex[2] / wheelset.size();
                lowest = Math.min(lowest, vertex[1]);
            }
            Vec3d on = axles.get(axle);
            helper.assertTrue(Math.abs(x - on.x()) < 1e-3 && Math.abs(z - on.z()) < 1e-3,
                    Component.literal("wheelset " + axle + " is over its place on the track, at " + x + ", " + z + " for " + on));
            helper.assertTrue(Math.abs(lowest - (on.y() + TrackNodes.RAIL_HEIGHT - StockDefinition.PX)) < 1e-3,
                    Component.literal("wheelset " + axle + " stands on the rails, its lowest point at " + lowest));
        }
    }

    // The model's vertices where the renderer draws them in the world (each x, y, z, u, v), piece by piece: the body,
    // the front and rear trucks' frames, then the wheelsets from the front. The body stands at the stock's origin the
    // way it faces; a truck is carried by the body at its pivot, down at the rails, and turned there its own way.
    private static List<List<double[]>> posed(StockPose pose, StockDefinition definition, StockModel model) {
        StockFrame body = StockFrame.of(pose.forward());
        List<List<double[]>> pieces = new ArrayList<>();
        pieces.add(posed(model.body(), pose.origin(), body, 0));
        List<List<double[]>> wheelsets = new ArrayList<>();
        for (boolean front : new boolean[] {true, false}) {
            StockModel.Truck truck = front ? model.front() : model.rear();
            double pivot = (front ? definition.trucks().front() : definition.trucks().rear()).pivot() * StockDefinition.PX;
            Vec3d at = pose.origin().add(body.point(0, 0, pivot));
            StockFrame frame = StockFrame.of(front ? pose.frontForward() : pose.rearForward());
            pieces.add(posed(truck.frame(), at, frame, pivot));
            truck.axles().forEach(axle -> wheelsets.add(posed(axle, at, frame, pivot)));
        }
        pieces.addAll(wheelsets);
        return pieces;
    }

    private static List<double[]> posed(StockModel.Piece piece, Vec3d at, StockFrame frame, double pivot) {
        List<double[]> vertices = new ArrayList<>();
        for (StockModel.Mesh mesh : piece.meshes()) {
            float[] v = mesh.vertices();
            for (int i = 0; i < v.length; i += StockModel.STRIDE) {
                Vec3d p = at.add(frame.point(v[i], v[i + 1], v[i + 2] - pivot));
                vertices.add(new double[] {p.x(), p.y(), p.z(), v[i + 3], v[i + 4]});
            }
        }
        return vertices;
    }

    // With a trackdump directory in the test server's folder, the stock as drawn is written there, to be rendered and
    // looked at: its quads (four vertices a line, from the test's corner) and the rail tops under it (a point a line).
    private static void dump(GameTestHelper helper, String name, Vehicle vehicle, List<List<double[]>> pieces) {
        Path dir = Path.of("trackdump");
        if (!Files.isDirectory(dir)) {
            return;
        }
        BlockPos corner = helper.absolutePos(BlockPos.ZERO);
        try (PrintWriter quads = new PrintWriter(Files.newBufferedWriter(dir.resolve(name + ".quads")));
                PrintWriter rails = new PrintWriter(Files.newBufferedWriter(dir.resolve(name + ".rails")))) {
            for (List<double[]> piece : pieces) {
                for (int i = 0; i < piece.size(); i += 4) {
                    StringBuilder line = new StringBuilder();
                    for (double[] vertex : piece.subList(i, i + 4)) {
                        line.append(vertex[0] - corner.getX()).append(' ').append(vertex[1] - corner.getY()).append(' ').append(vertex[2] - corner.getZ())
                                .append(' ').append(vertex[3]).append(' ').append(vertex[4]).append(' ');
                    }
                    quads.println(line.toString().trim());
                }
            }
            TrackStretch stretch = TrackStretch.through(TrackGraph.get(helper.getLevel()), vehicle.pose().axles(), 40, 40);
            for (double d = stretch.min(); d <= stretch.max(); d += 0.125) {
                Vec3d p = stretch.positionAt(d), t = stretch.tangentAt(d);
                for (int side = -1; side <= 1; side += 2) {
                    rails.println((p.x() - t.z() * side * 17 / 16.0 - corner.getX()) + " " + (p.y() + TrackNodes.RAIL_HEIGHT - corner.getY()) + " "
                            + (p.z() + t.x() * side * 17 / 16.0 - corner.getZ()));
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    // The height of a piece's lowest point.
    private static double lowest(StockModel.Piece piece) {
        double lowest = Double.POSITIVE_INFINITY;
        for (StockModel.Mesh mesh : piece.meshes()) {
            for (int i = 1; i < mesh.vertices().length; i += StockModel.STRIDE) {
                lowest = Math.min(lowest, mesh.vertices()[i]);
            }
        }
        return lowest;
    }

    // The space the layouts are in.
    private static AABB area(GameTestHelper helper) {
        return AABB.encapsulatingFullBlocks(helper.absolutePos(new BlockPos(-2, 0, -2)), helper.absolutePos(new BlockPos(24, 8, 12)));
    }

    private static List<ItemEntity> droppedItems(GameTestHelper helper) {
        return helper.getLevel().getEntitiesOfClass(ItemEntity.class, area(helper), item -> MP15DC.equals(StockItem.stock(item.getItem())));
    }

    // The MP15DC items lying around the layout.
    private static int dropped(GameTestHelper helper) {
        return droppedItems(helper).stream().mapToInt(item -> item.getItem().getCount()).sum();
    }

    private static void clearDropped(GameTestHelper helper) {
        droppedItems(helper).forEach(ItemEntity::discard);
    }
}
