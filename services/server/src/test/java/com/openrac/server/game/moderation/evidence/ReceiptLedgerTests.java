package com.openrac.server.game.moderation.evidence;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutputBuffer;
import com.openrac.common.net.packets.model.moderation.ReportEvidence;
import com.openrac.common.utils.Clock;
import com.openrac.server.controllers.EvidenceController;
import com.openrac.server.game.moderation.Players;
import com.openrac.server.game.session.Session;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

/**
 * Which messages a report may cite: only those its author received, unaltered and in time.
 */

@DisplayName("Receipt ledger")
class ReceiptLedgerTests {
    @Test
    @DisplayName("Evidence is bound to recipient sender canonical bytes and time")
    void testEvidenceIsBoundToRecipientSenderCanonicalBytesAndTime() {
        ReceiptLedger ledger = new ReceiptLedger();
        ReportEvidence line = EvidenceController.createRecord(new byte[]{42, 0, 127}, 50);
        ReportEvidence event = EvidenceController.createRecord(new byte[]{1, 2, 3}, 1_900_000_000_000L);
        ledger.add(7, true, line, 50);
        ledger.add(7, false, event, 51);
        Assertions.assertNull(new ReceiptLedger().match(7, reference(line), 60));
        Assertions.assertNull(ledger.match(6, reference(line), 60));
        Assertions.assertNull(ledger.match(7, reference(event), 60));
        Assertions.assertNull(ledger.match(7, reference(line, line), 60));
        Assertions.assertNull(ledger.match(7, reference(new ReportEvidence(line.id(), 50, event.digest(), "")), 60));
        Assertions.assertThrows(BufferUnderflowException.class, () -> ledger.match(7, new InputBuffer(new byte[]{21}), 60));
        Assertions.assertEquals(List.of(line, event), ledger.match(7, reference(line), 60_051));
        Assertions.assertEquals(List.of(line), ledger.match(7, reference(line), 60_052));
        Assertions.assertNull(ledger.match(7, reference(line), 120_050));
        for (int i = 0; i < 100; i++) ledger.add(7, true, EvidenceController.createRecord(new byte[128], 130_000));
        ledger.add(7, true, EvidenceController.createRecord(new byte[8192], 130_000));
        Assertions.assertTrue(ledger.match(7, reference(), 130_000).isEmpty());
    }

    @Test
    @DisplayName("Modern evidence and tampering")
    void testModernEvidenceAndTampering() {
        Session recipient = Players.create("Listener", Players.PLAYER_KEY);
        OutputBuffer sent = new OutputBuffer();
        sent.writeUnsignedByte(20);
        for (int i = 0; i < 20; ++i) {
            byte[] data = new byte[139];
            data[0] = 17;
            data[4] = (byte)(i + 1);
            ReportEvidence line = EvidenceController.createRecord(data, 50);
            EvidenceController.deliver(recipient, i + 1, i, line);
            sent.writeLong(line.id());
            sent.writeShort((short)data.length);
            sent.writeBytes(data);
        }
        byte[] bytes = sent.toByteArray();
        Assertions.assertEquals(20, recipient.getEvidence().getReceipts().matchLines(new InputBuffer(bytes), 100).size());
        for (int i = 0; i < bytes.length; i += 11) {
            byte[] bad = Arrays.copyOf(bytes, i);
            Assertions.assertThrows(BufferUnderflowException.class, () -> recipient.getEvidence().getReceipts().matchLines(new InputBuffer(bad), 100));
        }
        bytes[20] ^= 1;
        Assertions.assertEquals(19, recipient.getEvidence().getReceipts().matchLines(new InputBuffer(bytes), 100).size());
        Assertions.assertTrue(new ReceiptLedger().matchLines(new InputBuffer(bytes), 100).isEmpty());
        Assertions.assertTrue(recipient.getEvidence().getReceipts().matchLines(new InputBuffer(bytes), Clock.now() + 120000).isEmpty());
    }

    private static InputBuffer reference(ReportEvidence... records) {
        ByteBuffer buffer = ByteBuffer.allocate(1 + records.length * 40);
        buffer.put((byte)records.length);
        for (ReportEvidence proof : records) buffer.putLong(proof.id()).put(HexFormat.of().parseHex(proof.digest()));
        return new InputBuffer(buffer.flip());
    }
}
