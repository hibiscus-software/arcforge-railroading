/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.terminal;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.registry.ModBlocks;

// Putting up the liquid terminal's spots and taking them down. A spot is put up whole, from one item (TerminalItem)
// used on the track where the middle of its car is to stand, on the side of the track the player is on:
// - inside a spot of the other kind there already (a rack where there's an unloading line, or the other way round),
//   it's added to that spot, which then both fills and empties;
// - near the end of a rack of its own kind (up to a spot's length past it), it's the next spot of that rack, joined on
//   at its end, as long as spot k is;
// - anywhere else it's a rack of one, spot 1 (22 blocks long), with its middle where it was put.
// Its blocks go where its pieces are solid (TerminalLayout), and it isn't put up while anything but air (or what's
// replaced as easily: grass, snow) is in the way of any of them. Each rack's ends are closed (stairs at the front, end
// caps at the rear) where no spot of its kind goes on: putting a spot up or taking one down opens and closes its
// neighbours' ends to suit.
public final class TerminalPlacement {
    public static final String PREFIX = "message." + ArcforgeRailroading.MODID + ".terminal.";
    // How far past a rack's end a spot can be put up and join it, in blocks; and how far off along the track spots are
    // looked for.
    private static final int JOIN = 22, LOOK = 96;

    private TerminalPlacement() {}

    // A spot on a line of track, as found: its spot block, what it's made of, its number, and where its anchor is along
    // the track from where the looking started, in blocks.
    private record Known(BlockPos spot, TerminalLayout layout, int k, int at) {
        int front() {
            return at - TerminalLayout.FRONT;
        }

        int rear() {
            return front() + layout.length();
        }

        boolean has(boolean rack) {
            return rack ? layout.rack() : layout.unloading();
        }
    }

    // What a spot is to be: made as layout says (null for gone), and its number.
    private record Plan(@Nullable TerminalLayout layout, int k) {}

    // The spots on the same side of a line of track as a spot whose anchor block is anchor would be, out the way out
    // says: their anchors are along the track from anchor's.
    private static List<Known> line(ServerLevel level, BlockPos anchor, Direction out) {
        Direction along = out.getClockWise();
        BlockPos spotHere = anchor.relative(out, TerminalLayout.SPOT_OUT);
        List<Known> line = new ArrayList<>();
        for (BlockPos spot : TerminalSpots.get(level).near(spotHere, LOOK)) {
            BlockPos off = spot.subtract(spotHere);
            if (off.getY() != 0 || off.getX() * out.getStepX() + off.getZ() * out.getStepZ() != 0) {
                continue;
            }
            if (level.getBlockEntity(spot) instanceof TerminalBlockEntity entity && entity.spot() != null && entity.layout().out() == out) {
                line.add(new Known(spot, entity.layout(), entity.spot().k(), off.getX() * along.getStepX() + off.getZ() * along.getStepZ()));
            }
        }
        return line;
    }

