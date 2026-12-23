package com.openrac.server.moderation;

import com.openrac.fairplay.Evidence;
import com.openrac.identity.PlayerKeys;
import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.GameModeration;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.net.packets.out.PartyPacket;
import com.openrac.server.Session;
import com.openrac.server.moderation.ModerationStore.Case;
import com.openrac.server.party.Party;
import com.openrac.utils.Clock;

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
    private final ArrayDeque<Seal> seals = new ArrayDeque<>();
    private final ArrayDeque<Traffic> traffic = new ArrayDeque<>();
    /** An observation paired with the matching movement. */
    private record Seal(long time, int generation, int sender, int slot, String hash, Traffic forwarded) {}
    /** The first relayed movement in each second. */
    private record Traffic(long time, int generation, String hash) {}
    private int bytes;

    /** One retained recipient record and its memory charge. */

    private record Entry(int sender, boolean chat, Admin.Evidence proof, int size, long received) {}

    /**
     * Retires records past their evidence window.
     * @param now Elapsed milliseconds from Clock.now().
     */

    public synchronized void expire(long now) {
        // The associated movement may precede its observation by two seconds.
        while (!seals.isEmpty() && now - seals.getFirst().time >= 118_000) seals.removeFirst();
        while (!traffic.isEmpty() && now - traffic.getFirst().time >= 120_000) traffic.removeFirst();
        while (!ledger.isEmpty() && now - ledger.getFirst().received >= 120_000) bytes -= ledger.removeFirst().size;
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
        add(sender, chat, proof, Clock.now());
    }

    /** Keep the civil timestamp for the report and an independent receipt time for expiry. */
    synchronized void add(int sender, boolean chat, Admin.Evidence proof, long received) {
        expire(received);
        /* Base64 is ASCII. Account for the digest, id, timestamps and JSON framing as well. */
        int size = proof.record().isEmpty() ? 80 : proof.record().length() + 192;
        if (size > NetworkConstants.EVIDENCE_BYTES) return;
        while (bytes + size > NetworkConstants.EVIDENCE_BYTES) bytes -= ledger.removeFirst().size;
        ledger.addLast(new Entry(sender, chat, proof, size, received));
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
        // Quick reports can send just a receipt on any link.
        recipient.reports.add(sender, true, proof);
        PartyPacket reference = new PartyPacket(Opcodes.Party.EVIDENCE);
        reference.writeInt(sender);
        reference.writeInt(message);
        reference.writeLong(proof.id());
        reference.writeBytes(HexFormat.of().parseHex(proof.digest()));
        recipient.send(reference);
    }

    /** Keep attributed client complaints separate from independently measured server drops. */

    static boolean relayFlag(Session reporter, InputBuffer in) {
        GameAdmin.require(in.size() == 5);
        int id = in.readInt(), channel = in.readUnsignedByte();
        Party party = reporter.getParty();
        if (party == null || reporter.isAway() || reporter.getId() == id) return false;
        Session player = GameAdmin.target(reporter, id);
        if (player == null || player.isAway()) return false;
        com.openrac.server.hub.Telemetry.refuse(player, "PEER_INVALID_RELAY", "FROM_" + reporter.getId() + "_CHANNEL_" + channel);
        return true;
    }

    /**
     * Hashes the first admitted movement of each second.
     * @param generation Active match generation.
     * @param payload Accepted relay body.
     * @param now Elapsed milliseconds from Clock.now().
     */

    public synchronized void movement(int generation, byte[] payload, long now) {
        if (!traffic.isEmpty() && traffic.getLast().time / 1000 == now / 1000 && traffic.getLast().generation == generation) return;
        expire(now);
        if (traffic.size() >= 120) traffic.removeFirst();
        traffic.add(new Traffic(now, generation, digest(payload)));
    }

    /**
     * @param generation Active match generation.
     * @param now Elapsed milliseconds from Clock.now().
     * @return Whether the server saw recent movement from this player.
     */

    public synchronized boolean witnessed(int generation, long now) {
        return !traffic.isEmpty() && traffic.getLast().generation == generation && now - traffic.getLast().time <= 60_000;
    }

    private static String digest(byte[] payload) {
        return PlayerKeys.hash(Base64.getEncoder().encodeToString(payload)).substring(0, 32);
    }

    /** A sample represents the reporter's simulation, so bind it to their session before the report. */
    void seal(Session reporter, InputBuffer in) {
        GameAdmin.require(in.size() == 29);
        int generation = in.readInt(), sender = in.readInt(), slot = in.readUnsignedByte();
        GameAdmin.require(in.readUnsignedShort() == 0);
        Party party = reporter.getParty();
        if (party == null || sender == reporter.getId() || generation == 0 || generation != party.generation()
                || party.seats().stream().noneMatch(s -> s.session() == sender && s.slot() == slot)) return;
        Session subject = GameAdmin.target(reporter, sender);
        if (subject == null) return;

        long now = Clock.now();
        Traffic forwarded = subject.reports.recent(generation, now);
        // Pair the observation with the server's contemporaneous relay digest.
        if (forwarded == null) return;

        synchronized (this) {
            expire(now);
            if (seals.size() >= 2880) seals.removeFirst();
            seals.add(new Seal(now, generation, sender, slot, digest(in.readRemainingBytes()), forwarded));
        }
    }

    private synchronized Traffic recent(int generation, long now) {
        Traffic last = traffic.peekLast();
        return last != null && last.generation == generation && now - last.time <= 2000 ? last : null;
    }

    /** Return only observations with both a prior commitment and independent relay traffic. */

    private synchronized String samples(int generation, int sender, int slot, byte[] rows, long now, List<Traffic> stream) {
        ByteBuffer accepted = ByteBuffer.allocate(rows.length);
        Set<Seal> used = new HashSet<>();
        int previous = 60001;
        for (int i = 0; i < rows.length; i += Evidence.ROW) {
            int age = Short.toUnsignedInt(ByteBuffer.wrap(rows).getShort(i));
            int vehicle = rows[i + 11] & 255;
            GameAdmin.require(age < previous && (rows[i + 10] & 255) <= 15 && (vehicle <= 3 || vehicle == 255)
                    && (rows[i + 13] & 255) < 64 && (rows[i + 19] & 255) <= 15);
            previous = age;
            long when = now - age;
            String hash = digest(java.util.Arrays.copyOfRange(rows, i + 2, i + Evidence.ROW));
            Seal seal = seals.stream().filter(s -> s.generation == generation && s.sender == sender && s.slot == slot
                    && Math.abs(s.time - when) <= 2000 && hash.equals(s.hash) && !used.contains(s)).findFirst().orElse(null);
            if (seal != null && Math.abs(seal.forwarded.time - when) <= 2000 && stream.contains(seal.forwarded)) {
                used.add(seal);
                accepted.put(rows, i, Evidence.ROW);
            }
        }
        return Base64.getEncoder().encodeToString(java.util.Arrays.copyOf(accepted.array(), accepted.position()));
    }

    /** Chat2, including the server-stamped sender and the full original message header. */
    synchronized List<Admin.Evidence> lines(InputBuffer in, long now) {
        expire(now);
        int count = in.readUnsignedByte();
        GameAdmin.require(count <= NetworkConstants.MAX_EVIDENCE);
        Set<Long> seen = new HashSet<>();
        List<Admin.Evidence> selected = new ArrayList<>();
        while (count-- > 0) {
            long id = in.readLong();
            int length = in.readUnsignedShort();
            GameAdmin.require(length > 0 && length <= 512 && length <= in.size());
            byte[] data = new byte[length];
            in.buffer().get(data);
            String record = Base64.getEncoder().encodeToString(data);
            String hash = PlayerKeys.hash(record);
            Entry entry = ledger.stream().filter(e -> e.chat && e.proof.id() == id && e.proof.digest().equals(hash)).findFirst().orElse(null);
            if (entry != null && seen.add(id)) selected.add(new Admin.Evidence(id, entry.proof.time(), hash, record));
        }
        return List.copyOf(selected);
    }

    boolean submit(Session reporter, InputBuffer in) {
        return submit(reporter, in, ModerationStore.local);
    }

    boolean submit(Session reporter, InputBuffer in, ModerationStore store) {
        int id = in.readInt(), reason = in.readUnsignedByte(), share = in.readUnsignedByte();
        GameAdmin.require(reason < GameModeration.Reason.values().length && share <= 1);
        Subscriptions.Source recipient = share == 1 ? Subscriptions.destination(GameAdmin.text(in, 64, false)) : null;
        if (share == 1 && recipient == null) return false;
        String note = GameAdmin.text(in, 256, true);
        Session player = GameAdmin.target(reporter, id);
        if (player == null || (GameAdmin.powers(reporter, player) & (1 << ModerationStore.REPORT)) == 0) return false;
        long now = Clock.now();
        List<Admin.Evidence> selected = lines(in, now);
        Party party = reporter.getParty();
        int generation = in.readInt(), slot = in.readUnsignedByte(), count = in.readUnsignedByte();
        GameAdmin.require(count <= 60 && in.size() == count * Evidence.ROW && (count == 0 || slot < 24));
        List<Traffic> stream = List.of();
        String states = "";
        if (count > 0 && generation != 0 && party != null && generation == party.generation()
                && party.seats().stream().anyMatch(s -> s.slot() == slot && s.session() == id)) {
            synchronized (player.reports) {
                stream = player.reports.traffic.stream().filter(t -> t.generation == generation && now - t.time <= 62_000).toList();
            }
            states = samples(generation, id, slot, in.readRemainingBytes(), now, stream);
        }
        String from = ModerationStore.identity(reporter), to = ModerationStore.identity(player);
        String group = (party == null ? from : party.reportGroup()) + "/" + to;
        // Only the times leave the two-minute traffic ledger.
        List<Integer> trace = stream.stream().map(t -> (int)Math.clamp(now - t.time, 0, 62000)).toList();
        ModerationStore.Source source = new ModerationStore.Source(reporter.getId(), id, states.isEmpty() ? 0 : generation, states.isEmpty() ? 255 : slot);
        Case report = new Case(0, group, from, to, reporter.getName(), player.getName(), reason, note, System.currentTimeMillis(), selected, states, source, trace, share == 1);
        if (!store.submit(report, reporter, player)) return false;
        if (report.share()) Subscriptions.forward(report, recipient);
        return true;
    }

    static boolean references(Session reporter, Session player, String reason, List<Admin.Evidence> evidence) {
        String from = ModerationStore.identity(reporter), to = ModerationStore.identity(player);
        if (from.equals(to)) return false;
        Party party = reporter.getParty();
        String group = (party == null ? from : party.reportGroup()) + "/" + to;
        ModerationStore.Source source = new ModerationStore.Source(reporter.getId(), player.getId(), 0, 255);
        Case report = new Case(0, group, from, to, reporter.getName(), player.getName(), GameModeration.Reason.OTHER.ordinal(),
                reason, System.currentTimeMillis(), evidence, "", source, List.of(), false);
        return ModerationStore.local.submit(report, reporter, player);
    }

    static boolean detail(Session viewer, int id) {
        Case report = ModerationStore.local.pending().stream().filter(c -> c.id() == id).findFirst().orElse(null);
        if (report == null) return false;
        viewer.send(detailPacket(report));
        return true;
    }

    static List<Admin.Evidence> gameChat(Case report) {
        // Only the API can display events and whispers.
        return report.chat().stream().filter(item -> {
            byte[] line = Base64.getDecoder().decode(item.record());
            return line.length >= 12 && line[0] == Packets.CHAT2.ordinal();
        }).toList();
    }

    static OutgoingPacket detailPacket(Case report) {
        OutgoingPacket out = new OutgoingPacket(Packets.GAME_ADMIN.ordinal(), GameModeration.Command.DETAIL.ordinal());
        out.writeInt(report.id());
        out.writeInt(report.source().observer());
        out.writeInt(report.source().subject());
        out.writeInt(report.source().generation());
        out.writeUnsignedByte(report.source().slot());
        out.writeUnsignedByte(report.traffic().size());
        for (int age : report.traffic()) out.writeShort((short) age);
        List<Admin.Evidence> chat = gameChat(report);
        out.writeUnsignedByte(chat.size());
        for (Admin.Evidence record : chat) {
            byte[] line = Base64.getDecoder().decode(record.record());
            out.writeInt((int)Math.clamp(report.time() - record.time(), 0, 120000));
            out.writeShort((short)line.length);
            out.writeBytes(line);
        }
        byte[] bytes = Base64.getDecoder().decode(report.states());
        out.writeUnsignedByte(bytes.length / Evidence.ROW);
        out.writeBytes(bytes);
        return out;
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
            if (!entry.chat && entry.sender == sender && now - entry.received <= 60_000 && selected.size() < NetworkConstants.MAX_EVIDENCE)
                selected.add(entry.proof);
        }
        selected.sort(java.util.Comparator.comparingLong(Admin.Evidence::id));
        return List.copyOf(selected);
    }
}
