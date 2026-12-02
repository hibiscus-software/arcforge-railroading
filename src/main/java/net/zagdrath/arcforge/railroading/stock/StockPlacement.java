/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.phys.AABB;
import net.zagdrath.arcforge.railroading.registry.ModEntityTypes;
import net.zagdrath.arcforge.railroading.registry.ModRegistries;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.TrackShape;
import net.zagdrath.arcforge.railroading.track.geom.CurveHit;
import net.zagdrath.arcforge.railroading.track.geom.Dir8;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;
import net.zagdrath.arcforge.railroading.track.graph.TrackGraph;
import net.zagdrath.arcforge.railroading.track.graph.TrackPosition;
import net.zagdrath.arcforge.railroading.track.graph.TrackStretch;

// Putting stock on the track: its middle over a track block, its front the way asked, its trucks on the rails either
// side wherever they lead (round curves, through turnouts as their switches are set).
public final class StockPlacement {
    // How close two stocks' centre lines may come: nearer than this and they're on the same track, or on tracks that
    // cross. Lines side by side are 3 blocks apart at the least.
    private static final double CLEARANCE = 2;
    // How far away other stock is looked for: further than any two stocks' middles can be and still touch.
    private static final double SEARCH = 64;

    private StockPlacement() {}

    // What a placement would do: stand the stock as pose says, or nothing, for a reason.
    public sealed interface Plan permits Place, Refused {}

    public record Place(ResourceKey<StockDefinition> key, StockDefinition definition, StockPose pose) implements Plan {}

    public record Refused(Reason reason) implements Plan {}

    public enum Reason {
        // No data pack has this stock (the item is from a pack that's gone).
        UNKNOWN("unknown"),
        NOT_TRACK("not_track"),
        // The track ends, or turns too sharply, before all its wheels are on it.
        NO_ROOM("no_room"),
        OCCUPIED("occupied");

        private final String key;

        Reason(String key) {
            this.key = key;
        }

        // The message's key, after message.arcforge_railroading.stock.
        public String key() {
            return key;
        }
    }

    // Plans the stock with its middle on the track block at pos and its front towards facing: along the block's line, or
    // at a crossing along whichever of its two lines is nearer to facing.
    public static Plan plan(ServerLevel level, ResourceKey<StockDefinition> key, BlockPos pos, Vec3d facing) {
        StockDefinition definition = ModRegistries.stock(level.registryAccess(), key);
        if (definition == null) {
            return new Refused(Reason.UNKNOWN);
        }
        Dir8 dir = along(level, pos, facing);
        TrackGraph graph = TrackGraph.get(level);
        TrackPosition middle = dir == null ? null : graph.positionAt(pos, dir);
        if (middle == null) {
            return new Refused(Reason.NOT_TRACK);
        }
        // Enough track each way for the furthest axle however the line bends, and a little over.
        double reach = 2 * Math.max(definition.trucks().front().lead(), -definition.trucks().rear().trail()) + 2;
        TrackStretch stretch = TrackStretch.around(graph, middle, reach, reach);
        StockPose pose = stretch == null ? null : StockPose.solve(stretch, definition);
        if (pose == null) {
            return new Refused(Reason.NO_ROOM);
        }
        return occupied(level, definition, pose) ? new Refused(Reason.OCCUPIED) : new Place(key, definition, pose);
    }

    // The direction along the track at pos nearest to facing, or null when there's no track there.
    private static @Nullable Dir8 along(ServerLevel level, BlockPos pos, Vec3d facing) {
        Dir8 best = null;
        double bestDot = Double.NEGATIVE_INFINITY;
        for (TrackShape line : new TrackShape[] {TrackNodes.shapeAt(level, pos), TrackNodes.crossAt(level, pos)}) {
            if (line == null) {
                continue;
            }
            for (Dir8 dir : new Dir8[] {line.positive(), line.positive().opposite()}) {
                double dot = dir.unit().x() * facing.x() + dir.unit().z() * facing.z();
                if (dot > bestDot) {
                    bestDot = dot;
                    best = dir;
                }
            }
        }
        return best;
    }

    // Whether stock standing as pose says would be in the way of stock already there: the two measured as the lines
    // between their couplers' faces.
    public static boolean occupied(ServerLevel level, StockDefinition definition, StockPose pose) {
        Vec3d front = pose.origin().add(pose.forward().scale(definition.frontAhead()));
        Vec3d rear = pose.origin().add(pose.forward().scale(definition.rearAhead()));
        AABB search = new AABB(pose.origin().x(), pose.origin().y(), pose.origin().z(), pose.origin().x(), pose.origin().y(), pose.origin().z())
                .inflate(SEARCH);
        for (StockEntity other : level.getEntitiesOfClass(StockEntity.class, search, StockEntity::isAlive)) {
            StockDefinition otherDefinition = other.definition();
            if (otherDefinition == null) {
                continue;
            }
            Vec3d origin = TrackNodes.toVec3d(other.position());
            Vec3d otherFront = origin.add(other.forward().scale(otherDefinition.frontAhead()));
            Vec3d otherRear = origin.add(other.forward().scale(otherDefinition.rearAhead()));
            if (CurveHit.segmentDistance(front, rear, otherFront, otherRear) < CLEARANCE) {
                return true;
            }
        }
        return false;
    }

    // Stands the planned stock on the track.
    public static StockEntity place(ServerLevel level, Place plan) {
        StockEntity stock = ModEntityTypes.of(plan.definition().kind()).create(level, EntitySpawnReason.SPAWN_ITEM_USE);
        if (stock == null) {
            throw new IllegalStateException("Stock entities can't be made in " + level.dimension());
        }
        stock.place(plan.key(), plan.pose());
        level.addFreshEntity(stock);
        return stock;
    }
}
