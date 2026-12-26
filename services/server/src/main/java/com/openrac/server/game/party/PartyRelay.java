package com.openrac.server.game.party;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.net.packets.model.relay.RelayKind;
import com.openrac.common.net.packets.model.relay.RoomChannel;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.common.utils.Clock;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.rac3.Rac3Relay;
import com.openrac.server.game.relay.DropReason;
import com.openrac.server.game.relay.RelayFrame;
import com.openrac.server.game.relay.RelayState;
import com.openrac.server.game.relay.StateBundle;
import com.openrac.server.game.session.Session;
import com.openrac.server.game.voice.VoiceRouter;
import com.openrac.server.net.datagrams.SecureLink;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Passes frames between any two members and keeps what a match's frames mean: the game's rules,
 * the movement generation, the map markers and the voice audience. Everything holds the party's
 * own lock, so a frame is judged against the same members and seats it is delivered to; methods
 * without a lock of their own are called with it held. The datagram loop reads the voice audience
 * without it, as the router publishes a new one whole.
 */

public final class PartyRelay {
    private static final GenerationCounter generations = new GenerationCounter();

    private final Party party;
    private final Rac3Relay rules; // Null for a game whose frames the server cannot read.
    private final MarkerBoard markers;
    private final VoiceRouter voice = new VoiceRouter();

    private final MovementLedger movement = new MovementLedger();
    private final Set<Session> typed = new HashSet<>(); // Members whose port sends typed frames.
    private int generation; // Zero while no match runs.

    /**
     * @param party The party whose members send to each other.
     * @param readable Whether the server knows the game's frames.
     */

    PartyRelay(Party party, boolean readable) {
        this.party = party;
        this.rules = readable ? new Rac3Relay(party) : null;
        this.markers = new MarkerBoard(party);
    }

    /**
     * Relays game data between members, any of whom may send to any other.
     * @param sender The member that sent the data.
     * @param target A member's session id, or the broadcast target for every other member.
     * @param frame The relayed frame to deliver.
     * @param data The complete payload, beginning with the relay kind.
     * @return Whether the party accepted the frame.
     */

