package com.openrac.api.model.message.staff;

import java.util.List;

/**
 * Which servers a role covers, and until when.
 * @param scopes The server registrations, empty for the whole network.
 * @param expiresAt When it ends, absent for never.
 */

public record AppointmentResponse(List<String> scopes, String expiresAt) {}
