package com.openrac.api.model.request;

import com.openrac.api.net.http.RequestBody;
import com.openrac.api.system.constants.ModerationConstants;

/**
 * An appeal an operator writes down for a banned player.
 * @param ban The ban it contests.
 * @param message What the player says.
 */

public record AppealRequest(String ban, String message) {
    /**
     * @param body A decoded body.
     * @return Whether it files an appeal rather than deciding one.
     */

    public static boolean isFiling(RequestBody body) {
        return body.has("ban");
    }

    /**
     * @param body A decoded body.
     * @return The appeal.
     */

    public static AppealRequest parse(RequestBody body) {
        body.requireOnly("ban", "message");
        return new AppealRequest(body.getText("ban", ModerationConstants.ID_LENGTH), body.getText("message", ModerationConstants.MAX_APPEAL_LENGTH));
    }
}
