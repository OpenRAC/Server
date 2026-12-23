package com.openrac.api.model.request;

import com.openrac.api.model.auth.Role;
import com.openrac.api.model.auth.StaffAppointment;
import com.openrac.api.net.http.ApiException;
import com.openrac.api.net.http.RequestBody;
import com.openrac.api.system.constants.ModerationConstants;
import com.openrac.common.utils.auth.PlayerKeys;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;

/**
 * A staff role to give. Leaving the servers or the end out means all of them, for good.
 * @param account Who gets it.
 * @param role The role.
 * @param appointment The servers it covers, and until when.
 */

public record StaffGrantRequest(long account, Role role, StaffAppointment appointment) {
    /**
     * @param body A decoded body.
     * @return The role.
     */

    public static StaffGrantRequest parse(RequestBody body) {
        body.requireOnly("account", "role", "scopes", "expiresAt");
        Role role = Role.parse(body.getText("role", ModerationConstants.MAX_ROLE_LENGTH));
        return new StaffGrantRequest(body.getId("account"), role, new StaffAppointment(readScopes(body), readEnd(body)));
    }

    /**
     * @param body A decoded body.
     * @return The servers' registrations, none for the whole network.
     */

    private static List<String> readScopes(RequestBody body) {
        List<String> scopes = body.getTexts("scopes");
        // A mistyped registration would grant a role nowhere.
        if (!scopes.stream().allMatch(PlayerKeys::isValid)) throw ApiException.invalid();

        return scopes;
    }

    /**
     * @param body A decoded body.
     * @return When the role ends in milliseconds since 1970, zero for never.
     */

    private static long readEnd(RequestBody body) {
        if (!body.has("expiresAt")) return 0;

        try {
            long expires = Instant.parse(body.getText("expiresAt", ModerationConstants.MAX_TIME_LENGTH)).toEpochMilli();
            // A role that is already over was typed wrong.
            if (expires <= System.currentTimeMillis()) throw ApiException.invalid();

            return expires;
        } catch (DateTimeParseException | ArithmeticException malformed) {
            throw ApiException.invalid();
        }
    }
}
