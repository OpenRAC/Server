package com.openrac.server.net.packets.game.out;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.moderation.GameModeration.Command;
import com.openrac.common.net.packets.model.moderation.ReportEvidence;
import com.openrac.common.system.constants.EvidenceConstants;
import com.openrac.server.database.moderation.ReportCase;
import com.openrac.server.system.constants.ModerationConstants;

import java.util.Base64;
import java.util.List;

/**
 * GAME_ADMIN DETAIL: one report with the messages, movement times and samples behind it.
 */

public final class ReportDetailPacket extends OutgoingPacket {
    /**
     * Writes a report.
     * @param report The report.
     */

    public ReportDetailPacket(ReportCase report) {
        super(Packets.GAME_ADMIN.ordinal(), Command.DETAIL.ordinal());

        writeInt(report.id());
        writeInt(report.source().observer());
        writeInt(report.source().subject());
        writeInt(report.source().generation());
        writeUnsignedByte(report.source().slot());

        writeUnsignedByte(report.traffic().size());
        for (int age : report.traffic()) writeShort((short) age);

        writeChat(report);

        byte[] samples = Base64.getDecoder().decode(report.states());

        writeUnsignedByte(samples.length / EvidenceConstants.ROW_BYTES);
        writeBytes(samples);
    }

    /**
     * Writes the messages the game can show, each with its age when the report was sent.
     * @param report The report.
     */

    private void writeChat(ReportCase report) {
        List<ReportEvidence> chat = report.getGameChat();

        writeUnsignedByte(chat.size());

        for (ReportEvidence message : chat) {
            byte[] line = Base64.getDecoder().decode(message.record());

            writeInt((int) Math.clamp(report.time() - message.time(), 0, ModerationConstants.EVIDENCE_WINDOW_MS));
            writeShort((short) line.length);
            writeBytes(line);
        }
    }
}
