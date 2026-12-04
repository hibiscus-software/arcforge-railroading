/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import net.zagdrath.arcforge.railroading.track.geom.TrackPath;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// Builds trackwork as one piece, the way the real thing is laid out: a turnout (TrackTurnouts), or several joined up (a
// crossover between two lines, a scissors where two crossovers cross). It's given the stretches of track it covers and
// the toes where some of them leave together, and works out the rest from where their rails run:
//
// - at each toe, the outermost routes' outer rails are the stock rails, and every other rail leaving it is a switch
//   blade: a knife-edge tip against the stock rail on its side, thickening to a whole rail where its route clears it;
//   the blades of the route the switch is set for lie closed, the others stand open;
// - wherever two rails cross at a shallow angle there's a frog: each stops short at the throat, leaving a flangeway, and
//   carries on as a wing rail beside the far side of the vee; past the crossing they start again, meeting in the nose;
//   across from it, guard rails inside the other rails of both tracks through it;
// - where rails cross steeply, each is cut a flangeway clear of the other;
// - timbers where given, each long enough to carry every rail it crosses.
//
// Pieces are laid in order (running rails, closed blades, the rest, guard rails), each cut back from those before where
// they'd overlap, so nothing is drawn twice. The blades are marked (Mesh.blades). Pure Java, so tests can check it.
public final class TurnoutMesher {
    private static final double PX = 1 / 16.0;
    private static final double STEP = 1 / 16.0;
    private static final double HEAD = TrackMesher.HEAD;
    // The gap a wheel's flange runs in, between a rail and the wing or guard rail beside it, px.
    private static final double FLANGEWAY = 1.5;
    // A blade's tip, px: a knife edge against the stock rail, thickening evenly to a whole head at its heel.
    private static final double TIP = 0.8;
    // How far an open blade's tip stands off its stock rail, px; it closes up towards the heel, where it pivots.
    static final double OPEN = 5.0;
    // How sharply wing rails bend in towards the vee: the width of their knee, px.
    private static final double KNEE = 2.0;
    // Wing rails run this far past the crossing, guard rails this long, both flaring by FLARE px over their last
    // FLARE_LENGTH blocks.
    private static final double WING = 0.75;
    private static final double GUARD = 1.5;
    private static final double FLARE = 1.5;
    private static final double FLARE_LENGTH = 0.25;
    // How far timbers reach past the outermost rails' centres, px, and how far across they look for rails, blocks.
    private static final double TIMBER_OVERHANG = 7;
    private static final double TIMBER_REACH = 6;
    // Bits of rail left shorter than this (blocks) by cuts and clipping are left out.
    private static final double SCRAP = 3 * PX;
    // Frogs closer together than this along a rail (blocks) are laid as plain crossings.
    private static final double CROWD = 1.25;
    // How near (blocks) two tracks' crossing a rail crossing follows it in how it's laid.
    private static final double CROSSING_NEAR = 3;
    // How far round a crowded frog its rails are laid as one casting, blocks.
    private static final double ZONE = 1.5;
    // How far round a decided rail crossing its rails follow the decision, blocks.
    private static final double DECIDED = 1.0;
    // From this angle (degrees) two tracks crossing each other make a diamond laid as a casting, all its rail crossings
    // cut on the angle; frogs with wing rails are for flatter ones, and for turnouts.
    private static final double DIAMOND_ANGLE = 18;
    // How wide a vee's nose is where it starts, px: blunt, as a real one is, not a needle.
    private static final double NOSE_WIDTH = 1.5;
    // How far a stand's head ties reach past its middle, px; where the stand's crank is from its middle, towards the track;
    // and the rods' height (from the ground) and half width, px.
    private static final double STAND_TIE_PAST = 7;
    private static final double STAND_CRANK = SwitchStandMesher.CRANK;
    private static final double ROD_BOTTOM = 0.5, ROD_TOP = 1.9, ROD_HALF = 0.7;
    // How far in from the crossings at either end a diamond's guard rails stop, blocks: they run between them, inside the
    // other track, with no stubs outside it.
    private static final double DIAMOND_GUARD = 0.2;
    // A crossing casting's floor round each steep crossing: how far it reaches either side of each rail, and its top
    // (below the rail heads, so the flangeways read as grooves in it), px.
    private static final double CASTING = HEAD + FLANGEWAY + 0.5, CASTING_TOP = 2.6;

    private TurnoutMesher() {}

    // A stretch of track the piece covers: a path, from and to distances along it.
    public record Track(TrackPath path, double from, double to) {}

    // A toe: the tracks that leave it together (by index), each from its from end (atStart) or its to end, and which of
    // them the switch is set for (by index into tracks). While the switch is being thrown, the route it's leaving (from)
    // and how far it's got (progress, 0 to 1): its blades move together, the closed ones opening as the others close.
    // A stand (SwitchStandMesher) that throws it is where stand is, beside it (or null): its two head ties reach out to
    // carry it, and a throw rod runs from it to the blades between them. place says which timbers those are and where
    // the rod runs, for a toe that's one of several in a piece (TrackRenderGeometry.complexSpec), whose timbers aren't
    // only its own; null for a toe on its own, whose head ties are found among the piece's timbers (standPlace).
    public record Toe(List<Integer> tracks, List<Boolean> atStart, int set, int from, double progress, @Nullable Vec3d stand,
            @Nullable StandPlace place) {
        public Toe(List<Integer> tracks, List<Boolean> atStart, int set) {
            this(tracks, atStart, set, set, 1, null, null);
        }

        public Toe(List<Integer> tracks, List<Boolean> atStart, int set, @Nullable Vec3d stand) {
            this(tracks, atStart, set, set, 1, stand, null);
        }

        public Toe(List<Integer> tracks, List<Boolean> atStart, int set, @Nullable Vec3d stand, @Nullable StandPlace place) {
            this(tracks, atStart, set, set, 1, stand, place);
        }

        // How far route k's blades are closed against their stock rails, 0 to 1.
        double closure(int k) {
            return (k == from ? 1 - progress : 0) + (k == set ? progress : 0);
        }
    }

    // A timber: its middle on the reference line, the direction it lies square to, and how far across (blocks) it looks
    // for rails to carry.
    public record Timber(Vec3d at, Vec3d dir, double reach) {
        public Timber(Vec3d at, Vec3d dir) {
            this(at, dir, TIMBER_REACH);
        }
    }

    public record Spec(List<Track> tracks, List<Toe> toes, List<Timber> timbers) {
        // The same with its switches being thrown: toe k's from the route from[k], progress of the way to where it's set.
        public Spec moving(int[] from, double progress) {
            List<Toe> moving = new ArrayList<>();
            for (int k = 0; k < toes.size(); k++) {
                Toe toe = toes.get(k);
                moving.add(new Toe(toe.tracks(), toe.atStart(), toe.set(), k < from.length ? from[k] : toe.set(), progress, toe.stand(),
                        toe.place()));
            }
            return new Spec(tracks, moving, timbers);
        }
    }

    // A single turnout: routes from its toe, left to right; how far along them it reaches; its timbers every pitch from
    // first along the reference route; and the route the switch is set for.
    public static Spec turnout(List<TrackPath> routes, double length, double first, double pitch, TrackPath reference, int set) {
        return turnout(routes, length, first, pitch, reference, set, null);
    }

    // The same with a stand beside it.
    public static Spec turnout(List<TrackPath> routes, double length, double first, double pitch, TrackPath reference, int set,
            @Nullable Vec3d stand) {
        return turnout(routes, length, length, first, pitch, reference, set, stand);
    }

    // The same with its reference route (the straight one, when it has one) running on to reach, past where the others
    // stop.
    public static Spec turnout(List<TrackPath> routes, double length, double reach, double first, double pitch, TrackPath reference, int set,
            @Nullable Vec3d stand) {
        List<Track> tracks = new ArrayList<>();
        List<Integer> indices = new ArrayList<>();
        List<Boolean> starts = new ArrayList<>();
        for (int k = 0; k < routes.size(); k++) {
            double to = routes.get(k) == reference ? reach : length;
            tracks.add(new Track(routes.get(k), 0, Math.min(to, routes.get(k).length())));
            indices.add(k);
            starts.add(true);
        }
        List<Timber> timbers = new ArrayList<>();
        for (double at = first; at <= Math.max(length, reach) - 2 * PX; at += pitch) {
            timbers.add(new Timber(reference.positionAt(at), reference.tangentAt(at)));
        }
        return new Spec(tracks, List.of(new Toe(indices, starts, set, stand)), timbers);
    }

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

    // A rail of a track (side -1 left, 1 right of its own direction), as points STEP apart from its from to its to.
    private static final class Rail {
        final int track, side;
        final Vec3d[] centres, dirs;
        final double[] s;
        final List<TrackMesher.RailLine> lines = new ArrayList<>();
        // The blade at each end (0 its from end, 1 its to end), or null, and the toe (by index) it's at.
        final Blade[] blades = new Blade[2];
        final int[] bladeToe = {-1, -1};
        // Where each blade's heel is (heel), once worked out; it doesn't move with the switch.
        final int[] heels = {-1, -1};
        // Its lines by where they are (cells half a block square), so offsets only look at those nearby.
        private java.util.HashMap<Long, List<TrackMesher.RailLine>> cells;
        final List<Frog> frogs = new ArrayList<>();
        // Its diamond guard rails (see diamondGuards), and their lines.
        final List<List<TrackMesher.RailPoint>> guards = new ArrayList<>();
        final List<TrackMesher.RailLine> guardLines = new ArrayList<>();
        int[] lights;

        Rail(int track, int side, Track t) {
            this.track = track;
            this.side = side;
            int n = Math.max(2, (int) Math.ceil((t.to() - t.from()) / STEP));
            centres = new Vec3d[n + 1];
            dirs = new Vec3d[n + 1];
            s = new double[n + 1];
            for (int i = 0; i <= n; i++) {
                s[i] = t.from() + (t.to() - t.from()) * i / n;
                Vec3d dir = t.path().tangentAt(s[i]);
                centres[i] = t.path().positionAt(s[i]).add(TrackMesher.across(dir).scale(side * TrackMesher.GAUGE));
                dirs[i] = dir;
            }
            for (int i = 0; i < n; i++) {
                Vec3d d = dirs[i].add(dirs[i + 1]);
                lines.add(new TrackMesher.RailLine(centres[i], centres[i + 1], TrackMesher.across(d).scale(-side), track));
            }
        }

