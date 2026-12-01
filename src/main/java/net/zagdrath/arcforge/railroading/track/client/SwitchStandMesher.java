/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.client;

import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// A switch stand: the hand-thrown kind that sits beside a switch's points on its two head ties, which reach out from
// under the track to carry it (TurnoutMesher draws those, and the throw rod from the stand to the blades). On a cast
// iron base bolted to both ties, a gearbox; on its outer side a yellow hand lever, which swings over through a half
// circle in the plane along the track to throw the switch; out of its top a tall spindle carrying the target, two discs
// side by side, overlapping, red on one face and green on the other, turned a quarter turn as the lever goes over.
//
// Sizes in px, in the stand's frame: x out from the track, y up from the ground, z along the track.
public final class SwitchStandMesher {
    private static final double PX = 1 / 16.0;
    private static final double TIE_TOP = 1.9;
    // The lever's pivot, how far it reaches and how far below level it rests at either end of its swing (degrees).
    private static final double PIVOT_X = 4.6, PIVOT_Y = 5.2;
    private static final double LEVER = 14;
    private static final double REST = 8;
    // The target: the spindle's top, where the discs' middle is on it, their radius and how far apart their centres are.
    private static final double SPINDLE_TOP = 27;
    private static final double TARGET_Y = 23;
    private static final double DISC = 3.6, DISC_APART = 5.0;
    private static final int DISC_SIDES = 20;

    private SwitchStandMesher() {}

