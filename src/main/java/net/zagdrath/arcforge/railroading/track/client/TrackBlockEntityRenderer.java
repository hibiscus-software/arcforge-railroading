/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.track.client;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.data.AtlasIds;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.config.RailroadingConfig;
import net.zagdrath.arcforge.railroading.track.TrackBlock;
import net.zagdrath.arcforge.railroading.track.TrackBlockEntity;
import net.zagdrath.arcforge.railroading.track.TrackConnection;
import net.zagdrath.arcforge.railroading.track.TrackCrossings;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.TrackShape;
import net.zagdrath.arcforge.railroading.track.TrackTurnouts;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// Draws what a track block's model can't: the curves whose primary node it is, and a diagonal block's own straight
// segment. Each curve's mesh is built once (TrackMesher) and kept on the connection; its light is sampled at each tie
// every few ticks, since a long curve crosses light changes. A curve whose primary node isn't loaded on this client is
// drawn by its other node instead.
public class TrackBlockEntityRenderer implements BlockEntityRenderer<TrackBlockEntity, TrackBlockEntityRenderer.State> {
    // The four track textures, by part; the block models reference them all, so they're in the block atlas.
    private static final Map<TrackMesher.Texture, Identifier> TEXTURES = new EnumMap<>(Map.of(
            TrackMesher.Texture.RAIL, ArcforgeRailroading.id("block/track/brown_concrete"),
            TrackMesher.Texture.RUNNING, ArcforgeRailroading.id("block/track/light_gray_concrete"),
            TrackMesher.Texture.PLATE, ArcforgeRailroading.id("block/track/gray_concrete"),
            TrackMesher.Texture.TIE, ArcforgeRailroading.id("block/track/dark_oak_planks"),
            TrackMesher.Texture.IRON, ArcforgeRailroading.id("block/track/cast_iron"),
            TrackMesher.Texture.STEEL, ArcforgeRailroading.id("block/track/steel"),
            TrackMesher.Texture.PAINT_YELLOW, ArcforgeRailroading.id("block/track/yellow_paint"),
            TrackMesher.Texture.PAINT_RED, ArcforgeRailroading.id("block/track/red_paint"),
            TrackMesher.Texture.PAINT_GREEN, ArcforgeRailroading.id("block/track/green_paint")));
    // How often (ticks) a curve's light is sampled again.
    private static final int LIGHT_INTERVAL = 10;

    // A diagonal block's segment is the same at every position, relative to its block: one mesh per diagonal shape.
    private static final Map<TrackShape, TrackMesher.Mesh> DIAGONALS = new EnumMap<>(TrackShape.class);
    // The same without its ties, next to a crossing of its line (see TrackBlock.TIES).
    private static final Map<TrackShape, TrackMesher.Mesh> DIAGONAL_RAILS = new EnumMap<>(TrackShape.class);
    // A crossing's diamond, from its block's corner, by its lines, the first line's phase, and which neighbours it
    // draws: its shape depends on nothing else.
    private static final Map<DiamondKey, TrackMesher.Mesh> DIAMONDS = new HashMap<>();

    private record DiamondKey(TrackShape first, TrackShape second, int phase, int firstBack, int firstAhead, int secondBack, int secondAhead) {}

    // A curve's mesh, from its primary node's block corner, its tie lights, and the surroundings it was meshed for: the
    // ties it leaves out and the rails it gives way to (rechecked with the light, so the mesh follows track built or
    // broken around the curve).
    // A curve's part trimmed by turnouts at its ends (null when they take all of it) is keyed by where it starts and ends.
    private static final class Cached {
        final TrackMesher.@Nullable Mesh mesh;
        final int[] lights;
        final TrackRenderGeometry.CurveParts parts;
        // The track changes it was worked out after (TrackBlockEntity.changes).
        long changes = -1;
        long litAt = Long.MIN_VALUE;

        Cached(TrackMesher.@Nullable Mesh mesh, TrackRenderGeometry.CurveParts parts) {
            this.mesh = mesh;
            this.lights = new int[mesh == null ? 0 : mesh.lightPoints().length];
            this.parts = parts;
        }

