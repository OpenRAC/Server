package com.openrac.server.game.fairplay;

import com.openrac.common.model.fairplay.Evidence;
import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.system.constants.EvidenceConstants;
import com.openrac.common.utils.Clock;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.controllers.TelemetryController;
import com.openrac.server.game.moderation.ServerModeration;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.FairPlayConstants;

import java.util.Base64;
import java.util.List;

/**
 * One party's observations for review: traffic gaps, idle players and what players report of each
 * other. It never punishes anyone. All methods run under the party's lock.
 */

public final class Flags {
    private final ClaimLedger claims = new ClaimLedger();

    private TrafficGaps traffic = new TrafficGaps();
    private boolean detectIdle;
    private int generation; // Zero outside a match.

    /**
     * Configures optional idle observations.
     * @param detectIdle Whether to evaluate neutral input summaries.
     */

    public Flags(boolean detectIdle) {
        this.detectIdle = detectIdle;
    }

    /**
     * Asks capable players for activity summaries in this game.
     */

    public void enableIdle() {
        detectIdle = true;
    }

    /**
     * Starts a new game and tells the players. The acknowledgement also retires old submissions,
     * including on host migration.
     * @param next The new generation, or zero outside a match.
     * @param present The members now here.
     */

    public void reset(int next, List<Session> present) {
        generation = next;
        traffic = new TrafficGaps();
        claims.clear();

        for (Session member : present) {
            // Older clients do not take the packet.
            if (!isCapable(member)) continue;

            OutgoingPacket packet = new OutgoingPacket(Packets.INTEGRITY.ordinal(), Opcodes.Integrity.OBSERVE.ordinal());

            packet.writeInt(next);

            // A default server has no use for input summaries.
            if (detectIdle && next != 0) packet.writeUnsignedByte(1);

            member.send(packet);
        }
    }

    /**
     * Measures a console's movement, whichever way it arrived.
     * @param party The party.
     * @param session The console that moved.
     * @param map The map the settings name.
     * @param mode The mode the settings name.
     * @param now Monotonic nanoseconds.
     */

    public void movement(Party party, Session session, int map, int mode, long now) {
        // Only a running game on a multiplayer map has a steady stream.
        if (generation == 0 || !isMultiplayerMap(map) || session.isAway()) return;

        long gap = traffic.movement(session.getId(), now);

        // Most movement follows the last without a gap.
        if (gap > 0) emit(party, session, EvidenceConstants.GAP, "TRAFFIC_GAP", new Evidence(generation, FairPlayConstants.WHOLE_CONSOLE, map, mode, 0, 0, 0, gap, ""));
    }

    /**
     * Takes a player's report. Identities only come from the live connection and the validated
     * settings roster.
     * @param party The party.
     * @param sender The console reporting.
     * @param map The map the settings name.
     * @param mode The mode the settings name.
     * @param opcode The kind of report.
     * @param body The rest of the packet.
     * @param now Monotonic nanoseconds.
     */

    public void receive(Party party, Session sender, int map, int mode, int opcode, InputBuffer body, long now) {
        // The sender must play the game the report names.
        if (!isPlaying(party, sender) || !isGame(map, mode) || body.size() < Integer.BYTES || body.readInt() != generation) {
            drop(sender, FairPlayConstants.WHOLE_CONSOLE, "generation");
            return;
        }

        // An activity summary has one size.
        if (opcode == Opcodes.Integrity.ACTIVITY.ordinal() && body.size() == FairPlayConstants.ACTIVITY_BYTES) {
            receiveActivity(party, sender, map, mode, body, now);
            return;
        }

        // Nothing else is a report.
        if (opcode != Opcodes.Integrity.CLAIM.ordinal() || body.size() < FairPlayConstants.CLAIM_HEADER_BYTES) {
            drop(sender, FairPlayConstants.WHOLE_CONSOLE, "shape");
            return;
        }

        receiveClaim(party, sender, map, mode, PlayerClaim.read(body), now);
    }

    /**
     * Takes a console's summary of one player's recent input.
     * @param party The party.
     * @param sender The console.
     * @param map The map the settings name.
     * @param mode The mode the settings name.
     * @param body The slot, then whether it was active.
     * @param now Monotonic nanoseconds.
     */

    private void receiveActivity(Party party, Session sender, int map, int mode, InputBuffer body, long now) {
        int slot = body.readUnsignedByte();
        int active = body.readUnsignedByte();

        // A console only speaks for its own players.
        if (active > 1 || !isSeated(party.getSeats(), sender, slot)) {
            drop(sender, slot, "activity");
            return;
        }

        // Summaries nobody asked for are ignored.
        if (!detectIdle) return;

        long duration = traffic.activity(sender.getId(), slot, active == 1, now);

        // Only a long enough stretch is reported, once.
        if (duration > 0) emit(party, sender, EvidenceConstants.IDLE, "AFK", new Evidence(generation, slot, map, mode, 0, 0, 0, duration, ""));
    }

    /**
     * Takes a player's report of another.
     * @param party The party.
     * @param sender The console reporting.
     * @param map The map the settings name.
     * @param mode The mode the settings name.
     * @param claim The report.
     * @param now Monotonic nanoseconds.
     */

