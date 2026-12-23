package com.openrac.common.net.packets.model.moderation;

import java.util.List;

/**
 * A region decision awaiting authorization and audit.
 * @param id The request's UUID, the same when it is sent again.
 * @param operation What the player asked for.
 * @param actor The asking account.
 * @param session The asking session.
 * @param role The role the server saw it hold.
 * @param target The account it is about, zero for a guest.
 * @param member The session it is about.
 * @param targetRole The role the server saw the target hold.
 * @param subject What to enforce against, such as an address, or empty.
 * @param room The room's join code, or empty.
 * @param duration How long it lasts, in seconds.
 * @param reason Why, in the actor's words.
 * @param evidence The records it rests on.
 * @param decision What the server decided by itself: OK or DENIED.
 */

public record GameAction(String id, GameOperation operation, long actor, int session, Roles role, long target, int member,
                         Roles targetRole, String subject, String room, int duration, String reason, List<ReportEvidence> evidence, String decision) {}
