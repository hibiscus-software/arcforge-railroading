/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock;

import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.Nullable;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;
import net.zagdrath.arcforge.railroading.track.graph.TrackPosition;
import net.zagdrath.arcforge.railroading.track.graph.TrackStretch;

// How a piece of stock stands on the track: where its model's origin is (on the track's centre line, at the top of the
// rails, midway along the stock), which way its body and each truck face, and where on the track each axle is, from
// the front.
//
// It's fitted as the real thing sits: each truck's first and last axles are on the rails, so the truck lies along the
// chord between them, turned to follow the curve; the body rides on the two truck pivots, so it lies along the chord
// between those, cutting the inside of a curve. On a climb the chords tip with the track.
public record StockPose(Vec3d origin, Vec3d forward, Vec3d frontForward, Vec3d rearForward, List<TrackPosition> axles) {
    public static final Codec<StockPose> CODEC = RecordCodecBuilder.create(i -> i.group(
            StockDefinition.VECTOR.fieldOf("origin").forGetter(StockPose::origin),
            StockDefinition.VECTOR.fieldOf("forward").forGetter(StockPose::forward),
            StockDefinition.VECTOR.fieldOf("front_forward").forGetter(StockPose::frontForward),
            StockDefinition.VECTOR.fieldOf("rear_forward").forGetter(StockPose::rearForward),
            TrackPosition.CODEC.listOf(1, 64).fieldOf("axles").forGetter(StockPose::axles)
    ).apply(i, StockPose::new));

    // How closely the stock's middle is brought to the place asked for, and its trucks to their spacing, in blocks.
    private static final double TOLERANCE = 1e-7;
    // How closely an axle or a truck is put by stepping, in blocks, and how many steps it's given.
    private static final double FINE = 1e-10;
    private static final int STEPS = 16;

    // A truck on the track: where its first and last axles are along the stretch, its pivot (at the bottom of the
    // rails) and the way it faces.
    private record Fit(double lead, double trail, Vec3d pivot, Vec3d forward) {}

    // Where a point of the body's model (in px) is in the world.
    public Vec3d point(Vec3d model) {
        return origin.add(StockFrame.of(forward).point(model.x() * StockDefinition.PX, model.y() * StockDefinition.PX, model.z() * StockDefinition.PX));
    }

    // The stock standing with its middle at the stretch's own position, its front the way that faces. Null when the
    // track doesn't reach under all its axles.
    public static @Nullable StockPose solve(TrackStretch stretch, StockDefinition definition) {
        Vec3d target = stretch.positionAt(0), along = stretch.tangentAt(0);
        // On straight track the front truck's first axle is its own distance ahead; a curve shortens that a little, so
        // the stock is slid along until its middle is where it was asked for.
        double lead = definition.trucks().front().lead();
        for (int round = 0; round < 12; round++) {
            StockPose pose = at(stretch, definition, lead);
            if (pose == null) {
                return null;
            }
            double off = new Vec3d(pose.origin.x(), pose.origin.y() - TrackNodes.RAIL_HEIGHT, pose.origin.z()).subtract(target).dot(along);
            if (Math.abs(off) < TOLERANCE) {
                return pose;
            }
            lead -= off;
        }
        return null;
    }

    // The stock standing with its front truck's first axle lead blocks along the stretch, its front the way the stretch
    // faces: how it stands after its wheels have rolled there. Null when the track doesn't reach under all its axles.
    public static @Nullable StockPose at(TrackStretch stretch, StockDefinition definition, double lead) {
        StockDefinition.Truck front = definition.trucks().front(), rear = definition.trucks().rear();
        Fit frontFit = fit(stretch, lead, front);
        Fit rearFit = frontFit == null ? null : rearFit(stretch, frontFit, front, rear);
        if (rearFit == null) {
            return null;
        }
        Vec3d forward = frontFit.pivot().subtract(rearFit.pivot()).normalize();
        Vec3d origin = frontFit.pivot().subtract(forward.scale(front.pivotAhead()));
        List<TrackPosition> axles = new ArrayList<>();
        axles(stretch, frontFit, front, axles);
        axles(stretch, rearFit, rear, axles);
        return new StockPose(new Vec3d(origin.x(), origin.y() + TrackNodes.RAIL_HEIGHT, origin.z()), forward, frontFit.forward(), rearFit.forward(),
                List.copyOf(axles));
    }

