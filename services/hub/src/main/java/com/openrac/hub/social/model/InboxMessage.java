package com.openrac.hub.social.model;

import com.openrac.common.utils.auth.PlayerKeys;

/**
 * One signed item, kept until dismissal, revocation or expiry. Part of the stored home.
 * @param from The sender's key.
 * @param kind What it invites to.
 * @param signed The signed command, or the website's ticket.
 * @param text What the player sees: an address or a clan's name.
 * @param expires When it is forgotten.
 */

public record InboxMessage(String from, InvitationKind kind, String signed, String text, long expires) {
    /**
     * @return The number the recipient answers with.
     */

    public String getId() {
        return PlayerKeys.hash(signed);
    }
}
