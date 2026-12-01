/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.client;

import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// A switch stand: the hand-thrown kind that sits beside a switch's points on its two head ties, which reach out from
// under the track to carry it (TurnoutMesher draws those, and the throw rod from the stand to the blades). As a real low
// stand is built:
// - a bed on the head ties: a flange along each tie and three bars across both (one right under the pedestal), bolted
//   where they cross;
// - standing on them, a round cast pedestal (the gearbox), flared at its foot, with a stepped cap and the collar the
//   spindle comes out of;
// - on its outer side the lever's round hub; the yellow hand lever, one bent frame (a triangle: the bar, a crossbar at
//   its end to hold, and a brace back to the hub), swings over through a half circle in the plane along the track to throw the switch, and rests on a keeper
//   post on a flange at either end of its swing;
// - on its inner side the crank, with the clevis pin the throw rod hangs on;
// - up the spindle, the target: two discs crossed at right angles (a + seen from above), green one and red the other, so
//   a train sees one face on and the other edge on; a quarter turn as the lever goes over swaps them.
//
// Every face shows the textures' grain at 1 texel per px, and no less than MIN_SPAN texels across, so even the smallest
// parts aren't one flat tone. Sizes in px, in the stand's frame: x out from the track, y up from the ground, z along the
// track. The head ties lie across it at z = -6 and 6.
public final class SwitchStandMesher {
    private static final double PX = 1 / 16.0;
    private static final double TIE_TOP = 1.9;
    private static final double FLANGE_TOP = TIE_TOP + 0.8;
    // The bed's bars across the ties, where each is (out from the middle, in order), and how wide, px: one either side and
    // one down the middle, right under the pedestal.
    private static final double[] BED_BARS = {-4.7, 0, 4.7};
    private static final double BED_BAR_WIDTH = 1.6;
    // The pedestal: its flared foot's top, its body's radius and top, and its cap's top.
    private static final double FOOT_TOP = FLANGE_TOP + 1.0, BODY = 3.2, BODY_TOP = 9.4, CAP_TOP = 11.0;
    // The lever's pivot, how far it reaches and how far below level it rests at either end of its swing (degrees).
    private static final double PIVOT_X = 5.0, PIVOT_Y = 7.0;
    private static final double LEVER = 13;
    private static final double REST = 15;
    // The hand hold's frame: the bar's and the loop's half thickness, px.
    private static final double BAR = 0.6;
    // The spindle's top, and the target's middle on it and its discs' radius.
    private static final double SPINDLE_TOP = 22.4;
    private static final double TARGET_Y = 18.6;
    private static final double DISC = 3.4;
    private static final int DISC_SIDES = 20;
    // The least a face's texture spans, texels: below it a face would show one or two flat tones.
    private static final double MIN_SPAN = 3;
    // Where the crank's clevis pin is, out from the stand's middle (towards the track): TurnoutMesher's throw rod ends here.
    static final double CRANK = 5.2;

    private SwitchStandMesher() {}

    // The stand on the ground at at (at rail-bottom height, as track paths are), along the track (forward) and out from
    // it (out, square to forward); its lever thrown lever of the way over (0 to 1), its target turned the same.
    public static TrackMesher.Mesh mesh(Vec3d at, Vec3d forward, Vec3d out, double lever, Vec3d origin) {
        return mesh(at, forward, out, lever, lever, origin);
    }

