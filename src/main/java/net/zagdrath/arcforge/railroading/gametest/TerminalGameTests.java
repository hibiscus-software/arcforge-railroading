/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.gametest;

import java.util.List;
import java.util.Map;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Direction.Axis;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.registry.ModBlocks;
import net.zagdrath.arcforge.railroading.registry.ModRegistries;
import net.zagdrath.arcforge.railroading.stock.StockPlacement;
import net.zagdrath.arcforge.railroading.terminal.SpotMarkerBlock;
import net.zagdrath.arcforge.railroading.terminal.TerminalBlock;
import net.zagdrath.arcforge.railroading.terminal.TerminalBlockEntity;
import net.zagdrath.arcforge.railroading.terminal.TerminalControllerBlockEntity;
import net.zagdrath.arcforge.railroading.terminal.TerminalLayout;
import net.zagdrath.arcforge.railroading.terminal.TerminalPlacement;
import net.zagdrath.arcforge.railroading.terminal.TerminalSpot;
import net.zagdrath.arcforge.railroading.terminal.TerminalSpots;
import net.zagdrath.arcforge.railroading.track.TrackShape;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;
import net.zagdrath.arcforge.railroading.track.graph.TrackGraphs;
import net.zagdrath.arcforge.railroading.train.Trains;
import net.zagdrath.arcforge.railroading.train.Vehicle;

// The liquid terminal: what its spots are made of, putting them up and taking them down, and a controller loading a
// DOT-111 through the rack's arm and emptying it through the line's hose.
final class TerminalGameTests {
    // The track the tests lay, east to west at z TRACK_Z from x 0 to 50; the spots stand north of it.
    private static final int TRACK_Z = 8, TRACK_END = 50;

    private TerminalGameTests() {}

    // A rack's spot has blocks where its platform, rails, header and legs are, all on its own side of the track and
    // clear of the track and anything on it; the header runs straight along through its spot block, three blocks up,
    // and its platform's top is five blocks over the track's floor. Its front's stairs go on five blocks past its front
    // end. An unloading line is all in the track's own layer of blocks. Spots are 21 or 22 blocks long, as a train of
    // DOT-111s needs; and the arm and hose reach the DOT-111's ports in the poses the models were made for.
    static void layout(GameTestHelper helper) {
        TerminalLayout rack = new TerminalLayout(Direction.NORTH, 22, true, false, true, true, false, false);
        Map<BlockPos, TerminalLayout.Cell> cells = rack.cells();
        helper.assertTrue(cells.containsKey(BlockPos.ZERO), Component.literal("the spot block is one of the spot's"));
        boolean platform = false;
        for (Map.Entry<BlockPos, TerminalLayout.Cell> entry : cells.entrySet()) {
            BlockPos cell = entry.getKey();
            // North is out: across is how far north of the spot block, which is 4 blocks from the track's centre line.
            int across = -cell.getZ();
            helper.assertTrue(across >= -2 && across <= 1, Component.literal("every block is beside the track, got " + cell));
            helper.assertTrue(cell.getY() >= 0 && cell.getY() <= 6, Component.literal("from the track's layer to the rails, got " + cell));
            platform |= cell.getY() == 4 && entry.getValue().shape().max(Axis.Y) > 0.99;
        }
        helper.assertTrue(platform, Component.literal("the platform's top is the top of the fifth layer"));
        for (int along = -TerminalLayout.FRONT; along < 22 - TerminalLayout.FRONT; along++) {
            BlockPos header = new BlockPos(along, TerminalLayout.RACK_HEADER, 0);
            helper.assertTrue(cells.containsKey(header) && (cells.get(header).parts() & TerminalLayout.RACK_BIT) != 0,
                    Component.literal("the header runs through " + header));
        }
        helper.assertTrue(cells.keySet().stream().anyMatch(cell -> cell.getX() <= -TerminalLayout.FRONT - 4),
                Component.literal("the stairs go on past the front end"));
        helper.assertTrue(cells.keySet().stream().allMatch(cell -> cell.getX() >= -TerminalLayout.FRONT - 6 && cell.getX() < 22 - TerminalLayout.FRONT + 1),
                Component.literal("and nothing goes further"));

        TerminalLayout line = new TerminalLayout(Direction.NORTH, 21, false, true, false, false, true, true);
        for (BlockPos cell : line.cells().keySet()) {
            helper.assertTrue(cell.getY() == 0 && Math.abs(cell.getZ()) <= 1, Component.literal("the line lies in the track's layer, got " + cell));
        }
        for (int along = -TerminalLayout.FRONT; along < 21 - TerminalLayout.FRONT; along++) {
            helper.assertTrue(line.cells().containsKey(new BlockPos(along, 0, 0)), Component.literal("the line's header runs through " + along));
        }
        helper.assertValueEqual(TerminalLayout.unpack(rack.pack()), rack, Component.literal("a layout packs and unpacks"));

        int[] lengths = {21, 22, 22, 21, 22, 22, 21, 22};
        for (int k = 0; k < lengths.length; k++) {
            helper.assertValueEqual(TerminalSpot.length(k), lengths[k], Component.literal("spot " + k + "'s length"));
        }

        float[] arm = TerminalSpot.armTo(new double[] {0, 82.6, -13});
        helper.assertTrue(arm != null && Math.abs(arm[0] + 11.482) < 0.01 && Math.abs(arm[1] - 21.099) < 0.01 && Math.abs(arm[2] - 11.799) < 0.01,
                Component.literal("the arm to a DOT-111's manway: yaw -11.48, pitch 21.10, slide 11.80"));
        helper.assertTrue(TerminalSpot.armTo(new double[] {0, 82.6, 30}) == null, Component.literal("not 30 px along"));
        float[] hose = TerminalSpot.hoseTo(new double[] {0, 11.8, 0});
        helper.assertTrue(hose != null && Math.abs(hose[0]) < 0.01 && Math.abs(hose[1]) < 0.01 && Math.abs(hose[2] - 2.8) < 0.01,
                Component.literal("the hose to its bottom outlet: yaw 0, reach 0, rise 2.8"));
        helper.succeed();
    }

