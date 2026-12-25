package com.openrac.api.utils;

import com.openrac.api.model.message.network.CatalogResponse;
import com.openrac.api.model.message.network.GameNamesResponse;
import com.openrac.api.model.telemetry.MetricGroup;
import com.openrac.api.system.constants.CatalogConstants;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Readable names for the codes the game servers report, so every client shows the same words. Codes stay in the
 * responses next to their names. A code this table does not know reads "Unknown (code)", never a bare number.
 */

public final class GameNames {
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
        games.put("rac4-60-1", "Deadlocked");
        games.put("LOBBY", "Lobby (not in a room)");

        discs.put("PAL", "PAL");
        discs.put("NTSC_U", "NTSC-U");
        discs.put("NTSC_J", "NTSC-J");
        discs.put("UNKNOWN", "Not reported");

        modSets.put("NONE", "No mods");
        modSets.put("UNKNOWN", "Not reported");

        // Levels 40 to 49 are the maps, 50 on their split-screen copies.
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

        // A split screen program is its map's number and twenty.
        Map<Integer, String> rac4 = new LinkedHashMap<>();
        rac4.put(41, "Battledome Tower");
        rac4.put(42, "Catacrom Graveyard");
        rac4.put(44, "Sarathos Swamp");
        rac4.put(45, "Dark Cathedral");
        rac4.put(46, "Temple of Shaar");
        rac4.put(47, "Valix Lighthouse");
        rac4.put(48, "Mining Facility");
        rac4.put(50, "Torval Ruins");
        rac4.put(51, "Tempus Station");
        rac4.put(53, "Maraxus Prison");
        rac4.put(54, "Ghost Station");
        maps.put("rac4", rac4);

        Map<Integer, String> rac4Modes = new LinkedHashMap<>();
        rac4Modes.put(0, "Conquest");
        rac4Modes.put(1, "Capture the Flag");
        rac4Modes.put(2, "Deathmatch");
        rac4Modes.put(3, "King of the Hill");
        rac4Modes.put(4, "Juggernaut");
        modes.put("rac4", rac4Modes);
    }

    private GameNames() {}

    /**
     * @param code A code without a name.
     * @return What stands in for the name.
     */

    private static String describeUnknown(Object code) {
        return "Unknown (" + code + ")";
    }

    /**
     * Names a number that comes without its game, as the charts keep it.
     * @param tables Names by game and number.
     * @param id The number.
     * @return Its name in every game that has it, or what stands in for one.
     */

    private static String joinNames(Map<String, Map<Integer, String>> tables, int id) {
        String names = tables.values().stream().filter(table -> table.containsKey(id)).map(table -> table.get(id)).distinct().collect(Collectors.joining(" / "));

        // A newer game can have numbers nobody named yet.
        return names.isEmpty() ? describeUnknown(id) : names;
    }

    /**
     * @param family A game family.
     * @return The part before its first dash: the game the disc belongs to ("rac3"), or empty.
     */

    private static String getGameKey(String family) {
        int dash = family == null ? -1 : family.indexOf('-');
        return dash < 0 ? "" : family.substring(0, dash).toLowerCase(Locale.ROOT);
    }

    /**
     * @param family A game family.
     * @return The game's name.
     */

    public static String getGameName(String family) {
        return games.getOrDefault(family, describeUnknown(family));
    }

    /**
     * @param code A disc's code.
     * @return Its name.
     */

    public static String getDiscName(String code) {
        return discs.getOrDefault(code, describeUnknown(code));
    }

    /**
     * @param code A mod set's code.
     * @return Its name.
     */

    public static String getModSetName(String code) {
        // The launcher's own short codes already are names.
        return modSets.getOrDefault(code, code);
    }

    /**
     * @param family Game family, or empty when only the map is known (analytics).
     * @param id Reported map.
     * @return The map's name, or null for a game that has no maps (Ratchet &amp; Clank and Going Commando report 0).
     */

    public static String getMapName(String family, int id) {
        String game = getGameKey(family);

        // Without a game, every game's name for the map stands.
        if (game.isEmpty()) return id == CatalogConstants.NOT_CHOSEN ? "Not chosen" : joinNames(maps, id);

        Map<Integer, String> table = maps.get(game);
        if (table == null) return id == CatalogConstants.NOT_CHOSEN ? null : describeUnknown(id);

        return id == CatalogConstants.NOT_CHOSEN ? "Not chosen yet" : table.getOrDefault(id, describeUnknown(id));
    }

    /**
     * @param family Game family, or empty when only the mode is known (analytics).
     * @param map The room's map: a room that has not chosen one has not chosen its mode either.
     * @param id Reported mode.
     * @return The mode's name, or null for a game that has no modes.
     */

    public static String getModeName(String family, int map, int id) {
        String game = getGameKey(family);

        // Every game that numbers a mode like this may be the one.
        if (game.isEmpty()) return joinNames(modes, id);

        Map<Integer, String> table = modes.get(game);
        if (table == null) return id == CatalogConstants.NOT_CHOSEN ? null : describeUnknown(id);
        if (map == CatalogConstants.NOT_CHOSEN) return "Not chosen yet";

        return table.getOrDefault(id, describeUnknown(id));
    }

    /**
     * @param family Game family.
     * @param map Reported map.
     * @param mode Reported mode.
     * @return The names of all three, for the answer that carries the codes.
     */

    public static GameNamesResponse describe(String family, int map, int mode) {
        return new GameNamesResponse(getGameName(family), getMapName(family, map), getModeName(family, map, mode));
    }

    /**
     * @param dimension What a chart is grouped by.
     * @param label One of its groups.
     * @return The group's name, or null for regions, reasons and channels, which are already words.
     */

    public static String getGroupName(MetricGroup group, String label) {
        return switch (group) {
            case ALL -> "All traffic";
            case GAME -> getGameName(label);
            case DISC -> getDiscName(label);
            case MOD_SET -> getModSetName(label);
            case MAP -> isNumber(label) ? getMapName("", Integer.parseInt(label)) : describeUnknown(label);
            case MODE -> isNumber(label) ? getModeName("", 0, Integer.parseInt(label)) : describeUnknown(label);
            default -> null;
        };
    }

    /**
     * @param label A map or mode as the metrics keep it.
     * @return Whether it is a number.
     */

    private static boolean isNumber(String label) {
        return label.chars().allMatch(Character::isDigit);
    }

    /**
     * @return The whole table, for clients that name codes the API does not attach names to.
     */

    public static CatalogResponse getCatalog() {
        return new CatalogResponse(toCodes(games), toCodes(discs), toCodes(modSets), toNumbers(maps), toNumbers(modes));
    }

    /**
     * @param table Names by code.
     * @return The same, in the table's order.
     */

    private static List<CatalogResponse.Code> toCodes(Map<String, String> table) {
        return table.entrySet().stream().map(entry -> new CatalogResponse.Code(entry.getKey(), entry.getValue())).toList();
    }

    /**
     * @param tables Names by game and number.
     * @return The same, in the tables' order.
     */

    private static Map<String, List<CatalogResponse.Number>> toNumbers(Map<String, Map<Integer, String>> tables) {
        Map<String, List<CatalogResponse.Number>> result = new LinkedHashMap<>();
        tables.forEach((game, table) -> result.put(game,
                table.entrySet().stream().map(entry -> new CatalogResponse.Number(entry.getKey(), entry.getValue())).toList()));
        return result;
    }
}
