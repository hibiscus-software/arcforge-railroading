/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.terminal;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.ResourceHandlerUtil;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.fluid.FluidStacksResourceHandler;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.zagdrath.arcforge.railroading.stock.StockDefinition;
import net.zagdrath.arcforge.railroading.stock.StockEntity;
import net.zagdrath.arcforge.railroading.stock.StockFrame;
import net.zagdrath.arcforge.railroading.stock.StockTank;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;
import net.zagdrath.arcforge.railroading.train.Train;
import net.zagdrath.arcforge.railroading.train.Trains;
import net.zagdrath.arcforge.railroading.train.Vehicle;

// One spot of the liquid terminal at work, kept by its spot block (TerminalBlockEntity): where it is in its rack (its
// number, k, which says how long it is), what its rack's header and its line's header hold, and its two pieces of
// equipment, the rack's arm and the line's hose.
//
// A spot works as its controller tells it (TerminalControllerBlockEntity), every tick it wants it to: load, through the
// rack's arm, or unload, through the line's hose. Told to, and with its equipment put away, it looks for a car stood
// still at it with a port the equipment reaches (a top hatch for the arm, a bottom outlet for the hose) and a tank that
// wants what it does (room to fill, something to empty). Then its equipment comes out to the port in its order, the arm
// opening the hatch's lid on its way, and fluid moves, 1,000 mB a tick, until the car is full or empty. Then, or when it's
// no longer told to, or the car moves, the equipment goes back the way it came and is put away.
//
// Its two headers run on into the next spots' of the same kind, so what's in them evens out between neighbours; pipes
// fill and drain them at any of their blocks (the fluid capability of a header's blocks). The line also empties itself
// into whatever beside its header takes fluid, and the rack fills itself from whatever beside its header has some.
public final class TerminalSpot {
    // What a controller tells a spot to do.
    public static final int NONE = 0, LOAD = 1, UNLOAD = 2;
    // How much each header holds, and how much moves through the equipment a tick, in mB; and how much moves to and from
    // what's beside a header every PIPE_TICKS ticks.
    public static final int CAPACITY = 32_000, RATE = 1_000, PIPE_RATE = 10_000, PIPE_TICKS = 10;
    // How long a controller's word lasts, in ticks: it says it again every tick.
    private static final int COMMAND_TICKS = 10;
    // The arm's moves, in ticks: it turns round over the car, waits while the lid opens, swings down, and lets its pipe
    // down into the hatch. And the hose's: it turns round under the car, reaches out and lifts its coupling to the outlet.
    public static final int ARM_YAW = 30, ARM_LID = StockEntity.LID_TICKS, ARM_PITCH = 30, ARM_SLIDE = 20;
    public static final int ARM_TICKS = ARM_YAW + ARM_LID + ARM_PITCH + ARM_SLIDE;
    public static final int HOSE_YAW = 30, HOSE_REACH = 10, HOSE_RISE = 10;
    public static final int HOSE_TICKS = HOSE_YAW + HOSE_REACH + HOSE_RISE;
    // Put away: the arm along the platform towards the rear and raised, the hose along the track on its cradle.
    public static final float ARM_STOWED_YAW = 90, ARM_STOWED_PITCH = 35, HOSE_STOWED_YAW = 90;
    // The arm: its column's middle, across, the height of its boom's pin, the boom's length, and how far the pipe's end
    // is under the pin drawn up, in px. It reaches a hatch so far each way of the anchor, as high as the window says.
    private static final double ARM_X = 64, ARM_PIN = 104, ARM_BOOM = 70, ARM_PIPE = 36, ARM_INSIDE = 1.2;
    private static final double ARM_REACH = 24, ARM_LOW = 81.5, ARM_HIGH = 97.5, ARM_SLIDE_MAX = 16;
    // The hose: its swivel's middle across, its length, and how far under the outlet's cap its coupling's top is put
    // away; it reaches an outlet so far each way of the anchor.
    private static final double HOSE_X = 47, HOSE_LENGTH = 47, HOSE_COUPLING = 9, HOSE_REACH_MAX = 1.6, HOSE_RISE_MAX = 3, HOSE_ALONG = 12;
    // How far off the track's centre line a port can be and still be reached, in px; and how far a bound car's port may
    // move before the equipment lets go, in blocks.
    private static final double ACROSS = 3, SLIP = 0.05;
    // A train is stopped when it's going slower than this, in blocks a tick.
    private static final double STOPPED = 1e-3;

