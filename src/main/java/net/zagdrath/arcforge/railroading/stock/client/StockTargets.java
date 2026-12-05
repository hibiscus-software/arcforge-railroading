/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock.client;

import java.util.List;

import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.network.BellPayload;
import net.zagdrath.arcforge.railroading.network.StockLeverPayload;
import net.zagdrath.arcforge.railroading.network.StockUsePayload;
import net.zagdrath.arcforge.railroading.stock.LocomotiveEntity;
import net.zagdrath.arcforge.railroading.stock.StockCollision;
import net.zagdrath.arcforge.railroading.stock.StockDefinition;
import net.zagdrath.arcforge.railroading.stock.StockEntity;
import net.zagdrath.arcforge.railroading.stock.StockFrame;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// The parts of stock a player works by looking at them. Its doors, which open and shut; the driver's chair, which they
// sit down in; and its stores (its tank, a steam locomotive's bunker, an electric one's battery), which they open: all
// with the use key. And the handles on a locomotive's control stand: its throttle, its reverser and its brake, which
// the scroll wheel moves a place at a time, up for more; and its horn's, which sounds the horn for as long as the use
// key is held on it, and its bell's, which each press of the use key turns on or off.
//
// Each client tick the part under the crosshair is found, the nearest within the player's reach with no block in the
// way: a door by the box round its model, turned as far as it's open; the chair by the box round its own; a store by
// the box its definition gives; a handle by its own shape, swung as far as the handle is, or, by a look that passes
// between handles, the one it passes nearest (LeverAim). Nor is a part found through the stock itself: its walls
// (windows and all), its hood, its floor and its doors as they stand hide what's behind them, as the solid boxes
// players bump into. StockHud says what it is and what working it does; the use key or the wheel does it (the server
// is asked to), and nothing else that press or that turn of the wheel.
public final class StockTargets {
    // A part aimed at: the stock; which part (a door's place in the definition, StockUsePayload.CHAIR, one of its
    // stores as StockUsePayload.store has it, or StockUsePayload.CARGO) or, for a handle, which control; what it's
    // called; for a handle, where it's set, among its places; and what working it does.
    public record Target(StockEntity stock, int part, StockDefinition.@Nullable Control lever, Component name, @Nullable Component state, Component action) {}

    private static final String PREFIX = "message." + ArcforgeRailroading.MODID + ".stock.use.";
    private static final String STOCK = "message." + ArcforgeRailroading.MODID + ".stock.";
    // The reverser's places, as the language file has them, from reverse up.
    private static final List<String> REVERSER = List.of("reverse", "neutral", "forward");
    // And a light switch's.
    private static final List<String> LIGHT = List.of("off", "dim", "bright");
    // How near a handle a look that's on none of them has to pass to be on it, in blocks.
    private static final double LEVER_MARGIN = 1.5 * StockDefinition.PX;
    // How much nearer than a part something solid has to be to hide it, in blocks: a part set in a wall, or standing
    // against one, isn't hidden by it.
    private static final double HIDES = StockDefinition.PX;
    private static @Nullable Target aimed;
    // Whether the use key has been down since it last used a part: held, it doesn't use it again.
    private static boolean held;
    // The locomotive whose horn's handle the use key is held on, by its entity's id; -1 when it isn't held on one.
    private static int horn = -1;

    private StockTargets() {}

    // The part the player is looking at, or null.
    public static @Nullable Target aimed() {
        return aimed;
    }