    // The same with the target turned target of the way (0: green along the track, 1: red), apart from the lever.
    public static TrackMesher.Mesh mesh(Vec3d at, Vec3d forward, Vec3d out, double lever, double target, Vec3d origin) {
        TrackMesher.Builder builder = new TrackMesher.Builder(origin);
        TrackMesher.Frame ground = TrackMesher.Frame.at(at, forward);
        // Built in a frame whose x is out from the track: the track frame's across, turned round when it's on the left.
        boolean left = out.dot(ground.a()) < 0;
        TrackMesher.Frame frame = left ? new TrackMesher.Frame(ground.origin(), ground.a().scale(-1), ground.u(), ground.f().scale(-1)) : ground;
        Vec3d x = frame.a(), y = frame.u(), z = frame.f();

        // The bed it stands on: a flange along each head tie, and three bars across both ties (bridging the gap between them
        // under the pedestal), bolted through where they cross. Each flange is laid in pieces between
        // the bars, so nothing overlaps.
        for (double tie : new double[] {-6, 6}) {
            double from = -6.5;
            for (double bar : BED_BARS) {
                box(builder, frame, from, bar - BED_BAR_WIDTH / 2, TIE_TOP, FLANGE_TOP, tie - 1.8, tie + 1.8, TrackMesher.Texture.IRON);
                from = bar + BED_BAR_WIDTH / 2;
            }
            box(builder, frame, from, 7.5, TIE_TOP, FLANGE_TOP, tie - 1.8, tie + 1.8, TrackMesher.Texture.IRON);
        }
        for (double bar : BED_BARS) {
            box(builder, frame, bar - BED_BAR_WIDTH / 2, bar + BED_BAR_WIDTH / 2, TIE_TOP, FLANGE_TOP, -8.6, 8.6, TrackMesher.Texture.IRON);
            for (double tie : new double[] {-6, 6}) {
                cylinder(builder, frame.point(bar, FLANGE_TOP, tie), y, x, z, 0.75, 0.7, 6, TrackMesher.Texture.STEEL);
            }
        }
        // The pedestal: its flared foot across both flanges, its body, its stepped cap and the spindle's collar.
        cylinder(builder, frame.point(0, FLANGE_TOP, 0), y, x, z, 4.4, FOOT_TOP - FLANGE_TOP, 16, TrackMesher.Texture.IRON);
        cylinder(builder, frame.point(0, FOOT_TOP, 0), y, x, z, BODY, BODY_TOP - FOOT_TOP, 14, TrackMesher.Texture.IRON);
        cylinder(builder, frame.point(0, BODY_TOP, 0), y, x, z, 2.6, 0.8, 12, TrackMesher.Texture.IRON);
        cylinder(builder, frame.point(0, BODY_TOP + 0.8, 0), y, x, z, 1.6, CAP_TOP - BODY_TOP - 0.8, 10, TrackMesher.Texture.IRON);
        // The lever's hub: a round boss out of the pedestal's side.
        cylinder(builder, frame.point(BODY - 0.4, PIVOT_Y, 0), x, y, z.scale(-1), 1.8, PIVOT_X - BODY + 0.4, 12, TrackMesher.Texture.IRON);
        // The keepers the lever rests on, at either end of its swing, on the flanges.
        double keeperZ = 6.4, keeperTop = PIVOT_Y - keeperZ * Math.tan(Math.toRadians(REST)) - BAR;
        for (double side : new double[] {-1, 1}) {
            box(builder, frame, PIVOT_X + 0.5, PIVOT_X + 2.3, FLANGE_TOP, keeperTop, side * keeperZ - 0.7, side * keeperZ + 0.7,
                    TrackMesher.Texture.IRON);
        }
        // The crank on the inner side, and the clevis pin the throw rod hangs on.
        box(builder, frame, -CRANK - 0.9, -BODY + 0.4, FOOT_TOP, FOOT_TOP + 1.0, -0.9, 0.9, TrackMesher.Texture.IRON);
        cylinder(builder, frame.point(-CRANK, 0.4, 0), y, x, z, 0.45, FOOT_TOP + 1.3 - 0.4, 6, TrackMesher.Texture.STEEL);

        // The spindle, turning with the target, and its cap.
        double turn = Math.toRadians(90 * target);
        Vec3d spinA = x.scale(Math.cos(turn)).add(z.scale(Math.sin(turn)));
        Vec3d spinF = x.scale(-Math.sin(turn)).add(z.scale(Math.cos(turn)));
        cylinder(builder, frame.point(0, CAP_TOP, 0), y, spinA, spinF, 0.6, SPINDLE_TOP - CAP_TOP, 8, TrackMesher.Texture.STEEL);
        cylinder(builder, frame.point(0, SPINDLE_TOP, 0), y, spinA, spinF, 0.9, 0.5, 8, TrackMesher.Texture.STEEL);
        // The target: green across the track (facing along it), red along it; a quarter turn swaps them.
        Vec3d centre = frame.point(0, TARGET_Y, 0);
        disc(builder, centre, spinA, y, spinF, TrackMesher.Texture.PAINT_GREEN);
        disc(builder, centre, spinF, y, spinA, TrackMesher.Texture.PAINT_RED);

        // The lever: swung about the pivot in the stand's y-z plane, from lying towards -z (0) over to +z (1).
        double angle = Math.toRadians(-REST + (180 + 2 * REST) * lever);
        Vec3d along = z.scale(-Math.cos(angle)).add(y.scale(Math.sin(angle)));
        Vec3d up = z.scale(Math.sin(angle)).add(y.scale(Math.cos(angle)));
        Vec3d pivot = frame.point(PIVOT_X + 1.2, PIVOT_Y, 0);
        // Its eye round the pin, then the frame, a triangle: the bar out from the eye, a short crossbar across its end (the
        // hand hold), and a straight brace back to the eye.
        cylinder(builder, frame.point(PIVOT_X, PIVOT_Y, 0), x, y, z.scale(-1), 1.3, 1.6, 12, TrackMesher.Texture.PAINT_YELLOW);
        Vec3d outward = x;
        // (The brace meets the eye clear of the bar, so the frame's inside never folds over itself.)
        double[][] path = {{0, 0.4}, {0, LEVER}, {4.8, LEVER}, {2.6, 1.2}};
        Vec3d[] points = new Vec3d[path.length];
        for (int k = 0; k < path.length; k++) {
            points[k] = pivot.add(outward.scale(path[k][0] * PX)).add(along.scale(path[k][1] * PX));
        }
        frameLoop(builder, points, up, BAR, TrackMesher.Texture.PAINT_YELLOW);
        return builder.build(new Vec3d[] {at}, new double[0]);
    }

