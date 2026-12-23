package com.openrac.common.database.results;

/**
 * An account's place on the ladder of signed results.
 * @param account The account.
 * @param position Its place, shared between equal points.
 * @param total How many accounts the ladder holds.
 * @param points Its points.
 * @param games Finished games.
 * @param wins Games it won.
 * @param kills Players it killed.
 * @param deaths Times it died.
 * @param suicides Times it killed itself.
 * @param partials Games it did not finish.
 * @param playedMs How long it played, in milliseconds.
 */

public record VerifiedRankingRow(long account, int position, int total, int points, int games, int wins, int kills, int deaths, int suicides,
                                 int partials, long playedMs) {}
