/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.client;

import java.util.ArrayList;
import java.util.List;

import net.zagdrath.arcforge.railroading.track.geom.TrackPath;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// Builds a turnout (TrackTurnouts) as one piece, from its toe to where its routes part, the way the real thing is laid
// out. With its routes from left to right:
//
// - stock rails: the leftmost route's left rail and the rightmost route's right rail, unbroken;
// - switch blades: every other rail starts as a thin tip against the inside of the stock rail on its side and widens as
//   its route parts from the others, until it's a whole rail (a closure rail) at its own place; the blades of the
//   route the switch is set for lie closed against the stock rails, the others stand open;
// - frogs, wherever two of those inner rails cross: each stops short at the throat, leaving a flangeway, and carries on
//   as a wing rail beside the far side of the vee; past the crossing they start again, meeting in the vee's nose (a
//   rail crossing several others does this at each);
// - guard rails across from each frog, inside the routes' other rails, flared at both ends;
// - timbers under all the routes, each long enough to carry every rail it crosses.
//
// The blades are marked (Mesh.blades). Pure Java, like TrackMesher, so tests can check it.
public final class TurnoutMesher {
    private static final double PX = 1 / 16.0;
    private static final double STEP = 1 / 16.0;
    // The gap a wheel's flange runs in, between a rail and the wing or guard rail beside it, px.
    private static final double FLANGEWAY = 1.5;
    // A blade's tip, px: a knife edge against the stock rail, thickening evenly to a whole head at its heel.
    private static final double TIP = 0.15;
    // How far an open blade's tip stands off its stock rail, px; it closes up towards the heel, where it pivots.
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

    // The turnout's routes from its toe, left to right as seen leaving it; how far along them it reaches; where the
    // timbers are (first at first along the reference route, then every pitch), and the reference route they lie square
    // to (the straight one if there is one, otherwise the line between the outermost two, between()); and which route
    // the switch is set for.
    public record Spec(List<TrackPath> routes, double length, double first, double pitch, TrackPath reference, int set) {}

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

    // Where an inner rail crosses another (its partner): at point index, the partner, and the side (-1 left, 1 right)
    // this rail keeps to as it comes up to the crossing.
    private record Frog(int index, Rail partner, int side) {}

    public static TrackMesher.Mesh mesh(Spec spec, Vec3d origin) {
        TrackMesher.Builder builder = new TrackMesher.Builder(origin);
        int n = Math.max(2, (int) Math.ceil(spec.length() / STEP));
        int m = spec.routes().size();
        Rail[] lefts = new Rail[m], rights = new Rail[m];
        for (int k = 0; k < m; k++) {
            lefts[k] = rail(spec.routes().get(k), spec.length(), n, -1);
            rights[k] = rail(spec.routes().get(k), spec.length(), n, 1);
        }
        Rail leftStock = lefts[0], rightStock = rights[m - 1];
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
        List<Rail> all = new ArrayList<>();
        for (int k = 0; k < m; k++) {
            all.add(lefts[k]);
            all.add(rights[k]);
        }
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
            lightPoints.add(spec.routes().getFirst().positionAt(0));
        }
        int[] lights = new int[n + 1];
        for (int i = 0; i <= n; i++) {
            lights[i] = nearest(timberAt, s[i]);
        }
        List<Double> chords = new ArrayList<>();

        // Stock rails, whole.
        TrackMesher.sweep(builder, whole(leftStock), lights, chords, i -> false);
        TrackMesher.sweep(builder, whole(rightStock), lights, chords, i -> false);

        // The inner rails: a route's left rail (past the first) starts against the left stock rail and crosses the right
        // rails of the routes to its left; a route's right rail (before the last) starts against the right stock rail and
        // crosses the left rails of the routes to its right.
        for (int k = 0; k < m; k++) {
            boolean set = k == spec.set();
            if (k > 0) {
                List<Frog> frogs = new ArrayList<>();
                for (int j = 0; j < k; j++) {
                    int at = crossing(lefts[k], rights[j]);
                    if (at >= 0) {
                        frogs.add(new Frog(at, rights[j], -1));
                    }
                }
                inner(builder, lefts[k], leftStock, -1, frogs, set, s, lights, chords);
            }
            if (k < m - 1) {
                List<Frog> frogs = new ArrayList<>();
                for (int j = k + 1; j < m; j++) {
                    int at = crossing(rights[k], lefts[j]);
                    if (at >= 0) {
                        frogs.add(new Frog(at, lefts[j], 1));
                    }
                }
                inner(builder, rights[k], rightStock, 1, frogs, set, s, lights, chords);
            }
        }

