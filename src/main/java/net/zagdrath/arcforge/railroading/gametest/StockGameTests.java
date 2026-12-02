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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.entity.PartEntity;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.registry.ModBlocks;
import net.zagdrath.arcforge.railroading.registry.ModEntityTypes;
import net.zagdrath.arcforge.railroading.registry.ModRegistries;
import net.zagdrath.arcforge.railroading.stock.LocomotiveEntity;
import net.zagdrath.arcforge.railroading.stock.StockDefinition;
import net.zagdrath.arcforge.railroading.stock.StockEntity;
import net.zagdrath.arcforge.railroading.stock.StockFrame;
import net.zagdrath.arcforge.railroading.stock.StockItem;
import net.zagdrath.arcforge.railroading.stock.StockPlacement;
import net.zagdrath.arcforge.railroading.stock.client.StockModel;
import net.zagdrath.arcforge.railroading.track.TrackConnection;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.TrackShape;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;
import net.zagdrath.arcforge.railroading.track.graph.TrackGraph;
import net.zagdrath.arcforge.railroading.track.graph.TrackGraphs;
import net.zagdrath.arcforge.railroading.track.graph.TrackPosition;
import net.zagdrath.arcforge.railroading.track.graph.TrackStretch;

// Stock: its definition and model, standing it on the track, and taking it off again. The stock is the EMD MP15DC.
//
// The line layout is an east-west run of track from (0, 2, 1) to (19, 2, 1), just longer than the locomotive, which
// goes with its middle at (10, 2, 1). The curve layout is TrackPlacementGameTests' quarter turn, from (1, 2, 1) going
// south to (9, 2, 9) going east, with its straight carried on east to (17, 2, 9).
final class StockGameTests {
    private static final ResourceKey<StockDefinition> MP15DC = ModRegistries.stock(ArcforgeRailroading.id("mp15dc"));
    private static final BlockPos MIDDLE = new BlockPos(10, 2, 1);
    private static final Vec3d EAST = new Vec3d(1, 0, 0);
    // The MP15DC's axles and truck pivots, in blocks ahead of its middle, and how far apart each truck's axles are.
    private static final double[] AXLES = {105.5 / 16, 48.5 / 16, -48.5 / 16, -105.5 / 16};
    private static final double WHEELBASE = 57 / 16.0, PIVOT_SPACING = 154 / 16.0;

    private StockGameTests() {}

    // The MP15DC is in the stock registry, and its model splits into the body, two trucks and four wheelsets, all inside
    // the bounds the definition gives, with the wheels' flanges a pixel below the rail top.
    static void definition(GameTestHelper helper) {
        StockDefinition definition = mp15dc(helper);
        helper.assertValueEqual(definition.kind(), StockDefinition.Kind.LOCOMOTIVE, Component.literal("kind"));
        StockModel model = model(helper, definition);
        helper.assertTrue(model.body().quads() > 1000, Component.literal("the body has most of the faces, got " + model.body().quads()));
        List<StockModel.Mesh> meshes = new ArrayList<>(List.of(model.body()));
        for (StockModel.Truck truck : new StockModel.Truck[] {model.front(), model.rear()}) {
            helper.assertTrue(truck.frame().quads() > 100, Component.literal("a truck's frame, got " + truck.frame().quads()));
            helper.assertValueEqual(truck.axles().size(), 2, Component.literal("axles to a truck"));
            meshes.add(truck.frame());
            for (StockModel.Mesh axle : truck.axles()) {
                helper.assertTrue(axle.quads() > 0, Component.literal("a wheelset has faces"));
                helper.assertTrue(Math.abs(lowest(axle) + StockDefinition.PX) < 1e-4, Component.literal("flanges 1 px below the rail top, got " + lowest(axle)));
                meshes.add(axle);
            }
        }
        Vec3d min = definition.bounds().min().scale(StockDefinition.PX), max = definition.bounds().max().scale(StockDefinition.PX);
        double[] lo = {min.x(), min.y(), min.z()}, hi = {max.x(), max.y(), max.z()};
        for (StockModel.Mesh mesh : meshes) {
            float[] v = mesh.vertices();
            for (int i = 0; i < v.length; i += StockModel.STRIDE) {
                for (int axis = 0; axis < 3; axis++) {
                    helper.assertTrue(v[i + axis] >= lo[axis] - 1e-3 && v[i + axis] <= hi[axis] + 1e-3,
                            Component.literal("the model is inside its bounds, got " + v[i + axis] + " on axis " + axis));
                }
            }
        }
        helper.succeed();
    }

