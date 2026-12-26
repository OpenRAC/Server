package com.openrac.server.system.constants;

import com.openrac.common.system.Environment;

import java.util.List;

/**
 * Bots a host's console runs in its own game: how many, how long their tickets stand and their names.
 */

public class BotConstants {
    public static final int MAX_BOTS = Math.clamp(Environment.getInt("MAX_BOTS", 7), 0, PartyConstants.MAX_SLOTS - 1); // For one game. Zero turns bots off.
    public static final int TICKET_MILLIS = 120_000; // A slow console needs a while to start another game.
    public static final int TICKET_BYTES = 16;

    // Shown as the bot's name, the first free one first.
    public static final String NAME_PREFIX = "BOT ";
    public static final List<String> NAMES = List.of("Clank", "Qwark", "Skrunch", "Helga", "Al", "Sasha", "Skidd", "Courtney", "Klunk", "Nefarious", "Lawrence", "Slim",
            "Angela", "Fizzwidget", "Gleeman", "Dallas", "Juanita", "Drek", "Emperor", "Plumber", "Scorpio", "Trooper", "Ranger");
}
