package com.openrac.api.net.hub;

import com.openrac.api.net.http.ApiException;
import com.openrac.common.net.packets.model.admin.AdminCommand;
import com.openrac.common.net.packets.model.menus.UiMenuRequest;
import com.openrac.common.net.packets.model.menus.UiMenus;
import com.openrac.common.net.packets.model.servers.NetworkSnapshot;
import com.openrac.common.net.packets.model.social.SocialReply;
import com.openrac.common.net.packets.model.social.SocialRequest;
import com.openrac.common.net.packets.model.web.WebReply;
import com.openrac.common.net.packets.model.web.WebRequest;

/**
 * What this service asks the hub for. Every call may block, and throws when the hub is unreachable.
 */

public interface HubLink extends AutoCloseable {
    /**
     * @param after The last event this service stored.
     * @return The network right now, with the events since.
     */

    NetworkSnapshot snapshot(long after);

    /**
     * @param command An authorized command, or a new policy.
     * @return The code the hub or the server answered with.
     */

    String execute(AdminCommand command);

    /**
     * @param request A question about clans, recoveries or mirrors, or one change.
     * @return The hub's answer.
     */

    default SocialReply social(SocialRequest request) {
        throw ApiException.unavailable();
    }

    /**
     * @param request One server.
     * @return The menus it adds to its players' game.
     */

    default UiMenus menus(UiMenuRequest request) {
        throw ApiException.unavailable();
    }

    /**
     * @return The hub's key for comparing networks. It changes when the hub restarts.
     */

    default String networkKey() {
        throw ApiException.unavailable();
    }

    /**
     * @param request What a signed-in player asked for on the website.
     * @return The hub's answer.
     */

    default WebReply web(WebRequest request) {
        throw ApiException.unavailable();
    }

    /**
     * Ends the connection.
     */

    @Override
    void close();
}
