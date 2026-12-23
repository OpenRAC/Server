package com.openrac.server.game.moderation;

import com.openrac.common.net.packets.model.moderation.GameOperation;
import com.openrac.common.net.packets.model.moderation.ReportEvidence;
import com.openrac.server.game.session.Session;

import java.util.List;

/**
 * One player asking for an action against another, in the hub's terms.
 * @param actor The player who asks.
 * @param target The player it is about, or null when it left.
 * @param targetId The session it named.
 * @param operation The action.
 * @param seconds How long it lasts.
 * @param reason What the player wrote.
 * @param evidence The messages behind a report.
 * @param permitted Whether the actor may do this, which the hub's log records either way.
 */

public record ActionRequest(Session actor, Session target, int targetId, GameOperation operation, int seconds, String reason,
                            List<ReportEvidence> evidence, boolean permitted) {}
