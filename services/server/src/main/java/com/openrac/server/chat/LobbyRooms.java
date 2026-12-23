package com.openrac.server.chat;

import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.server.Session;
import com.openrac.server.SessionRegistry;
import com.openrac.server.moderation.Reports;
import com.openrac.server.net.Connection;
import com.openrac.server.net.VoiceRouter;
import com.openrac.server.net.packets.model.IncomingPacket;
import com.openrac.server.party.AdmissionPolicy;
import com.openrac.server.party.PartyController;
import com.openrac.system.Environment;

import java.nio.BufferUnderflowException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** One audience at a time. The party controller serializes every membership change. */
public final class LobbyRooms extends IncomingPacket {
    private static final String defaults = "Cities,Siege,CTF,Deathmatch,New players,Clans,Trading,English,Deutsch,Español,Français,Italiano,Polski,Late night";
    private static final List<Room> rooms = configure(Environment.getString("LOBBY_ROOMS", defaults));
    private static final Map<Session, Room> memberships = new HashMap<>();
    private static final Map<String, Integer> recent = new LinkedHashMap<>();
    private static long nextDelta;

    /** History contains no session references, private cards or connection state. */
    private record Line(int sender, long account, String key, Set<Long> blocks, int message, OutgoingPacket frame, Admin.Evidence proof) {}

    /** A stable index is used for the lifetime of the server. */
    private static final class Room {
        final int id;
        final String name;
        final VoiceRouter voice = new VoiceRouter();
        final List<Session> members = new ArrayList<>();
        final ArrayDeque<Line> lines = new ArrayDeque<>();
        int announced;

        Room(int id, String name) {
            this.id = id;
            this.name = name;
        }

        void expire(long now) {
            while (!lines.isEmpty() && now - lines.getFirst().proof.time() >= 120_000) lines.removeFirst();
        }

        void publish() {
            ChatRouter.roster(null, members);
            voice.lobby(members);
        }

        void replay(Session viewer) {
            expire(System.currentTimeMillis());
            for (Line line : lines) {
                Session sender = SessionRegistry.get(line.sender);
                if (sender != null && Social.blocked(sender, viewer) || Social.blocked(line.key, viewer.getContactKey())
                        || viewer.social.blocks().contains(line.account) || viewer.social.blocks().contains(-(long)line.sender)
                        || line.blocks.contains(viewer.getAccountId()) || line.blocks.contains(-(long)viewer.getId())) continue;
                Reports.forward(viewer, line.sender, line.message, line.proof);
                viewer.send(line.frame);
            }
        }
    }

    /** Room switches and clock probes have separate limits. */
    public LobbyRooms() {
        super(true, Connection::getRoomLimit);
    }

    private static List<Room> configure(String names) {
        List<Room> list = new ArrayList<>();
        for (String raw : names.split(",")) {
            String name = raw.strip();
            if (name.isEmpty() || name.getBytes(StandardCharsets.UTF_8).length > 48 || name.codePoints().anyMatch(Character::isISOControl)
                    || list.stream().anyMatch(room -> room.name.equalsIgnoreCase(name))) continue;
            list.add(new Room(list.size(), name));
            if (list.size() == 32) break;
        }
        if (list.isEmpty()) list.add(new Room(0, "Cities"));
        return list;
    }

    private static OutgoingPacket packet(int op) {
        return new OutgoingPacket(Packets.ROOMS.ordinal(), op);
    }

    /** @return Members under the controller lock, empty outside the lobby. */
    public static List<Session> members(Session session) {
        Room room = memberships.get(session);
        return room == null ? List.of() : room.members;
    }

    private static void list(Session session, Room selected) {
        OutgoingPacket reply = packet(0);
        reply.writeUnsignedByte(selected.id);
        reply.writeUnsignedByte(rooms.size());
        for (Room room : rooms) {
            reply.writeString(room.name);
            reply.writeUnsignedByte(room.members.size());
        }
        session.send(reply);
    }

    /** Coalesce count changes and retire old lines even in quiet rooms. */
    public static void sweep(long now) {
        if (now < nextDelta && !memberships.isEmpty()) return;
        nextDelta = memberships.isEmpty() ? 0 : now + 1000;
        long wall = System.currentTimeMillis();
        OutgoingPacket changes = packet(1);
        for (Room room : rooms) {
            room.expire(wall);
            if (room.announced == room.members.size()) continue;
            room.announced = room.members.size();
            changes.writeUnsignedByte(room.id);
            changes.writeUnsignedByte(room.announced);
        }
        if (changes.size() > 2)
            for (Session member : memberships.keySet()) if (member.social.rooms(member)) member.send(changes);
    }

