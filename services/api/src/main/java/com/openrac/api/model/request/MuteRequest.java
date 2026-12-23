package com.openrac.api.model.request;

import com.openrac.api.net.http.ApiException;
import com.openrac.api.net.http.RequestBody;
import com.openrac.api.system.constants.ModerationConstants;

/**
 * A mute to issue.
 * @param seconds How long it lasts.
 * @param chat Whether it covers written messages.
 * @param voice Whether it covers voice.
 * @param reason Why, empty when the operator gave none.
 */

public record MuteRequest(int seconds, boolean chat, boolean voice, String reason) {
    /**
     * @param body A decoded body.
     * @return The mute. Without a choice it covers chat and voice.
     */

    public static MuteRequest parse(RequestBody body) {
        body.requireOnly("duration", "chat", "voice", "reason");
        String reason = body.getText("reason", "", ModerationConstants.MAX_REASON_LENGTH);
        boolean chat = body.getFlag("chat", true);
        boolean voice = body.getFlag("voice", true);
        int seconds = body.getNumber("duration", 0, 1, ModerationConstants.MAX_MUTE_SECONDS);
        // An endless mute, or one of nothing, is a mistake.
        if (seconds == 0 || !chat && !voice) throw ApiException.invalid();

        return new MuteRequest(seconds, chat, voice, reason);
    }
}
