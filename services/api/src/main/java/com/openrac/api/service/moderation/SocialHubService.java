package com.openrac.api.service.moderation;

import com.openrac.api.net.http.ApiException;
import com.openrac.api.net.http.PageRequest;
import com.openrac.api.net.hub.HubLink;
import com.openrac.common.net.packets.model.social.SocialOperation;
import com.openrac.common.net.packets.model.social.SocialReply;
import com.openrac.common.net.packets.model.social.SocialRequest;

/**
 * Asks the main hub about clans, recoveries and mirrors. Only it can open the store they live in.
 */

public final class SocialHubService {
    private final HubLink hub;

    /**
     * @param hub The link to the main hub.
     */

    public SocialHubService(HubLink hub) {
        this.hub = hub;
    }

    /**
     * @param operation A list.
     * @param page Which part of it.
     * @return Its entries, and one more when there are.
     */

    SocialReply list(SocialOperation operation, PageRequest page) {
        return call(new SocialRequest(operation, 0, 0, 0, page.offset(), page.getProbe()));
    }

    /**
     * @param operation What to look up.
     * @param id Its number.
     * @return The one entry.
     */

    SocialReply find(SocialOperation operation, long id) {
        return call(new SocialRequest(operation, id, 0, 0, 0, 1));
    }

    /**
     * @param operation The change.
     * @param id What it changes.
     * @param revision The revision the operator saw. The hub refuses an older one.
     * @param member The clan member it concerns, zero for none.
     */

    void change(SocialOperation operation, long id, long revision, long member) {
        call(new SocialRequest(operation, id, revision, member, 0, 1));
    }

    /**
     * @param request What to ask.
     * @return The answer, once the hub agreed.
     */

    private SocialReply call(SocialRequest request) {
        SocialReply reply = hub.social(request);
        return switch (reply.result()) {
            case "OK" -> reply;
            case "NOT_FOUND" -> throw ApiException.missing();
            case "INVALID_INPUT" -> throw ApiException.invalid();
            case "STALE_REVISION" -> throw new ApiException(409, "STALE_REVISION", "Refresh the current revision before retrying.");
            default -> throw ApiException.unavailable();
        };
    }
}