    /** Admit after login, or restore the preferred room after leaving a game. */
    public static void enter(Session session) {
        if (session.card() == null || session.getParty() != null || !session.getChannel().isActive()
                || memberships.containsKey(session) || !AdmissionPolicy.admitted(session)) return;
        int index = session.social.rooms(session) ? recent.getOrDefault(session.getContactKey(), session.social.last) : 0;
        Room room = rooms.get(index);
        // Older clients cannot select or identify a different public audience.
        if (!session.social.rooms(session) && room.members.size() >= 64) {
            session.close();
            return;
        }
        if (room.members.size() >= 64) room = rooms.stream().filter(r -> r.members.size() < 64).findFirst().orElse(null);
        if (room == null && rooms.size() < 32) {
            room = new Room(rooms.size(), "Lobby " + (rooms.size() + 1));
            rooms.add(room);
            for (Session member : memberships.keySet()) if (member.social.rooms(member)) list(member, memberships.get(member));
        }
        if (room == null) {
            session.close();
            return;
        }
        join(session, room);
    }

    private static void join(Session session, Room room) {
        room.members.add(session);
        memberships.put(session, room);
        if (session.social.rooms(session)) {
            session.social.last = room.id;
            if (!session.getContactKey().isEmpty()) {
                recent.put(session.getContactKey(), room.id);
                if (recent.size() > 4096) recent.remove(recent.keySet().iterator().next());
            }
            session.social.voice = room.voice;
            list(session, room);
        }
        room.publish();
        if (session.social.rooms(session)) room.replay(session);
    }

    /** Remove the old voice and chat audience before admitting the next. */
    public static void leave(Session session) {
        Room room = memberships.remove(session);
        if (room == null) return;
        session.social.voice = null;
        room.members.remove(session);
        if (memberships.isEmpty()) nextDelta = 0;
        room.publish();
    }

    /** Keep at most twenty public lines in memory. */
    static void remember(Session sender, int format, int message, byte[] body, Admin.Evidence proof) {
        Room room = memberships.get(sender);
        OutgoingPacket frame = packet(2);
        frame.writeUnsignedByte(room.id);
        frame.append(sender.serialize());
        frame.writeLong(sender.getAccountId());
        frame.writeInt(message);
        frame.writeUnsignedByte(format);
        frame.writeBytes(body);
        if (room.lines.size() == 20) room.lines.removeFirst();
        room.lines.addLast(new Line(sender.getId(), sender.getAccountId(), sender.getContactKey(), sender.social.blocks(), message, frame, proof));
    }

    /** Only the current game host can echo a member's outstanding clock sample. */
    public static void probe(Session sender, int id, long mark) {
        if (sender.getParty() == null || mark <= 0 || sender.isAway()) return;
        Session host = sender.getParty().getHost();
        Session target;
        if (id == 0) {
            if (host == sender || host.isAway() || !host.social.rooms(host) || !sender.social.probes.take()) return;
            sender.social.echo = mark;
            sender.social.host = host.getId();
            target = host;
        } else {
            target = SessionRegistry.get(id);
            if (host != sender || target == null || target.isAway() || target.getParty() != sender.getParty()
                    || target.social.host != sender.getId() || target.social.echo != mark) return;
            target.social.echo = 0;
        }
        OutgoingPacket reply = packet(id == 0 ? 4 : 5);
        reply.writeInt(sender.getId());
        reply.writeLong(mark);
        target.send(reply);
    }

    /** A rejected switch leaves the old membership intact. */
    @Override
    public void handle(Connection connection, InputBuffer in) {
        Session session = connection.getSession();
        synchronized (PartyController.class) {
            if (!session.social.rooms(session) || !session.canChat()) throw new BufferUnderflowException();
            int op = in.readUnsignedByte();
            if (op == 2 && in.size() == 8 || op == 3 && in.size() == 12) {
                int id = op == 3 ? in.readInt() : 0;
                if (op == 3 && id <= 0) throw new BufferUnderflowException();
                probe(session, id, in.readLong());
                return;
            }
            if (op == 1) {
                session.social.replace(in);
                return;
            }
            if (op != 0 || in.size() != 1) throw new BufferUnderflowException();
            int id = in.readUnsignedByte();
            Room current = memberships.get(session);
            if (current == null || id >= rooms.size() || !session.social.changes.take()
                    || !AdmissionPolicy.admitted(session) || rooms.get(id).members.size() >= 64) session.send(packet(3));
            else if (current.id == id) list(session, current);
            else {
                leave(session);
                join(session, rooms.get(id));
            }
        }
    }
}
