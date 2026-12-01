/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.client;

import java.util.ArrayList;
import java.util.List;

import net.zagdrath.arcforge.railroading.track.geom.TrackPath;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// Builds a turnout (TrackTurnouts) as one piece, from its toe to where its two routes part, the way the real thing is
// laid out:
//
// - stock rails: the left route's left rail and the right route's right rail, unbroken;
// - switch blades: the other two rails start as a thin tip against the inside of the stock rail across from them and
//   widen as the routes part, until they're whole rails (the closure rails) at their own places;
// - the frog, where those two cross: each stops short at the throat, leaving a flangeway, and carries on as a wing rail
//   beside the far side of the vee; past the crossing they start again, meeting in the vee's nose;
// - guard rails inside each stock rail across from the frog, flared at both ends;
// - timbers under both routes, each long enough to carry every rail it crosses.
//
// The blades are marked (Mesh.blades) for when switches move them. Pure Java, like TrackMesher, so tests can check it.
public final class TurnoutMesher {
    private static final double PX = 1 / 16.0;
    private static final double STEP = 1 / 16.0;
    // The gap a wheel's flange runs in, between a rail and the wing or guard rail beside it, px.
    private static final double FLANGEWAY = 1.5;
    // A blade's tip, px: a knife edge against the stock rail, thickening evenly to a whole head at its heel.
    private static final double TIP = 0.15;
    // How far the open blade's tip stands off its stock rail, px; it closes up towards the heel, where it pivots.
    static final double OPEN = 3.0;
    // How sharply wing rails bend in towards the vee: the width of their knee, px.
    private static final double KNEE = 2.0;
    // Wing rails run this far past the crossing, guard rails this long, both flaring by FLARE px over their last
    // FLARE_LENGTH blocks.
    private static final double WING = 0.75;
    private static final double GUARD = 1.5;
    private static final double FLARE = 1.5;
    private static final double FLARE_LENGTH = 0.25;
    // Where the vee's nose starts: this far (px) apart past the crossing.
    private static final double NOSE = 0.3;
    // How far timbers reach past the outermost rails' centres, px.
    private static final double TIMBER_OVERHANG = 7;

    private TurnoutMesher() {}

    // The turnout's routes from its toe (left as seen leaving it, then right), how far along them it reaches, where the
    // timbers are (first at first along the reference route, then every pitch), and the reference route the timbers lie
    // square to: the straight one if there is one, otherwise the line between the two (between()).
    public record Spec(TrackPath left, TrackPath right, double length, double first, double pitch, TrackPath reference, boolean leftSet) {}

    // The line halfway between two routes from the same toe, for a wye's timbers.
    public static TrackPath between(TrackPath a, TrackPath b) {
        return new TrackPath() {
            @Override
            public double length() {
                return Math.min(a.length(), b.length());
            }

            @Override
            public Vec3d positionAt(double s) {
                return a.positionAt(s).lerp(b.positionAt(s), 0.5);
            }

            @Override
            public Vec3d tangentAt(double s) {
                return a.tangentAt(s).add(b.tangentAt(s)).normalize();
            }
        };
    }

    // A rail as points STEP apart along a route, 0..length.
    private record Rail(Vec3d[] centres, Vec3d[] dirs) {
        int size() {
            return centres.length;
        }
    }

