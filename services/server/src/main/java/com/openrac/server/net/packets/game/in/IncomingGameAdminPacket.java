package com.openrac.server.net.packets.game.in;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.moderation.GameModeration.Action;
import com.openrac.common.net.packets.model.moderation.GameModeration.Command;
import com.openrac.common.net.packets.model.moderation.Roles;
import com.openrac.server.controllers.GameAdminController;
import com.openrac.server.controllers.OperatorController;
import com.openrac.server.controllers.RoleController;
import com.openrac.server.game.moderation.AdminPowers;
import com.openrac.server.game.moderation.CommandResult;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.PacketFields;
import com.openrac.server.system.constants.ModerationConstants;
import com.openrac.server.system.constants.PartyConstants;

import java.nio.BufferUnderflowException;

/**
 * GAME_ADMIN: a decision from the game's own admin menu, or a page of its lists.
 */

public final class IncomingGameAdminPacket extends IncomingMenuPacket {
    /**
     * Creates the packet, limited like joining a room.
     */

    public IncomingGameAdminPacket() {
        super(Connection::getAdmissionLimit);
    }

    /**
     * Runs the command and answers it.
     * @param connection The connection that sent it.
     * @param actor The player.
     * @param payload The packet's payload.
     */

    @Override
    protected void receive(Connection connection, Session actor, InputBuffer payload) {
        CommandResult result = isPresent(actor) ? run(actor, payload) : CommandResult.REFUSED;

        // The hub's own decision is answered once it is saved.
        if (result != CommandResult.PENDING) GameAdminController.sendReceipt(actor, result == CommandResult.ACCEPTED);
    }

    /**
     * Reads the command and runs it. The rest of a command the player may not use is never read.
     * @param actor The player.
     * @param payload The packet's payload.
     * @return What became of it.
     */

    static CommandResult run(Session actor, InputBuffer payload) {
        int number = payload.readUnsignedByte();

        // The last one is an answer only the server sends.
        PacketFields.require(number < Command.VOICE_MUTE.ordinal());

        Command command = Command.values()[number];

        // Hosts may act on players too, the rest is for staff.
        if (command == Command.PLAYER) return sanction(actor, payload);
        // The client's menu may be older than the player's role.
        if (!isAllowed(actor, command)) return CommandResult.REFUSED;

        boolean accepted = switch (command) {
            case REPORTS, GAMES, BANS -> showPage(actor, command, payload);
            case DETAIL -> showReport(actor, payload);
            case REVIEW -> review(actor, payload);
            case CLOSE -> closeRoom(actor, payload);
            case BROADCAST -> broadcast(actor, payload);
            case EDIT, LIFT -> editRule(actor, command, payload);
            default -> throw new BufferUnderflowException();
        };

        return CommandResult.of(accepted);
    }

    /**
     * Reads an action on a player: the action, the session, how long, the team and the reason.
     * @param actor The player who decides.
     * @param payload The rest of the packet.
     * @return What became of it.
     */

    private static CommandResult sanction(Session actor, InputBuffer payload) {
        int kind = payload.readUnsignedByte();
        int id = payload.readInt();
        int minutes = PacketFields.readDuration(payload);
        int team = kind == Action.TEAM.ordinal() ? payload.readUnsignedByte() : 0;
        String reason = PacketFields.readText(payload, ModerationConstants.MAX_REASON_BYTES, false);

        // Reports have their own packet, and closing is about a room.
        PacketFields.require(payload.size() == 0 && kind <= Action.IP.ordinal() && kind != Action.REPORT.ordinal() && team <= 1);

        return GameAdminController.sanction(actor, RoleController.findMember(actor, id), Action.values()[kind], minutes, team, reason);
    }

    /**
     * @param actor The player.
     * @param command What it asks for.
     * @return Whether its rank may use it. Moderators see reports but never decide them.
     */

    private static boolean isAllowed(Session actor, Command command) {
        Roles role = RoleController.getRole(actor);

        return AdminPowers.isServerRole(role) || role == Roles.MODERATOR && (command == Command.REPORTS || command == Command.DETAIL);
    }

    /**
     * Reads which page of a list the player wants.
     * @param actor The player.
     * @param command REPORTS, GAMES or BANS.
     * @param payload The rest of the packet.
     * @return Whether there is such a page.
     */

    private static boolean showPage(Session actor, Command command, InputBuffer payload) {
        int page = payload.readUnsignedShort();

        requireEnd(payload);

        return OperatorController.showPage(actor, command, page);
    }

    /**
     * Reads which report the player wants to see.
     * @param actor The player.
     * @param payload The rest of the packet.
     * @return Whether it still waits for a review.
     */

    private static boolean showReport(Session actor, InputBuffer payload) {
        int id = payload.readInt();

        requireEnd(payload);

        return OperatorController.showReport(actor, id);
    }

    /**
     * Reads a decision on a report.
     * @param actor The player.
     * @param payload The rest of the packet.
     * @return Whether it was saved.
     */

    private static boolean review(Session actor, InputBuffer payload) {
        int id = payload.readInt();
        boolean accepted = PacketFields.readFlag(payload);

        requireEnd(payload);

        return OperatorController.review(actor, id, accepted);
    }

    /**
     * Reads which room to close, and why.
     * @param actor The player.
     * @param payload The rest of the packet.
     * @return Whether it was closed.
     */

    private static boolean closeRoom(Session actor, InputBuffer payload) {
        String code = PacketFields.readText(payload, PartyConstants.CODE_LENGTH, false);
        String reason = PacketFields.readText(payload, ModerationConstants.MAX_REASON_BYTES, false);

        PacketFields.require(payload.size() == 0 && code.matches("[A-Z0-9]{" + PartyConstants.CODE_LENGTH + "}"));

        return OperatorController.closeRoom(actor, code, reason);
    }

    /**
     * Reads a message to everybody. The game would take one starting like its own settings for them.
     * @param actor The player.
     * @param payload The rest of the packet.
     * @return Whether it was sent.
     */

    private static boolean broadcast(Session actor, InputBuffer payload) {
        String message = PacketFields.readText(payload, ModerationConstants.MAX_BROADCAST_BYTES, false);

        PacketFields.require(payload.size() == 0 && !message.startsWith(ModerationConstants.LOBBY_SETTINGS_PREFIX));

        return OperatorController.broadcast(actor, message);
    }

    /**
     * Reads a change to a sanction.
     * @param actor The player.
     * @param command EDIT or LIFT.
     * @param payload The rest of the packet.
     * @return Whether it was saved.
     */

    private static boolean editRule(Session actor, Command command, InputBuffer payload) {
        int id = payload.readInt();
        int minutes = PacketFields.readDuration(payload);
        String reason = PacketFields.readText(payload, ModerationConstants.MAX_REASON_BYTES, false);

        requireEnd(payload);

        return OperatorController.editRule(actor, id, minutes, reason, command == Command.LIFT);
    }

    /**
     * Rejects a packet with more in it than its command reads.
     * @param payload What is left of the packet.
     */

    private static void requireEnd(InputBuffer payload) {
        PacketFields.require(payload.size() == 0);
    }
}
