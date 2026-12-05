/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.terminal;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.zagdrath.arcforge.railroading.registry.ModBlockEntityTypes;

// A terminal controller: it works the spots of the run of the liquid terminal it stands beside (all those joined end
// to end with the nearest spot within REACH blocks), telling each, every tick, to load or to unload.
//
// It works in one of two modes. Manual: started (its Start button), every spot with a car stood at it fills it or
// empties it, and when no spot is busy any more it's done; Stop puts everything away at once. Automatic: a car stood
// at a spot is filled or emptied whenever one is there, without being started. Either way, redstone can let it work
// only while it's powered, or only while it isn't, or be ignored.
//
// Its lamp says what it's doing: idle, busy (a spot's equipment is out), or done (a manual run has finished). A
// comparator beside it reads how full the cars being worked are (or how empty, unloading), 15 once a run is done.
public class TerminalControllerBlockEntity extends BlockEntity implements MenuProvider {
    public static final int MANUAL = 0, AUTOMATIC = 1;
    public static final int IGNORED = 0, POWERED = 1, UNPOWERED = 2;
    public static final int IDLE = 0, BUSY = 1, DONE = 2;
    // The menu's buttons.
    public static final int BUTTON_MODE = 0, BUTTON_JOB = 1, BUTTON_REDSTONE = 2, BUTTON_START = 3, BUTTON_STOP = 4;
    // What the menu is told: the settings, the lamp, how many spots it works and how many cars, how far along they are
    // (in hundredths), and whether a manual run is going, and whether redstone lets it work.
    public static final int DATA_MODE = 0, DATA_JOB = 1, DATA_REDSTONE = 2, DATA_LAMP = 3, DATA_SPOTS = 4, DATA_CARS = 5, DATA_PROGRESS = 6,
            DATA_RUNNING = 7, DATA_ALLOWED = 8, DATA_COUNT = 9;
    // How near the controller a spot has to be to be found, in blocks; and how often the run is looked for again.
    private static final int REACH = 24, LOOK_TICKS = 40;

    private int mode = MANUAL, job = TerminalSpot.LOAD, redstone = IGNORED;
    private boolean running, done;
    // Not saved: the spots, the lamp and the rest as last worked out.
    private List<BlockPos> spots = List.of();
    private int cars, progress, comparator;
    private boolean allowed = true;
    private long startedAt;

    private final ContainerData data = new ContainerData() {
        @Override
        public int get(int index) {
            return switch (index) {
                case DATA_MODE -> mode;
                case DATA_JOB -> job;
                case DATA_REDSTONE -> redstone;
                case DATA_LAMP -> getBlockState().getValue(TerminalControllerBlock.LAMP);
                case DATA_SPOTS -> spots.size();
                case DATA_CARS -> cars;
                case DATA_PROGRESS -> progress;
                case DATA_RUNNING -> running ? 1 : 0;
                case DATA_ALLOWED -> allowed ? 1 : 0;
                default -> 0;
            };
        }

        @Override
        public void set(int index, int value) {}

        @Override
        public int getCount() {
            return DATA_COUNT;
        }
    };

