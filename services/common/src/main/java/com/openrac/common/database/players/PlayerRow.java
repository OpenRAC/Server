package com.openrac.common.database.players;

import java.time.Instant;

/**
 * An account without anything it signs in with.
 * @param id The account's number.
 * @param name Its name.
 * @param playerKey Its public key, or null for a password account.
 * @param created When it was registered.
 * @param login Its last login, or null.
 */

public record PlayerRow(long id, String name, String playerKey, Instant created, Instant login) {}