    // A rack put up on the track is a spot of its own, 22 blocks long with stairs at its front and an end cap at its
    // rear; an unloading station put up in it joins it. Another rack put up just past it is the next spot, spot 2 (22
    // blocks long too), joined end to end, so the first's rear end and the second's front are open. Nothing is put up where a block
    // is in the way. Taken down part by part, the spot's blocks go, and its neighbour's end closes again.
    static void place(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        track(helper);
        BlockPos first = helper.absolutePos(new BlockPos(16, 2, TRACK_Z)), spot = first.north(TerminalLayout.SPOT_OUT);
        helper.assertTrue(TerminalPlacement.place(level, first, Direction.NORTH, true) == null, Component.literal("a rack goes up"));
        TerminalLayout made = layoutAt(helper, spot);
        helper.assertTrue(made.rack() && !made.unloading() && made.length() == 22 && made.rackFront() && made.rackRear(),
                Component.literal("a rack of one, 22 long, closed at both ends: " + made));
        helper.assertTrue(level.getBlockState(spot).getValue(TerminalBlock.SPOT) && TerminalSpots.get(level).all().contains(spot),
                Component.literal("its spot block is known"));
        long blocks = made.cells().keySet().stream().filter(cell -> level.getBlockState(spot.offset(cell)).is(ModBlocks.TERMINAL.get())).count();
        helper.assertValueEqual(blocks, (long) made.cells().size(), Component.literal("all its blocks are there"));
        helper.assertTrue(TerminalPlacement.place(level, first.east(3), Direction.NORTH, true) != null, Component.literal("not a second rack in it"));

        helper.assertTrue(TerminalPlacement.place(level, first.west(5), Direction.NORTH, false) == null, Component.literal("an unloading station joins it"));
        made = layoutAt(helper, spot);
        helper.assertTrue(made.rack() && made.unloading() && made.unloadingFront() && made.unloadingRear(), Component.literal("one spot of both: " + made));

        BlockPos second = helper.absolutePos(new BlockPos(38, 2, TRACK_Z)), secondSpot = second.north(TerminalLayout.SPOT_OUT);
        helper.setBlock(new BlockPos(38, 2, TRACK_Z - TerminalLayout.SPOT_OUT), Blocks.STONE);
        helper.assertTrue(TerminalPlacement.place(level, helper.absolutePos(new BlockPos(36, 2, TRACK_Z)), Direction.NORTH, true) != null,
                Component.literal("not with stone in the way"));
        helper.assertTrue(layoutAt(helper, spot).rackRear() && !TerminalSpots.get(level).all().contains(secondSpot), Component.literal("nothing changed"));
        helper.setBlock(new BlockPos(38, 2, TRACK_Z - TerminalLayout.SPOT_OUT), Blocks.AIR);
        helper.assertTrue(TerminalPlacement.place(level, helper.absolutePos(new BlockPos(36, 2, TRACK_Z)), Direction.NORTH, true) == null,
                Component.literal("then it goes up"));
        TerminalLayout next = layoutAt(helper, secondSpot);
        helper.assertTrue(next.rack() && next.length() == 22 && !next.rackFront() && next.rackRear() && spotAt(helper, secondSpot).k() == 2,
                Component.literal("the next spot, spot 2, 22 long, open at its front: " + next));
        made = layoutAt(helper, spot);
        helper.assertTrue(!made.rackRear() && made.rackFront() && made.unloadingRear(), Component.literal("the first is open at its rear now: " + made));

        helper.assertTrue(TerminalPlacement.remove(level, spot, true), Component.literal("its rack comes down"));
        made = layoutAt(helper, spot);
        helper.assertTrue(!made.rack() && made.unloading(), Component.literal("leaving its line: " + made));
        helper.assertTrue(level.getBlockState(spot.above(4)).isAir(), Component.literal("its platform has gone"));
        helper.assertTrue(layoutAt(helper, secondSpot).rackFront(), Component.literal("the next spot's front is closed again"));
        helper.assertTrue(TerminalPlacement.remove(level, spot, false) && level.getBlockState(spot).isAir() && !TerminalSpots.get(level).all().contains(spot),
                Component.literal("then its line, and the spot's gone"));
        helper.assertTrue(TerminalPlacement.remove(level, secondSpot, true) && level.getBlockState(secondSpot).isAir(), Component.literal("and the next"));
        helper.succeed();
    }

