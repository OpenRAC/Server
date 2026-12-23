package com.openrac.api.model.message.history;

import com.openrac.common.net.packets.values.Participation;

import java.util.UUID;

/**
 * What a signed result says about one player.
 * @param id The match.
 * @param complete Whether it was played to the end.
 * @param participation Whether the player was there at the end.
 * @param playedMs How long the player was in it.
 * @param slot The player's slot.
 * @param kills Players it killed.
 * @param deaths Times it died.
 * @param endedAt When the match ended.
 */

public record SignedParticipationResponse(UUID id, boolean complete, Participation participation, int playedMs, int slot, int kills,
                                          int deaths, String endedAt) {}