    // A truck with its first axle lead along the stretch: its last axle is where the track is their spacing away, as
    // the crow flies. Null when the track doesn't reach.
    private static @Nullable Fit fit(TrackStretch stretch, double lead, StockDefinition.Truck truck) {
        if (lead > stretch.max() + TOLERANCE || lead < stretch.min() - TOLERANCE) {
            return null;
        }
        Vec3d first = stretch.positionAt(lead);
        double wheelbase = truck.lead() - truck.trail();
        if (wheelbase < TOLERANCE) {
            Vec3d forward = stretch.tangentAt(lead);
            return new Fit(lead, lead, first.add(forward.scale(truck.pivotAhead() - truck.lead())), forward);
        }
        // A chord is never longer than the track it spans, nor (on track that can be built) shorter than half of it.
        double near = lead - wheelbase, far = Math.max(lead - 2 * wheelbase, stretch.min());
        if (near < stretch.min() - TOLERANCE || first.distanceTo(stretch.positionAt(far)) < wheelbase - TOLERANCE) {
            return null;
        }
        // (At the very end of the track the two can be a rounding apart, the wrong way round.)
        far = Math.min(far, near);
        // Moving the last axle back a little lengthens the chord by nearly as much, so stepping it by what the chord
        // is short gets there in a few steps; halving the span between near and far finishes it if that doesn't.
        double trail = near;
        boolean found = false;
        for (int i = 0; i < STEPS && !found; i++) {
            double shortBy = wheelbase - first.distanceTo(stretch.positionAt(trail));
            found = Math.abs(shortBy) < FINE;
            trail = Math.clamp(trail - shortBy, far, near);
        }
        for (int i = 0; i < 60 && !found && near - far > FINE; i++) {
            trail = (near + far) / 2;
            if (first.distanceTo(stretch.positionAt(trail)) < wheelbase) {
                near = trail;
            } else {
                far = trail;
            }
        }
        Vec3d forward = first.subtract(stretch.positionAt(trail)).normalize();
        return new Fit(lead, trail, first.add(forward.scale(truck.pivotAhead() - truck.lead())), forward);
    }

    // The rear truck, behind a front truck already on the track: where its pivot is the body's length from the front
    // one's. Null when the track doesn't reach.
    private static @Nullable Fit rearFit(TrackStretch stretch, Fit frontFit, StockDefinition.Truck front, StockDefinition.Truck rear) {
        double spacing = front.pivotAhead() - rear.pivotAhead();
        // Stepped from where it is on straight track by what the pivots are short of their spacing, as the axles are.
        double lead = frontFit.lead() - (front.lead() - rear.lead());
        for (int i = 0; i < STEPS; i++) {
            Fit fit = fit(stretch, lead, rear);
            if (fit == null) {
                break;
            }
            double shortBy = spacing - fit.pivot().distanceTo(frontFit.pivot());
            if (Math.abs(shortBy) < FINE) {
                return fit;
            }
            lead -= shortBy;
        }
        // Or by halving: its first axle is behind the front truck's last, and no further back than twice as far as on
        // straight track.
        double near = frontFit.trail(), far = frontFit.lead() - 2 * (front.lead() - rear.lead());
        for (int i = 0; i < 60 && near - far > 1e-10; i++) {
            double mid = (near + far) / 2;
            Fit fit = fit(stretch, mid, rear);
            // Off the end of the track is too far back.
            if (fit != null && fit.pivot().distanceTo(frontFit.pivot()) < spacing) {
                near = mid;
            } else {
                far = mid;
            }
        }
        Fit fit = fit(stretch, near, rear);
        return fit != null && Math.abs(fit.pivot().distanceTo(frontFit.pivot()) - spacing) < 1e-6 ? fit : null;
    }

    // Where a fitted truck's axles are on the track: the first and last where they were put, any between them spaced
    // out evenly as they are on the truck.
    private static void axles(TrackStretch stretch, Fit fit, StockDefinition.Truck truck, List<TrackPosition> axles) {
        double wheelbase = truck.lead() - truck.trail();
        for (StockDefinition.Axle axle : truck.axles()) {
            double share = wheelbase < TOLERANCE ? 0 : (truck.lead() - StockDefinition.ahead(axle.z())) / wheelbase;
            axles.add(stretch.at(fit.lead() + (fit.trail() - fit.lead()) * share));
        }
    }
}
