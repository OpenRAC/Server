package com.openrac.server.net;

import com.openrac.net.packets.MatchState;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.server.Session;
import com.openrac.server.party.Party;
import com.openrac.utils.logger.Log;
import io.netty.channel.Channel;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** One immutable audience per accepted party roster. The datagram loop never enters the party lock. */
public final class VoiceRouter {
    private static final AtomicInteger revisions = new AtomicInteger();
    private final SpeakerSlots slots = new SpeakerSlots();
    private volatile Audience current = new Audience(0, List.of());

    /** One endpoint at the moment its session and seats were validated. */
    private record Member(Session session, SecureDatagram link, int side) {
        boolean present(Party party) {
            return session.getParty() == party && !session.isAway() && session.datagrams() == link;
        }
    }

    /** A single publication updates both eligibility and the revision. */
    private record Audience(int revision, List<Member> members) {
        Member find(Session session) {
            for (Member member : members) if (member.session == session) return member;
            return null;
        }
    }

    /**
     * Called under the party lock, after the corresponding seat list. A missing side in a team
     * match never means individual play. A mixed console has no private audio output.
     */
    public void publish(Party party, boolean individual) {
        boolean playing = party.getState() == MatchState.STARTED;
        List<Party.Seat> seats = party.seats();
        List<Member> ready = new ArrayList<>();
        for (Session session : party.getMembers()) {
            SecureDatagram link = session.datagrams();
            if (link == null || !link.voice() || session.isAway() || session.card() == null) continue;
            int side = 0;
            if (playing) {
                long count = seats.stream().filter(seat -> seat.session() == session.getId()).count();
                if (count != session.getPlayers()) side = -1;
                else if (!individual) side = party.team(session);
            }
            ready.add(new Member(session, link, side));
        }
        if (ready.isEmpty() && current.members.isEmpty()) return;

        int revision = revisions.updateAndGet(value -> value == Integer.MAX_VALUE ? 1 : value + 1);
        current = new Audience(revision, List.copyOf(ready));
        OutgoingPacket packet = new OutgoingPacket(Packets.VOICE_ROSTER.ordinal());
        packet.writeInt(revision);
        packet.writeUnsignedByte(!playing ? 0 : individual ? 1 : 2);
        packet.writeUnsignedByte(ready.size());
        for (Member member : ready) {
            packet.writeInt(member.session.getId());
            packet.writeUnsignedByte(member.side >= 0 ? 1 : 0);
        }
        for (Member member : ready) member.session.send(packet);
        Log.debug("Voice roster party=" + party.getCode() + " revision=" + revision + " members=" + ready.size());
    }

    /** Only the session stamped by the authenticated link can speak. Never parse the encoded audio. */
    static void route(Channel udp, Session sender, SecureDatagram link, byte[] body, long now) {
        Party party = sender.getParty();
        if (party == null) {
            drop(sender, "no-party");
            return;
        }
        VoiceRouter router = party.voice();
        Audience audience = router.current;
        Member source = audience.find(sender);
        if (source == null || source.side < 0 || source.link != link || !source.present(party)
                || ByteBuffer.wrap(body).getInt() != audience.revision) {
            drop(sender, "audience");
            return;
        }
        if (sender.voiceMuted()) {
            link.status(udp, now, 2);
            drop(sender, "muted");
            return;
        }
        if (!router.slots.take(sender.getId(), now)) {
            link.status(udp, now, 1);
            drop(sender, "busy");
            return;
        }

        byte[] message = ByteBuffer.allocate(4 + body.length).putInt(sender.getId()).put(body).array();
        for (Member listener : audience.members) {
            if (listener == source || source.side != listener.side || !listener.link.listening(now)) continue;
            if (router.current != audience || !source.present(party) || !listener.present(party)) continue;
            listener.link.send(udp, SecureDatagram.VOICE, message);
            if (Log.isVerbose()) Log.verbose("Voice forward session=" + sender.getId() + " listener=" + listener.session.getId()
                    + " revision=" + audience.revision);
        }
    }

    private static void drop(Session sender, String reason) {
        Log.debug("Voice drop session=" + sender.getId() + " reason=" + reason);
    }
}
