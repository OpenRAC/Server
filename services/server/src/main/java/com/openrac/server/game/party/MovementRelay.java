package com.openrac.server.game.party;

import io.netty.channel.Channel;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.net.packets.model.relay.RoomChannel;
import com.openrac.common.utils.Clock;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.room.GameRelay;
import com.openrac.server.game.relay.CompactBundle;
import com.openrac.server.game.relay.Downlink;
import com.openrac.server.game.relay.DropReason;
import com.openrac.server.game.relay.RelayFrame;
import com.openrac.server.game.relay.RelayState;
import com.openrac.server.game.relay.StateBundle;
import com.openrac.server.game.session.Session;
import com.openrac.server.game.session.SessionMetrics.Counter;
import com.openrac.server.net.datagrams.SecureLink;
import com.openrac.server.system.constants.RepeatConstants;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * Passes a match's movement on: checked and stamped under the party's own lock, then gathered for
 * each recipient, and encrypted and sent once the lock is free. Methods without a lock of their own
 * are called with it held.
 */

public final class MovementRelay {
    private static final GenerationCounter generations = new GenerationCounter();

    private final Party party;
    private final PartyRelay relay;
    private final GameRelay rules; // Null for a game whose frames the server cannot read.

    private final MovementLedger ledger = new MovementLedger();
    private int generation; // Zero while no match runs.

    private long flushedAt; // When the last datagrams left.
    private boolean waiting; // Whether a flush is due by itself.

    /**
     * @param party The party whose members move.
     * @param relay The relay that knows who gets what.
     * @param rules The game's rules, or null.
     */

    MovementRelay(Party party, PartyRelay relay, GameRelay rules) {
        this.party = party;
        this.relay = relay;
        this.rules = rules;
    }

    /**
     * Starts a new movement generation, for a new match or a change in membership.
     */

    void refresh() {
        // Only a started match gets a generation.
        generation = party.getState() == MatchState.STARTED ? generations.next() : 0;
        ledger.begin(generation, party.getMembers().stream().filter(member -> !party.isJoining(member)).toList());

        OutgoingPacket packet = new OutgoingPacket(Packets.STATE_GENERATION.ordinal());

        packet.writeInt(generation);

        // Only negotiated links understand the generation packet.
        for (Session member : party.getMembers()) if (member.getDatagrams().hasState() && !party.isJoining(member)) member.send(packet);

        Log.debug("Relay state party=" + party.getCode() + " gen=" + Integer.toUnsignedString(generation) + " host=" + party.getHost().getId() + ".");
    }

    /**
     * Forgets a member that leaves.
     * @param session The session leaving.
     */

    void remove(Session session) {
        ledger.remove(session);
    }

    /**
     * Forgets what a member had yet to confirm on a connection it lost.
     * @param session The session that resumed.
     */

    void resume(Session session) {
        ledger.resume(session);
    }

    /**
     * Commits a movement sequence only after the ordinary checks, on either transport.
     * @param sender The member that sent the state.
     * @param target A member's session id, or the broadcast target.
     * @param frame The relayed frame.
     * @param data The complete payload, beginning with the relay kind.
     * @param state The parsed state header.
     * @return Why the frame was dropped, or null when it was delivered or had no recipient.
     */

    public DropReason pass(Session sender, int target, RelayFrame frame, byte[] data, RelayState state) {
        synchronized (party) {
            // Only admitted members of this party's relay may send state.
            if (rules == null || sender.getParty() != party || party.isJoining(sender) || !state.isEligible(frame)) return DropReason.INVALID;

            // A frame from another match or a retired generation is stale.
            if (!ledger.isAccepted(sender, state.generation())) return DropReason.STALE;

            // State frames pass the same checks as ordinary relay.
            if (!rules.accept(sender, target, data, true)) return DropReason.INVALID;

            // A send racing a departure is not an error.
            if (!relay.canReach(sender, target)) {
                // Building the message costs more than the check.
                if (Log.isVerbose()) Log.verbose("Relay state ignored party=" + party.getCode() + " session=" + sender.getId()
                        + " client=" + party.getSlot(sender) + " target=" + target + " seq=" + Integer.toUnsignedString(state.sequence())
                        + " reason=no-recipient.");

                return null;
            }

            // Replayed or reordered movement is dropped.
            if (!ledger.accept(sender, state.generation(), state.sequence(), (int) (frame.getKey() & 1))) return DropReason.STALE;

            note(sender, target, frame, data);

            RelayState.Delivery delivery = state.new Delivery(frame, data, party.getSlot(sender));
            boolean paired = party.isHost(sender) && rules.hasPendingPair();

            relay.deliver(sender, target, member -> {
                // One console hands its own players' movement around itself.
                if (member.getClient().isBot() || sender.getClient().getOwner() == member) return;

                // An older game knows only the generation it was told last.
                if (!ledger.isReadable(member, state.generation())) return;

                SecureLink link = member.getDatagrams().getSecure();

                // Older games confirm nothing and get each frame alone.
                if (link == null || !link.hasRepeats()) {
                    // Others cannot tell copies and parts from the whole.
                    if (!delivery.isCopy() && !frame.isPart()) delivery.send(member, relay.isTyped(member), paired);

                    return;
                }

                Downlink downlink = ledger.getDownlink(member, link);

                // The whole packet follows and has a part's ticks too.
                if (frame.isPart() && !ledger.isPartDue(downlink, party.getSlot(sender), frame, state.now())) return;

                downlink.add(delivery);
            });

            return null;
        }
    }

