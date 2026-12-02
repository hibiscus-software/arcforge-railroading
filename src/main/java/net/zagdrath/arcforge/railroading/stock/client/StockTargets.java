/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock.client;

import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.network.StockUsePayload;
import net.zagdrath.arcforge.railroading.stock.LocomotiveEntity;
import net.zagdrath.arcforge.railroading.stock.StockCollision;
import net.zagdrath.arcforge.railroading.stock.StockDefinition;
import net.zagdrath.arcforge.railroading.stock.StockEntity;
import net.zagdrath.arcforge.railroading.stock.StockFrame;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// The parts of stock a player uses by looking at them: its doors, which open and shut; the driver's chair, which they
// sit down in; and its stores (its tank, a steam locomotive's bunker, an electric one's battery), which they open. Each
// client tick the part under the crosshair is found, the nearest within the player's reach with no block in the way: a
// door by the box round its model, turned as far as it's open; the chair by the box round its own; a store by the box
// its definition gives. StockHud says what it is and
// what using it does; the use key, pressed, does it (the server is asked to), and nothing else that press.
public final class StockTargets {
    // A part aimed at: the stock, which part (a door's place in the definition, StockUsePayload.CHAIR, or one of its
    // stores as StockUsePayload.store has it), what it's called and what using it does.
    public record Target(StockEntity stock, int part, Component name, Component action) {}

    private static final String PREFIX = "message." + ArcforgeRailroading.MODID + ".stock.use.";
    private static @Nullable Target aimed;
    // Whether the use key has been down since it last used a part: held, it doesn't use it again.
    private static boolean held;

    private StockTargets() {}

