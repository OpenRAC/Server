package com.openrac.common.database.staff;

/**
 * One change of an account's role.
 * @param account The account.
 * @param actor Who changed it: an account, or HOST.
 * @param role The new role's stored name, null when it was revoked.
 * @param scopes The server registrations it covers, comma separated, empty for all of them.
 * @param expires When the appointment ends, zero for never.
 * @param time When it changed, in milliseconds since 1970.
 */

public record StaffHistoryRow(long account, String actor, String role, String scopes, long expires, long time) {}
