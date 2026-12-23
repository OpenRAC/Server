package com.openrac.api.model.request;

import com.openrac.api.model.moderation.BanTarget;
import com.openrac.api.net.http.ApiException;
import com.openrac.api.net.http.RequestBody;
import com.openrac.api.system.constants.ModerationConstants;

/**
 * A ban to issue.
 * @param target What it recognises the player by.
 * @param value The account, key, address or device.
 * @param seconds How long it lasts, zero for good.
 * @param reason Why, shown to the player.
 */

public record BanRequest(BanTarget target, String value, int seconds, String reason) {
    /**
     * @param body A decoded body.
     * @return The ban.
     */

    public static BanRequest parse(RequestBody body) {
        body.requireOnly("target", "value", "duration", "permanent", "reason");
        String reason = body.getText("reason", ModerationConstants.MAX_REASON_LENGTH);
        BanTarget target = BanTarget.parse(body.getText("target", ModerationConstants.MAX_BAN_TARGET_LENGTH));
        String value = body.getText("value", ModerationConstants.MAX_BAN_VALUE_LENGTH);
        boolean permanent = body.getFlag("permanent", false);
        // A ban names either an end or none, never both.
        if (permanent == body.has("duration")) throw ApiException.invalid();

        return new BanRequest(target, value, body.getNumber("duration", 0, 1, Integer.MAX_VALUE), reason);
    }

    /**
     * @return Whether it never ends.
     */

    public boolean isPermanent() {
        return seconds == 0;
    }
}
