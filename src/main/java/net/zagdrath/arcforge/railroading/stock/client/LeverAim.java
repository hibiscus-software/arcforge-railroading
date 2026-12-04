/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock.client;

import java.util.List;
import java.util.function.ToDoubleFunction;

import org.jspecify.annotations.Nullable;

import net.zagdrath.arcforge.railroading.stock.StockCollision;
import net.zagdrath.arcforge.railroading.stock.StockDefinition;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// Which of the handles on a control stand a look is on. The handles stand close together, one above another, each a
// thin arm at a slant: the boxes round them overlap, so a handle is found by its own shape, the faces of its model
// where they stand now, swung about its shaft and slid as far as its control is set.
// - A look that meets a handle's faces is on that handle: the first it meets, which is the one seen under the
//   crosshair.
// - A look that meets none is on the handle it passes nearest, if it passes within the margin handles are given to
//   make so thin a thing easier to aim at. Between two handles it's on the nearer.
// However the stand is laid out, and wherever its handles are set, the handle found is the one looked at.
// Pure Java, so the game tests can aim at a model on a server.
public final class LeverAim {
    // A handle a look is on: its place among the definition's handles, and how far along the look it is, in blocks.
    public record Aim(int lever, double at) {}

    // Lengths under this are nothing, in blocks.
    private static final double TINY = 1e-9;

    private LeverAim() {}

    // The handle a look is on, or null when it's on none. The look is a ray in the body's own space, in blocks: from a
    // point, a unit way, as far as reach. levers are the definition's handles and pieces their models, in the same
    // order; shares says how far each stands from its first place to its last, 0 to 1. margin is how near a look that
    // misses every handle has to pass one to be on it, in blocks.
    public static @Nullable Aim find(List<StockDefinition.Lever> levers, List<StockModel.Piece> pieces, ToDoubleFunction<StockDefinition.Lever> shares, Vec3d from,
            Vec3d way, double reach, double margin) {
        int met = -1, passed = -1;
        double metAt = Double.POSITIVE_INFINITY, passedBy = Double.POSITIVE_INFINITY, passedAt = Double.POSITIVE_INFINITY;
        for (int i = 0; i < levers.size() && i < pieces.size(); i++) {
            StockDefinition.Lever lever = levers.get(i);
            StockModel.Piece piece = pieces.get(i);
            StockCollision.Box bounds = piece.bounds();
            if (bounds == null) {
                continue;
            }
            // The handle as it stands is its model turned and then slid; the look is slid and turned back the other way
            // instead.
            double share = shares.applyAsDouble(lever), angle = Math.toRadians(lever.angle(share));
            Vec3d pivot = new Vec3d(lever.pivotX() * StockDefinition.PX, 0, lever.pivotZ() * StockDefinition.PX);
            Vec3d start = turned(from.subtract(lever.slid(share).scale(StockDefinition.PX)).subtract(pivot), -angle).add(pivot), along = turned(way, -angle);
            // Nowhere near it: not worth going through its faces.
            StockCollision.Box about = new StockCollision.Box(bounds.minX() - margin, bounds.minY() - margin, bounds.minZ() - margin, bounds.maxX() + margin,
                    bounds.maxY() + margin, bounds.maxZ() + margin);
            if (StockCollision.enters(about, start, along) > reach) {
                continue;
            }
            for (StockModel.Mesh mesh : piece.meshes()) {
                float[] v = mesh.vertices();
                for (int quad = 0; quad + 4 * StockModel.STRIDE <= v.length; quad += 4 * StockModel.STRIDE) {
                    double[] near = nearest(v, quad, start, along, reach);
                    if (near[0] <= TINY) {
                        if (near[1] < metAt) {
                            met = i;
                            metAt = near[1];
                        }
                    } else if (near[0] <= margin && (near[0] < passedBy || near[0] == passedBy && near[1] < passedAt)) {
                        passed = i;
                        passedBy = near[0];
                        passedAt = near[1];
                    }
                }
            }
        }
        return met >= 0 ? new Aim(met, metAt) : passed >= 0 ? new Aim(passed, passedAt) : null;
    }

    // A point or a direction turned about the upright, anticlockwise seen from above (as a handle's swing is measured).
    private static Vec3d turned(Vec3d v, double angle) {
        double cos = Math.cos(angle), sin = Math.sin(angle);
        return new Vec3d(v.x() * cos + v.z() * sin, v.y(), -v.x() * sin + v.z() * cos);
    }

