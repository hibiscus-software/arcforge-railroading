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
// on it are measured in blocks from the position, forward (the way the position faces) positive.
//
// Ahead of the position it goes on through every vertex by the route a train would take (TrackGraph.route, so as the
// switches are set), until it's long enough or the track ends. Behind it does the same, except that it can be given the
// places a train's wheels already are (through): then it goes back by way of them, whatever the switches behind the
// front wheel say now. A train that has taken a turnout stays on the route it took when the switch is thrown under it.
public final class TrackStretch {
    // The most edges followed each way: far more than any train reaches over, and a stop for a graph gone wrong.
    private static final int MAX_LEGS = 256;
    // How many vertices past a junction a wheel is looked for, to tell which way back leads to it.
    private static final int SEARCH_DEPTH = 6;

    // One edge of the stretch, followed forward: the route from the node end at pos facing dir, which starts at start
    // along the stretch.
    private record Piece(BlockPos pos, Dir8 dir, TrackGraph.Route route, double start) {
        double end() {
            return start + route.path().length();
        }

        // Whether a position facing forward is on this edge.
        boolean has(TrackPosition position) {
            if (position.dir() != dir) {
                return false;
            }
            if (!(route.path() instanceof StraightPath)) {
                return position.pos().equals(pos)
                        && position.curve().map(curve -> curve.to().equals(route.far()) && curve.toDir() == route.farDir()).orElse(false);
            }
            if (position.curve().isPresent() || position.pos().getY() != pos.getY()) {
                return false;
            }
            int dx = position.pos().getX() - pos.getX(), dz = position.pos().getZ() - pos.getZ();
            int k = dir.stepX() != 0 ? dx / dir.stepX() : dz / dir.stepZ();
            int steps = (int) Math.round(route.path().length() / dir.stepLength());
            return k >= 0 && k <= steps && dx == k * dir.stepX() && dz == k * dir.stepZ();
        }
    }

    private final List<Piece> pieces;

    private TrackStretch(List<Piece> pieces) {
        this.pieces = pieces;
    }

    // The stretch around a position: at least behind blocks back from it and ahead blocks on, less where the track ends
    // first. Null when the position isn't on track the graph has.
    public static @Nullable TrackStretch around(TrackGraph graph, TrackPosition at, double behind, double ahead) {
        return through(graph, List.of(at), behind, ahead);
    }

    // The stretch through the places a train's wheels are, from the front one back, each facing forward: measured from
    // the first, and going back by way of the others for as far as it goes (behind should take in the train's length).
    // Null when the first isn't on track the graph has.
    public static @Nullable TrackStretch through(TrackGraph graph, List<TrackPosition> positions, double behind, double ahead) {
        TrackPosition at = positions.getFirst();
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
        // The first of the positions the stretch hasn't reached back to yet.
        int next = 1;
        for (int legs = 0; legs < MAX_LEGS; legs++) {
            while (next < positions.size() && head.has(positions.get(next))) {
                next++;
            }
            if (head.start() <= -behind) {
                break;
            }
            // The way back from the head's start: towards the next wheel when there is one, as a train would go when
            // there isn't.
            BlockPos from = head.pos();
            Dir8 back = head.dir().opposite();
            TrackGraph.Route route = next < positions.size() ? toward(graph, from, back, positions.get(next), SEARCH_DEPTH) : null;
            if (route == null) {
                route = graph.route(from, back);
            }
            if (route == null) {
                break;
            }
            head = facing(route, from, back, head.start() - route.path().length());
            pieces.addFirst(head);
        }
        return new TrackStretch(pieces);
    }

    // A route followed back from the node end (from, back), as the piece of the stretch it makes: turned round to face
    // forward, ending where it began.
    private static Piece facing(TrackGraph.Route route, BlockPos from, Dir8 back, double start) {
        return new Piece(route.far(), route.farDir(), new TrackGraph.Route(reversed(route.path()), from, back), start);
    }

    // Of the ways back from the node end (from, back), the one a position is on, or that leads to it within depth more
    // vertices. Null when none does.
    private static TrackGraph.@Nullable Route toward(TrackGraph graph, BlockPos from, Dir8 back, TrackPosition position, int depth) {
        List<TrackGraph.Route> routes = graph.routes(from, back);
        for (TrackGraph.Route route : routes) {
            if (facing(route, from, back, 0).has(position)) {
                return route;
            }
        }
        if (depth > 0) {
            for (TrackGraph.Route route : routes) {
                if (toward(graph, route.far(), route.farDir().opposite(), position, depth - 1) != null) {
                    return route;
                }
            }
        }
        return null;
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
