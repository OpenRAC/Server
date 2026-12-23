package com.openrac.server.controllers;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.admin.AdminAction;
import com.openrac.common.net.packets.model.admin.AdminCommand;
import com.openrac.common.net.packets.model.moderation.GameModeration.Action;
import com.openrac.common.net.packets.model.moderation.GameModeration.Command;
import com.openrac.common.net.packets.out.UiPacket;
import com.openrac.server.database.moderation.AuditEntry;
import com.openrac.server.database.moderation.ModerationRule;
import com.openrac.server.database.moderation.ReportCase;
import com.openrac.server.game.moderation.AdminPowers;
import com.openrac.server.game.moderation.AuditLog;
import com.openrac.server.game.moderation.ServerModeration;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.packets.game.out.AdminPagePacket;
import com.openrac.server.net.packets.game.out.ReportDetailPacket;
import com.openrac.server.system.Mode;
import com.openrac.server.system.constants.Constants;

/**
 * What the server's staff do from the game's admin menu apart from acting on a player: reviews,
 * rooms, announcements, sanctions in force and the lists of them. Callers hold the membership lock
 * and have checked the player's rank.
 */

public final class OperatorController {
    private OperatorController() {}

    /**
     * Sends a page of one of the menu's lists.
     * @param actor The player who asked.
     * @param command REPORTS, GAMES or BANS.
     * @param page The page, from 0.
     * @return Whether there is such a page.
     */

    public static boolean showPage(Session actor, Command command, int page) {
        AdminPagePacket packet = switch (command) {
            case REPORTS -> AdminPagePacket.ofReports(page, ServerModeration.local.getPendingReports());
            case GAMES -> AdminPagePacket.ofGames(page, PartyController.getParties(), actor);
            default -> AdminPagePacket.ofBans(page, ServerModeration.local.getRules().getActive(), actor);
        };

        // The list got shorter since the player opened it.
        if (packet == null) return false;

        actor.send(packet);
        return true;
    }

    /**
     * Sends a report with its evidence.
     * @param actor The player who asked.
     * @param id The report's number.
     * @return Whether it still waits for a review.
     */

    public static boolean showReport(Session actor, int id) {
        ReportCase report = ServerModeration.local.findReport(id);

        // Somebody else reviewed it meanwhile.
        if (report == null) return false;

        actor.send(new ReportDetailPacket(report));
        return true;
    }

    /**
     * Decides a report. It changes trust only: a sanction is a decision of its own.
     * @param actor The player who decides.
     * @param id The report's number.
     * @param accepted Whether it was right.
     * @return Whether the decision was saved.
     */

    public static boolean review(Session actor, int id, boolean accepted) {
        AuditEntry audit = AuditLog.createEntry(actor, "REVIEW", Integer.toString(id), 0, AuditLog.describeReview(accepted));

        // The case is closed already, or nothing could be saved.
        if (!ServerModeration.local.review(audit, actor, id, accepted)) return false;

        // The embedded review queue already audits this decision.
        if (Constants.MODE != Mode.ALL) HubActionController.audit(actor, null, audit.action(), id + " " + audit.reason());

        return true;
    }

    /**
     * Closes a room.
     * @param actor The player who decides.
     * @param code The room's code.
     * @param reason The reason shown to its players.
     * @return Whether it was closed.
     */

    public static boolean closeRoom(Session actor, String code, String reason) {
        Party room = PartyController.getParties().stream().filter(party -> party.getCode().equals(code)).findFirst().orElse(null);

        // It ended, or its host ranks as high as the actor.
        if (room == null || !AdminPowers.canClose(actor, room)) return false;
        // Nothing happens without a trace.
        if (!ServerModeration.local.log(AuditLog.createEntry(actor, "CLOSE", code, 0, reason))) return false;

        for (Session member : room.getMembers()) SanctionController.sendNotice(member, Action.CLOSE, actor.getName(), reason, 0, true);

        boolean closed = "OK".equals(PartyController.moderate(new AdminCommand(0, AdminAction.CLOSE, 0, code, 0, "", null, null)));

        // The hub only records what took place.
        if (closed) HubActionController.audit(actor, null, "CLOSE", code + " " + reason);

        return closed;
    }

    /**
     * Shows a message to everybody on the server.
     * @param actor The player who sends it.
     * @param message The message.
     * @return Whether it was logged and sent.
     */

    public static boolean broadcast(Session actor, String message) {
        // Nothing happens without a trace.
        if (!ServerModeration.local.log(AuditLog.createEntry(actor, "BROADCAST", "all", 0, message))) return false;

        HubActionController.audit(actor, null, "BROADCAST", "Server announcement");

        for (Session member : SessionController.getSessions()) member.send(new UiPacket(Opcodes.Ui.NOTICE, message));

        return true;
    }

    /**
     * Changes how long a sanction lasts and why, or lifts it.
     * @param actor The player who decides.
     * @param id The sanction's number.
     * @param minutes Its new length, 0 for good.
     * @param reason The new reason.
     * @param lifted Whether it ends now.
     * @return Whether the change was saved.
     */

    public static boolean editRule(Session actor, int id, int minutes, String reason, boolean lifted) {
        ModerationRule rule = ServerModeration.local.getRules().find(id);
        String label = lifted ? "LIFT" : "EDIT";

        // It expired, or it is out of the actor's reach.
        if (rule == null || !AdminPowers.canEdit(actor, rule)) return false;

        AuditEntry audit = AuditLog.createEntry(actor, label, Integer.toString(id), minutes, reason);

        // The rule is gone, or nothing could be saved.
        if (!ServerModeration.local.getRules().edit(audit, id, lifted)) return false;

        HubActionController.audit(actor, null, label, id + " " + reason);
        GameAdminController.refreshMembers();
        return true;
    }
}
