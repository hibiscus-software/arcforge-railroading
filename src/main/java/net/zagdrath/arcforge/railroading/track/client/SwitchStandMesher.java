/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.client;

import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// A switch stand: the hand-thrown kind that sits beside a switch's points on its two head ties, which reach out from
// under the track to carry it (TurnoutMesher draws those, and the throw rod from the stand to the blades). As a real low
// stand is built:
// - a foot flange on each head tie, bolted down at both ends, and a bed casting across them;
// - on the bed, a round gearbox with a stepped cap, the spindle coming out of its top;
// - on its outer side the lever's round hub; the yellow hand lever swings over through a half circle in the plane along
//   the track to throw the switch, and rests on a keeper post on the flange at either end of its swing;
// - on its inner side the crank, with the clevis pin the throw rod hangs on;
// - up the spindle, the target: two discs crossed at right angles (a + seen from above), green one and red the other, so
//   a train sees one face on and the other edge on; a quarter turn as the lever goes over swaps them.
//
// Sizes in px, in the stand's frame: x out from the track, y up from the ground, z along the track. The head ties lie
// across it at z = -6 and 6.
public final class SwitchStandMesher {
    private static final double PX = 1 / 16.0;
    private static final double TIE_TOP = 1.9;
    // The bed casting's top, the gearbox's top and the cap's.
    private static final double BED = TIE_TOP + 1.8, BOX_TOP = 5.8, CAP_TOP = 7.2;
    // The lever's pivot, how far it reaches and how far below level it rests at either end of its swing (degrees).
    private static final double PIVOT_X = 4.8, PIVOT_Y = 4.6;
    private static final double LEVER = 13;
    private static final double REST = 6;
    // The spindle's top, and the target's middle on it and its discs' radius.
    private static final double SPINDLE_TOP = 22.4;
    private static final double TARGET_Y = 18.6;
    private static final double DISC = 3.4;
    private static final int DISC_SIDES = 20;
    // Where the crank's clevis pin is, out from the stand's middle (towards the track): TurnoutMesher's throw rod ends here.
    static final double CRANK = 5.2;

    private SwitchStandMesher() {}

