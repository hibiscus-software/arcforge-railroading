/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.zagdrath.arcforge.railroading.registry.ModBlocks;
import net.zagdrath.arcforge.railroading.registry.ModItems;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit.Invalid;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit.Reason;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// Building track from a selected start node end to a target: a straight run of track blocks, or a curve with the
// straight blocks it needs. plan() works out what would be built and whether it's allowed; it only reads the level, so
// the client's ghost uses it too. build() makes a plan real on the server, all at once.
public final class TrackPlacement {
    // How often the obstruction check samples the centre line, in blocks.
    private static final double OBSTRUCTION_STEP = 0.25;
    // How far past maxLength from the player the start and target may be.
    private static final double REACH_MARGIN = 8;

    private TrackPlacement() {}

    // A track block to place, or where there's track already, the line to lay across it (making a crossing).
    public record NewBlock(BlockPos pos, TrackShape shape) {}

    public sealed interface Plan permits Build, Refused {}

    // What a valid placement builds: the new track blocks (each costs one track), and for a curve the connection
    // (which costs its own cost). items is the total track. paving is what's laid under it, if anything.
    public record Build(CurveFit.Result fit, List<NewBlock> blocks, @Nullable TrackConnection connection, int items,
            TrackPaving.@Nullable Paving paving) implements Plan {}

    // Why a placement isn't allowed, for an obstruction the block in the way, and the curve that was refused when one
    // was fitted (the ghost shows it in red).
    public record Refused(Invalid invalid, @Nullable BlockPos at, CurveFit.@Nullable Curve curve) implements Plan {
        Refused(Reason reason) {
            this(new Invalid(reason), null, null);
        }

        Refused(Invalid invalid, @Nullable BlockPos at) {
            this(invalid, at, invalid.attempt());
        }
    }

    // Plans track from the start node, leaving it along startDir, to target, arriving there travelling targetDir, with
    // a curve of the given size. target is either an existing track node (whose shape must run along targetDir) or where
    // a new one would go.
    public static Plan plan(LevelReader level, BlockPos start, Dir8 startDir, BlockPos target, Dir8 targetDir, CurveFit.Size size,
            CurveFit.Limits limits, double blocksPerTrack) {
        return plan(level, start, startDir, target, targetDir, size, limits, blocksPerTrack, null);
    }

    // The same, paving with the given block (TrackPaving), or none when it's null.
    public static Plan plan(LevelReader level, BlockPos start, Dir8 startDir, BlockPos target, Dir8 targetDir, CurveFit.Size size,
            CurveFit.Limits limits, double blocksPerTrack, @Nullable BlockState paving) {
        TrackShape startShape = TrackNodes.shapeAt(level, start);
        if (startShape == null || startShape != TrackShape.of(startDir)) {
            return new Refused(Reason.NO_START);
        }
        if (TrackNodes.isCrossing(level, start)) {
            return new Refused(new Invalid(Reason.CROSSING), start);
        }
        if (target.equals(start)) {
            return new Refused(Reason.BEHIND);
        }
        TrackShape targetShape = TrackNodes.shapeAt(level, target);
        boolean newTarget = targetShape == null;
        if (newTarget) {
            if (!canPlace(level, target, paving)) {
                return new Refused(new Invalid(Reason.OBSTRUCTED), target);
            }
        } else if (!TrackNodes.runsAlong(level, target, TrackShape.of(targetDir))) {
            return new Refused(Reason.MISS);
        }

        CurveFit.Result fit = CurveFit.fit(TrackNodes.anchor(start), startDir.unit(), TrackNodes.halfStep(startDir), TrackNodes.anchor(target),
                targetDir.unit(), TrackNodes.halfStep(targetDir), limits, size);
        return switch (fit) {
            case Invalid invalid -> new Refused(invalid, null);
            case CurveFit.Straight straight -> planStraight(level, start, startDir, target, straight, paving);
            case CurveFit.Curve curve -> planCurve(level, start, startDir, target, targetDir, newTarget, curve, blocksPerTrack, paving);
        };
    }

