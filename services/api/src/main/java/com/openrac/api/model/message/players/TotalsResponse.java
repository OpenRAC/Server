package com.openrac.api.model.message.players;

/**
 * An account's totals in one game.
 * @param game The game's code.
 * @param games Games it finished.
 * @param wins Games it won.
 * @param kills Players it killed.
 * @param deaths Times it died.
 * @param score Its points.
 * @param gameName The game's name.
 */

public record TotalsResponse(String game, int games, int wins, int kills, int deaths, long score, String gameName) {}
