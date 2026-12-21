package com.openrac.api;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Readable names for the codes the game servers report, so every client shows the same words. Codes stay in the
 * responses next to their names. A code this table does not know reads "Unknown (code)", never a bare number.
 */

final class Names {
    /** The map byte a Ratchet &amp; Clank: Up Your Arsenal room reports before its host picks a map. */
    static final int UNSET = 0;

    private static final Map<String, String> games = new LinkedHashMap<>();
    private static final Map<String, String> discs = new LinkedHashMap<>();
    private static final Map<String, String> modSets = new LinkedHashMap<>();
    private static final Map<String, Map<Integer, String>> maps = new LinkedHashMap<>();
    private static final Map<String, Map<Integer, String>> modes = new LinkedHashMap<>();

    static {
        games.put("rac1-60-1", "Ratchet & Clank");
        games.put("rac2-pal-1", "Going Commando (PAL)");
        games.put("rac2-ntsc-1", "Going Commando (NTSC-U)");
        games.put("rac3-60-1", "Up Your Arsenal");
        games.put("rac3-pal-1", "Up Your Arsenal (PAL)");
        games.put("rac3-ntsc-1", "Up Your Arsenal (NTSC-U)");
        games.put("LOBBY", "Lobby (not in a room)");

        discs.put("PAL", "PAL");
        discs.put("NTSC_U", "NTSC-U");
        discs.put("NTSC_J", "NTSC-J");
        discs.put("UNKNOWN", "Not reported");

        modSets.put("NONE", "No mods");
        modSets.put("UNKNOWN", "Not reported");

        /* Up Your Arsenal's multiplayer maps are its levels 40 to 55 (the settings' map byte); 50 on are the split-screen copies. */
        Map<Integer, String> rac3 = new LinkedHashMap<>();
        rac3.put(40, "Bakisi Isles");
        rac3.put(41, "Hoven Gorge");
        rac3.put(42, "Outpost X12");
        rac3.put(43, "Korgon Outpost");
        rac3.put(44, "Metropolis");
        rac3.put(45, "Blackwater City");
        rac3.put(46, "Command Center");
        rac3.put(47, "Blackwater Docks");
        rac3.put(48, "Aquatos Sewers");
        rac3.put(49, "Marcadia Palace");
        rac3.put(50, "Bakisi Isles (split screen)");
        rac3.put(51, "Hoven Gorge (split screen)");
        rac3.put(52, "Outpost X12 (split screen)");
        rac3.put(53, "Korgon Outpost (split screen)");
        rac3.put(54, "Metropolis (split screen)");
        rac3.put(55, "Blackwater City (split screen)");
        maps.put("rac3", rac3);

        Map<Integer, String> rac3Modes = new LinkedHashMap<>();
        rac3Modes.put(0, "Siege");
        rac3Modes.put(1, "Capture the Flag");
        rac3Modes.put(2, "Deathmatch");
        modes.put("rac3", rac3Modes);
    }

    private Names() {}

    private static String unknown(Object code) {
        return "Unknown (" + code + ")";
    }

    /** @return The part of a family before its first dash: the game the disc belongs to ("rac3"), or empty. */

    private static String key(String family) {
        int dash = family == null ? -1 : family.indexOf('-');
        return dash < 0 ? "" : family.substring(0, dash).toLowerCase(Locale.ROOT);
    }

    static String game(String family) {
        return games.getOrDefault(family, unknown(family));
    }

    static String disc(String code) {
        return discs.getOrDefault(code, unknown(code));
    }

    static String modSet(String code) {
        /* A mod set that is not NONE or UNKNOWN is the short code the launcher gave it, which is already a name. */
        return modSets.getOrDefault(code, code);
    }

    /**
     * @param family Game family, or empty when only the map is known (analytics).
     * @param id Reported map.
     * @return The map's name, or null for a game that has no maps (Ratchet &amp; Clank and Going Commando report 0).
     */

    static String map(String family, int id) {
        String key = key(family);
        if (key.isEmpty()) {
            // Without a family, the only game with maps names it.
            for (Map<Integer, String> table : maps.values()) if (table.containsKey(id)) return table.get(id);

            return id == UNSET ? "Not chosen" : unknown(id);
        }
        Map<Integer, String> table = maps.get(key);
        if (table == null) return id == UNSET ? null : unknown(id);

        return id == UNSET ? "Not chosen yet" : table.getOrDefault(id, unknown(id));
    }

    /**
     * @param family Game family, or empty when only the mode is known (analytics).
     * @param map The room's map: a room that has not chosen one has not chosen its mode either.
     * @param id Reported mode.
     * @return The mode's name, or null for a game that has no modes.
     */

    static String mode(String family, int map, int id) {
        String key = key(family);
        if (key.isEmpty()) {
            for (Map<Integer, String> table : modes.values()) if (table.containsKey(id)) return table.get(id);

            return unknown(id);
        }
        Map<Integer, String> table = modes.get(key);
        if (table == null) return id == UNSET ? null : unknown(id);
        if (map == UNSET) return "Not chosen yet";

        return table.getOrDefault(id, unknown(id));
    }

    /** Add the names of a room, match or scoreboard next to its codes. */

    static void describe(Map<String, Object> dto, String family, int map, int mode) {
        dto.put("gameName", game(family));
        dto.put("mapName", map(family, map));
        dto.put("modeName", mode(family, map, mode));
    }

    /** @return The name of an analytics group, or null when the grouping has no table (regions, reasons and channels are already words). */

    static String group(String dimension, String label) {
        return switch (dimension) {
            case "all" -> "All traffic";
            case "game" -> game(label);
            case "disc" -> disc(label);
            case "mod_set" -> modSet(label);
            case "map" -> label.chars().allMatch(Character::isDigit) ? map("", Integer.parseInt(label)) : unknown(label);
            case "mode" -> label.chars().allMatch(Character::isDigit) ? mode("", 0, Integer.parseInt(label)) : unknown(label);
            default -> null;
        };
    }

    /** @return The whole table, for clients that name codes the API does not attach names to. */

    static Map<String, Object> catalog() {
        Map<String, Object> catalog = new LinkedHashMap<>();
        catalog.put("games", entries(games));
        catalog.put("discs", entries(discs));
        catalog.put("modSets", entries(modSets));
        Map<String, Object> mapTables = new LinkedHashMap<>();
        maps.forEach((game, table) -> mapTables.put(game, numbered(table)));
        catalog.put("maps", mapTables);
        Map<String, Object> modeTables = new LinkedHashMap<>();
        modes.forEach((game, table) -> modeTables.put(game, numbered(table)));
        catalog.put("modes", modeTables);
        return catalog;
    }

    private static List<Map<String, Object>> entries(Map<String, String> table) {
        List<Map<String, Object>> list = new ArrayList<>();
        table.forEach((code, name) -> list.add(new LinkedHashMap<>(Map.of("code", code, "name", name))));
        return list;
    }

    private static List<Map<String, Object>> numbered(Map<Integer, String> table) {
        List<Map<String, Object>> list = new ArrayList<>();
        table.forEach((id, name) -> list.add(new LinkedHashMap<>(Map.of("id", id, "name", name))));
        return list;
    }
}
