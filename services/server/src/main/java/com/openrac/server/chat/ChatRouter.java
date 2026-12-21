package com.openrac.server.chat;

import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.net.packets.out.ChatPacket;
import com.openrac.net.packets.out.ErrorPacket;
import com.openrac.server.Session;
import com.openrac.server.party.Party;
import com.openrac.server.party.PartyController;
import com.openrac.utils.logger.Log;

import java.util.List;

/**
 * Routes only to the current audience. No client-supplied identity, private target, system
 * message or team number enters this interface. No text is retained after delivery.
 */

public final class ChatRouter {
    public static final int LOBBY = 0;
    public static final int PARTY = 1;
    public static final int TEAM = 2;

    private ChatRouter() {
    }

    /**
     * @param sender Session on this connection.
     * @param card Validated client declaration. The first one opts into the lobby after login.
     */

    public static void card(Session sender, PlayerCard card) {
        synchronized (PartyController.class) {
            Party party = sender.getParty();
            synchronized (party == null ? PartyController.class : party) {
                if (card.equals(sender.card())) return;

                boolean first = sender.card() == null;
                sender.setCard(card);
                if (first && party == null) {
                    LobbyRooms.enter(sender);
                    return;
                }
                if (first) {
                    party.publishRoster();
                    return;
                }

                OutgoingPacket update = new OutgoingPacket(Packets.CARD.ordinal());
                update.writeInt(sender.getId());
                PlayerCard.publish(update, card);
                publish(party == null ? LobbyRooms.members(sender) : party.getMembers(), update);
            }
        }
    }

    /**
     * Writes one coherent snapshot while holding the room or party lock. Clients derive join,
     * leave and host events by comparing snapshots, outside the user text channel.
     * @param party Current party, null in a city.
     * @param members The audience, in roster order.
     */

    public static void roster(Party party, List<Session> members) {
        if (members.stream().noneMatch(member -> member.card() != null)) return;

        OutgoingPacket packet = new OutgoingPacket(Packets.ROSTER.ordinal());
        packet.writeInt(party == null ? 0 : party.getHost().getId());
        packet.writeUnsignedByte(members.size());
        for (Session member : members) {
            packet.append(member.serialize());
            packet.writeLong(member.getAccountId());
            packet.writeUnsignedByte(party == null ? 255 : party.getSlot(member));
            PlayerCard.publish(packet, member.card());
        }
        List<Party.Seat> seats = party == null ? List.of() : party.seats();
        packet.writeUnsignedByte(seats.size());
        for (Party.Seat seat : seats) {
            packet.writeInt(seat.session());
            packet.writeUnsignedByte(seat.local());
            packet.writeUnsignedByte(seat.slot());
            packet.writeUnsignedByte(seat.team());
        }
        publish(members, packet);
    }

    private static void publish(List<Session> audience, OutgoingPacket packet) {
        for (Session member : audience) if (member.card() != null) member.send(packet);
    }

    /**
     * @param sender Session on this connection.
     * @param channel Lobby, party or team.
     * @param format Text or a localized quick message.
     * @param id Sender's message number, zero for legacy chat.
     * @param body Validated UTF-8 bytes or a single quick id.
     * @param text Decoded text for legacy recipients, null for quick chat.
     */

    public static void send(Session sender, int channel, int format, int id, byte[] body, String text) {
        synchronized (PartyController.class) {
            Party party = sender.getParty();
            if (channel == LOBBY && party != null || channel != LOBBY && party == null) {
                if (id == 0) sender.send(new ErrorPacket(Opcodes.Error.NOT_IN_PARTY));
                else drop(sender, channel);
                return;
            }

            synchronized (party == null ? PartyController.class : party) {
                List<Session> members = party == null ? LobbyRooms.members(sender) : party.getMembers();
                int team = channel == TEAM ? party.team(sender) : -1;
                if (!members.contains(sender) || sender.isAway() || channel == TEAM && team < 0) {
                    drop(sender, channel);
                    return;
                }

                OutgoingPacket packet = new OutgoingPacket(Packets.CHAT2.ordinal());
                packet.writeInt(sender.getId());
                packet.writeUnsignedByte(channel);
                packet.writeUnsignedByte(format);
                packet.writeInt(id);
                packet.writeBytes(body);
                for (Session member : members) {
                    if (channel == TEAM && party.team(member) != team) continue;
                    if (member.card() != null) member.send(packet);
                    else if (channel == PARTY && format == 0) member.send(new ChatPacket(sender.getId(), text));
                }
            }
        }
    }

    private static void drop(Session sender, int channel) {
        Log.debug("Chat drop session=" + sender.getId() + " channel=" + channel + " reason=audience");
    }
}