    // The stand on the ground at at (at rail-bottom height, as track paths are), along the track (forward) and out from
    // it (out, square to forward); its lever thrown lever of the way over (0 to 1), its target turned the same.
    public static TrackMesher.Mesh mesh(Vec3d at, Vec3d forward, Vec3d out, double lever, Vec3d origin) {
        TrackMesher.Builder builder = new TrackMesher.Builder(origin);
        TrackMesher.Frame ground = TrackMesher.Frame.at(at, forward);
        // Built in a frame whose x is out from the track: the track frame's across, turned round when it's on the left.
        boolean left = out.dot(ground.a()) < 0;
        TrackMesher.Frame frame = left ? new TrackMesher.Frame(ground.origin(), ground.a().scale(-1), ground.u(), ground.f().scale(-1)) : ground;

        // Foot flanges on the head ties, each bolted at both ends, and the bed casting across them.
        for (double z : new double[] {-6, 6}) {
            box(builder, frame, -6.5, 6.5, TIE_TOP, TIE_TOP + 0.8, z - 1.8, z + 1.8, TrackMesher.Texture.IRON);
            for (double x : new double[] {-5.3, 5.3}) {
                cylinder(builder, frame.point(x, TIE_TOP + 0.8, z), frame.u(), frame.a(), frame.f(), 0.7, 0.6, 6, TrackMesher.Texture.STEEL);
            }
        }
        box(builder, frame, -4.2, 4.2, TIE_TOP + 0.8, BED, -7, 7, TrackMesher.Texture.IRON);
        // Ribs down the bed's sides, from the gearbox out to the flanges.
        for (double x : new double[] {-4.2, 3.6}) {
            box(builder, frame, x, x + 0.6, BED, BED + 0.8, -6.5, 6.5, TrackMesher.Texture.IRON);
        }
        // The gearbox and its stepped cap, round, and the collar the spindle turns in.
        cylinder(builder, frame.point(0, BED, 0), frame.u(), frame.a(), frame.f(), 3.4, BOX_TOP - BED, 12, TrackMesher.Texture.IRON);
        cylinder(builder, frame.point(0, BOX_TOP, 0), frame.u(), frame.a(), frame.f(), 2.7, 0.7, 12, TrackMesher.Texture.IRON);
        cylinder(builder, frame.point(0, BOX_TOP + 0.7, 0), frame.u(), frame.a(), frame.f(), 1.8, CAP_TOP - BOX_TOP - 0.7, 10, TrackMesher.Texture.IRON);
        // The lever's hub, a round boss out of the gearbox's side, and the keepers it rests on at either end of its swing.
        cylinder(builder, frame.point(2.6, PIVOT_Y, 0), frame.a(), frame.u(), frame.f().scale(-1), 1.7, PIVOT_X - 2.6, 10, TrackMesher.Texture.IRON);
        double restY = PIVOT_Y - (LEVER - 6) * Math.sin(Math.toRadians(REST)) - 0.6;
        for (double z : new double[] {-6.6, 6.6}) {
            box(builder, frame, PIVOT_X + 0.4, PIVOT_X + 2.2, TIE_TOP + 0.8, restY, z - 0.6, z + 0.6, TrackMesher.Texture.IRON);
        }
        // The crank on the inner side and the clevis pin the throw rod hangs on.
        box(builder, frame, -CRANK - 0.8, -3, BED - 1, BED - 0.2, -0.9, 0.9, TrackMesher.Texture.IRON);
        cylinder(builder, frame.point(-CRANK, 0.4, 0), frame.u(), frame.a(), frame.f(), 0.45, BED - 0.2, 6, TrackMesher.Texture.STEEL);

        // The spindle, turning with the target, and its cap.
        double turn = Math.toRadians(90 * lever);
        Vec3d spinA = frame.a().scale(Math.cos(turn)).add(frame.f().scale(Math.sin(turn)));
        Vec3d spinF = frame.a().scale(-Math.sin(turn)).add(frame.f().scale(Math.cos(turn)));
        TrackMesher.Frame spindle = new TrackMesher.Frame(frame.point(0, 0, 0), spinA, frame.u(), spinF);
        cylinder(builder, spindle.point(0, CAP_TOP, 0), spindle.u(), spindle.a(), spindle.f(), 0.6, 13, 8, TrackMesher.Texture.STEEL);
        cylinder(builder, spindle.point(0, CAP_TOP + 13, 0), spindle.u(), spindle.a(), spindle.f(), 0.6, SPINDLE_TOP - CAP_TOP - 13, 8,
                TrackMesher.Texture.STEEL);
        cylinder(builder, spindle.point(0, SPINDLE_TOP, 0), spindle.u(), spindle.a(), spindle.f(), 0.9, 0.5, 8, TrackMesher.Texture.STEEL);
        // The target: green across the track (facing along it), red along it; a quarter turn swaps them.
        disc(builder, spindle.point(0, TARGET_Y, 0), spindle.a(), spindle.u(), spindle.f(), TrackMesher.Texture.PAINT_GREEN);
        disc(builder, spindle.point(0, TARGET_Y, 0), spindle.f(), spindle.u(), spindle.a(), TrackMesher.Texture.PAINT_RED);

        // The lever: swung about the pivot in the stand's y-z plane, from lying towards -z (0) over to +z (1).
        double angle = Math.toRadians(-REST + (180 + 2 * REST) * lever);
        Vec3d along = frame.f().scale(-Math.cos(angle)).add(frame.u().scale(Math.sin(angle)));
        Vec3d up = frame.f().scale(Math.sin(angle)).add(frame.u().scale(Math.cos(angle)));
        Vec3d pivot = frame.point(PIVOT_X + 1.3, PIVOT_Y, 0);
        // In the lever's own frame: z along it, y its up, x square to both (out from the stand, or in: sign says).
        TrackMesher.Frame arm = new TrackMesher.Frame(pivot, TrackMesher.cross(up, along), up, along);
        double sign = arm.a().dot(frame.a()) >= 0 ? 1 : -1;
        // Its eye round the pin, the bar, and the hand hold: a loop out to the side off the bar's far half.
        cylinder(builder, frame.point(PIVOT_X, PIVOT_Y, 0), frame.a(), frame.u(), frame.f().scale(-1), 1.3, 1.4, 10, TrackMesher.Texture.PAINT_YELLOW);
        box(builder, arm, -0.6, 0.6, -0.6, 0.6, 0, LEVER, TrackMesher.Texture.PAINT_YELLOW);
        beam(builder, arm, sign * 0.4, 5, sign * 5, 7.5);
        beam(builder, arm, sign * 5, 7.5, sign * 5, LEVER - 1.2);
        beam(builder, arm, sign * 5, LEVER - 1.2, sign * 0.4, LEVER);
        return builder.build(new Vec3d[] {at}, new double[0]);
    }

