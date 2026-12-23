package com.openrac.common.net.schema;

import java.util.Locale;
import java.util.Set;

/**
 * The screens whose table the game itself fills, and what a description may do with each.
 */

enum BoundTable {
    GAME_LIST("games", "game:join", Set.of("name", "players"), Set.of("game:create")),
    STAGING("players", "game:select", Set.of("name", "clan", "team", "skin", "ready"), Set.of("game:ready", "game:start", "game:leave")),
    SCOREBOARD("scores", "", Set.of("name", "score", "kills", "deaths", "suicides", "team", "objective", "detail"), Set.of());

    private final String key;
    private final String action;
    private final Set<String> fields;
    private final Set<String> commands;

    /**
     * @param key The table's own key.
     * @param action What choosing a row does.
     * @param fields The columns the game can fill.
     * @param commands The game commands its buttons may give.
     */

    BoundTable(String key, String action, Set<String> fields, Set<String> commands) {
        this.key = key;
        this.action = action;
        this.fields = fields;
        this.commands = commands;
    }

    /**
     * @param screen A screen's id.
     * @return The game's table on it, or null for a server's own screen.
     */

    static BoundTable get(String screen) {
        for (BoundTable table : values()) {
            // The constants' names are the screens' own, in lower case.
            if (table.name().toLowerCase(Locale.ROOT).equals(screen)) return table;
        }

        return null;
    }

    /**
     * @param key A table item's key.
     * @param action Its action.
     * @return Whether they are this table's own.
     */

    boolean isBoundTo(String key, String action) {
        return this.key.equals(key) && this.action.equals(action);
    }

    /**
     * @return The columns the game can fill.
     */

    Set<String> getFields() {
        return fields;
    }

    /**
     * @return The game commands its buttons may give.
     */

    Set<String> getCommands() {
        return commands;
    }
}
