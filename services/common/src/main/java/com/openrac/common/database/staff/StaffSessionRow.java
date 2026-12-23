package com.openrac.common.database.staff;

/**
 * A signed-in operator.
 * @param account The account.
 * @param name Its name.
 * @param role Its role's stored name.
 * @param tokenHash The hash of the session's token.
 */

public record StaffSessionRow(long account, String name, String role, String tokenHash) {}
