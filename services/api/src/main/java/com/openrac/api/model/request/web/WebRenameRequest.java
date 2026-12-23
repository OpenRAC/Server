package com.openrac.api.model.request.web;

import com.openrac.api.net.http.RequestBody;
import com.openrac.common.system.constants.AccountConstants;

/**
 * Asks for another name.
 * @param name The wanted name.
 */

public record WebRenameRequest(String name) {

    /**
     * @param body The decoded body.
     * @return The request, or the caller's error.
     */

    public static WebRenameRequest parse(RequestBody body) {
        body.requireOnly("name");
        return new WebRenameRequest(body.getText("name", AccountConstants.MAX_ACCOUNT_NAME_LENGTH));
    }
}
