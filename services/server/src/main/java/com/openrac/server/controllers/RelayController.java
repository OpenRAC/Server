package com.openrac.server.controllers;

import io.netty.channel.Channel;

import com.openrac.common.net.datagrams.OutgoingDatagram;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.out.DataPacket;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.party.MarkerBoard;
import com.openrac.server.game.party.MarkerRequest;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.relay.CompactBundle;
import com.openrac.server.game.relay.DropReason;
import com.openrac.server.game.relay.RelayAuthority;
import com.openrac.server.game.relay.RelayFrame;
import com.openrac.server.game.relay.RelayState;
import com.openrac.server.game.relay.RelayStats;
import com.openrac.server.game.relay.StateBundle;
import com.openrac.server.game.session.Session;
import com.openrac.server.game.session.SessionMetrics.Counter;
import com.openrac.server.net.Connection;
import com.openrac.server.net.datagrams.SecureLink;
import com.openrac.server.system.constants.RelayConstants;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Passes game traffic between a party's members, whichever way it arrived. DATA and its datagrams
 * follow the party's links unread. A relayed frame is checked first: replaceable movement draws
 * from the relay rate and may be dropped over it, while events and objects are never rate dropped.
 * Every frame draws from flood limits no game reaches, and every drop is counted and logged. This
 * class holds no state: the sender's budgets and the party's relay each have a lock of their own.
 */

public class RelayController {
    /**
     * Forwards game data along the party's links, unread.
     * @param session The session that sent the data.
     * @param target From the host, a member's session id or the broadcast target.
     * @param data The data.
     */

    public static void forward(Session session, int target, byte[] data) {
        Party party = session.getParty();

        // Data sent outside a party has nowhere to go.
        if (party == null) return;

        // Game data flows every frame, so only build the line when shown.
        if (Log.isVerbose()) Log.verbose("Data from session " + session.getId() + " to " + target + " in party " + party.getCode() + ": " + data.length + " bytes.");

        DataPacket packet = new DataPacket(session.getId(), data);

        forward(party, session, target, member -> member.send(packet));
    }

    /**
     * Forwards game state that arrived in a datagram, over UDP where a recipient has bound it.
     * @param udp The server's datagram channel.
     * @param session The session that sent the state.
     * @param target From the host, a member's session id or the broadcast target.
     * @param state The state.
     */

    public static void forwardState(Channel udp, Session session, int target, byte[] state) {
        Party party = session.getParty();

        // State sent outside a party has nowhere to go.
        if (party == null) return;

        // State flows every frame, so only build the line when shown.
        if (Log.isVerbose())
            Log.verbose("State from session " + session.getId() + " to " + target + " in party " + party.getCode() + ": " + state.length + " bytes.");

        byte[] datagram = new OutgoingDatagram(session.getId(), state).toByteArray();
        DataPacket fallback = new DataPacket(session.getId(), state);

        forward(party, session, target, member -> deliverState(udp, member, datagram, fallback));
    }

    /**
     * Hands game data the server never reads to each recipient, along the party's links. It takes
     * no lock, as nothing about the data has to agree with the members.
     * @param party The sender's party.
     * @param sender The member that sent the data.
     * @param target From the host, a member's session id or the broadcast target.
     * @param delivery Sends the data to one recipient.
     */

    private static void forward(Party party, Session sender, int target, Consumer<Session> delivery) {
        Session host = party.getHost();

        // A member's data only ever goes to the authoritative host.
        if (sender != host) {
            // A host that dropped receives nothing until it is back.
            if (!host.isAway()) delivery.accept(host);

            return;
        }

        for (Session member : party.getMembers()) {
            // The host has its own data, and a dropped member hears nothing.
            if (member == host || member.isAway()) continue;

            // Broadcast reaches everyone, otherwise only the named member.
            if (target == NetworkConstants.BROADCAST || member.getId() == target) delivery.accept(member);
        }
    }

    /**
     * Sends game state over UDP once a member has bound an address, otherwise over TCP.
     * @param udp The server's datagram channel.
     * @param member The recipient.
     * @param datagram The encoded STATE datagram.
     * @param fallback The same state as a data packet.
     */

    private static void deliverState(Channel udp, Session member, byte[] datagram, DataPacket fallback) {
        // The hub hears how much of a player's traffic each way carries.
        if (member.getDatagrams().send(udp, datagram)) {
            member.getMetrics().count(Counter.DATAGRAMS);
            return;
        }

        member.getMetrics().count(Counter.FALLBACKS);
        member.send(fallback);
    }

    /**
     * Relays an event, an object or movement from one member to another, or to every other.
     * @param connection The connection that sent it.
     * @param session The session on that connection.
     * @param payload The packet's payload: the target, then the frame.
     */

