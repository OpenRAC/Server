package com.openrac.server.game.room;

import com.openrac.server.game.session.Session;

/**
 * The seat assignment a settings object describes, checked against the clients the party holds
 * before any of it is applied.
 * @param holders The console of each slot, null for an empty one.
 * @param teams The team of each slot, -1 for none.
 * @param individual Whether every player scores alone.
 */

public record SeatPlan(Session[] holders, int[] teams, boolean individual) {}
