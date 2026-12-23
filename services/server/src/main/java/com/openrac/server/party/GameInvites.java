package com.openrac.server.party;

import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.server.Session;
import com.openrac.server.SessionRegistry;
import com.openrac.server.chat.Social;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.IncomingPacket;
import com.openrac.utils.Clock;

import java.nio.BufferUnderflowException;
import java.security.SecureRandom;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** One-use grants tied to the recipient, inviter and exact game instance. Access under PartyController. */
public final class GameInvites extends IncomingPacket {
    private static final String FAMILY = "rac3-60-1";
    private static final int LIFETIME = 60;
    private static final SecureRandom random = new SecureRandom();
    private static final Map<Long, Note> inbox = new HashMap<>();

    /** Only the password and visibility checks can be satisfied by an invitation. */
    private record Note(Session from, Session to, Party party, int revision, long until) {
        boolean valid(long now) {
            return now < until && from.getParty() == party && revision == party.revision && !Social.blocked(from, to);
        }
    }

    /** Directory and inbox operations share a control budget. */
    public GameInvites() {
        super(true, Connection::getPartyLimit);
    }

    private static boolean ready(Session session) {
        return session != null && (session.extensions() & NetworkConstants.EXT_INVITES) != 0
                && session.card() != null && !session.isAway() && session.getChannel().isActive() && session.canChat()
                && AdmissionPolicy.admitted(session);
    }

    static boolean validSource(Session from, Session viewer, Party party) {
        return ready(from) && from.getParty() == party && !Social.blocked(from, viewer) && !from.chatMuted();
    }

    private static OutgoingPacket packet(int op) {
        return new OutgoingPacket(Packets.INVITE.ordinal(), op);
    }

    private static void status(Session sender, int code) {
        OutgoingPacket reply = packet(2);
        reply.writeUnsignedByte(code);
        sender.send(reply);
    }

    private static void remove(Session viewer, long id) {
        OutgoingPacket reply = packet(1);
        reply.writeLong(id);
        viewer.send(reply);
    }

    static void expire(long now) {
        inbox.entrySet().removeIf(entry -> {
            Note note = entry.getValue();
            if (note.valid(now) && (note.to.isAway() || note.to.getChannel().isActive())) return false;
            remove(note.to, entry.getKey());
            return true;
        });
    }

    private static boolean joinable(Party party, Session viewer, int locals) {
        return party != null && FAMILY.equals(party.getFamily()) && !party.policy.hidden()
                && AdmissionPolicy.check(party, viewer, locals, false, false) == null;
    }

    private static void directory(Session viewer, int after, int locals) {
        List<Session> page = SessionRegistry.members().stream().filter(other -> other != viewer && other.getId() > after
                && ready(other) && !Social.blocked(viewer, other)).sorted(Comparator.comparingInt(Session::getId)).limit(65).toList();
        OutgoingPacket reply = packet(3);
        reply.writeUnsignedByte(page.size() > 64 ? 1 : 0);
        reply.writeUnsignedByte(Math.min(64, page.size()));
        for (Session peer : page.stream().limit(64).toList()) {
            reply.append(peer.serialize());
            reply.writeLong(peer.getAccountId());
            reply.writeString(peer.getContactKey());
            Party party = peer.getParty();
            reply.writeString(joinable(party, viewer, locals) ? party.getCode() : "");
        }
        viewer.send(reply);
    }

    private static void send(Session from, int id, long now) {
        Party party = from.getParty();
        Session to = SessionRegistry.get(id);
        if (party == null || !FAMILY.equals(party.getFamily()) || !ready(to) || from == to || from.chatMuted()
                || to.getParty() == party || Social.blocked(from, to) || !AdmissionPolicy.visible(party, to)
                || !from.social.invites.take() || inbox.size() >= 4096 || inbox.values().stream().filter(n -> n.to == to).count() >= 16
                || inbox.values().stream().anyMatch(n -> n.from == from && n.to == to && n.party == party)) {
            status(from, 1);
            return;
        }
        long key;
        do key = random.nextLong(); while (key == 0 || inbox.containsKey(key));
        inbox.put(key, new Note(from, to, party, party.revision, now + LIFETIME * 1000L));
        OutgoingPacket invite = packet(0);
        invite.writeLong(key);
        invite.writeUnsignedByte(LIFETIME);
        invite.append(from.serialize());
        invite.writeLong(from.getAccountId());
        invite.writeUnsignedByte(party.getPlayers());
        invite.writeUnsignedByte(party.getSize());
        party.appendAdvert(invite);
        to.send(invite);
        status(from, 0);
    }

    private static void respond(Session viewer, long id, int locals, long now) {
        Note note = inbox.get(id);
        if (note == null || note.to != viewer) {
            if (locals != 0) AdmissionPolicy.refuse(viewer, Opcodes.Error.PARTY_NOT_FOUND);
            return;
        }
        inbox.remove(id);
        remove(viewer, id);
        if (locals == 0) return;
        if (!note.valid(now) || !validSource(note.from, viewer, note.party)) AdmissionPolicy.refuse(viewer, Opcodes.Error.PARTY_NOT_FOUND);
        else PartyController.invited(viewer, note.from, locals);
    }

    private static int locals(InputBuffer in) {
        int value = in.readUnsignedByte();
        if (value < 1 || value > 2 || in.size() != 0) throw new BufferUnderflowException();
        return value;
    }

    /** A friend join only locates an open game. It never consumes or creates a grant. */
    @Override
    public void handle(Connection connection, InputBuffer in) {
        synchronized (PartyController.class) {
            receive(connection.getSession(), in, Clock.now());
        }
    }

    static void receive(Session viewer, InputBuffer in, long now) {
        if (!ready(viewer)) throw new BufferUnderflowException();
        int op = in.readUnsignedByte();
        if (op == 0 && in.size() == 4) send(viewer, in.readInt(), now);
        else if (op == 1 && in.size() == 9) respond(viewer, in.readLong(), locals(in), now);
        else if (op == 2 && in.size() == 8) respond(viewer, in.readLong(), 0, now);
        else if (op == 3 && in.size() == 5) {
            Session friend = SessionRegistry.get(in.readInt());
            int count = locals(in);
            if (!ready(friend) || friend.chatMuted() || Social.blocked(viewer, friend) || !joinable(friend.getParty(), viewer, count))
                AdmissionPolicy.refuse(viewer, Opcodes.Error.PARTY_NOT_FOUND);
            else PartyController.invited(viewer, friend, count);
        } else if (op == 4 && in.size() == 5) {
            int after = in.readInt();
            if (after < 0) throw new BufferUnderflowException();
            directory(viewer, after, locals(in));
        } else throw new BufferUnderflowException();
    }
}