    public static void relay(Connection connection, Session session, InputBuffer payload) {
        int target = payload.readInt();
        byte[] data = payload.readRemainingBytes();
        RelayFrame frame = new RelayFrame(session, data);
        Party party = session.getParty();
        DropReason limit = check(session, party, target, frame, false);

        strike(connection, limit);

        // The drop is counted and logged already.
        if (limit != null) return;

        RelayStats stats = session.getRelay().getStats();

        // A host's kind from a member is counted, and dropped when enforced.
        boolean counted = frame.isHostKind() && !party.isHost(session) && RelayConstants.RELAY_AUTHORITY != RelayAuthority.OFF;

        // Counting alone lets the rollout observe before it enforces.
        if (counted) {
            stats.drop(DropReason.AUTHORITY, frame, null);

            // Only enforcing servers stop the frame here.
            if (RelayConstants.RELAY_AUTHORITY == RelayAuthority.ENFORCE) return;
        }

        // A refusal not already counted as authority is an invalid frame.
        if (!party.getRelay().relay(session, target, frame, data) && !counted) stats.drop(DropReason.INVALID, frame, null);
    }

    /**
     * Relays stamped movement, which survives a change of transport.
     * @param connection The connection that sent it, or null for a datagram, which has none to strike.
     * @param session The sending session.
     * @param link The sender's secure link, or null when it has none.
     * @param payload The envelope: the generation, the sequence, the target, then the frame.
     * @param now The receive time in nanoseconds.
     */

    public static void relayState(Connection connection, Session session, SecureLink link, InputBuffer payload, long now) {
        RelayState state = new RelayState(link, payload.readInt(), payload.readInt(), now, connection == null);

        strike(connection, relaySample(session, payload, state, false));
        flush(session, now);
    }

    /**
     * Relays the samples of a bundle that are new here, and takes the acks it carries. A datagram
     * never earns a strike.
     * @param session The sending session.
     * @param link The sender's secure link.
     * @param body The decrypted bundle.
     * @param now The receive time in nanoseconds.
     */

    public static void relayBundle(Session session, SecureLink link, byte[] body, long now) {
        Party party = session.getParty();
        StateBundle bundle = readBundle(session, party, link, body, now);

        // Half a bundle could confirm or move something by accident.
        if (bundle == null) {
            session.getRelay().getStats().reject(session, "UDP", "bundle");
            return;
        }

        // Outside a party no source has anything to confirm.
        if (party != null) party.getRelay().getMovement().confirm(session, link, bundle.acks(), now);

        StateBundle.Sample newest = bundle.samples().getLast();

        // Only a lost datagram leaves an older sample to deliver.
        for (StateBundle.Sample sample : bundle.samples())
            if (relaySample(session, link, sample, now, true, sample != newest) == null && sample != newest) session.getRelay().getStats().repaired();

        flush(session, now);
    }

    /**
     * Relays the movement of a player's bots, which their own console passes on in one stream. Each
     * sample goes through the checks and the rates of its bot, and the console hears at once what
     * was handled.
     * @param owner The player whose console runs the bots.
     * @param udp The server's datagram channel, or null when the samples came over TCP.
     * @param body The body, which starts with a bundle's zero.
     * @param now The receive time in nanoseconds.
     */

    public static void relayBots(Session owner, Channel udp, byte[] body, long now) {
        List<StateBundle.BotSample> samples = StateBundle.readBots(body);
        Party party = owner.getParty();

        // Half a body could move something by accident.
        if (samples == null) {
            owner.getRelay().getStats().reject(owner, "UDP", "bots");
            return;
        }

        // The console may have left the game a moment ago.
        if (party == null) return;

        Map<Integer, Session> bots = new HashMap<>();

        for (Session member : party.getMembers()) if (member.getClient().getOwner() == owner) bots.put(member.getId(), member);

        for (StateBundle.BotSample sample : samples) {
            Session bot = bots.get(sample.bot());

            // A bot that left still has samples on the way.
            if (bot != null) relaySample(bot, bot.getDatagrams().getSecure(), sample.sample(), now, udp != null, true);
        }

        flush(owner, now);

        // TCP loses nothing.
        if (udp == null) return;

        List<StateBundle.Ack> acks = party.getRelay().getMovement().getReceipts(bots.values());
        SecureLink link = owner.getDatagrams().getSecure();

        if (!acks.isEmpty() && link != null) link.sendState(() -> StateBundle.serialize(acks), now);
    }

    /**
     * Reads a bundle in either form.
     * @param session The sending session.
     * @param party Its party, or null.
     * @param link The sender's secure link.
     * @param body The decrypted bundle.
     * @param now The receive time in nanoseconds.
     * @return The bundle, or null when it is malformed or nobody can tell what its numbers mean.
     */

    private static StateBundle readBundle(Session session, Party party, SecureLink link, byte[] body, long now) {
        // The longer form stays readable for all.
        if (!link.isCompact() || !CompactBundle.isCompact(body)) return StateBundle.read(body);

        CompactBundle bundle = CompactBundle.read(body);

        // Its short numbers only mean something inside a party.
        return bundle == null || party == null ? null : party.getRelay().getMovement().expand(session, link, bundle, now);
    }

    /**
     * Sends on what a member's samples left for the others, now that no lock is held.
     * @param session The sending session.
     * @param now The receive time in nanoseconds.
     */

