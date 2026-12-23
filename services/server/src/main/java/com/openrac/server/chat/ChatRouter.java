package com.openrac.server.chat;

import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.net.packets.out.ChatPacket;
import com.openrac.net.packets.out.ErrorPacket;
import com.openrac.net.packets.out.PartyPacket;
import com.openrac.server.Session;
import com.openrac.server.SessionRegistry;
import com.openrac.server.party.AdmissionPolicy;
import com.openrac.server.moderation.AdminService;
import com.openrac.server.moderation.ModerationStore;
import com.openrac.server.moderation.Reports;
import com.openrac.server.party.Party;
import com.openrac.server.party.PartyController;
import com.openrac.utils.logger.Log;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Routes only to the current audience. No client-supplied identity, system
 * message or team number enters this interface. Only recipients with report support keep a bounded receipt.
 */

public final class ChatRouter {
    public static final int LOBBY = 0;
    public static final int PARTY = 1;
    public static final int TEAM = 2;

    /**
     * Not instantiable.
     */

    private ChatRouter() {
    }

    /**
     * @param sender Session on this connection.
     * @param card Validated client declaration. The first one opts into the lobby after login.
     */

    public static void card(Session sender, PlayerCard card) {
        synchronized (PartyController.class) {
            Party party = sender.getParty();
            /* A switch to a disallowed input must not leave an old card authorizing play. */
            if (party != null && !party.matches(card)) {
                sender.send(new ErrorPacket(sender.filters() ? Opcodes.Error.FILTERED : Opcodes.Error.PARTY_NOT_FOUND));
                sender.send(new PartyPacket(Opcodes.Party.KICKED));
                PartyController.leave(sender);
                party = null;
            }
            // A city has no party, so the controller lock guards it.
            synchronized (party == null ? PartyController.class : party) {
                // An unchanged card needs no new broadcast.
                if (card.equals(sender.card())) return;

                boolean first = sender.card() == null;
                sender.setCard(card);
                // A first card in a city opts into the lobby.
                if (first && party == null) {
                    LobbyRooms.enter(sender);
                    return;
                }
                // A first card in a party refreshes the roster.
                if (first) {
                    party.publishRoster();
                    return;
                }

                OutgoingPacket update = new OutgoingPacket(Packets.CARD.ordinal());
                update.writeInt(sender.getId());
                PlayerCard.publish(update, card);
                // A city audience is the lobby room.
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
        // Without any card there is no one to tell.
        if (members.stream().noneMatch(member -> member.card() != null)) return;

        if (party == null && members.size() > 32) {
            List<Session> modern = members.stream().filter(m -> m.social.rooms(m)).toList();
            publish(modern, snapshot(null, members));
            AdminService.roster(members, modern);
            for (Session member : members) if (!member.social.rooms(member)) legacyWindow(members, member, member);
            return;
        }
        publish(members, snapshot(party, members));
        AdminService.roster(members);
    }

    private static void legacyWindow(List<Session> members, Session viewer, Session sender) {
        List<Session> window = new ArrayList<>(members.subList(0, 30));
        if (!window.contains(viewer)) window.add(viewer);
        if (!window.contains(sender)) window.add(sender);
        for (int i = 30; window.size() < 32; i++) if (!window.contains(members.get(i))) window.add(members.get(i));
        viewer.send(snapshot(null, window));
        AdminService.roster(window, List.of(viewer));
    }

    private static OutgoingPacket snapshot(Party party, List<Session> members) {
        OutgoingPacket packet = new OutgoingPacket(Packets.ROSTER.ordinal());
        // A city has no host.
        packet.writeInt(party == null ? 0 : party.getHost().getId());
        packet.writeUnsignedByte(members.size());
        for (Session member : members) {
            packet.append(member.serialize());
            packet.writeLong(member.getAccountId());
            // A city member has no party slot.
            packet.writeUnsignedByte(party == null ? 255 : party.getSlot(member));
            PlayerCard.publish(packet, member.card());
        }
        // A city has no seats.
        List<Party.Seat> seats = party == null ? List.of() : party.seats();
        packet.writeUnsignedByte(seats.size());
        for (Party.Seat seat : seats) {
            packet.writeInt(seat.session());
            packet.writeUnsignedByte(seat.local());
            packet.writeUnsignedByte(seat.slot());
            packet.writeUnsignedByte(seat.team());
        }
        return packet;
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
            // Lobby chat needs a city and the other channels need a party.
            if (channel == LOBBY && party != null || channel != LOBBY && party == null) {
                // Only legacy chat gets an error reply.
                if (id == 0) sender.send(new ErrorPacket(Opcodes.Error.NOT_IN_PARTY));
                else drop(sender, channel);
                return;
            }

            // A city has no party, so the controller lock guards it.
            synchronized (party == null ? PartyController.class : party) {
                // A city audience is the lobby room.
                List<Session> members = party == null ? LobbyRooms.members(sender) : party.getMembers();
                // Team chat needs the sender team.
                int team = channel == TEAM ? party.team(sender) : -1;
                // Absent, away or teamless senders reach nobody.
                if (!members.contains(sender) || sender.isAway() || channel == TEAM && team < 0) {
                    drop(sender, channel);
                    return;
                }

                // One moderation decision covers legacy, quick and extended chat.
                if (muted(sender, format)) {
                    sender.getStats().reject(sender, "CHAT", "MUTED");
                    return;
                }

                sender.metrics.chat.increment();
                OutgoingPacket packet = new OutgoingPacket(Packets.CHAT2.ordinal());
                packet.writeInt(sender.getId());
                packet.writeUnsignedByte(channel);
                packet.writeUnsignedByte(format);
                packet.writeInt(id);
                packet.writeBytes(body);
                Admin.Evidence proof = Reports.record(packet.toByteArray(), System.currentTimeMillis());
                if (party == null) LobbyRooms.remember(sender, format, id, body, proof);
                for (Session member : members) {
                    if (Social.blocked(sender, member)) continue;
                    if (party == null && members.size() > 32 && !member.social.rooms(member) && members.indexOf(sender) >= 30)
                        legacyWindow(members, member, sender);
                    // Team chat only reaches the sender team.
                    if (channel == TEAM && party.team(member) != team) continue;
                    // Card holders get the new packet.
                    if (member.card() != null) {
                        Reports.forward(member, sender.getId(), id, proof);
                        member.send(packet);
                    }
                    // Legacy clients only get party text.
                    else if (channel == PARTY && format == 0) member.send(new ChatPacket(sender.getId(), text));
                }
            }
        }
    }

    private static boolean muted(Session sender, int format) {
        return sender.chatMuted() || format == 0 && ModerationStore.local.quickOnly(sender.getPlayerKey());
    }

    /** Only the endpoints receive a whisper. The echo identifies the addressed peer. */
    public static void whisper(Session sender, int target, int message, String text) {
        synchronized (PartyController.class) {
            Session peer = SessionRegistry.get(target);
            if (peer == null || peer == sender || peer.isAway() || !peer.social.rooms(peer) || !peer.getChannel().isActive()
                    || sender.isAway() || sender.card() == null || peer.card() == null || muted(sender, 0) || Social.blocked(sender, peer)
                    || !AdmissionPolicy.admitted(sender) || !AdmissionPolicy.admitted(peer)) {
                OutgoingPacket gone = new OutgoingPacket(Packets.WHISPER.ordinal(), 0);
                gone.writeInt(target);
                sender.send(gone);
                return;
            }
            sender.metrics.chat.increment();
            OutgoingPacket line = new OutgoingPacket(Packets.WHISPER.ordinal(), 1);
            line.append(sender.serialize());
            line.writeLong(sender.getAccountId());
            line.writeInt(target);
            line.writeInt(message);
            line.writeBytes(text.getBytes(StandardCharsets.UTF_8));
            Reports.forward(peer, sender.getId(), message, Reports.record(line.toByteArray(), System.currentTimeMillis()));
            peer.send(line);
            sender.send(line);
        }
    }

    /**
     * Sends a packet to every chat-enabled member of an audience.
     * @param audience The members to consider.
     * @param packet The packet to send.
     */

    private static void publish(List<Session> audience, OutgoingPacket packet) {
        for (Session member : audience) if (member.card() != null) member.send(packet);
    }

    /**
     * Logs a chat message that reached no audience.
     * @param sender Session whose message was dropped.
     * @param channel Channel the message was sent on.
     */

    private static void drop(Session sender, int channel) {
        sender.getStats().reject(sender, "CHAT", "AUDIENCE");
        Log.debug("Chat drop session=" + sender.getId() + " channel=" + channel + " reason=audience");
    }
}
