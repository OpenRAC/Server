package com.openrac.api.service.moderation;

import com.openrac.api.model.message.social.MirrorResponse;
import com.openrac.api.net.http.PageRequest;
import com.openrac.common.net.packets.model.social.SocialOperation;

import java.util.List;

/**
 * Shows how the copies of the players' homes keep up.
 */

public final class MirrorService {
    private final SocialHubService hub;

    /**
     * @param hub Feeds the mirrors.
     */

    public MirrorService(SocialHubService hub) {
        this.hub = hub;
    }

    /**
     * @param page Which part of the list.
     * @return The mirrors, and one more when there are.
     */

    public List<MirrorResponse> getMirrors(PageRequest page) {
        return hub.list(SocialOperation.MIRRORS, page).mirrors().stream().map(mirror -> new MirrorResponse(mirror.id(), mirror.state(),
                mirror.pending(), mirror.lastAttempt(), mirror.lastSuccess(), mirror.failures())).toList();
    }
}
