package com.openrac.api.model.request;

import com.openrac.api.net.http.ApiException;
import com.openrac.api.net.http.RequestBody;
import com.openrac.api.system.constants.BanListConstants;
import com.openrac.api.system.constants.ModerationConstants;
import com.openrac.common.utils.auth.PlayerKeys;

/**
 * A change that names one key: a publisher's new or stolen key, or a player's.
 * @param key The public key.
 * @param reason Why, for the audit.
 */

public record BanListKeyRequest(String key, String reason) {
    /**
     * @param body A decoded body.
     * @return A publisher's key.
     */

    public static BanListKeyRequest parsePublisher(RequestBody body) {
        return parse(body, "publicKey");
    }

    /**
     * @param body A decoded body.
     * @return A player's key.
     */

    public static BanListKeyRequest parsePlayer(RequestBody body) {
        return parse(body, "account");
    }

    /**
     * @param body A decoded body.
     * @param field The field that holds the key.
     * @return The key, in its raw lower-case form.
     */

    static String readKey(RequestBody body, String field) {
        String key = body.getText(field, BanListConstants.KEY_LENGTH);
        if (!PlayerKeys.isValid(key)) throw ApiException.invalid();

        return key;
    }

    /**
     * @param body A decoded body.
     * @param field The field that holds the key.
     * @return The change.
     */

    private static BanListKeyRequest parse(RequestBody body, String field) {
        body.requireOnly(field, "reason");
        return new BanListKeyRequest(readKey(body, field), body.getText("reason", ModerationConstants.MAX_REASON_LENGTH));
    }
}
