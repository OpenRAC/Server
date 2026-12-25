package com.openrac.server.controllers;

import com.openrac.common.net.packets.model.moderation.GameModeration.Action;
import com.openrac.common.net.packets.model.moderation.GameModeration.Reason;
import com.openrac.common.net.packets.model.moderation.ReportEvidence;
import com.openrac.common.utils.Clock;
import com.openrac.server.database.moderation.ReportCase;
import com.openrac.server.database.moderation.ReportSource;
import com.openrac.server.game.moderation.AdminPowers;
import com.openrac.server.game.moderation.BanListSource;
import com.openrac.server.game.moderation.ReportSharing;
import com.openrac.server.game.moderation.ServerModeration;
import com.openrac.server.game.moderation.SubjectKeys;
import com.openrac.server.game.moderation.evidence.MovementTrace.Movement;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.ModerationConstants;

import java.util.List;

/**
 * Takes players' reports, together with what the server itself saw of the match.
 */

public final class ReportController {
    private ReportController() {}

    /**
     * Seals what a player's game saw of another one, ahead of any report. A sample shows the
     * reporter's own simulation, so it is bound to its session and to what the server relayed.
     * @param reporter The player.
     * @param generation The match it says it is in.
     * @param sender The session the sample shows.
     * @param slot That player's game slot.
     * @param sample The sample.
     */

    public static void sealSample(Session reporter, int generation, int sender, int slot, byte[] sample) {
        // Nobody reports themselves.
        if (sender == reporter.getId() || !isSeated(reporter.getParty(), generation, sender, slot)) return;

        Session subject = RoleController.findMember(reporter, sender);

        // The sender already left.
        if (subject == null) return;

        long now = Clock.now();
        Movement movement = subject.getEvidence().getMovement().findRecent(generation, now);

        // The server must have relayed a movement at the same time.
        if (movement != null) reporter.getEvidence().getSamples().add(generation, sender, slot, sample, movement, now);
    }

    /**
     * Notes that a player's game refused another one's messages. These complaints stay apart from
     * the drops the server measures itself.
     * @param reporter The player.
     * @param id The session it complains about.
     * @param channel The channel the message came on.
     * @return Whether it was noted.
     */

    public static boolean flagRelay(Session reporter, int id, int channel) {
        // Only players of one party relay to each other.
        if (reporter.getParty() == null || reporter.isAway() || reporter.getId() == id) return false;

        Session player = RoleController.findMember(reporter, id);

        // Nobody can report a player who is not here.
        if (player == null || player.isAway()) return false;

        TelemetryController.logRefusal(player, "PEER_INVALID_RELAY", "FROM_" + reporter.getId() + "_CHANNEL_" + channel);
        return true;
    }

    /**
     * Finds the player a report is about.
     * @param reporter The player reporting.
     * @param id The session it names.
     * @return The player, or null when it is not around or may not be reported.
     */

    public static Session findSubject(Session reporter, int id) {
        Session player = RoleController.findMember(reporter, id);

        return player != null && AdminPowers.find(reporter, player).contains(Action.REPORT) ? player : null;
    }

    /**
     * Queues a report from the game's menu.
     * @param moderation Where it is queued.
     * @param reporter The player reporting.
     * @param player The reported player.
     * @param statement What the reporter wrote and picked.
     * @param samples The samples its game sent along.
     * @return Whether it was taken.
     */

    public static boolean submit(ServerModeration moderation, Session reporter, Session player, Statement statement, Samples samples) {
        long now = Clock.now();
        List<Movement> movements = List.of();
        String states = "";

        // Samples of another match say nothing about this one.
        if (samples.rows().length > 0 && isSeated(reporter.getParty(), samples.generation(), player.getId(), samples.slot())) {
            movements = player.getEvidence().getMovement().getMovements(samples.generation(), now);
            states = reporter.getEvidence().getSamples().verify(samples.generation(), player.getId(), samples.slot(), samples.rows(), movements, now);
        }

        // Without a sample that holds up, the report names no match.
        ReportSource source = states.isEmpty() ? ReportSource.withoutSamples(reporter.getId(), player.getId())
                : new ReportSource(reporter.getId(), player.getId(), samples.generation(), samples.slot());

        // Only the times leave the two-minute trace.
        List<Integer> traffic = movements.stream()
                .map(movement -> (int) Math.clamp(now - movement.time(), 0, ModerationConstants.TRACE_WINDOW_MS))
                .toList();

        ReportCase report = createCase(reporter, player, statement, states, source, traffic);

        // One case per player and game, and the queue has an end.
        if (!moderation.submitReport(report, reporter, player)) return false;

        ReportSharing.forward(report, statement.recipient());
        return true;
    }

    /**
     * Queues a report from an older client, which names messages instead of sending them.
     * @param reporter The player reporting.
     * @param player The reported player.
     * @param note What the reporter wrote.
     * @param chat The messages.
     * @return Whether it was taken.
     */

    public static boolean submitReferences(Session reporter, Session player, String note, List<ReportEvidence> chat) {
        // A second console of the same player is still the player.
        if (SubjectKeys.ofPlayer(reporter).equals(SubjectKeys.ofPlayer(player))) return false;

        Statement statement = new Statement(Reason.OTHER, note, chat, null);
        ReportSource source = ReportSource.withoutSamples(reporter.getId(), player.getId());

        return ServerModeration.local.submitReport(createCase(reporter, player, statement, "", source, List.of()), reporter, player);
    }

    /**
     * Puts a report together.
     * @param reporter The player reporting.
     * @param player The reported player.
     * @param statement What the reporter wrote and picked.
     * @param states The samples that hold up, in Base64.
     * @param source The sessions and match it is about.
     * @param traffic How long ago each relayed movement was, in milliseconds.
     * @return The case, without a number yet.
     */

    private static ReportCase createCase(Session reporter, Session player, Statement statement, String states, ReportSource source, List<Integer> traffic) {
        String from = SubjectKeys.ofPlayer(reporter);
        String target = SubjectKeys.ofPlayer(player);
        Party party = reporter.getParty();
        String group = (party == null ? from : party.getReportGroup()) + "/" + target;

        return new ReportCase(0, group, from, target, reporter.getName(), player.getName(), statement.reason().ordinal(), statement.note(),
                System.currentTimeMillis(), statement.chat(), states, source, traffic, statement.recipient() != null);
    }

    /**
     * Tells whether a session plays the slot a sample shows.
     * @param party The reporter's party, or null.
     * @param generation The match the sample is from.
     * @param session The session it shows.
     * @param slot The slot it shows.
     * @return Whether the running match has that player there.
     */

    private static boolean isSeated(Party party, int generation, int session, int slot) {
        // Zero is no match at all.
        if (party == null || generation == 0 || generation != party.getRelay().getMovement().getGeneration()) return false;

        return party.getSeats().stream().anyMatch(seat -> seat.session() == session && seat.slot() == slot);
    }

    /**
     * What a reporter wrote and picked.
     * @param reason Why it reports the player.
     * @param note What it wrote.
     * @param chat The messages it picked, as far as they match its receipts.
     * @param recipient The ban list it agreed to share the report with, or null.
     */

    public record Statement(Reason reason, String note, List<ReportEvidence> chat, BanListSource recipient) {}

    /**
     * What a reporter's game saw of the player.
     * @param generation The match.
     * @param slot The player's game slot.
     * @param rows The samples, oldest first.
     */

    public record Samples(int generation, int slot, byte[] rows) {}
}
