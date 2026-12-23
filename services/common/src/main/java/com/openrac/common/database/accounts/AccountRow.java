package com.openrac.common.database.accounts;

/**
 * One row of {@code accounts}, as a login needs it.
 * @param id The account's id, which never changes.
 * @param name The name as registered, unique in any case.
 * @param passwordHash The password's hash, never the password. Null once a key holds the account.
 */

public record AccountRow(long id, String name, String passwordHash) {}
