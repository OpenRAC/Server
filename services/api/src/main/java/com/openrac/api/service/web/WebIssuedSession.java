package com.openrac.api.service.web;

import com.openrac.api.model.message.web.WebLauncherPollResponse;
import com.openrac.api.model.message.web.WebSessionResponse;
import com.openrac.api.utils.TimeUtils;

import java.util.List;

/**
 * A session at the only moment its token is known.
 * @param accountId The signed-in account.
 * @param token The bearer token.
 * @param expires When it ends, in milliseconds.
 * @param recoveryCodes The account's first recovery codes, or null outside registration.
 */

public record WebIssuedSession(long accountId, String token, long expires, List<String> recoveryCodes) {
    private static final String APPROVED = "approved";

    /**
     * @param codes The account's first recovery codes.
     * @return The same session, which shows them once.
     */

    WebIssuedSession withRecoveryCodes(List<String> codes) {
        return new WebIssuedSession(accountId, token, expires, codes);
    }

    /**
     * @return The answer to a sign-in.
     */

    public WebSessionResponse toResponse() {
        return new WebSessionResponse(token, TimeUtils.toIso(expires), recoveryCodes);
    }

    /**
     * @return The answer to the poll that found the approval.
     */

    public WebLauncherPollResponse toPollResponse() {
        return new WebLauncherPollResponse(APPROVED, token, TimeUtils.toIso(expires));
    }
}