    // Puts up a spot of a rack (rack) or of an unloading line, as told above, with its anchor block at or near track and
    // out the way out says. Says why not, or null when it's up.
    public static @Nullable Component place(ServerLevel level, BlockPos track, Direction out, boolean rack) {
        Direction along = out.getClockWise();
        List<Known> line = line(level, track, out);
        Known target = null;
        int k = 1, at = 0;
        for (Known known : line) {
            if (known.front() <= 0 && 0 < known.rear()) {
                if (known.has(rack)) {
                    return Component.translatable(PREFIX + "already");
                }
                target = known;
            }
        }
        if (target == null) {
            // Joined on behind the rack ahead, or in front of the one behind, whichever end is nearer.
            double best = Double.POSITIVE_INFINITY;
            for (Known known : line) {
                if (!known.has(rack)) {
                    continue;
                }
                if (known.rear() <= 0 && known.rear() > -JOIN) {
                    int joined = known.k() + 1, length = TerminalSpot.length(joined);
                    double off = Math.abs(known.rear() + length / 2.0);
                    if (off < best) {
                        best = off;
                        k = joined;
                        at = known.rear() + TerminalLayout.FRONT;
                    }
                }
                if (known.front() > 0 && known.front() <= JOIN) {
                    int joined = known.k() - 1, length = TerminalSpot.length(joined);
                    double off = Math.abs(known.front() - length / 2.0);
                    if (off < best) {
                        best = off;
                        k = joined;
                        at = known.front() - length + TerminalLayout.FRONT;
                    }
                }
            }
            int front = at - TerminalLayout.FRONT, rear = front + TerminalSpot.length(k);
            for (Known known : line) {
                boolean overlaps = known.front() < rear && front < known.rear();
                if (overlaps && known.at() == at && known.layout().length() == TerminalSpot.length(k) && !known.has(rack)) {
                    target = known;
                } else if (overlaps) {
                    return Component.translatable(PREFIX + (known.has(rack) ? "occupied" : "misaligned"));
                }
            }
        }
        List<Known> after = new ArrayList<>(line);
        Known placed;
        if (target != null) {
            after.remove(target);
            TerminalLayout was = target.layout();
            placed = new Known(target.spot(), new TerminalLayout(out, was.length(), was.rack() || rack, was.unloading() || !rack, false, false, false, false),
                    target.k(), target.at());
        } else {
            placed = new Known(track.relative(along, at).relative(out, TerminalLayout.SPOT_OUT),
                    new TerminalLayout(out, TerminalSpot.length(k), rack, !rack, false, false, false, false), k, at);
        }
        after.add(placed);
        Map<BlockPos, Plan> plans = ends(line, after);
        plans.put(placed.spot(), new Plan(closed(placed, after), placed.k()));
        BlockPos blocked = apply(level, plans, placed.spot());
        return blocked == null ? null : Component.translatable(PREFIX + "blocked", blocked.getX() + ", " + blocked.getY() + ", " + blocked.getZ());
    }

    // Takes down the rack (rack) or the unloading line of the spot whose spot block is at spot. Says whether there was
    // one to take down.
    public static boolean remove(ServerLevel level, BlockPos spot, boolean rack) {
        if (!(level.getBlockEntity(spot) instanceof TerminalBlockEntity entity) || entity.spot() == null) {
            return false;
        }
        TerminalLayout was = entity.layout();
        if (rack ? !was.rack() : !was.unloading()) {
            return false;
        }
        entity.spot().letGo(level, rack);
        BlockPos anchor = spot.relative(was.out(), -TerminalLayout.SPOT_OUT);
        List<Known> line = line(level, anchor, was.out());
        List<Known> after = new ArrayList<>();
        for (Known known : line) {
            if (!known.spot().equals(spot)) {
                after.add(known);
            }
        }
        boolean left = rack ? was.unloading() : was.rack();
        Known kept = null;
        if (left) {
            kept = new Known(spot, new TerminalLayout(was.out(), was.length(), !rack && was.rack(), rack && was.unloading(), false, false, false, false),
                    entity.spot().k(), 0);
            after.add(kept);
        }
        Map<BlockPos, Plan> plans = ends(line, after);
        plans.put(spot, kept == null ? new Plan(null, 0) : new Plan(closed(kept, after), kept.k()));
        apply(level, plans, null);
        return true;
    }

    // A spot made with its ends closed where no spot of the same kind goes on from them.
    private static TerminalLayout closed(Known spot, List<Known> line) {
        TerminalLayout made = spot.layout();
        boolean rackFront = made.rack(), rackRear = made.rack(), unloadingFront = made.unloading(), unloadingRear = made.unloading();
        for (Known other : line) {
            if (other.spot().equals(spot.spot())) {
                continue;
            }
            boolean ahead = other.rear() == spot.front(), behind = other.front() == spot.rear();
            if (other.layout().rack()) {
                rackFront &= !ahead;
                rackRear &= !behind;
            }
            if (other.layout().unloading()) {
                unloadingFront &= !ahead;
                unloadingRear &= !behind;
            }
        }
        return new TerminalLayout(made.out(), made.length(), made.rack(), made.unloading(), rackFront, rackRear, unloadingFront, unloadingRear);
    }

    // The spots whose ends change when the line goes from before to after.
    private static Map<BlockPos, Plan> ends(List<Known> before, List<Known> after) {
        Map<BlockPos, Plan> plans = new LinkedHashMap<>();
        for (Known known : before) {
            if (after.stream().anyMatch(other -> other.spot().equals(known.spot()))) {
                TerminalLayout now = closed(known, after);
                if (!now.equals(known.layout())) {
                    plans.put(known.spot(), new Plan(now, known.k()));
                }
            }
        }
        return plans;
    }

