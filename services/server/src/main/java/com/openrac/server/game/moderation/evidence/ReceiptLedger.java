package com.openrac.server.game.moderation.evidence;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.moderation.ReportEvidence;
import com.openrac.common.system.constants.SanctionConstants;
import com.openrac.common.utils.Clock;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.server.net.packets.model.PacketFields;
import com.openrac.server.system.constants.ModerationConstants;

import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

/**
 * The messages and room events one player received in the last two minutes, before its display
 * filter. A report may only cite what is in here, so nobody can make a message up. Never retain
 * audio.
 */

public final class ReceiptLedger {
    private final ArrayDeque<Entry> entries = new ArrayDeque<>();

    private int bytes; // The memory the entries are charged for.

    /**
     * Keeps a record the player received.
     * @param sender The session it came from.
     * @param chat Whether it is a message on screen, rather than a room event.
     * @param proof The record.
     */

    public void add(int sender, boolean chat, ReportEvidence proof) {
        add(sender, chat, proof, Clock.now());
    }

    /**
     * Keeps a record. Its own time is the calendar's, so expiry goes by when it was received.
     * @param sender The session it came from.
     * @param chat Whether it is a message on screen, rather than a room event.
     * @param proof The record.
     * @param received Elapsed milliseconds from Clock.now().
     */

    synchronized void add(int sender, boolean chat, ReportEvidence proof, long received) {
        expire(received);

        // The digest, the number and the times take memory too.
        int size = proof.record().isEmpty() ? ModerationConstants.EMPTY_RECORD_COST : proof.record().length() + ModerationConstants.RECORD_COST;

        // It alone would push everything else out.
        if (size > SanctionConstants.EVIDENCE_BYTES) return;

        while (bytes + size > SanctionConstants.EVIDENCE_BYTES) bytes -= entries.removeFirst().size();

        entries.addLast(new Entry(sender, chat, proof, size, received));
        bytes += size;
    }

    /**
     * Forgets records past the evidence window.
     * @param now Elapsed milliseconds from Clock.now().
     */

    public synchronized void expire(long now) {
        while (!entries.isEmpty() && now - entries.getFirst().received() >= ModerationConstants.EVIDENCE_WINDOW_MS)
            bytes -= entries.removeFirst().size();
    }

    /**
     * Reads an older client's references and finds the messages they name. Client-written text is
     * never evidence: each one needs a receipt in this player's own ledger.
     * @param sender The session the report is about.
     * @param payload The number of references, then each one's number and digest.
     * @param now Elapsed milliseconds from Clock.now().
     * @return The messages and the reported player's last room events, or null for a forged reference.
     */

    public synchronized List<ReportEvidence> match(int sender, InputBuffer payload, long now) {
        expire(now);

        int count = payload.readUnsignedByte();

        PacketFields.require(count <= SanctionConstants.MAX_EVIDENCE
                && payload.size() == count * (Long.BYTES + SanctionConstants.EVIDENCE_DIGEST_BYTES));

        List<ReportEvidence> selected = new ArrayList<>();
        Set<Long> seen = new HashSet<>();

        for (int i = 0; i < count; i++) {
            long id = payload.readLong();
            byte[] digest = new byte[SanctionConstants.EVIDENCE_DIGEST_BYTES];

            payload.buffer().get(digest);

            Entry entry = findMessage(id);

            // Somebody else's message, a repeated one, or an altered one.
            if (entry == null || entry.sender() != sender || !seen.add(id) || !hasDigest(entry, digest)) return null;

            selected.add(entry.proof());
        }

        addEvents(selected, sender, now);
        selected.sort(Comparator.comparingLong(ReportEvidence::id));

        return List.copyOf(selected);
    }

    /**
     * Reads the messages a report cites in full, and keeps those this player really received, with
     * the sender the server stamped on them.
     * @param payload The number of messages, then each one's number, length and bytes.
     * @param now Elapsed milliseconds from Clock.now().
     * @return The messages that match their receipts.
     */

    public synchronized List<ReportEvidence> matchLines(InputBuffer payload, long now) {
        expire(now);

        int count = payload.readUnsignedByte();

        PacketFields.require(count <= SanctionConstants.MAX_EVIDENCE);

        Set<Long> seen = new HashSet<>();
        List<ReportEvidence> selected = new ArrayList<>();

        for (int i = 0; i < count; i++) {
            long id = payload.readLong();
            int length = payload.readUnsignedShort();

            PacketFields.require(length > 0 && length <= ModerationConstants.MAX_CHAT_RECORD_BYTES && length <= payload.size());

            byte[] line = new byte[length];

            payload.buffer().get(line);

            String record = Base64.getEncoder().encodeToString(line);
            String digest = PlayerKeys.hash(record);
            Entry entry = findMessage(id);

            // An altered line is left out, the rest of the report stands.
            if (entry == null || !entry.proof().digest().equals(digest) || !seen.add(id)) continue;

            selected.add(new ReportEvidence(id, entry.proof().time(), digest, record));
        }

        return List.copyOf(selected);
    }

    /**
     * Adds the reported player's last room events, as far as there is room.
     * @param selected The messages so far.
     * @param sender The session the report is about.
     * @param now Elapsed milliseconds from Clock.now().
     */

    private void addEvents(List<ReportEvidence> selected, int sender, long now) {
        for (Entry entry : entries) {
            // Messages are only added when the report names them.
            if (entry.chat() || entry.sender() != sender || now - entry.received() > ModerationConstants.EVENT_WINDOW_MS) continue;

            // A report has room for a few receipts only.
            if (selected.size() < SanctionConstants.MAX_EVIDENCE) selected.add(entry.proof());
        }
    }

    /**
     * @param id A message's number.
     * @return Its entry, or null when this player never received it.
     */

    private Entry findMessage(long id) {
        return entries.stream().filter(entry -> entry.chat() && entry.proof().id() == id).findFirst().orElse(null);
    }

    /**
     * @param entry A message.
     * @param digest The digest a client sent.
     * @return Whether it is the message's own.
     */

    private static boolean hasDigest(Entry entry, byte[] digest) {
        return MessageDigest.isEqual(digest, HexFormat.of().parseHex(entry.proof().digest()));
    }

    /**
     * One record and its memory charge.
     * @param sender The session it came from.
     * @param chat Whether it is a message on screen.
     * @param proof The record.
     * @param size The bytes it is charged for.
     * @param received When this player got it, in elapsed milliseconds.
     */

    private record Entry(int sender, boolean chat, ReportEvidence proof, int size, long received) {}
}