    // The part the player is looking at, or null.
    public static @Nullable Target aimed() {
        return aimed;
    }

    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        held &= minecraft.options.keyUse.isDown();
        aimed = minecraft.gui.screen() == null ? find(minecraft) : null;
    }

    public static void onInteraction(InputEvent.InteractionKeyMappingTriggered event) {
        Target target = aimed;
        if (target == null || !event.isUseItem()) {
            return;
        }
        if (!held) {
            held = true;
            ClientPacketDistributor.sendToServer(new StockUsePayload(target.stock().getId(), target.part()));
            event.setSwingHand(true);
        } else {
            event.setSwingHand(false);
        }
        event.setCanceled(true);
    }

    private static @Nullable Target find(Minecraft minecraft) {
        LocalPlayer player = minecraft.player;
        if (player == null || player.isSpectator() || !(player.level() instanceof ClientLevel level)) {
            return null;
        }
        Vec3 eye = player.getEyePosition(), look = player.getViewVector(1);
        double reach = player.blockInteractionRange();
        HitResult hit = minecraft.hitResult;
        if (hit != null && hit.getType() == HitResult.Type.BLOCK) {
            reach = Math.min(reach, hit.getLocation().distanceTo(eye));
        }
        Component key = useKey(minecraft.options.keyUse);
        Target best = null;
        for (Entity entity : level.entitiesForRendering()) {
            if (!(entity instanceof StockEntity stock) || !stock.getBoundingBox().inflate(reach).contains(eye)) {
                continue;
            }
            StockDefinition definition = stock.definition();
            StockModel model = definition == null ? null : StockModels.get(definition);
            if (model == null) {
                continue;
            }
            // The eye and the way it looks, in the body's own space: x to its right, y up, z to its back, in blocks.
            StockFrame frame = StockFrame.of(stock.drawnForward(0, 1));
            Vec3d from = local(frame, TrackNodes.toVec3d(eye.subtract(stock.position()))), way = local(frame, TrackNodes.toVec3d(look));
            for (int door = 0; door < definition.doors().size() && door < model.doors().size(); door++) {
                StockCollision.Box box = model.doors().get(door).bounds();
                if (box == null) {
                    continue;
                }
                // The door as it stands is its box turned on its hinge: the ray is turned back the other way instead.
                StockDefinition.Door hung = definition.doors().get(door);
                double turn = -Math.toRadians(hung.swing()) * stock.drawnDoor(door, 1);
                double hingeX = hung.hingeX() * StockDefinition.PX, hingeZ = hung.hingeZ() * StockDefinition.PX;
                Vec3d turnedFrom = turned(from.subtract(new Vec3d(hingeX, 0, hingeZ)), turn).add(new Vec3d(hingeX, 0, hingeZ));
                double at = enters(box, turnedFrom, turned(way, turn));
                if (at < reach) {
                    reach = at;
                    best = new Target(stock, door, stock.partName(hung.name()), Component.translatable(PREFIX + (stock.doorOpen(door) ? "close" : "open"), key));
                }
            }
            StockDefinition.Chair chair = definition.cab().flatMap(StockDefinition.Cab::chair).orElse(null);
            StockCollision.Box seat = model.chair().bounds();
            if (chair != null && seat != null && stock instanceof LocomotiveEntity && stock.getPassengers().isEmpty() && !player.isPassenger()) {
                double at = enters(seat, from, way);
                if (at < reach) {
                    reach = at;
                    best = new Target(stock, StockUsePayload.CHAIR, stock.partName(chair.name()), Component.translatable(PREFIX + "sit", key));
                }
            }
            for (StockDefinition.Hold hold : StockDefinition.Hold.values()) {
                StockDefinition.Store store = definition.store(hold).orElse(null);
                if (store == null) {
                    continue;
                }
                Vec3d min = store.box().min().scale(StockDefinition.PX), max = store.box().max().scale(StockDefinition.PX);
                double at = enters(new StockCollision.Box(min.x(), min.y(), min.z(), max.x(), max.y(), max.z()), from, way);
                if (at < reach) {
                    reach = at;
                    best = new Target(stock, StockUsePayload.store(hold), stock.partName(store.name()), Component.translatable(PREFIX + "open", key));
                }
            }
        }
        return best;
    }

    // What the use key is called: "Right Click" while it's the right mouse button, as it is unless it's been changed.
    private static Component useKey(KeyMapping use) {
        InputConstants.Key key = use.getKey();
        return key.getType() == InputConstants.Type.MOUSE && key.getValue() == InputConstants.MOUSE_BUTTON_RIGHT
                ? Component.translatable("message." + ArcforgeRailroading.MODID + ".stock.right_click") : use.getTranslatedKeyMessage();
    }

    private static Vec3d local(StockFrame frame, Vec3d world) {
        return new Vec3d(world.dot(frame.right()), world.dot(frame.up()), -world.dot(frame.forward()));
    }

    // A point or a direction turned about the upright, anticlockwise seen from above (as a door's swing is measured).
    private static Vec3d turned(Vec3d v, double angle) {
        double cos = Math.cos(angle), sin = Math.sin(angle);
        return new Vec3d(v.x() * cos + v.z() * sin, v.y(), -v.x() * sin + v.z() * cos);
    }

    // How far along a ray (from a point, a unit way) it enters a box: 0 from inside it, infinite when it misses.
    private static double enters(StockCollision.Box box, Vec3d from, Vec3d way) {
        double[] f = {from.x(), from.y(), from.z()}, w = {way.x(), way.y(), way.z()};
        double[] min = {box.minX(), box.minY(), box.minZ()}, max = {box.maxX(), box.maxY(), box.maxZ()};
        double near = 0, far = Double.POSITIVE_INFINITY;
        for (int axis = 0; axis < 3; axis++) {
            if (Math.abs(w[axis]) < 1e-9) {
                if (f[axis] < min[axis] || f[axis] > max[axis]) {
                    return Double.POSITIVE_INFINITY;
                }
                continue;
            }
            double a = (min[axis] - f[axis]) / w[axis], b = (max[axis] - f[axis]) / w[axis];
            near = Math.max(near, Math.min(a, b));
            far = Math.min(far, Math.max(a, b));
        }
        return near <= far ? near : Double.POSITIVE_INFINITY;
    }
}
