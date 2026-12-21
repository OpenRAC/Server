package com.openrac.server.net;

import io.netty.channel.Channel;

import com.openrac.net.packets.MatchState;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.server.Session;
import com.openrac.server.party.Party;
import com.openrac.utils.logger.Log;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * One immutable audience per accepted party roster. The datagram loop never enters the party lock.
 */
public final class VoiceRouter {
    private static final AtomicInteger revisions = new AtomicInteger();
    private final SpeakerSlots slots = new SpeakerSlots();
    private volatile Audience current = new Audience(0, List.of());

    /**
     * Publishes the roster after the corresponding seat list, under the party lock. A missing side in a team
     * match never means individual play. A mixed console has no private audio output.
     * @param party The party whose roster changed.
     * @param individual Whether the match is every player for themselves.
     */

    public void publish(Party party, boolean individual) {
        boolean playing = party.getState() == MatchState.STARTED;
        List<Party.Seat> seats = party.seats();
        List<Member> ready = new ArrayList<>();
        for (Session session : party.getMembers()) {
            SecureDatagram link = session.datagrams();

            // Only present voice clients with a card join the audience.
            if (link == null || !link.voice() || session.isAway() || session.card() == null) continue;
            int side = 0;

            // Sides only matter once the match runs.
            if (playing) {
                long count = seats.stream().filter(seat -> seat.session() == session.getId()).count();

                // A client seated short of its local players has no private output.
                if (count != session.getPlayers()) side = -1;

                // Team matches separate the audience by team.
                else if (!individual) side = party.team(session);
            }
            ready.add(new Member(session, link, side));
        }

        // An empty roster over an empty audience changes nothing.
        if (ready.isEmpty() && current.members.isEmpty()) return;

        // The revision wraps to 1 so that 0 stays the unpublished marker.
        int revision = revisions.updateAndGet(value -> value == Integer.MAX_VALUE ? 1 : value + 1);
        current = new Audience(revision, List.copyOf(ready));
        OutgoingPacket packet = new OutgoingPacket(Packets.VOICE_ROSTER.ordinal());
        packet.writeInt(revision);

        // Mode 0 is the lobby, 1 free for all, 2 teams.
        packet.writeUnsignedByte(!playing ? 0 : individual ? 1 : 2);
        packet.writeUnsignedByte(ready.size());
        for (Member member : ready) {
            packet.writeInt(member.session.getId());

            // Members with no side get no audio of their own.
            packet.writeUnsignedByte(member.side >= 0 ? 1 : 0);
        }
        for (Member member : ready) member.session.send(packet);
        Log.debug("Voice roster party=" + party.getCode() + " revision=" + revision + " members=" + ready.size() + ".");
    }

    /**
     * Forwards one voice frame. Only the session stamped by the authenticated link can speak, and the encoded audio is never parsed.
     * @param udp The UDP channel to forward on.
     * @param sender The speaking session.
     * @param link The sender's authenticated link.
     * @param body The revision followed by the encoded audio.
     * @param now The receive time in nanoseconds.
     */

    static void route(Channel udp, Session sender, SecureDatagram link, byte[] body, long now) {
        Party party = sender.getParty();

        // Voice only travels inside a party.
        if (party == null) {
            drop(sender, "no-party");
            return;
        }
        VoiceRouter router = party.voice();
        Audience audience = router.current;
        Member source = audience.find(sender);

        // The sender must be in the audience the frame was recorded against.
        if (source == null || source.side < 0 || source.link != link || !source.present(party)
                || ByteBuffer.wrap(body).getInt() != audience.revision) {
            drop(sender, "audience");
            return;
        }

        // A muted player is told so and not forwarded.
        if (sender.voiceMuted()) {
            link.status(udp, now, Opcodes.VoiceStatus.MUTED);
            drop(sender, "muted");
            return;
        }

        // Only a few players may speak at once.
        if (!router.slots.take(sender.getId(), now)) {
            link.status(udp, now, Opcodes.VoiceStatus.BUSY);
            drop(sender, "busy");
            return;
        }

        sender.metrics.voice.increment();
        byte[] message = ByteBuffer.allocate(4 + body.length).putInt(sender.getId()).put(body).array();
        for (Member listener : audience.members) {
            // Only listeners on the speaker's side hear it.
            if (listener == source || source.side != listener.side || !listener.link.listening(now)) continue;

            // A roster change mid-loop makes this audience stale.
            if (router.current != audience || !source.present(party) || !listener.present(party)) continue;
            listener.link.send(udp, Opcodes.Datagram.VOICE, message);

            // Skip building the message unless verbose logging is on.
            if (Log.isVerbose()) Log.verbose("Voice forward session=" + sender.getId() + " listener=" + listener.session.getId()
                    + " revision=" + audience.revision + ".");
        }
    }

    /**
     * Logs a dropped voice frame.
     * @param sender The session that sent it.
     * @param reason Why it was dropped.
     */

    private static void drop(Session sender, String reason) {
        sender.getStats().reject(sender, "VOICE", reason);
        Log.debug("Voice drop session=" + sender.getId() + " reason=" + reason + ".");
    }

    /**
     * One endpoint at the moment its session and seats were validated.
     * @param session The session.
     * @param link Its secure link.
     * @param side The audio side, or -1 for none.
     */

    private record Member(Session session, SecureDatagram link, int side) {

        /**
         * @param party The party to check against.
         * @return Whether the member is still in that party with the same link.
         */

        boolean present(Party party) {
            return session.getParty() == party && !session.isAway() && session.datagrams() == link;
        }
    }

    /**
     * A single publication updates both eligibility and the revision.
     * @param revision The roster revision.
     * @param members The eligible members.
     */

    private record Audience(int revision, List<Member> members) {

        /**
         * @param session The session to look for.
         * @return Its member entry, or null when it is not in the audience.
         */

        Member find(Session session) {
            for (Member member : members) if (member.session == session) return member;
            return null;
        }
    }
}
