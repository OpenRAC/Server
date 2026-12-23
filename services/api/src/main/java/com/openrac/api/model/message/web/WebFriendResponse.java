package com.openrac.api.model.message.web;

import com.openrac.common.database.web.WebPlayerRow;

/**
 * A friend, or a request in either direction.
 * @param account The other account.
 * @param name Its current name.
 * @param tag The start of its key, or empty.
 * @param status "accepted", "incoming" or "outgoing".
 */

public record WebFriendResponse(long account, String name, String tag, String status) {

    /**
     * @param player The other player.
     * @param status The state of the friendship.
     * @return The friendship as its owner reads it.
     */

    public static WebFriendResponse of(WebPlayerRow player, String status) {
        return new WebFriendResponse(player.accountId(), player.name(), player.getTag(), status);
    }
}