    public static TrackMesher.Mesh mesh(Spec spec, Vec3d origin) {
        TrackMesher.Builder builder = new TrackMesher.Builder(origin);
        int n = Math.max(2, (int) Math.ceil(spec.length() / STEP));
        Rail leftStock = rail(spec.left(), spec.length(), n, -1), leftInner = rail(spec.left(), spec.length(), n, 1);
        Rail rightInner = rail(spec.right(), spec.length(), n, -1), rightStock = rail(spec.right(), spec.length(), n, 1);
        double[] s = new double[n + 1];
        for (int i = 0; i <= n; i++) {
            s[i] = spec.length() * i / n;
        }

        // The timbers, and the light at each.
        List<Vec3d> lightPoints = new ArrayList<>();
        List<Double> timberAt = new ArrayList<>();
        for (double at = spec.first(); at <= spec.length() - 2 * PX; at += spec.pitch()) {
            timberAt.add(at);
        }
        Rail[] all = {leftStock, leftInner, rightInner, rightStock};
        for (int k = 0; k < timberAt.size(); k++) {
            double at = timberAt.get(k);
            Vec3d p = spec.reference().positionAt(at), t = spec.reference().tangentAt(at);
            lightPoints.add(p);
            double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
            List<Double> plates = new ArrayList<>();
            for (Rail rail : all) {
                Double lateral = crossing(rail, p, t);
                if (lateral != null) {
                    lo = Math.min(lo, lateral);
                    hi = Math.max(hi, lateral);
                    plates.add(lateral);
                }
            }
            if (lo > hi) {
                continue;
            }
            TrackMesher.Frame frame = TrackMesher.Frame.at(p, t);
            builder.box(frame, lo - TIMBER_OVERHANG, hi + TIMBER_OVERHANG, 0, 1.9, -2, 2, TrackMesher.Texture.TIE, TrackMesher.Texture.TIE, k);
            for (double plate : plates) {
                builder.box(frame, plate - 3, plate + 3, 1.5, 2.5, -1, 1, TrackMesher.Texture.PLATE, TrackMesher.Texture.PLATE, k);
            }
        }
        if (lightPoints.isEmpty()) {
            lightPoints.add(spec.left().positionAt(0));
        }
        int[] lights = new int[n + 1];
        for (int i = 0; i <= n; i++) {
            lights[i] = nearest(timberAt, s[i]);
        }
        List<Double> chords = new ArrayList<>();

        // Stock rails, whole.
        TrackMesher.sweep(builder, whole(leftStock), lights, chords, i -> false);
        TrackMesher.sweep(builder, whole(rightStock), lights, chords, i -> false);

        // The inner rails: blades against the stock rails, then the frog where they cross.
        int crossAt = crossing(rightInner, leftInner);
        List<TrackMesher.RailPoint> rightApproach = new ArrayList<>(), rightAfter = new ArrayList<>();
        List<TrackMesher.RailPoint> leftApproach = new ArrayList<>(), leftAfter = new ArrayList<>();
        // How far across each inner rail its stock rail is (px), and where it's clear of it: its blade's heel.
        double[] toStockR = new double[n + 1], toStockL = new double[n + 1];
        int heelR = n, heelL = n;
        for (int i = 0; i <= n; i++) {
            toStockR[i] = offset(rightInner, i, leftStock);
            toStockL[i] = offset(leftInner, i, rightStock);
            if (heelR == n && (Double.isNaN(toStockR[i]) || toStockR[i] <= -2 * TrackMesher.HEAD)) {
                heelR = i;
            }
            if (heelL == n && (Double.isNaN(toStockL[i]) || toStockL[i] >= 2 * TrackMesher.HEAD)) {
                heelL = i;
            }
        }
        // The blade of the route the switch is set for lies closed against its stock rail; the other stands open. The
        // left route runs on the right-hand blade (its own inner rail, against the right stock rail), and the other way.
        double openR = spec.leftSet() ? OPEN : 0, openL = spec.leftSet() ? 0 : OPEN;
        for (int i = 0; i <= n; i++) {
            double toOtherR = offset(rightInner, i, leftInner), toOtherL = offset(leftInner, i, rightInner);
            boolean before = crossAt < 0 || i <= crossAt;
            if (before) {
                // Blades from the toe to their heels; then the closure rails, which bend in a flangeway outside the other
                // rail as they near the frog, and carry on past it as wing rails.
                rightApproach.add(i < heelR ? bladePoint(rightInner, i, toStockR[i], (double) i / heelR, -1, openR)
                        : wing(rightInner, leftInner, i, -1));
                leftApproach.add(i < heelL ? bladePoint(leftInner, i, toStockL[i], (double) i / heelL, 1, openL)
                        : wing(leftInner, rightInner, i, 1));
                rightAfter.add(absent(rightInner, i));
                leftAfter.add(absent(leftInner, i));
            } else {
                double past = s[i] - s[crossAt];
                // Wing rails carry on beside the vee for WING blocks, flaring at the end.
                rightApproach.add(past <= WING ? flared(wing(rightInner, leftInner, i, -1), leftInner.dirs()[i], -1, WING - past)
                        : absent(rightInner, i));
                leftApproach.add(past <= WING ? flared(wing(leftInner, rightInner, i, 1), rightInner.dirs()[i], 1, WING - past)
                        : absent(leftInner, i));
                // The vee: each rail from where they're NOSE apart, meeting the other halfway between.
                rightAfter.add(Double.isNaN(toOtherR) || -toOtherR >= NOSE ? point(rightInner, i, nose(toOtherR)) : absent(rightInner, i));
                leftAfter.add(Double.isNaN(toOtherL) || toOtherL >= NOSE ? point(leftInner, i, nose(toOtherL)) : absent(leftInner, i));
            }
        }
        int bladesR = heelR, bladesL = heelL;
        TrackMesher.sweep(builder, rightApproach, lights, chords, i -> i <= bladesR);
        TrackMesher.sweep(builder, leftApproach, lights, chords, i -> i <= bladesL);
        TrackMesher.sweep(builder, rightAfter, lights, chords, i -> false);
        TrackMesher.sweep(builder, leftAfter, lights, chords, i -> false);

        // Guard rails inside the stock rails, across from the frog.
        if (crossAt >= 0) {
            guard(builder, leftStock, s, crossAt, 1, lights, chords);
            guard(builder, rightStock, s, crossAt, -1, lights, chords);
        }
        return builder.build(lightPoints.toArray(Vec3d[]::new), chords.stream().mapToDouble(Double::doubleValue).toArray());
    }