    private static void flush(Session session, long now) {
        Party party = session.getParty();

        // It may have left meanwhile.
        if (party != null) party.getRelay().getMovement().flush(now);
    }

    /**
     * Relays one sample of a bundle unless it was handled before.
     * @param session The session whose movement it is.
     * @param link That session's secure link.
     * @param sample The sample.
     * @param now The receive time in nanoseconds.
     * @param udp Whether it came over UDP.
     * @param repeated Whether a newer sample came along with it.
     * @return Why it was not relayed, or null when it was.
     */

    private static DropReason relaySample(Session session, SecureLink link, StateBundle.Sample sample, long now, boolean udp, boolean repeated) {
        RelayState state = new RelayState(link, sample.getGeneration(), sample.getSequence(), now, udp);
        InputBuffer payload = new InputBuffer(ByteBuffer.wrap(sample.body(), 2 * Integer.BYTES, sample.body().length - 2 * Integer.BYTES));

        return relaySample(session, payload, state, repeated);
    }

    /**
     * Relays a sample unless it was handled before, which costs the sender nothing. TCP and UDP have
     * a thread each, so taking the sample and relaying it are one step under the party's lock: a
     * newer one between the two would make this one stale. The lock is free again after each sample.
     * @param session The sending session.
     * @param payload The rest of the envelope: the target, then the frame.
     * @param state The stamp.
     * @param repeated Whether a newer sample came along with it.
     * @return Why it was not relayed, STALE for one handled before, or null when it was.
     */

    private static DropReason relaySample(Session session, InputBuffer payload, RelayState state, boolean repeated) {
        Party party = session.getParty();

        // Senders that never repeat keep the plain rules.
        if (state.link() == null || !state.link().hasRepeats()) return relaySample(session, party, payload, state);

        // Outside a party there is no lock to take.
        if (party == null) {
            // One drop per datagram is enough.
            if (!repeated) return relaySample(session, null, payload, state);
        } else synchronized (party) {
            // The same sample may have come before, on either way.
            if (party.getRelay().getMovement().claim(session, state, repeated)) return relaySample(session, party, payload, state);
        }

        session.getRelay().getStats().repeated();

        return DropReason.STALE;
    }

    /**
     * Relays a sample that is new here.
     * @param session The sending session.
     * @param party Its party, or null.
     * @param payload The rest of the envelope: the target, then the frame.
     * @param state The stamp.
     * @return Why it was dropped, or null when it was relayed.
     */

    private static DropReason relaySample(Session session, Party party, InputBuffer payload, RelayState state) {
        int target = payload.readInt();
        byte[] data = payload.readRemainingBytes();
        RelayFrame frame = new RelayFrame(session, data);
        DropReason limit = check(session, party, target, frame, true);

        // The drop is counted and logged already.
        if (limit != null) return limit;

        DropReason reason = party.getRelay().getMovement().pass(session, target, frame, data, state);

        // A null reason means the state was delivered.
        if (reason != null) session.getRelay().getStats().drop(reason, frame, null);

        return reason;
    }

    /**
     * Counts a frame and checks what every frame must pass, counting each drop.
     * @param session The sending session.
     * @param party Its party, or null.
     * @param target Whom the frame is for.
     * @param frame The frame.
     * @param stamped Whether it came with the movement.
     * @return Why it was dropped, or null when it goes on.
     */

    private static DropReason check(Session session, Party party, int target, RelayFrame frame, boolean stamped) {
        RelayStats stats = session.getRelay().getStats();

        stats.received(frame);

        // Game data flows every frame, so only build the line when shown.
        if (party != null && Log.isVerbose())
            Log.verbose("Relay from session " + session.getId() + " to " + target + " in party " + party.getCode() + ": " + frame.describe() + ".");

        DropReason reason;

        // Data sent outside a party has nowhere to go.
        if (party == null) reason = DropReason.OUTSIDE;
        // The receiving game would drop it anyway.
        else if (frame.isOversized()) reason = DropReason.SIZE;
        else reason = session.getRelay().take(frame, stamped);

        // Within the limits it goes on.
        if (reason != null) stats.drop(reason, frame, null);

        return reason;
    }

    /**
     * Counts a strike for a frame over the flood limit. It can close the connection, so nobody calls
     * this with the party's lock.
     * @param connection The connection that sent the frame, or null for a datagram, which never strikes.
     * @param reason Why the frame was dropped, or null.
     */

    private static void strike(Connection connection, DropReason reason) {
        // Only a client gone wrong reaches that limit.
        if (reason == DropReason.FLOOD && connection != null) connection.strike("RELAY");
    }

    /**
     * Handles a request to place or remove a map marker.
     * @param session The session that sent it.
     * @param request The request, or null when it was malformed.
     * @param now The receive time in nanoseconds.
     */

    public static void placeMarker(Session session, MarkerRequest request, long now) {
        Party party = session.getParty();

        // Markers only travel inside a party.
        if (party == null) MarkerBoard.drop(session, -1, 0, "party");
        else party.getRelay().placeMarker(session, request, now);
    }
}
