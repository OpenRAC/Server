package com.openrac.common.database.web;

/**
 * One line of a finished game's scoreboard.
 * @param accountId The account, 0 for a guest.
 * @param team Its team, or -1 in a game without teams.
 * @param kills Players it killed.
 * @param deaths Times it died.
 * @param score Its score as the game counts it.
 * @param won Whether it was on the winning side.
 */

public record WebGamePlayerRow(long accountId, int team, int kills, int deaths, int score, boolean won) {}
