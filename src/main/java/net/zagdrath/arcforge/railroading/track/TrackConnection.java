/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track;

import java.util.Objects;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.zagdrath.arcforge.railroading.track.geom.Bezier;
import net.zagdrath.arcforge.railroading.track.geom.BezierPath;
import net.zagdrath.arcforge.railroading.track.geom.CurveFit;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.TrackPath;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// A curve between two track nodes, saved on both. It leaves node a along aDir and arrives at node b travelling bDir,
// so it uses a's end facing aDir and b's end facing the opposite of bDir. The Bezier is in world coordinates (saved
// relative to the block holding it), and runs between the edges of the two nodes' blocks, where their straight track
// ends (path() is just that); as a TrackPath for trains it runs from anchor to anchor, the half blocks of straight track
// at each end included. cost is
// the track items paid for the curve itself (not the blocks placed with it, which drop as blocks), refunded when it's
// broken. The node with the smaller BlockPos.asLong() is its primary node, the one that renders it.
//
// Either node may be a joint (TrackJointBlock), a point on a curve where others leave it: aJoint, bJoint. A joint has no
// block of straight track: the curve starts or ends at the joint's anchor itself, which is wherever on the first curve
// it was made, and heads whichever way that curve ran there. So at a joint aDir or bDir only names which of the joint's
// two ends the curve is on (the nearest of the eight directions), and where the curve really is and heads there is the
// Bezier's own end. The curve says so itself, as the track graph follows it without the joint's chunk loaded.
//
// Two copies are equal when they join the same ends; the arc-length table is built when first needed and not saved.
public final class TrackConnection implements TrackPath {
    private final BlockPos a, b;
    private final Dir8 aDir, bDir;
    private final boolean aJoint, bJoint;
    private final Bezier bezier;
    private final int cost;
    private @Nullable BezierPath path;
    // The client renderer's mesh of this curve. A synced connection arrives as a new object, so it's rebuilt then.
    private @Nullable Object renderCache;

    public TrackConnection(BlockPos a, Dir8 aDir, BlockPos b, Dir8 bDir, Bezier bezier, int cost) {
        this(a, aDir, false, b, bDir, false, bezier, cost);
    }

    public TrackConnection(BlockPos a, Dir8 aDir, boolean aJoint, BlockPos b, Dir8 bDir, boolean bJoint, Bezier bezier, int cost) {
        this.a = a.immutable();
        this.aDir = aDir;
        this.aJoint = aJoint;
        this.b = b.immutable();
        this.bDir = bDir;
        this.bJoint = bJoint;
        this.bezier = aJoint || bJoint ? bezier : fromEdges(this.a, aDir, this.b, bDir, bezier);
        this.cost = cost;
    }

    // Curves used to run from anchor to anchor, curving inside the nodes' own blocks, where the straight track the
    // blocks draw doesn't: one saved like that is shaped again between the blocks' edges.
    private static Bezier fromEdges(BlockPos a, Dir8 aDir, BlockPos b, Dir8 bDir, Bezier bezier) {
        if (bezier.p0().distanceTo(TrackNodes.anchor(a)) > 1e-6 || bezier.p3().distanceTo(TrackNodes.anchor(b)) > 1e-6) {
            return bezier;
        }
        return CurveFit.between(TrackNodes.edge(a, aDir), aDir.unit(), TrackNodes.edge(b, bDir.opposite()), bDir.unit());
    }

    public BlockPos a() {
        return a;
    }

    public Dir8 aDir() {
        return aDir;
    }

    public BlockPos b() {
        return b;
    }

    public Dir8 bDir() {
        return bDir;
    }

    public boolean aJoint() {
        return aJoint;
    }

    public boolean bJoint() {
        return bJoint;
    }

    // Whether its node at pos is a joint.
    public boolean jointAt(BlockPos pos) {
        return pos.equals(a) ? aJoint : bJoint;
    }

    // Where the curve itself (path()) ends at its node at pos: the edge of that node's block, or a joint's anchor.
    public Vec3d end(BlockPos pos) {
        return pos.equals(a) ? bezier.p0() : bezier.p3();
    }

