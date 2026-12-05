/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.gametest;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.gametest.framework.TestEnvironmentDefinition;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Rotation;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;

// In-game tests, run with `gradlew runGameTestServer` or `/test runall` in a dev client.
public final class RailroadingGameTests {
    private static final DeferredRegister<Consumer<GameTestHelper>> FUNCTIONS = DeferredRegister.create(Registries.TEST_FUNCTION,
            ArcforgeRailroading.MODID);

    // Every test, by name. All run in the same batch on an empty structure, with PADDING blocks between neighbours:
    // the curve tests build up to 16 blocks out from their origin, the coupling tests lay a line 45 blocks long, for
    // a locomotive and a tank car with room to move, and the yard and ladder tests lay track 54 blocks out.
    private static final int PADDING = 56;
    private static final Map<String, Consumer<GameTestHelper>> TESTS = new LinkedHashMap<>();
    // The tests that take longer than 200 ticks, and how long they're given.
    private static final java.util.Set<String> LONG = java.util.Set.of("terminal_loads");
    private static final int LONG_TICKS = 800;

    static {
        TESTS.put("track_phase_north_south", TrackBlockGameTests::phaseNorthSouth);
        TESTS.put("track_phase_east_west", TrackBlockGameTests::phaseEastWest);
        TESTS.put("track_shape_from_facing", TrackBlockGameTests::shapeFromFacing);
        TESTS.put("track_needs_sturdy_floor", TrackBlockGameTests::needsSturdyFloor);
        TESTS.put("track_has_block_entity", TrackBlockGameTests::hasBlockEntity);
        TESTS.put("track_rail_to_mobs", TrackBlockGameTests::railToMobs);
        TESTS.put("fit_quarter_turn", CurveFitGameTests::quarterTurn);
        TESTS.put("fit_unequal_legs", CurveFitGameTests::unequalLegs);
        TESTS.put("fit_diagonal_extension", CurveFitGameTests::diagonalExtension);
        TESTS.put("fit_s_bend", CurveFitGameTests::sBend);
        TESTS.put("fit_s_bend_no_kink", CurveFitGameTests::sBendNoKink);
        TESTS.put("fit_never_under_minimum", CurveFitGameTests::neverUnderMinimum);
        TESTS.put("fit_too_sharp", CurveFitGameTests::tooSharp);
        TESTS.put("fit_behind", CurveFitGameTests::behind);
        TESTS.put("fit_over_90", CurveFitGameTests::over90);
        TESTS.put("fit_grade", CurveFitGameTests::grade);
        TESTS.put("fit_straight", CurveFitGameTests::straight);
        TESTS.put("fit_arc_length", CurveFitGameTests::arcLength);
        TESTS.put("config_defaults", CurveFitGameTests::configDefaults);
        TESTS.put("fit_tight_turn", CurveFitGameTests::tightTurn);
        TESTS.put("fit_tight_s_bend", CurveFitGameTests::tightSBend);
        TESTS.put("fit_tight_climb", CurveFitGameTests::tightClimb);
        TESTS.put("fit_tight_is_wide_when_no_room", CurveFitGameTests::tightIsWideWhenNoRoom);
        TESTS.put("fit_from_a_point", CurveFitGameTests::fromPoint);
        TESTS.put("curve_place_tight", TrackPlacementGameTests::placeTightCurve);
        TESTS.put("curve_place", TrackPlacementGameTests::placeCurve);
        TESTS.put("curve_break_refunds", TrackPlacementGameTests::breakRefunds);
        TESTS.put("curve_creative_break", TrackPlacementGameTests::creativeBreak);
        TESTS.put("curve_obstructed", TrackPlacementGameTests::obstructed);
        TESTS.put("curve_saves", TrackPlacementGameTests::connectionSaves);
        TESTS.put("curve_paths", TrackPlacementGameTests::paths);
        TESTS.put("straight_run", TrackPlacementGameTests::straightRun);
        TESTS.put("mesh_tie_count", TrackMesherGameTests::tieCount);
        TESTS.put("mesh_rules", TrackMesherGameTests::meshRules);
        TESTS.put("mesh_joins_straights", TrackMesherGameTests::joinsStraights);
        TESTS.put("mesh_tie_filter", TrackMesherGameTests::tieFilter);
        TESTS.put("mesh_junction_ties", TrackMesherGameTests::junctionTies);
        TESTS.put("mesh_turnout", TrackMesherGameTests::turnout);
        TESTS.put("mesh_curve_on_curve", TrackMesherGameTests::curveOnCurve);
        TESTS.put("turnout_straight_and_curve", TurnoutGameTests::straightAndCurve);
        TESTS.put("turnout_wye", TurnoutGameTests::wye);
        TESTS.put("turnout_switch", TurnoutGameTests::switchFlips);
        TESTS.put("turnout_planned", TurnoutGameTests::planned);
        TESTS.put("turnout_three_way", TurnoutGameTests::threeWay);
        TESTS.put("turnout_scissors", TurnoutGameTests::scissors);
        TESTS.put("turnout_steep_frog", TurnoutGameTests::steepFrog);
        TESTS.put("curve_crossing", TurnoutGameTests::curveCrossing);
        TESTS.put("switch_stand", TurnoutGameTests::switchStand);
        TESTS.put("switch_stand_joined", TurnoutGameTests::switchStandJoined);
        TESTS.put("layout_turnout", LayoutGameTests::turnout);
        TESTS.put("layout_three_way", LayoutGameTests::threeWay);
        TESTS.put("layout_crossover", LayoutGameTests::crossover);
        TESTS.put("layout_wye", LayoutGameTests::wyeJoin);
        TESTS.put("layout_scissors_sharp", LayoutGameTests::scissorsSharp);
        TESTS.put("layout_cross_join", LayoutGameTests::crossingAtJoin);
        TESTS.put("layout_crossings", LayoutGameTests::crossings);
        TESTS.put("layout_scissors_five", LayoutGameTests::scissorsFive);
        TESTS.put("layout_scissors_long", LayoutGameTests::scissorsLong);
        TESTS.put("layout_crossover_wide", LayoutGameTests::crossoverWide);
        TESTS.put("layout_scissors", LayoutGameTests::scissors);
        TESTS.put("select_and_clear", TrackSelectionGameTests::selectAndClear);
        TESTS.put("select_connected_end", TrackSelectionGameTests::selectConnectedEnd);
        TESTS.put("selection_cleared_when_broken", TrackSelectionGameTests::clearedWhenBroken);
        TESTS.put("no_select_after_build", TrackSelectionGameTests::noSelectAfterBuild);
        TESTS.put("target_from_aim", TrackSelectionGameTests::target);
        TESTS.put("ghost_block_ties", TrackSelectionGameTests::ghostBlockTies);
        TESTS.put("curve_raycast", CurveHitGameTests::raycast);
        TESTS.put("curve_break_by_aim", CurveHitGameTests::breakByAim);
        TESTS.put("curve_break_needs_aim", CurveHitGameTests::breakNeedsAim);
        TESTS.put("structure_rotated_copy", StructureGameTests::rotatedCopy);
        TESTS.put("structure_partial_copy", StructureGameTests::partialCopy);
        TESTS.put("junction_three_way", JunctionGameTests::threeWay);
        TESTS.put("junction_no_duplicates", JunctionGameTests::noDuplicates);
        TESTS.put("junction_break_one_branch", JunctionGameTests::breakOneBranch);
        TESTS.put("junction_loads_old_format", JunctionGameTests::loadsOldFormat);
        TESTS.put("crossing_cross_line", CrossingGameTests::crossLine);
        TESTS.put("crossing_break", CrossingGameTests::breakCrossing);
        TESTS.put("crossing_no_curve", CrossingGameTests::noCurveOnCrossing);
        TESTS.put("paving_gap", PavingGameTests::paveGap);
        TESTS.put("paving_not_enough", PavingGameTests::notEnoughPaving);
        TESTS.put("paving_under_curve", PavingGameTests::paveUnderCurve);
        TESTS.put("joint_split_exact", JointGameTests::splitExact);
        TESTS.put("joint_branch", JointGameTests::branch);
        TESTS.put("joint_turnout_mesh", JointGameTests::turnoutMesh);
        TESTS.put("joint_turnout_mesh_mirrored", JointGameTests::turnoutMeshMirrored);
        TESTS.put("joint_break_branch", JointGameTests::breakBranch);
        TESTS.put("joint_break_half", JointGameTests::breakHalf);
        TESTS.put("joint_break_nodes", JointGameTests::breakNodes);
        TESTS.put("joint_graph", JointGameTests::graph);
        TESTS.put("joint_three_way", JointGameTests::threeWay);
        TESTS.put("joint_end_on_curve", JointGameTests::endOnCurve);
        TESTS.put("joint_snap", JointGameTests::snap);
        TESTS.put("joint_select", JointGameTests::select);
        TESTS.put("joint_stand", JointGameTests::stand);
        TESTS.put("joint_uses", JointGameTests::uses);
        TESTS.put("joint_refusals", JointGameTests::refusals);
        TESTS.put("joint_saves", JointGameTests::saves);
        TESTS.put("joint_structure_copy", JointGameTests::structureCopy);
        TESTS.put("joint_structure_partial", JointGameTests::structurePartial);
        TESTS.put("joint_ladder", JointGameTests::ladder);
        TESTS.put("joint_yard", JointGameTests::yard);
        TESTS.put("joint_train", JointGameTests::train);
        TESTS.put("joint_retrack", JointGameTests::retrack);
        TESTS.put("graph_line", GraphGameTests::line);
        TESTS.put("graph_split_and_merge", GraphGameTests::splitAndMerge);
        TESTS.put("graph_from_scratch", GraphGameTests::fromScratch);
        TESTS.put("graph_junction", GraphGameTests::junction);
        TESTS.put("graph_saves", GraphGameTests::saves);
        TESTS.put("stock_definition", StockGameTests::definition);
        TESTS.put("stock_stretch", StockGameTests::stretch);
        TESTS.put("stock_stretch_through_switch", StockGameTests::stretchThroughSwitch);
        TESTS.put("stock_place_straight", StockGameTests::placeStraight);
        TESTS.put("stock_place_curve", StockGameTests::placeCurve);
        TESTS.put("stock_refused", StockGameTests::refused);
        TESTS.put("stock_use_and_break", StockGameTests::useAndBreak);
        TESTS.put("stock_track_gone", StockGameTests::trackGone);
        TESTS.put("stock_saves", StockGameTests::saves);
        TESTS.put("stock_rolls", StockGameTests::rolls);
        TESTS.put("stock_drives", StockGameTests::drives);
        TESTS.put("stock_cab", StockGameTests::cab);
        TESTS.put("stock_fuel", StockGameTests::fuel);
        TESTS.put("stock_tank_car_tank", StockGameTests::tankCarTank);
        TESTS.put("stock_pressure_car_tank", StockGameTests::pressureCarTank);
        TESTS.put("stock_covered_hopper_cargo", StockGameTests::coveredHopperCargo);
        TESTS.put("stock_boxcar", StockGameTests::boxcar);
        TESTS.put("stock_gp38", StockGameTests::gp38);
        TESTS.put("stock_sd9043mac", StockGameTests::sd9043mac);
        TESTS.put("stock_sd60m", StockGameTests::sd60m);
        TESTS.put("stock_lights", StockGameTests::lights);
        TESTS.put("stock_steam", StockGameTests::steam);
        TESTS.put("stock_electric", StockGameTests::electric);
        TESTS.put("stock_throws_switch", StockGameTests::throwsSwitch);
        TESTS.put("stock_notches", StockGameTests::notches);
        TESTS.put("stock_walks", StockGameTests::walks);
        TESTS.put("stock_tank_car", StockGameTests::tankCar);
        TESTS.put("stock_couples", StockGameTests::couples);
        TESTS.put("stock_couples_on_contact", StockGameTests::couplesOnContact);
        TESTS.put("stock_couples_round_curve", StockGameTests::couplesRoundCurve);
        TESTS.put("stock_couples_round_tight_curve", StockGameTests::couplesRoundTightCurve);
        TESTS.put("stock_couples_nose_to_nose", StockGameTests::couplesNoseToNose);
        TESTS.put("stock_lever_aim", StockGameTests::leverAim);
        TESTS.put("stock_horn_and_bell", StockGameTests::hornAndBell);
        TESTS.put("stock_fans", StockGameTests::fans);
        TESTS.put("stock_driver_panel", StockGameTests::driverPanel);
        TESTS.put("terminal_layout", TerminalGameTests::layout);
        TESTS.put("terminal_place", TerminalGameTests::place);
        TESTS.put("terminal_loads", TerminalGameTests::loads);
        TESTS.forEach((name, test) -> FUNCTIONS.register(name, () -> test));
    }

