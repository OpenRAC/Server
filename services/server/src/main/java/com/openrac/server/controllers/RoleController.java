package com.openrac.server.controllers;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.moderation.Roles;
import com.openrac.common.net.packets.out.PartyPacket;
import com.openrac.server.game.moderation.AdminPowers;
import com.openrac.server.game.moderation.LegacyPowers;
import com.openrac.server.game.moderation.ReportSharing;
import com.openrac.server.game.moderation.ServerModeration;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.ModerationConstants;

import java.util.ArrayList;
import java.util.List;

/**
 * Who ranks above whom, and the rosters that tell each player what it may do to the others. Rights
 * in a roster are hints: every request is checked again.
 */

public final class RoleController {
    private RoleController() {}

    /**
     * Sends each player the roles and rights of everybody around it.
     * @param members The players of a party or a lobby room.
     */

    public static void sendRoster(List<Session> members) {
        sendRoster(members, members);
    }

    /**
     * Sends some players the roles and rights of others. A roster never carries private enforcement
     * identifiers.
     * @param members The players it lists.
     * @param viewers Who gets it.
     */

    public static void sendRoster(List<Session> members, List<Session> viewers) {
        for (Session viewer : viewers) {
            // Older clients, and those that sent no card yet, show no roster.
            if (!viewer.hasFilters() || viewer.getCard() == null || viewer.isAway()) continue;

            List<Session> visible = getVisible(members, viewer);

            // The game's own admin menu reads more than the older one.
            if (viewer.hasAdminProtocol()) sendAdminRoster(viewer, visible);
            else sendLegacyRoster(viewer, visible);
        }
    }

    /**
     * Sends the roster the game's admin menu reads.
     * @param viewer Who gets it.
     * @param members The players it lists.
     */

    private static void sendAdminRoster(Session viewer, List<Session> members) {
        // The game has no room for more.
        if (members.size() > ModerationConstants.MAX_ROSTER) return;

        PartyPacket packet = new PartyPacket(Opcodes.Party.ROLES);

        packet.writeUnsignedByte(members.size());

        for (Session member : members) {
            packet.writeInt(member.getId());
            packet.writeShort((short) AdminPowers.toMask(AdminPowers.find(viewer, member)));
            packet.writeString(member.getContactKey());
            packet.writeUnsignedByte(getRole(member).wire(viewer.getClient().getExtensions()));
        }

        Party room = viewer.getParty();

        packet.writeString(ReportSharing.getRecipientName());
        packet.writeUnsignedByte(room != null && room.getCreator().is(viewer) ? 1 : 0);
        viewer.send(packet);
    }

    /**
     * Sends the roster older clients read.
     * @param viewer Who gets it.
     * @param members The players it lists.
     */

    private static void sendLegacyRoster(Session viewer, List<Session> members) {
        PartyPacket packet = new PartyPacket(Opcodes.Party.ROLES);

        packet.writeUnsignedByte(members.size());

        for (Session member : members) {
            packet.writeInt(member.getId());
            packet.writeShort((short) LegacyPowers.toMask(viewer, member));
            packet.writeString(member.getContactKey());
        }

        viewer.send(packet);
    }

    /**
     * Shortens a list for a client that reads at most thirty-two entries, its own among them.
     * @param members The players of a room.
     * @param viewer Who gets the roster.
     * @return The players it is told about.
     */

    private static List<Session> getVisible(List<Session> members, Session viewer) {
        // Clients with larger rooms take the whole list.
        if (members.size() <= ModerationConstants.LEGACY_ROSTER || viewer.hasAdminProtocol() && viewer.getClient().hasRooms()) return members;

        List<Session> window = members.subList(0, ModerationConstants.LEGACY_ROSTER);

        // A client looks for itself in the list.
        if (window.contains(viewer)) return window;

        List<Session> visible = new ArrayList<>(window);

        visible.set(ModerationConstants.LEGACY_ROSTER - 1, viewer);

        return visible;
    }

    /**
     * Finds a player somebody can see.
     * @param viewer The player who looks.
     * @param id The session it names.
     * @return The player, or null when it is not in the same room.
     */

    public static Session findMember(Session viewer, int id) {
        return getMembers(viewer).stream().filter(member -> member.getId() == id).findFirst().orElse(null);
    }

    /**
     * @param viewer A player.
     * @return Everybody in its party, or in its lobby room outside of one.
     */

    public static List<Session> getMembers(Session viewer) {
        return viewer.getParty() == null ? LobbyController.getMembers(viewer) : viewer.getParty().getMembers();
    }

    /**
     * Works out a player's rank from its grants and its place in the room.
     * @param session The player.
     * @return The rank that counts in the game.
     */

    public static Roles getRole(Session session) {
        Party party = session.getParty();
        Roles managed = RegionController.getPolicy().role(session.getAccountId());
        Roles granted = ServerModeration.local.getRules().getRole(session.getPlayerKey(), managed);

        return Roles.resolve(granted, party != null && party.getCreator().is(session), party != null && party.isHost(session));
    }

    /**
     * Works out the rank that protects a player: staff of the website are protected in the game too.
     * @param target The player.
     * @return The stronger of its two ranks.
     */

    public static Roles getProtectedRole(Session target) {
        return getRole(target).strongest(RegionController.getPolicy().protection(target.getAccountId()));
    }
}
