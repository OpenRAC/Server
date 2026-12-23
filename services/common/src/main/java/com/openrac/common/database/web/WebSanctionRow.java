package com.openrac.common.database.web;

/**
 * A ban or mute as its target may read it.
 * @param id The sanction's id.
 * @param kind "ban" or "mute".
 * @param scope The server scope, empty for every server.
 * @param reason The stated reason.
 * @param issued When it was issued, in milliseconds.
 * @param expires When it ends, or Long.MAX_VALUE for never.
 * @param revoked Whether staff lifted it.
 * @param chat Whether it silences chat.
 * @param voice Whether it silences voice.
 * @param appeal The player's appeal, or null.
 */

public record WebSanctionRow(String id, String kind, String scope, String reason, long issued, long expires, boolean revoked,
                             boolean chat, boolean voice, WebAppealRow appeal) {

    /**
     * @param now The current time in milliseconds.
     * @return Whether the sanction applies.
     */

    public boolean isActive(long now) {
        return !revoked && expires > now;
    }

    /**
     * @return Whether the sanction never ends.
     */

    public boolean isPermanent() {
        return expires == Long.MAX_VALUE;
    }
}