    // A header's store: one fluid.
    public final class Header extends FluidStacksResourceHandler {
        Header() {
            super(1, CAPACITY);
        }

        @Override
        protected void onContentsChanged(int index, FluidStack previousContents) {
            home.setChanged();
        }

        public FluidStack fluid() {
            return getResource(0).toStack(getAmountAsInt(0));
        }
    }

    // A piece of equipment: the arm (rack) or the hose. How far out it is (t, ticks along its way out, ARM_TICKS or
    // HOSE_TICKS when it's at the port) and which way it's going (1 out, -1 back, 0 still); where it's going (the
    // arm's yaw, pitch and slide, the hose's yaw, reach and rise); the car it's working (its vehicle's id), by which
    // port, and where that port was when it started; and whether the last car it worked was finished.
    public static final class Equipment {
        public final boolean rack;
        public int t, dir;
        public float a, b, c;
        @Nullable UUID vehicle;
        int port;
        Vec3d boundAt = Vec3d.ZERO;
        boolean finished;
        // A client's: t last tick, to draw it between ticks.
        int tBefore;

        Equipment(boolean rack) {
            this.rack = rack;
        }

        public int ticks() {
            return rack ? ARM_TICKS : HOSE_TICKS;
        }

        // Out, or on its way in or out, or holding a car.
        public boolean busy() {
            return t > 0 || dir != 0 || vehicle != null;
        }

        // Its pose part way through a tick, as a client draws it: the arm's yaw, pitch and slide, or the hose's yaw, reach
        // and rise.
        public float[] pose(float partialTicks) {
            float at = Mth.lerp(partialTicks, tBefore, t);
            if (rack) {
                return new float[] {Mth.lerp(eased(at / ARM_YAW), ARM_STOWED_YAW, a),
                        Mth.lerp(eased((at - ARM_YAW - ARM_LID) / ARM_PITCH), ARM_STOWED_PITCH, b),
                        Mth.lerp(eased((at - ARM_YAW - ARM_LID - ARM_PITCH) / ARM_SLIDE), 0, c)};
            }
            return new float[] {Mth.lerp(eased(at / HOSE_YAW), HOSE_STOWED_YAW, a), Mth.lerp(eased((at - HOSE_YAW) / HOSE_REACH), 0, b),
                    Mth.lerp(eased((at - HOSE_YAW - HOSE_REACH) / HOSE_RISE), 0, c)};
        }

        // How far through a move it is, from 0 to 1 (its share of the move's ticks), eased in and out.
        private static float eased(float share) {
            float t = Math.clamp(share, 0F, 1F);
            return t * t * (3 - 2 * t);
        }

        // Whether the arm wants its hatch's lid open: from when it has turned over the car until its pipe is drawn up and
        // it has swung back up.
        boolean lidOpen() {
            return dir >= 0 ? t >= ARM_YAW : t > ARM_YAW + ARM_LID;
        }

        void save(ValueOutput output) {
            output.putInt("t", t);
            output.putInt("dir", dir);
            output.putFloat("a", a);
            output.putFloat("b", b);
            output.putFloat("c", c);
            if (vehicle != null) {
                output.store("vehicle", UUIDUtil.CODEC, vehicle);
                output.putInt("port", port);
                output.store("bound_at", StockDefinition.VECTOR, boundAt);
            }
            output.putBoolean("finished", finished);
        }

        void load(ValueInput input) {
            t = Math.clamp(input.getIntOr("t", 0), 0, ticks());
            dir = Math.clamp(input.getIntOr("dir", 0), -1, 1);
            a = input.getFloatOr("a", 0);
            b = input.getFloatOr("b", 0);
            c = input.getFloatOr("c", 0);
            vehicle = input.read("vehicle", UUIDUtil.CODEC).orElse(null);
            port = input.getIntOr("port", 0);
            boundAt = input.read("bound_at", StockDefinition.VECTOR).orElse(Vec3d.ZERO);
            finished = input.getBooleanOr("finished", false);
            tBefore = t;
        }
    }

    private final TerminalBlockEntity home;
    private int k = 1;
    public final Header rackHeader = new Header(), unloadingHeader = new Header();
    public final Equipment arm = new Equipment(true), hose = new Equipment(false);
    private int command = NONE;
    private long commandUntil = Long.MIN_VALUE;

    TerminalSpot(TerminalBlockEntity home) {
        this.home = home;
    }

    public int k() {
        return k;
    }

    void setK(int k) {
        this.k = k;
    }

