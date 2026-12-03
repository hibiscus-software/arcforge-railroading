/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock.client;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;

import org.jspecify.annotations.Nullable;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.CalculateDetachedCameraDistanceEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.stock.LocomotiveEntity;
import net.zagdrath.arcforge.railroading.stock.StockDefinition;
import net.zagdrath.arcforge.railroading.stock.StockFrame;
import net.zagdrath.arcforge.railroading.track.TrackNodes;
import net.zagdrath.arcforge.railroading.track.geom.Vec3d;

// The view from outside (F5) of a locomotive being driven. The game's own looks back at the player's head from four
// blocks off, which from a cab is the inside of a wall. This one looks at the middle of the locomotive, from as far
// off as the driver likes: the scroll wheel brings it in and takes it out, and where it's left it stays, from one
// locomotive to the next. It still turns as the driver looks about, and still stops short of a block in its way.
public final class StockCamera {
    // How far off it is: to start with, at its nearest and at its furthest, in blocks; and how much nearer or further a
    // click of the wheel takes it, as a share of where it is.
    private static final float START = 16, NEAREST = 6, FURTHEST = 64, STEP = 1.15F;
    private static float distance = START;
    // The camera's own way of being put somewhere, which the game keeps to itself: null if it can't be got at, when the
    // view stays about the driver's head.
    private static final @Nullable MethodHandle PLACE = place();

    private StockCamera() {}

    // Has the way to place the camera looked for as the game starts, so that not finding it is in the log then.
    public static boolean ready() {
        return PLACE != null;
    }

    private static @Nullable MethodHandle place() {
        try {
            Method method = Camera.class.getDeclaredMethod("setPosition", double.class, double.class, double.class);
            method.setAccessible(true);
            return MethodHandles.lookup().unreflect(method);
        } catch (ReflectiveOperationException | RuntimeException e) {
            ArcforgeRailroading.LOGGER.warn("The camera can't be moved to a locomotive's middle: the view from outside stays about the driver", e);
            return null;
        }
    }

    // The locomotive the player is driving and seeing from outside, or null.
    private static @Nullable LocomotiveEntity seen(Minecraft minecraft) {
        return minecraft.player != null && !minecraft.options.getCameraType().isFirstPerson()
                && minecraft.player.getVehicle() instanceof LocomotiveEntity locomotive ? locomotive : null;
    }

    // Whether the wheel is the camera's just now.
    public static boolean zooming() {
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft.gui.screen() == null && seen(minecraft) != null;
    }

    // The wheel, turned while driving and seeing from outside: up brings the camera in, down takes it out, and the
    // hotbar stays where it is.
    public static void onScroll(InputEvent.MouseScrollingEvent event) {
        if (!zooming() || event.getScrollDeltaY() == 0) {
            return;
        }
        distance = Mth.clamp(distance * (float) Math.pow(STEP, -event.getScrollDeltaY()), NEAREST, FURTHEST);
        event.setCanceled(true);
    }

    // The camera, about to be moved back from what it looks at: put at the locomotive's middle first, and moved back
    // as far as the driver has it.
    public static void onDistance(CalculateDetachedCameraDistanceEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        LocomotiveEntity locomotive = seen(minecraft);
        Camera camera = event.getCamera();
        if (locomotive == null || camera.entity() != minecraft.player) {
            return;
        }
        StockDefinition definition = locomotive.definition();
        if (PLACE != null && definition != null) {
            float partial = camera.getCameraEntityPartialTicks(minecraft.getDeltaTracker());
            Vec3d low = definition.bounds().min(), high = definition.bounds().max();
            Vec3 middle = locomotive.getPosition(partial).add(TrackNodes.toVec3(StockFrame.of(locomotive.drawnForward(0, partial))
                    .point((low.x() + high.x()) / 2 * StockDefinition.PX, (low.y() + high.y()) / 2 * StockDefinition.PX, (low.z() + high.z()) / 2 * StockDefinition.PX)));
            try {
                PLACE.invoke(camera, middle.x, middle.y, middle.z);
            } catch (Throwable e) {
                throw new IllegalStateException(e);
            }
        }
        event.setDistance(distance);
    }
}
