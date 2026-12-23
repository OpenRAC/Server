package com.openrac.api.model.message.staff;

import com.openrac.api.model.auth.Role;
import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.model.message.Unwrapped;

import java.util.List;

/**
 * Who is signed in, and what the role allows.
 * @param account The account.
 * @param role Its role.
 * @param permissions Everything the role may do.
 * @param appointment The role's limits.
 */

public record OperatorResponse(Account account, String role, List<Role.Permission> permissions, @Unwrapped AppointmentResponse appointment)
        implements MessageResponse {
    /**
     * @param id The account's number.
     * @param username Its name.
     */

    public record Account(long id, String username) {}
}