    // A route's rail on one side (-1 left, 1 right), n + 1 points from 0 to length.
    private static Rail rail(TrackPath path, double length, int n, int side) {
        Vec3d[] centres = new Vec3d[n + 1], dirs = new Vec3d[n + 1];
        for (int i = 0; i <= n; i++) {
            double s = Math.min(length, path.length()) * i / n;
            Vec3d dir = path.tangentAt(s);
            centres[i] = path.positionAt(s).add(TrackMesher.across(dir).scale(side * TrackMesher.GAUGE));
            dirs[i] = dir;
        }
        return new Rail(centres, dirs);
    }

    private static List<TrackMesher.RailPoint> whole(Rail rail) {
        List<TrackMesher.RailPoint> points = new ArrayList<>();
        for (int i = 0; i < rail.size(); i++) {
            points.add(new TrackMesher.RailPoint(rail.centres()[i], rail.dirs()[i], -TrackMesher.HEAD, TrackMesher.HEAD));
        }
        return points;
    }

    private static TrackMesher.RailPoint point(Rail rail, int i, double[] head) {
        return new TrackMesher.RailPoint(rail.centres()[i], rail.dirs()[i], head[0], head[1]);
    }

    private static TrackMesher.RailPoint absent(Rail rail, int i) {
        return new TrackMesher.RailPoint(rail.centres()[i], rail.dirs()[i], 0, 0);
    }

    // How far across rail's point i the other rail runs (px, to the right of its direction), or NaN when it's more than
    // a few heads away.
    private static double offset(Rail rail, int i, Rail other) {
        List<TrackMesher.RailLine> lines = new ArrayList<>();
        int from = Math.max(0, i - 24), to = Math.min(other.size() - 1, i + 24);
        for (int k = from; k < to; k++) {
            lines.add(new TrackMesher.RailLine(other.centres()[k], other.centres()[k + 1]));
        }
        return TrackMesher.lateral(rail.centres()[i], rail.dirs()[i], lines, 24);
    }

    // A blade's point at i: a wedge from the stock rail's inside face (its stock rail's centre is toStock px across; the
    // stock rail is on side stockSide), toStockFrac of the way from its tip to its heel, thickening evenly from TIP to a
    // whole head; moved off the stock rail by open px at the tip, closing up to nothing at the heel.
    private static TrackMesher.RailPoint bladePoint(Rail rail, int i, double toStock, double fraction, int stockSide, double open) {
        double head = TrackMesher.HEAD, width = TIP + (2 * head - TIP) * fraction, gap = open * (1 - fraction);
        double face = Double.isNaN(toStock) ? stockSide * -head : toStock - stockSide * head;
        double lo, hi;
        if (stockSide < 0) {
            lo = face + gap;
            hi = lo + width;
        } else {
            hi = face - gap;
            lo = hi - width;
        }
        return new TrackMesher.RailPoint(rail.centres()[i], rail.dirs()[i], lo, hi);
    }

    // A vee rail's head (px) with the other vee rail's centre offset across: its own side of the line halfway between.
    private static double[] nose(double toOther) {
        double head = TrackMesher.HEAD;
        if (Double.isNaN(toOther) || Math.abs(toOther) >= 2 * head) {
            return new double[] {-head, head};
        }
        return toOther < 0 ? new double[] {Math.max(-head, toOther / 2), head} : new double[] {-head, Math.min(head, toOther / 2)};
    }

