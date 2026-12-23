package com.openrac.hub.social.model;

/**
 * The two signed decisions behind a friendship. Friendships made on the website, or before player
 * keys, have none and stay at this hub. The components are part of the stored home.
 * @param since When it was accepted.
 * @param invite The signed invitation, or empty.
 * @param accept The signed acceptance, or empty.
 * @param inviter The certificate behind the invitation, or empty.
 * @param recipient The certificate behind the acceptance, or empty.
 */

public record Friendship(long since, String invite, String accept, String inviter, String recipient) {
    /**
     * @param since When it was accepted.
     * @param invite The signed invitation, or empty.
     * @param accept The signed acceptance, or empty.
     */

    public Friendship(long since, String invite, String accept) {
        this(since, invite, accept, "", "");
    }

    /**
     * @return Whether both decisions can be proved to another hub.
     */

    public boolean isPortable() {
        return !invite.isEmpty();
    }
}
