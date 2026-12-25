package com.openrac.api.service.web;

import com.openrac.api.net.http.ApiException;

/**
 * The refusals only website routes give.
 */

final class WebErrors {

    /** Holds factories only. */

    private WebErrors() {}

    /**
     * @return The same answer for an unknown name and a wrong secret.
     */

    static ApiException credentials() {
        return new ApiException(401, "INVALID_CREDENTIALS", "Sign-in failed.");
    }

    /**
     * @return A caller who spent an allowance.
     */

    static ApiException limited() {
        return ApiException.limited("Wait before trying again.");
    }

    /**
     * @return A password that is short, long or common.
     */

    static ApiException weakPassword() {
        return new ApiException(422, "WEAK_PASSWORD", "Use 10 or more characters and avoid common passwords.");
    }

    /**
     * @return A registration without a solved puzzle for its name.
     */

    static ApiException invalidWork() {
        return new ApiException(422, "INVALID_WORK", "Request a new name check and solve its puzzle.");
    }

    /**
     * @return A name that is taken, too similar or still held.
     */

    static ApiException nameUnavailable() {
        return new ApiException(409, "NAME_UNAVAILABLE", "That name is unavailable or on cooldown.");
    }

    /**
     * @return A registration while an operator keeps sign-ups closed.
     */

    static ApiException signupsClosed() {
        return new ApiException(409, "SIGNUPS_CLOSED", "New accounts are closed for now.");
    }

    /**
     * @return A friendship change on an account without a launcher key.
     */

    static ApiException keyRequired() {
        return new ApiException(409, "KEY_REQUIRED", "Bind a launcher key first.");
    }

    /**
     * @return A deletion by someone who still holds a staff role.
     */

    static ApiException staffAccount() {
        return new ApiException(409, "STAFF_ACCOUNT", "Have another operator revoke the role first.");
    }

    /**
     * @return A second appeal against one sanction.
     */

    static ApiException alreadyAppealed() {
        return new ApiException(409, "ALREADY_APPEALED", "This sanction already has an appeal.");
    }
}
