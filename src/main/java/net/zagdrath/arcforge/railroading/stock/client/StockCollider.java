/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock.client;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.zagdrath.arcforge.railroading.stock.StockCollision;
import net.zagdrath.arcforge.railroading.stock.StockDefinition;
import net.zagdrath.arcforge.railroading.stock.StockEntity;
import net.zagdrath.arcforge.railroading.stock.StockFrame;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// Stock is solid to this client's player: they walk its decks, climb its steps and are stopped by its hood and cab,
// whichever way it stands, and are carried along when it moves. The game only knows upright boxes, which would do for
// stock on a block axis and nothing else, so it's done here instead: at the end of each client tick, when the player and
// the stock have both moved, where the player has got to is looked at again in the own space of each piece of each
// stock near them (its body, and each truck, turned as it is), where the piece's solid parts are upright boxes
// (StockModel, StockCollision). What the parts would have stopped is undone, and the player is put where they'd have
// got to. A player's moves are their own client's to make, so that's all it takes; the server hears where they are a
// tick later. (Other creatures bump into the stock's parts instead: StockPart.)
//
// A player who has landed on a stock rides with it until they're on the ground again or away from it: each tick they're
// first moved as the part they were over has moved, and turned as it has turned, a jump included.
public final class StockCollider {
    // How far from a stock's box its parts are still looked at, in blocks.
    private static final double NEAR = 4;

    // A piece of a stock: which stock and which piece of it (0 the body, 1 the front truck, 2 the rear).
    private record Key(int stock, int piece) {}

    // A piece's own space this tick: where its origin is, how it's turned, how far along the model its origin is (a
    // truck's pivot), and its solid parts.
    private record Space(Key key, Vec3d origin, StockFrame frame, double pivot, List<StockCollision.Box> boxes) {
        Vec3d local(Vec3d world) {
            Vec3d from = world.subtract(origin);
            return new Vec3d(from.dot(frame.right()), from.dot(frame.up()), pivot - from.dot(frame.forward()));
        }

        Vec3d world(Vec3d local) {
            return origin.add(frame.point(local.x(), local.y(), local.z() - pivot));
        }
    }

    // Where the player's feet were in each piece's space near them at the end of their last tick.
    private static Map<Key, Vec3d> before = new HashMap<>();
    // The piece they're riding on, and the way it faced last tick; and whether they stood on stock at the end of it.
    private static @Nullable Key riding;
    private static Vec3d ridingForward = Vec3d.ZERO;
    private static boolean standing;

    private StockCollider() {}

    public static void onClientTick(ClientTickEvent.Post event) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || !(player.level() instanceof ClientLevel level)) {
            return;
        }
        if (player.isPassenger() || player.isSpectator() || player.noPhysics || !player.isAlive()) {
            before = new HashMap<>();
            riding = null;
            standing = false;
            return;
        }
        Vec3d at = TrackNodes.toVec3d(player.position());
        List<Space> spaces = spaces(level, at);
        boolean moved = false;

        // Riding: moved as the part they're over has moved since their last tick, and turned with it. On the ground, or
        // away from the stock, the ride is over.
        Space ridden = riding == null || player.onGround() ? null : find(spaces, riding);
        Vec3d was = ridden == null ? null : before.get(ridden.key());
        if (was != null) {
            at = at.add(ridden.world(was).subtract(new Vec3d(player.xo, player.yo, player.zo)));
            float turned = Mth.wrapDegrees(yaw(ridden.frame().forward()) - yaw(ridingForward));
            player.setYRot(player.getYRot() + turned);
            player.setYHeadRot(player.getYHeadRot() + turned);
            player.yBodyRot += turned;
            moved = true;
        } else {
            riding = null;
        }

        boolean canStep = player.onGround() || standing;
        double halfWidth = Math.min(player.getBbWidth() / 2.0, StockCollision.HALF_WIDTH), height = player.getBbHeight();
        Vec3 velocity = player.getDeltaMovement();
        Key landedOn = null;
        for (Space space : spaces) {
            Vec3d from = before.get(space.key());
            if (from == null) {
                continue;
            }
            StockCollision.Move move = StockCollision.move(space.boxes(), from, halfWidth, height, space.local(at).subtract(from), canStep);
            if (!move.stopped()) {
                continue;
            }
            at = space.world(from.add(move.moved()));
            moved = true;
            // What they were moving with into the part is gone.
            StockFrame frame = space.frame();
            if (move.landed() || move.blockedUp()) {
                velocity = without(velocity, frame.up(), move.landed() ? -1 : 1);
            }
            if (move.blockedX()) {
                velocity = without(velocity, frame.right(), 0);
            }
            if (move.blockedZ()) {
                velocity = without(velocity, frame.forward(), 0);
            }
            if (move.landed()) {
                landedOn = space.key();
            }
        }

        if (moved) {
            player.setPos(at.x(), at.y(), at.z());
            player.setDeltaMovement(velocity);
        }
        standing = landedOn != null;
        if (standing) {
            player.setOnGround(true);
            player.resetFallDistance();
            riding = landedOn;
        }
        Map<Key, Vec3d> now = new HashMap<>();
        for (Space space : spaces) {
            now.put(space.key(), space.local(at));
            if (space.key().equals(riding)) {
                ridingForward = space.frame().forward();
            }
        }
        before = now;
    }

    // The spaces of every piece of every stock near a point.
    private static List<Space> spaces(ClientLevel level, Vec3d at) {
        List<Space> spaces = new ArrayList<>();
        for (Entity entity : level.entitiesForRendering()) {
            if (!(entity instanceof StockEntity stock) || !stock.getBoundingBox().inflate(NEAR).contains(at.x(), at.y(), at.z())) {
                continue;
            }
            StockDefinition definition = stock.definition();
            StockModel model = definition == null ? null : StockModels.get(definition);
            if (model == null) {
                continue;
            }
            Vec3d origin = TrackNodes.toVec3d(stock.position());
            StockFrame body = StockFrame.of(stock.drawnForward(0, 1));
            spaces.add(new Space(new Key(stock.getId(), 0), origin, body, 0, model.body().boxes()));
            for (int truck = 1; truck <= 2; truck++) {
                double pivot = (truck == 1 ? definition.trucks().front() : definition.trucks().rear()).pivot() * StockDefinition.PX;
                spaces.add(new Space(new Key(stock.getId(), truck), origin.add(body.point(0, 0, pivot)), StockFrame.of(stock.drawnForward(truck, 1)), pivot,
                        (truck == 1 ? model.front() : model.rear()).boxes()));
            }
        }
        return spaces;
    }

    private static @Nullable Space find(List<Space> spaces, Key key) {
        for (Space space : spaces) {
            if (space.key().equals(key)) {
                return space;
            }
        }
        return null;
    }

    // A velocity without its part along a direction: all of it, or with way only what goes that way along it (-1
    // against the direction, 1 with it).
    private static Vec3 without(Vec3 velocity, Vec3d direction, int way) {
        double along = velocity.x * direction.x() + velocity.y * direction.y() + velocity.z * direction.z();
        if (way != 0 && along * way <= 0) {
            return velocity;
        }
        return velocity.subtract(direction.x() * along, direction.y() * along, direction.z() * along);
    }

    // A direction's yaw as the game measures it, in degrees.
    private static float yaw(Vec3d forward) {
        return (float) (Mth.atan2(-forward.x(), forward.z()) * Mth.RAD_TO_DEG);
    }
}