    // How long spot k of a rack is, in blocks. A DOT-111 is 21.625 blocks over its couplers' faces; spot k starts at
    // round(21.625 k - 0.1875) blocks from where spot 0 does, so spots of a rack are 21, 22, 22, 21, 22, 22, 21, 22...
    // blocks long, and stop every anchor within 7 px of where the middle of its car is when a train of them is stopped
    // with the first right. (A rack begins at spot 1, so a spot by itself is 22 blocks long.)
    public static int length(int k) {
        return (int) (start(k + 1) - start(k));
    }

    private static long start(int k) {
        return Math.round(21.625 * k - 0.1875);
    }

    // The equipment for a job: the arm loads, the hose unloads.
    public Equipment equipment(int job) {
        return job == LOAD ? arm : hose;
    }

    public Header header(boolean rack) {
        return rack ? rackHeader : unloadingHeader;
    }

    // A controller tells it what to do, for the next few ticks.
    public void command(int job, long now) {
        command = job;
        commandUntil = job == NONE ? Long.MIN_VALUE : now + COMMAND_TICKS;
    }

    // A controller starting over: no car has been finished yet.
    public void forgetFinished() {
        arm.finished = false;
        hose.finished = false;
    }

    // How full the car the equipment for a job holds is, 0 to 1; -1 when it holds none.
    public double progress(ServerLevel level, int job) {
        Equipment equipment = equipment(job);
        Vehicle vehicle = equipment.vehicle == null ? null : vehicle(level, equipment.vehicle);
        StockDefinition definition = vehicle == null ? null : vehicle.definition(level.registryAccess());
        StockDefinition.Store tank = definition == null ? null : definition.store(StockDefinition.Hold.TANK).orElse(null);
        return tank == null ? -1 : Math.clamp((double) vehicle.fluidAmount() / tank.capacity(), 0, 1);
    }

    // Each tick, on the server. Says whether anything a client draws has changed.
    boolean tick(ServerLevel level, TerminalLayout layout) {
        long now = level.getGameTime();
        int job = now <= commandUntil ? command : NONE;
        boolean changed = work(level, layout, arm, layout.rack() && job == LOAD, layout.rack());
        changed |= work(level, layout, hose, layout.unloading() && job == UNLOAD, layout.unloading());
        if (now % 5 == 0) {
            even(level, layout);
        }
        if ((now + home.getBlockPos().hashCode()) % PIPE_TICKS == 0) {
            pipes(level, layout);
        }
        return changed;
    }

    // A client's tick: the equipment moves on as the server last said it was going.
    void clientTick() {
        for (Equipment equipment : new Equipment[] {arm, hose}) {
            equipment.tBefore = equipment.t;
            equipment.t = Math.clamp(equipment.t + equipment.dir, 0, equipment.ticks());
        }
    }

