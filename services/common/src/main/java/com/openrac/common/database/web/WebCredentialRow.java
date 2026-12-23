package com.openrac.common.database.web;

/**
 * An account and its website password.
 * @param accountId The account.
 * @param passwordHash The bcrypt hash, or null when it never set a password.
 */

public record WebCredentialRow(long accountId, String passwordHash) {}
