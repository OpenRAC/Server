package com.openrac.common.database.staff;

/**
 * One operator, with the limits of its appointment.
 * @param account The account.
 * @param name Its name.
 * @param role Its role's stored name.
 * @param scopes The server registrations it covers, comma separated, or null for all of them.
 * @param expires When it ends in milliseconds since 1970, zero for never.
 */

public record StaffRow(long account, String name, String role, String scopes, long expires) {}
