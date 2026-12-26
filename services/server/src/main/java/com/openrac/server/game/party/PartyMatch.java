package com.openrac.server.game.party;

import com.openrac.common.model.results.SignedResult;
import com.openrac.common.net.packets.model.events.CompletedMatch;
import com.openrac.common.net.packets.model.events.MatchParticipant;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.net.packets.model.servers.ServerRoom;
import com.openrac.common.net.packets.values.Participation;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.utils.Clock;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.controllers.TelemetryController;
import com.openrac.server.game.integrity.IntegrityRound;
import com.openrac.server.game.match.MatchSettings;
import com.openrac.server.game.match.MatchTracker;
import com.openrac.server.game.match.ResultOutbox;
import com.openrac.server.game.moderation.ServerModeration;
import com.openrac.server.game.rac3.Rac3Relay;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.PartyConstants;
import com.openrac.server.system.constants.Rac3Constants;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Where a party's match stands and what is kept of it until it ends: who took part, the result
 * being signed and the votes on game data. Every change holds the party's own lock; package
 * methods are called with it held. The state, the open door and the tracker are read without it,
 * as telemetry must never wait for a party under its own lock.
 */

public final class PartyMatch {
    private final Party party;

    private volatile MatchState state = MatchState.STAGING; // As the host last said.
    private volatile boolean open; // Whether a started match still takes newcomers.
    private volatile MatchTracker tracker; // Null without a result to sign.
    private IntegrityRound integrity; // Null while nobody has to vote.

    private long startedAt; // In nanoseconds.
    private final Map<Integer, MatchParticipant> participants = new HashMap<>();
    private final Set<String> starters = new HashSet<>(); // Players with a key who were here at the start.
    private final Map<String, Long> hostActions = new HashMap<>(); // When a host last removed somebody or left.

    /**
     * @param party The party that plays.
     */

    PartyMatch(Party party) {
        this.party = party;
    }

    /**
     * Opens the votes, the result and the list of who took part.
     */

    void start() {
        // A repeated START after Game Over cannot reopen voting.
        if (SignedResult.FAMILY.equals(party.getFamily())) integrity = new IntegrityRound();

        startedAt = System.nanoTime();
        startTracker();

        for (Session member : party.getMembers()) {
            addParticipant(member);

            // Guests cannot earn a clean match.
            if (!member.getPlayerKey().isEmpty()) starters.add(member.getSubject());
        }

        state = MatchState.STARTED;
    }

    /**
     * Freezes the accepted settings before staging or a change of host can overwrite them.
     */

    private void startTracker() {
        ResultOutbox outbox = ResultOutbox.getCurrent();

        // Only a host that negotiated results of a rated game reports one.
        if (outbox == null || !SignedResult.FAMILY.equals(party.getFamily()) || !party.getHost().getClient().hasExtension(CapabilityConstants.EXT_RESULTS)) return;

        // Ranked results only compare matches on the disc's maps.
        if (party.getSettings().getMap().isCustom()) return;

        List<Session> starting = List.copyOf(party.getMembers());

        // Nobody earns a rank against bots.
        if (starting.stream().anyMatch(member -> member.getClient().isBot())) return;

        Rac3Relay rules = party.getRelay().getRules();

        // A result needs a level, an opponent and every player seated.
        if (rules.getMap() == 0 || starting.size() < 2 || party.getSeats().size() != party.getPlayers()) {
            Log.debug("Result drop party=" + party.getCode() + " reason=incomplete-roster.");
            return;
        }

        tracker = new MatchTracker(party, party.getEpoch(), new MatchSettings(rules.getMap(), rules.getMode(), rules.getRules(), rules.getLimit(), rules.isIndividual()),
                outbox.getIssuer(), Clock.now(), result -> outbox.submit(result, starting));
    }

    /**
     * Closes the match and tells the hub about it. A room can end without its host first saying
     * it went back to staging.
     */

    public void finish() {
        synchronized (party) {
            stopVoting("STAGING_OR_CLOSE");
            endTracker();

            // Nothing was played since the last time.
            if (participants.isEmpty()) return;

            ServerRoom room = party.snapshot();
            long played = System.nanoTime() - startedAt;

            TelemetryController.logMatch(party, new CompletedMatch(party.getFamily(), room.map(), room.mode(), TimeUnit.NANOSECONDS.toMillis(played),
                    List.copyOf(participants.values())));

            // Only a real level with somebody else in it counts.
            if (participants.size() > 1 && room.map() >= Rac3Constants.FIRST_MAP && room.map() <= Rac3Constants.LAST_MAP) credit(played);

            starters.clear();
            hostActions.clear();
            participants.clear();
        }
    }

    /**
     * Counts a clean match for the players who stayed, and a loss for a host who just threw it away.
     * @param played How long the match ran, in nanoseconds.
     */

    private void credit(long played) {
        Set<String> clean = new HashSet<>();

        // Short games can incur a loss without unlocking free chat.
        if (played >= PartyConstants.CLEAN_MATCH_NANOS)
            for (Session member : party.getMembers())
                // Only who played from start to end earned it.
                if (starters.contains(member.getSubject()) && !member.isAway()) clean.add(member.getSubject());

        hostActions.values().removeIf(at -> Clock.now() - at > PartyConstants.HOST_ACTION_MILLIS);

        ServerModeration.local.getTrust().recordMatch(clean, hostActions.keySet());
    }

    /**
     * Goes back to staging, once everything that depends on the old state is done.
     */

    void returnToStaging() {
        state = MatchState.STAGING;
    }

    /**
     * Keeps a member in the list of who took part, even if it leaves early.
     * @param member The member.
     */

