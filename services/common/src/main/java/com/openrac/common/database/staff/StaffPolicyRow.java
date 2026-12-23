package com.openrac.common.database.staff;

/**
 * The limits of one appointment.
 * @param scopes The server registrations it covers, comma separated, empty for all of them.
 * @param expires When it ends in milliseconds since 1970, zero for never.
 */

public record StaffPolicyRow(String scopes, long expires) {}
