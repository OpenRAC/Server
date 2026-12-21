package com.openrac.server.moderation;

import com.openrac.identity.PlayerKeys;
import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.out.PartyPacket;
import com.openrac.server.Session;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/** Recipient-local receipts for canonical records before the display filter. Never retain audio. */
public final class Reports {
    private static final AtomicLong ids = new AtomicLong(new java.security.SecureRandom().nextLong());
    private final ArrayDeque<Entry> ledger = new ArrayDeque<>();
    private int bytes;

    /** One retained recipient record and its memory charge. */

    private record Entry(int sender, boolean chat, Admin.Evidence proof, int size) {}

    /**
     * Retires records past their evidence window.
     * @param now Current UTC milliseconds.
     */

    public synchronized void expire(long now) {
        while (!ledger.isEmpty() && now - ledger.getFirst().proof.time() >= 120_000) bytes -= ledger.removeFirst().size;
    }

    /** One id and digest for every recipient of the same CHAT2 frame. */
    public static Admin.Evidence record(byte[] packet, long now) {
        String body = Base64.getEncoder().encodeToString(packet);
        return new Admin.Evidence(ids.incrementAndGet(), now, PlayerKeys.hash(body), body);
    }

    /**
     * Retains a delivered record within this recipient's budget.
     * @param sender Source session.
     * @param chat Whether this is a displayed message.
     * @param proof Canonical receipt.
     */

    public synchronized void add(int sender, boolean chat, Admin.Evidence proof) {
        expire(proof.time());
        /* Base64 is ASCII. Account for the digest, id, timestamps and JSON framing as well. */
        int size = proof.record().length() + 192;
        if (size > NetworkConstants.EVIDENCE_BYTES) return;
        while (bytes + size > NetworkConstants.EVIDENCE_BYTES) bytes -= ledger.removeFirst().size;
        ledger.addLast(new Entry(sender, chat, proof, size));
        bytes += size;
    }

    /** Capture the server-observed change once, without recording a name or chat in telemetry. */
    public static void event(List<Session> audience, Opcodes.Party op, int session, int value) {
        Admin.Evidence event = record(ByteBuffer.allocate(9).put((byte)op.ordinal()).putInt(session).putInt(value).array(), System.currentTimeMillis());
        for (Session peer : audience) if (peer.filters() && !peer.isAway()) peer.reports.add(session, false, event);
    }

    /**
     * Sends a chat receipt only to its actual recipient.
     * @param recipient Destination session.
     * @param sender Source session id.
     * @param message Chat message id.
     * @param proof Canonical receipt.
     */

    public static void forward(Session recipient, int sender, int message, Admin.Evidence proof) {
        if (!recipient.filters() || recipient.isAway()) return;
        recipient.reports.add(sender, true, proof);
        PartyPacket reference = new PartyPacket(Opcodes.Party.EVIDENCE);
        reference.writeInt(sender);
        reference.writeInt(message);
        reference.writeLong(proof.id());
        reference.writeBytes(HexFormat.of().parseHex(proof.digest()));
        recipient.send(reference);
    }

    /** Never accept client-authored text as evidence. Require a receipt in this exact audience. */
    public synchronized List<Admin.Evidence> match(int sender, InputBuffer in, long now) {
        expire(now);
        int count = in.readUnsignedByte();
        if (count > NetworkConstants.MAX_EVIDENCE || in.size() != count * (Long.BYTES + NetworkConstants.EVIDENCE_DIGEST_BYTES)) throw new BufferUnderflowException();
        List<Admin.Evidence> selected = new ArrayList<>();
        Set<Long> seen = new HashSet<Long>();
        while (count-- > 0) {
            long id = in.readLong();
            byte[] digest = new byte[NetworkConstants.EVIDENCE_DIGEST_BYTES];
            in.buffer().get(digest);
            Entry entry = ledger.stream().filter(e -> e.chat && e.sender == sender && e.proof.id() == id).findFirst().orElse(null);
            if (entry == null || !seen.add(id) || !MessageDigest.isEqual(digest, HexFormat.of().parseHex(entry.proof.digest()))) return null;
            selected.add(entry.proof);
        }
        for (Entry entry : ledger) {
            if (!entry.chat && entry.sender == sender && now - entry.proof.time() <= 60_000 && selected.size() < NetworkConstants.MAX_EVIDENCE)
                selected.add(entry.proof);
        }
        selected.sort(java.util.Comparator.comparingLong(Admin.Evidence::id));
        return List.copyOf(selected);
    }
}