    public boolean relay(Session sender, int target, RelayFrame frame, byte[] data) {
        synchronized (party) {
            // Only stamped movement comes in parts, as games without repeats get this.
            if (rules != null && frame.isPart()) return false;

            // The game's rules vet each frame before anybody receives it.
            if (rules != null && !rules.accept(sender, target, data)) return false;

            noteMovement(sender, target, frame, data);

            // A kinds frame marks its sender as speaking typed frames.
            if (rules != null && frame.getKind() == RelayKind.KINDS) typed.add(sender);

            // Legacy members only need a rewritten frame in mixed rooms.
            boolean mixed = rules != null && sender.getDatagrams().hasState() && frame.getKind() == RelayKind.TYPED && typed.size() < party.getMembers().size();
            RelayFrame legacy = mixed ? frame.createLegacy(data) : frame;

            // Typed or negotiated recipients keep the original frame.
            deliver(sender, target, member -> member.getRelay().submit(typed.contains(member) || member.getDatagrams().hasState() ? frame : legacy));

            return true;
        }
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

    public DropReason relayState(Session sender, int target, RelayFrame frame, byte[] data, RelayState state) {
        synchronized (party) {
            // Only admitted members of this party's relay may send state.
            if (rules == null || sender.getParty() != party || party.isJoining(sender) || !state.isEligible(frame)) return DropReason.INVALID;

            // A frame from another match or a retired generation is stale.
            if (!movement.isAccepted(sender, state.generation())) return DropReason.STALE;

            // State frames pass the same checks as ordinary relay.
            if (!rules.accept(sender, target, data, true)) return DropReason.INVALID;

            // A send racing a departure is not an error.
            if (!canReach(sender, target)) {
                // Building the message costs more than the check.
                if (Log.isVerbose()) Log.verbose("Relay state ignored party=" + party.getCode() + " session=" + sender.getId()
                        + " client=" + party.getSlot(sender) + " target=" + target + " seq=" + Integer.toUnsignedString(state.sequence())
                        + " reason=no-recipient.");

                return null;
            }

            // Replayed or reordered movement is dropped.
            if (!movement.accept(sender, state.generation(), state.sequence(), (int) (frame.getKey() & 1))) return DropReason.STALE;

            noteMovement(sender, target, frame, data);

            RelayState.Delivery delivery = state.new Delivery(frame, data);
            boolean paired = party.isHost(sender) && rules.hasPendingPair();

            deliver(sender, target, member -> {
                // One console hands its own players' movement around itself.
                if (member.getClient().isBot() || sender.getClient().getOwner() == member) return;

                // An older game knows only the generation it was told last.
                if (!movement.isReadable(member, state.generation())) return;

                SecureLink link = member.getDatagrams().getSecure();

                // Others cannot tell copies and parts from the whole.
                if ((delivery.isCopy() || frame.isPart()) && (link == null || !link.hasRepeats())) return;

                // The next sample has a spare one's ticks too.
                if (frame.isSpare() && !movement.hasRoom(member, sender, delivery.getTime())) return;

                // The recipient's own acks travel with what it gets.
                if (link != null && link.hasRepeats()) delivery.send(member, movement.getQueue(member, sender), movement.getReceipt(member));
                else delivery.send(member, typed.contains(member), paired);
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
            return movement.claim(sender, state.generation(), state.sequence(), repeated);
        }
    }

    /**
     * Stops repeating what a member has handled.
     * @param member The member.
     * @param acks What it handled, by source.
     * @param now The receive time in nanoseconds.
     */

    public void confirm(Session member, List<StateBundle.Ack> acks, long now) {
        synchronized (party) {
            movement.confirm(member, acks, now);
        }
    }

    /**
     * @param bots Members whose movement came in one stream.
     * @return What was handled of each, leaving out those of whom nothing was.
     */

    public List<StateBundle.Ack> getReceipts(Collection<Session> bots) {
        synchronized (party) {
            return movement.getReceipts(bots);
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

    private void noteMovement(Session sender, int target, RelayFrame frame, byte[] data) {
        party.getConduct().observeMovement(sender, frame);
        // Only movement another player saw can be reported.
        if (generation != 0 && frame.getChannel() == RoomChannel.PLAYER_STATE_STREAM && canReach(sender, target))
            sender.getEvidence().getMovement().add(generation, data, Clock.now());
    }

    /**
     * Hands each recipient to a delivery. Every path uses session ids.
     * @param sender The member that sent the data.
     * @param target A member's session id, or the broadcast target.
     * @param delivery What to do for each recipient.
     */

    private void deliver(Session sender, int target, Consumer<Session> delivery) {
        for (Session member : party.getMembers()) if (isRecipient(sender, member, target)) delivery.accept(member);
    }

    /**
     * Handles a member's map marker.
     * @param sender The member that sent it.
     * @param request The request, or null when it was malformed.
     * @param now The receive time in nanoseconds.
     */

    public void placeMarker(Session sender, MarkerRequest request, long now) {
        synchronized (party) {
            markers.place(sender, request, now);
        }
    }

    /**
     * Publishes the voice audience and the marker generation after the roster they follow.
     */

    void publish() {
        // Games the server cannot read have neither.
        if (rules == null) return;
        publishVoice();
        markers.publish(rules.getPingMap(), false);
    }

    /**
     * Publishes the voice audience, which the relay's settings decide.
     */

    void publishVoice() {
        // Games the server cannot read have no voice audience.
        if (rules != null) voice.publish(party, rules.isIndividual());
    }

    /**
     * Starts a new movement generation, for a new match or a change in membership.
     */

    void refresh() {
        MatchState state = party.getState();

        // Staging with no generation has nothing to retire.
        if (rules == null || state == MatchState.STAGING && generation == 0) return;

        markers.publish(rules.getPingMap(), true);
        // Only a started match gets a generation.
        generation = state == MatchState.STARTED ? generations.next() : 0;
        movement.begin(generation, party.getMembers().stream().filter(member -> !party.isJoining(member)).toList());
        party.getConduct().reset(generation, party.getMembers());

        OutgoingPacket packet = new OutgoingPacket(Packets.STATE_GENERATION.ordinal());

        packet.writeInt(generation);

        // Only negotiated links understand the generation packet.
        for (Session member : party.getMembers()) if (member.getDatagrams().hasState() && !party.isJoining(member)) member.send(packet);

        Log.debug("Relay state party=" + party.getCode() + " gen=" + Integer.toUnsignedString(generation) + " host=" + party.getHost().getId() + ".");
    }

    /**
     * Forgets a resumed member's relay kinds, since the new connection must advertise them again
     * even for a retained slot.
     * @param session The session that resumed.
     */

    void resume(Session session) {
        typed.remove(session);
        movement.resume(session);
        refresh();
    }

    /**
     * Frees what a leaving member held, while it still has its slot.
     * @param session The session leaving.
     */

    void leave(Session session) {
        // Its seats must forget the leaver.
        if (rules != null) rules.leave(session);

        typed.remove(session);
        movement.remove(session);
        session.getRelay().getLog().forget();
    }

    /**
     * Makes a new host send its settings from scratch.
     */

    void changeHost() {
        // Games the server cannot read have no settings to resend.
        if (rules != null) rules.elect();
    }

    /**
     * Wipes the seats of the match that ended.
     */

    void endMatch() {
        // Games the server cannot read have no seats.
        if (rules != null) rules.staging();
    }

    /**
     * Says whether a frame has any recipient, by the same rule a delivery follows.
     * @param sender The member sending.
     * @param target A member's session id, or the broadcast target.
     * @return Whether anybody would receive it.
     */

    public boolean canReach(Session sender, int target) {
        synchronized (party) {
            return party.getMembers().stream().anyMatch(member -> isRecipient(sender, member, target));
        }
    }

    /**
     * @param sender The member sending.
     * @param member Another member, or the sender.
     * @param target A member's session id, or the broadcast target.
     * @return Whether the send is for that member, who hears nothing until it is admitted.
     */

    private boolean isRecipient(Session sender, Session member, int target) {
        return member != sender && !party.isJoining(member) && (target == NetworkConstants.BROADCAST || member.getId() == target);
    }

    /**
     * @return Whether the server knows the game's frames.
     */

    public boolean hasRules() {
        return rules != null;
    }

    /**
     * @return The game's rules, or null for a game whose frames the server cannot read.
     */

    public Rac3Relay getRules() {
        return rules;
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
     * @return The datagram loop's copy of this party's audience.
     */

    public VoiceRouter getVoice() {
        return voice;
    }

    /**
     * @return The seats the host's settings gave out, empty for a game the server cannot read.
     */

    List<Party.Seat> getSeats() {
        synchronized (party) {
            return rules == null ? List.of() : rules.getSeats();
        }
    }

    /**
     * @param member A member.
     * @return Its team, or -1 for none.
     */

    int getTeam(Session member) {
        synchronized (party) {
            return rules == null ? -1 : rules.getTeam(member);
        }
    }
}
