package com.openrac.server.controllers;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.moderation.GameModeration.Action;
import com.openrac.common.net.packets.model.moderation.GameModeration.Command;
import com.openrac.common.net.packets.model.moderation.GameOperation;
import com.openrac.common.net.packets.model.moderation.Roles;
import com.openrac.server.database.moderation.AuditEntry;
import com.openrac.server.game.moderation.AdminPowers;
import com.openrac.server.game.moderation.AuditLog;
import com.openrac.server.game.moderation.CommandResult;
import com.openrac.server.game.moderation.ServerModeration;
import com.openrac.server.game.moderation.SubjectKeys;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.ModerationConstants;

/**
 * Carries out what a host, a room's creator or the server's staff decide about another player in
 * the game's admin menu. Callers hold the membership lock.
 */

public final class GameAdminController {
    private GameAdminController() {}

    /**
     * Acts on a player, after checking the actor's rights again.
     * @param actor The player who decides.
     * @param target The player it is about, or null when it left.
     * @param action What to do.
     * @param minutes For how long, 0 for good.
     * @param team The team to move it to, for TEAM.
     * @param reason The reason shown to the player.
     * @return What became of it.
     */

    public static CommandResult sanction(Session actor, Session target, Action action, int minutes, int team, String reason) {
        // The menu showed the same rights, but ranks change meanwhile.
        if (target == null || !AdminPowers.find(actor, target).contains(action)) return CommandResult.REFUSED;

        Roles managed = RegionController.getPolicy().role(actor.getAccountId());

        // The hub owns durable restrictions on official servers.
        if (isManaged(managed, target, action)) {
            boolean waiting = AdminPowers.isDurationAllowed(managed, action, minutes)
                    && ModerationController.submitManaged(actor, target, action, minutes, reason);

            return waiting ? CommandResult.PENDING : CommandResult.REFUSED;
        }

        // Not allowed, or it could not be recorded.
        if (!apply(actor, target, action, minutes, team, reason)) return CommandResult.REFUSED;

        HubActionController.audit(actor, target, action.name(), reason);
        return CommandResult.ACCEPTED;
    }

    /**
     * Tells whether the hub carries an action out instead of this server.
     * @param managed The rank the hub gives the actor.
     * @param target The player it is about.
     * @param action What to do.
     * @return Whether the hub knows both of them and has such an action.
     */

    private static boolean isManaged(Roles managed, Session target, Action action) {
        // Without an account there is nothing the hub could mute.
        boolean known = target.getAccountId() > 0 || !isMute(action);

        return HubController.requiresAudit() && managed.rank() >= Roles.MODERATOR.rank() && action.ordinal() <= Action.NETWORK.ordinal() && known;
    }

    /**
     * Carries an action out on this server.
     * @param actor The player who decides.
     * @param target The player it is about.
     * @param action What to do.
     * @param minutes For how long, 0 for good.
     * @param team The team to move it to, for TEAM.
     * @param reason The reason shown to the player.
     * @return Whether it was done and logged.
     */

    private static boolean apply(Session actor, Session target, Action action, int minutes, int team, String reason) {
        Party room = actor.getParty();
        Roles role = RoleController.getRole(actor);

        // Longer sanctions take a higher role.
        if (!AdminPowers.isDurationAllowed(role, action, minutes)) return false;

        // Room creation never turns a game mute into a server sanction.
        boolean ownMute = room != null && room.getCreator().is(actor) && isMute(action);
        boolean roomOnly = ownMute || role.rank() < Roles.MODERATOR.rank();
        String label = getLabel(action, team);
        AuditEntry audit = AuditLog.createEntry(actor, roomOnly ? room.getCode() + "/" + label : label, SubjectKeys.ofPlayer(target),
                roomOnly ? 0 : minutes, reason);

        // Teams only exist in a room, whoever moves the player.
        if (action == Action.TEAM) return moveTeam(actor, target, team, audit);
        // A host decides for its own room only.
        if (roomOnly) return applyToRoom(actor, target, action, audit);

        return applyToServer(actor, target, action, audit);
    }

    /**
     * Asks a player's game to change its team.
     * @param actor The player who decides.
     * @param target The player it is about.
     * @param team The team.
     * @param audit The decision.
     * @return Whether it was logged and sent.
     */