        // Guard rails across from each frog, inside the other rails of the two routes through it.
        for (int k = 0; k < m; k++) {
            for (int j = k + 1; j < m; j++) {
                int at = crossing(lefts[j], rights[k]);
                if (at >= 0) {
                    guard(builder, lefts[k], s, at, 1, lights, chords);
                    guard(builder, rights[j], s, at, -1, lights, chords);
                }
            }
        }
        return builder.build(lightPoints.toArray(Vec3d[]::new), chords.stream().mapToDouble(Double::doubleValue).toArray());
    }

    // An inner rail: its blade from the toe against its stock rail (on side stockSide; closed if its route is the one
    // set), then a stretch to each frog it meets, in order. Each stretch starts at the nose of the frog before it (or the
    // toe), bends in a flangeway outside the partner of the frog after it, and carries on past that crossing as a wing
    // rail.
    private static void inner(TrackMesher.Builder builder, Rail rail, Rail stock, int stockSide, List<Frog> frogs, boolean closed, double[] s,
            int[] lights, List<Double> chords) {
        int n = rail.size() - 1;
        frogs.sort((a, b) -> Integer.compare(a.index(), b.index()));
        // The blade's heel: where the rail is clear of its stock rail.
        int heel = n;
        double[] toStock = new double[n + 1];
        for (int i = 0; i <= n; i++) {
            toStock[i] = offset(rail, i, stock);
            if (heel == n && (Double.isNaN(toStock[i]) || Math.abs(toStock[i]) >= 2 * TrackMesher.HEAD)) {
                heel = i;
            }
        }
        double open = closed ? 0 : OPEN;
        for (int f = 0; f <= frogs.size(); f++) {
            Frog before = f == 0 ? null : frogs.get(f - 1), after = f == frogs.size() ? null : frogs.get(f);
            int from = before == null ? 0 : before.index();
            int wingEnd = after == null ? n : Math.min(n, after.index() + (int) Math.round(WING / STEP));
            List<TrackMesher.RailPoint> points = new ArrayList<>();
            for (int i = 0; i <= n; i++) {
                if (i < from || i > wingEnd) {
                    points.add(absent(rail, i));
                    continue;
                }
                TrackMesher.RailPoint point;
                if (after != null && i > after.index()) {
                    // Past the next crossing: the wing rail, flaring at its end.
                    double past = s[i] - s[after.index()];
                    point = flared(wing(rail, after.partner(), i, after.side()), after.partner().dirs()[i], after.side(), WING - past);
                } else if (before == null && i < heel) {
                    point = bladePoint(rail, i, toStock[i], (double) i / heel, stockSide, open);
                } else {
                    point = after == null ? point(rail, i, new double[] {-TrackMesher.HEAD, TrackMesher.HEAD}) : wing(rail, after.partner(), i, after.side());
                }
                if (before != null) {
                    // Past the frog before: the vee, from where the two are NOSE apart, meeting the partner halfway.
                    double toPartner = offset(rail, i, before.partner());
                    if (!Double.isNaN(toPartner) && Math.abs(toPartner) < NOSE) {
                        point = absent(rail, i);
                    } else {
                        double[] head = nose(toPartner);
                        point = new TrackMesher.RailPoint(point.centre(), point.dir(), Math.max(point.lo(), head[0]), Math.min(point.hi(), head[1]));
                    }
                }
                points.add(point);
            }
            int blade = f == 0 ? heel : -1;
            TrackMesher.sweep(builder, points, lights, chords, i -> i < blade);
        }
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

    // Where a rail crosses another: the first point at which it's on the other side of it from where it started, or -1.
    private static int crossing(Rail rail, Rail other) {
        double start = side(rail, other, 0);
        for (int i = 1; i < rail.size(); i++) {
            double now = side(rail, other, i);
            if (start != 0 && Math.signum(now) == -Math.signum(start)) {
                return i;
            }
        }
        return -1;
    }

    // Which side of the other rail a rail is at point i: across the other's direction (positive right).
    private static double side(Rail rail, Rail other, int i) {
        return rail.centres()[i].subtract(other.centres()[i]).dot(TrackMesher.across(other.dirs()[i]));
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
