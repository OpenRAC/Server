package com.openrac.common.net.packets.model.events;

import com.openrac.common.model.fairplay.Evidence;

import java.util.UUID;

/**
 * Something that happened on a server. It holds a reason and a count, never a chat body, voice frame
 * or client credential.
 * @param type What it is about.
 * @param room The room's join code, or empty.
 * @param account The player's hub account, zero for a guest or none.
 * @param session The player's session, zero for none.
 * @param reason Its outcome, by name.
 * @param channel The subsystem it is about, or empty.
 * @param count How many times it happened in the interval.
 * @param round The integrity round, zero elsewhere.
 * @param time When, in Unix milliseconds.
 * @param match The match a ROOM event completed, or null.
 * @param evidence The observation behind a SUSPICIOUS event, or null.
 * @param resultId The signed result it belongs to, or null.
 */

public record ServerEvent(EventKind type, String room, long account, int session, String reason, String channel, long count, int round,
                          long time, CompletedMatch match, Evidence evidence, UUID resultId) {
    /**
     * An observation outside a tracked match, which has no result reference.
     * @param type What it is about.
     * @param room The room's join code, or empty.
     * @param account The player's hub account, zero for a guest or none.
     * @param session The player's session, zero for none.
     * @param reason Its outcome, by name.
     * @param channel The subsystem it is about, or empty.
     * @param count How many times it happened in the interval.
     * @param round The integrity round, zero elsewhere.
     * @param time When, in Unix milliseconds.
     * @param match The match a ROOM event completed, or null.
     * @param evidence The observation behind a SUSPICIOUS event, or null.
     */

    public ServerEvent(EventKind type, String room, long account, int session, String reason, String channel, long count, int round,
                       long time, CompletedMatch match, Evidence evidence) {
        this(type, room, account, session, reason, channel, count, round, time, match, evidence, null);
    }

    /**
     * A completed game without an observation attachment.
     * @param type What it is about.
     * @param room The room's join code, or empty.
     * @param account The player's hub account, zero for a guest or none.
     * @param session The player's session, zero for none.
     * @param reason Its outcome, by name.
     * @param channel The subsystem it is about, or empty.
     * @param count How many times it happened in the interval.
     * @param round The integrity round, zero elsewhere.
     * @param time When, in Unix milliseconds.
     * @param match The match a ROOM event completed, or null.
     */

    public ServerEvent(EventKind type, String room, long account, int session, String reason, String channel, long count, int round,
                       long time, CompletedMatch match) {
        this(type, room, account, session, reason, channel, count, round, time, match, null);
    }

    /**
     * An event with nothing attached.
     * @param type What it is about.
     * @param room The room's join code, or empty.
     * @param account The player's hub account, zero for a guest or none.
     * @param session The player's session, zero for none.
     * @param reason Its outcome, by name.
     * @param channel The subsystem it is about, or empty.
     * @param count How many times it happened in the interval.
     * @param round The integrity round, zero elsewhere.
     * @param time When, in Unix milliseconds.
     */

    public ServerEvent(EventKind type, String room, long account, int session, String reason, String channel, long count, int round, long time) {
        this(type, room, account, session, reason, channel, count, round, time, null);
    }
}
