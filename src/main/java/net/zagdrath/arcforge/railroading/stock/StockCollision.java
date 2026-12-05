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
    // At a ladder: how far out from its rungs someone still has hold of it, how far in through them they're still put
    // back out, how near counts as against it, and how far above its top rung it still has hold of them, in blocks.
    public static final double LADDER_REACH = 0.15, LADDER_DEPTH = 0.6, AGAINST = 0.02, LADDER_TOP = 0.2;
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

        // Whether it and another box have any space in common, or a face.
        public boolean touches(Box other) {
            return minX <= other.maxX && maxX >= other.minX && minY <= other.maxY && maxY >= other.minY && minZ <= other.maxZ && maxZ >= other.minZ;
        }
    }

    // How far along a ray (from a point, a unit way) it enters a box: 0 from inside it, infinite when it misses.
    public static double enters(Box box, Vec3d from, Vec3d way) {
        double[] f = {from.x(), from.y(), from.z()}, w = {way.x(), way.y(), way.z()};
        double near = 0, far = Double.POSITIVE_INFINITY;
        for (int axis = 0; axis < 3; axis++) {
            if (Math.abs(w[axis]) < 1e-9) {
                if (f[axis] < box.min(axis) || f[axis] > box.max(axis)) {
                    return Double.POSITIVE_INFINITY;
                }
                continue;
            }
            double a = (box.min(axis) - f[axis]) / w[axis], b = (box.max(axis) - f[axis]) / w[axis];
            near = Math.max(near, Math.min(a, b));
            far = Math.min(far, Math.max(a, b));
        }
        return near <= far ? near : Double.POSITIVE_INFINITY;
    }

    // How far along a ray it first meets one of the parts: what's in the way of a look. Infinite when it meets none. A
    // part the ray starts inside isn't in its way; nor, when apart is given, is one that touches it (the part that's
    // being looked for, which its own solid isn't in front of).
    public static double meets(List<Box> boxes, Vec3d from, Vec3d way, @org.jspecify.annotations.Nullable Box apart) {
        double nearest = Double.POSITIVE_INFINITY;
        for (Box box : boxes) {
            double at = enters(box, from, way);
            if (at > 0 && at < nearest && (apart == null || !box.touches(apart))) {
                nearest = at;
            }
        }
        return nearest;
    }

    // A ladder: the space round its rungs; the way across the stock its rungs are thin (0 for x, 2 for z) and which way
    // along that is out, the side it's climbed from (1 or -1); and each rung's height and where its outer face is,
    // from the bottom rung up. The faces needn't be in line: a ladder may lean, or turn in over a tank's shoulder.
    public record Ladder(Box space, int axis, int out, double[] heights, double[] faces) {
        // Where the ladder's outer face is at a height: between two rungs, between theirs.
        public double face(double y) {
            if (y <= heights[0]) {
                return faces[0];
            }
            for (int i = 1; i < heights.length; i++) {
                if (y <= heights[i]) {
                    return faces[i - 1] + (faces[i] - faces[i - 1]) * (y - heights[i - 1]) / (heights[i] - heights[i - 1]);
                }
            }
            return faces[faces.length - 1];
        }

        // Where its outer face is furthest out between two heights: at one of them, or at a rung between. A ladder that
        // leans out towards its top (up from under a tank's belly) is further out at a climber's head than at their
        // feet.
        public double outermost(double from, double to) {
            double most = out * Math.max(out * face(from), out * face(to));
            for (int i = 0; i < heights.length; i++) {
                if (heights[i] > from && heights[i] < to && out * faces[i] > out * most) {
                    most = faces[i];
                }
            }
            return most;
        }
    }

    // Someone at a ladder: where it holds them (it doesn't let them through its rungs), and whether they're against it,
    // which is when holding forward climbs it.
    public record Hold(Vec3d at, boolean against) {}

    // How a ladder holds a box with its feet at at: null when it isn't at the ladder (not in line with its rungs, not at
    // their height, or further out than LADDER_REACH or further in than LADDER_DEPTH). Below the top rung the box is
    // kept outside the line of the rungs, all the way up it, so its head is as clear of what a leaning ladder stands
    // against as its feet are; for a little above it, it still has hold but may go on in over the top.
    public static @org.jspecify.annotations.Nullable Hold hold(Ladder ladder, Vec3d at, double halfWidth, double height) {
        Box space = ladder.space();
        boolean alongX = ladder.axis() == 2;
        double across = alongX ? at.z() : at.x(), along = alongX ? at.x() : at.z();
        if (along + halfWidth <= (alongX ? space.minX() : space.minZ()) || along - halfWidth >= (alongX ? space.maxX() : space.maxZ())
                || at.y() + height <= space.minY() || at.y() >= space.maxY() + LADDER_TOP) {
            return null;
        }
        // How far outside the line of the rungs its inner side is: less than nothing when it's through them.
        double gap = ladder.out() * (across - ladder.out() * halfWidth - ladder.outermost(at.y(), at.y() + height));
        if (gap > LADDER_REACH || gap < -LADDER_DEPTH) {
            return null;
        }
        if (at.y() >= space.maxY()) {
            return new Hold(at, true);
        }
        if (gap < 0) {
            across -= ladder.out() * gap;
            at = alongX ? new Vec3d(at.x(), at.y(), across) : new Vec3d(across, at.y(), at.z());
        }
        return new Hold(at, gap <= AGAINST);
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
            // Up a step, across, and down again as far as it came up (and as far as it was falling). First up as far
            // as there's room for where it stands. If that gets it no further, up only as far as there's room for over
            // the whole way across: a low doorway's sill is stepped over so, its head stopping the rise and not the step.
            // (Not on the way up, though: someone climbing a ladder is going up it, not in over what's at its foot.)
            for (boolean over : new boolean[] {false, true}) {
                low = min.clone();
                high = max.clone();
                double up;
                if (over) {
                    if (delta.y() > 0) {
                        break;
                    }
                    double[] sweptLow = min.clone(), sweptHigh = max.clone();
                    sweptLow[0] += Math.min(delta.x(), 0);
                    sweptHigh[0] += Math.max(delta.x(), 0);
                    sweptLow[2] += Math.min(delta.z(), 0);
                    sweptHigh[2] += Math.max(delta.z(), 0);
                    up = clip(boxes, 1, sweptLow, sweptHigh, STEP);
                    if (up >= STEP || up <= TOUCH) {
                        break;
                    }
                    low[1] += up;
                    high[1] += up;
                } else {
                    up = clip(boxes, 1, low, high, STEP);
                }
                double acrossX = clip(boxes, 0, low, high, delta.x());
                double acrossZ = clip(boxes, 2, low, high, delta.z());
                double wanted = -up + Math.min(delta.y(), 0);
                double down = clip(boxes, 1, low, high, wanted);
                if (acrossX * acrossX + acrossZ * acrossZ > x * x + z * z + TOUCH) {
                    return new Move(new Vec3d(acrossX, up + down, acrossZ), down != wanted, acrossX != delta.x(), false, acrossZ != delta.z());
                }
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