    // The locomotive whose horn the player is sounding by its handle, by its entity's id, or -1 (StockControls tells
    // the server).
    public static int horn() {
        return horn;
    }

    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        held &= minecraft.options.keyUse.isDown();
        // A horn's handle is held for as long as the use key is, wherever the player looks meanwhile: the handle moves
        // from under the crosshair as it's worked.
        if (!held) {
            horn = -1;
        }
        aimed = minecraft.gui.screen() == null ? find(minecraft) : null;
    }

    public static void onInteraction(InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isUseItem()) {
            return;
        }
        Target target = aimed;
        if (horn == -1 && (target == null || target.lever() != null && !target.lever().pressed())) {
            return;
        }
        if (!held) {
            held = true;
            if (target.lever() == StockDefinition.Control.HORN) {
                horn = target.stock().getId();
            } else if (target.lever() == StockDefinition.Control.BELL) {
                ClientPacketDistributor.sendToServer(new BellPayload(target.stock().getId()));
            } else {
                ClientPacketDistributor.sendToServer(new StockUsePayload(target.stock().getId(), target.part()));
            }
            event.setSwingHand(true);
        } else {
            // (Held, the key goes on holding a horn's handle, and does nothing else.)
            event.setSwingHand(false);
        }
        event.setCanceled(true);
    }

    // The wheel, turned while a handle is looked at, moves the handle and not the hotbar.
    public static void onScroll(InputEvent.MouseScrollingEvent event) {
        Target target = aimed;
        // (Seen from outside, a driver's wheel is the camera's: StockCamera.)
        if (target == null || target.lever() == null || target.lever().pressed() || Minecraft.getInstance().gui.screen() != null || StockCamera.zooming()) {
            return;
        }
        int steps = (int) Math.signum(event.getScrollDeltaY());
        if (steps != 0) {
            ClientPacketDistributor.sendToServer(new StockLeverPayload(target.stock().getId(), target.lever().ordinal(), steps));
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
                StockDefinition.Door hung = definition.doors().get(door);
                double at = entersMoved(box, from, way, hung, stock.drawnDoor(door, 1));
                if (at < reach && at <= hidden(stock, definition, model, from, way, door, null) + HIDES) {
                    reach = at;
                    best = new Target(stock, door, null, stock.partName(hung.name()), null, Component.translatable(PREFIX + (stock.doorOpen(door) ? "close" : "open"), key));
                }
            }
            StockDefinition.Chair chair = definition.cab().flatMap(StockDefinition.Cab::chair).orElse(null);
            StockCollision.Box seat = model.chair().bounds();
            if (chair != null && seat != null && stock instanceof LocomotiveEntity && stock.getPassengers().isEmpty() && !player.isPassenger()) {
                double at = StockCollision.enters(seat, from, way);
                if (at < reach && at <= hidden(stock, definition, model, from, way, -1, null) + HIDES) {
                    reach = at;
                    best = new Target(stock, StockUsePayload.CHAIR, null, stock.partName(chair.name()), null, Component.translatable(PREFIX + "sit", key));
                }
            }
            for (StockDefinition.Hold hold : StockDefinition.Hold.values()) {
                StockDefinition.Store store = definition.store(hold).orElse(null);
                if (store == null) {
                    continue;
                }
                Vec3d min = store.box().min().scale(StockDefinition.PX), max = store.box().max().scale(StockDefinition.PX);
                StockCollision.Box held = new StockCollision.Box(min.x(), min.y(), min.z(), max.x(), max.y(), max.z());
                double at = StockCollision.enters(held, from, way);
                if (at < reach && at <= hidden(stock, definition, model, from, way, -1, held) + HIDES) {
                    reach = at;
                    best = new Target(stock, StockUsePayload.store(hold), null, stock.partName(store.name()), null, Component.translatable(PREFIX + "open", key));
                }
            }
            StockDefinition.Cargo cargo = definition.cargo().orElse(null);
            if (cargo != null) {
                Vec3d min = cargo.box().min().scale(StockDefinition.PX), max = cargo.box().max().scale(StockDefinition.PX);
                StockCollision.Box held = new StockCollision.Box(min.x(), min.y(), min.z(), max.x(), max.y(), max.z());
                double at = StockCollision.enters(held, from, way);
                boolean found;
                if (at > 0) {
                    found = at <= hidden(stock, definition, model, from, way, -1, held) + HIDES;
                } else {
                    // From inside it (standing in a boxcar): its floor, its walls and its roof are it, as far off as
                    // they are; a look out through a doorway isn't at it, nor one at a door.
                    // (Or its goods, as many as are there.)
                    at = StockCollision.meets(model.body().boxes(), from, way, null);
                    for (int piece = 0; piece < stock.goods() && piece < model.goods().size(); piece++) {
                        at = Math.min(at, StockCollision.meets(model.goods().get(piece).boxes(), from, way, null));
                    }
                    Vec3d met = at < reach ? from.add(way.scale(at)) : null;
                    found = met != null && met.x() >= min.x() - HIDES && met.x() <= max.x() + HIDES && met.y() >= min.y() - HIDES && met.y() <= max.y() + HIDES
                            && met.z() >= min.z() - HIDES && met.z() <= max.z() + HIDES && at <= hidden(stock, definition, model, from, way, -1, null);
                }
                if (at < reach && found) {
                    reach = at;
                    best = new Target(stock, StockUsePayload.CARGO, null, stock.partName(cargo.name()), null, Component.translatable(PREFIX + "open", key));
                }
            }
            List<StockDefinition.Lever> levers = definition.cab().map(StockDefinition.Cab::levers).orElse(List.of());
            if (stock instanceof LocomotiveEntity locomotive && !levers.isEmpty()) {
                // The handles, as far as the look goes before something solid is in its way.
                double clear = Math.min(reach, hidden(stock, definition, model, from, way, -1, null) + HIDES);
                LeverAim.Aim aim = LeverAim.find(levers, model.levers(), lever -> locomotive.drawnLever(lever.control(), 1), from, way, clear, LEVER_MARGIN);
                if (aim != null && aim.at() < reach) {
                    reach = aim.at();
                    StockDefinition.Lever lever = levers.get(aim.lever());
                    Component action = lever.control() == StockDefinition.Control.HORN ? Component.translatable(PREFIX + "sound", key)
                            : lever.control() == StockDefinition.Control.BELL ? Component.translatable(PREFIX + (locomotive.bellRinging() ? "silence" : "ring"), key)
                            : Component.translatable(PREFIX + "scroll");
                    best = new Target(stock, 0, lever.control(), stock.partName(lever.name()), places(lever.control(), locomotive.place(lever.control())), action);
                }
            }
        }
        return best;
    }

    // How far along a look the stock's own solid parts first get in its way: its body's, and its doors' as they stand
    // (but for one door, the one looked for, when one's given). A store's own solid isn't in front of it: apart is the
    // store's box, and no part that touches it counts.
    private static double hidden(StockEntity stock, StockDefinition definition, StockModel model, Vec3d from, Vec3d way, int butDoor, StockCollision.@Nullable Box apart) {
        double at = StockCollision.meets(model.body().boxes(), from, way, apart);
        for (int door = 0; door < definition.doors().size() && door < model.doors().size(); door++) {
            if (door == butDoor) {
                continue;
            }
            StockDefinition.Door hung = definition.doors().get(door);
            double open = stock.drawnDoor(door, 1), angle = hung.angle(open);
            at = Math.min(at, StockCollision.meets(model.doors().get(door).boxes(), back(from, hung, open), turned(way, -angle), apart));
        }
        return at;
    }

    // A handle's places in a row with the one it's in picked out: that one green, the rest light grey, and the strokes
    // between them dark grey. A throttle's or a brake's are its notches, from 0; a reverser's are named, and a horn's
    // and a bell's are off and on.
    private static Component places(StockDefinition.Control control, int place) {
        MutableComponent row = Component.empty();
        for (int i = 0; i < control.places(); i++) {
            if (i > 0) {
                row.append(Component.literal(" / ").withStyle(ChatFormatting.DARK_GRAY));
            }
            MutableComponent name = control == StockDefinition.Control.REVERSER ? Component.translatable(STOCK + REVERSER.get(i))
                    : control.pressed() ? Component.translatable(STOCK + (i == 0 ? "off" : "on"))
                    : control.lights() != null ? Component.translatable(STOCK + LIGHT.get(i)) : Component.literal(Integer.toString(i));
            row.append(name.withStyle(i == place ? ChatFormatting.GREEN : ChatFormatting.GRAY));
        }
        return row;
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

    // How far along a ray it enters the box round a door that's open by some share: swung on its hinge and slid along
    // its track. The box as it stands is its box moved; the ray is moved back the other way instead.
    private static double entersMoved(StockCollision.Box box, Vec3d from, Vec3d way, StockDefinition.Door hung, double open) {
        return StockCollision.enters(box, back(from, hung, open), turned(way, -hung.angle(open)));
    }

    // Where a point is in the space of a door as the model has it, shut, when the door is open by some share: slid back,
    // then turned back about its hinge.
    private static Vec3d back(Vec3d point, StockDefinition.Door hung, double open) {
        Vec3d pivot = new Vec3d(hung.hingeX() * StockDefinition.PX, 0, hung.hingeZ() * StockDefinition.PX);
        return turned(point.subtract(hung.slid(open).scale(StockDefinition.PX)).subtract(pivot), -hung.angle(open)).add(pivot);
    }
}
