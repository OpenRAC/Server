package com.openrac.server.controllers;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.moderation.ReportEvidence;
import com.openrac.common.net.packets.values.ChatFormat;
import com.openrac.server.game.chat.LobbyLine;
import com.openrac.server.game.chat.LobbyRoom;
import com.openrac.server.game.party.AdmissionRules;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.ChatConstants;

import java.nio.BufferUnderflowException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Puts every player who is in no party into one public room. The rooms and who is in them are
 * guarded by the membership lock, the monitor of {@link PartyController}, so a player is always
 * either in a party or in a room; methods without a lock of their own are called with it held.
 */

public class LobbyController {
    private static final List<LobbyRoom> rooms = LobbyRoom.parse(ChatConstants.LOBBY_ROOMS);
    private static final Map<Session, LobbyRoom> memberships = new HashMap<>();
    private static final Map<String, Integer> preferred = new LinkedHashMap<>(); // Each player's last room, by contact key.
    private static long nextCounts; // When changed member counts go out next, 0 while nobody is here.

    /**
     * Puts a player into a room after its login, or back into its own after a game.
     * @param session The session.
     */

    public static void enter(Session session) {
        // It needs a card, and cannot be in a party or room.
        if (session.getCard() == null || session.getParty() != null || !session.getChannel().isActive() || memberships.containsKey(session)
                || !AdmissionRules.isAdmitted(session)) return;

        LobbyRoom room = findRoom(session);

        // With every room full there is no place to be.
        if (room == null) session.close();
        else join(session, room);
    }

    /**
     * Finds the room a player goes to: the one it was last in, else the first with a place.
     * @param session The session.
     * @return The room, or null when none has a place.
     */

    private static LobbyRoom findRoom(Session session) {
        // Older clients cannot select or identify a different public audience.
        if (!session.getClient().hasRooms()) return rooms.getFirst().isFull() ? null : rooms.getFirst();

        LobbyRoom own = rooms.get(preferred.getOrDefault(session.getContactKey(), session.getSocial().getLastRoom()));

        // Everybody goes back to where they were.
        if (!own.isFull()) return own;

        for (LobbyRoom room : rooms) if (!room.isFull()) return room;

        return addRoom();
    }

    /**
     * Opens another room once every other is full, and shows it to those who can change rooms.
     * @return The room, or null when there are as many as a list can hold.
     */

    private static LobbyRoom addRoom() {
        // The list of rooms has to fit one packet.
        if (rooms.size() >= ChatConstants.MAX_ROOMS) return null;

        LobbyRoom room = new LobbyRoom(rooms.size(), ChatConstants.EXTRA_ROOM + (rooms.size() + 1));

        rooms.add(room);

        for (Map.Entry<Session, LobbyRoom> entry : memberships.entrySet())
            // Everybody who sees named rooms sees the new one.
            if (entry.getKey().getClient().hasRooms()) sendList(entry.getKey(), entry.getValue());

        return room;
    }

    /**
     * Puts a player into a room, telling it first what was said there.
     * @param session The session.
     * @param room The room.
     */

    private static void join(Session session, LobbyRoom room) {
        boolean named = session.getClient().hasRooms();

        room.getMembers().add(session);
        memberships.put(session, room);

        // Older clients see one nameless lobby.
        if (named) {
            session.getSocial().setLastRoom(room.getId());
            remember(session.getContactKey(), room.getId());
            session.getSocial().setVoice(room.getVoice());
            sendList(session, room);
        }

        publish(room);

        // Nor could they place lines from before they came.
        if (named) replay(session, room);
    }

    /**
     * Keeps a player's room for its next visit.
     * @param contactKey The player's contact key, empty for one that cannot be known again.
     * @param room The room's number.
     */

    private static void remember(String contactKey, int room) {
        // Nothing tells the player from the next one.
        if (contactKey.isEmpty()) return;

        preferred.put(contactKey, room);

        // The longest known player makes room for the newest.
        if (preferred.size() > ChatConstants.MAX_PREFERRED_ROOMS) preferred.remove(preferred.keySet().iterator().next());
    }

