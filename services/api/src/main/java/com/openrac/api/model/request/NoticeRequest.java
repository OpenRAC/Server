package com.openrac.api.model.request;

import com.openrac.api.net.http.ApiException;
import com.openrac.api.net.http.RequestBody;
import com.openrac.api.system.constants.LiveConstants;
import com.openrac.common.net.packets.model.admin.NoticeKind;
import com.openrac.common.net.packets.model.admin.ServerNotice;

/**
 * A message for everyone on a server.
 * @param notice What the players see.
 */

public record NoticeRequest(ServerNotice notice) {
    /**
     * @param body A decoded body, or an older one with just a message.
     * @return The notice.
     */

    public static NoticeRequest parse(RequestBody body) {
        try {
            if (body.has("message")) {
                body.requireOnly("message");
                return new NoticeRequest(new ServerNotice(NoticeKind.INFO, body.getText("message", LiveConstants.MAX_NOTICE_LENGTH), ""));
            }

            body.requireOnly("kind", "text", "action");
            String action = body.has("action") ? body.getText("action", LiveConstants.MAX_NOTICE_ACTION_LENGTH) : "";
            NoticeKind kind = NoticeKind.valueOf(body.getText("kind", LiveConstants.MAX_NOTICE_KIND_LENGTH));
            return new NoticeRequest(new ServerNotice(kind, body.getText("text", LiveConstants.MAX_NOTICE_LENGTH), action));
        } catch (IllegalArgumentException invalid) {
            // Unknown kinds and actions fail in the notice itself.
            throw ApiException.invalid();
        }
    }

    /**
     * @return The kind and action, which the audit keeps instead of the text.
     */

    public String getSummary() {
        String kind = notice.kind().name();
        return notice.action().isEmpty() ? kind : kind + " " + notice.action();
    }
}