    // A controller set to load, automatically, sends a spot's arm out to a DOT-111 stood at it, opening the car's manway,
    // and fills it from the rack's header, which a pipe could fill (its fluid capability). Stopped, the arm goes back
    // and the lid shuts. Set to unload, the hose goes out to the car's bottom outlet and empties it into the line's
    // header, and when the car is empty the hose is put away of itself. The spot marker shows stop while either is out.
    static void loads(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        // Only the chunks around a test's structure tick, and this one's terminal, controller and marker reach past
        // it: their chunks are kept ticking while it runs.
        List<int[]> forced = forceChunks(helper, new BlockPos(0, 0, -16), new BlockPos(TRACK_END, 0, TRACK_Z + 8));
        track(helper);
        BlockPos at = new BlockPos(20, 2, TRACK_Z);
        BlockPos anchor = helper.absolutePos(at), spotPos = anchor.north(TerminalLayout.SPOT_OUT);
        helper.assertTrue(TerminalPlacement.place(level, anchor, Direction.NORTH, true) == null && TerminalPlacement.place(level, anchor, Direction.NORTH, false) == null,
                Component.literal("a rack and a line go up"));
        TerminalSpot spot = spotAt(helper, spotPos);
        ResourceHandler<FluidResource> pipe = level.getCapability(Capabilities.Fluid.BLOCK, spotPos.above(TerminalLayout.RACK_HEADER), Direction.UP);
        helper.assertTrue(pipe != null && fill(pipe, 32_000) == 32_000, Component.literal("the rack's header takes 32,000 mB of water"));
        helper.assertTrue(level.getCapability(Capabilities.Fluid.BLOCK, spotPos.above(4), Direction.UP) == null, Component.literal("the platform takes none"));

        StockPlacement.Plan plan = StockPlacement.plan(level, ModRegistries.stock(ArcforgeRailroading.id("dot-111_tank_car_23000_gal")), anchor, new Vec3d(1, 0, 0));
        helper.assertTrue(plan instanceof StockPlacement.Place, Component.literal("a DOT-111 stands at the spot, got " + plan));
        Vehicle car = StockPlacement.place(level, (StockPlacement.Place) plan);
        helper.setBlock(new BlockPos(20, 2, TRACK_Z + 3), ModBlocks.TERMINAL_CONTROLLER.get());
        helper.setBlock(new BlockPos(24, 2, TRACK_Z + 2), ModBlocks.SPOT_MARKER.get());
        TerminalControllerBlockEntity controller = (TerminalControllerBlockEntity) level.getBlockEntity(helper.absolutePos(new BlockPos(20, 2, TRACK_Z + 3)));
        controller.press(TerminalControllerBlockEntity.BUTTON_MODE);

        // Each step waits for what it looks for, as long as it may take (the controller looks for its spots every
        // so often, so the arm doesn't go out on a set tick), then checks the rest.
        when(helper, () -> spot.arm.t == TerminalSpot.ARM_TICKS && spot.arm.dir == 0 && markerSignal(helper) == SpotMarkerBlock.STOP, TerminalSpot.ARM_TICKS + 60,
                "the arm's at the manway and the marker shows stop", () -> {
            helper.assertTrue(car.lidOpen(0), Component.literal("the manway's open"));
            when(helper, () -> car.fluidAmount() == 32_000 && car.fluid() == Fluids.WATER, 80, "all the header's water is in the car", () -> {
                helper.assertTrue(controller.comparator() > 0, Component.literal("the controller reads the car"));
                // Stopped (back to manual, which stops it): the arm goes back.
                controller.press(TerminalControllerBlockEntity.BUTTON_MODE);
                // (The marker looks every half second.)
                when(helper, () -> spot.arm.t == 0 && !spot.arm.busy() && markerSignal(helper) == SpotMarkerBlock.CLEAR, TerminalSpot.ARM_TICKS + 30,
                        "the arm's put away and the marker shows clear", () -> {
                    helper.assertTrue(!car.lidOpen(0), Component.literal("the manway's shut"));
                    controller.press(TerminalControllerBlockEntity.BUTTON_JOB);
                    controller.press(TerminalControllerBlockEntity.BUTTON_MODE);
                    when(helper, () -> spot.hose.busy(), 60, "the hose goes out", () ->
                            when(helper, () -> car.fluidAmount() == 0 && spot.hose.t == 0 && !spot.hose.busy(), 2 * TerminalSpot.HOSE_TICKS + 120,
                                    "the car's emptied and the hose put away", () -> {
                                helper.assertValueEqual(spot.unloadingHeader.fluid().getAmount(), 32_000, Component.literal("its water's in the line's header"));
                                Trains.get(level).remove(level.registryAccess(), car);
                                TerminalPlacement.remove(level, spotPos, true);
                                TerminalPlacement.remove(level, spotPos, false);
                                forced.forEach(chunk -> level.setChunkForced(chunk[0], chunk[1], false));
                                helper.succeed();
                            }));
                });
            });
        });
    }

