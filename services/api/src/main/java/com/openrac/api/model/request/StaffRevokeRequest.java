package com.openrac.api.model.request;

import com.openrac.api.net.http.RequestBody;

/**
 * A staff role to take away.
 * @param account Whose role.
 */

public record StaffRevokeRequest(long account) {
    /**
     * @param body A decoded body.
     * @return The account.
     */

    public static StaffRevokeRequest parse(RequestBody body) {
        body.requireOnly("account");
        return new StaffRevokeRequest(body.getId("account"));
    }
}
