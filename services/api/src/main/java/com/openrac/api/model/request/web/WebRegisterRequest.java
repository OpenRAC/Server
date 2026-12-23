package com.openrac.api.model.request.web;

import com.openrac.api.net.http.RequestBody;
import com.openrac.api.system.constants.AuthConstants;
import com.openrac.api.system.constants.WebAuthConstants;
import com.openrac.common.system.constants.AccountConstants;

/**
 * Registers a name with a password and a solved puzzle.
 * @param name The name the puzzle was made for.
 * @param password The player's choice, not yet checked.
 * @param challenge The puzzle's ticket.
 * @param work The number that solves it.
 */

public record WebRegisterRequest(String name, String password, String challenge, String work) {

    /**
     * @param body The decoded body.
     * @return The request, or the caller's error.
     */

    public static WebRegisterRequest parse(RequestBody body) {
        body.requireOnly("name", "password", "challenge", "work");
        return new WebRegisterRequest(body.getText("name", AccountConstants.MAX_ACCOUNT_NAME_LENGTH),
                body.getText("password", "", AuthConstants.MAX_PASSWORD_BYTES),
                body.getText("challenge", WebAuthConstants.MAX_SECRET_LENGTH), body.getText("work", WebAuthConstants.MAX_WORK_LENGTH));
    }
}