    public TerminalControllerBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntityTypes.TERMINAL_CONTROLLER.get(), pos, state);
    }

    public int comparator() {
        return comparator;
    }

    // A button of its menu, pressed.
    public void press(int button) {
        if (!(level instanceof ServerLevel server)) {
            return;
        }
        switch (button) {
            case BUTTON_MODE -> {
                mode = mode == MANUAL ? AUTOMATIC : MANUAL;
                stop(server);
            }
            case BUTTON_JOB -> {
                job = job == TerminalSpot.LOAD ? TerminalSpot.UNLOAD : TerminalSpot.LOAD;
                stop(server);
            }
            case BUTTON_REDSTONE -> redstone = (redstone + 1) % 3;
            case BUTTON_START -> {
                if (mode == MANUAL) {
                    running = true;
                    done = false;
                    startedAt = server.getGameTime();
                    for (TerminalSpot spot : spots(server)) {
                        spot.forgetFinished();
                    }
                }
            }
            case BUTTON_STOP -> stop(server);
            default -> {}
        }
        server.playSound(null, worldPosition, SoundEvents.STONE_BUTTON_CLICK_ON, SoundSource.BLOCKS, 0.4F, 1.2F);
        setChanged();
    }

    // Everything put away at once, and a manual run ended.
    private void stop(ServerLevel level) {
        running = false;
        done = false;
        for (TerminalSpot spot : spots(level)) {
            spot.command(TerminalSpot.NONE, level.getGameTime());
        }
    }

    private List<TerminalSpot> spots(ServerLevel level) {
        List<TerminalSpot> found = new ArrayList<>();
        for (BlockPos pos : spots) {
            if (level.isLoaded(pos) && level.getBlockEntity(pos) instanceof TerminalBlockEntity entity && entity.spot() != null) {
                found.add(entity.spot());
            }
        }
        return found;
    }

    static void serverTick(Level level, BlockPos pos, BlockState state, TerminalControllerBlockEntity controller) {
        if (level instanceof ServerLevel server) {
            controller.tick(server, state);
        }
    }

    private void tick(ServerLevel level, BlockState state) {
        long now = level.getGameTime();
        if (now % LOOK_TICKS == 0 || spots.isEmpty() && now % 10 == 0) {
            List<BlockPos> near = TerminalSpots.get(level).near(worldPosition, REACH);
            spots = near.isEmpty() ? List.of() : TerminalPlacement.run(level, near.getFirst());
        }
        boolean powered = level.hasNeighborSignal(worldPosition);
        allowed = redstone == IGNORED || (redstone == POWERED) == powered;
        boolean working = allowed && (mode == AUTOMATIC || running);
        int busy = 0;
        cars = 0;
        double full = 0;
        for (TerminalSpot spot : spots(level)) {
            if (working) {
                spot.command(job, now);
            }
            if (spot.equipment(job).busy()) {
                busy++;
            }
            double share = spot.progress(level, job);
            if (share >= 0) {
                cars++;
                full += job == TerminalSpot.LOAD ? share : 1 - share;
            }
        }
        progress = cars == 0 ? 0 : (int) Math.round(full / cars * 100);
        // A manual run is done when, a moment after it started, nothing is busy. (Held off by redstone, it waits, its
        // equipment put away, and starts again a moment after it's let go on.)
        if (!allowed) {
            startedAt = now;
        }
        if (mode == MANUAL && running && allowed && now > startedAt + 2 && busy == 0) {
            running = false;
            done = true;
            setChanged();
        }
        int lamp = busy > 0 ? BUSY : done && mode == MANUAL ? DONE : IDLE;
        if (state.getValue(TerminalControllerBlock.LAMP) != lamp) {
            level.setBlock(worldPosition, state.setValue(TerminalControllerBlock.LAMP, lamp), 3);
        }
        int signal = cars > 0 ? Math.max(1, (int) Math.floor(full / cars * 15)) : lamp == DONE ? 15 : 0;
        if (signal != comparator) {
            comparator = signal;
            level.updateNeighbourForOutputSignal(worldPosition, getBlockState().getBlock());
        }
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.putInt("mode", mode);
        output.putInt("job", job);
        output.putInt("redstone", redstone);
        output.putBoolean("running", running);
        output.putBoolean("done", done);
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        mode = Math.clamp(input.getIntOr("mode", MANUAL), MANUAL, AUTOMATIC);
        job = Math.clamp(input.getIntOr("job", TerminalSpot.LOAD), TerminalSpot.LOAD, TerminalSpot.UNLOAD);
        redstone = Math.clamp(input.getIntOr("redstone", IGNORED), IGNORED, UNPOWERED);
        running = input.getBooleanOr("running", false);
        done = input.getBooleanOr("done", false);
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable(getBlockState().getBlock().getDescriptionId());
    }

    @Override
    public AbstractContainerMenu createMenu(int containerId, Inventory inventory, Player player) {
        return new TerminalControllerMenu(containerId, inventory, data, this, ContainerLevelAccess.create(level, worldPosition));
    }
}
