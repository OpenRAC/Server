package com.openrac.common.database.accounts;

import java.time.Instant;

/**
 * An account with its dates and key, as a hub without a database holds it.
 * @param row The account.
 * @param playerKey The public key that holds it, or null for a password account.
 * @param created When it was registered.
 * @param login Its last login, or null.
 */

public record StoredAccount(AccountRow row, String playerKey, Instant created, Instant login) {}
