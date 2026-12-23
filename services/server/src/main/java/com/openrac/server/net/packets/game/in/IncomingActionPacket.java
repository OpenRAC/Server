package com.openrac.server.net.packets.game.in;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.moderation.GameOperation;
import com.openrac.common.net.packets.model.moderation.ReportEvidence;
import com.openrac.common.system.constants.SanctionConstants;
import com.openrac.common.utils.Clock;
import com.openrac.server.controllers.ModerationController;
import com.openrac.server.controllers.PartyController;
import com.openrac.server.controllers.RoleController;
import com.openrac.server.controllers.SessionController;
import com.openrac.server.game.moderation.ActionRequest;
import com.openrac.server.game.moderation.LegacyPowers;
import com.openrac.server.game.party.AdmissionRules;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.IncomingPacket;
import com.openrac.server.net.packets.model.PacketFields;

import java.util.List;

/**
 * PARTY ACTION: an older client's request against another player, checked against who is around.
 */

public final class IncomingActionPacket extends IncomingPacket {
    /**
     * Creates the packet. The party packet around it is limited already.
     */

    public IncomingActionPacket() {
        super(true);
    }

    /**
     * Reads the request: the operation, the session, how long, the reason and a report's messages.
     * @param connection The connection that sent it.
     * @param payload The rest of the party packet.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        Session actor = connection.getSession();
        int number = payload.readUnsignedByte();

        PacketFields.require(actor.hasFilters() && AdmissionRules.isSecure(actor) && number < GameOperation.LOCAL_AUDIT.ordinal());

        GameOperation operation = GameOperation.values()[number];

        // The game's admin menu has replaced everything but reports.
        PacketFields.require(!actor.hasAdminProtocol() || operation == GameOperation.REPORT);

        int id = payload.readInt();
        int seconds = payload.readInt();
        String reason = payload.readStrictString(SanctionConstants.ACTION_REASON_BYTES);

        PacketFields.require(id >= 1 && seconds >= 1 && seconds <= SanctionConstants.ACTION_MAX_SECONDS);
        PacketFields.require(!reason.isBlank() && reason.chars().noneMatch(Character::isISOControl));

        synchronized (PartyController.class) {
            List<ReportEvidence> evidence = operation == GameOperation.REPORT ? actor.getEvidence().getReceipts().match(id, payload, Clock.now()) : List.of();

            // Forged references leave the rest of the packet unread.
            PacketFields.require(evidence == null || payload.size() == 0);

            Session target = findTarget(actor, id, evidence);
            boolean permitted = target != null && evidence != null && LegacyPowers.isPermitted(actor, target, operation);

            ModerationController.handleRequest(new ActionRequest(actor, target, id, operation, seconds, reason, evidence, permitted));
        }
    }

    /**
     * Finds the player a request is about.
     * @param actor The player who asks.
     * @param id The session it names.
     * @param evidence The messages behind a report, null for forged ones.
     * @return The player, or null.
     */

    private static Session findTarget(Session actor, int id, List<ReportEvidence> evidence) {
        Session target = RoleController.findMember(actor, id);

        // A receipt proves delivery even outside the sender's room.
        if (target == null && evidence != null && !evidence.isEmpty()) return SessionController.get(id);

        return target;
    }
}