    // The stand on the ground at at (at rail-bottom height, as track paths are), along the track (forward) and out from
    // it (out, square to forward); its lever thrown lever of the way over (0 to 1), its target turned the same.
    public static TrackMesher.Mesh mesh(Vec3d at, Vec3d forward, Vec3d out, double lever, Vec3d origin) {
        TrackMesher.Builder builder = new TrackMesher.Builder(origin);
        TrackMesher.Frame ground = TrackMesher.Frame.at(at, forward);
        // Build in a frame whose x is out from the track: the track frame's across, flipped when the stand's on its left.
        boolean left = out.dot(ground.a()) < 0;
        TrackMesher.Frame frame = left ? new TrackMesher.Frame(ground.origin(), ground.a().scale(-1), ground.u(), ground.f().scale(-1)) : ground;

        // The base: a cast plate across both head ties, with a bolt boss at each corner.
        box(builder, frame, -5, 5, TIE_TOP, TIE_TOP + 1, -8, 8, TrackMesher.Texture.IRON);
        for (double x : new double[] {-4, 4}) {
            for (double z : new double[] {-6, 6}) {
                box(builder, frame, x - 0.75, x + 0.75, TIE_TOP + 1, TIE_TOP + 1.6, z - 0.75, z + 0.75, TrackMesher.Texture.STEEL);
            }
        }
        // The gearbox, stepped in to its top, where the spindle comes out.
        box(builder, frame, -3.5, 3.5, TIE_TOP + 1, 6.4, -3.5, 3.5, TrackMesher.Texture.IRON);
        box(builder, frame, -2.5, 2.5, 6.4, 7.6, -2.5, 2.5, TrackMesher.Texture.IRON);
        box(builder, frame, -1.2, 1.2, 7.6, 8.4, -1.2, 1.2, TrackMesher.Texture.IRON);
        // The lever's hub on its outer side, and the crank arm on its inner side where the throw rod meets it.
        box(builder, frame, 3.5, PIVOT_X + 0.4, PIVOT_Y - 1.6, PIVOT_Y + 1.6, -1.6, 1.6, TrackMesher.Texture.IRON);
        box(builder, frame, -5.5, -3.5, TIE_TOP - 0.2, TIE_TOP + 0.9, -1, 1, TrackMesher.Texture.STEEL);

        // The spindle, turning with the target.
        double turn = Math.toRadians(90 * lever);
        Vec3d spinA = frame.a().scale(Math.cos(turn)).add(frame.f().scale(Math.sin(turn)));
        Vec3d spinF = frame.a().scale(-Math.sin(turn)).add(frame.f().scale(Math.cos(turn)));
        TrackMesher.Frame spindle = new TrackMesher.Frame(frame.point(0, 0, 0), spinA, frame.u(), spinF);
        box(builder, spindle, -0.6, 0.6, 8.4, SPINDLE_TOP, -0.6, 0.6, TrackMesher.Texture.STEEL);
        box(builder, spindle, -0.9, 0.9, SPINDLE_TOP, SPINDLE_TOP + 0.6, -0.9, 0.9, TrackMesher.Texture.STEEL);
        // The target: across the spindle in its x, facing along its z: red to +z, green to -z.
        for (double c : new double[] {-DISC_APART / 2, DISC_APART / 2}) {
            disc(builder, spindle, c, TARGET_Y, 0.35);
        }

        // The lever: swung about the pivot in the stand's y-z plane, from lying towards -z (0) over to +z (1).
        double angle = Math.toRadians(-REST + (180 + 2 * REST) * lever);
        Vec3d along = frame.f().scale(-Math.cos(angle)).add(frame.u().scale(Math.sin(angle)));
        Vec3d up = frame.f().scale(Math.sin(angle)).add(frame.u().scale(Math.cos(angle)));
        Vec3d pivot = frame.point(PIVOT_X + 1.2, PIVOT_Y, 0);
        // In the lever's own frame: z along it, y its up, x square to both (out from the stand, or in: sign says).
        TrackMesher.Frame arm = new TrackMesher.Frame(pivot, TrackMesher.cross(up, along), up, along);
        double sign = arm.a().dot(frame.a()) >= 0 ? 1 : -1;
        // Its hub, the bar, and the hand hold: a loop out to the side, as a trapezoid off the bar's far half.
        box(builder, arm, -0.8, 0.8, -1.3, 1.3, -1.3, 1.3, TrackMesher.Texture.PAINT_YELLOW);
        box(builder, arm, -0.6, 0.6, -0.6, 0.6, 0, LEVER, TrackMesher.Texture.PAINT_YELLOW);
        beam(builder, arm, sign * 0.4, 5, sign * 5.5, 8);
        beam(builder, arm, sign * 5.5, 8, sign * 5.5, LEVER - 1);
        beam(builder, arm, sign * 5.5, LEVER - 1, sign * 0.4, LEVER);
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

    // A disc of the target centred c across the spindle at height y, thickness px thick: its faces red (+z) and green
    // (-z), its rim cast iron.
    private static void disc(TrackMesher.Builder builder, TrackMesher.Frame spindle, double c, double y, double thickness) {
        Vec3d[] front = new Vec3d[DISC_SIDES], back = new Vec3d[DISC_SIDES];
        double[][] uv = new double[DISC_SIDES][];
        for (int k = 0; k < DISC_SIDES; k++) {
            double t = 2 * Math.PI * k / DISC_SIDES, x = c + DISC * Math.cos(t), h = y + DISC * Math.sin(t);
            front[k] = spindle.point(x, h, thickness / 2);
            back[k] = spindle.point(x, h, -thickness / 2);
            uv[k] = new double[] {8 + 7 * Math.cos(t), 8 - 7 * Math.sin(t)};
        }
        Vec3d frontCentre = spindle.point(c, y, thickness / 2), backCentre = spindle.point(c, y, -thickness / 2);
        double[] mid = {8, 8};
        Vec3d forward = spindle.f(), outward;
        for (int k = 0; k < DISC_SIDES; k++) {
            int n = (k + 1) % DISC_SIDES;
            builder.face(new Vec3d[] {frontCentre, front[k], front[n], front[n]}, new double[][] {mid, uv[k], uv[n], uv[n]}, forward,
                    TrackMesher.Texture.PAINT_RED, 0);
            builder.face(new Vec3d[] {backCentre, back[n], back[k], back[k]}, new double[][] {mid, uv[n], uv[k], uv[k]}, forward.scale(-1),
                    TrackMesher.Texture.PAINT_GREEN, 0);
            double t = 2 * Math.PI * (k + 0.5) / DISC_SIDES;
            outward = spindle.a().scale(Math.cos(t)).add(spindle.u().scale(Math.sin(t)));
            builder.face(new Vec3d[] {front[k], back[k], back[n], front[n]}, new double[][] {{0, 0}, {0, 1}, {1, 1}, {1, 0}}, outward,
                    TrackMesher.Texture.IRON, 0);
        }
    }
}