        // The curve's segments and its crossings' pieces, as one mesh.
        static Cached of(TrackConnection connection, TrackRenderGeometry.CurveParts parts) {
            Vec3d origin = TrackRenderGeometry.origin(connection.primary());
            List<TrackMesher.Mesh> meshes = new ArrayList<>();
            for (int k = 0; k < parts.segments.size(); k++) {
                boolean[] hidden = parts.surroundings.get(k).hiddenTies();
                meshes.add(TrackMesher.mesh(parts.segments.get(k), origin, t -> !hidden[t], parts.surroundings.get(k).others()));
            }
            for (TrackCrossings.Crossing crossing : parts.crossings) {
                meshes.add(TurnoutMesher.mesh(TrackRenderGeometry.crossing(crossing), origin));
            }
            for (TrackRenderGeometry.CurveCross cross : parts.curveCrossings) {
                meshes.add(TurnoutMesher.mesh(TrackRenderGeometry.curveCrossing(cross), origin));
            }
            return new Cached(meshes.isEmpty() ? null : TrackMesher.Mesh.concat(meshes), parts);
        }
    }

    // A turnout's mesh (or that of the turnouts joined with it, TrackRenderGeometry.Complex), from its node's block
    // corner, keyed by each one's place, routes, length and setting.
    private record TurnoutKey(BlockPos node, Dir8 dir, List<@Nullable TrackConnection> routes, double length, int set, @Nullable BlockPos stand) {
        static TurnoutKey of(TrackTurnouts.Turnout turnout) {
            List<@Nullable TrackConnection> curves = new ArrayList<>();
            turnout.routes().forEach(route -> curves.add(route.curve()));
            return new TurnoutKey(turnout.node(), turnout.dir(), curves, turnout.length(), turnout.setIndex(), turnout.stand());
        }
    }

    // How long a switch takes to throw, in ticks.
    private static final double THROW_TICKS = 10;
    // How many in-between positions a throw shows (each built once, off the render thread).
    private static final int THROW_STEPS = 5;