    private static boolean moveTeam(Session actor, Session target, int team, AuditEntry audit) {
        // Nothing happens without a trace.
        if (!ServerModeration.local.log(audit)) return false;

        OutgoingPacket packet = new OutgoingPacket(Packets.GAME_ADMIN.ordinal(), Command.TEAM.ordinal());

        packet.writeString(actor.getParty().getCode());
        packet.writeUnsignedByte(team);
        target.send(packet);

        SanctionController.sendNotice(target, Action.TEAM, actor.getName(), audit.reason(), 0, true);
        return true;
    }

    /**
     * Kicks or mutes a player for the length of the game.
     * @param actor The player who decides.
     * @param target The player it is about.
     * @param action KICK, CHAT or VOICE.
     * @param audit The decision.
     * @return Whether it was logged and done.
     */

    private static boolean applyToRoom(Session actor, Session target, Action action, AuditEntry audit) {
        // Nothing happens without a trace.
        if (!ServerModeration.local.log(audit)) return false;

        Party room = actor.getParty();

        SanctionController.sendNotice(target, action, actor.getName(), audit.reason(), ModerationConstants.FOREVER, true);

        // A mute stays with the room, even for a player who returns.
        if (action == Action.KICK) MembershipController.eject(target, room.getConduct().getKickReason(actor, target));
        else room.getSanctions().mute(target, action == Action.VOICE);

        return true;
    }

    /**
     * Carries an action out for the whole server.
     * @param actor The player who decides.
     * @param target The player it is about.
     * @param action What to do.
     * @param audit The decision.
     * @return Whether it was saved and done.
     */

    private static boolean applyToServer(Session actor, Session target, Action action, AuditEntry audit) {
        return switch (action) {
            case GRANT, REVOKE -> {
                boolean saved = ServerModeration.local.getRules().grant(audit, target.getPlayerKey(), action == Action.GRANT);

                // Everybody's menu shows the new rank.
                if (saved) RoleController.sendRoster(RoleController.getMembers(actor));

                yield saved;
            }
            case KICK -> {
                boolean logged = ServerModeration.local.log(audit);

                // Nothing happens without a trace.
                if (logged) kick(actor, target, audit.reason());

                yield logged;
            }
            default -> {
                boolean saved = ServerModeration.local.getRules().add(audit, action, target);

                // The new rule applies to everybody online.
                if (saved) refreshMembers();

                yield saved;
            }
        };
    }

    /**
     * Closes a player's connection to the server.
     * @param actor The player who decides.
     * @param target The player it is about.
     * @param reason The reason shown to the player.
     */

    public static void kick(Session actor, Session target, String reason) {
        SanctionController.sendKick(target, actor.getName(), reason);
        MembershipController.leave(target);
        target.close();
    }

    /**
     * Applies changed rules to everybody online or able to resume.
     */

    public static void refreshMembers() {
        synchronized (PartyController.class) {
            for (Session member : SessionController.getSessions()) {
                // No rule bans this one.
                if (member.getAccess().refresh()) continue;

                // It is banned now.
                MembershipController.leave(member);
                member.close();
            }
        }
    }

    /**
     * Answers a request from the menu.
     * @param actor The player who made it.
     * @param accepted Whether it was carried out.
     */

    public static void sendReceipt(Session actor, boolean accepted) {
        OutgoingPacket receipt = new OutgoingPacket(Packets.GAME_ADMIN.ordinal(), Command.PLAYER.ordinal());

        receipt.writeUnsignedByte(accepted ? 1 : 0);
        actor.send(receipt);
    }

    /**
     * @param action An action.
     * @return Whether it only quiets the player.
     */

    private static boolean isMute(Action action) {
        return action == Action.CHAT || action == Action.VOICE;
    }

    /**
     * @param action An action.
     * @param team The team, for TEAM.
     * @return What the audit log calls it.
     */

    private static String getLabel(Action action, int team) {
        return switch (action) {
            case RENAME -> "RENAME";
            case TEAM -> "TEAM_" + team;
            case IP -> "BAN_IP";
            default -> GameOperation.values()[action.ordinal()].name();
        };
    }
}
