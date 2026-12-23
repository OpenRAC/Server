package com.openrac.api.model.message.web;

import com.openrac.common.database.web.WebPlayerRow;

/**
 * The public identity of a player.
 * @param account The account.
 * @param name Its current name.
 * @param tag The start of its key, or empty.
 */

public record WebPlayerResponse(long account, String name, String tag) {

    /**
     * @param player The player.
     * @return Its public identity.
     */

    public static WebPlayerResponse of(WebPlayerRow player) {
        return new WebPlayerResponse(player.accountId(), player.name(), player.getTag());
    }
}