    private static void box(TrackMesher.Builder builder, TrackMesher.Frame frame, double x0, double x1, double y0, double y1, double z0, double z1,
            TrackMesher.Texture texture) {
        builder.box(frame, x0, x1, y0, y1, z0, z1, texture, texture, 0);
    }

    // A closed frame of square bar (half px thick each way) through points (in a plane square to up), swept as one
    // piece with mitred corners: each corner's section lies on the line halving its angle, so neighbouring lengths meet
    // exactly, with no overlap and no gap.
    private static void frameLoop(TrackMesher.Builder builder, Vec3d[] points, Vec3d up, double half, TrackMesher.Texture texture) {
        int n = points.length;
        // Which way round the loop goes, to know which side of each length is outside.
        Vec3d centroid = Vec3d.ZERO;
        for (Vec3d p : points) {
            centroid = centroid.add(p.scale(1.0 / n));
        }
        Vec3d[] outside = new Vec3d[n];
        for (int k = 0; k < n; k++) {
            Vec3d d = points[(k + 1) % n].subtract(points[k]).normalize();
            Vec3d side = TrackMesher.cross(d, up).normalize();
            Vec3d mid = points[k].add(points[(k + 1) % n]).scale(0.5);
            outside[k] = side.dot(mid.subtract(centroid)) >= 0 ? side : side.scale(-1);
        }
        // Each corner's mitre: outward along the line halving it, far enough that the bar keeps its thickness.
        Vec3d[] outer = new Vec3d[n], inner = new Vec3d[n];
        for (int k = 0; k < n; k++) {
            Vec3d before = outside[(k + n - 1) % n], after = outside[k];
            Vec3d mitre = before.add(after).normalize();
            double reach = half * PX / Math.max(0.2, mitre.dot(after));
            outer[k] = points[k].add(mitre.scale(reach));
            inner[k] = points[k].add(mitre.scale(-reach));
        }
        Vec3d lift = up.scale(half * PX);
        double run = 0;
        for (int k = 0; k < n; k++) {
            int m = (k + 1) % n;
            double length = Math.max(MIN_SPAN, points[m].subtract(points[k]).length() / PX);
            double u0 = run % 16;
            if (u0 + length > 16) {
                u0 = Math.max(0, 16 - length);
            }
            double u1 = Math.min(16, u0 + length), span = Math.max(MIN_SPAN, 2 * half);
            double[][] uv = {{u0, 0}, {u1, 0}, {u1, span}, {u0, span}};
            Vec3d d = points[m].subtract(points[k]).normalize();
            // Outside, inside, top, bottom.
            builder.face(new Vec3d[] {outer[k].subtract(lift), outer[m].subtract(lift), outer[m].add(lift), outer[k].add(lift)}, uv, outside[k], texture, 0);
            builder.face(new Vec3d[] {inner[k].add(lift), inner[m].add(lift), inner[m].subtract(lift), inner[k].subtract(lift)}, uv,
                    outside[k].scale(-1), texture, 0);
            builder.face(new Vec3d[] {inner[k].add(lift), outer[k].add(lift), outer[m].add(lift), inner[m].add(lift)}, uv, up, texture, 0);
            builder.face(new Vec3d[] {outer[k].subtract(lift), inner[k].subtract(lift), inner[m].subtract(lift), outer[m].subtract(lift)}, uv,
                    up.scale(-1), texture, 0);
            run += length;
            if (d.length() == 0) {
                break;
            }
        }
    }