    // How near a look passes one of a mesh's faces, the quad whose vertices start at quad, and how far along the look
    // that is: nothing when the look goes through the face. Its corners are in order (a triangle's last one twice). A
    // face of four is the two triangles it's drawn as, its first corner and its third in both: its corners are rounded
    // off, so it isn't quite flat, and a look that just catches its edge has to catch it as it's drawn.
    private static double[] nearest(float[] v, int quad, Vec3d from, Vec3d way, double reach) {
        Vec3d[] corners = new Vec3d[4];
        int count = 0;
        for (int corner = 0; corner < 4; corner++) {
            int at = quad + corner * StockModel.STRIDE;
            Vec3d next = new Vec3d(v[at], v[at + 1], v[at + 2]);
            if (count == 0 || next.distanceTo(corners[count - 1]) > TINY && next.distanceTo(corners[0]) > TINY) {
                corners[count++] = next;
            }
        }
        if (count < 4) {
            return nearest(corners, count, from, way, reach);
        }
        double[] first = nearest(corners, 3, from, way, reach), second = nearest(new Vec3d[] {corners[0], corners[2], corners[3]}, 3, from, way, reach);
        return second[0] < first[0] - TINY || second[0] <= first[0] + TINY && second[1] < first[1] ? second : first;
    }

    // How near a look passes a flat, convex face with its corners in order, and how far along the look that is. The
    // nearest the two come is where the look crosses the face; or, when it doesn't, at one of the look's ends, over the
    // face; or between the look and one of the face's edges.
    private static double[] nearest(Vec3d[] corners, int count, Vec3d from, Vec3d way, double reach) {
        Vec3d end = from.add(way.scale(reach));
        double[] best = {Double.POSITIVE_INFINITY, 0};
        // The face's normal, by Newell's method.
        double nx = 0, ny = 0, nz = 0;
        for (int i = 0; i < count; i++) {
            Vec3d a = corners[i], b = corners[(i + 1) % count];
            nx += (a.y() - b.y()) * (a.z() + b.z());
            ny += (a.z() - b.z()) * (a.x() + b.x());
            nz += (a.x() - b.x()) * (a.y() + b.y());
        }
        Vec3d normal = new Vec3d(nx, ny, nz);
        if (count >= 3 && normal.length() > TINY * TINY) {
            normal = normal.normalize();
            double before = from.subtract(corners[0]).dot(normal), after = end.subtract(corners[0]).dot(normal);
            if (before * after <= 0 && before != after) {
                double at = before / (before - after) * reach;
                if (over(corners, count, normal, from.add(way.scale(at)))) {
                    return new double[] {0, at};
                }
            }
            if (over(corners, count, normal, from)) {
                best = new double[] {Math.abs(before), 0};
            }
            if (Math.abs(after) < best[0] && over(corners, count, normal, end)) {
                best = new double[] {Math.abs(after), reach};
            }
        }
        // (Of two edges it comes as near, the one it comes to first: a look along the face itself touches two.)
        for (int i = 0; i < count && count >= 2; i++) {
            double[] edge = nearest(from, way, reach, corners[i], corners[(i + 1) % count]);
            if (edge[0] < best[0] - TINY || edge[0] <= best[0] + TINY && edge[1] < best[1]) {
                best = edge;
            }
        }
        return best;
    }

    // Whether a point is over a face, seen along its normal: inside every one of its edges.
    private static boolean over(Vec3d[] corners, int count, Vec3d normal, Vec3d point) {
        for (int i = 0; i < count; i++) {
            Vec3d a = corners[i], edge = corners[(i + 1) % count].subtract(a), to = point.subtract(a);
            double side = (edge.y() * to.z() - edge.z() * to.y()) * normal.x() + (edge.z() * to.x() - edge.x() * to.z()) * normal.y()
                    + (edge.x() * to.y() - edge.y() * to.x()) * normal.z();
            if (side < -TINY) {
                return false;
            }
        }
        return true;
    }

    // How near a look passes an edge, from a to b, and how far along the look that is: the nearest two points of the two
    // lengths.
    private static double[] nearest(Vec3d from, Vec3d way, double reach, Vec3d a, Vec3d b) {
        Vec3d look = way.scale(reach), edge = b.subtract(a), apart = from.subtract(a);
        double lookSquare = look.dot(look), edgeSquare = edge.dot(edge), edgeApart = edge.dot(apart);
        double s, t;
        if (lookSquare <= TINY && edgeSquare <= TINY) {
            s = t = 0;
        } else if (lookSquare <= TINY) {
            s = 0;
            t = Math.clamp(edgeApart / edgeSquare, 0, 1);
        } else {
            double lookApart = look.dot(apart);
            if (edgeSquare <= TINY) {
                t = 0;
                s = Math.clamp(-lookApart / lookSquare, 0, 1);
            } else {
                double both = look.dot(edge), cross = lookSquare * edgeSquare - both * both;
                s = cross > TINY * TINY ? Math.clamp((both * edgeApart - lookApart * edgeSquare) / cross, 0, 1) : 0;
                t = (both * s + edgeApart) / edgeSquare;
                if (t < 0) {
                    t = 0;
                    s = Math.clamp(-lookApart / lookSquare, 0, 1);
                } else if (t > 1) {
                    t = 1;
                    s = Math.clamp((both - lookApart) / lookSquare, 0, 1);
                }
            }
        }
        return new double[] {from.add(look.scale(s)).distanceTo(a.add(edge.scale(t))), s * reach};
    }
}
