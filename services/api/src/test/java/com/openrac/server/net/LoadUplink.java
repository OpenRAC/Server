package com.openrac.server.net;

import com.openrac.common.system.constants.NetworkConstants;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;

/**
 * The datagrams between one player and the server, in the longer form or the short one: what he has
 * to send again until the server confirms it, and what the server's own datagrams hold.
 */

final class LoadUplink {
    private static final long OLDEST = 500_000_000L; // Nanoseconds. The game repeats nothing older.
    private static final long UNANSWERED = 250_000_000L; // This long without a new ack, TCP helps.
    private static final int SHORTER = 10; // Bytes a short sample saves.

    private final boolean compact;
    private final Deque<LoadHistory.Sent> unconfirmed = new ArrayDeque<>();

    private Map<Integer, Integer> seats = Map.of(); // By session.
    private int generation;
    private int wanted; // The seats whose movement is to come at the full rate.
    private int acked; // The last sequence the server confirmed.
    private long answered; // When that last moved.

    /**
     * @param compact Whether to write the short form.
     */

    LoadUplink(boolean compact) {
        this.compact = compact;
    }

    /**
     * Begins a match.
     * @param generation Its movement generation.
     * @param seats Everybody's seat, by session.
     * @param wanted The seats whose movement matters.
     */

    void open(int generation, Map<Integer, Integer> seats, int wanted) {
        this.generation = generation;
        this.seats = seats;
        this.wanted = wanted;
    }

    /**
     * @param sample The newest sample.
     * @param now The time.
     */

    void add(LoadHistory.Sent sample, long now) {
        // With nothing to confirm the server has no answer to give.
        if (unconfirmed.isEmpty()) answered = now;

        unconfirmed.removeIf(old -> old.isReplacedBy(sample) || now - old.time() > OLDEST);
        unconfirmed.add(sample);

        // The game has only one repeat window.
        if (unconfirmed.size() > NetworkConstants.MAX_BUNDLE_SAMPLES) unconfirmed.removeFirst();
    }

    /**
     * Joins the acks and the unconfirmed samples, as many of the newest as there is room for.
     * @param acks The newest sample of everybody heard.
     * @return The body of a datagram.
     */

    byte[] pack(List<LoadHearing.Ack> acks) {
        // The short form packs acknowledgments by seat.
        int saved = compact ? SHORTER : 0;
        // Only the long form carries each source and generation.
        int length = compact ? NetworkConstants.COMPACT_UP_HEADER + acks.size() * Short.BYTES
                : NetworkConstants.BUNDLE_HEADER + acks.size() * NetworkConstants.ACK_LENGTH;

        for (LoadHistory.Sent sample : unconfirmed) length += Short.BYTES + sample.body().length - saved;
        // The oldest is the one the others miss least.
        while (length > NetworkConstants.MAX_BUNDLE_BYTES) length -= Short.BYTES + unconfirmed.removeFirst().body().length - saved;

        ByteBuffer bundle = ByteBuffer.allocate(length).putInt(0);

        // Two forms, but the same samples.
        if (compact) writeShort(bundle, acks);
        else {
            bundle.put((byte) acks.size());
            for (LoadHearing.Ack ack : acks) bundle.putInt(ack.source()).putInt(ack.generation()).putInt(ack.sequence());
            for (LoadHistory.Sent sample : unconfirmed) bundle.putShort((short) sample.body().length).put(sample.body());
        }

        return bundle.array();
    }

    /**
     * Writes the short form after its zero.
     * @param bundle The body.
     * @param acks The newest sample of everybody heard.
     */

    private void writeShort(ByteBuffer bundle, List<LoadHearing.Ack> acks) {
        int mask = 0;
        List<LoadHearing.Ack> sorted = acks.stream().sorted((one, other) -> seats.get(one.source()) - seats.get(other.source())).toList();

        for (LoadHearing.Ack ack : sorted) mask |= 1 << seats.get(ack.source());

        bundle.put((byte) NetworkConstants.COMPACT_UP).put((byte) generation).putInt(wanted).putInt(mask);
        for (LoadHearing.Ack ack : sorted) bundle.putShort((short) ack.sequence());

        for (LoadHistory.Sent sample : unconfirmed) {
            byte[] body = sample.body();

            bundle.putShort((short) (body.length - SHORTER)).put((byte) NetworkConstants.COMPACT_EVERYBODY).put(body[3]).putShort((short) sample.sequence());
            // The kind and the class are always the same.
            bundle.put(body[NetworkConstants.STATE_HEADER + 1]).put(body, NetworkConstants.STATE_HEADER + 3, body.length - NetworkConstants.STATE_HEADER - 3);
        }
    }

    /**
     * Reads a datagram of the server in any of its three forms.
     * @param datagram The body.
     * @param hearing Who judges the samples.
     * @throws IOException If it is not what the others sent.
     */

    void read(byte[] datagram, LoadHearing hearing) throws IOException {
        ByteBuffer body = ByteBuffer.wrap(datagram);

        // No generation is zero, so a zero starts a bundle.
        if (body.getInt(0) != 0) {
            hearing.take(body);
            return;
        }

        boolean isShort = Byte.toUnsignedInt(body.position(Integer.BYTES).get()) == NetworkConstants.COMPACT_DOWN;

        LoadBot.require(isShort == compact, "The wrong form");

        // Each form has its own way to name the ack.
        if (isShort) {
            int stamp = Byte.toUnsignedInt(body.get());

            // Without an ack the place is empty.
            if (body.get() == 1) confirm(resolve(generation, stamp, Byte.SIZE), resolve(acked, body.getShort(), Short.SIZE));
            else body.getShort();
        } else for (int acks = body.get(body.position() - 1); acks > 0; acks--) {
            LoadBot.require(body.getInt() == 0, "Ack for somebody else");
            confirm(body.getInt(), body.getInt());
        }

        while (body.hasRemaining()) {
            int length = Short.toUnsignedInt(body.getShort());
            ByteBuffer sample = body.slice(body.position(), length);

            // The short form names a seat, the longer one a session.
            if (isShort) hearing.takeShort(sample, generation);
            else hearing.take(sample);

            body.position(body.position() + length);
        }
    }

    /**
     * Stops repeating what the server handled.
     * @param stamp The generation it names.
     * @param sequence The last sample it handled.
     */

    private void confirm(int stamp, int sequence) {
        // Only a newer one is an answer.
        if (stamp != generation || sequence <= acked) return;

        acked = sequence;
        answered = System.nanoTime();
        while (!unconfirmed.isEmpty() && unconfirmed.getFirst().sequence() <= sequence) unconfirmed.removeFirst();
    }

    /**
     * @param known A known number.
     * @param low The low bits of another.
     * @param bits How many there are.
     * @return The number with these bits that is nearest to the known one.
     */

    static int resolve(int known, int low, int bits) {
        int half = 1 << bits - 1;

        return known + ((low - known + half) & (1 << bits) - 1) - half;
    }

    /**
     * @param now The time.
     * @return Whether the server still answers, so that TCP need not carry movement too.
     */

    boolean isAnswered(long now) {
        return now - answered < UNANSWERED;
    }

    /**
     * @param seat Another player's seat.
     * @return Whether his movement matters to this player.
     */

    boolean isWanted(int seat) {
        return (wanted & 1 << seat) != 0;
    }
}