    private static void box(TrackMesher.Builder builder, TrackMesher.Frame frame, double x0, double x1, double y0, double y1, double z0, double z1,
            TrackMesher.Texture texture) {
        builder.box(frame, x0, x1, y0, y1, z0, z1, texture, texture, 0);
    }

    // A round bar of the hand hold in the lever's plane, from (x0, z0) to (x1, z1) in its frame (px).
    private static void beam(TrackMesher.Builder builder, TrackMesher.Frame arm, double x0, double z0, double x1, double z1) {
        Vec3d from = arm.point(x0, 0, z0), to = arm.point(x1, 0, z1);
        Vec3d f = to.subtract(from);
        double length = f.length() / PX;
        f = f.normalize();
        Vec3d u = arm.u();
        Vec3d a = TrackMesher.cross(u, f).normalize();
        builder.box(new TrackMesher.Frame(from, a, u, f), -0.5, 0.5, -0.5, 0.5, -0.4, length + 0.4, TrackMesher.Texture.PAINT_YELLOW,
                TrackMesher.Texture.PAINT_YELLOW, 0);
    }

    // A round part (sides faceted): from base along axis for length px, radius px round; e1 and e2 square to the axis
    // and each other. Its sides and its far end are drawn, at 1 texel per px.
    private static void cylinder(TrackMesher.Builder builder, Vec3d base, Vec3d axis, Vec3d e1, Vec3d e2, double radius, double length, int sides,
            TrackMesher.Texture texture) {
        Vec3d top = base.add(axis.scale(length * PX));
        Vec3d[] ring = new Vec3d[sides], dirs = new Vec3d[sides];
        for (int k = 0; k < sides; k++) {
            double t = 2 * Math.PI * k / sides;
            dirs[k] = e1.scale(Math.cos(t)).add(e2.scale(Math.sin(t)));
            ring[k] = dirs[k].scale(radius * PX);
        }
        double facet = 2 * Math.PI * radius / sides;
        for (int k = 0; k < sides; k++) {
            int n = (k + 1) % sides;
            Vec3d normal = dirs[k].add(dirs[n]).normalize();
            double u0 = (k * facet) % 16;
            if (u0 + facet > 16) {
                u0 = 16 - facet;
            }
            double v1 = Math.min(16, length);
            builder.face(new Vec3d[] {base.add(ring[k]), base.add(ring[n]), top.add(ring[n]), top.add(ring[k])},
                    new double[][] {{u0, v1}, {u0 + facet, v1}, {u0 + facet, 0}, {u0, 0}}, normal, texture, 0);
            builder.face(new Vec3d[] {top, top.add(ring[k]), top.add(ring[n]), top.add(ring[n])},
                    new double[][] {{8, 8}, uv(ring[k], e1, e2), uv(ring[n], e1, e2), uv(ring[n], e1, e2)}, axis, texture, 0);
        }
    }

    private static double[] uv(Vec3d offset, Vec3d e1, Vec3d e2) {
        return new double[] {8 + offset.dot(e1) / PX, 8 + offset.dot(e2) / PX};
    }

    // A target disc round centre in the plane of e1 (across) and e2 (up), facing ±normal, DISC px round and a little
    // thick; its faces and rim all in its colour.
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
        for (int k = 0; k < DISC_SIDES; k++) {
            int n = (k + 1) % DISC_SIDES;
            builder.face(new Vec3d[] {frontCentre, front[k], front[n], front[n]}, new double[][] {mid, uv[k], uv[n], uv[n]}, normal, texture, 0);
            builder.face(new Vec3d[] {backCentre, back[n], back[k], back[k]}, new double[][] {mid, uv[n], uv[k], uv[k]}, normal.scale(-1), texture, 0);
            double t = 2 * Math.PI * (k + 0.5) / DISC_SIDES;
            Vec3d outward = e1.scale(Math.cos(t)).add(e2.scale(Math.sin(t)));
            builder.face(new Vec3d[] {front[k], back[k], back[n], front[n]}, new double[][] {uv[k], uv[k], uv[n], uv[n]}, outward, texture, 0);
        }
    }
}