    // The way the curve heads out of its node at pos, where it leaves it: along the node's direction, or at a joint
    // whichever way the curve runs there.
    public Vec3d heading(BlockPos pos) {
        boolean atA = pos.equals(a);
        if (!(atA ? aJoint : bJoint)) {
            return leavingDir(pos).unit();
        }
        Vec3d along = atA ? bezier.p1().subtract(bezier.p0()) : bezier.p2().subtract(bezier.p3());
        return new Vec3d(along.x(), 0, along.z()).normalize();
    }

    public Bezier bezier() {
        return bezier;
    }

    public int cost() {
        return cost;
    }

    public BezierPath path() {
        if (path == null) {
            path = new BezierPath(bezier);
        }
        return path;
    }

    public BlockPos primary() {
        return a.asLong() <= b.asLong() ? a : b;
    }

    public boolean isPrimary(BlockPos pos) {
        return primary().equals(pos);
    }

    // The node at the other end from pos.
    public BlockPos other(BlockPos pos) {
        return pos.equals(a) ? b : a;
    }

    // The direction the curve leaves the node at pos, out of that node.
    public Dir8 leavingDir(BlockPos pos) {
        return pos.equals(a) ? aDir : bDir.opposite();
    }

    public @Nullable Object renderCache() {
        return renderCache;
    }

    public void setRenderCache(@Nullable Object renderCache) {
        this.renderCache = renderCache;
    }

    // The box the curve stays inside: a Bezier lies within its control points' box, here grown by the track's half
    // width plus the parts' height.
    public AABB bounds() {
        double minX = Math.min(Math.min(bezier.p0().x(), bezier.p1().x()), Math.min(bezier.p2().x(), bezier.p3().x()));
        double maxX = Math.max(Math.max(bezier.p0().x(), bezier.p1().x()), Math.max(bezier.p2().x(), bezier.p3().x()));
        double minZ = Math.min(Math.min(bezier.p0().z(), bezier.p1().z()), Math.min(bezier.p2().z(), bezier.p3().z()));
        double maxZ = Math.max(Math.max(bezier.p0().z(), bezier.p1().z()), Math.max(bezier.p2().z(), bezier.p3().z()));
        double minY = Math.min(bezier.p0().y(), bezier.p3().y()), maxY = Math.max(bezier.p0().y(), bezier.p3().y());
        return new AABB(minX, minY, minZ, maxX, maxY, maxZ).inflate(1.5);
    }

    public Vec3d midpoint() {
        return path().positionAt(path().length() / 2);
    }

    // How far the curve's own start is from its first node's anchor, and its end from its second's: the half block of
    // straight track in a track block, nothing at a joint.
    public double into() {
        return aJoint ? 0 : TrackNodes.halfStep(aDir);
    }

    public double out() {
        return bJoint ? 0 : TrackNodes.halfStep(bDir);
    }

    @Override
    public double length() {
        return into() + path().length() + out();
    }

    @Override
    public Vec3d positionAt(double s) {
        double into = into(), curve = path().length();
        if (s <= into && !aJoint) {
            return TrackNodes.anchor(a).offsetXZ(aDir.unit(), Math.max(0, s));
        }
        if (s >= into + curve && !bJoint) {
            return TrackNodes.edge(b, bDir.opposite()).offsetXZ(bDir.unit(), Math.min(s - into - curve, TrackNodes.halfStep(bDir)));
        }
        return path().positionAt(s - into);
    }

    @Override
    public Vec3d tangentAt(double s) {
        double into = into(), curve = path().length();
        if (s <= into && !aJoint) {
            return aDir.unit();
        }
        if (s >= into + curve && !bJoint) {
            return bDir.unit();
        }
        return path().tangentAt(s - into);
    }

    // This curve with a structure's mirror and rotation applied about the block at pivot: the nodes and control points
    // move with the blocks, and the directions turn with them.
    public TrackConnection transformed(TrackTransform transform, BlockPos pivot) {
        if (transform.isIdentity()) {
            return this;
        }
        Vec3d centre = TrackNodes.anchor(pivot);
        Bezier moved = new Bezier(transformPoint(transform, centre, bezier.p0()), transformPoint(transform, centre, bezier.p1()),
                transformPoint(transform, centre, bezier.p2()), transformPoint(transform, centre, bezier.p3()));
        return new TrackConnection(pivot.offset(transform.apply(a.subtract(pivot))), transform.apply(aDir), aJoint,
                pivot.offset(transform.apply(b.subtract(pivot))), transform.apply(bDir), bJoint, moved, cost);
    }

