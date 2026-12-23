package com.openrac.server.controllers;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.moderation.ReportEvidence;
import com.openrac.common.net.packets.out.PartyPacket;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.server.game.session.Session;

import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Numbers messages and room events, and gives everybody who received one a receipt for it. A
 * report cites receipts, never text a client wrote.
 */

public final class EvidenceController {
    // Numbers start anywhere, so they never repeat after a restart.
    private static final AtomicLong nextId = new AtomicLong(new SecureRandom().nextLong());

    private EvidenceController() {}

    /**
     * Numbers a message once for all its recipients.
     * @param packet The message as the server sends it.
     * @param now The time in UTC milliseconds.
     * @return The record every recipient keeps.
     */

    public static ReportEvidence createRecord(byte[] packet, long now) {
        String body = Base64.getEncoder().encodeToString(packet);

        return new ReportEvidence(nextId.incrementAndGet(), now, PlayerKeys.hash(body), body);
    }

    /**
     * Gives a player the receipt for a message it is sent.
     * @param recipient The player.
     * @param sender The session that wrote it.
     * @param message The message's number in the chat.
     * @param proof The record.
     */

    public static void deliver(Session recipient, int sender, int message, ReportEvidence proof) {
        // Older clients cannot cite it, and an away one never sees it.
        if (!recipient.hasFilters() || recipient.isAway()) return;

        // A quick report can send just the receipt on any link.
        recipient.getEvidence().getReceipts().add(sender, true, proof);

        PartyPacket reference = new PartyPacket(Opcodes.Party.EVIDENCE);

        reference.writeInt(sender);
        reference.writeInt(message);
        reference.writeLong(proof.id());
        reference.writeBytes(HexFormat.of().parseHex(proof.digest()));
        recipient.send(reference);
    }

    /**
     * Notes a change in a room for everybody in it, without a name or a message.
     * @param audience The players in the room.
     * @param operation What happened.
     * @param session The session it is about.
     * @param value The new slot, host epoch or match state.
     */

    public static void logEvent(List<Session> audience, Opcodes.Party operation, int session, int value) {
        byte[] event = ByteBuffer.allocate(Byte.BYTES + 2 * Integer.BYTES).put((byte) operation.ordinal()).putInt(session).putInt(value).array();
        ReportEvidence proof = createRecord(event, System.currentTimeMillis());

        for (Session member : audience) {
            // The same players that keep messages.
            if (member.hasFilters() && !member.isAway()) member.getEvidence().getReceipts().add(session, false, proof);
        }
    }
}