    private RailroadingGameTests() {}

    public static void register(IEventBus modEventBus) {
        FUNCTIONS.register(modEventBus);
        modEventBus.addListener(RailroadingGameTests::registerTests);
    }

    private static void registerTests(RegisterGameTestsEvent event) {
        Holder<TestEnvironmentDefinition<?>> environment = event.registerEnvironment(ArcforgeRailroading.id("default"));
        TestData<Holder<TestEnvironmentDefinition<?>>> data = new TestData<>(environment, Level.OVERWORLD, Identifier.withDefaultNamespace("empty"),
                200, 0, true, Rotation.NONE, false, 1, 1, false, PADDING);
        // (The terminal's loading and unloading takes its equipment out and back twice: longer than the rest.)
        TestData<Holder<TestEnvironmentDefinition<?>>> longer = new TestData<>(environment, Level.OVERWORLD, Identifier.withDefaultNamespace("empty"),
                LONG_TICKS, 0, true, Rotation.NONE, false, 1, 1, false, PADDING);
        TESTS.keySet().forEach(name -> event.registerTest(ArcforgeRailroading.id(name), new FunctionGameTestInstance(function(name),
                LONG.contains(name) ? longer : data)));
    }

    private static ResourceKey<Consumer<GameTestHelper>> function(String path) {
        return ResourceKey.create(Registries.TEST_FUNCTION, ArcforgeRailroading.id(path));
    }
}