    // A round part (sides faceted): from base along axis for length px, radius px round; e1 and e2 square to the axis
    // and each other. Its sides and its far end are drawn, its sides unrolled at 1 texel per px (each facet at least
    // MIN_SPAN texels round, so a thin part still shows its grain), its end at 1:1 (at least MIN_SPAN across).
    private static void cylinder(TrackMesher.Builder builder, Vec3d base, Vec3d axis, Vec3d e1, Vec3d e2, double radius, double length, int sides,
            TrackMesher.Texture texture) {
        Vec3d top = base.add(axis.scale(length * PX));
        Vec3d[] ring = new Vec3d[sides], dirs = new Vec3d[sides];
        for (int k = 0; k < sides; k++) {
            double t = 2 * Math.PI * k / sides;
            dirs[k] = e1.scale(Math.cos(t)).add(e2.scale(Math.sin(t)));
            ring[k] = dirs[k].scale(radius * PX);
        }
        double facet = Math.max(MIN_SPAN, 2 * Math.PI * radius / sides), tall = Math.min(16, Math.max(MIN_SPAN, length));
        double capScale = Math.max(1, MIN_SPAN / (2 * radius));
        for (int k = 0; k < sides; k++) {
            int n = (k + 1) % sides;
            Vec3d normal = dirs[k].add(dirs[n]).normalize();
            double u0 = (k * facet) % 16;
            if (u0 + facet > 16) {
                u0 = 16 - facet;
            }
            builder.face(new Vec3d[] {base.add(ring[k]), base.add(ring[n]), top.add(ring[n]), top.add(ring[k])},
                    new double[][] {{u0, tall}, {u0 + facet, tall}, {u0 + facet, 0}, {u0, 0}}, normal, texture, 0);
            builder.face(new Vec3d[] {top, top.add(ring[k]), top.add(ring[n]), top.add(ring[n])},
                    new double[][] {{8, 8}, uv(ring[k], e1, e2, capScale), uv(ring[n], e1, e2, capScale), uv(ring[n], e1, e2, capScale)}, axis,
                    texture, 0);
        }
    }

    private static double[] uv(Vec3d offset, Vec3d e1, Vec3d e2, double scale) {
        return new double[] {8 + offset.dot(e1) / PX * scale, 8 + offset.dot(e2) / PX * scale};
    }

    // A target disc round centre in the plane of e1 (across) and e2 (up), facing ±normal, DISC px round and a little
    // thick; its faces at 1:1 and its rim unrolled round it, all in its colour.
    private static void disc(TrackMesher.Builder builder, Vec3d centre, Vec3d e1, Vec3d e2, Vec3d normal, TrackMesher.Texture texture) {
        double thickness = 0.4 * PX;
        Vec3d[] front = new Vec3d[DISC_SIDES], back = new Vec3d[DISC_SIDES];
        double[][] uv = new double[DISC_SIDES][];
        for (int k = 0; k < DISC_SIDES; k++) {
            double t = 2 * Math.PI * k / DISC_SIDES;
            Vec3d r = e1.scale(DISC * PX * Math.cos(t)).add(e2.scale(DISC * PX * Math.sin(t)));
            front[k] = centre.add(r).add(normal.scale(thickness / 2));
            back[k] = centre.add(r).add(normal.scale(-thickness / 2));
            uv[k] = new double[] {8 + DISC * Math.cos(t), 8 - DISC * Math.sin(t)};
        }
        Vec3d frontCentre = centre.add(normal.scale(thickness / 2)), backCentre = centre.add(normal.scale(-thickness / 2));
        double[] mid = {8, 8};
        double arc = Math.max(MIN_SPAN, 2 * Math.PI * DISC / DISC_SIDES);
        for (int k = 0; k < DISC_SIDES; k++) {
            int n = (k + 1) % DISC_SIDES;
            builder.face(new Vec3d[] {frontCentre, front[k], front[n], front[n]}, new double[][] {mid, uv[k], uv[n], uv[n]}, normal, texture, 0);
            builder.face(new Vec3d[] {backCentre, back[n], back[k], back[k]}, new double[][] {mid, uv[n], uv[k], uv[k]}, normal.scale(-1), texture, 0);
            double t = 2 * Math.PI * (k + 0.5) / DISC_SIDES;
            Vec3d outward = e1.scale(Math.cos(t)).add(e2.scale(Math.sin(t)));
            double u0 = (k * arc) % (16 - arc);
            builder.face(new Vec3d[] {front[k], back[k], back[n], front[n]}, new double[][] {{u0, 0}, {u0, MIN_SPAN}, {u0 + arc, MIN_SPAN}, {u0 + arc, 0}},
                    outward, texture, 0);
        }
    }
}
