package com.openrac.hub.social.model;

import java.util.Arrays;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * What a device asks its home to do. The code is part of the signed command.
 */

public enum SocialAction {
    // Reads, whose version is the time they were signed.
    POLL("poll"),
    READ("read"),
    FETCH("fetch"),
    DETAILS("details"),
    PROOF("proof"),
    PULSE("pulse"),
    VISIT("visit"),
    RANK("rank"),
    RECEIPT("receipt"),

    // The player's own home.
    PAIR("pair"),
    PROFILE("profile"),
    BLOB("blob"),
    CLEAR("clear"),
    BACKUP("backup"),
    TRUST("trust"),
    VISIBLE("visible"),

    // Other players.
    INVITE("invite"),
    JOIN("join"),
    CLAN_INVITE("clanInvite"),
    ACCEPT("accept"),
    DISMISS("dismiss"),
    REVOKE("revoke"),
    BLOCK("block"),
    UNBLOCK("unblock"),

    // The clan.
    CLAN("clan"),
    CHALLENGE("challenge"),
    AGREE("agree"),
    DECLINE("decline"),
    CANCEL_MATCH("cancelMatch"),
    DISBAND("disband"),
    WITHDRAW("withdraw"),
    NOTICE("notice"),
    KICK("kick"),
    LEADER("leader"),

    UNKNOWN(""); // Refused, but only after its signature is checked.

    private static final Map<String, SocialAction> codes = Arrays.stream(values()).filter(action -> action != UNKNOWN)
            .collect(Collectors.toMap(SocialAction::getCode, Function.identity()));

    private final String code;

    /**
     * @param code The action as signed.
     */

    SocialAction(String code) {
        this.code = code;
    }

    /**
     * @param code The action as signed.
     * @return The action, or UNKNOWN.
     */

    public static SocialAction get(String code) {
        return codes.getOrDefault(code, UNKNOWN);
    }

    /**
     * @return The action as signed.
     */

    public String getCode() {
        return code;
    }

    /**
     * @return Whether it adds to the text every lookup carries.
     */

    public boolean isPublic() {
        return this == PROFILE || this == BLOB || this == CLEAR || this == BACKUP;
    }
}