    // A straight run: a track block on every step from the start to the target, keeping the track already there.
    private static Plan planStraight(LevelReader level, BlockPos start, Dir8 dir, BlockPos target, CurveFit.Straight straight,
            @Nullable BlockState paving) {
        int steps = (int) Math.round(straight.length() / dir.stepLength());
        if (!TrackNodes.step(start, dir, steps).equals(target)) {
            return new Refused(Reason.MISS);
        }
        List<NewBlock> blocks = new ArrayList<>();
        Refused refused = addRun(level, start, dir, 1, steps, blocks, paving);
        return refused != null ? refused : new Build(straight, blocks, null, blocks.size(), paving(level, blocks, null, paving));
    }

    private static Plan planCurve(LevelReader level, BlockPos start, Dir8 startDir, BlockPos target, Dir8 targetDir, boolean newTarget,
            CurveFit.Curve curve, double blocksPerTrack, @Nullable BlockState paving) {
        List<NewBlock> blocks = new ArrayList<>();
        if (newTarget) {
            blocks.add(new NewBlock(target, TrackShape.of(targetDir)));
        }
        // The extension: straight blocks out of the start and into the target; the last of each is the curve's node.
        BlockPos a = start, b = target;
        CurveFit.Extension extension = curve.extension();
        if (extension != null) {
            Refused refused = addRun(level, start, startDir, 1, extension.start(), blocks, paving);
            if (refused == null) {
                refused = addRun(level, target, targetDir.opposite(), 1, extension.end(), blocks, paving);
            }
            if (refused != null) {
                return new Refused(refused.invalid(), refused.at(), curve);
            }
            a = TrackNodes.step(start, startDir, extension.start());
            b = TrackNodes.step(target, targetDir, -extension.end());
        }
        // A crossing can't hold a curve, nor can track that this build lays a line across.
        for (BlockPos end : new BlockPos[] {a, b}) {
            if (TrackNodes.isCrossing(level, end) || TrackNodes.shapeAt(level, end) != null && containsPos(blocks, end)) {
                return new Refused(new Invalid(Reason.CROSSING), end, curve);
            }
        }
        // The fit moves the extended end along its direction by whole block steps, so the curve's ends are the edges of
        // the nodes' blocks.
        if (curve.bezier().p0().distanceTo(TrackNodes.edge(a, startDir)) > 1e-6
                || curve.bezier().p3().distanceTo(TrackNodes.edge(b, targetDir.opposite())) > 1e-6) {
            return new Refused(new Invalid(Reason.MISS), null, curve);
        }
        BlockPos obstruction = obstruction(level, curve, Set.of(a, b));
        if (obstruction != null) {
            return new Refused(new Invalid(Reason.OBSTRUCTED), obstruction, curve);
        }
        int cost = (int) Math.ceil(curve.path().length() / blocksPerTrack - 1e-9);
        TrackConnection connection = new TrackConnection(a, startDir, b, targetDir, curve.bezier(), cost);
        // An end can take more curves (a junction), but not the same curve twice.
        if (TrackNodes.nodeAt(level, a) instanceof TrackBlockEntity node && node.has(connection)) {
            return new Refused(new Invalid(Reason.CONNECTED), null, curve);
        }
        return new Build(curve, blocks, connection, cost + blocks.size(), paving(level, blocks, curve, paving));
    }

    // Adds track blocks along dir from steps first to last out of from: a step that already has track along dir is
    // kept, and track running another way is crossed (a NewBlock there lays the line across it) if it can be; any other
    // step must be free to place track on. Returns why not when one isn't.
    private static @Nullable Refused addRun(LevelReader level, BlockPos from, Dir8 dir, int first, int last, List<NewBlock> blocks,
            @Nullable BlockState paving) {
        TrackShape shape = TrackShape.of(dir);
        for (int k = first; k <= last; k++) {
            BlockPos pos = TrackNodes.step(from, dir, k);
            if (TrackNodes.runsAlong(level, pos, shape) || containsPos(blocks, pos)) {
                continue;
            }
            boolean track = TrackNodes.shapeAt(level, pos) != null;
            if (track ? !canCross(level, pos) : !canPlace(level, pos, paving)) {
                return new Refused(new Invalid(Reason.OBSTRUCTED), pos);
            }
            blocks.add(new NewBlock(pos, shape));
        }
        return null;
    }