    // On straight track it stands square: its origin at the top of the rails over the block, facing along the line, its
    // axles their own distances ahead and behind, and its box and parts as long as it is.
    static void placeStraight(GameTestHelper helper) {
        line(helper, 0, 19, 1);
        ServerLevel level = helper.getLevel();
        StockEntity stock = place(helper, MIDDLE, new Vec3d(1, 0, 0.3));
        helper.assertTrue(stock instanceof LocomotiveEntity, Component.literal("a locomotive, got " + stock));
        Vec3d anchor = TrackNodes.anchor(helper.absolutePos(MIDDLE));
        Vec3d origin = TrackNodes.toVec3d(stock.position());
        helper.assertTrue(origin.distanceTo(new Vec3d(anchor.x(), anchor.y() + TrackNodes.RAIL_HEIGHT, anchor.z())) < 1e-6,
                Component.literal("stands on the rail top over the block, at " + origin));
        for (Vec3d forward : new Vec3d[] {stock.forward(), stock.frontForward(), stock.rearForward()}) {
            helper.assertTrue(forward.distanceTo(EAST) < 1e-6, Component.literal("faces east, got " + forward));
        }
        List<Vec3d> axles = axlePoints(helper, stock);
        helper.assertValueEqual(axles.size(), 4, Component.literal("axles"));
        for (int i = 0; i < 4; i++) {
            helper.assertTrue(axles.get(i).distanceTo(anchor.add(EAST.scale(AXLES[i]))) < 1e-6, Component.literal("axle " + i + " at " + axles.get(i)));
        }
        AABB box = stock.getBoundingBox();
        helper.assertTrue(Math.abs(box.getXsize() - 311.6 / 16) < 1e-4 && Math.abs(box.getZsize() - 83 / 16.0) < 1e-4
                && Math.abs(box.minY - (origin.y() - StockDefinition.PX)) < 1e-4, Component.literal("its box is the model's, got " + box));
        PartEntity<?>[] parts = stock.getParts();
        helper.assertValueEqual(parts.length, StockEntity.PARTS, Component.literal("parts"));
        for (int i = 0; i < parts.length; i++) {
            helper.assertTrue(parts[i].isPickable() && parts[i].getId() == stock.getId() + 1 + i, Component.literal("part " + i + " can be clicked"));
            helper.assertTrue(level.getEntityOrPart(parts[i].getId()) == parts[i], Component.literal("part " + i + " is found by its id"));
        }
        helper.assertTrue(Math.abs(parts[0].getBoundingBox().maxX - box.maxX) < 1e-4 && Math.abs(parts[parts.length - 1].getBoundingBox().minX - box.minX) < 1e-4,
                Component.literal("the parts run from end to end"));
        helper.succeed();
    }

