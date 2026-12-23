package com.openrac.api.model.message.history;

import com.openrac.api.model.message.MessageResponse;

/**
 * An account's place on the ladder of signed results.
 * @param account The account.
 * @param position Its place, shared between equal points.
 * @param total How many accounts the ladder holds.
 * @param points Its points.
 * @param games Games it finished.
 * @param wins Games it won.
 * @param kills Players it killed.
 * @param deaths Times it died.
 * @param suicides Times it killed itself.
 * @param partials Games it did not finish.
 * @param playedMs How long it played.
 */

public record RankingResponse(long account, int position, int total, int points, int games, int wins, int kills, int deaths, int suicides,
                              int partials, long playedMs) implements MessageResponse {}