    // Whether a line can be laid across the track at pos: it isn't a crossing already, and has no curves.
    private static boolean canCross(LevelReader level, BlockPos pos) {
        TrackBlockEntity node = TrackNodes.nodeAt(level, pos);
        return !TrackNodes.isCrossing(level, pos) && (node == null || !node.hasConnections());
    }

    // The first block in the curve's way: sampling its centre line, the block at each point and the one above must
    // be replaceable (air, plants, snow), one of the curve's own nodes, or track: a curve may branch off a line or
    // cross one.
    public static @Nullable BlockPos obstruction(LevelReader level, CurveFit.Curve curve, Set<BlockPos> nodes) {
        double length = curve.path().length();
        Set<BlockPos> checked = new HashSet<>();
        for (double s = 0; ; s = Math.min(length, s + OBSTRUCTION_STEP)) {
            Vec3d p = curve.path().positionAt(s);
            BlockPos pos = BlockPos.containing(p.x(), p.y(), p.z());
            for (BlockPos q : new BlockPos[] {pos, pos.above()}) {
                if (checked.add(q) && !nodes.contains(q) && !isPassable(level.getBlockState(q))) {
                    return q;
                }
            }
            if (s >= length) {
                return null;
            }
        }
    }

    private static boolean isPassable(BlockState state) {
        return state.canBeReplaced() || state.is(ModBlocks.TRACK.get());
    }

    // Whether a new track block could go at pos: the block there is replaceable and the one below is sturdy, or free for
    // the paving to fill.
    public static boolean canPlace(LevelReader level, BlockPos pos, @Nullable BlockState paving) {
        return level.getBlockState(pos).canBeReplaced()
                && (ModBlocks.TRACK.get().defaultBlockState().canSurvive(level, pos) || paving != null && TrackPaving.canPaveUnder(level, pos));
    }

    // What a build paves, or null when it isn't paving or there's nowhere free to.
    private static TrackPaving.@Nullable Paving paving(LevelReader level, List<NewBlock> blocks, CurveFit.@Nullable Curve curve,
            @Nullable BlockState paving) {
        if (paving == null) {
            return null;
        }
        Set<BlockPos> track = new HashSet<>();
        blocks.forEach(block -> track.add(block.pos()));
        List<BlockPos> positions = TrackPaving.footprint(level, blocks, curve, track);
        return positions.isEmpty() ? null : new TrackPaving.Paving(paving, positions);
    }

    private static boolean containsPos(List<NewBlock> blocks, BlockPos pos) {
        return blocks.stream().anyMatch(block -> block.pos().equals(pos));
    }

    // A player asks to build (PlaceTrackPayload). The server plans again from its own state, checks the player may
    // build there and can pay, then builds; a refusal goes to their action bar and changes nothing.
    public static Plan place(ServerPlayer player, BlockPos start, Dir8 startDir, BlockPos target, Dir8 targetDir, CurveFit.Size size) {
        ServerLevel level = player.level();
        CurveFit.Limits limits = TrackSettings.limits();
        Plan plan;
        double reach = limits.maxLength() + REACH_MARGIN;
        if (!level.isLoaded(start) || !level.isLoaded(target)) {
            plan = new Refused(Reason.NO_START);
        } else if (!player.mayBuild() || !level.mayInteract(player, start) || !level.mayInteract(player, target)) {
            plan = new Refused(Reason.NOT_ALLOWED);
        } else if (player.position().distanceTo(TrackNodes.toVec3(TrackNodes.anchor(start))) > reach
                || player.position().distanceTo(TrackNodes.toVec3(TrackNodes.anchor(target))) > reach) {
            plan = new Refused(new Invalid(Reason.TOO_LONG, TrackNodes.anchor(start).distanceTo(TrackNodes.anchor(target)), limits.maxLength()), null);
        } else {
            plan = plan(level, start, startDir, target, targetDir, size, limits, TrackSettings.blocksPerTrack(),
                    TrackPaving.from(player.getOffhandItem()));
            if (plan instanceof Build build) {
                plan = build(level, player, build);
            }
        }
        if (plan instanceof Refused refused) {
            player.sendOverlayMessage(TrackMessages.refused(refused));
        }
        return plan;
    }

