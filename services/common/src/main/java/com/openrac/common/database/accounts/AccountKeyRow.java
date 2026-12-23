package com.openrac.common.database.accounts;

/**
 * An account's number beside its public key.
 * @param playerKey The key.
 * @param account The number.
 */

public record AccountKeyRow(String playerKey, long account) {}
