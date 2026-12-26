package com.openrac.server.game.party;

import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.net.packets.model.relay.RelayKind;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.server.game.campaign.CampaignRelay;
import com.openrac.server.game.rac3.Rac3Relay;
import com.openrac.server.game.rac4.Rac4Relay;
import com.openrac.server.game.relay.RelayFrame;
import com.openrac.server.game.room.GameRelay;
import com.openrac.server.game.session.Session;
import com.openrac.server.game.voice.VoiceRouter;
import com.openrac.server.net.datagrams.SecureLink;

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
    private final Party party;
    private final GameRelay rules; // Null for a game whose frames the server cannot read.
    private final MarkerBoard markers;
    private final VoiceRouter voice = new VoiceRouter();

    private final MovementRelay movement;
    private final Set<Session> typed = new HashSet<>(); // Members whose port sends typed frames.

    /**
     * @param party The party whose members send to each other.
     * @param game The game, or null when the server cannot read its frames.
     */

    PartyRelay(Party party, OnlineGame game) {
        this.party = party;
        this.rules = switch (game) {
            case UP_YOUR_ARSENAL -> new Rac3Relay(party);
            case DEADLOCKED -> new Rac4Relay(party);
            // Other games' frames pass unread.
            case null -> null;
        };
        this.markers = new MarkerBoard(party);
        this.movement = new MovementRelay(party, this, rules);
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
            // The server knows a campaign's messages, not what they say.
            if (party.getSettings().isCampaign()) return relayCampaign(sender, target, frame, data);

            // Only stamped movement comes in parts, as games without repeats get this.
            if (rules != null && frame.isPart()) return false;

            // The game's rules vet each frame before anybody receives it.
            if (rules != null && !rules.accept(sender, target, data)) return false;

            movement.note(sender, target, frame, data);

            // A kinds frame marks its sender as speaking typed frames.
            if (rules != null && frame.getKind() == RelayKind.KINDS) typed.add(sender);

            // Legacy members only need a rewritten frame in mixed rooms.
            boolean mixed = rules != null && hasState(sender) && frame.getKind() == RelayKind.TYPED && typed.size() < party.getMembers().size();
            RelayFrame legacy = mixed ? frame.createLegacy(data) : frame;

            // Typed or negotiated recipients keep the original frame.
            deliver(sender, target, member -> member.getRelay().submit(typed.contains(member) || hasState(member) ? frame : legacy));

            return true;
        }
    }

    /**
     * Relays a message between the players of a campaign.
     * @param sender The member that sent it.
     * @param target A member's session id, or the broadcast target.
     * @param frame The frame.
     * @param data The complete payload.
     * @return Whether these rooms have such a message.
     */

    private boolean relayCampaign(Session sender, int target, RelayFrame frame, byte[] data) {
        // Anything else would reach a game that cannot read it.
        if (!CampaignRelay.allows(target, frame)) return false;

        long now = System.nanoTime();

        deliver(sender, target, member -> CampaignRelay.deliver(frame, data, member, now));

        return true;
    }

    /**
     * Hands each recipient to a delivery. Every path uses session ids.
     * @param sender The member that sent the data.
     * @param target A member's session id, or the broadcast target.
     * @param delivery What to do for each recipient.
     */

    void deliver(Session sender, int target, Consumer<Session> delivery) {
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
        publishVoice();

        // Games the server cannot read have no markers.
        if (rules != null) markers.publish(rules.getPingMap(), false);
    }

    /**
     * Publishes the voice audience, which the relay's settings decide.
     */

    void publishVoice() {
        // Other games the server cannot read have no voice audience.
        if (rules != null || party.getSettings().isCampaign()) voice.publish(party, rules != null && rules.isIndividual());
    }

    /**
     * Starts a new movement generation, for a new match or a change in membership.
     */

    void refresh() {
        MatchState state = party.getState();

        // Staging with no generation has nothing to retire.
        if (rules == null || state == MatchState.STAGING && movement.getGeneration() == 0) return;

        markers.publish(rules.getPingMap(), true);
        movement.refresh();
        party.getConduct().reset(movement.getGeneration(), party.getMembers());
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
            for (Session member : party.getMembers()) if (isRecipient(sender, member, target)) return true;

            return false;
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
     * @param member A member.
     * @return Whether its port sends typed frames, and so reads them.
     */

    boolean isTyped(Session member) {
        return typed.contains(member);
    }

    /**
     * @param seat A seat.
     * @return Who has it, or null.
     */

    Session getMember(int seat) {
        return party.getMembers().stream().filter(member -> party.getSlot(member) == seat).findFirst().orElse(null);
    }

    /**
     * @param member A member.
     * @return Whether its secure link negotiated stamped movement.
     */

    static boolean hasState(Session member) {
        SecureLink link = member.getDatagrams().getSecure();

        return link != null && link.hasState();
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

    public GameRelay getRules() {
        return rules;
    }

    /**
     * @return The match's movement.
     */

    public MovementRelay getMovement() {
        return movement;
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