    // A wing rail's point at i: a whole rail a flangeway outside the other inner rail's head (side -1, to its left; 1,
    // to its right), or the rail's own place if that's further out.
    private static TrackMesher.RailPoint wing(Rail rail, Rail other, int i, int side) {
        // Measured across the rail's own direction at its own point, so successive points keep moving forward.
        Vec3d own = rail.centres()[i], dir = rail.dirs()[i];
        Vec3d across = TrackMesher.across(dir);
        double toOther = other.centres()[i].subtract(own).dot(across) / PX;
        double gap = 2 * TrackMesher.HEAD + FLANGEWAY;
        // Its own place until it would come within a flangeway of the other's head (to its left for side -1, its right
        // for 1), then kept there; the change smoothed over KNEE px, so it bends in rather than kinks.
        double shift = side < 0 ? softMin(0, toOther - gap) : -softMin(0, -(toOther + gap));
        return new TrackMesher.RailPoint(own.add(across.scale(shift * PX)), dir, -TrackMesher.HEAD, TrackMesher.HEAD);
    }

    // The smaller of a and b, rounded off where they're within KNEE of each other.
    private static double softMin(double a, double b) {
        return (a + b - Math.sqrt((a - b) * (a - b) + KNEE * KNEE)) / 2;
    }

    // A wing or guard rail point moved out (side, across dir) as it nears its end: by up to FLARE px over FLARE_LENGTH.
    private static TrackMesher.RailPoint flared(TrackMesher.RailPoint point, Vec3d dir, int side, double toEnd) {
        double out = toEnd >= FLARE_LENGTH ? 0 : FLARE * (1 - toEnd / FLARE_LENGTH);
        return new TrackMesher.RailPoint(point.centre().add(TrackMesher.across(dir).scale(side * out * PX)), point.dir(), point.lo(), point.hi());
    }

    // A guard rail beside a stock rail (side 1: to its right; -1: to its left), GUARD long and centred across from the
    // crossing, a flangeway inside the stock rail's head, its ends flared towards the middle of the track.
    private static void guard(TrackMesher.Builder builder, Rail stock, double[] s, int crossAt, int side, int[] lights, List<Double> chords) {
        List<TrackMesher.RailPoint> points = new ArrayList<>();
        for (int i = 0; i < stock.size(); i++) {
            double fromMiddle = Math.abs(s[i] - s[crossAt]);
            if (fromMiddle > GUARD / 2) {
                points.add(absent(stock, i));
                continue;
            }
            Vec3d across = TrackMesher.across(stock.dirs()[i]);
            Vec3d centre = stock.centres()[i].add(across.scale(side * (2 * TrackMesher.HEAD + FLANGEWAY) * PX));
            TrackMesher.RailPoint point = new TrackMesher.RailPoint(centre, stock.dirs()[i], -TrackMesher.HEAD, TrackMesher.HEAD);
            points.add(flared(point, stock.dirs()[i], side, GUARD / 2 - fromMiddle));
        }
        TrackMesher.sweep(builder, points, lights, chords, i -> false);
    }

    // Where the right inner rail crosses the left one: the first point past which it's to the left one's right, or -1.
    private static int crossing(Rail rightInner, Rail leftInner) {
        for (int i = 1; i < rightInner.size(); i++) {
            double before = rightInner.centres()[i - 1].subtract(leftInner.centres()[i - 1]).dot(TrackMesher.across(leftInner.dirs()[i - 1]));
            double after = rightInner.centres()[i].subtract(leftInner.centres()[i]).dot(TrackMesher.across(leftInner.dirs()[i]));
            if (before < 0 && after >= 0) {
                return i;
            }
        }
        return -1;
    }

    // Where a rail crosses the line square to t through p, as px across t from p, or null when it doesn't.
    private static Double crossing(Rail rail, Vec3d p, Vec3d t) {
        Vec3d f = new Vec3d(t.x(), 0, t.z()).normalize(), side = TrackMesher.across(f);
        for (int i = 0; i + 1 < rail.size(); i++) {
            double a = rail.centres()[i].subtract(p).dot(f), b = rail.centres()[i + 1].subtract(p).dot(f);
            if (a <= 0 && b > 0 || a >= 0 && b < 0) {
                double u = a == b ? 0 : a / (a - b);
                Vec3d x = rail.centres()[i].lerp(rail.centres()[i + 1], u);
                return x.subtract(p).dot(side) / PX;
            }
        }
        return null;
    }

    private static int nearest(List<Double> at, double s) {
        int best = 0;
        for (int k = 1; k < at.size(); k++) {
            if (Math.abs(at.get(k) - s) < Math.abs(at.get(best) - s)) {
                best = k;
            }
        }
        return best;
    }
}
