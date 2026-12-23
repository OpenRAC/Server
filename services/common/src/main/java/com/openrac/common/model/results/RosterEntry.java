package com.openrac.common.model.results;

import com.openrac.common.net.packets.values.Participation;

/**
 * Final participation and score of one starting seat.
 * @param seat The seat.
 * @param played How long it was there, in milliseconds.
 * @param state Its status at the last accepted observation.
 * @param score Its score.
 */

public record RosterEntry(Seat seat, int played, Participation state, Score score) {}
