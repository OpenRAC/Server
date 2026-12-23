package com.openrac.api.model.message.players;

/**
 * One signed change of a player's identity.
 * @param sequence Its place in the hub's log.
 * @param time When.
 * @param action What changed.
 * @param author The key that signed it.
 */

public record IdentityEntryResponse(long sequence, String time, String action, String author) {}