    /**
     * Sends a newcomer the last lines, but for those of players either side has blocked.
     * @param viewer The session that came in.
     * @param room The room.
     */

    private static void replay(Session viewer, LobbyRoom room) {
        room.expire(System.currentTimeMillis());

        for (LobbyLine line : room.getLines()) {
            // Blocks hold for what was said before too.
            if (line.isHiddenFrom(viewer, SessionController.get(line.sender()))) continue;

            EvidenceController.deliver(viewer, line.sender(), line.message(), line.evidence());
            viewer.send(line.packet());
        }
    }

    /**
     * Takes a player out of its room, so that it hears neither voice nor chat there any more.
     * @param session The session.
     */

    public static void leave(Session session) {
        LobbyRoom room = memberships.remove(session);

        // Most who leave a party or the server were in no room.
        if (room == null) return;

        session.getSocial().setVoice(null);
        room.getMembers().remove(session);

        // The next player to come in is told the counts at once.
        if (memberships.isEmpty()) nextCounts = 0;

        publish(room);
    }

    /**
     * Moves a player to another room. A rejected request leaves it where it is.
     * @param session The session asking.
     * @param id The room's number.
     */

    public static void change(Session session, int id) {
        synchronized (PartyController.class) {
            requireRooms(session);

            LobbyRoom current = memberships.get(session);

            // Only a player in a room can change it, and not constantly.
            if (current == null || id >= rooms.size() || !session.getSocial().takeSwitch() || !AdmissionRules.isAdmitted(session) || rooms.get(id).isFull()) {
                session.send(create(Opcodes.RoomReply.REFUSED));
                return;
            }

            // Asking for its own room refreshes the list.
            if (current.getId() == id) {
                sendList(session, current);
                return;
            }

            leave(session);
            join(session, rooms.get(id));
        }
    }

    /**
     * Passes a member's clock sample on to its party's host.
     * @param session The session measuring.
     * @param mark The sample.
     */

    public static void sendProbe(Session session, long mark) {
        synchronized (PartyController.class) {
            requireRooms(session);

            // Only a member who is there can measure.
            if (session.getParty() == null || mark <= 0 || session.isAway()) return;

            Session host = session.getParty().getHost();

            // The host has to be somebody else who can answer.
            if (host == session || host.isAway() || !host.getClient().hasRooms() || !session.getSocial().takeProbe()) return;

            session.getSocial().startProbe(mark, host.getId());
            forwardProbe(host, Opcodes.RoomReply.PROBE, session, mark);
        }
    }

    /**
     * Passes a clock sample back to the member it came from. Only the current host can return one,
     * once.
     * @param session The host.
     * @param target The member's session id.
     * @param mark The sample.
     */

    public static void returnProbe(Session session, int target, long mark) {
        synchronized (PartyController.class) {
            requireRooms(session);

            // Only a host who is there has samples to return.
            if (session.getParty() == null || mark <= 0 || session.isAway() || !session.getParty().isHost(session)) return;

            Session member = SessionController.get(target);

            // The member may have gone, or changed parties, meanwhile.
            if (member == null || member.isAway() || member.getParty() != session.getParty()) return;

            // Anything but its own open sample is made up.
            if (member.getSocial().finishProbe(mark, session.getId())) forwardProbe(member, Opcodes.RoomReply.ECHO, session, mark);
        }
    }

    /**
     * Sends a clock sample to one end.
     * @param target The session it is for.
     * @param opcode Whether it is on its way there or back.
     * @param sender The session that sent it.
     * @param mark The sample.
     */

    private static void forwardProbe(Session target, Opcodes.RoomReply opcode, Session sender, long mark) {
        OutgoingPacket packet = create(opcode);

        packet.writeInt(sender.getId());
        packet.writeLong(mark);
        target.send(packet);
    }

    /**
     * Refuses a client that never negotiated named rooms, like any malformed packet.
     * @param session The session asking.
     */

