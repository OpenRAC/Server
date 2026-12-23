package com.openrac.api.model.message.staff;

import com.openrac.api.model.message.Unwrapped;

/**
 * One operator in the staff list.
 * @param account The account.
 * @param username Its name.
 * @param role Its role.
 * @param appointment The role's limits.
 */

public record StaffMemberResponse(long account, String username, String role, @Unwrapped AppointmentResponse appointment) {}
