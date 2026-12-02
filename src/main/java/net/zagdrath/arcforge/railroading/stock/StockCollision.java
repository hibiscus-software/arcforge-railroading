/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock;

import java.util.List;

import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// Moving among the solid parts of a piece of stock: its deck and walkways to stand on, its steps to climb, its hood and
// cab to walk round. It's worked in the stock's own space, where its parts are upright boxes whichever way the stock
// faces on the track, and the mover is one more: an upright box with its feet at a point. A move is taken an axis at a
// time and stopped at the first box in its way, as the game moves things among blocks; one that's stopped sideways is
// tried again from a step higher, so steps are walked up. Pure Java: the client moves its player with it
// (StockCollider), and the game tests walk a box about a model.
public final class StockCollision {
    // How high a step is walked up, in blocks: higher than the game's own 0.6, as stock is built to a scale its players
    // are small for. The lowest step of a locomotive's end stairs is 0.81 above the ground.
    public static final double STEP = 0.85;
    // How wide a player is among a stock's parts, from their middle to each side, in blocks: narrower than the game has
    // them (0.3), as stock is built to a scale its players are big for across. A locomotive's end steps are in a well
    // 0.59 of a block wide.
    public static final double HALF_WIDTH = 0.2;
    // How far under a box a part is looked for, to tell whether the box is standing on it.
    private static final double REST = 1e-3;
    // How near two faces are and still count as touching.
    private static final double TOUCH = 1e-7;

    private StockCollision() {}

    // A solid part: an upright box in the stock's model space, in blocks.
    public record Box(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        double min(int axis) {
            return axis == 0 ? minX : axis == 1 ? minY : minZ;
        }

        double max(int axis) {
            return axis == 0 ? maxX : axis == 1 ? maxY : maxZ;
        }
    }

    // How far a move got, and what stopped it: landed when it ends standing on a part (stopped going down, or not going
    // up and with a part right under it), and blocked along each axis it was stopped on (for up and down, only when
    // going up).
    public record Move(Vec3d moved, boolean landed, boolean blockedX, boolean blockedUp, boolean blockedZ) {
        public boolean stopped() {
            return landed || blockedX || blockedUp || blockedZ;
        }
    }

    // Moves a box, halfWidth to each side of its feet at at and height tall, by delta among the parts, as far as it can
    // go. With canStep (it's on the ground, or on a part) a move stopped sideways is tried from up to STEP higher.
    public static Move move(List<Box> boxes, Vec3d at, double halfWidth, double height, Vec3d delta, boolean canStep) {
        double[] min = {at.x() - halfWidth, at.y(), at.z() - halfWidth}, max = {at.x() + halfWidth, at.y() + height, at.z() + halfWidth};
        double[] low = min.clone(), high = max.clone();
        double y = clip(boxes, 1, low, high, delta.y());
        double x = clip(boxes, 0, low, high, delta.x());
        double z = clip(boxes, 2, low, high, delta.z());
        boolean landed = delta.y() < 0 && y != delta.y();
        boolean sideways = x != delta.x() || z != delta.z();
        if (sideways && (canStep || landed)) {
            // Up a step, across, and down again as far as it came up (and as far as it was falling).
            low = min.clone();
            high = max.clone();
            double up = clip(boxes, 1, low, high, STEP);
            double acrossX = clip(boxes, 0, low, high, delta.x());
            double acrossZ = clip(boxes, 2, low, high, delta.z());
            double wanted = -up + Math.min(delta.y(), 0);
            double down = clip(boxes, 1, low, high, wanted);
            if (acrossX * acrossX + acrossZ * acrossZ > x * x + z * z + TOUCH) {
                return new Move(new Vec3d(acrossX, up + down, acrossZ), down != wanted, acrossX != delta.x(), false, acrossZ != delta.z());
            }
            // Not from a step up: back where the move without one ended.
            low = new double[] {min[0] + x, min[1] + y, min[2] + z};
            high = new double[] {max[0] + x, max[1] + y, max[2] + z};
        }
        boolean resting = landed || delta.y() <= 0 && clip(boxes, 1, low, high, -REST) != -REST;
        return new Move(new Vec3d(x, y, z), resting, x != delta.x(), delta.y() > 0 && y != delta.y(), z != delta.z());
    }

    // Moves the box between low and high by delta along an axis, stopping it at the nearest face in its way of a part
    // it's in line with on the other two axes. A part it's already inside doesn't stop it: it can leave. Says how far it
    // went.
    private static double clip(List<Box> boxes, int axis, double[] low, double[] high, double delta) {
        if (delta == 0) {
            return 0;
        }
        int a = (axis + 1) % 3, b = (axis + 2) % 3;
        for (Box box : boxes) {
            if (low[a] >= box.max(a) - TOUCH || high[a] <= box.min(a) + TOUCH || low[b] >= box.max(b) - TOUCH || high[b] <= box.min(b) + TOUCH) {
                continue;
            }
            if (delta > 0 && box.min(axis) >= high[axis] - TOUCH) {
                delta = Math.min(delta, Math.max(0, box.min(axis) - high[axis]));
            } else if (delta < 0 && box.max(axis) <= low[axis] + TOUCH) {
                delta = Math.max(delta, Math.min(0, box.max(axis) - low[axis]));
            }
        }
        low[axis] += delta;
        high[axis] += delta;
        return delta;
    }
}
