package com.openrac.server.controllers;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.out.ErrorPacket;
import com.openrac.common.net.packets.out.PartyPacket;
import com.openrac.common.system.constants.RoomConstants;
import com.openrac.server.game.chat.PlayerCard;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.ChatConstants;

import java.util.ArrayList;
import java.util.List;

/**
 * Tells the players of a party or a public room who else is there, with their cards. A roster is
 * written whole while its audience cannot change: under the party's own lock, or under the
 * membership lock, the monitor of {@link PartyController}, for a room. Clients derive joins,
 * departures and host changes by comparing rosters.
 */

public class RosterController {
    /**
     * Stores a card and tells the audience what changed.
     * @param session The session that sent it.
     * @param party Its party, or null in a public room.
     * @param card The card.
     */

    private static void update(Session session, Party party, PlayerCard card) {
        // An unchanged card needs no new broadcast.
        if (card.equals(session.getCard())) return;

        boolean first = session.getCard() == null;

        session.setCard(card);

        // Without a card the player was in no roster yet.
        if (first) {
            // The lobby is for players outside a party.
            if (party == null) LobbyController.enter(session);
            else party.publishRoster();

            return;
        }

        OutgoingPacket packet = new OutgoingPacket(Packets.CARD.ordinal());

        packet.writeInt(session.getId());
        PlayerCard.publish(packet, card);
        send(party == null ? LobbyController.getMembers(session) : party.getMembers(), packet);
    }

    /**
     * Sends the roster to everybody in it.
     * @param party The party, or null for a public room.
     * @param members The audience, in roster order.
     */

    public static void publish(Party party, List<Session> members) {
        // Without any card there is no one to tell.
        if (members.stream().noneMatch(member -> member.getCard() != null)) return;

        // Older clients draw a short lobby, whatever the room holds.
        if (party == null && members.size() > ChatConstants.LEGACY_ROSTER) {
            publishCrowd(members);
            return;
        }

        send(members, serialize(party, members));
        RoleController.sendRoster(members);
    }

    /**
     * Sends a crowded public room: whole to clients that can draw it, in part to the others.
     * @param members The room's members.
     */

    private static void publishCrowd(List<Session> members) {
        List<Session> modern = members.stream().filter(member -> member.getClient().hasRooms()).toList();

        send(modern, serialize(null, members));
        RoleController.sendRoster(members, modern);

        for (Session member : members) if (!member.getClient().hasRooms()) sendExcerpt(members, member, member);
    }

    /**
     * Shows an older client the part of a crowded room it can draw: the first members, itself and
     * whoever speaks to it.
     * @param members The room's members.
     * @param viewer The older client.
     * @param sender The member it has to see.
     */

    static void sendExcerpt(List<Session> members, Session viewer, Session sender) {
        List<Session> excerpt = new ArrayList<>(members.subList(0, ChatConstants.LEGACY_FIXED_ROWS));

        // It looks for its own row.
        if (!excerpt.contains(viewer)) excerpt.add(viewer);
        // A line from an unknown player would have no name.
        if (!excerpt.contains(sender)) excerpt.add(sender);

        // The next members fill what is left.
        for (int i = ChatConstants.LEGACY_FIXED_ROWS; excerpt.size() < ChatConstants.LEGACY_ROSTER; i++)
            // The two chosen ones may be among them.
            if (!excerpt.contains(members.get(i))) excerpt.add(members.get(i));

        viewer.send(serialize(null, excerpt));
        RoleController.sendRoster(excerpt, List.of(viewer));
    }

    /**
     * Sends a packet to every member of an audience that shows cards.
     * @param audience The members to consider.
     * @param packet The packet to send.
     */

    private static void send(List<Session> audience, OutgoingPacket packet) {
        for (Session member : audience) if (member.getCard() != null) member.send(packet);
    }

    /**
     * Takes a player's card. Its first one brings it into the public rooms after login.
     * @param session The session that sent it.
     * @param card The card, already checked.
     */

    public static void setCard(Session session, PlayerCard card) {
        synchronized (PartyController.class) {
            Party party = session.getParty();

            // An old card must not keep authorizing play after a disallowed switch.
            if (party != null && !party.getSettings().allows(card)) {
                session.send(new ErrorPacket(session.hasFilters() ? Opcodes.Error.FILTERED : Opcodes.Error.PARTY_NOT_FOUND));
                session.send(new PartyPacket(Opcodes.Party.KICKED));
                MembershipController.leave(session);
                party = null;
            }

            // Public rooms have no lock, so the membership lock guards them.
            synchronized (party == null ? PartyController.class : party) {
                update(session, party, card);
            }
        }
    }

    /**
     * Writes a roster.
     * @param party The party, or null for a public room.
     * @param members The members to list.
     * @return The host's id, each member with its account, slot and card, then the seats.
     */

    private static OutgoingPacket serialize(Party party, List<Session> members) {
        OutgoingPacket packet = new OutgoingPacket(Packets.ROSTER.ordinal());
        List<Party.Seat> seats = party == null ? List.of() : party.getSeats();

        // A public room has no host.
        packet.writeInt(party == null ? 0 : party.getHost().getId());
        packet.writeUnsignedByte(members.size());

        for (Session member : members) {
            packet.append(member.serialize());
            packet.writeLong(member.getAccountId());
            packet.writeUnsignedByte(party == null ? RoomConstants.NO_SLOT : party.getSlot(member));
            PlayerCard.publish(packet, member.getCard());
        }

        packet.writeUnsignedByte(seats.size());

        for (Party.Seat seat : seats) {
            packet.writeInt(seat.session());
            packet.writeUnsignedByte(seat.local());
            packet.writeUnsignedByte(seat.slot());
            packet.writeUnsignedByte(seat.team());
        }

        return packet;
    }
}