    // A tick of one piece of equipment: wanted says whether it's told to work, there whether the spot has it at all.
    private boolean work(ServerLevel level, TerminalLayout layout, Equipment equipment, boolean wanted, boolean there) {
        int dirBefore = equipment.dir;
        UUID boundBefore = equipment.vehicle;
        Vehicle vehicle = equipment.vehicle == null ? null : vehicle(level, equipment.vehicle);
        StockDefinition definition = vehicle == null ? null : vehicle.definition(level.registryAccess());
        if (!there) {
            // Taken away: it's gone at once, and lets go of its car.
            shut(level, equipment, vehicle, definition);
            equipment.t = equipment.dir = 0;
            equipment.vehicle = null;
            return dirBefore != 0 || boundBefore != null;
        }
        // Holding a car: it lets go when it's no longer wanted, or the car has gone or moved.
        if (equipment.vehicle != null) {
            Vec3d port = vehicle == null || definition == null ? null : portAt(vehicle, definition, equipment.port);
            boolean holds = port != null && stopped(vehicle) && port.subtract(equipment.boundAt).length() <= SLIP;
            if ((!holds || !wanted) && (equipment.t > 0 || equipment.dir > 0)) {
                equipment.dir = -1;
            }
            if (!holds && equipment.t == 0) {
                equipment.vehicle = null;
            }
        }
        // Put away and told to work: it looks for a car.
        if (wanted && equipment.vehicle == null && equipment.t == 0) {
            bind(level, layout, equipment);
            if (equipment.vehicle != null) {
                vehicle = vehicle(level, equipment.vehicle);
                definition = vehicle == null ? null : vehicle.definition(level.registryAccess());
                level.playSound(null, home.getBlockPos(), SoundEvents.PISTON_EXTEND, SoundSource.BLOCKS, 0.4F, 0.6F);
            }
        }
        // At the port, still: fluid moves until the car is done.
        if (equipment.t == equipment.ticks() && equipment.dir == 0 && vehicle != null && definition != null) {
            StockTank tank = new StockTank(vehicle, definition, () -> Trains.get(level).setDirty());
            Header header = header(equipment.rack);
            if (equipment.rack) {
                move(header, tank, RATE);
            } else {
                move(tank, header, RATE);
            }
            StockDefinition.Store store = definition.store(StockDefinition.Hold.TANK).orElse(null);
            boolean done = store == null || (equipment.rack ? vehicle.fluidAmount() >= store.capacity() : vehicle.fluidAmount() <= 0);
            if (done) {
                equipment.finished = true;
                equipment.dir = -1;
            }
        }
        if (equipment.dir != 0) {
            equipment.t = Math.clamp(equipment.t + equipment.dir, 0, equipment.ticks());
            if (equipment.t == equipment.ticks() && equipment.dir > 0) {
                equipment.dir = 0;
            } else if (equipment.t == 0 && equipment.dir < 0) {
                equipment.dir = 0;
                shut(level, equipment, vehicle, definition);
                equipment.vehicle = null;
                level.playSound(null, home.getBlockPos(), SoundEvents.PISTON_CONTRACT, SoundSource.BLOCKS, 0.4F, 0.6F);
            }
            home.setChanged();
        }
        // The arm opens its hatch's lid on its way out, and shuts it on its way back.
        if (equipment.rack && equipment.vehicle != null && vehicle != null && definition != null && equipment.port < definition.ports().size()
                && definition.ports().get(equipment.port).lid().isPresent() && vehicle.lidOpen(equipment.port) != equipment.lidOpen()) {
            vehicle.setLidOpen(equipment.port, equipment.lidOpen());
            if (vehicle.lidOpen(equipment.port)) {
                Vec3d at = portAt(vehicle, definition, equipment.port);
                level.playSound(null, at.x(), at.y(), at.z(), SoundEvents.IRON_TRAPDOOR_OPEN, SoundSource.BLOCKS, 0.6F, 0.8F);
            }
        }
        return equipment.dir != dirBefore || !java.util.Objects.equals(equipment.vehicle, boundBefore);
    }

    // Lets go of a car: its lid shut.
    private static void shut(ServerLevel level, Equipment equipment, @Nullable Vehicle vehicle, @Nullable StockDefinition definition) {
        if (vehicle != null && definition != null && equipment.port < definition.ports().size() && vehicle.lidOpen(equipment.port)) {
            vehicle.setLidOpen(equipment.port, false);
            Vec3d at = portAt(vehicle, definition, equipment.port);
            level.playSound(null, at.x(), at.y(), at.z(), SoundEvents.IRON_TRAPDOOR_CLOSE, SoundSource.BLOCKS, 0.6F, 0.8F);
        }
    }

    // Looks for a car for the equipment: one stood still, with a port of its kind in reach and a tank that wants what it
    // does. The nearest the anchor along the track is taken, and the equipment starts out to it.
    private void bind(ServerLevel level, TerminalLayout layout, Equipment equipment) {
        StockDefinition.PortKind kind = equipment.rack ? StockDefinition.PortKind.TOP_HATCH : StockDefinition.PortKind.BOTTOM_OUTLET;
        Header header = header(equipment.rack);
        double best = Double.POSITIVE_INFINITY;
        for (Train train : Trains.get(level).trains()) {
            if (Math.abs(train.speed()) > STOPPED) {
                continue;
            }
            for (Vehicle vehicle : train.vehicles()) {
                StockDefinition definition = vehicle.definition(level.registryAccess());
                StockDefinition.Store store = definition == null ? null : definition.tank().orElse(null);
                if (store == null) {
                    continue;
                }
                for (int port = 0; port < store.ports().size(); port++) {
                    if (store.ports().get(port).kind() != kind) {
                        continue;
                    }
                    Vec3d world = portAt(vehicle, definition, port);
                    double[] at = inFrame(layout, world);
                    float[] pose = equipment.rack ? armTo(at) : hoseTo(at);
                    if (pose == null || Math.abs(at[2]) >= best || !wants(equipment.rack, vehicle, definition, store, header)) {
                        continue;
                    }
                    best = Math.abs(at[2]);
                    equipment.vehicle = vehicle.id();
                    equipment.port = port;
                    equipment.boundAt = world;
                    equipment.a = pose[0];
                    equipment.b = pose[1];
                    equipment.c = pose[2];
                }
            }
        }
        if (equipment.vehicle != null) {
            equipment.dir = 1;
            equipment.finished = false;
        }
    }