    private static void requireRooms(Session session) {
        // The packet handler closes the connection on this.
        if (!session.getClient().hasRooms() || !session.canChat()) throw new BufferUnderflowException();
    }

    /**
     * Keeps a public line for those who come in later.
     * @param sender The session that said it.
     * @param format How its body is written.
     * @param message The sender's number for it.
     * @param body Its bytes.
     * @param evidence The receipt a reader can report it with.
     */

    static void addLine(Session sender, ChatFormat format, int message, byte[] body, ReportEvidence evidence) {
        LobbyRoom room = memberships.get(sender);
        OutgoingPacket packet = create(Opcodes.RoomReply.LINE);

        packet.writeUnsignedByte(room.getId());
        packet.append(sender.serialize());
        packet.writeLong(sender.getAccountId());
        packet.writeInt(message);
        packet.writeUnsignedByte(format.ordinal());
        packet.writeBytes(body);

        room.add(new LobbyLine(sender.getId(), sender.getAccountId(), sender.getContactKey(), sender.getSocial().getBlocks(), message, packet, evidence));
    }

    /**
     * Sends out the member counts that changed, at most once a second, and retires old lines even
     * in quiet rooms.
     * @param now The time, as Clock.now().
     */

    public static void sweep(long now) {
        // An empty lobby is swept at once, tidy for the next player.
        if (now < nextCounts && !memberships.isEmpty()) return;

        nextCounts = memberships.isEmpty() ? 0 : now + ChatConstants.ROOM_COUNTS_MILLIS;

        expireLines(System.currentTimeMillis());

        OutgoingPacket packet = create(Opcodes.RoomReply.COUNTS);
        boolean changed = false;

        for (LobbyRoom room : rooms) {
            // Only the rooms that changed are named.
            if (!room.announce()) continue;

            changed = true;
            packet.writeUnsignedByte(room.getId());
            packet.writeUnsignedByte(room.getMembers().size());
        }

        // Older clients know no rooms.
        if (changed) for (Session member : memberships.keySet()) if (member.getClient().hasRooms()) member.send(packet);
    }

    /**
     * Forgets what was said too long ago to repeat to newcomers.
     * @param now The wall clock time in milliseconds.
     */

    static void expireLines(long now) {
        for (LobbyRoom room : rooms) room.expire(now);
    }

    /**
     * Tells a room who is in it and who can speak.
     * @param room The room.
     */

    private static void publish(LobbyRoom room) {
        RosterController.publish(null, room.getMembers());
        room.getVoice().publishRoom(room.getMembers());
    }

    /**
     * Sends a player every room, and the one it is in.
     * @param session The session.
     * @param selected Its room.
     */

    private static void sendList(Session session, LobbyRoom selected) {
        OutgoingPacket reply = create(Opcodes.RoomReply.LIST);

        reply.writeUnsignedByte(selected.getId());
        reply.writeUnsignedByte(rooms.size());

        for (LobbyRoom room : rooms) {
            reply.writeString(room.getName());
            reply.writeUnsignedByte(room.getMembers().size());
        }

        session.send(reply);
    }

    /**
     * @param opcode What the server sends.
     * @return The packet, to be completed.
     */

    private static OutgoingPacket create(Opcodes.RoomReply opcode) {
        return new OutgoingPacket(Packets.ROOMS.ordinal(), opcode.ordinal());
    }

    /**
     * @param session A session.
     * @return The members of its public room, itself included, empty outside the lobby.
     */

    public static List<Session> getMembers(Session session) {
        LobbyRoom room = memberships.get(session);

        return room == null ? List.of() : room.getMembers();
    }

    /**
     * Replaces the players a session has blocked.
     * @param session The session asking.
     * @param blocks Accounts as positive numbers, guests' session ids as negative ones.
     */

    public static void setBlocks(Session session, Set<Long> blocks) {
        synchronized (PartyController.class) {
            requireRooms(session);
            session.getSocial().setBlocks(blocks);
        }
    }
}