        int last() {
            return centres.length - 1;
        }

        // How far across point i the other rail runs (px, to the right), or NaN when it's not alongside within range (at
        // most 24 px, which the nearby cells cover).
        double offset(int i, Rail other, double range) {
            return TrackMesher.lateral(centres[i], dirs[i], other.near(centres[i]), range, alongside(this, other.track, centres[i]));
        }

        // Where the piece's tracks cross each other, shared by all its rails.
        Crossings crossings;

        List<TrackMesher.RailLine> near(Vec3d p) {
            if (cells == null) {
                cells = new java.util.HashMap<>();
                for (TrackMesher.RailLine line : lines) {
                    Vec3d m = line.from().lerp(line.to(), 0.5);
                    cells.computeIfAbsent(cell((int) Math.floor(m.x() * 2), (int) Math.floor(m.z() * 2)), k -> new ArrayList<>()).add(line);
                }
            }
            int cx = (int) Math.floor(p.x() * 2), cz = (int) Math.floor(p.z() * 2);
            return neighbourhoods.computeIfAbsent(cell(cx, cz), k -> {
                List<TrackMesher.RailLine> found = new ArrayList<>();
                for (int dx = -2; dx <= 2; dx++) {
                    for (int dz = -2; dz <= 2; dz++) {
                        List<TrackMesher.RailLine> list = cells.get(cell(cx + dx, cz + dz));
                        if (list != null) {
                            found.addAll(list);
                        }
                    }
                }
                return found;
            });
        }

        private final java.util.HashMap<Long, List<TrackMesher.RailLine>> neighbourhoods = new java.util.HashMap<>();
        // Where it crosses each other rail steeply (by the other rail), worked out once: segment index and distance along.
        final java.util.HashMap<Rail, List<double[]>> steepCrossings = new java.util.HashMap<>();

        private static long cell(int x, int z) {
            return (long) x << 32 ^ (z & 0xFFFFFFFFL);
        }
    }

    // A blade at one end of a rail: the stock rail it lies against, on which side of the blade (across its own
    // direction), and whether it's closed.
    private record Blade(Rail stock, int stockSide, double closure) {
        boolean closed() {
            return closure >= 0.5;
        }
    }

    // Where a rail crosses another at a shallow angle: at its point index, the other rail, and the side (-1, 1, across
    // its own direction) the other was on before. Acute when the tracks' insides lie in the narrow angle between the
    // two (a common crossing: a vee and wing rails); otherwise obtuse (the sides of a diamond), where each rail carries
    // on outside the other's track as a knuckle and inside it as a point rail, a flangeway clear of it. inside: the
    // sign of the offset to the partner on the stretch of this rail inside the partner's track.
    private record Frog(int index, Rail partner, int sideBefore, boolean acute, int inside) {}

    // A piece laid down: its points, its place in the laying order, and the point (or -1) where it carries on from the
    // end of another piece of its rail, left as it is so the two meet.
    private record Piece(Rail rail, List<TrackMesher.RailPoint> points, int order, boolean blades, int joint) {
        Piece(Rail rail, List<TrackMesher.RailPoint> points, int order, boolean blades) {
            this(rail, points, order, blades, -1);
        }
    }

    // A laid piece's head, for cutting back later ones: a straight bit of its middle, and half its width (px).
    private record Laid(Vec3d from, Vec3d to, double half) {}

    // The laid pieces' segments by where they are (cells half a block square), so a point is only checked against those
    // near it.
    private static final class LaidIndex {
        private final java.util.HashMap<Long, List<Laid>> cells = new java.util.HashMap<>();

        private static long key(int x, int z) {
            return (long) x << 32 ^ (z & 0xFFFFFFFFL);
        }

        void add(Laid laid) {
            Vec3d m = laid.from().lerp(laid.to(), 0.5);
            cells.computeIfAbsent(key((int) Math.floor(m.x() * 2), (int) Math.floor(m.z() * 2)), k -> new ArrayList<>()).add(laid);
        }

        boolean isEmpty() {
            return cells.isEmpty();
        }

