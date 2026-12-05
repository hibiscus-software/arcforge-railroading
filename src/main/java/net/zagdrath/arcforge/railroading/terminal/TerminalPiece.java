/*
 * Copyright (c) 2026 Zagdrath
 * SPDX-License-Identifier: MIT
 */

package net.zagdrath.arcforge.railroading.terminal;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.resources.Identifier;
import net.zagdrath.arcforge.railroading.ArcforgeRailroading;
import net.zagdrath.arcforge.railroading.stock.client.StockModel;

// The models the liquid terminal is made of (assets/arcforge_railroading/models/terminal, each with its texture in
// textures/entity/terminal), and the groups each is read in: those that move first, the innermost first, then those
// that stay still. The last piece of each model is whatever is in none of its groups.
//
// A spot's pieces are in its frame, in px: x across the track (0 on its centre line, the equipment on +x), y up from
// the top of the rail head, z along the track (0 at the spot's anchor, where the middle of the car stands). An end
// piece's z 0 is the end of the spot it closes. The controller and the marker stand on their block's floor, about its
// middle, their x out from the track.
//
// The models are read from the mod's own jar, not the resource packs, so a server has them too: what's solid in them is
// what players stand on (TerminalLayout).
public enum TerminalPiece {
    RACK_22("liquid_loading_rack_22", List.of("arm.boom.drop.pipe", "arm.boom.drop", "arm.boom", "arm", "piping", "rails", "structure"), 4),
    RACK_21("liquid_loading_rack_21", RACK_22.groups, 4),
    UNLOADING_22("liquid_unloading_station_22", List.of("hose.far.coupling", "hose.far", "hose.torn", "hose", "piping", "structure"), 4),
    UNLOADING_21("liquid_unloading_station_21", UNLOADING_22.groups, 4),
    RACK_STAIRS_FRONT("rack_stairs_front", List.of("piping", "rails", "structure"), 0),
    RACK_STAIRS_REAR("rack_stairs_rear", RACK_STAIRS_FRONT.groups, 0),
    RACK_END_CAP_FRONT("rack_end_cap_front", RACK_STAIRS_FRONT.groups, 0),
    RACK_END_CAP_REAR("rack_end_cap_rear", RACK_STAIRS_FRONT.groups, 0),
    UNLOADING_END_CAP_FRONT("unloading_end_cap_front", RACK_STAIRS_FRONT.groups, 0),
    UNLOADING_END_CAP_REAR("unloading_end_cap_rear", RACK_STAIRS_FRONT.groups, 0),
    CONTROLLER("rack_controller", List.of("lamp", "body"), 1),
    MARKER("spot_marker", List.of("lens_stop", "lens_clear", "body"), 2);

    // The rack's groups that move, by their place in its list; and the unloading line's.
    public static final int ARM_PIPE = 0, ARM_DROP = 1, ARM_BOOM = 2, ARM = 3;
    public static final int HOSE_COUPLING = 0, HOSE_FAR = 1, HOSE_TORN = 2, HOSE = 3;
    public static final int LAMP = 0, LENS_STOP = 0, LENS_CLEAR = 1;

    private static final Map<TerminalPiece, List<StockModel.Piece>> MODELS = new EnumMap<>(TerminalPiece.class);

    private final String name;
    private final List<String> groups;
    // How many of the groups, from the first, move (or are lit): those are drawn, but aren't solid.
    private final int moving;

    TerminalPiece(String name, List<String> groups, int moving) {
        this.name = name;
        this.groups = groups;
        this.moving = moving;
    }

    public String fileName() {
        return name;
    }

    public Identifier texture() {
        return ArcforgeRailroading.id("textures/entity/terminal/" + name + ".png");
    }

    // Its pieces, a group each in its groups' order and a last one for the rest; read once, when first asked for. A
    // model that can't be read is nothing, and said so.
    public static synchronized List<StockModel.Piece> model(TerminalPiece piece) {
        return MODELS.computeIfAbsent(piece, TerminalPiece::read);
    }

    // The pieces of the model that stay still: what's solid in it.
    public List<StockModel.Piece> still() {
        List<StockModel.Piece> pieces = model(this);
        return pieces.subList(Math.min(moving, pieces.size()), pieces.size());
    }

    private static List<StockModel.Piece> read(TerminalPiece piece) {
        String path = "/assets/" + ArcforgeRailroading.MODID + "/models/terminal/" + piece.name + ".obj";
        try (InputStream in = TerminalPiece.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IOException("It isn't there");
            }
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                return StockModel.read(reader, piece.groups, Set.copyOf(piece.groups.subList(0, piece.moving)));
            }
        } catch (IOException e) {
            ArcforgeRailroading.LOGGER.error("The liquid terminal's model {} couldn't be read", path, e);
            return List.of();
        }
    }
}