    private void receiveClaim(Party party, Session sender, int map, int mode, PlayerClaim claim, long now) {
        Session subject = findMember(party, claim.target());

        // Both must play in this game and see each other.
        if (subject == null || !isWitness(party, sender, subject, claim.slot()) || !claim.isFrom(map, mode)) {
            drop(sender, claim.slot(), "audience");
            return;
        }

        // The size must match the number of samples.
        if (!claim.isComplete()) {
            drop(sender, claim.slot(), "size");
            return;
        }

        // The samples must back the checks they name.
        if (!Evidence.isValid(claim.mask(), claim.samples())) {
            drop(sender, claim.slot(), "evidence");
            return;
        }

        boolean moving = subject.getEvidence().getMovement().isActive(generation, Clock.now());

        // Repeats and unsupported reports raise no second flag.
        if (!claims.add(sender, claim.target(), claim.mask(), moving, now)) return;

        long reporter = sender.getPlayerKey().isEmpty() ? 0 : sender.getAccountId();
        String samples = Base64.getEncoder().encodeToString(claim.samples());

        emit(party, subject, EvidenceConstants.CLAIM, Evidence.getChecks(claim.mask()).getFirst(),
                new Evidence(generation, claim.slot(), claim.overlay(), mode, reporter, sender.getId(), claim.mask(), 0, samples));
    }

    /**
     * Checks that one player can report another.
     * @param party The party.
     * @param sender The console reporting.
     * @param subject The console reported.
     * @param slot The slot reported.
     * @return Whether both play here, on different accounts.
     */

    private static boolean isWitness(Party party, Session sender, Session subject, int slot) {
        // Nobody reports themselves or a player who is not here.
        if (subject == sender || subject.isAway() || subject.getParty() != party) return false;
        // Older games only see the host, and the host sees everyone.
        if (!sender.hasAdminProtocol() && party.isHost(subject) == party.isHost(sender)) return false;
        // One account on two consoles is one player.
        if (sender.getAccountId() > 0 && sender.getAccountId() == subject.getAccountId()) return false;

        List<Party.Seat> seats = party.getSeats();

        return isSeated(seats, subject, slot) && isSeated(seats, sender, FairPlayConstants.WHOLE_CONSOLE);
    }

    /**
     * Records a flag for the staff, the telemetry and the log.
     * @param party The party.
     * @param target The console it is about.
     * @param source Who observed it.
     * @param reason What was observed.
     * @param evidence The details.
     */

    private static void emit(Party party, Session target, String source, String reason, Evidence evidence) {
        ServerModeration.local.getTrust().flag(target.getPlayerKey());
        TelemetryController.logFlag(target, party, source, reason, evidence);

        Log.info("Fair flag party=" + party.getCode() + " session=" + target.getId() + " client=" + party.getSlot(target)
                + " slot=" + evidence.slot() + " source=" + source + " reason=" + reason + " reporter=" + evidence.reporterSession() + ".");
    }

    /**
     * Logs a report that was ignored.
     * @param sender The console that sent it.
     * @param slot The slot it named, or -1.
     * @param reason Why.
     */

    private static void drop(Session sender, int slot, String reason) {
        Log.debug("Fair drop session=" + sender.getId() + " slot=" + slot + " reason=" + reason + ".");
    }

    /**
     * @param party The party.
     * @param id A session id.
     * @return The member with that id, or null.
     */

    private static Session findMember(Party party, int id) {
        return party.getMembers().stream().filter(member -> member.getId() == id).findFirst().orElse(null);
    }

    /**
     * @param host Current host.
     * @param now Monotonic nanoseconds.
     * @return Whether repeated gaps call for a new host.
     */

    public boolean unstable(Session host, long now) {
        return traffic.unstable(host.getId(), now);
    }

    /**
     * @param member Console selected by the host.
     * @param seats Current validated roster.
     * @param now Monotonic observation time in nanoseconds.
     * @return Whether every local player has recent sustained neutral input.
     */

    public boolean idle(Session member, List<Party.Seat> seats, long now) {
        int count = 0;

        for (Party.Seat seat : seats) {
            // A kick removes both players on a split console.
            if (seat.session() != member.getId()) continue;
            // One active or unreported seat rules out an idle label.
            if (!traffic.idle(member.getId(), seat.slot(), now)) return false;

            count++;
        }

        return count > 0 && count == member.getPlayers();
    }

    /**
     * @param party The party.
     * @param sender A console.
     * @return Whether it takes part in this party's running match and can report.
     */

    private boolean isPlaying(Party party, Session sender) {
        return isCapable(sender) && !sender.isAway() && sender.getParty() == party && generation != 0 && party.getState() == MatchState.STARTED;
    }

    /**
     * @param seats The validated roster.
     * @param member A console.
     * @param slot The slot, or -1 for any.
     * @return Whether the console has a player there.
     */

    private static boolean isSeated(List<Party.Seat> seats, Session member, int slot) {
        return seats.stream().anyMatch(seat -> seat.session() == member.getId() && (slot == FairPlayConstants.WHOLE_CONSOLE || seat.slot() == slot));
    }

    /**
     * @param map The map the settings name.
     * @param mode The mode the settings name.
     * @return Whether both belong to a multiplayer game.
     */

    private static boolean isGame(int map, int mode) {
        return isMultiplayerMap(map) && mode >= 0 && mode <= FairPlayConstants.LAST_MODE;
    }

    /**
     * @param map A map or overlay number.
     * @return Whether multiplayer games are played on it.
     */

    static boolean isMultiplayerMap(int map) {
        return map >= FairPlayConstants.FIRST_MAP && map <= FairPlayConstants.LAST_MAP;
    }

    /**
     * @param session A console.
     * @return Whether its game takes part in fair play.
     */

    private static boolean isCapable(Session session) {
        return session.getClient().hasExtension(CapabilityConstants.EXT_FAIRPLAY);
    }
}
