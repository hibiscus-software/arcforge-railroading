/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.stock;

import net.minecraft.core.NonNullList;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.fluid.FluidStacksResourceHandler;
import net.zagdrath.arcforge.railroading.train.Vehicle;

// A locomotive's fuel tank as something to fill and drain: a tank of one fluid, which has to be one its engine burns.
// It's what's in the vehicle's tank when it's made, and what's done to it is done to the vehicle's: it's made for one
// job (a bucket emptied into it) and dropped, as the vehicle's fuel goes down on its own while the engine runs.
public final class FuelTank extends FluidStacksResourceHandler {
    private final Vehicle vehicle;
    private final StockDefinition.Diesel diesel;
    private final Runnable changed;

    // changed is run when what's in the vehicle's tank has been changed through this.
    public FuelTank(Vehicle vehicle, StockDefinition.Diesel diesel, Runnable changed) {
        super(NonNullList.of(FluidStack.EMPTY, vehicle.fuelAmount() > 0 ? new FluidStack(vehicle.fuel(), vehicle.fuelAmount()) : FluidStack.EMPTY),
                diesel.tank().capacity());
        this.vehicle = vehicle;
        this.diesel = diesel;
        this.changed = changed;
    }

    @Override
    public boolean isValid(int index, FluidResource resource) {
        return resource.typeHolder().is(diesel.fuel());
    }

    @Override
    protected void onContentsChanged(int index, FluidStack previousContents) {
        vehicle.setFuel(getResource(0).getFluid(), getAmountAsInt(0));
        changed.run();
    }
}
