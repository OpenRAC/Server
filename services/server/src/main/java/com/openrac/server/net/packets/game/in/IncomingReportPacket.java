package com.openrac.server.net.packets.game.in;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.moderation.GameModeration.Reason;
import com.openrac.common.net.packets.model.moderation.GameModeration.Submission;
import com.openrac.common.net.packets.model.moderation.ReportEvidence;
import com.openrac.common.system.constants.EvidenceConstants;
import com.openrac.common.utils.Clock;
import com.openrac.server.controllers.GameAdminController;
import com.openrac.server.controllers.ReportController;
import com.openrac.server.game.moderation.BanListSource;
import com.openrac.server.game.moderation.ReportSharing;
import com.openrac.server.game.moderation.ServerModeration;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.PacketFields;
import com.openrac.server.system.constants.ModerationConstants;

import java.util.List;

/**
 * REPORT: what a player's game sees of the others, and the reports the player makes of them.
 */

public final class IncomingReportPacket extends IncomingMenuPacket {
    private final ServerModeration moderation;

    /**
     * Creates the packet, limited like samples are.
     */

    public IncomingReportPacket() {
        this(ServerModeration.local);
    }

    /**
     * Creates the packet with its own queue.
     * @param moderation Where the reports go.
     */

    IncomingReportPacket(ServerModeration moderation) {
        super(Connection::getReportLimit);

        this.moderation = moderation;
    }

    /**
     * Reads the kind of submission and runs it.
     * @param connection The connection that sent it.
     * @param reporter The player.
     * @param payload The packet's payload.
     */

    @Override
    protected void receive(Connection connection, Session reporter, InputBuffer payload) {
        int kind = payload.readUnsignedByte();

        PacketFields.require(kind < Submission.values().length);

        switch (Submission.values()[kind]) {
            case SAMPLE -> sealSample(reporter, payload);
            case RELAY -> {
                // Complaints share the budget of the menu's other requests.
                if (connection.getAdmissionLimit().take()) flagRelay(reporter, payload);
            }
            case MANUAL -> {
                // A report over the limit gets no answer at all.
                if (connection.getAdmissionLimit().take())
                    GameAdminController.sendReceipt(reporter, isPresent(reporter) && submit(reporter, payload));
            }
        }
    }

    /**
     * Reads a sample of another player: the match, the session, its slot and one row.
     * @param reporter The player whose game took it.
     * @param payload The rest of the packet.
     */

    static void sealSample(Session reporter, InputBuffer payload) {
        PacketFields.require(payload.size() == 2 * Integer.BYTES + Byte.BYTES + EvidenceConstants.ROW_BYTES);

        int generation = payload.readInt();
        int sender = payload.readInt();
        int slot = payload.readUnsignedByte();

        // A sample is sealed the moment it is taken.
        PacketFields.require(payload.readUnsignedShort() == 0);

        ReportController.sealSample(reporter, generation, sender, slot, payload.readRemainingBytes());
    }

    /**
     * Reads a complaint about a message the game refused.
     * @param reporter The player whose game refused it.
     * @param payload The rest of the packet.
     * @return Whether it was noted.
     */

    static boolean flagRelay(Session reporter, InputBuffer payload) {
        PacketFields.require(payload.size() == Integer.BYTES + Byte.BYTES);

        return ReportController.flagRelay(reporter, payload.readInt(), payload.readUnsignedByte());
    }

    /**
     * Reads a report the player made. One that cannot be taken is not read to its end.
     * @param reporter The player.
     * @param payload The rest of the packet.
     * @return Whether it was taken.
     */

    boolean submit(Session reporter, InputBuffer payload) {
        int id = payload.readInt();
        int reason = payload.readUnsignedByte();

        PacketFields.require(reason < Reason.values().length);

        boolean shared = PacketFields.readFlag(payload);
        String issuer = shared ? PacketFields.readText(payload, ModerationConstants.MAX_ISSUER_BYTES, false) : "";
        BanListSource recipient = shared ? ReportSharing.findRecipient(issuer) : null;

        // The list the player agreed to is gone, so ask it again.
        if (shared && recipient == null) return false;

        String note = PacketFields.readText(payload, ModerationConstants.MAX_NOTE_BYTES, true);
        Session player = ReportController.findSubject(reporter, id);

        // Nobody can report a player they never met.
        if (player == null) return false;

        List<ReportEvidence> chat = reporter.getEvidence().getReceipts().matchLines(payload, Clock.now());
        ReportController.Statement statement = new ReportController.Statement(Reason.values()[reason], note, chat, recipient);

        return ReportController.submit(moderation, reporter, player, statement, readSamples(payload));
    }

    /**
     * Reads the samples behind a report.
     * @param payload The rest of the packet.
     * @return The samples, without rows when there are none.
     */

    private static ReportController.Samples readSamples(InputBuffer payload) {
        int generation = payload.readInt();
        int slot = payload.readUnsignedByte();
        int count = payload.readUnsignedByte();

        PacketFields.require(count <= ModerationConstants.MAX_REPORTED_SAMPLES && payload.size() == count * EvidenceConstants.ROW_BYTES);
        PacketFields.require(count == 0 || slot < ModerationConstants.MAX_SAMPLE_SLOTS);

        return new ReportController.Samples(generation, slot, payload.readRemainingBytes());
    }
}