    // Whether a car's tank wants what the equipment does: to be filled with what the rack has (anything, while the rack
    // is empty), or emptied of what the line can take.
    private static boolean wants(boolean rack, Vehicle vehicle, StockDefinition definition, StockDefinition.Store store, Header header) {
        FluidStack held = header.fluid();
        if (rack) {
            return vehicle.fluidAmount() < store.capacity() && (held.isEmpty() || definition.holds(held.getFluid())
                    && (vehicle.fluidAmount() <= 0 || vehicle.fluid() == held.getFluid()));
        }
        return vehicle.fluidAmount() > 0 && (held.isEmpty() || held.getFluid() == vehicle.fluid());
    }

    // The arm's pose to a hatch whose rim's middle is at (x, y, z) in the spot's frame (px), which stands its pipe's end
    // just inside the rim; or null when it's out of the arm's reach.
    public static float @Nullable [] armTo(double[] at) {
        double x = at[0], y = at[1], z = at[2];
        double out = Math.hypot(ARM_X - x, z);
        if (Math.abs(x) > ACROSS || Math.abs(z) > ARM_REACH || y < ARM_LOW || y > ARM_HIGH || out > ARM_BOOM) {
            return null;
        }
        double pitch = Math.acos(out / ARM_BOOM);
        double slide = ARM_PIN + ARM_BOOM * Math.sin(pitch) - ARM_PIPE - (y - ARM_INSIDE);
        if (slide < 0 || slide > ARM_SLIDE_MAX) {
            return null;
        }
        return new float[] {(float) Math.toDegrees(Math.atan2(z, ARM_X - x)), (float) Math.toDegrees(pitch), (float) slide};
    }

    // The hose's pose to an outlet whose cap's face is at (x, y, z), or null when it's out of the hose's reach.
    public static float @Nullable [] hoseTo(double[] at) {
        double x = at[0], y = at[1], z = at[2];
        double reach = Math.hypot(HOSE_X - x, z) - HOSE_LENGTH, rise = y - HOSE_COUPLING;
        if (Math.abs(x) > ACROSS || Math.abs(z) > HOSE_ALONG || reach < -0.5 || reach > HOSE_REACH_MAX + 0.5 || rise < -0.5 || rise > HOSE_RISE_MAX + 0.5) {
            return null;
        }
        return new float[] {(float) Math.toDegrees(Math.atan2(z, HOSE_X - x)), (float) Math.clamp(reach, 0, HOSE_REACH_MAX), (float) Math.clamp(rise, 0, HOSE_RISE_MAX)};
    }

    // Where a point in the world is in the spot's frame, in px.
    double[] inFrame(TerminalLayout layout, Vec3d world) {
        double[] origin = layout.fromSpotBlock(0, 0, 0);
        BlockPos pos = home.getBlockPos();
        double dx = world.x() - pos.getX() - origin[0], dy = world.y() - pos.getY() - origin[1], dz = world.z() - pos.getZ() - origin[2];
        Direction out = layout.out(), along = layout.along();
        return new double[] {(dx * out.getStepX() + dz * out.getStepZ()) * 16, dy * 16, (dx * along.getStepX() + dz * along.getStepZ()) * 16};
    }

    // Where one of a vehicle's ports is in the world.
    static Vec3d portAt(Vehicle vehicle, StockDefinition definition, int port) {
        Vec3d at = definition.ports().get(port).at().scale(StockDefinition.PX);
        return vehicle.pose().origin().add(StockFrame.of(vehicle.pose().forward()).point(at.x(), at.y(), at.z()));
    }

    private static boolean stopped(Vehicle vehicle) {
        return vehicle.train() != null && Math.abs(vehicle.train().speed()) <= STOPPED;
    }

    // A vehicle by its id, or null when there's none.
    static @Nullable Vehicle vehicle(ServerLevel level, UUID id) {
        for (Train train : Trains.get(level).trains()) {
            for (Vehicle vehicle : train.vehicles()) {
                if (vehicle.id().equals(id)) {
                    return vehicle;
                }
            }
        }
        return null;
    }

