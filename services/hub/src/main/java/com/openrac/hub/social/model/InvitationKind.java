package com.openrac.hub.social.model;

import com.google.gson.annotations.SerializedName;

import com.openrac.hub.system.constants.SocialConstants;

/**
 * What an inbox item invites to. The codes are in signed commands and stored homes.
 */

public enum InvitationKind {
    @SerializedName("invite")
    FRIEND("invite", SocialConstants.INVITATION_SECONDS),

    @SerializedName("join")
    GAME("join", SocialConstants.JOIN_SECONDS),

    @SerializedName("clanInvite")
    CLAN("clanInvite", SocialConstants.INVITATION_SECONDS);

    private final String code;
    private final int lifetime;

    /**
     * @param code The kind as signed and stored.
     * @param lifetime The longest it may wait, in seconds.
     */

    InvitationKind(String code, int lifetime) {
        this.code = code;
        this.lifetime = lifetime;
    }

    /**
     * @param root The sender.
     * @return The item's key in an inbox. One of each kind per sender.
     */

    public String getKey(String root) {
        return code + root;
    }

    /**
     * @return The longest it may wait, in seconds.
     */

    public int getLifetime() {
        return lifetime;
    }
}