    // Forces the chunks a box of the test's (from a to b, its own coordinates) is in; says which weren't already.
    private static List<int[]> forceChunks(GameTestHelper helper, BlockPos a, BlockPos b) {
        BlockPos from = helper.absolutePos(a), to = helper.absolutePos(b);
        List<int[]> forced = new java.util.ArrayList<>();
        for (int x = Math.min(from.getX(), to.getX()) >> 4; x <= Math.max(from.getX(), to.getX()) >> 4; x++) {
            for (int z = Math.min(from.getZ(), to.getZ()) >> 4; z <= Math.max(from.getZ(), to.getZ()) >> 4; z++) {
                if (helper.getLevel().setChunkForced(x, z, true)) {
                    forced.add(new int[] {x, z});
                }
            }
        }
        return forced;
    }

    // Waits up to so many ticks for a test to hold, then runs what follows; fails saying what it waited for if it
    // never does.
    private static void when(GameTestHelper helper, java.util.function.BooleanSupplier test, int ticks, String what, Runnable then) {
        if (test.getAsBoolean()) {
            then.run();
        } else {
            helper.assertTrue(ticks > 0, Component.literal("waited for: " + what));
            helper.runAfterDelay(1, () -> when(helper, test, ticks - 1, what, then));
        }
    }


    private static int markerSignal(GameTestHelper helper) {
        BlockState state = helper.getBlockState(new BlockPos(24, 2, TRACK_Z + 2));
        return state.hasProperty(SpotMarkerBlock.SIGNAL) ? state.getValue(SpotMarkerBlock.SIGNAL) : -1;
    }

    // Lays the tests' track, on stone.
    private static void track(GameTestHelper helper) {
        for (int x = 0; x <= TRACK_END; x++) {
            BlockPos pos = new BlockPos(x, 2, TRACK_Z);
            helper.setBlock(pos.below(), Blocks.STONE);
            helper.setBlock(pos, ModBlocks.TRACK.get().stateFor(helper.getLevel(), helper.absolutePos(pos), TrackShape.EAST_WEST));
        }
        TrackGraphs.flush(helper.getLevel());
    }

    private static TerminalLayout layoutAt(GameTestHelper helper, BlockPos spot) {
        helper.assertTrue(helper.getLevel().getBlockEntity(spot) instanceof TerminalBlockEntity, Component.literal("a spot block at " + spot));
        return ((TerminalBlockEntity) helper.getLevel().getBlockEntity(spot)).layout();
    }

    private static TerminalSpot spotAt(GameTestHelper helper, BlockPos spot) {
        TerminalSpot found = helper.getLevel().getBlockEntity(spot) instanceof TerminalBlockEntity entity ? entity.spot() : null;
        helper.assertTrue(found != null, Component.literal("a spot at " + spot));
        return found;
    }

    // Puts so many mB of water into a store, as a pipe would; says how many went in.
    private static int fill(ResourceHandler<FluidResource> store, int amount) {
        try (Transaction transaction = Transaction.openRoot()) {
            int filled = store.insert(FluidResource.of(Fluids.WATER), amount, transaction);
            transaction.commit();
            return filled;
        }
    }
}