    // With its rear truck on a curve, every axle is still on the track, each truck lies along the chord between its
    // axles, and the body along the chord between the truck pivots, cutting the curve's inside.
    static void placeCurve(GameTestHelper helper) {
        curve(helper);
        StockEntity stock = place(helper, TrackPlacementGameTests.CURVE_END, EAST);
        List<Vec3d> axles = axlePoints(helper, stock);
        helper.assertTrue(stock.frontForward().distanceTo(EAST) < 1e-6, Component.literal("the front truck is on the straight, facing " + stock.frontForward()));
        helper.assertTrue(stock.rearForward().dot(EAST) < 0.99 && stock.rearForward().z() > 0,
                Component.literal("the rear truck is turned to the curve it's coming round, facing " + stock.rearForward()));
        for (int truck = 0; truck < 2; truck++) {
            Vec3d first = axles.get(truck * 2), last = axles.get(truck * 2 + 1);
            helper.assertTrue(Math.abs(first.distanceTo(last) - WHEELBASE) < 1e-6, Component.literal("truck " + truck + "'s axles are " + first.distanceTo(last) + " apart"));
            Vec3d facing = truck == 0 ? stock.frontForward() : stock.rearForward();
            helper.assertTrue(first.subtract(last).normalize().distanceTo(facing) < 1e-6, Component.literal("truck " + truck + " lies along its axles"));
        }
        Vec3d frontPivot = axles.get(0).lerp(axles.get(1), 0.5), rearPivot = axles.get(2).lerp(axles.get(3), 0.5);
        helper.assertTrue(Math.abs(frontPivot.distanceTo(rearPivot) - PIVOT_SPACING) < 1e-6, Component.literal("pivots " + frontPivot.distanceTo(rearPivot) + " apart"));
        helper.assertTrue(frontPivot.subtract(rearPivot).normalize().distanceTo(stock.forward()) < 1e-6, Component.literal("the body lies along its pivots"));
        Vec3d middle = frontPivot.lerp(rearPivot, 0.5);
        Vec3d origin = TrackNodes.toVec3d(stock.position());
        helper.assertTrue(origin.distanceTo(new Vec3d(middle.x(), middle.y() + TrackNodes.RAIL_HEIGHT, middle.z())) < 1e-6,
                Component.literal("its origin is midway between the pivots, at " + origin));
        // The curve comes from the north, so its inside is to the north of the track at the node.
        Vec3d anchor = TrackNodes.anchor(helper.absolutePos(TrackPlacementGameTests.CURVE_END));
        helper.assertTrue(Math.abs(origin.x() - anchor.x()) < 1e-5 && origin.z() < anchor.z() - 0.01 && origin.z() > anchor.z() - 1,
                Component.literal("its middle is over the node, inside the curve, at " + origin + " by " + anchor));

        // Drawn as the renderer stands it, each wheelset is over its place on the track with its flanges a pixel below
        // the rail top.
        StockDefinition definition = mp15dc(helper);
        StockModel model = model(helper, definition);
        List<List<double[]>> pieces = posed(stock, definition, model);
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
        dump(helper, "stock_curve", stock, pieces);
        helper.succeed();
    }

    // The model's vertices where the renderer draws them in the world (each x, y, z, u, v), piece by piece: the body,
    // the front and rear trucks' frames, then the wheelsets from the front. The body stands at the stock's position the
    // way it faces; a truck is carried by the body at its pivot, down at the rails, and turned there its own way.
    private static List<List<double[]>> posed(StockEntity stock, StockDefinition definition, StockModel model) {
        Vec3d origin = TrackNodes.toVec3d(stock.position());
        StockFrame body = StockFrame.of(stock.forward());
        List<List<double[]>> pieces = new ArrayList<>();
        pieces.add(posed(model.body(), origin, body, 0));
        List<List<double[]>> wheelsets = new ArrayList<>();
        for (boolean front : new boolean[] {true, false}) {
            StockModel.Truck truck = front ? model.front() : model.rear();
            double pivot = (front ? definition.trucks().front() : definition.trucks().rear()).pivot() * StockDefinition.PX;
            Vec3d at = origin.add(body.point(0, 0, pivot));
            StockFrame frame = StockFrame.of(front ? stock.frontForward() : stock.rearForward());
            pieces.add(posed(truck.frame(), at, frame, pivot));
            truck.axles().forEach(axle -> wheelsets.add(posed(axle, at, frame, pivot)));
        }
        pieces.addAll(wheelsets);
        return pieces;
    }

    private static List<double[]> posed(StockModel.Mesh mesh, Vec3d at, StockFrame frame, double pivot) {
        List<double[]> vertices = new ArrayList<>();
        float[] v = mesh.vertices();
        for (int i = 0; i < v.length; i += StockModel.STRIDE) {
            Vec3d p = at.add(frame.point(v[i], v[i + 1], v[i + 2] - pivot));
            vertices.add(new double[] {p.x(), p.y(), p.z(), v[i + 3], v[i + 4]});
        }
        return vertices;
    }