        List<Laid> near(Vec3d p) {
            List<Laid> found = new ArrayList<>();
            int cx = (int) Math.floor(p.x() * 2), cz = (int) Math.floor(p.z() * 2);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    List<Laid> list = cells.get(key(cx + dx, cz + dz));
                    if (list != null) {
                        found.addAll(list);
                    }
                }
            }
            return found;
        }
    }

    // The points a piece's mesh takes its light at (Mesh.lightPoints): its timbers' middles, or with none where its first
    // track starts.
    public static Vec3d[] lightPoints(Spec spec) {
        if (spec.timbers().isEmpty()) {
            Track first = spec.tracks().getFirst();
            return new Vec3d[] {first.path().positionAt(first.from())};
        }
        return spec.timbers().stream().map(Timber::at).toArray(Vec3d[]::new);
    }

    public static TrackMesher.Mesh mesh(Spec spec, Vec3d origin) {
        TrackMesher.Builder builder = new TrackMesher.Builder(origin);
        List<Rail> rails = new ArrayList<>();
        for (int t = 0; t < spec.tracks().size(); t++) {
            rails.add(new Rail(t, -1, spec.tracks().get(t)));
            rails.add(new Rail(t, 1, spec.tracks().get(t)));
        }
        Crossings crossings = new Crossings(spec.tracks());
        for (Toe toe : spec.toes()) {
            for (int a : toe.tracks()) {
                for (int b : toe.tracks()) {
                    if (a != b) {
                        crossings.mates.add((long) Math.min(a, b) << 32 | Math.max(a, b));
                    }
                }
            }
        }
        for (Rail rail : rails) {
            rail.crossings = crossings;
        }

        // Timbers (each long enough for every rail crossing its line), and the light at each. Their plates go in once the
        // rails are laid, under what's there.
        List<Vec3d> lightPoints = new ArrayList<>();
        double[][] timberSpans = new double[spec.timbers().size()][];
        StandPlace[] places = new StandPlace[spec.toes().size()];
        for (int t = 0; t < places.length; t++) {
            places[t] = spec.toes().get(t).stand() == null ? null : headTies(spec, t);
        }
        for (int k = 0; k < spec.timbers().size(); k++) {
            Timber timber = spec.timbers().get(k);
            lightPoints.add(timber.at());
            double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
            for (Rail rail : rails) {
                Double lateral = crossing(rail, timber.at(), timber.dir());
                if (lateral != null && Math.abs(lateral) <= timber.reach() * 16) {
                    lo = Math.min(lo, lateral);
                    hi = Math.max(hi, lateral);
                }
            }
            if (lo > hi) {
                continue;
            }
            timberSpans[k] = new double[] {lo, hi};
            double from = lo - TIMBER_OVERHANG, to = hi + TIMBER_OVERHANG;
            for (int t = 0; t < places.length; t++) {
                if (places[t] != null && (places[t].ties()[0] == k || places[t].ties()[1] == k)) {
                    Vec3d stand = spec.toes().get(t).stand();
                    double out = stand.subtract(timber.at()).dot(TrackMesher.across(timber.dir())) / PX;
                    from = Math.min(from, out - STAND_TIE_PAST);
                    to = Math.max(to, out + STAND_TIE_PAST);
                }
            }
            builder.box(TrackMesher.Frame.at(timber.at(), timber.dir()), from, to, 0, 1.9, -2, 2, TrackMesher.Texture.TIE, TrackMesher.Texture.TIE, k);
        }
        if (lightPoints.isEmpty()) {
            lightPoints.add(rails.getFirst().centres[0]);
        }
        for (Rail rail : rails) {
            rail.lights = new int[rail.last() + 1];
            for (int i = 0; i <= rail.last(); i++) {
                rail.lights[i] = nearest(lightPoints, rail.centres[i]);
            }
        }

        decide(rails, crossings);
        // The toes: stock rails outside, blades inside.
        for (int t = 0; t < spec.toes().size(); t++) {
            assignBlades(spec, rails, spec.toes().get(t), t);
        }
        // The frogs: every shallow crossing between rails of different tracks.
        for (Rail rail : rails) {
            for (Rail other : rails) {
                if (other.track != rail.track) {
                    findFrogs(rail, other);
                }
            }
            rail.frogs.sort(Comparator.comparingInt(Frog::index));
        }
        // Where a frog would share its spot with another crossing (three rails meeting within CROWD of each other, as at
        // the side corners of a scissors between lines 5 apart), there's no room for vees and wing rails: the lot is laid
        // as one casting, every rail crossing there cut on the angle (a zone: Crossings.zones).
        for (int pass = 0; pass < 3; pass++) {
            boolean added = false;
            for (Rail rail : rails) {
                for (Frog frog : rail.frogs) {
                    Vec3d at = rail.centres[frog.index()];
                    boolean crowded = false;
                    for (Frog other : rail.frogs) {
                        crowded |= other != frog && other.partner().track != frog.partner().track
                                && Math.abs(rail.s[other.index()] - rail.s[frog.index()]) < CROWD;
                    }
                    for (Rail other : rails) {
                        if (crowded || other.track == rail.track || other.track == frog.partner().track) {
                            continue;
                        }
                        for (double[] crossingAt : steepCrossings(rail, other)) {
                            crowded |= Math.abs(crossingAt[1] - rail.s[frog.index()]) < CROWD;
                        }
                        for (double[] crossingAt : steepCrossings(frog.partner(), other)) {
                            crowded |= frog.partner().centres[(int) crossingAt[0]].subtract(at).horizontalLength() < CROWD;
                        }
                    }
                    if (crowded) {
                        crossings.zones.add(new double[] {at.x(), at.z(), rail.track, frog.partner().track});
                        added = true;
                    }
                }
            }
            if (!added) {
                break;
            }
            for (Rail rail : rails) {
                rail.frogs.clear();
                rail.steepCrossings.clear();
            }
            for (Rail rail : rails) {
                for (Rail other : rails) {
                    if (other.track != rail.track) {
                        findFrogs(rail, other);
                    }
                }
                rail.frogs.sort(Comparator.comparingInt(Frog::index));
            }
        }
        crowd(rails);
        for (Rail rail : rails) {
            diamondGuards(rail, rails);
        }

        // Each rail's pieces: the stretches between its frogs.
        List<Piece> pieces = new ArrayList<>();
        for (Rail rail : rails) {
            pieces.addAll(pieces(rail, rails));
        }
        // Guard rails across from each frog, inside the other rail of the track through it; cut where other track crosses
        // them steeply, like the running rails.
        for (Rail rail : rails) {
            for (Frog frog : rail.frogs) {
                if (!frog.acute()) {
                    continue;
                }
                Rail other = rails.get(2 * rail.track + (rail.side < 0 ? 1 : 0));
                LineIndex steep = otherLines(rails, other.track);
                List<TrackMesher.RailPoint> guard = new ArrayList<>();
                for (TrackMesher.RailPoint point : guard(other, frog.index(), rail.side)) {
                    guard.add(point.present() && crossedAt(other, point, steep, Integer.MAX_VALUE) ? new TrackMesher.RailPoint(point.centre(), point.dir(), 0, 0) : point);
                }
                // Cut down to a stub by track crossing it (beside a scissors' diamond), it's left out.
                long whole = guard(other, frog.index(), rail.side).stream().filter(TrackMesher.RailPoint::present).count();
                long left = guard.stream().filter(TrackMesher.RailPoint::present).count();
                if (left < 0.75 * whole) {
                    continue;
                }
                pieces.add(new Piece(other, guard, 3, false));
                // Later guard rails give way to it where they'd cross it (two frogs' guards inside a scissors' diamond).
                TrackMesher.RailPoint previous = null;
                for (TrackMesher.RailPoint point : guard) {
                    if (point.present() && previous != null) {
                        other.guardLines.add(new TrackMesher.RailLine(previous.centre(), point.centre(),
                                TrackMesher.across(point.dir()).scale(-rail.side), other.track));
                    }
                    previous = point.present() ? point : null;
                }
            }
        }

        // The diamond guard rails, cut and slotted where other track crosses them, like the running rails.
        for (Rail rail : rails) {
            LineIndex steep = otherLines(rails, rail.track);
            for (List<TrackMesher.RailPoint> guard : rail.guards) {
                List<TrackMesher.RailPoint> points = new ArrayList<>();
                for (TrackMesher.RailPoint point : guard) {
                    points.add(point.present() && crossedAt(rail, point, steep, rail.track)
                            ? new TrackMesher.RailPoint(point.centre(), point.dir(), 0, 0)
                            : point);
                }
                pieces.add(new Piece(rail, points, 3, false));
            }
        }

        // Laid in order, each cut back from those before.
        pieces.sort(Comparator.comparingInt(Piece::order));
        LaidIndex laid = new LaidIndex();
        // Each rail's running pieces as laid, for joining them up where they meet a rail running through (joints).
        java.util.Map<Rail, List<List<TrackMesher.RailPoint>>> drawn = new java.util.HashMap<>();
        // What the plates go under: the rails as laid, except the blades, which slide over plates fixed to the timbers
        // (slide chairs) that reach from closed to open, wherever the switch is.
        List<Laid> fixed = new ArrayList<>();
        List<Double> chords = new ArrayList<>();
        for (Piece piece : pieces) {
            List<TrackMesher.RailPoint> points = new ArrayList<>();
            for (int i = 0; i < piece.points().size(); i++) {
                TrackMesher.RailPoint point = piece.points().get(i);
                points.add(i == piece.joint() ? point : clip(point, laid));
            }
            dropScraps(points);
            Rail rail = piece.rail();
            boolean blades = piece.blades();
            TrackMesher.sweep(builder, points, rail.lights, chords, i -> blades && isBlade(rail, i));
            if (piece.order() < 3) {
                drawn.computeIfAbsent(rail, k -> new ArrayList<>()).add(points);
            }
            for (int i = 0; i + 1 < points.size(); i++) {
                TrackMesher.RailPoint a = points.get(i), b = points.get(i + 1);
                if (a.present() && b.present()) {
                    Laid segment = new Laid(middle(a), middle(b), (a.hi() - a.lo() + b.hi() - b.lo()) / 4);
                    laid.add(segment);
                    // Placed from the rail as drawn before it was cut back, which doesn't change with the switch.
                    TrackMesher.RailPoint c = piece.points().get(i), d = piece.points().get(i + 1);
                    if (!(blades && isBlade(rail, i) && isBlade(rail, i + 1)) && c.present() && d.present()) {
                        fixed.add(new Laid(middle(c), middle(d), (c.hi() - c.lo() + d.hi() - d.lo()) / 4));
                    }
                }
            }
        }
        for (Rail rail : rails) {
            for (int end = 0; end < 2; end++) {
                Blade blade = rail.blades[end];
                int heel = heel(rail, end), n = rail.last();
                for (double closure : new double[] {0, 1}) {
                    Blade at = blade == null ? null : new Blade(blade.stock(), blade.stockSide(), closure);
                    for (int k = 0; at != null && k + 1 < heel; k++) {
                        int i = end == 0 ? k : n - k, j = end == 0 ? k + 1 : n - k - 1;
                        TrackMesher.RailPoint a = blade(rail, i, at, (double) k / heel), b = blade(rail, j, at, (double) (k + 1) / heel);
                        fixed.add(new Laid(middle(a), middle(b), HEAD));
                    }
                }
            }
        }
        joints(builder, rails, drawn);
        // A casting's floor round each steep crossing of two tracks' rails, so the flangeways are grooves, not holes.
        for (int i = 0; i < rails.size(); i++) {
            Rail rail = rails.get(i);
            for (int j = i + 1; j < rails.size(); j++) {
                Rail other = rails.get(j);
                if (other.track == rail.track) {
                    continue;
                }
                for (double[] crossingAt : steepCrossings(rail, other)) {
                    int k = (int) crossingAt[0];
                    double at = crossingAt[1];
                    double u = (at - rail.s[k]) / (rail.s[k + 1] - rail.s[k]);
                    Vec3d p = rail.centres[k].lerp(rail.centres[k + 1], u), dir = rail.dirs[k];
                    Vec3d otherDir = other.dirs[nearestIndex(other, p)];
                    Vec3d f = new Vec3d(dir.x(), 0, dir.z()).normalize(), g = new Vec3d(otherDir.x(), 0, otherDir.z()).normalize();
// Laid along the line halving the narrow angle between the two rails, as long as their heads overlap
                    // there and a flangeway wider than a head, so it lies under them and doesn't stick out beside them.
                    if (f.dot(g) < 0) {
                        g = g.scale(-1);
                    }
                    Vec3d along = f.add(g).normalize();
                    double halfAngle = Math.acos(Math.min(1, f.dot(along)));
                    double halfLength = Math.min(12, (HEAD + FLANGEWAY) / Math.max(0.15, Math.tan(halfAngle)));
                    builder.box(TrackMesher.Frame.at(p, along), -(HEAD + FLANGEWAY), HEAD + FLANGEWAY, 1.5, CASTING_TOP, -halfLength, halfLength,
                            TrackMesher.Texture.PLATE, TrackMesher.Texture.PLATE, rail.lights[k]);
                }
            }
        }
        // The rods of each toe with a stand: a head rod across its blades, and the throw rod from it out to the stand, both
        // moving with the blades.
        for (int t = 0; t < places.length; t++) {
            if (places[t] != null) {
                rods(builder, rails, places[t], spec.toes().get(t).stand(), t);
            }
        }
        // Plates on each timber under the rails laid across it; side by side (a wing rail by its vee, a guard rail by its
        // running rail), one plate under both.
        for (int k = 0; k < spec.timbers().size(); k++) {
            if (timberSpans[k] == null) {
                continue;
            }
            Timber timber = spec.timbers().get(k);
            Vec3d f = new Vec3d(timber.dir().x(), 0, timber.dir().z()).normalize(), side = TrackMesher.across(f);
            List<Double> under = new ArrayList<>();
            for (Laid piece : fixed) {
                double a = piece.from().subtract(timber.at()).dot(f), b = piece.to().subtract(timber.at()).dot(f);
                if (a <= 0 && b > 0 || a >= 0 && b < 0) {
                    double lateral = piece.from().lerp(piece.to(), a / (a - b)).subtract(timber.at()).dot(side) / PX;
                    if (lateral >= timberSpans[k][0] - 3 && lateral <= timberSpans[k][1] + 3) {
                        under.add(lateral);
                    }
                }
            }
            under.sort(null);
            TrackMesher.Frame frame = TrackMesher.Frame.at(timber.at(), timber.dir());
            for (int i = 0; i < under.size();) {
                int j = i;
                while (j + 1 < under.size() && under.get(j + 1) - under.get(j) < 6) {
                    j++;
                }
                builder.box(frame, under.get(i) - 3, under.get(j) + 3, 1.5, 2.5, -1, 1, TrackMesher.Texture.PLATE, TrackMesher.Texture.PLATE, k);
                i = j + 1;
            }
        }
        return builder.build(lightPoints.toArray(Vec3d[]::new), chords.stream().mapToDouble(Double::doubleValue).toArray());
    }

    // The toe's routes left to right as seen leaving it; the outermost two's outer rails are its stock rails, and every
    // other rail leaving it lies against the stock rail on its side, as a blade.
    private static void assignBlades(Spec spec, List<Rail> rails, Toe toe, int toeIndex) {
        int count = toe.tracks().size();
        List<Integer> order = new ArrayList<>();
        double[] side = new double[count];
        for (int k = 0; k < count; k++) {
            order.add(k);
            Track track = spec.tracks().get(toe.tracks().get(k));
            boolean start = toe.atStart().get(k);
            double end = start ? track.from() : track.to();
            Vec3d at = track.path().positionAt(end), leaving = track.path().tangentAt(end).scale(start ? 1 : -1);
            double ahead = Math.min(3, track.to() - track.from());
            Vec3d away = track.path().positionAt(start ? end + ahead : end - ahead);
            side[k] = away.subtract(at).dot(TrackMesher.across(leaving));
        }
        order.sort(Comparator.comparingDouble(k -> side[k]));
        int leftmost = order.getFirst(), rightmost = order.getLast();
        Rail leftStock = leavingRail(rails, toe, leftmost, -1), rightStock = leavingRail(rails, toe, rightmost, 1);
        for (int k : order) {
            boolean start = toe.atStart().get(k);
            double closed = toe.closure(k);
            int end = start ? 0 : 1;
            if (k != leftmost) {
                Rail blade = leavingRail(rails, toe, k, -1);
                blade.blades[end] = new Blade(leftStock, start ? -1 : 1, closed);
                blade.bladeToe[end] = toeIndex;
            }
            if (k != rightmost) {
                Rail blade = leavingRail(rails, toe, k, 1);
                blade.blades[end] = new Blade(rightStock, start ? 1 : -1, closed);
                blade.bladeToe[end] = toeIndex;
            }
        }
    }

    // The rail of the toe's k-th track on one side (-1 left, 1 right) as seen leaving the toe: its own side leaving from
    // its from end, the other leaving from its to end.
    private static Rail leavingRail(List<Rail> rails, Toe toe, int k, int side) {
        int track = toe.tracks().get(k);
        int own = toe.atStart().get(k) ? side : -side;
        return rails.get(2 * track + (own < 0 ? 0 : 1));
    }

    // The points where rail crosses other at a shallow angle: where other's offset across it changes sign, from more
    // than a hair one side to the other.
    private static void findFrogs(Rail rail, Rail other) {
        double before = Double.NaN;
        for (int i = 0; i <= rail.last(); i++) {
            double now = rail.offset(i, other, 24);
            if (Double.isNaN(now)) {
                before = Double.NaN;
                continue;
            }
            if (!Double.isNaN(before) && Math.abs(before) > 0.3 && Math.abs(now) > 0.3 && Math.signum(now) != Math.signum(before)
                    && shallow(rail, i, other)) {
                Vec3d across = TrackMesher.across(rail.dirs[i]), otherAcross = TrackMesher.across(other.dirs[nearestIndex(other, rail.centres[i])]);
                // Each rail's track lies away from it, across its direction by -side.
                Vec3d inward = across.scale(-rail.side), otherInward = otherAcross.scale(-other.side);
                boolean acute = inward.dot(otherInward) < 0;
                // A point offset o from the partner (to the right) lies on its inward side when -o across.otherInward > 0.
                int inside = across.dot(otherInward) > 0 ? -1 : 1;
                rail.frogs.add(new Frog(i, other, (int) Math.signum(before), acute, inside));
            }
            if (Math.abs(now) > 0.3) {
                before = now;
            }
        }
    }

    // Where frogs crowd together (two on a rail, against different tracks, within CROWD of each other, as in the middle
    // of a tight scissors), there's no room for vees and wings: those crossings are laid plain instead, like the sides of
    // a diamond, each rail kept a flangeway clear of the other inside its track.
    private static void crowd(List<Rail> rails) {
        Set<Long> crowded = new HashSet<>();
        for (Rail rail : rails) {
            for (Frog a : rail.frogs) {
                for (Frog b : rail.frogs) {
                    if (a != b && a.partner().track != b.partner().track && Math.abs(rail.s[a.index()] - rail.s[b.index()]) < CROWD) {
                        crowded.add(pair(rails, rail, a.partner()));
                        crowded.add(pair(rails, rail, b.partner()));
                    }
                }
            }
        }
        for (Rail rail : rails) {
            rail.frogs.replaceAll(frog -> frog.acute() && crowded.contains(pair(rails, rail, frog.partner()))
                    ? new Frog(frog.index(), frog.partner(), frog.sideBefore(), false, frog.inside())
                    : frog);
        }
    }

    private static long pair(List<Rail> rails, Rail a, Rail b) {
        int i = rails.indexOf(a), j = rails.indexOf(b);
        return (long) Math.min(i, j) << 32 | Math.max(i, j);
    }

    // A rail's stretches: from the toe or the nose of the frog before, to the frog after (bending in a flangeway outside
    // its partner) and on past it as a wing rail. Blades at either end; cut where rails cross steeply.
    private static List<Piece> pieces(Rail rail, List<Rail> rails) {
        LineIndex steep = otherLines(rails, rail.track);
        int n = rail.last();
        int[] heel = {heel(rail, 0), heel(rail, 1)};
        List<Piece> pieces = new ArrayList<>();
        int wingSteps = (int) Math.round(WING / STEP);
        List<Frog> acute = rail.frogs.stream().filter(Frog::acute).toList(), obtuse = rail.frogs.stream().filter(frog -> !frog.acute()).toList();
        // A rail meets a frog either from its throat (coming from the points, inside the other track: it bends out as the
        // wing rail and runs on past the crossing, and its vee carries on after) or, running the other way, from its vee
        // (its nose first, then the wing starting before the crossing and bending out).
        for (int f = 0; f <= acute.size(); f++) {
            Frog before = f == 0 ? null : acute.get(f - 1), after = f == acute.size() ? null : acute.get(f);
            boolean beforeVee = before != null && !fromVee(before), beforeWing = before != null && fromVee(before);
            boolean afterWing = after != null && !fromVee(after), afterNose = after != null && fromVee(after);
            int from = before == null ? 0 : beforeVee ? tip(rail, before) : Math.max(0, before.index() - wingSteps);
            int to = after == null ? n : afterWing ? Math.min(n, after.index() + wingSteps) : tipAhead(rail, after);
            List<TrackMesher.RailPoint> points = new ArrayList<>(), wingAfter = new ArrayList<>(), wingBefore = new ArrayList<>();
            boolean hasBlade = false;
            for (int i = 0; i <= n; i++) {
                if (i < from || i > to) {
                    points.add(absent(rail, i));
                    wingAfter.add(absent(rail, i));
                    wingBefore.add(absent(rail, i));
                    continue;
                }
                TrackMesher.RailPoint point = full(rail, i);
                // Bent out a flangeway from the frog's other rail on its throat side: the nearer frog's, if both.
                Frog bend = afterWing && (!beforeWing || after.index() - i < i - before.index()) ? after : beforeWing ? before : null;
                if (bend != null) {
                    point = wing(rail, i, bend, bend == after);
                }
                if (before == null && rail.blades[0] != null && i < heel[0]) {
                    point = blade(rail, i, rail.blades[0], (double) i / heel[0]);
                    hasBlade = true;
                } else if (after == null && rail.blades[1] != null && i > n - heel[1]) {
                    point = blade(rail, i, rail.blades[1], (double) (n - i) / heel[1]);
                    hasBlade = true;
                }
                // Its own side of the vee, near a frog on its vee side.
                for (Frog vee : new Frog[] {beforeVee ? before : null, afterNose ? after : null}) {
                    if (vee != null) {
                        double toOther = rail.offset(i, vee.partner(), 24);
                        double[] head = nose(toOther, Double.isNaN(toOther) ? 1 : cos(rail, i, vee.partner()), veeSide(vee));
                        double lo = Math.max(point.lo(), head[0]), hi = Math.min(point.hi(), head[1]);
                        point = hi > lo ? new TrackMesher.RailPoint(point.centre(), point.dir(), lo, hi) : absent(rail, i);
                    }
                }
                for (Frog frog : obtuse) {
                    point = pointRail(rail, i, point, frog);
                }
                if (point.present() && crossedAt(rail, point, steep, rail.track)) {
                    point = absent(rail, i);
                }
                // The wing rail's part on the far side of its crossing, laid with the guard rails after the running rails.
                boolean pastAfter = afterWing && i > after.index(), beforeBefore = beforeWing && i < before.index();
                points.add(pastAfter || beforeBefore ? absent(rail, i) : point);
                wingAfter.add(pastAfter || afterWing && i == after.index() ? point : absent(rail, i));
                wingBefore.add(beforeBefore || beforeWing && i == before.index() ? point : absent(rail, i));
            }
            if (afterWing) {
                pieces.add(new Piece(rail, wingAfter, 3, false, after.index()));
            }
            if (beforeWing) {
                pieces.add(new Piece(rail, wingBefore, 3, false, before.index()));
            }
            boolean plain = acute.isEmpty() && rail.blades[0] == null && rail.blades[1] == null;
            boolean closed = hasBlade && (rail.blades[0] != null && rail.blades[0].closed() || rail.blades[1] != null && rail.blades[1].closed());
            pieces.add(new Piece(rail, points, plain ? 0 : closed ? 1 : 2, hasBlade));
        }
        return pieces;
    }

    // Whether a rail meets this frog from its vee: before the crossing it was outside the other track (on its throat side
    // it's inside it, between the points and the frog).
    private static boolean fromVee(Frog frog) {
        return frog.sideBefore() != frog.inside();
    }

    // Which side (across the rail) the frog's other rail lies on its vee side: the side the nose keeps to, and the side the
    // wing keeps clear of.
    private static int veeSide(Frog frog) {
        return fromVee(frog) ? frog.sideBefore() : -frog.sideBefore();
    }

    // Where a vee rail met from its vee ends, past frog: on into the throat while its outer face still meets the other's.
    private static int tipAhead(Rail rail, Frog frog) {
        int i = frog.index();
        while (i < rail.last()) {
            double toOther = rail.offset(i + 1, frog.partner(), 24);
            if (Double.isNaN(toOther) || toOther * frog.sideBefore() > 0.5 || Math.abs(toOther) >= 2 * HEAD - NOSE_WIDTH) {
                break;
            }
            i++;
        }
        return i;
    }

    // A rail's point at i near an obtuse crossing: inside the partner's track it's a point rail, its head kept a
    // flangeway clear of the partner's (gone where nothing's left); outside it, it carries on whole as the knuckle.
    private static TrackMesher.RailPoint pointRail(Rail rail, int i, TrackMesher.RailPoint point, Frog frog) {
        if (!point.present() || Math.abs(rail.s[i] - rail.s[frog.index()]) > 3) {
            return point;
        }
        double toPartner = rail.offset(i, frog.partner(), 24);
        if (Double.isNaN(toPartner) || Math.signum(toPartner) != frog.inside()) {
            return point;
        }
        double clear = HEAD + FLANGEWAY;
        double lo = point.lo(), hi = point.hi();
        if (toPartner > 0) {
            hi = Math.min(hi, toPartner - clear);
        } else {
            lo = Math.max(lo, toPartner + clear);
        }
        if (hi - lo < TIP) {
            return absent(rail, i);
        }
        return new TrackMesher.RailPoint(point.centre(), point.dir(), lo, hi);
    }

    // Whether rail crosses other at point i at a shallow angle (under 35 degrees, where TrackMesher.crossed leaves off).
    private static boolean shallow(Rail rail, int i, Rail other) {
        Vec3d a = rail.dirs[i], b = other.dirs[nearestIndex(other, rail.centres[i])];
        a = new Vec3d(a.x(), 0, a.z()).normalize();
        b = new Vec3d(b.x(), 0, b.z()).normalize();
        return Math.abs(a.dot(b)) > alongside(rail, other.track, rail.centres[i]);
    }

    // Where a piece's tracks' centre lines cross each other, and whether each crossing is steep (DIAMOND_ANGLE or more).
    // Every rail crossing there is laid the same way, whatever its own angle: on curves the four rails of one crossing
    // meet at angles a few degrees apart, and near 35 some would otherwise be laid as a frog and some as a steep cut.
    private static final class Crossings {
        private final List<List<Vec3d>> centres = new ArrayList<>();
        private final java.util.HashMap<Long, List<double[]>> pairs = new java.util.HashMap<>();
        // Spots laid as one casting: x, z and the two tracks whose rails cross there, steeply whatever their angle.
        final List<double[]> zones = new ArrayList<>();
        // Pairs of tracks that leave a toe together: their rails meet in frogs up to 50 degrees wherever they cross.
        final Set<Long> mates = new HashSet<>();
        // Rail crossings decided once (x, z, the two tracks, 1 when steep), so no crossing is laid half as a frog and
        // half as a steep cut when its angle is near the line between them.
        List<double[]> decided = new ArrayList<>();

        Crossings(List<Track> tracks) {
            for (Track track : tracks) {
                List<Vec3d> points = new ArrayList<>();
                int n = Math.max(1, (int) Math.ceil((track.to() - track.from()) / 0.25));
                for (int i = 0; i <= n; i++) {
                    points.add(track.path().positionAt(track.from() + (track.to() - track.from()) * i / n));
                }
                centres.add(points);
            }
        }

        // The crossings of two tracks: each as x, z and 1 when steep.
        List<double[]> of(int a, int b) {
            return pairs.computeIfAbsent((long) Math.min(a, b) << 32 | Math.max(a, b), k -> {
                List<double[]> found = new ArrayList<>();
                List<Vec3d> p = centres.get(Math.min(a, b)), q = centres.get(Math.max(a, b));
                for (int i = 0; i + 1 < p.size(); i++) {
                    Vec3d d = p.get(i + 1).subtract(p.get(i));
                    for (int j = 0; j + 1 < q.size(); j++) {
                        Vec3d e = q.get(j + 1).subtract(q.get(j));
                        double denominator = d.x() * e.z() - d.z() * e.x();
                        if (Math.abs(denominator) < 1e-12) {
                            continue;
                        }
                        Vec3d w = q.get(j).subtract(p.get(i));
                        double t = (w.x() * e.z() - w.z() * e.x()) / denominator, u = (w.x() * d.z() - w.z() * d.x()) / denominator;
                        if (t < 0 || t > 1 || u < 0 || u > 1) {
                            continue;
                        }
                        double cos = Math.abs(d.x() * e.x() + d.z() * e.z()) / (Math.hypot(d.x(), d.z()) * Math.hypot(e.x(), e.z()));
                        Vec3d at = p.get(i).add(d.scale(t));
                        // Steep from DIAMOND_ANGLE: tracks that truly cross make a diamond, laid as a casting. How far its
                        // corners reach: a gauge over the sine of half the angle, and a block.
                        double half = Math.acos(Math.min(1, cos)) / 2;
                        double reach = half < 0.02 ? CROSSING_NEAR : TrackMesher.GAUGE / Math.sin(half) + 1;
                        found.add(new double[] {at.x(), at.z(), cos < Math.cos(Math.toRadians(DIAMOND_ANGLE)) ? 1 : 0, Math.min(reach, 8)});
                    }
                }
                return found;
            });
        }
    }

    // The cosine below which a rail of rail's track crosses one of another track steeply at p: that of 35 degrees, unless
    // their tracks cross near there (within the crossing's reach), when every rail follows that crossing (steep: half
    // DIAMOND_ANGLE or more counts; not: only 50 or more).
    private static double alongside(Rail rail, int otherTrack, Vec3d p) {
        if (rail.crossings != null && otherTrack != rail.track && otherTrack >= 0 && otherTrack < rail.crossings.centres.size()) {
            for (double[] zone : rail.crossings.zones) {
                if ((zone[2] == rail.track && zone[3] == otherTrack || zone[3] == rail.track && zone[2] == otherTrack)
                        && Math.hypot(zone[0] - p.x(), zone[1] - p.z()) < ZONE) {
                    return Math.cos(Math.toRadians(6));
                }
            }
            // A rail crossing already decided (decide): everything near it follows it.
            for (double[] decided : rail.crossings.decided) {
                if ((decided[2] == rail.track && decided[3] == otherTrack || decided[3] == rail.track && decided[2] == otherTrack)
                        && Math.hypot(decided[0] - p.x(), decided[1] - p.z()) < DECIDED) {
                    return Math.cos(Math.toRadians(decided[4] == 1 ? 6 : 60));
                }
            }
            double best = Double.MAX_VALUE;
            int steep = -1;
            for (double[] crossing : rail.crossings.of(rail.track, otherTrack)) {
                double distance = Math.hypot(crossing[0] - p.x(), crossing[1] - p.z());
                if (distance < crossing[3] && distance < best) {
                    best = distance;
                    steep = (int) crossing[2];
                }
            }
            if (steep >= 0) {
                return Math.cos(Math.toRadians(steep == 1 ? DIAMOND_ANGLE / 2 : 50));
            }
        }
        return Math.cos(Math.toRadians(35));
    }

    // Whether a rail's point is where other track crosses it steeply (TrackMesher.crossed), each line by its own
    // crossing's angle.
    private static boolean crossedAt(Rail rail, TrackMesher.RailPoint point, LineIndex steep, int rank) {
        Vec3d centre = point.centre();
        double[] memo = new double[rail.crossings.centres.size()];
        return TrackMesher.crossed(centre, point.dir(), steep.near(centre), rank, line -> {
            int track = line.rank();
            if (track < 0 || track >= memo.length) {
                return Math.cos(Math.toRadians(35));
            }
            if (memo[track] == 0) {
                memo[track] = alongside(rail, track, centre);
            }
            return memo[track];
        });
    }

    private static int nearestIndex(Rail rail, Vec3d p) {
        int best = 0;
        double bestDistance = Double.MAX_VALUE;
        for (int k = 0; k <= rail.last(); k++) {
            double distance = rail.centres[k].subtract(p).horizontalLength();
            if (distance < bestDistance) {
                bestDistance = distance;
                best = k;
            }
        }
        return best;
    }

    // The lines of every rail not of track, and of their diamond guard rails.
    private static LineIndex otherLines(List<Rail> rails, int track) {
        LineIndex lines = new LineIndex();
        for (Rail other : rails) {
            if (other.track != track) {
                other.lines.forEach(lines::add);
                other.guardLines.forEach(lines::add);
            }
        }
        return lines;
    }

    // Rail lines by where they are (cells half a block square), so a point is only checked against those near it: within
    // a cell of it, which is further than any crossing reaches.
    private static final class LineIndex {
        private final java.util.HashMap<Long, List<TrackMesher.RailLine>> cells = new java.util.HashMap<>();

        private static long key(int x, int z) {
            return (long) x << 32 ^ (z & 0xFFFFFFFFL);
        }

        void add(TrackMesher.RailLine line) {
            Vec3d m = line.from().lerp(line.to(), 0.5);
            cells.computeIfAbsent(key((int) Math.floor(m.x() * 2), (int) Math.floor(m.z() * 2)), k -> new ArrayList<>()).add(line);
        }

        private final java.util.HashMap<Long, List<TrackMesher.RailLine>> neighbourhoods = new java.util.HashMap<>();

        List<TrackMesher.RailLine> near(Vec3d p) {
            int cx = (int) Math.floor(p.x() * 2), cz = (int) Math.floor(p.z() * 2);
            return neighbourhoods.computeIfAbsent(key(cx, cz), k -> {
                List<TrackMesher.RailLine> found = new ArrayList<>();
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        List<TrackMesher.RailLine> list = cells.get(key(cx + dx, cz + dz));
                        if (list != null) {
                            found.addAll(list);
                        }
                    }
                }
                return found;
            });
        }
    }

    // Where a rail crosses both rails of another track steeply (a diamond), a guard rail runs a flangeway inside it, from
    // DIAMOND_GUARD before the first crossing to as far past the second, flared at its ends: it keeps the wheels running
    // on the rail true through the gaps the other track's flanges need.
    private static void diamondGuards(Rail rail, List<Rail> rails) {
        for (int track = 0; track < rails.size() / 2; track++) {
            if (track == rail.track) {
                continue;
            }
            double first = Double.MAX_VALUE, last = -Double.MAX_VALUE;
            boolean both = true;
            for (Rail other : new Rail[] {rails.get(2 * track), rails.get(2 * track + 1)}) {
                boolean hit = false;
                for (double[] crossingAt : steepCrossings(rail, other)) {
                    first = Math.min(first, crossingAt[1]);
                    last = Math.max(last, crossingAt[1]);
                    // Flatter than 45 degrees there's no room for them between the crossings: the knuckles guide instead.
                    int k = (int) crossingAt[0];
                    Vec3d d = rail.dirs[k], e = other.dirs[nearestIndex(other, rail.centres[k])];
                    double cos = Math.abs(d.x() * e.x() + d.z() * e.z()) / (Math.hypot(d.x(), d.z()) * Math.hypot(e.x(), e.z()));
                    hit = cos < Math.cos(Math.toRadians(45));
                }
                both &= hit;
            }
            if (!both) {
                continue;
            }
            double from = Math.max(rail.s[0], first + DIAMOND_GUARD), to = Math.min(rail.s[rail.last()], last - DIAMOND_GUARD);
            // With less than a couple of blocks between the crossings there's no room for one: it'd be a stub.
            if (to - from < 2) {
                continue;
            }
            int inward = -rail.side;
            List<TrackMesher.RailPoint> points = new ArrayList<>();
            Vec3d previous = null;
            for (int i = 0; i <= rail.last(); i++) {
                if (rail.s[i] < from || rail.s[i] > to) {
                    points.add(absent(rail, i));
                    previous = null;
                    continue;
                }
                Vec3d across = TrackMesher.across(rail.dirs[i]);
                Vec3d centre = rail.centres[i].add(across.scale(inward * (2 * HEAD + FLANGEWAY) * PX));
                TrackMesher.RailPoint point = flared(new TrackMesher.RailPoint(centre, rail.dirs[i], -HEAD, HEAD), rail.dirs[i], inward,
                        Math.min(rail.s[i] - from, to - rail.s[i]));
                points.add(point);
                if (previous != null) {
                    // Its flangeway is on its outside, towards the running rail.
                    rail.guardLines.add(new TrackMesher.RailLine(previous, point.centre(), across.scale(-inward), rail.track));
                }
                previous = point.centre();
            }
            rail.guards.add(points);
        }
    }

    // Where rails cross steeply each is cut where it would overlap the other's head or flangeway (TrackMesher.crossed),
    // pointwise, so its ends are square and a step short. A crossing casting's are cut on the angle: each end here is
    // carried on to its cut line exactly, parallel to the rail it meets. At a sharp corner the two rails' outer ends
    // so meet in a vee's point, at a wide one in a bent knuckle; and where a rail ends against the other's outer side,
    // its running surface carries on across that rail's outer margin to meet its, so the two read as one casting.
    private static void joints(TrackMesher.Builder builder, List<Rail> rails, java.util.Map<Rail, List<List<TrackMesher.RailPoint>>> drawn) {
        for (Rail rail : rails) {
            List<List<TrackMesher.RailPoint>> runs = drawn.get(rail);
            if (runs == null) {
                continue;
            }
            for (Rail other : rails) {
                if (other.track == rail.track) {
                    continue;
                }
                for (double[] crossingAt : steepCrossings(rail, other)) {
                    int k = (int) crossingAt[0];
                    double u = (crossingAt[1] - rail.s[k]) / (rail.s[k + 1] - rail.s[k]);
                    Vec3d p = rail.centres[k].lerp(rail.centres[k + 1], u);
                    Vec3d inward = TrackMesher.across(other.dirs[nearestIndex(other, p)]).scale(-other.side);
                    boolean through = rail.track < other.track;
                    // The flatter the crossing, the further along the rail its cut ends lie.
                    double sin = Math.max(0.25, Math.abs(rail.dirs[k].normalize().dot(inward)));
                    double within = 0.45 / sin + 0.15;
                    for (List<TrackMesher.RailPoint> run : runs) {
                        for (int i = 0; i < run.size(); i++) {
                            TrackMesher.RailPoint point = run.get(i);
                            if (!point.present() || point.centre().subtract(p).horizontalLength() > within) {
                                continue;
                            }
                            boolean before = i > 0 && !run.get(i - 1).present(), after = i + 1 < run.size() && !run.get(i + 1).present();
                            if (!before && !after) {
                                continue;
                            }
                            // Which of its cut's lines (px in from the other rail) this end faces: the through rail's are
                            // its slot's (the other's flangeway); the cut one's, the other's outer face and the far side
                            // of the flangeway.
                            double at = point.centre().subtract(p).dot(inward) / PX;
                            double near = through ? HEAD : -HEAD, far = HEAD + FLANGEWAY;
                            double w = at < near ? near : at > far ? far : Double.NaN;
                            if (Double.isNaN(w)) {
                                continue;
                            }
                            int light = rail.lights[Math.min(i, rail.lights.length - 1)];
                            joint(builder, point, light, p, inward, w, !through && w == near);
                        }
                    }
                }
            }
        }
    }

    // A rail's end (point) carried on to the line w px in (along inward) from the other rail's centre line through p,
    // at the rail's full profile; with silver, its running surface carried on across the other's margin to meet its.
    private static void joint(TrackMesher.Builder builder, TrackMesher.RailPoint end, int light, Vec3d p, Vec3d inward, double w, boolean silver) {
        Vec3d dir = end.dir().normalize();
        double lo = end.lo(), hi = end.hi();
        double from = end.centre().subtract(p).dot(inward) / PX;
        // Built facing the line.
        if (dir.dot(inward) * (w - from) < 0) {
            dir = dir.scale(-1);
            double l = lo;
            lo = -hi;
            hi = -l;
        }
        double along = dir.dot(inward), sideways = TrackMesher.across(dir).dot(inward);
        if (Math.abs(along) < 0.2) {
            return;
        }
        // Only an end the cut made: its nearer corner within a couple of steps of the line (not some other piece's end
        // that happens to be close by).
        double nearer = Math.min(reach(w, lo, from, along, sideways), reach(w, hi, from, along, sideways));
        if (nearer > 2.5 || nearer < -1) {
            return;
        }
        TrackMesher.RailPoint facing = new TrackMesher.RailPoint(end.centre(), dir, lo, hi);
        Vec3d across = TrackMesher.across(dir);
        TrackMesher.Section section = TrackMesher.Section.at(end.centre(), dir, 1);
        for (int part = 0; part < TrackMesher.RAIL_PROFILE.length; part++) {
            double y0 = TrackMesher.RAIL_PROFILE[part][2], y1 = TrackMesher.RAIL_PROFILE[part][3];
            double[] x = TrackMesher.extent(part, facing);
            if (x[1] - x[0] < 1e-6) {
                continue;
            }
            double z0 = reach(w, x[0], from, along, sideways), z1 = reach(w, x[1], from, along, sideways);
            // Nothing to fill, or not this end's to fill (more than a rail's width away).
            if (Math.max(z0, z1) < 0.05 || Math.min(z0, z1) > 8 / Math.abs(along)) {
                continue;
            }
            z0 = Math.max(0, z0);
            z1 = Math.max(0, z1);
            TrackMesher.Texture top = part == TrackMesher.RUNNING_PART ? TrackMesher.Texture.RUNNING : TrackMesher.Texture.RAIL;
            // A fill's top sits a hair under the rails' (its brown margins a little more), so where it runs under
            // another rail's head or another fill, that one shows and the two never flicker.
            double topY = y1 >= 5 ? y1 - (part == TrackMesher.RUNNING_PART ? 0.02 : 0.04) : y1;
            Vec3d a0 = section.point(x[0], y0), a1 = section.point(x[1], y0), b0 = section.point(x[0], topY), b1 = section.point(x[1], topY);
            Vec3d e0 = dir.scale(z0 * PX), e1 = dir.scale(z1 * PX);
            Vec3d up = section.u();
            builder.face(new Vec3d[] {b0, b1, b1.add(e1), b0.add(e0)}, new double[][] {{x[0] + 8, 0}, {x[1] + 8, 0}, {x[1] + 8, z1}, {x[0] + 8, z0}}, up,
                    top, light);
            builder.face(new Vec3d[] {a0, b0, b0.add(e0), a0.add(e0)}, new double[][] {{0, 16 - y0}, {0, 16 - y1}, {z0, 16 - y1}, {z0, 16 - y0}},
                    across.scale(-1), TrackMesher.Texture.RAIL, light);
            builder.face(new Vec3d[] {b1, a1, a1.add(e1), b1.add(e1)}, new double[][] {{0, 16 - y1}, {0, 16 - y0}, {z1, 16 - y0}, {z1, 16 - y1}},
                    across, TrackMesher.Texture.RAIL, light);
            // Its new end face, on the line (seen across a slot).
            Vec3d endNormal = inward.scale(Math.signum(along));
            builder.face(new Vec3d[] {a0.add(e0), b0.add(e0), b1.add(e1), a1.add(e1)}, new double[][] {{x[0] + 8, 16 - y0}, {x[0] + 8, 16 - y1},
                    {x[1] + 8, 16 - y1}, {x[1] + 8, 16 - y0}}, endNormal, TrackMesher.Texture.RAIL, light);
        }
        if (!silver) {
            return;
        }
        // The running surface on across the other rail's outer margin, a hair above it.
        double[] run = TrackMesher.extent(TrackMesher.RUNNING_PART, facing);
        double top = TrackMesher.RAIL_PROFILE[TrackMesher.RUNNING_PART][3] + 0.02;
        double r = w / 2;
        double f0 = reach(w, run[0], from, along, sideways), f1 = reach(w, run[1], from, along, sideways);
        double g0 = reach(r, run[0], from, along, sideways), g1 = reach(r, run[1], from, along, sideways);
        Vec3d c0 = section.point(run[0], top), c1 = section.point(run[1], top);
        builder.face(new Vec3d[] {c0.add(dir.scale(f0 * PX)), c1.add(dir.scale(f1 * PX)), c1.add(dir.scale(g1 * PX)), c0.add(dir.scale(g0 * PX))},
                new double[][] {{run[0] + 8, f0}, {run[1] + 8, f1}, {run[1] + 8, g1}, {run[0] + 8, g0}}, section.u(), TrackMesher.Texture.RUNNING, light);
    }

    // How far (px) along a rail from a point `from` px out of the through rail, x px across it, the line w px out of the
    // through rail is; along and sideways are how much the rail's forward and across directions run outward.
    private static double reach(double w, double x, double from, double along, double sideways) {
        return (w - from - x * sideways) / along;
    }

    // Where rail crosses other steeply: each as its segment index and distance along rail. Worked out once per pair.
    private static List<double[]> steepCrossings(Rail rail, Rail other) {
        return rail.steepCrossings.computeIfAbsent(other, o -> {
            List<double[]> found = new ArrayList<>();
            for (int i = 0; i < rail.last(); i++) {
                double at = steepCrossing(rail, i, o);
                if (!Double.isNaN(at)) {
                    found.add(new double[] {i, at});
                }
            }
            return found;
        });
    }

    // How far along rail its stretch from point i crosses other steeply (35 degrees or more), or NaN when it doesn't.
    private static double steepCrossing(Rail rail, int i, Rail other) {
        Vec3d a = rail.centres[i], b = rail.centres[i + 1];
        Vec3d d = b.subtract(a);
        for (TrackMesher.RailLine line : other.near(a)) {
            Vec3d e = line.to().subtract(line.from());
            double denominator = d.x() * e.z() - d.z() * e.x();
            if (Math.abs(denominator) < 1e-12) {
                continue;
            }
            Vec3d w = line.from().subtract(a);
            double t = (w.x() * e.z() - w.z() * e.x()) / denominator, u = (w.x() * d.z() - w.z() * d.x()) / denominator;
            if (t < 0 || t > 1 || u < 0 || u > 1) {
                continue;
            }
            double cos = Math.abs(d.x() * e.x() + d.z() * e.z()) / (Math.hypot(d.x(), d.z()) * Math.hypot(e.x(), e.z()));
            if (cos < alongside(rail, other.track, a)) {
                return rail.s[i] + t * (rail.s[i + 1] - rail.s[i]);
            }
        }
        return Double.NaN;
    }

    // Decides every crossing of two tracks' rails once, by its angle where the rails actually cross.
    private static void decide(List<Rail> rails, Crossings crossings) {
        List<double[]> decided = new ArrayList<>();
        for (int i = 0; i < rails.size(); i++) {
            Rail rail = rails.get(i);
            for (int j = i + 1; j < rails.size(); j++) {
                Rail other = rails.get(j);
                if (other.track == rail.track) {
                    continue;
                }
                for (int k = 0; k < rail.last(); k++) {
                    Vec3d a = rail.centres[k], d = rail.centres[k + 1].subtract(a);
                    for (TrackMesher.RailLine line : other.near(a)) {
                        Vec3d e = line.to().subtract(line.from());
                        double denominator = d.x() * e.z() - d.z() * e.x();
                        if (Math.abs(denominator) < 1e-12) {
                            continue;
                        }
                        Vec3d w = line.from().subtract(a);
                        double t = (w.x() * e.z() - w.z() * e.x()) / denominator, u = (w.x() * d.z() - w.z() * d.x()) / denominator;
                        if (t < 0 || t > 1 || u < 0 || u > 1) {
                            continue;
                        }
                        double cos = Math.abs(d.x() * e.x() + d.z() * e.z()) / (Math.hypot(d.x(), d.z()) * Math.hypot(e.x(), e.z()));
                        Vec3d at = a.add(d.scale(t));
                        decided.add(new double[] {at.x(), at.z(), rail.track, other.track, cos < alongside(rail, other.track, at) ? 1 : 0});
                    }
                }
            }
        }
        crossings.decided = decided;
    }

    // Where a toe's stand goes: between its first two timbers past the toe (the head ties: by index), on the line square
    // to it through the point halfway between them (rod), forward the way the toe's tracks leave it and across to its
    // right. Null when it hasn't two timbers there.
    public record StandPlace(int[] ties, Vec3d rod, Vec3d forward, Vec3d across) {}

    // The head ties of a toe of the piece: the place it was given (see Toe), or else found among the piece's timbers.
    public static @Nullable StandPlace headTies(Spec spec, int toeIndex) {
        StandPlace place = spec.toes().get(toeIndex).place();
        return place != null ? place : standPlace(spec, toeIndex);
    }

    public static @Nullable StandPlace standPlace(Spec spec, int toeIndex) {
        Toe toe = spec.toes().get(toeIndex);
        Track track = spec.tracks().get(toe.tracks().getFirst());
        boolean start = toe.atStart().getFirst();
        double end = start ? track.from() : track.to();
        Vec3d at = track.path().positionAt(end), forward = track.path().tangentAt(end).scale(start ? 1 : -1);
        forward = new Vec3d(forward.x(), 0, forward.z()).normalize();
        Vec3d across = TrackMesher.across(forward);
        int first = -1, second = -1;
        double firstAlong = Double.MAX_VALUE, secondAlong = Double.MAX_VALUE;
        for (int k = 0; k < spec.timbers().size(); k++) {
            Vec3d rel = spec.timbers().get(k).at().subtract(at);
            double along = rel.dot(forward);
            if (along <= 0 || along > 3 || Math.abs(rel.dot(across)) > 2.5) {
                continue;
            }
            if (along < firstAlong) {
                second = first;
                secondAlong = firstAlong;
                first = k;
                firstAlong = along;
            } else if (along < secondAlong) {
                second = k;
                secondAlong = along;
            }
        }
        if (second < 0) {
            return null;
        }
        Vec3d rod = spec.timbers().get(first).at().lerp(spec.timbers().get(second).at(), 0.5);
        return new StandPlace(new int[] {first, second}, rod, forward, across);
    }

    // A toe's head rod and throw rod (see mesh), from where its blades are drawn at the rod's line.
    private static void rods(TrackMesher.Builder builder, List<Rail> rails, StandPlace place, Vec3d stand, int toeIndex) {
        double out = stand.subtract(place.rod()).dot(place.across()) / PX;
        int side = out >= 0 ? 1 : -1;
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE, near = Double.NaN, shift = 0;
        for (Rail rail : rails) {
            for (int end = 0; end < 2; end++) {
                Blade blade = rail.blades[end];
                if (blade == null || rail.bladeToe[end] != toeIndex) {
                    continue;
                }
                int heel = heel(rail, end), n = rail.last();
                int best = -1;
                double bestAlong = Double.MAX_VALUE;
                for (int k = 0; k < heel; k++) {
                    int i = end == 0 ? k : n - k;
                    double along = Math.abs(rail.centres[i].subtract(place.rod()).dot(place.forward()));
                    if (along < bestAlong) {
                        bestAlong = along;
                        best = k;
                    }
                }
                if (best < 0 || bestAlong > 0.1) {
                    continue;
                }
                int i = end == 0 ? best : n - best;
                double fraction = (double) best / heel;
                double now = middle(blade(rail, i, blade, fraction)).subtract(place.rod()).dot(place.across()) / PX;
                double rest = middle(blade(rail, i, new Blade(blade.stock(), blade.stockSide(), 0), fraction)).subtract(place.rod())
                        .dot(place.across()) / PX;
                lo = Math.min(lo, now);
                hi = Math.max(hi, now);
                if (Double.isNaN(near) || side * now > side * near) {
                    near = now;
                    shift = now - rest;
                }
            }
        }
        if (Double.isNaN(near)) {
            return;
        }
        TrackMesher.Frame frame = TrackMesher.Frame.at(place.rod(), place.forward());
        int light = place.ties()[0];
        // The head rod joins the blades, from the far one to the near one, where the throw rod is pinned to it.
        builder.box(frame, lo - 0.5, hi + 0.5, ROD_BOTTOM, ROD_TOP, -ROD_HALF, ROD_HALF, TrackMesher.Texture.STEEL, TrackMesher.Texture.STEEL, light);
        double crank = out - side * STAND_CRANK + shift;
        builder.box(frame, Math.min(near, crank), Math.max(near, crank), ROD_BOTTOM + 0.1, ROD_TOP - 0.1, -ROD_HALF + 0.1, ROD_HALF - 0.1,
                TrackMesher.Texture.STEEL, TrackMesher.Texture.STEEL, light);        // The lug at the near blade where the two rods are pinned together.
        builder.box(frame, near - 1.2, near + 1.2, ROD_BOTTOM - 0.2, ROD_TOP + 0.3, -ROD_HALF - 0.4, ROD_HALF + 0.4, TrackMesher.Texture.STEEL,
                TrackMesher.Texture.STEEL, light);
    }

    // Where a rail's blade at one end (0 its from end, 1 its to end) has its heel: how many points from that end it is
    // clear of its stock rail. 0 when there's no blade there.
    private static int heel(Rail rail, int end) {
        if (rail.heels[end] < 0) {
            rail.heels[end] = findHeel(rail, end);
        }
        return rail.heels[end];
    }

    private static int findHeel(Rail rail, int end) {
        Blade blade = rail.blades[end];
        int n = rail.last();
        if (blade == null) {
            return 0;
        }
        for (int k = 0; k <= n; k++) {
            int i = end == 0 ? k : n - k;
            double toStock = rail.offset(i, blade.stock(), 24);
            if (Double.isNaN(toStock) || Math.abs(toStock) >= 2 * HEAD) {
                return Math.max(1, k);
            }
        }
        return n;
    }

    private static boolean isBlade(Rail rail, int i) {
        return rail.blades[0] != null && i < heel(rail, 0) || rail.blades[1] != null && i > rail.last() - heel(rail, 1);
    }

    // A blade's point at i: a wedge from its stock rail's inside face, fraction of the way from its tip to its heel,
    // thickening evenly from TIP to a whole head; moved off the stock rail by OPEN px at the tip when open, closing up
    // to nothing at the heel.
    private static TrackMesher.RailPoint blade(Rail rail, int i, Blade blade, double fraction) {
        double toStock = rail.offset(i, blade.stock(), 24);
        int stockSide = blade.stockSide();
        double width = TIP + (2 * HEAD - TIP) * Math.sqrt(fraction), gap = OPEN * (1 - blade.closure()) * (1 - fraction);
        double face = Double.isNaN(toStock) ? stockSide * -HEAD : toStock - stockSide * HEAD;
        double lo, hi;
        if (stockSide < 0) {
            lo = face + gap;
            hi = lo + width;
        } else {
            hi = face - gap;
            lo = hi - width;
        }
        return new TrackMesher.RailPoint(rail.centres[i], rail.dirs[i], lo, hi);
    }

    // A vee rail's head (px) with the other vee rail's centre offset across, the other ending up on side (-1 left, 1
    // right) past the crossing: its own side of the line halfway between, out to its outer (running) face. The two
    // halves start at a point where the outer faces meet, a little before the centres cross, and widen from there. The
    // two meet at an angle (cos, its cosine): the line halfway between them is across this rail by the other's nearest
    // point's offset over cos (1 + cos), half of it only where they're all but parallel.
    private static double[] nose(double toOther, double cos, int side) {
        if (Double.isNaN(toOther)) {
            return new double[] {-HEAD, HEAD};
        }
        double halfway = toOther / (cos * (1 + cos));
        return side < 0 ? new double[] {Math.max(-HEAD, halfway), HEAD} : new double[] {-HEAD, Math.min(HEAD, halfway)};
    }

    // Where a vee rail's nose starts, past frog: back from the crossing to where its outer face meets the other's.
    private static int tip(Rail rail, Frog frog) {
        int i = frog.index();
        while (i > 0) {
            double toOther = rail.offset(i - 1, frog.partner(), 24);
            // (Just past the crossing, within a hair of it, still counts: the frog is where it's clearly past.)
            if (Double.isNaN(toOther) || toOther * frog.sideBefore() < -0.5 || Math.abs(toOther) >= 2 * HEAD - NOSE_WIDTH) {
                break;
            }
            i--;
        }
        return i;
    }

    // A rail's point at i as a wing rail of frog, which is after it along the rail or before it: kept a flangeway outside
    // the frog's other rail, and past the crossing flared out from it towards its end. Where it's held off the other rail
    // it runs the way that does, not its own, so it's cut square to the way it runs there.
    private static TrackMesher.RailPoint wing(Rail rail, int i, Frog frog, boolean after) {
        if (Double.isNaN(rail.offset(i, frog.partner(), 24))) {
            return full(rail, i);
        }
        Vec3d run = wingCentre(rail, Math.min(rail.last(), i + 1), frog, after).subtract(wingCentre(rail, Math.max(0, i - 1), frog, after));
        return new TrackMesher.RailPoint(wingCentre(rail, i, frog, after), run.length() < 1e-9 ? rail.dirs[i] : run.normalize(), -HEAD, HEAD);
    }

    // Where a wing rail's centre is at i: the rail's own place until that would come closer to the frog's other rail than
    // a flangeway between their heads, then held there, the change rounded off over KNEE px so it bends rather than
    // kinks. The two rails meet at an angle, and everything is measured across this one: the other's centre line is
    // further off across it than its nearest point is (which is what offset gives, as far across), and so is the gap to
    // keep, each by the angle's cosine.
    private static Vec3d wingCentre(Rail rail, int i, Frog frog, boolean after) {
        double toOther = rail.offset(i, frog.partner(), 24);
        if (Double.isNaN(toOther)) {
            return rail.centres[i];
        }
        // Past the crossing it flares out, by up to FLARE px over its last FLARE_LENGTH.
        double toEnd = after ? rail.s[frog.index()] + WING - rail.s[i] : rail.s[i] - (rail.s[frog.index()] - WING);
        boolean past = after ? i > frog.index() : i < frog.index();
        double flare = !past || toEnd >= FLARE_LENGTH ? 0 : FLARE * (1 - Math.max(0, toEnd) / FLARE_LENGTH);
        double cos = cos(rail, i, frog.partner());
        double other = toOther / (cos * cos), gap = (2 * HEAD + FLANGEWAY + flare) / cos;
        // Side -1 keeps to the other's left, 1 to its right.
        double shift = veeSide(frog) < 0 ? softMin(0, other - gap) : -softMin(0, -(other + gap));
        return rail.centres[i].add(TrackMesher.across(rail.dirs[i]).scale(shift * PX));
    }

    // The cosine of the angle between a rail at i and another where that runs by it, seen from above: never taken as
    // less than a half (60 degrees, steeper than any frog).
    private static double cos(Rail rail, int i, Rail other) {
        Vec3d a = rail.dirs[i], b = other.dirs[nearestIndex(other, rail.centres[i])];
        a = new Vec3d(a.x(), 0, a.z()).normalize();
        b = new Vec3d(b.x(), 0, b.z()).normalize();
        return Math.max(0.5, Math.abs(a.dot(b)));
    }

    // The smaller of a and b, rounded off where they're within KNEE of each other.
    private static double softMin(double a, double b) {
        return (a + b - Math.sqrt((a - b) * (a - b) + KNEE * KNEE)) / 2;
    }

    // A wing or guard rail point moved out (side, across dir) as it nears its end: by up to FLARE px over FLARE_LENGTH.
    private static TrackMesher.RailPoint flared(TrackMesher.RailPoint point, Vec3d dir, int side, double toEnd) {
        double out = toEnd >= FLARE_LENGTH ? 0 : FLARE * (1 - Math.max(0, toEnd) / FLARE_LENGTH);
        return new TrackMesher.RailPoint(point.centre().add(TrackMesher.across(dir).scale(side * out * PX)), point.dir(), point.lo(), point.hi());
    }

    // A guard rail beside a rail (inward: 1 to its right, -1 to its left), GUARD long and centred on point at, a
    // flangeway inside its head, flared at both ends towards the middle of the track.
    private static List<TrackMesher.RailPoint> guard(Rail rail, int at, int inward) {
        List<TrackMesher.RailPoint> points = new ArrayList<>();
        for (int i = 0; i <= rail.last(); i++) {
            double fromMiddle = Math.abs(rail.s[i] - rail.s[at]);
            if (fromMiddle > GUARD / 2) {
                points.add(absent(rail, i));
                continue;
            }
            Vec3d centre = rail.centres[i].add(TrackMesher.across(rail.dirs[i]).scale(inward * (2 * HEAD + FLANGEWAY) * PX));
            points.add(flared(new TrackMesher.RailPoint(centre, rail.dirs[i], -HEAD, HEAD), rail.dirs[i], inward, GUARD / 2 - fromMiddle));
        }
        return points;
    }

    // A point cut back from the pieces laid before it where they'd overlap: by each one alongside it, on the side that
    // leaves more of it. Gone when nothing's left.
    private static TrackMesher.RailPoint clip(TrackMesher.RailPoint point, LaidIndex laid) {
        if (!point.present() || laid.isEmpty()) {
            return point;
        }
        Vec3d f = point.dir().normalize(), side = TrackMesher.across(f);
        Vec3d middle = middle(point);
        double lo = point.lo(), hi = point.hi();
        for (Laid other : laid.near(middle)) {
            Vec3d along = other.to().subtract(other.from());
            double length = along.length();
            if (length < 1e-9) {
                continue;
            }
            along = along.scale(1 / length);
            if (Math.abs(along.dot(f)) < Math.cos(Math.toRadians(35))) {
                continue;
            }
            double t = middle.subtract(other.from()).dot(along);
            if (t < -0.5 * PX || t > length + 0.5 * PX) {
                continue;
            }
            Vec3d d = other.from().add(along.scale(Math.clamp(t, 0, length))).subtract(point.centre());
            if (Math.abs(d.y()) > 2 * PX) {
                continue;
            }
            double o = d.dot(side) / PX, a = o - other.half() + 0.01, b = o + other.half() - 0.01;
            if (b <= lo || a >= hi) {
                continue;
            }
            if (a - lo >= hi - b) {
                hi = Math.min(hi, a);
            } else {
                lo = Math.max(lo, b);
            }
            if (hi - lo < 1e-3) {
                return new TrackMesher.RailPoint(point.centre(), point.dir(), 0, 0);
            }
        }
        return new TrackMesher.RailPoint(point.centre(), point.dir(), lo, hi);
    }

    // Leaves out runs of rail too small to be anything but scraps: under SCRAP blocks long, or never as wide as a rail's
    // web.
    private static void dropScraps(List<TrackMesher.RailPoint> points) {
        int i = 0;
        while (i < points.size()) {
            if (!points.get(i).present()) {
                i++;
                continue;
            }
            int end = i;
            double widest = points.get(i).hi() - points.get(i).lo();
            while (end + 1 < points.size() && points.get(end + 1).present()) {
                end++;
                widest = Math.max(widest, points.get(end).hi() - points.get(end).lo());
            }
            if (points.get(end).centre().subtract(points.get(i).centre()).length() < SCRAP || widest < HEAD) {
                for (int k = i; k <= end; k++) {
                    TrackMesher.RailPoint point = points.get(k);
                    points.set(k, new TrackMesher.RailPoint(point.centre(), point.dir(), 0, 0));
                }
            }
            i = end + 1;
        }
    }

    // The middle of a point's head, at the rail bottom.
    private static Vec3d middle(TrackMesher.RailPoint point) {
        return point.centre().add(TrackMesher.across(point.dir()).scale((point.lo() + point.hi()) / 2 * PX));
    }

    private static TrackMesher.RailPoint full(Rail rail, int i) {
        return new TrackMesher.RailPoint(rail.centres[i], rail.dirs[i], -HEAD, HEAD);
    }

    private static TrackMesher.RailPoint absent(Rail rail, int i) {
        return new TrackMesher.RailPoint(rail.centres[i], rail.dirs[i], 0, 0);
    }

    // Where a rail crosses the line square to t through p, as px across t from p, or null when it doesn't.
    private static Double crossing(Rail rail, Vec3d p, Vec3d t) {
        Vec3d f = new Vec3d(t.x(), 0, t.z()).normalize(), side = TrackMesher.across(f);
        for (int i = 0; i < rail.last(); i++) {
            double a = rail.centres[i].subtract(p).dot(f), b = rail.centres[i + 1].subtract(p).dot(f);
            if (a <= 0 && b > 0 || a >= 0 && b < 0) {
                double u = a == b ? 0 : a / (a - b);
                Vec3d x = rail.centres[i].lerp(rail.centres[i + 1], u);
                return x.subtract(p).dot(side) / PX;
            }
        }
        return null;
    }

    private static int nearest(List<Vec3d> points, Vec3d p) {
        int best = 0;
        double bestDistance = Double.MAX_VALUE;
        for (int k = 0; k < points.size(); k++) {
            double distance = points.get(k).subtract(p).length();
            if (distance < bestDistance) {
                bestDistance = distance;
                best = k;
            }
        }
        return best;
    }
}
