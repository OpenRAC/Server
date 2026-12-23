package com.openrac.common.database.staff;

/**
 * A role granted on the website that also counts in the game.
 * @param role The role's stored name.
 * @param scopes The server registrations it covers, comma separated, empty for all of them.
 */

public record StaffAppointmentRow(String role, String scopes) {}