    // With a trackdump directory in the test server's folder, the stock as drawn is written there, to be rendered and
    // looked at: its quads (four vertices a line, from the test's corner) and the rail tops under it (a point a line).
    private static void dump(GameTestHelper helper, String name, StockEntity stock, List<List<double[]>> pieces) {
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
            TrackStretch stretch = TrackStretch.around(TrackGraph.get(helper.getLevel()), stock.axles().getFirst(), 40, 40);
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
        place(helper, MIDDLE, EAST);
        helper.assertValueEqual(reason(helper, MIDDLE.east(2)), StockPlacement.Reason.OCCUPIED, Component.literal("where stock stands"));
        helper.assertTrue(StockPlacement.plan(level, MP15DC, helper.absolutePos(new BlockPos(10, 2, 4)), EAST) instanceof StockPlacement.Place,
                Component.literal("the next line is free"));
        helper.succeed();
    }

    // The item stands the stock where it's used, facing the way the player looks, and is used up. Hit by a player in
    // survival it drops as its item again; in creative it's just gone.
    static void useAndBreak(GameTestHelper helper) {
        line(helper, 0, 19, 1);
        ServerLevel level = helper.getLevel();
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
            helper.assertTrue(stock.forward().distanceTo(EAST.scale(-1)) < 1e-6, Component.literal("faces west as the player does, got " + stock.forward()));
            helper.assertValueEqual(stack.isEmpty(), gameType == GameType.SURVIVAL, Component.literal("the item is used up in " + gameType));

            stock.getParts()[3].hurtServer(level, level.damageSources().playerAttack(player), 10);
            helper.assertTrue(stock.isRemoved(), Component.literal("broken in " + gameType));
            helper.assertValueEqual(dropped(helper), gameType == GameType.SURVIVAL ? 1 : 0, Component.literal("items dropped in " + gameType));
            clearDropped(helper);
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        }
        helper.succeed();
    }

    // With the track gone from under a wheel, it comes off as its item, at the second check that finds it gone: one
    // check failing, then the track back, leaves it standing. (The checks are run by hand: entities only tick inside a
    // test's own structure, which is smaller than the locomotive.)
    static void trackGone(GameTestHelper helper) {
        line(helper, 0, 19, 1);
        ServerLevel level = helper.getLevel();
        StockEntity stock = place(helper, MIDDLE, EAST);
        BlockPos underWheel = MIDDLE.east(6);
        for (int round = 0; round < 3; round++) {
            stock.checkTrack(level);
        }
        helper.assertTrue(stock.isAlive(), Component.literal("it stays while its track does"));

        helper.setBlock(underWheel, Blocks.AIR);
        TrackGraphs.flush(level);
        stock.checkTrack(level);
        helper.assertTrue(stock.isAlive(), Component.literal("one check finding the track gone isn't enough"));
        line(helper, 16, 16, 1);
        stock.checkTrack(level);
        helper.setBlock(underWheel, Blocks.AIR);
        TrackGraphs.flush(level);
        stock.checkTrack(level);
        helper.assertTrue(stock.isAlive(), Component.literal("the track coming back starts the count again"));
        stock.checkTrack(level);
        helper.assertTrue(stock.isRemoved(), Component.literal("it comes off when the track under a wheel stays gone"));
        helper.assertValueEqual(dropped(helper), 1, Component.literal("items dropped"));
        helper.succeed();
    }

    // It's saved with what it is, where its axles are and how it stands.
    static void saves(GameTestHelper helper) {
        curve(helper);
        ServerLevel level = helper.getLevel();
        StockEntity stock = place(helper, TrackPlacementGameTests.CURVE_END, EAST);
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        stock.saveWithoutId(output);
        CompoundTag tag = output.buildResult();
        StockEntity copy = ModEntityTypes.LOCOMOTIVE.get().create(level, EntitySpawnReason.LOAD);
        copy.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag));
        helper.assertValueEqual(copy.stockKey(), MP15DC, Component.literal("what it is"));
        helper.assertValueEqual(copy.axles(), stock.axles(), Component.literal("its axles"));
        helper.assertTrue(copy.position().distanceTo(stock.position()) < 1e-9, Component.literal("where it is"));
        helper.assertTrue(copy.forward().distanceTo(stock.forward()) < 1e-6 && copy.frontForward().distanceTo(stock.frontForward()) < 1e-6
                && copy.rearForward().distanceTo(stock.rearForward()) < 1e-6, Component.literal("the way it and its trucks face"));
        helper.assertTrue(same(copy.getBoundingBox(), stock.getBoundingBox()), Component.literal("its box, got " + copy.getBoundingBox()));
        helper.assertTrue(same(copy.getParts()[0].getBoundingBox(), stock.getParts()[0].getBoundingBox()), Component.literal("its parts"));
        helper.succeed();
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

    private static StockDefinition mp15dc(GameTestHelper helper) {
        StockDefinition definition = ModRegistries.stock(helper.getLevel().registryAccess(), MP15DC);
        helper.assertTrue(definition != null, Component.literal("the MP15DC is in the stock registry"));
        return definition;
    }

    // Lays an east-west line of track from x0 to x1 at z, on stone, and has the graph take it in.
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

    // Stands an MP15DC with its middle at pos, which has to work.
    private static StockEntity place(GameTestHelper helper, BlockPos pos, Vec3d facing) {
        StockPlacement.Plan plan = StockPlacement.plan(helper.getLevel(), MP15DC, helper.absolutePos(pos), facing);
        helper.assertTrue(plan instanceof StockPlacement.Place, Component.literal("expected to place, got " + plan));
        return StockPlacement.place(helper.getLevel(), (StockPlacement.Place) plan);
    }

    // Why an MP15DC can't go with its middle at pos, which has to be refused.
    private static StockPlacement.Reason reason(GameTestHelper helper, BlockPos pos) {
        StockPlacement.Plan plan = StockPlacement.plan(helper.getLevel(), MP15DC, helper.absolutePos(pos), EAST);
        helper.assertTrue(plan instanceof StockPlacement.Refused, Component.literal("expected a refusal at " + pos + ", got " + plan));
        return ((StockPlacement.Refused) plan).reason();
    }

    // Where each of a stock's axles is in the world, at the bottom of the rails, each found again through the graph.
    private static List<Vec3d> axlePoints(GameTestHelper helper, StockEntity stock) {
        TrackGraph graph = TrackGraph.get(helper.getLevel());
        List<Vec3d> points = new ArrayList<>();
        for (TrackPosition axle : stock.axles()) {
            TrackGraph.Route route = graph.locate(axle);
            helper.assertTrue(route != null, Component.literal("an axle is on the track at " + axle));
            points.add(route.path().positionAt(axle.s()));
        }
        return points;
    }

    // The height of a mesh's lowest point.
    private static double lowest(StockModel.Mesh mesh) {
        double lowest = Double.POSITIVE_INFINITY;
        for (int i = 1; i < mesh.vertices().length; i += StockModel.STRIDE) {
            lowest = Math.min(lowest, mesh.vertices()[i]);
        }
        return lowest;
    }

    private static boolean same(AABB a, AABB b) {
        return Math.abs(a.minX - b.minX) + Math.abs(a.minY - b.minY) + Math.abs(a.minZ - b.minZ) + Math.abs(a.maxX - b.maxX)
                + Math.abs(a.maxY - b.maxY) + Math.abs(a.maxZ - b.maxZ) < 1e-4;
    }

    // The space the layouts are in.
    private static AABB area(GameTestHelper helper) {
        return AABB.encapsulatingFullBlocks(helper.absolutePos(new BlockPos(-2, 0, -2)), helper.absolutePos(new BlockPos(22, 8, 12)));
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
