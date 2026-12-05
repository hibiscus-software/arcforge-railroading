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
import net.minecraft.client.Options;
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
//
// A piece's ladders are climbed as the game's are: at a ladder the player falls slowly, goes up while they hold forward
// against it or jump, and stays put while they sneak. The ladder keeps them outside its line of rungs, so they follow
// it up wherever it leads, and at its top they go on over.
public final class StockCollider {
    // The speed downwards, in blocks a tick, of something standing: a tick of the game's gravity after its drag.
    private static final double STANDING_FALL = -0.0784;
    // On a ladder: how fast the player climbs, and at most falls and moves sideways, in blocks a tick.
    private static final double CLIMB = 0.15, LADDER_SPEED = 0.15;
    // How far from a stock's box its parts are still looked at, in blocks.
    private static final double NEAR = 4;

    // A piece of a stock: which stock and which piece of it (0 the body, 1 the front truck, 2 the rear).
    private record Key(int stock, int piece) {}

    // A piece's own space this tick: where its origin is, how it's turned, how far along the model its origin is (a
    // truck's pivot), and its solid parts.
    private record Space(Key key, Vec3d origin, StockFrame frame, double pivot, List<StockCollision.Box> boxes, List<StockCollision.Ladder> ladders) {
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
    // Whether they were on one of its ladders.
    private static boolean climbing;
    // The stock they were sitting in last tick, by its entity's id, or -1.
    private static int seated = -1;
    // How far above where they're found a player just up from a seat is taken to have been, in blocks.
    private static final double STOOD_UP = 0.25;
    // Stood where the cab says: how far under it they're put, to come down onto its floor from above as any other
    // would; and how far from it the server may have put them and still have meant it (a stock at its fastest is drawn
    // some blocks behind the server's), in blocks.
    private static final double STOOD_DROP = 0.05, STOOD_NEAR = 8;

    private StockCollider() {}

    public static void onClientTick(ClientTickEvent.Post event) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || !(player.level() instanceof ClientLevel level)) {
            return;
        }
        if (player.isPassenger() || player.isSpectator() || player.noPhysics || !player.isAlive()) {
            seated = player.getVehicle() instanceof StockEntity stock ? stock.getId() : -1;
            before = new HashMap<>();
            riding = null;
            standing = false;
            climbing = false;
            return;
        }
        Vec3d at = TrackNodes.toVec3d(player.position());
        List<Space> spaces = spaces(level, at);
        boolean moved = false;
        // Just up from a seat in a stock whose cab says where they stand, they're stood there in the cab as it's drawn
        // here. The server has stood them where its own stock's cab is, and a moving stock is drawn a little behind
        // that: left where the server put them they'd be ahead of the cab, down in the nose, or behind it in the hood.
        Space cab = seated < 0 ? null : find(spaces, new Key(seated, 0));
        if (cab != null && level.getEntity(seated) instanceof StockEntity stock && stock.definition() != null
                && stock.definition().cab().isPresent() && stock.definition().cab().get().exit().isPresent()) {
            Vec3d exit = cab.world(stock.definition().cab().get().exit().get().scale(StockDefinition.PX));
            if (at.distanceTo(exit) <= STOOD_NEAR) {
                at = exit.subtract(new Vec3d(0, STOOD_DROP, 0));
                moved = true;
            }
        }
        // Just up from a seat in a stock, they were stood on its floor and have had a tick to fall into it, with nothing
        // known of where they were before: they're taken to have come down onto it from a little above.
        for (Space space : spaces) {
            if (space.key().stock() == seated && !before.containsKey(space.key())) {
                before.put(space.key(), space.local(at).add(new Vec3d(0, STOOD_UP, 0)));
            }
        }
        seated = -1;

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

        boolean canStep = player.onGround() || standing || climbing;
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
            // What they were moving with into the part is gone. Standing, they're left the fall of one tick, as the game
            // leaves anything standing on a block: it's what holds them down, tick after tick, and without it every
            // other tick they'd count as in the air.
            StockFrame frame = space.frame();
            if (move.landed()) {
                velocity = new Vec3(velocity.x, Math.max(velocity.y, STANDING_FALL), velocity.z);
            } else if (move.blockedUp()) {
                velocity = without(velocity, frame.up(), 1);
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

        // At a ladder it has hold of them, and keeps them outside its rungs.
        Key ladder = null;
        boolean against = false;
        for (Space space : spaces) {
            for (StockCollision.Ladder rungs : space.ladders()) {
                Vec3d local = space.local(at);
                StockCollision.Hold hold = StockCollision.hold(rungs, local, halfWidth, height);
                if (hold == null) {
                    continue;
                }
                ladder = space.key();
                against |= hold.against();
                if (!hold.at().equals(local)) {
                    at = space.world(hold.at());
                    moved = true;
                    velocity = without(velocity, rungs.axis() == 0 ? space.frame().right() : space.frame().forward(), 0);
                }
            }
        }
        climbing = ladder != null;
        if (climbing) {
            Options options = Minecraft.getInstance().options;
            double rise = Math.max(velocity.y, -LADDER_SPEED);
            if (options.keyJump.isDown() || options.keyUp.isDown() && against) {
                rise = CLIMB;
            } else if (player.isShiftKeyDown()) {
                rise = Math.max(rise, 0);
            }
            velocity = new Vec3(Mth.clamp(velocity.x, -LADDER_SPEED, LADDER_SPEED), rise, Mth.clamp(velocity.z, -LADDER_SPEED, LADDER_SPEED));
            player.resetFallDistance();
            riding = ladder;
        }

        if (moved) {
            player.setPos(at.x(), at.y(), at.z());
        }
        if (moved || climbing) {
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
            // With the body go the driver's chair and every door: one that swings while it's shut (or nearer shut than
            // open), as an open one is out of the way; one that only slides where it has slid to, as it stands square
            // to the stock all the way.
            List<StockCollision.Box> boxes = new ArrayList<>(model.body().boxes());
            boxes.addAll(model.chair().boxes());
            for (int door = 0; door < model.doors().size() && door < definition.doors().size(); door++) {
                StockDefinition.Door hung = definition.doors().get(door);
                float open = stock.drawnDoor(door, 1);
                if (hung.swing() == 0) {
                    Vec3d slid = hung.slid(open).scale(StockDefinition.PX);
                    for (StockCollision.Box box : model.doors().get(door).boxes()) {
                        boxes.add(new StockCollision.Box(box.minX() + slid.x(), box.minY() + slid.y(), box.minZ() + slid.z(),
                                box.maxX() + slid.x(), box.maxY() + slid.y(), box.maxZ() + slid.z()));
                    }
                } else if (open < 0.5) {
                    boxes.addAll(model.doors().get(door).boxes());
                }
            }
            // And what's there of its cargo's goods.
            for (int piece = 0; piece < stock.goods() && piece < model.goods().size(); piece++) {
                boxes.addAll(model.goods().get(piece).boxes());
            }
            spaces.add(new Space(new Key(stock.getId(), 0), origin, body, 0, boxes, model.body().ladders()));
            for (int truck = 1; truck <= 2; truck++) {
                double pivot = (truck == 1 ? definition.trucks().front() : definition.trucks().rear()).pivot() * StockDefinition.PX;
                spaces.add(new Space(new Key(stock.getId(), truck), origin.add(body.point(0, 0, pivot)), StockFrame.of(stock.drawnForward(truck, 1)), pivot,
                        (truck == 1 ? model.front() : model.rear()).boxes(), (truck == 1 ? model.front() : model.rear()).ladders()));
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
