package com.openrac.api.model.message.players;

/**
 * An account's values on one of a game's own ladders.
 * @param game The game's code.
 * @param type The game's number for the ladder.
 * @param stats The values, in the game's order.
 * @param gameName The game's name.
 */

public record LadderResponse(String game, int type, int[] stats, String gameName) {}