    // Where throws are meshed: off the render thread, so throwing a switch never holds up a frame.
    private static final java.util.concurrent.ExecutorService MESHER = java.util.concurrent.Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "Railroading turnout mesher");
        thread.setDaemon(true);
        return thread;
    });

    private static final class CachedTurnout {
        final List<TurnoutKey> key;
        final TurnoutMesher.Spec spec;
        // Its mesh, once built; and what's shown until then (where its switches were before they were thrown).
        final java.util.concurrent.CompletableFuture<TrackMesher.Mesh> mesh;
        final TrackMesher.@Nullable Mesh before;
        final Vec3d[] lightPoints;
        final int[] lights;
        // The switches it was meshed for, to see at once when one is thrown.
        final List<TrackBlockEntity.@Nullable SwitchSet> switches;
        // While its switches are being thrown: the routes they're leaving, when they started (in ticks), and the
        // throw's in-between positions as they're built.
        final int @Nullable [] from;
        final double start;
        final List<java.util.concurrent.CompletableFuture<TrackMesher.Mesh>> steps = new ArrayList<>();
        long changes = -1;
        long litAt = Long.MIN_VALUE;

        // Built now (it's new, or the track changed).
        CachedTurnout(List<TurnoutKey> key, TurnoutMesher.Spec spec, Vec3d origin, List<TrackBlockEntity.@Nullable SwitchSet> switches) {
            this(key, spec, java.util.concurrent.CompletableFuture.completedFuture(TurnoutMesher.mesh(spec, origin)), null, switches, null, 0);
        }

        // Thrown from where before shows: the in-between positions, then the new one, built off the render thread.
        CachedTurnout(List<TurnoutKey> key, TurnoutMesher.Spec spec, Vec3d origin, List<TrackBlockEntity.@Nullable SwitchSet> switches,
                TrackMesher.Mesh before, int[] from, double start) {
            this(key, spec, new java.util.concurrent.CompletableFuture<>(), before, switches, from, start);
            for (int step = 0; step < THROW_STEPS; step++) {
                double at = (step + 1.0) / (THROW_STEPS + 1), eased = at * at * (3 - 2 * at);
                steps.add(java.util.concurrent.CompletableFuture.supplyAsync(() -> TurnoutMesher.mesh(spec.moving(from, eased), origin), MESHER));
            }
            java.util.concurrent.CompletableFuture.supplyAsync(() -> TurnoutMesher.mesh(spec, origin), MESHER).whenComplete((done, error) -> {
                if (error != null) {
                    mesh.completeExceptionally(error);
                } else {
                    mesh.complete(done);
                }
            });
        }

        private CachedTurnout(List<TurnoutKey> key, TurnoutMesher.Spec spec, java.util.concurrent.CompletableFuture<TrackMesher.Mesh> mesh,
                TrackMesher.@Nullable Mesh before, List<TrackBlockEntity.@Nullable SwitchSet> switches, int @Nullable [] from, double start) {
            this.key = key;
            this.spec = spec;
            this.mesh = mesh;
            this.before = before;
            this.lightPoints = TurnoutMesher.lightPoints(spec);
            // Every position has the same timbers, so the same lights.
            this.lights = new int[lightPoints.length];
            this.switches = switches;
            this.from = from;
            this.start = start;
        }

        // The newest mesh built: its final one, or where it was thrown from.
        TrackMesher.Mesh latest() {
            TrackMesher.Mesh done = mesh.getNow(null);
            return done != null ? done : before != null ? before : mesh.join();
        }

        // The mesh to draw now: while the switches are being thrown, their blades part way (the latest position built
        // by then), eased in and out over THROW_STEPS steps.
        TrackMesher.Mesh meshAt(double now) {
            double t = from == null ? 1 : (now - start) / THROW_TICKS;
            if (t >= 1 || t < 0) {
                return latest();
            }
            for (int step = Math.min(THROW_STEPS - 1, (int) (t * THROW_STEPS)); step >= 0; step--) {
                TrackMesher.Mesh done = steps.get(step).getNow(null);
                if (done != null) {
                    return done;
                }
            }
            return before != null ? before : latest();
        }
    }

    // The switch settings at the turnouts' ends.
    private static List<TrackBlockEntity.@Nullable SwitchSet> switches(Level level, List<TurnoutKey> turnouts) {
        List<TrackBlockEntity.@Nullable SwitchSet> switches = new ArrayList<>();
        for (TurnoutKey turnout : turnouts) {
            TrackBlockEntity node = TrackNodes.nodeAt(level, turnout.node());
            switches.add(node == null || node.endFacing(turnout.dir()) == null ? null : node.switchAt(node.endFacing(turnout.dir())));
        }
        return switches;
    }

    // Whether two turnouts' keys differ only in how they're set.
    private static boolean onlyThrown(List<TurnoutKey> a, List<TurnoutKey> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int k = 0; k < a.size(); k++) {
            TurnoutKey p = a.get(k), q = b.get(k);
            if (!p.node().equals(q.node()) || p.dir() != q.dir() || !p.routes().equals(q.routes()) || p.length() != q.length()
                    || !java.util.Objects.equals(p.stand(), q.stand())) {
                return false;
            }
        }
        return true;
    }

    // A mesh to draw, its tie lights, and where its origin is from this block.
    record Part(TrackMesher.Mesh mesh, int[] lights, float dx, float dy, float dz) {}

    public static class State extends BlockEntityRenderState {
        final List<Part> parts = new ArrayList<>();
        final TextureAtlasSprite[] sprites = new TextureAtlasSprite[TrackMesher.Texture.values().length];
    }

    public TrackBlockEntityRenderer(BlockEntityRendererProvider.Context context) {}

    // The sprite id of a track part's texture.
    public static Identifier texture(TrackMesher.Texture texture) {
        return TEXTURES.get(texture);
    }

    @Override
    public State createRenderState() {
        return new State();
    }

    @Override
    public void extractRenderState(TrackBlockEntity track, State state, float partialTicks, Vec3 cameraPosition,
            ModelFeatureRenderer.@Nullable CrumblingOverlay breakProgress) {
        BlockEntityRenderer.super.extractRenderState(track, state, partialTicks, cameraPosition, breakProgress);
        state.parts.clear();
        Level level = track.getLevel();
        if (level == null) {
            return;
        }
        BlockPos pos = track.getBlockPos();
        long time = level.getGameTime();
        for (TrackConnection connection : track.connections()) {
            BlockPos primary = connection.primary();
            if (!primary.equals(pos) && level.isLoaded(primary)) {
                continue;
            }
            Cached cached = connection.renderCache() instanceof Cached c ? c : null;
            long changes = TrackBlockEntity.changes();
            if (cached == null || cached.changes != changes) {
                TrackRenderGeometry.CurveParts parts = TrackRenderGeometry.parts(level, connection);
                if (cached == null || !cached.parts.equals(parts)) {
                    cached = Cached.of(connection, parts);
                    connection.setRenderCache(cached);
                }
                cached.changes = changes;
            }
            if (Math.abs(time - cached.litAt) >= LIGHT_INTERVAL) {
                cached.litAt = time;
                light(level, cached.mesh, cached.lights);
            }
            if (cached.mesh != null) {
                state.parts.add(new Part(cached.mesh, cached.lights, primary.getX() - pos.getX(), primary.getY() - pos.getY(),
                        primary.getZ() - pos.getZ()));
            }
        }
        // The turnouts at this node's ends.
        for (Dir8 dir : new Dir8[] {track.shape().positive(), track.shape().positive().opposite()}) {
            CachedTurnout cached = track.turnoutCache().get(dir) instanceof CachedTurnout c ? c : null;
            boolean thrown = cached != null && !cached.switches.equals(switches(level, cached.key));
            long changes = TrackBlockEntity.changes();
            if (cached != null && !thrown && cached.changes == changes) {
                if (Math.abs(time - cached.litAt) >= LIGHT_INTERVAL) {
                    cached.litAt = time;
                    light(level, cached.lightPoints, cached.lights);
                }
            } else {
                TrackTurnouts.Turnout turnout = track.hasConnections() ? TrackTurnouts.at(level, pos, dir) : null;
                // Joined with others (a crossover, a scissors), the first of them draws the lot.
                TrackRenderGeometry.Complex complex = turnout == null ? null : TrackRenderGeometry.complex(level, turnout);
                if (complex == null || !complex.owner().node().equals(pos) || complex.owner().dir() != dir) {
                    track.turnoutCache().remove(dir);
                    continue;
                }
                List<TurnoutKey> key = complex.turnouts().stream().map(TurnoutKey::of).toList();
                if (cached == null || !cached.key.equals(key)) {
                    // Only thrown: the blades move over from where they were.
                    int[] from = null;
                    if (cached != null && onlyThrown(cached.key, key)) {
                        from = new int[key.size()];
                        for (int k = 0; k < key.size(); k++) {
                            from[k] = cached.key.get(k).set();
                        }
                    }
                    TurnoutMesher.Spec spec = complex.spec();
                    Vec3d origin = TrackRenderGeometry.origin(pos);
                    cached = from == null ? new CachedTurnout(key, spec, origin, switches(level, key))
                            : new CachedTurnout(key, spec, origin, switches(level, key), cached.meshAt(time + partialTicks), from, time + partialTicks);
                    track.turnoutCache().put(dir, cached);
                }
                cached.changes = changes;
                cached.litAt = time;
                light(level, cached.lightPoints, cached.lights);
            }
            state.parts.add(new Part(cached.meshAt(time + partialTicks), cached.lights, 0, 0, 0));
        }
        // A joint is only its curves and turnouts; a track block may have its own piece to draw.
        TrackShape shape = track.shape();
        if (!track.isJoint() && shape.isDiagonal() && !track.getBlockState().getValue(TrackBlock.TURNOUT)) {
            boolean ties = !TrackBlock.besideCrossing(level, pos, shape);
            TrackMesher.Mesh mesh = (ties ? DIAGONALS : DIAGONAL_RAILS).computeIfAbsent(shape,
                    s -> TrackMesher.mesh(TrackRenderGeometry.diagonal(BlockPos.ZERO, s), TrackRenderGeometry.origin(BlockPos.ZERO), k -> ties));
            int[] lights = new int[mesh.lightPoints().length];
            Arrays.fill(lights, LightCoordsUtil.getLightCoords(level, pos));
            state.parts.add(new Part(mesh, lights, 0, 0, 0));
        }
        TrackShape cross = track.isJoint() ? null : track.getBlockState().getValue(TrackBlock.CROSS).shape();
        if (cross != null) {
            TrackShape first = track.shape();
            int firstReach = TrackTurnouts.crossingReach(first, cross), crossReach = TrackTurnouts.crossingReach(cross, first);
            DiamondKey key = new DiamondKey(first, cross, first.phaseAt(pos), along(level, pos, first, -1, firstReach), along(level, pos, first, 1, firstReach),
                    along(level, pos, cross, -1, crossReach), along(level, pos, cross, 1, crossReach));
            TrackMesher.Mesh mesh = DIAMONDS.computeIfAbsent(key, k -> DiamondMesher.mesh(new DiamondMesher.Spec(pos, k.first(), k.second(),
                    k.firstBack(), k.firstAhead(), k.secondBack(), k.secondAhead()), TrackRenderGeometry.origin(pos)));
            int[] lights = new int[mesh.lightPoints().length];
            Arrays.fill(lights, LightCoordsUtil.getLightCoords(level, pos));
            state.parts.add(new Part(mesh, lights, 0, 0, 0));
        }
        if (!state.parts.isEmpty()) {
            var atlas = Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(AtlasIds.BLOCKS);
            for (TrackMesher.Texture texture : TrackMesher.Texture.values()) {
                state.sprites[texture.ordinal()] = atlas.getSprite(TEXTURES.get(texture));
            }
        }
    }

    // How many blocks past pos along line (sign -1 back, 1 ahead), up to reach, carry it unbroken.
    private static int along(Level level, BlockPos pos, TrackShape line, int sign, int reach) {
        Dir8 dir = sign > 0 ? line.positive() : line.positive().opposite();
        int k = 0;
        while (k < reach && TrackNodes.runsAlong(level, TrackNodes.step(pos, dir, k + 1), line)) {
            k++;
        }
        return k;
    }

    // Samples the light at these points.
    private static void light(Level level, Vec3d[] points, int[] lights) {
        for (int i = 0; i < points.length && i < lights.length; i++) {
            lights[i] = LightCoordsUtil.getLightCoords(level, BlockPos.containing(points[i].x(), points[i].y(), points[i].z()));
        }
    }

    // Samples a mesh's tie lights.
    private static void light(Level level, TrackMesher.@Nullable Mesh mesh, int[] lights) {
        if (mesh == null) {
            return;
        }
        Vec3d[] points = mesh.lightPoints();
        for (int i = 0; i < points.length; i++) {
            lights[i] = LightCoordsUtil.getLightCoords(level, BlockPos.containing(points[i].x(), points[i].y(), points[i].z()));
        }
    }

    @Override
    public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        if (state.parts.isEmpty()) {
            return;
        }
        List<Part> parts = List.copyOf(state.parts);
        TextureAtlasSprite[] sprites = state.sprites.clone();
        collector.submitCustomGeometry(poseStack, RenderTypes.entitySolid(sprites[0].atlasLocation()), (pose, buffer) -> {
            for (Part part : parts) {
                emit(pose, buffer, part, sprites);
            }
        });
    }

    static void emit(PoseStack.Pose pose, VertexConsumer buffer, Part part, TextureAtlasSprite[] sprites) {
        TrackMesher.Mesh mesh = part.mesh();
        float[] v = mesh.vertices();
        int quads = mesh.quadCount();
        for (int q = 0; q < quads; q++) {
            TextureAtlasSprite sprite = sprites[mesh.textures()[q].ordinal()];
            int light = part.lights()[mesh.lightGroups()[q]];
            for (int corner = 0; corner < 4; corner++) {
                int i = (q * 4 + corner) * TrackMesher.STRIDE;
                buffer.addVertex(pose, v[i] + part.dx(), v[i + 1] + part.dy(), v[i + 2] + part.dz())
                        .setColor(-1)
                        .setUv(sprite.getU(v[i + 3] / 16), sprite.getV(v[i + 4] / 16))
                        .setOverlay(OverlayTexture.NO_OVERLAY)
                        .setLight(light)
                        .setNormal(pose, v[i + 5], v[i + 6], v[i + 7]);
            }
        }
    }

    @Override
    public AABB getRenderBoundingBox(TrackBlockEntity track) {
        return track.renderBox();
    }

    // A curve is drawn from one of its two nodes, so it has to be drawn when that node's chunk section is off screen (or
    // hidden) but the curve isn't: rendered globally, each still culled by its render box, which takes in its curves.
    @Override
    public boolean shouldRenderOffScreen() {
        return true;
    }

    // Curves and turnouts are drawn from as far off as the config says (512 blocks, left alone), where straight
    // track, which is the chunk's own, is drawn as far as the game's render distance.
    @Override
    public int getViewDistance() {
        return RailroadingConfig.VIEW_DISTANCE.get();
    }
}