    // Moves up to so many mB from one store to another; says how many.
    static int move(ResourceHandler<FluidResource> from, ResourceHandler<FluidResource> to, int amount) {
        if (amount <= 0) {
            return 0;
        }
        try (Transaction transaction = Transaction.openRoot()) {
            int moved = ResourceHandlerUtil.move(from, to, resource -> true, amount, transaction);
            transaction.commit();
            return moved;
        }
    }

    // What's in its headers evens out with the next spot's, behind it, where that one has the same kind of header.
    private void even(ServerLevel level, TerminalLayout layout) {
        BlockPos next = home.getBlockPos().relative(layout.along(), layout.length());
        TerminalSpot behind = level.isLoaded(next) && level.getBlockEntity(next) instanceof TerminalBlockEntity entity ? entity.spot() : null;
        if (behind == null) {
            return;
        }
        TerminalLayout theirs = behind.home.layout();
        if (theirs.out() != layout.out()) {
            return;
        }
        if (layout.rack() && theirs.rack()) {
            even(rackHeader, behind.rackHeader);
        }
        if (layout.unloading() && theirs.unloading()) {
            even(unloadingHeader, behind.unloadingHeader);
        }
    }

    private static void even(Header a, Header b) {
        FluidStack in = a.fluid(), other = b.fluid();
        if (!in.isEmpty() && !other.isEmpty() && in.getFluid() != other.getFluid()) {
            return;
        }
        int half = (in.getAmount() - other.getAmount()) / 2;
        if (half > 0) {
            move(a, b, half);
        } else if (half < 0) {
            move(b, a, -half);
        }
    }

    // The line empties into whatever beside its header takes fluid, and the rack fills from whatever beside its header
    // has some (but not from or into the terminal itself).
    private void pipes(ServerLevel level, TerminalLayout layout) {
        if (layout.unloading() && !unloadingHeader.fluid().isEmpty()) {
            beside(level, layout, TerminalLayout.UNLOADING_HEADER, unloadingHeader, true);
        }
        if (layout.rack() && room(rackHeader)) {
            beside(level, layout, TerminalLayout.RACK_HEADER, rackHeader, false);
        }
    }

    private static boolean room(Header header) {
        return header.fluid().getAmount() < CAPACITY;
    }

    private void beside(ServerLevel level, TerminalLayout layout, int up, Header header, boolean out) {
        BlockPos spot = home.getBlockPos();
        for (int along = -TerminalLayout.FRONT; along < layout.length() - TerminalLayout.FRONT; along++) {
            BlockPos cell = spot.relative(layout.along(), along).above(up);
            for (Direction side : Direction.values()) {
                BlockPos by = cell.relative(side);
                if (!level.isLoaded(by)) {
                    continue;
                }
                BlockState state = level.getBlockState(by);
                if (state.isAir() || state.getBlock() instanceof TerminalBlock) {
                    continue;
                }
                ResourceHandler<FluidResource> handler = level.getCapability(Capabilities.Fluid.BLOCK, by, side.getOpposite());
                if (handler != null) {
                    int moved = out ? move(header, handler, PIPE_RATE) : move(handler, header, PIPE_RATE);
                    if (moved > 0 && (out ? header.fluid().isEmpty() : !room(header))) {
                        return;
                    }
                }
            }
        }
    }

    // Its equipment lets go of whatever it holds, at once: the spot, or that part of it, is being taken away.
    void letGo(Level level, boolean rack) {
        Equipment equipment = rack ? arm : hose;
        if (level instanceof ServerLevel server && equipment.vehicle != null) {
            Vehicle vehicle = vehicle(server, equipment.vehicle);
            shut(server, equipment, vehicle, vehicle == null ? null : vehicle.definition(server.registryAccess()));
        }
        equipment.vehicle = null;
        equipment.t = equipment.dir = 0;
    }

    void save(ValueOutput output) {
        output.putInt("k", k);
        rackHeader.serialize(output.child("rack_header"));
        unloadingHeader.serialize(output.child("unloading_header"));
        arm.save(output.child("arm"));
        hose.save(output.child("hose"));
    }

    void load(ValueInput input) {
        k = input.getIntOr("k", 1);
        input.child("rack_header").ifPresent(rackHeader::deserialize);
        input.child("unloading_header").ifPresent(unloadingHeader::deserialize);
        input.child("arm").ifPresent(arm::load);
        input.child("hose").ifPresent(hose::load);
    }

    // What a client is told: where its equipment is and where it's going.
    void saveForClient(ValueOutput output) {
        output.putInt("k", k);
        arm.save(output.child("arm"));
        hose.save(output.child("hose"));
    }
}
