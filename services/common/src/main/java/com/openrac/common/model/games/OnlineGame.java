package com.openrac.common.model.games;

import com.openrac.common.system.constants.GameConstants;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * The games with online play of their own: whose rooms the servers read, whose results they sign and
 * whose ladders the hub keeps. Everything that differs from game to game and is a plain fact is
 * here.
 */

public enum OnlineGame {
    UP_YOUR_ARSENAL("rac3", 1, 8, 3, 5, 2, IntStream.rangeClosed(40, 55), "rac3-60-1", "rac3-pal-1", "rac3-ntsc-1"),
    DEADLOCKED("rac4", 2, 10, 5, 10, 10, IntStream.of(41, 42, 44, 45, 46, 47, 48, 50, 51, 53, 54), "rac4-60-1");

    private final String key; // What the launcher and the families call the game.
    private final int schema; // The layout of its signed results.
    private final int slots; // The players of the disc's own rooms.
    private final int modes;
    private final int lastReason; // The highest number a match of it ends with.
    private final int teamScores; // The team scores a result lists.
    private final Set<Integer> maps;
    private final List<String> families; // The shared one first, then those of old builds.

    /**
     * @param key What the launcher and the families call the game.
     * @param schema The layout of its signed results.
     * @param slots The players of the disc's own rooms.
     * @param modes How many modes it has, numbered from zero.
     * @param lastReason The highest number a match of it ends with.
     * @param teamScores The team scores a result lists.
     * @param maps Its online maps, as the game numbers its levels.
     * @param families Its game families, the one all discs share first.
     */

    OnlineGame(String key, int schema, int slots, int modes, int lastReason, int teamScores, IntStream maps, String... families) {
        this.key = key;
        this.schema = schema;
        this.slots = slots;
        this.modes = modes;
        this.lastReason = lastReason;
        this.teamScores = teamScores;
        this.maps = maps.boxed().collect(Collectors.toUnmodifiableSet());
        this.families = List.of(families);
    }

    /**
     * Finds the game a family belongs to.
     * @param family A game family, such as "rac4-60-1".
     * @return The game, or null for one without online play of its own.
     */

    public static OnlineGame get(String family) {
        for (OnlineGame game : values())
            // Old builds had a family per disc.
            if (game.families.contains(family)) return game;

        return null;
    }

    /**
     * Finds the game by the name it starts its version and its families with.
     * @param name A version, a family or the game's own key.
     * @return The game, or null for any other.
     */

    public static OnlineGame find(String name) {
        for (OnlineGame game : values())
            // The key ends the text or a dash follows it.
            if (name.equals(game.key) || name.startsWith(game.key + "-")) return game;

        return null;
    }

    /**
     * @param name A word.
     * @return Whether it is the very name of a game.
     */

    public static boolean isKey(String name) {
        OnlineGame game = find(name);

        return game != null && game.key.equals(name);
    }

    /**
     * Finds the game a layout of signed results belongs to.
     * @param schema The layout's number.
     * @return The game, or null for a layout this build does not know.
     */

    public static OnlineGame getBySchema(int schema) {
        for (OnlineGame game : values())
            // Each game signs one layout.
            if (game.schema == schema) return game;

        return null;
    }

    /**
     * @param family A game family.
     * @return Whether it is the one all discs of an online game share.
     */

    public static boolean isShared(String family) {
        OnlineGame game = get(family);

        return game != null && game.getFamily().equals(family);
    }

    /**
     * Tells whether a program is one that plays a map.
     * @param program The loaded program, as a client names it.
     * @param map The map of the room.
     * @return Whether it is the map's own or its split screen one.
     */

    public boolean isProgramOf(int program, int map) {
        // Deadlocked's last digits repeat, so only the distance tells.
        if (this == DEADLOCKED) return isMap(map) && (program == map || program == map + GameConstants.SPLIT_SCREEN);

        return isMap(program) && program % GameConstants.ARSENAL_DIGITS == map % GameConstants.ARSENAL_DIGITS;
    }

    /**
     * @param program A loaded program.
     * @return Whether it plays any online map.
     */

    public boolean isProgram(int program) {
        return isMap(program) || this == DEADLOCKED && isMap(program - GameConstants.SPLIT_SCREEN);
    }

    /**
     * @param map A level's number.
     * @return Whether it is one of the game's online maps.
     */

    public boolean isMap(int map) {
        return maps.contains(map);
    }

    /**
     * @param mode A mode's number.
     * @return Whether the game has it.
     */

    public boolean isMode(int mode) {
        return mode >= 0 && mode < modes;
    }

    /**
     * @return What the launcher and the families call the game.
     */

    public String getKey() {
        return key;
    }

    /**
     * @return The family all its discs share.
     */

    public String getFamily() {
        return families.getFirst();
    }

    /**
     * @return Every family of the game, those of old builds included.
     */

    public List<String> getFamilies() {
        return families;
    }

    /**
     * @return The layout of its signed results.
     */

    public int getSchema() {
        return schema;
    }

    /**
     * @return The players of the disc's own rooms, which its layouts have rows for.
     */

    public int getSlots() {
        return slots;
    }

    /**
     * @return The highest number a match of it ends with.
     */

    public int getLastReason() {
        return lastReason;
    }

    /**
     * @return The team scores a result lists.
     */

    public int getTeamScores() {
        return teamScores;
    }
}
