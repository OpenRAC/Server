package com.openrac.api.model.request.web;

import com.openrac.api.net.http.RequestBody;
import com.openrac.common.system.constants.AccountConstants;

/**
 * Asks another player to be friends.
 * @param name The other player's name, in any case.
 */

public record WebFriendRequest(String name) {

    /**
     * @param body The decoded body.
     * @return The request, or the caller's error.
     */

    public static WebFriendRequest parse(RequestBody body) {
        body.requireOnly("name");
        return new WebFriendRequest(body.getText("name", AccountConstants.MAX_ACCOUNT_NAME_LENGTH));
    }
}