    // Makes the spots as planned: blocks that none of them has any more go, and each has its blocks. Where strict is
    // the spot being put up, nothing is done unless all its new blocks have room, and the first that hasn't is said;
    // otherwise a block without room is left out.
    private static @Nullable BlockPos apply(ServerLevel level, Map<BlockPos, Plan> plans, @Nullable BlockPos strict) {
        Set<BlockPos> had = new HashSet<>(), wanted = new HashSet<>();
        for (Map.Entry<BlockPos, Plan> entry : plans.entrySet()) {
            BlockPos spot = entry.getKey();
            if (level.getBlockEntity(spot) instanceof TerminalBlockEntity entity && entity.spot() != null) {
                entity.layout().cells().keySet().forEach(cell -> had.add(spot.offset(cell)));
            }
            Plan plan = entry.getValue();
            if (plan.layout() != null) {
                plan.layout().cells().keySet().forEach(cell -> wanted.add(spot.offset(cell)));
            }
        }
        if (strict != null) {
            Plan plan = plans.get(strict);
            for (BlockPos cell : plan.layout().cells().keySet()) {
                BlockPos pos = strict.offset(cell);
                if (!had.contains(pos) && !room(level, pos)) {
                    return pos;
                }
            }
        }
        for (BlockPos pos : had) {
            if (!wanted.contains(pos) && level.getBlockState(pos).getBlock() instanceof TerminalBlock) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            }
        }
        for (Map.Entry<BlockPos, Plan> entry : plans.entrySet()) {
            BlockPos spot = entry.getKey();
            Plan plan = entry.getValue();
            if (plan.layout() == null) {
                TerminalSpots.get(level).remove(spot);
                continue;
            }
            for (BlockPos cell : plan.layout().cells().keySet()) {
                BlockPos pos = spot.offset(cell);
                boolean isSpot = cell.equals(BlockPos.ZERO);
                BlockState state = level.getBlockState(pos);
                boolean ours = state.getBlock() instanceof TerminalBlock && state.getValue(TerminalBlock.SPOT) == isSpot && had.contains(pos);
                if (!ours) {
                    if (!(state.getBlock() instanceof TerminalBlock && had.contains(pos)) && !room(level, pos)) {
                        continue;
                    }
                    level.setBlock(pos, ModBlocks.TERMINAL.get().defaultBlockState().setValue(TerminalBlock.SPOT, isSpot), Block.UPDATE_ALL);
                }
                if (level.getBlockEntity(pos) instanceof TerminalBlockEntity entity) {
                    entity.setCell(cell, plan.layout());
                    if (isSpot && entity.spot() != null) {
                        entity.spot().setK(plan.k());
                    }
                }
            }
            TerminalSpots.get(level).add(spot);
        }
        return null;
    }

    // Whether a block can be put where pos is: there's air there, or what's replaced as easily.
    private static boolean room(ServerLevel level, BlockPos pos) {
        return level.isInWorldBounds(pos) && level.getBlockState(pos).canBeReplaced();
    }

    // The spots in an unbroken run along the track with the one whose spot block is spot, either kind, in order from the
    // front: the spots a controller beside any of them works.
    public static List<BlockPos> run(ServerLevel level, BlockPos spot) {
        if (!(level.getBlockEntity(spot) instanceof TerminalBlockEntity entity) || entity.spot() == null) {
            return List.of();
        }
        Direction out = entity.layout().out();
        List<Known> line = new ArrayList<>(line(level, spot.relative(out, -TerminalLayout.SPOT_OUT), out));
        line.sort((a, b) -> Integer.compare(a.at(), b.at()));
        int middle = -1;
        for (int i = 0; i < line.size(); i++) {
            if (line.get(i).spot().equals(spot)) {
                middle = i;
            }
        }
        if (middle < 0) {
            return List.of(spot);
        }
        int first = middle, last = middle;
        while (first > 0 && line.get(first - 1).rear() == line.get(first).front()) {
            first--;
        }
        while (last < line.size() - 1 && line.get(last).rear() == line.get(last + 1).front()) {
            last++;
        }
        return line.subList(first, last + 1).stream().map(Known::spot).toList();
    }
}