    // Builds a plan: takes the items (a player in creative mode pays nothing; a null payer is the game itself),
    // places the new blocks and writes the connection into both nodes. Refuses, changing nothing, when the payer is
    // short of track.
    public static Plan build(ServerLevel level, @Nullable Player payer, Build build) {
        boolean pays = payer != null && !payer.isCreative();
        Refused unpaid = payer == null ? null : payment(payer, build);
        if (unpaid != null) {
            return unpaid;
        }
        // The paving first, so new track has its floor.
        TrackPaving.Paving paving = build.paving();
        if (paving != null) {
            for (BlockPos pos : paving.positions()) {
                level.setBlock(pos, paving.state(), Block.UPDATE_ALL);
            }
        }
        Block track = ModBlocks.TRACK.get();
        for (NewBlock block : build.blocks()) {
            BlockState existing = level.getBlockState(block.pos());
            BlockState state = existing.is(track) ? existing.setValue(TrackBlock.CROSS, TrackCross.of(block.shape()))
                    : ModBlocks.TRACK.get().stateFor(level, block.pos(), block.shape());
            level.setBlock(block.pos(), state, Block.UPDATE_ALL);
        }
        TrackConnection connection = build.connection();
        if (connection != null) {
            connect(level, connection.a(), connection);
            connect(level, connection.b(), connection);
        }
        if (pays) {
            takeTrack(payer.getInventory(), build.items());
            if (paving != null) {
                TrackPaving.take(payer.getInventory(), paving.item(), paving.positions().size());
            }
        }
        playSounds(level, build, track);
        return build;
    }

    // Why the player can't pay for a build (not enough track, or not enough of the paving block), or null when they can
    // (always in creative mode).
    public static @Nullable Refused payment(Player payer, Build build) {
        if (payer.isCreative()) {
            return null;
        }
        CurveFit.Curve curve = build.fit() instanceof CurveFit.Curve c ? c : null;
        if (countTrack(payer.getInventory()) < build.items()) {
            return new Refused(new Invalid(Reason.ITEMS, build.items(), 0), null, curve);
        }
        TrackPaving.Paving paving = build.paving();
        if (paving != null && TrackPaving.count(payer.getInventory(), paving.item()) < paving.positions().size()) {
            return new Refused(new Invalid(Reason.PAVING, paving.positions().size(), 0), null, curve);
        }
        return null;
    }

    private static void connect(ServerLevel level, BlockPos pos, TrackConnection connection) {
        TrackBlockEntity node = TrackNodes.nodeAt(level, pos);
        if (node != null && node.endOf(connection) != null) {
            node.addConnection(connection);
        }
    }

    // The placing sound along what was built: every few blocks of a curve, or at each end of a straight run.
    private static void playSounds(Level level, Build build, Block track) {
        var sound = track.defaultBlockState().getSoundType();
        List<Vec3d> points = new ArrayList<>();
        if (build.connection() != null) {
            double length = build.connection().length();
            int count = Math.max(2, (int) Math.ceil(length / 6) + 1);
            for (int i = 0; i < count; i++) {
                points.add(build.connection().positionAt(length * i / (count - 1)));
            }
        }
        build.blocks().forEach(block -> points.add(TrackNodes.anchor(block.pos())));
        for (Vec3d p : points.subList(0, Math.min(points.size(), 12))) {
            level.playSound(null, p.x(), p.y(), p.z(), sound.getPlaceSound(), SoundSource.BLOCKS, (sound.getVolume() + 1) / 2, sound.getPitch() * 0.8F);
        }
    }

    public static int countTrack(Inventory inventory) {
        int count = 0;
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack stack = inventory.getItem(i);
            if (stack.is(ModItems.TRACK.get())) {
                count += stack.getCount();
            }
        }
        return count;
    }

    private static void takeTrack(Inventory inventory, int count) {
        for (int i = 0; i < inventory.getContainerSize() && count > 0; i++) {
            ItemStack stack = inventory.getItem(i);
            if (stack.is(ModItems.TRACK.get())) {
                int taken = Math.min(count, stack.getCount());
                stack.shrink(taken);
                count -= taken;
            }
        }
        inventory.setChanged();
    }
}
