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

// A stock's tank as something to fill and drain: a tank of one fluid, which has to be one its definition says it holds
// (what a locomotive's engine runs on; any liquid, or for a pressure vessel any gas, for a tank that's a load). It's what's in the vehicle's tank when
// it's made, and what's done to it is done to the vehicle's: it's made for one job (a bucket emptied into it) and
// dropped, as a locomotive's goes down on its own while the engine runs.
public final class StockTank extends FluidStacksResourceHandler {
    private final Vehicle vehicle;
    private final StockDefinition definition;
    private final Runnable changed;

    // The definition has to have a tank. changed is run when what's in the vehicle's tank has been changed through this.
    public StockTank(Vehicle vehicle, StockDefinition definition, Runnable changed) {
        super(NonNullList.of(FluidStack.EMPTY, vehicle.fluidAmount() > 0 ? new FluidStack(vehicle.fluid(), vehicle.fluidAmount()) : FluidStack.EMPTY),
                definition.store(StockDefinition.Hold.TANK).orElseThrow().capacity());
        this.vehicle = vehicle;
        this.definition = definition;
        this.changed = changed;
    }

    @Override
    public boolean isValid(int index, FluidResource resource) {
        return definition.holds(resource.getFluid());
    }

    @Override
    protected void onContentsChanged(int index, FluidStack previousContents) {
        vehicle.setFluid(getResource(0).getFluid(), getAmountAsInt(0));
        changed.run();
    }
}
