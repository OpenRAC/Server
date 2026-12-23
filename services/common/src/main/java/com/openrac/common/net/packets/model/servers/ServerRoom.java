package com.openrac.common.net.packets.model.servers;

import com.openrac.common.net.packets.model.party.MatchState;

/**
 * A party's public settings and current host session.
 * @param code Its join code.
 * @param game Its game family.
 * @param map The map, as the game numbers its levels.
 * @param mode The mode, as the game numbers its rule sets.
 * @param host The hosting session.
 * @param generation Its movement generation, zero while nobody plays.
 * @param state Whether its match runs.
 * @param capacity How many seats it has.
 * @param description Its host's line about it.
 * @param advert The host's opaque advert, in Base64.
 * @param since When it opened, in Unix milliseconds.
 */

public record ServerRoom(String code, String game, int map, int mode, int host, int generation, MatchState state, int capacity, String description,
                         String advert, long since) {}