    private static Vec3d transformPoint(TrackTransform transform, Vec3d centre, Vec3d p) {
        return centre.add(transform.apply(p.subtract(centre)));
    }

    // Saved relative to origin, the block holding it, so it still fits when the block is copied somewhere else (a
    // structure, a schematic). Version 1 saved world positions and has no "v".
    public void save(ValueOutput output, BlockPos origin) {
        Vec3d corner = new Vec3d(origin.getX(), origin.getY(), origin.getZ());
        output.putInt("v", 2);
        output.putLong("a", a.subtract(origin).asLong());
        output.putInt("a_dir", aDir.ordinal());
        output.putLong("b", b.subtract(origin).asLong());
        output.putInt("b_dir", bDir.ordinal());
        savePoint(output.child("p0"), bezier.p0().subtract(corner));
        savePoint(output.child("p1"), bezier.p1().subtract(corner));
        savePoint(output.child("p2"), bezier.p2().subtract(corner));
        savePoint(output.child("p3"), bezier.p3().subtract(corner));
        output.putInt("cost", cost);
        if (aJoint) {
            output.putBoolean("a_joint", true);
        }
        if (bJoint) {
            output.putBoolean("b_joint", true);
        }
    }

    public static TrackConnection load(ValueInput input, BlockPos origin) {
        boolean relative = input.getIntOr("v", 1) >= 2;
        BlockPos base = relative ? origin : BlockPos.ZERO;
        Vec3d corner = new Vec3d(base.getX(), base.getY(), base.getZ());
        Dir8[] dirs = Dir8.values();
        Bezier bezier = new Bezier(loadPoint(input.childOrEmpty("p0")).add(corner), loadPoint(input.childOrEmpty("p1")).add(corner),
                loadPoint(input.childOrEmpty("p2")).add(corner), loadPoint(input.childOrEmpty("p3")).add(corner));
        return new TrackConnection(BlockPos.of(input.getLongOr("a", 0)).offset(base), dirs[Math.floorMod(input.getIntOr("a_dir", 0), 8)],
                input.getBooleanOr("a_joint", false), BlockPos.of(input.getLongOr("b", 0)).offset(base),
                dirs[Math.floorMod(input.getIntOr("b_dir", 0), 8)], input.getBooleanOr("b_joint", false), bezier, input.getIntOr("cost", 0));
    }

    private static void savePoint(ValueOutput output, Vec3d p) {
        output.putDouble("x", p.x());
        output.putDouble("y", p.y());
        output.putDouble("z", p.z());
    }

    private static Vec3d loadPoint(ValueInput input) {
        return new Vec3d(input.getDoubleOr("x", 0), input.getDoubleOr("y", 0), input.getDoubleOr("z", 0));
    }

    // Whether this curve joins the end of node p leaving along pDir to the end of node q leaving along qDir (each
    // direction out of its own node), either way round.
    public boolean joins(BlockPos p, Dir8 pDir, BlockPos q, Dir8 qDir) {
        return p.equals(a) && pDir == aDir && q.equals(b) && qDir == bDir.opposite()
                || p.equals(b) && pDir == bDir.opposite() && q.equals(a) && qDir == aDir;
    }

    // Equal when they join the same two node ends, whichever way round they were built.
    @Override
    public boolean equals(Object o) {
        return o instanceof TrackConnection c && (a.equals(c.a) && aDir == c.aDir && b.equals(c.b) && bDir == c.bDir
                || a.equals(c.b) && aDir == c.bDir.opposite() && b.equals(c.a) && bDir == c.aDir.opposite());
    }

    @Override
    public int hashCode() {
        return Objects.hash(a, aDir) + Objects.hash(b, bDir.opposite());
    }

    @Override
    public String toString() {
        return "TrackConnection[" + a.toShortString() + " " + aDir + " -> " + b.toShortString() + " " + bDir + ", cost " + cost + "]";
    }
}
