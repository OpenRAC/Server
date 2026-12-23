package com.openrac.api.service.web;

import com.openrac.api.model.message.web.WebDeviceResponse;
import com.openrac.api.model.message.web.WebFriendResponse;
import com.openrac.api.model.message.web.WebMembershipResponse;
import com.openrac.api.model.message.web.WebPlayerResponse;
import com.openrac.common.net.packets.model.web.WebClan;
import com.openrac.common.net.packets.model.web.WebOperation;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Friends, blocks, devices and clan membership, which the hub keeps in the player's signed home.
 */

public final class WebSocialService {
    private final WebHubService hub;
    private final WebClanService clans;

    /**
     * @param hub Changes the player's home.
     * @param clans Describes the player's clan.
     */

    public WebSocialService(WebHubService hub, WebClanService clans) {
        this.hub = hub;
        this.clans = clans;
    }

    /**
     * @param viewer The signed-in player.
     * @return Its friends and requests, by account.
     */

    public List<WebFriendResponse> getFriends(WebViewer viewer) {
        return viewer.getHome().friends().entrySet().stream().sorted(Map.Entry.comparingByKey())
                .filter(friend -> viewer.getPlayer(friend.getKey()) != null)
                .map(friend -> WebFriendResponse.of(viewer.getPlayer(friend.getKey()), friend.getValue())).toList();
    }

    /**
     * @param viewer The signed-in player.
     * @return The players it blocked, by account.
     */

    public List<WebPlayerResponse> getBlocks(WebViewer viewer) {
        return viewer.getHome().blocks().stream().sorted().map(viewer::getPlayer).filter(Objects::nonNull).map(WebPlayerResponse::of).toList();
    }

    /**
     * @param viewer The signed-in player.
     * @return Its approved launchers.
     */

    public List<WebDeviceResponse> getDevices(WebViewer viewer) {
        return viewer.getHome().devices().stream().sorted().map(WebDeviceResponse::new).toList();
    }

    /**
     * @param viewer The signed-in player.
     * @return Its clan, if any.
     */

    public WebMembershipResponse getMembership(WebViewer viewer) {
        List<WebClan> own = viewer.getHome().clans();

        // A player is in one clan at most.
        return new WebMembershipResponse(own.isEmpty() ? null : clans.describe(viewer, own.getFirst()));
    }

    /**
     * @param viewer The signed-in player.
     * @param name Another player's name, in any case.
     * @return Its account.
     */

    public long findAccount(WebViewer viewer, String name) {
        return viewer.requirePlayer(name).accountId();
    }

    /**
     * Changes one relationship. Friendships are signed, so an account without a key has none.
     * @param viewer The signed-in player.
     * @param operation What to do.
     * @param peerId The other account, or 0 to leave the clan.
     */

    public void change(WebViewer viewer, WebOperation operation, long peerId) {
        // Relationships live in a home that a key opens.
        if (!viewer.getOwn().isBound()) throw WebErrors.keyRequired();

        hub.call(operation, viewer.getAccountId(), peerId, "", "");
    }
}
