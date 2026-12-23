package com.openrac.common.database.results;

/**
 * One account's line of the verified_rankings table.
 * @param account The account.
 * @param points Its points.
 * @param games Finished games.
 * @param wins Games it won.
 * @param kills Players it killed.
 * @param deaths Times it died.
 * @param suicides Times it killed itself.
 * @param partials Games it did not finish.
 * @param playedMs How long it played, in milliseconds.
 */

public record RankingRow(long account, int points, int games, int wins, int kills, int deaths, int suicides, int partials, long playedMs) {}
