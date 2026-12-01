/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.client;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.zagdrath.arcforge.railroading.track.TrackConnection;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.TrackShape;
import net.zagdrath.arcforge.railroading.track.geom.Bezier;
import net.zagdrath.arcforge.railroading.track.geom.BezierPath;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// What the track renderer meshes, so curves join the track blocks at their ends seamlessly.
//
// Every node draws its own block: a north-south or east-west node with its straight block model, a diagonal node with
// a one-step straight segment (diagonal()). So a curve is meshed only between its nodes' block edges, and its rails start
// and end exactly where the nodes' rails do. Its first and last ties go one tie spacing past the node's tie nearest that
// edge, so the spacing carries on from the straight track; the ties between are evenly spaced.
public final class TrackRenderGeometry {
    private static final double SQRT2 = Math.sqrt(2);
    // Where each straight model slice's ties are, along the model's +Z (px), by phase (see blockmodels_track.py).
    private static final int[][] STRAIGHT_TIES = {{10}, {6}, {2, 14}};

    private TrackRenderGeometry() {}

    // A connection, meshed from its primary node's block corner.
    public static TrackMesher.Spec connection(TrackConnection connection) {
        BezierPath path = connection.path();
        double length = path.length();
        TrackShape aShape = TrackShape.of(connection.aDir()), bShape = TrackShape.of(connection.bDir());
        double first = pitch(aShape) - tieGap(aShape, connection.a(), connection.aDir());
        double last = length - pitch(bShape) + tieGap(bShape, connection.b(), connection.bDir().opposite());
        TrackMesher.Ties ties = last <= first
                ? new TrackMesher.Ties(1, length / 2, length / 2)
                : new TrackMesher.Ties((int) Math.round((last - first) / TrackMesher.TIE_PITCH) + 1, first, last);
        Vec3d aDir = connection.aDir().unit(), bDir = connection.bDir().unit();
        return new TrackMesher.Spec(path, 0, length, ties, path.positionAt(0), aDir, path.positionAt(length), bDir);
    }

    // Which of a piece's ties sit over track blocks: where a curve runs over a line (at a junction), that line's own ties
    // carry it, and the curve's would only overlap them.
    public static boolean[] tiesOverTrack(BlockGetter level, TrackMesher.Spec spec) {
        boolean[] over = new boolean[spec.ties().count()];
        for (int k = 0; k < over.length; k++) {
            Vec3d p = spec.path().positionAt(spec.ties().at(k));
            over[k] = TrackNodes.shapeAt(level, BlockPos.containing(p.x(), p.y(), p.z())) != null;
        }
        return over;
    }

    // A diagonal track block's own segment: one diagonal step through its anchor, corner to corner, with two ties.
    public static TrackMesher.Spec diagonal(BlockPos pos, TrackShape shape) {
        Vec3d dir = shape.positive().unit();
        Vec3d anchor = TrackNodes.anchor(pos);
        Vec3d from = anchor.offsetXZ(dir, -SQRT2 / 2), to = anchor.offsetXZ(dir, SQRT2 / 2);
        BezierPath path = new BezierPath(Bezier.straight(from, to));
        double length = path.length();
        return new TrackMesher.Spec(path, 0, length, new TrackMesher.Ties(2, length / 4, length * 3 / 4), from, dir, to, dir);
    }

    // A track block's own piece, as its block model (or a diagonal's segment) draws it: for the ghost of blocks not yet
    // placed.
    public static TrackMesher.Spec block(BlockPos pos, TrackShape shape) {
        if (shape.isDiagonal()) {
            return diagonal(pos, shape);
        }
        Vec3d dir = shape.positive().unit();
        Vec3d anchor = TrackNodes.anchor(pos);
        Vec3d from = anchor.offsetXZ(dir, -0.5), to = anchor.offsetXZ(dir, 0.5);
        // The slice's ties, measured along the shape's +axis from the block edge: model +Z is south (north-south) or
        // west (east-west, which runs the other way along +X).
        int[] ties = STRAIGHT_TIES[shape.phaseAt(pos)];
        double first = Double.MAX_VALUE, last = -Double.MAX_VALUE;
        for (int tie : ties) {
            double s = (shape == TrackShape.NORTH_SOUTH ? tie : 16 - tie) / 16.0;
            first = Math.min(first, s);
            last = Math.max(last, s);
        }
        return new TrackMesher.Spec(new BezierPath(Bezier.straight(from, to)), 0, 1, new TrackMesher.Ties(ties.length, first, last), from, dir, to, dir);
    }

    // The mesh origin for a block: its lower corner.
    public static Vec3d origin(BlockPos pos) {
        return new Vec3d(pos.getX(), pos.getY(), pos.getZ());
    }

    // How far a node's own block reaches along it from its anchor: to the block edge, or the corner on a diagonal.
    static double halfStep(TrackShape shape) {
        return shape.isDiagonal() ? SQRT2 / 2 : 0.5;
    }

    // The tie spacing of a node's own block: the straight models' 12 px, or half a diagonal step.
    static double pitch(TrackShape shape) {
        return shape.isDiagonal() ? SQRT2 / 2 : TrackMesher.TIE_PITCH;
    }

    // How far back from the node's block edge facing exit its nearest tie is, in blocks.
    static double tieGap(TrackShape shape, BlockPos pos, Dir8 exit) {
        if (shape.isDiagonal()) {
            return SQRT2 / 4;
        }
        // The east-west variant turns the model 90 degrees, so its +Z runs west.
        Dir8 modelPlusZ = shape == TrackShape.NORTH_SOUTH ? Dir8.SOUTH : Dir8.WEST;
        int nearest = 16;
        for (int tie : STRAIGHT_TIES[shape.phaseAt(pos)]) {
            nearest = Math.min(nearest, exit == modelPlusZ ? 16 - tie : tie);
        }
        return nearest / 16.0;
    }
}
