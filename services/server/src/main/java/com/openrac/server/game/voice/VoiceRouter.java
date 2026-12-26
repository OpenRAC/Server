package com.openrac.server.game.voice;

import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.net.packets.values.VoiceMode;
import com.openrac.common.net.packets.values.VoicePolicy;
import com.openrac.common.net.packets.values.VoiceStatus;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.chat.Social;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;
import com.openrac.server.game.session.SessionMetrics.Counter;
import com.openrac.server.net.datagrams.SecureLink;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Forwards the voice of one party or public room. The audience is published whole, under the
 * party's own lock or, for a room, the membership lock; the datagram loops only read the current
 * one and never take either. The speaker slots have a lock of their own.
 */

public final class VoiceRouter {
    private static final AtomicInteger revisions = new AtomicInteger();

    private final SpeakerSlots slots = new SpeakerSlots();
    private volatile VoiceAudience current = new VoiceAudience(0, List.of());

    /**
     * Publishes a party's audience after the seat list it follows.
     * @param party The party whose roster changed.
     * @param individual Whether the match is every player for themselves.
     */

    public void publish(Party party, boolean individual) {
        VoicePolicy policy = party.getSettings().getVoicePolicy();
        VoiceMode mode = getMode(party, individual, policy);
        List<VoiceAudience.Member> ready = new ArrayList<>();

        for (Session session : party.getMembers()) {
            SecureLink link = session.getDatagrams().getSecure();

            // Only present voice clients with a card join the audience.
            if (policy == VoicePolicy.OFF || link == null || !link.hasVoice() || session.isAway() || session.getCard() == null) continue;

            ready.add(new VoiceAudience.Member(session, link, getSide(party, session, mode)));
        }

        publish(ready, mode);
    }

    /**
     * Publishes a public room's audience, which hears everybody in it.
     * @param members The room's members.
     */

    public void publishRoom(List<Session> members) {
        List<VoiceAudience.Member> ready = new ArrayList<>();

        for (Session session : members) {
            SecureLink link = session.getDatagrams().getSecure();

            // Only clients that know this room can leave it for another.
            if (session.getSocial().getVoice() == this && link != null && link.hasVoice() && !session.isAway())
                ready.add(new VoiceAudience.Member(session, link, 0));
        }

        publish(ready, VoiceMode.STAGING);
    }

    /**
     * Replaces the audience and tells its members.
     * @param ready The members with voice.
     * @param mode Who hears whom.
     */

    private void publish(List<VoiceAudience.Member> ready, VoiceMode mode) {
        // An empty roster over an empty audience changes nothing.
        if (ready.isEmpty() && current.members().isEmpty()) return;

        // The revision wraps to 1 so that 0 stays the unpublished marker.
        int revision = revisions.updateAndGet(value -> value == Integer.MAX_VALUE ? 1 : value + 1);

        current = new VoiceAudience(revision, List.copyOf(ready));

        OutgoingPacket packet = current.serialize(mode);

        for (VoiceAudience.Member member : ready) member.session().send(packet);

        Log.debug("Voice roster mode=" + mode.ordinal() + " revision=" + revision + " members=" + ready.size() + ".");
    }

    /**
     * Forwards one voice frame. Only the session behind the authenticated link can speak, and the
     * encoded audio is never parsed.
     * @param udp The UDP channel to forward on.
     * @param sender The speaking session.
     * @param link The sender's authenticated link.
     * @param body The sender's id, the roster revision, then the audio, which stays the caller's.
     * @param now The receive time in nanoseconds.
     */

    public static void route(Channel udp, Session sender, SecureLink link, ByteBuf body, long now) {
        Party party = sender.getParty();
        VoiceRouter router = party == null ? sender.getSocial().getVoice() : party.getRelay().getVoice();

        // Outside a party and a room nobody would hear it.
        if (router == null || body.readableBytes() < NetworkConstants.VOICE_HEADER) {
            drop(sender, "no-party");
            return;
        }

        VoiceAudience audience = router.current;
        VoiceAudience.Member source = audience.find(sender);

        // The sender must be in the audience the frame was recorded against.
        if (source == null || source.side() < 0 || source.link() != link || !source.isPresent(party, router) || body.getInt(Integer.BYTES) != audience.revision()) {
            drop(sender, "audience");
            return;
        }

        // A muted player is told so and not forwarded.
        if (sender.getAccess().isVoiceMuted()) {
            link.sendStatus(udp, now, VoiceStatus.MUTED);
            drop(sender, "muted");
            return;
        }

        // Only a few players may speak at once.
        if (!router.slots.take(sender.getId(), now)) {
            link.sendStatus(udp, now, VoiceStatus.BUSY);
            drop(sender, "busy");
            return;
        }

        sender.getMetrics().count(Counter.VOICE);
        router.forward(udp, party, audience, source, body, now);
    }

    /**
     * Sends a frame to everybody on the speaker's side who listens.
     * @param udp The UDP channel to forward on.
     * @param party The speaker's party, or null in a public room.
     * @param audience The audience the frame was recorded against.
     * @param source The speaker.
     * @param body The frame.
     * @param now The receive time in nanoseconds.
     */

    private void forward(Channel udp, Party party, VoiceAudience audience, VoiceAudience.Member source, ByteBuf body, long now) {
        boolean queued = false;

        for (VoiceAudience.Member listener : audience.members()) {
            // Only listeners on the speaker's side hear it.
            if (listener == source || Social.isBlocked(source.session(), listener.session()) || source.side() != listener.side()
                    || !listener.link().isListening(now)) continue;

            // A roster change mid-loop makes this audience stale.
            if (current != audience || !source.isPresent(party, this) || !listener.isPresent(party, this)) continue;

            queued |= listener.link().send(udp, Opcodes.Datagram.VOICE, body);
        }

        // One flush covers every listener.
        if (queued) udp.flush();
    }

    /**
     * Counts a dropped voice frame.
     * @param sender The session that sent it.
     * @param reason Why it was dropped.
     */

    private static void drop(Session sender, String reason) {
        sender.getRelay().getStats().reject(sender, "VOICE", reason);
    }

    /**
     * @param party The party.
     * @param individual Whether the match is every player for themselves.
     * @param policy What the creator allows on voice.
     * @return Who hears whom.
     */

    private static VoiceMode getMode(Party party, boolean individual, VoicePolicy policy) {
        // Everybody talks before the match, and all through a campaign.
        if (party.getState() != MatchState.STARTED || party.getSettings().isCampaign()) return VoiceMode.STAGING;

        return individual && policy != VoicePolicy.TEAM ? VoiceMode.INDIVIDUAL : VoiceMode.TEAM;
    }

    /**
     * Finds whom a member talks with. A missing team never means that everybody hears it, and a
     * console whose players are on two teams has no private audio output.
     * @param party The party.
     * @param session The member.
     * @param mode Who hears whom.
     * @return The side, or -1 for a member that hears nobody.
     */

    private static int getSide(Party party, Session session, VoiceMode mode) {
        // Sides only matter once the match runs.
        if (mode == VoiceMode.STAGING) return 0;

        long seated = party.getSeats().stream().filter(seat -> seat.session() == session.getId()).count();

        // Nor has a client seated short of its local players.
        if (seated != session.getPlayers()) return -1;

        return mode == VoiceMode.TEAM ? party.getTeam(session) : 0;
    }
}