    /**
     * Takes a sample from a member that repeats them, before anything is checked or counted. The
     * caller holds the party's lock until the sample is relayed, so that no newer one overtakes it.
     * @param sender The member that sent it.
     * @param state The sample's stamp.
     * @param repeated Whether a newer sample came along with it.
     * @return Whether it was not handled before.
     */

    public boolean claim(Session sender, RelayState state, boolean repeated) {
        synchronized (party) {
            // A replaced link cannot advance the new window.
            if (state.link() != sender.getDatagrams().getSecure()) return false;

            return ledger.claim(sender, state.generation(), state.sequence(), repeated);
        }
    }

    /**
     * Takes what a short bundle says about its sender and writes its numbers out.
     * @param sender The member that sent it.
     * @param link The link that received the bundle.
     * @param bundle The bundle.
     * @param now The receive time in nanoseconds.
     * @return The expanded bundle, or null outside the sender's match.
     */

    public StateBundle expand(Session sender, SecureLink link, CompactBundle bundle, long now) {
        synchronized (party) {
            // A delayed bundle must not recreate a departed member's queue.
            if (generation == 0 || party.getSlot(sender) < 0 || party.isJoining(sender) || link != sender.getDatagrams().getSecure()) return null;

            ledger.getDownlink(sender, link).setWanted(bundle.wanted(), now);

            return ledger.expand(sender, bundle, relay::getMember);
        }
    }

    /**
     * Stops repeating what a member has handled.
     * @param member The member.
     * @param link The link that received the acknowledgments.
     * @param acks What it handled, by source.
     * @param now The receive time in nanoseconds.
     */

    public void confirm(Session member, SecureLink link, List<StateBundle.Ack> acks, long now) {
        synchronized (party) {
            // A reconnect starts its own queue.
            if (link == member.getDatagrams().getSecure()) ledger.confirm(member, acks, now);
        }
    }

    /**
     * @param bots Members whose movement came in one stream.
     * @return What was handled of each, leaving out those of whom nothing was.
     */

    public List<StateBundle.Ack> getReceipts(Collection<Session> bots) {
        synchronized (party) {
            return ledger.getReceipts(bots);
        }
    }

    /**
     * Keeps the summary of a movement frame for fair play and for the sender's own receipts. A
     * part counts too, as nobody can tell yet whether its whole packet follows.
     * @param sender The member that sent it.
     * @param target Whom it is for.
     * @param frame The frame.
     * @param data Its payload.
     */

    void note(Session sender, int target, RelayFrame frame, byte[] data) {
        party.getConduct().observeMovement(sender, frame);

        // Only movement another player saw can be reported.
        if (generation != 0 && frame.getChannel() == RoomChannel.PLAYER_STATE_STREAM && relay.canReach(sender, target))
            sender.getEvidence().getMovement().add(generation, data, Clock.now());
    }

    /**
     * Sends what came for the recipients. In a larger party it waits a moment after the last time,
     * so that the samples of several players share a datagram. The caller must not hold the party's
     * lock, as encrypting for a full party would hold up everybody's movement.
     * @param now The time in nanoseconds.
     */

    public void flush(long now) {
        synchronized (party) {
            List<Downlink> due = ledger.getDue();

            // An earlier flush took it along, or it waits for the next.
            if (due.isEmpty() || waiting) return;

            long left = flushedAt + RepeatConstants.JOIN_NANOS - now;

            // A sample alone goes at once. The clock may start below zero.
            if (ledger.isJoined() && left > 0 && left <= RepeatConstants.JOIN_NANOS && wait(due, left)) return;
        }

        send(now);
    }

    /**
     * Sends everything that is due.
     * @param now The time in nanoseconds.
     */

    private void send(long now) {
        List<Parcel> parcels = new ArrayList<>();

        synchronized (party) {
            flushedAt = now;

            for (Downlink downlink : ledger.getDue())
                for (byte[] body : downlink.take(ledger.getReceipt(downlink.getRecipient()), now)) parcels.add(new Parcel(downlink, body));
        }

        // One that finds the socket full comes again like any lost one.
        for (Parcel parcel : parcels) if (parcel.downlink().isCurrent() && parcel.downlink().getLink().send(Opcodes.Datagram.STATE, parcel::body, now))
            parcel.downlink().getRecipient().getMetrics().count(Counter.DATAGRAMS);
    }

    /**
     * Has the rest sent a moment later.
     * @param due The recipients with something new.
     * @param left Nanoseconds until then.
     * @return Whether it will be. Without any path over UDP nothing can be joined.
     */

    private boolean wait(List<Downlink> due, long left) {
        Channel udp = due.stream().map(downlink -> downlink.getLink().getPath()).filter(Objects::nonNull).findFirst().orElse(null);

        // Everything goes over TCP, where waiting saves nothing.
        if (udp == null) return false;

        waiting = true;
        udp.eventLoop().schedule(this::flushLater, left, TimeUnit.NANOSECONDS);

        return true;
    }

    /**
     * Sends what waited.
     */

    private void flushLater() {
        synchronized (party) {
            waiting = false;
        }

        send(System.nanoTime());
    }

    /**
     * @return The current movement generation, or zero while staging.
     */

    public int getGeneration() {
        synchronized (party) {
            return generation;
        }
    }

    /**
     * A datagram that is ready to be encrypted.
     * @param downlink Whom it is for.
     * @param body What it holds.
     */

    private record Parcel(Downlink downlink, byte[] body) {}
}
