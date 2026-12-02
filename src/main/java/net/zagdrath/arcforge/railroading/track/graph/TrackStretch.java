/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.graph;

import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.ReversedPath;
import net.zagdrath.arcforge.railroading.track.geom.StraightPath;
import net.zagdrath.arcforge.railroading.track.geom.TrackPath;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// The track either side of a position, followed through the graph as one line: what a piece of stock stands on. Places
// on it are measured in blocks from the position, forward (the way the position faces) positive. Each way it goes on
// through every vertex by the route a train would take (TrackGraph.route, so as the switches are set) until it's long
// enough or the track ends.
public final class TrackStretch {
    // The most edges followed each way: far more than any stock reaches over, and a stop for a graph gone wrong.
    private static final int MAX_LEGS = 256;

    // One edge of the stretch, followed forward: the route from the node end at pos facing dir, which starts at start
    // along the stretch.
    private record Piece(BlockPos pos, Dir8 dir, TrackGraph.Route route, double start) {
        double end() {
            return start + route.path().length();
        }
    }

    private final List<Piece> pieces;

    private TrackStretch(List<Piece> pieces) {
        this.pieces = pieces;
    }

    // The stretch around a position: at least behind blocks back from it and ahead blocks on, less where the track ends
    // first. Null when the position isn't on track the graph has.
    public static @Nullable TrackStretch around(TrackGraph graph, TrackPosition at, double behind, double ahead) {
        TrackGraph.Route here = graph.locate(at);
        if (here == null) {
            return null;
        }
        List<Piece> pieces = new ArrayList<>();
        Piece first = new Piece(at.pos(), at.dir(), here, -at.s());
        pieces.add(first);
        Piece last = first;
        for (int legs = 0; last.end() < ahead && legs < MAX_LEGS; legs++) {
            BlockPos from = last.route().far();
            Dir8 dir = last.route().farDir().opposite();
            TrackGraph.Route next = graph.route(from, dir);
            if (next == null) {
                break;
            }
            last = new Piece(from, dir, next, last.end());
            pieces.add(last);
        }
        Piece head = first;
        for (int legs = 0; head.start() > -behind && legs < MAX_LEGS; legs++) {
            // The way back from the head's start, turned round to face forward.
            TrackGraph.Route back = graph.route(head.pos(), head.dir().opposite());
            if (back == null) {
                break;
            }
            TrackGraph.Route forward = new TrackGraph.Route(reversed(back.path()), head.pos(), head.dir().opposite());
            head = new Piece(back.far(), back.farDir(), forward, head.start() - back.path().length());
            pieces.addFirst(head);
        }
        return new TrackStretch(pieces);
    }

    private static TrackPath reversed(TrackPath path) {
        return switch (path) {
            case StraightPath straight -> new StraightPath(straight.positionAt(straight.length()), straight.dir().scale(-1), straight.length());
            case ReversedPath reversed -> reversed.path();
            default -> new ReversedPath(path);
        };
    }

    // How far the stretch reaches back (zero or less) and on (zero or more).
    public double min() {
        return pieces.getFirst().start();
    }

    public double max() {
        return pieces.getLast().end();
    }

    // The point d blocks along, on the centre line at the bottom of the rails; d is kept within the stretch.
    public Vec3d positionAt(double d) {
        Piece piece = pieceAt(d);
        return piece.route().path().positionAt(d - piece.start());
    }

    // The unit direction forward d blocks along, climbing included.
    public Vec3d tangentAt(double d) {
        Piece piece = pieceAt(d);
        return piece.route().path().tangentAt(Math.clamp(d - piece.start(), 0, piece.route().path().length()));
    }

    // The place d blocks along as a position of its own, facing forward.
    public TrackPosition at(double d) {
        Piece piece = pieceAt(d);
        TrackPath path = piece.route().path();
        double s = Math.clamp(d - piece.start(), 0, path.length());
        if (!(path instanceof StraightPath)) {
            return TrackPosition.curve(piece.pos(), piece.dir(), piece.route().far(), piece.route().farDir(), s);
        }
        double step = piece.dir().stepLength();
        int steps = (int) Math.round(path.length() / step);
        int k = Math.min(steps, (int) Math.floor(s / step + 1e-9));
        return TrackPosition.straight(TrackNodes.step(piece.pos(), piece.dir(), k), piece.dir(), Math.max(0, s - k * step));
    }

    // The piece d is on: where two meet, the one behind.
    private Piece pieceAt(double d) {
        for (Piece piece : pieces) {
            if (d <= piece.end()) {
                return piece;
            }
        }
        return pieces.getLast();
    }
}
