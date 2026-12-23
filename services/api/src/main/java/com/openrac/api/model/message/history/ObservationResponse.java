package com.openrac.api.model.message.history;

/**
 * What a fair play check recorded besides its samples.
 * @param generation The room's match counter.
 * @param slot The player's slot, -1 when unknown.
 * @param map The map's number.
 * @param mode The mode's number.
 * @param reporter Who claimed it, zero for a guest or the server.
 * @param reporterSession The reporter's session.
 * @param durationMs How long it lasted.
 */

public record ObservationResponse(long generation, int slot, int map, int mode, long reporter, int reporterSession, long durationMs) {}
