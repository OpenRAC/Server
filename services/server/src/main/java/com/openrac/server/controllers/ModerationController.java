package com.openrac.server.controllers;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.moderation.GameModeration.Action;
import com.openrac.common.net.packets.model.moderation.GameOperation;
import com.openrac.common.net.packets.out.PartyPacket;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.moderation.ActionRequest;
import com.openrac.server.game.moderation.AuditLog;
import com.openrac.server.game.moderation.LegacyPowers;
import com.openrac.server.game.moderation.ServerModeration;
import com.openrac.server.game.moderation.SubjectKeys;
import com.openrac.server.game.party.KickReason;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.Mode;
import com.openrac.server.system.constants.Constants;
import com.openrac.server.system.constants.ModerationConstants;

import java.util.List;

/**
 * Routes actions against a player to the hub on a managed region, or carries out what a standalone
 * server may decide itself: a host's kick and a report. Callers hold the membership lock.
 */

public final class ModerationController {
    private ModerationController() {}

    /**
     * Runs an older client's request.
     * @param request The request.
     */

    public static void handleRequest(ActionRequest request) {
        Session actor = request.actor();

        // Remote managed regions forward reference reports over their authenticated hub link.
        if (request.operation() == GameOperation.REPORT && (Constants.MODE == Mode.ALL || !HubController.requiresAudit() || actor.hasAdminProtocol())) {
            boolean accepted = request.permitted()
                    && ReportController.submitReferences(actor, request.target(), request.reason(), request.evidence());

            sendReceipt(actor, request.operation(), accepted);
            return;
        }

        // An accepted one is answered once it is decided.
        if (!submit(request, false)) sendReceipt(actor, request.operation(), false);
    }

    /**
     * Removes a player from the host's room, with the same rights and the same log as any other
     * action.
     * @param actor The host.
     * @param target The player.
     * @return Whether the host may do that and the decision was taken.
     */

    public static boolean kick(Session actor, Session target) {
        boolean permitted = LegacyPowers.isPermitted(actor, target, GameOperation.KICK);
        ActionRequest request = new ActionRequest(actor, target, target.getId(), GameOperation.KICK, 1, "Host kick", List.of(), permitted);

        return submit(request, false) && permitted;
    }

    /**
     * Sends a sanction from the game's admin menu to the hub, which saves it with its audit entry.
     * @param actor The player who decides.
     * @param target The player it is about.
     * @param action KICK to NETWORK.
     * @param minutes For how long, 0 for good.
     * @param reason The reason shown to the player.
     * @return Whether it is on its way.
     */

    public static boolean submitManaged(Session actor, Session target, Action action, int minutes, String reason) {
        // A managed region must fail closed while disconnected.
        if (!HubController.canModerate()) return false;

        GameOperation operation = GameOperation.values()[action.ordinal()];

        return submit(new ActionRequest(actor, target, target.getId(), operation, minutes * 60, reason, List.of(), true), true);
    }

    /**
     * Sends a request to the hub, or decides it here on a standalone server.
     * @param request The request.
     * @param menu Whether it comes from the game's admin menu.
     * @return Whether it was taken.
     */

    private static boolean submit(ActionRequest request, boolean menu) {
        boolean hostKick = request.permitted() && !menu && request.operation() == GameOperation.KICK;
        KickReason kick = hostKick ? request.actor().getParty().getConduct().getKickReason(request.actor(), request.target()) : null;

        // Never copy the client's reason into operational logs.
        Log.info("Moderation session=" + request.actor().getId() + " target=" + request.targetId() + " action=" + request.operation()
                + " allowed=" + request.permitted() + (kick == null ? "" : " reason=" + kick) + ".");

        // Record the observed state even when the native reason is generic.
        String reason = kick == KickReason.HOST_IDLE || kick == KickReason.HOST_AWAY ? kick.name() : request.reason();

        // The hub decides for its regions and keeps the record.
        if (HubController.canModerate()) return HubActionController.submit(request, kick, reason, menu);

        // A disconnected managed region must not silently become a standalone moderator.
        return !HubController.requiresAudit() && applyLocally(request, kick, reason);
    }

    /**
     * Carries a host's kick out without a hub, and logs it here.
     * @param request The request.
     * @param kick Why the host may kick the player, or null when nothing is to be done.
     * @param reason The reason to log and show.
     * @return Whether the request was answered. A standalone server takes nothing but kicks.
     */

    private static boolean applyLocally(ActionRequest request, KickReason kick, String reason) {
        Session actor = request.actor();

        // Only a removal changes anything here.
        if (kick != null) {
            // Nothing happens without a trace.
            if (!ServerModeration.local.log(AuditLog.createEntry(actor, "KICK", SubjectKeys.ofPlayer(request.target()), 0, reason))) return false;

            ejectMember(actor, request.target(), kick, reason);
        }

        // Standalone servers keep mutes and bans in their own rules.
        if (request.operation() != GameOperation.KICK) return false;

        sendReceipt(actor, request.operation(), request.permitted());
        return true;
    }

    /**
     * Tells a player why it is kicked, and takes it out of its room.
     * @param actor The player who decided.
     * @param target The player.
     * @param kick What the server's log calls it.
     * @param reason The reason shown to the player.
     */

    static void ejectMember(Session actor, Session target, KickReason kick, String reason) {
        SanctionController.sendNotice(target, Action.KICK, actor.getName(), reason, ModerationConstants.FOREVER, true);
        MembershipController.eject(target, kick);
    }

    /**
     * Answers an older client's request.
     * @param actor The player who made it.
     * @param operation The action.
     * @param accepted Whether it was carried out.
     */

    static void sendReceipt(Session actor, GameOperation operation, boolean accepted) {
        // Clients from before these requests cannot read it.
        if (!actor.hasFilters()) return;

        PartyPacket packet = new PartyPacket(Opcodes.Party.RECEIPT);

        packet.writeUnsignedByte(operation.ordinal());
        packet.writeUnsignedByte(accepted ? 1 : 0);
        actor.send(packet);
    }
}
