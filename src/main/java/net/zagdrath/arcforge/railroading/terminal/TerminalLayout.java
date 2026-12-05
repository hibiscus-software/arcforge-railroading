/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.terminal;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.zagdrath.arcforge.railroading.stock.StockCollision;
import net.zagdrath.arcforge.railroading.stock.StockDefinition;
import net.zagdrath.arcforge.railroading.stock.client.StockModel;

// What one spot of the liquid terminal is made of, and where: its loading rack and its unloading line (either, or
// both), each 22 or 21 blocks long, and at each end of each the piece that closes it where no spot of the same goes on
// (the rack's stairs at its front and an end cap at its rear; the line's end caps). Packed in an int, as its blocks
// keep it.
//
// Where: the spot's frame (TerminalPiece) stands with its +x out from the track, which way out says, and its +z along
// the track, out's clockwise. Its anchor is on the face between two track blocks, on the track's centre line, 5 px over
// the blocks' floor (the top of the rail head); the track block just past it along is the spot's anchor block. The spot
// runs from 11 blocks before the anchor to its length after that, and its blocks are counted from its spot block, the
// one 4 out from the anchor block, where the header runs: that block keeps the spot's state (TerminalBlockEntity).
//
// Where its pieces are solid (StockModel's boxes of their still parts), it has blocks (TerminalBlock), each with the
// part of those boxes that's in it as its shape.
public record TerminalLayout(Direction out, int length, boolean rack, boolean unloading, boolean rackFront, boolean rackRear, boolean unloadingFront,
        boolean unloadingRear) {
    // How far the anchor is from the spot's front end, in blocks, and how far out the spot block is from the anchor block.
    public static final int FRONT = 11, SPOT_OUT = 4;
    // The heights of the rack's header and the unloading line's, as blocks up from the spot block.
    public static final int RACK_HEADER = 3, UNLOADING_HEADER = 0;
    // A spot block's part of the whole: a bit for each of the rack and the line, that its shape has some of.
    public static final int RACK_BIT = 1, UNLOADING_BIT = 2;

    private static final double EDGE = 1e-4;
    private static final Map<Integer, Map<BlockPos, Cell>> CELLS = new ConcurrentHashMap<>();

    // A block's share of a spot: its shape, and which of the rack and the line it's part of.
    public record Cell(VoxelShape shape, int parts) {}

    // A piece where it stands: z0 is where its z 0 is in the spot's frame, in px.
    public record Placed(TerminalPiece piece, double z0, int part) {}

    public Direction along() {
        return out.getClockWise();
    }

    // As an int, and back.
    public int pack() {
        return out.get2DDataValue() | (length == 22 ? 4 : 0) | (rack ? 8 : 0) | (unloading ? 16 : 0) | (rackFront ? 32 : 0) | (rackRear ? 64 : 0)
                | (unloadingFront ? 128 : 0) | (unloadingRear ? 256 : 0);
    }

    public static TerminalLayout unpack(int packed) {
        return new TerminalLayout(Direction.from2DDataValue(packed & 3), (packed & 4) != 0 ? 22 : 21, (packed & 8) != 0, (packed & 16) != 0,
                (packed & 32) != 0, (packed & 64) != 0, (packed & 128) != 0, (packed & 256) != 0);
    }

    // Where the spot's rear end is from its anchor, in px.
    public double rearZ() {
        return (length - FRONT) * 16.0;
    }

    // Its pieces where they stand.
    public List<Placed> pieces() {
        List<Placed> pieces = new ArrayList<>();
        double front = -FRONT * 16.0, rear = rearZ();
        if (rack) {
            pieces.add(new Placed(length == 22 ? TerminalPiece.RACK_22 : TerminalPiece.RACK_21, 0, RACK_BIT));
            if (rackFront) {
                pieces.add(new Placed(TerminalPiece.RACK_STAIRS_FRONT, front, RACK_BIT));
            }
            if (rackRear) {
                pieces.add(new Placed(TerminalPiece.RACK_END_CAP_REAR, rear, RACK_BIT));
            }
        }
        if (unloading) {
            pieces.add(new Placed(length == 22 ? TerminalPiece.UNLOADING_22 : TerminalPiece.UNLOADING_21, 0, UNLOADING_BIT));
            if (unloadingFront) {
                pieces.add(new Placed(TerminalPiece.UNLOADING_END_CAP_FRONT, front, UNLOADING_BIT));
            }
            if (unloadingRear) {
                pieces.add(new Placed(TerminalPiece.UNLOADING_END_CAP_REAR, rear, UNLOADING_BIT));
            }
        }
        return pieces;
    }

    // Where a point of the spot's frame (px) is from the spot block's lowest corner, in blocks.
    public double[] fromSpotBlock(double x, double y, double z) {
        Direction along = along();
        double[] at = {0.5 - 0.5 * along.getStepX() - SPOT_OUT * out.getStepX(), 5 / 16.0, 0.5 - 0.5 * along.getStepZ() - SPOT_OUT * out.getStepZ()};
        at[0] += (x * out.getStepX() + z * along.getStepX()) * StockDefinition.PX;
        at[1] += y * StockDefinition.PX;
        at[2] += (x * out.getStepZ() + z * along.getStepZ()) * StockDefinition.PX;
        return at;
    }

    // Its blocks, from the spot block, each with its shape. The spot block is always one, solid or not.
    public Map<BlockPos, Cell> cells() {
        return CELLS.computeIfAbsent(pack(), packed -> unpack(packed).work());
    }

    private Map<BlockPos, Cell> work() {
        Map<BlockPos, List<double[]>> boxes = new LinkedHashMap<>();
        Map<BlockPos, Integer> parts = new HashMap<>();
        boxes.put(BlockPos.ZERO, new ArrayList<>());
        parts.put(BlockPos.ZERO, 0);
        for (Placed placed : pieces()) {
            for (StockModel.Piece piece : placed.piece().still()) {
                for (StockCollision.Box box : piece.boxes()) {
                    // (The model's boxes are in blocks: back to px for the frame.)
                    double[] a = fromSpotBlock(box.minX() * 16, box.minY() * 16, box.minZ() * 16 + placed.z0());
                    double[] b = fromSpotBlock(box.maxX() * 16, box.maxY() * 16, box.maxZ() * 16 + placed.z0());
                    double[] min = {Math.min(a[0], b[0]), Math.min(a[1], b[1]), Math.min(a[2], b[2])};
                    double[] max = {Math.max(a[0], b[0]), Math.max(a[1], b[1]), Math.max(a[2], b[2])};
                    for (int x = (int) Math.floor(min[0] + EDGE); x <= (int) Math.floor(max[0] - EDGE); x++) {
                        for (int y = (int) Math.floor(min[1] + EDGE); y <= (int) Math.floor(max[1] - EDGE); y++) {
                            for (int z = (int) Math.floor(min[2] + EDGE); z <= (int) Math.floor(max[2] - EDGE); z++) {
                                double[] clipped = {Math.max(min[0] - x, 0), Math.max(min[1] - y, 0), Math.max(min[2] - z, 0),
                                        Math.min(max[0] - x, 1), Math.min(max[1] - y, 1), Math.min(max[2] - z, 1)};
                                if (clipped[3] - clipped[0] < EDGE || clipped[4] - clipped[1] < EDGE || clipped[5] - clipped[2] < EDGE) {
                                    continue;
                                }
                                BlockPos cell = new BlockPos(x, y, z);
                                boxes.computeIfAbsent(cell, c -> new ArrayList<>()).add(clipped);
                                parts.merge(cell, placed.part(), (p, q) -> p | q);
                            }
                        }
                    }
                }
            }
        }
        Map<BlockPos, Cell> cells = new LinkedHashMap<>();
        boxes.forEach((cell, in) -> {
            VoxelShape shape = Shapes.empty();
            for (double[] box : in) {
                shape = Shapes.or(shape, Shapes.box(box[0], box[1], box[2], box[3], box[4], box[5]));
            }
            cells.put(cell, new Cell(shape.optimize(), parts.get(cell)));
        });
        return Map.copyOf(cells);
    }

    // A block's shape, from the spot block: nothing where the spot has none.
    public VoxelShape shape(BlockPos fromSpot) {
        Cell cell = cells().get(fromSpot);
        return cell == null ? Shapes.empty() : cell.shape();
    }
}
