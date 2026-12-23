package com.openrac.api.model.request;

import com.openrac.api.net.http.ApiException;
import com.openrac.api.net.http.RequestBody;
import com.openrac.api.system.constants.BanListConstants;
import com.openrac.api.system.constants.ModerationConstants;
import com.openrac.common.moderation.BanList;

/**
 * A published ban list to follow.
 * @param issuer What its publisher calls itself.
 * @param url Where it is published.
 * @param publicKey The key it is signed with.
 * @param reason Why, for the audit.
 */

public record BanListRequest(String issuer, String url, String publicKey, String reason) {
    /**
     * @param body A decoded body.
     * @return The list.
     */

    public static BanListRequest parse(RequestBody body) {
        body.requireOnly("issuer", "url", "publicKey", "reason");
        String reason = body.getText("reason", ModerationConstants.MAX_REASON_LENGTH);
        String issuer = body.getText("issuer", BanListConstants.MAX_ISSUER_LENGTH);
        String publicKey = BanListKeyRequest.readKey(body, "publicKey");
        if (!BanList.isValidIssuer(issuer)) throw ApiException.invalid();

        return new BanListRequest(issuer, body.getText("url", BanListConstants.MAX_URL_LENGTH), publicKey, reason);
    }
}