    void addParticipant(Session member) {
        // A match against bots alone counts for nobody.
        if (member.getClient().isBot()) return;

        participants.put(member.getId(), new MatchParticipant(member.getAccountId(), member.getName()));
    }

    /**
     * Lets a newcomer take part in the match and its votes.
     * @param session The session that joined.
     */

    void join(Session session) {
        // Only clients that check data take part in votes.
        if (integrity != null && session.getClient().hasDataChecks()) integrity.join();
    }

    /**
     * Forgets a leaving member's vote and records how it left the match.
     * @param session The session leaving.
     * @param reason How it left.
     */

    void leave(Session session, Participation reason) {
        // A host that walks out answers for the match it ends.
        if (reason == Participation.LEFT || reason == Participation.AWAY) noteHostAction(session, Clock.now());

        recordLeave(session, reason, Clock.now());
    }

    /**
     * Notes that a member's connection dropped while its slot waits.
     * @param member The member.
     * @param now The time, as Clock.now().
     */

    public void suspend(Session member, long now) {
        synchronized (party) {
            recordLeave(member, Participation.AWAY, now);
        }
    }

    /**
     * Takes a member out of the vote and the result.
     * @param member The member.
     * @param reason How it left.
     * @param now The time, as Clock.now().
     */

    private void recordLeave(Session member, Participation reason, long now) {
        // Its answer would no longer mean anything.
        if (integrity != null) integrity.leave(member);
        // The result tells who stayed to the end.
        if (tracker != null) tracker.leave(member, reason, now);
    }

    /**
     * Lets a member that came back report again.
     * @param session The session that resumed.
     */

    void resume(Session session) {
        // The result tells who stayed to the end.
        if (tracker != null) tracker.resume(session, Clock.now());
        // It has to be asked again on its new connection.
        if (integrity != null) integrity.leave(session);
    }

    /**
     * Records only what a host chose to do, never a removal by the server's operator or an idle
     * timeout.
     * @param actor The member who acted.
     * @param now The time, as Clock.now().
     */

    public void noteHostAction(Session actor, long now) {
        synchronized (party) {
            // Only a host in a running match can throw it.
            if (state != MatchState.STARTED || !party.isHost(actor)) return;

            // A guest has no key to hold it against.
            if (!actor.getPlayerKey().isEmpty()) hostActions.put(actor.getSubject(), now);
            // The result names the host that ended it.
            if (tracker != null) tracker.noteHostAction(actor, now);
        }
    }

    /**
     * Gives reporting authority to a new host.
     * @param session The new host.
     * @param epoch The new host's epoch.
     */

    void elect(Session session, int epoch) {
        // Without a tracker there is nothing to report.
        if (tracker != null) tracker.elect(session, epoch, Clock.now());
    }

    /**
     * Notes that a member's map is loaded, which shortens the first vote's deadline.
     * @param member The member.
     * @param now The time, as Clock.now().
     */

    public void ready(Session member, long now) {
        synchronized (party) {
            // The result waits for every map before it counts time.
            if (tracker != null) tracker.startPlaying(member, now);
            // Only a party with a live vote waits on map loads.
            if (integrity != null) integrity.ready(member, now);
        }
    }

    /**
     * Takes the host's report of the score.
     * @param sender The session reporting.
     * @param terminal Whether the report claims a final score.
     * @param data The report's bytes.
     * @return Whether it matched the current roster and what the relay carried.
     */

    public boolean observe(Session sender, boolean terminal, ByteBuffer data) {
        return observe(sender, terminal, data, Clock.now());
    }

    /**
     * Takes the host's report of the score as of a given time.
     * @param sender The session reporting.
     * @param terminal Whether the report claims a final score.
     * @param data The report's bytes.
     * @param now The receive time, as Clock.now().
     * @return Whether it matched the current roster and what the relay carried.
     */

    public boolean observe(Session sender, boolean terminal, ByteBuffer data, long now) {
        synchronized (party) {
            boolean accepted = tracker != null && party.getMembers().contains(sender) && tracker.isSeated(party.getSeats())
                    && tracker.observe(sender, terminal, data, now);

            // Stale or uncorroborated reports cannot silence another match.
            if (terminal && accepted) stopVoting("FINAL");

            return accepted;
        }
    }

    /**
     * Retires the pending vote without clearing the result being signed.
     * @param reason The boundary of the match that ended it.
     */

    public void stopVoting(String reason) {
        synchronized (party) {
            // Several end signals normally arrive for the same match.
            if (integrity == null) return;

            integrity = null;
            Log.info("Integrity stopped party=" + party.getCode() + " reason=" + reason + ".");
        }
    }

    /**
     * Hands in what is known of a result that got no final report.
     */

    void endTracker() {
        // Most matches have none.
        if (tracker != null) tracker.finishEarly(Clock.now());

        tracker = null;
    }

    /**
     * @return Whether a started match still takes newcomers, as the host last said.
     */

    public boolean isOpen() {
        return open;
    }

    /**
     * @return Where the match stands, as the host last said.
     */

    public MatchState getState() {
        return state;
    }

    /**
     * @return The vote on game data, or null. Only read under the party's lock.
     */

    public IntegrityRound getIntegrity() {
        return integrity;
    }

    /**
     * @return The result being signed, or null.
     */

    public MatchTracker getTracker() {
        return tracker;
    }

    /**
     * @return The signed match's id, or null. Telemetry reads it without the party's lock.
     */

    public UUID getResultId() {
        MatchTracker current = tracker;

        return current == null ? null : current.getId();
    }

    /**
     * @param open Whether a started match still takes newcomers.
     */

    void setOpen(boolean open) {
        this.open = open;
    }

    /**
     * @param integrity The vote to run, or null for none.
     */

    public void setIntegrity(IntegrityRound integrity) {
        this.integrity = integrity;
    }
}
