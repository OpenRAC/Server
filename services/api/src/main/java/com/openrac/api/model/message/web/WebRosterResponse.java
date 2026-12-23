package com.openrac.api.model.message.web;

import com.openrac.common.database.web.WebPlayerRow;

/**
 * A player named on a listed server.
 * @param account The player.
 * @param name Its current name.
 * @param tag The start of its key, or empty.
 * @param role Its staff role, or "player".
 * @param clanTag Its clan's tag, or empty.
 */

public record WebRosterResponse(long account, String name, String tag, String role, String clanTag) {

    /**
     * @param player The player.
     * @param clanTag Its clan's tag, or empty.
     * @return The player as the server list names it.
     */

    public static WebRosterResponse of(WebPlayerRow player, String clanTag) {
        return new WebRosterResponse(player.accountId(), player.name(), player.getTag(), player.role(), clanTag);
    }
}
