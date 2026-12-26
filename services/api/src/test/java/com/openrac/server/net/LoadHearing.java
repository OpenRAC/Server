package com.openrac.server.net;

import com.openrac.common.system.constants.NetworkConstants;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What one player heard of the others: it checks every byte against what they sent, and notes how
 * late each tick and each event came.
 */

final class LoadHearing {
    private final LoadStream owner;
    private final LoadReport report;
    private final Map<Integer, Heard> heard = new HashMap<>(); // By session.
    private Map<Integer, LoadStream> room = Map.of(); // Everybody in it, by session.

    /**
     * @param owner The player who hears.
     * @param report Where it counts.
     */

    LoadHearing(LoadStream owner, LoadReport report) {
        this.owner = owner;
        this.report = report;
    }

    /**
     * Judges a sample of another player.
     * @param sample The stamped sample.
     * @throws IOException If that player never sent it.
     */

    void take(ByteBuffer sample) throws IOException {
        int stamp = sample.getInt();
        int sequence = sample.getInt();
        LoadStream from = getPlayer(sample.getInt());

        judge(from, stamp, sequence, sample, NetworkConstants.STATE_HEADER);
    }

    /**
     * Judges a sample in its short form.
     * @param sample The sample, from its seat on.
     * @param generation The match's movement generation.
     * @throws IOException If that player never sent it.
     */

    void takeShort(ByteBuffer sample, int generation) throws IOException {
        int seat = Byte.toUnsignedInt(sample.get());
        LoadStream from = room.values().stream().filter(stream -> stream.getSlot() == seat && stream != owner).findFirst().orElse(null);

        LoadBot.require(from != null, "Something from an empty seat");

        int stamp = LoadUplink.resolve(generation, sample.get(), Byte.SIZE);
        int sequence = LoadUplink.resolve(heard.computeIfAbsent(from.getSession(), key -> new Heard()).sequence, sample.getShort(), Short.SIZE);

        LoadBot.require(sample.get() == from.getHistory().getSent(sequence).body()[NetworkConstants.STATE_HEADER + 1], "Changed flags");
        // The kind and the class are left out.
        judge(from, stamp, sequence, sample, NetworkConstants.STATE_HEADER + 3);
    }

    /**
     * Compares a sample with what was sent and notes how late it is.
     * @param from Its player.
     * @param stamp Its generation.
     * @param sequence Its number.
     * @param rest What it says.
     * @param offset Where that begins in the sample as it was sent.
     * @throws IOException If the server changed it.
     */

    private void judge(LoadStream from, int stamp, int sequence, ByteBuffer rest, int offset) throws IOException {
        LoadHistory.Sent original = from.getHistory().getSent(sequence);
        Heard last = heard.computeIfAbsent(from.getSession(), key -> new Heard());

        LoadBot.require(rest.equals(ByteBuffer.wrap(original.body(), offset, original.body().length - offset)), "Changed movement");

        // Repeats are the usual case.
        if (sequence <= last.sequence) {
            report.noteRepeat();
            return;
        }

        last.generation = stamp;
        last.sequence = sequence;

        // A copy counts like the event itself.
        if (!original.step().isMovement()) {
            see(from, last, original.event());
            return;
        }

        int newest = original.tick() + original.step().ticks() - 1;
        long now = System.nanoTime();

        // Ticks between the last sample and this one are lost.
        for (int tick = Math.max(last.tick + 1, original.tick()); tick <= newest; tick++)
            if (report.isOpen(from.getHistory().getTickTime(tick))) report.getTicks(owner.isBad() || from.isBad(), owner.isWanted(from)).arrive(now - from.getHistory().getTickTime(tick));

        last.tick = Math.max(last.tick, newest);
    }

    /**
     * Judges an event that came over TCP, which keeps their order.
     * @param source The player's session.
     * @throws IOException If nobody in the room has it.
     */

    void takeEvent(int source) throws IOException {
        LoadStream from = getPlayer(source);
        Heard last = heard.computeIfAbsent(source, key -> new Heard());

        see(from, last, last.reliable++);
    }

    /**
     * Judges an event of another player, which can come both ways.
     * @param from The player.
     * @param last What was heard of it.
     * @param event The event's number.
     */

    private void see(LoadStream from, Heard last, int event) {
        long time = from.getHistory().getEventTime(event);

        // The game takes the first of the two.
        if (last.events.get(event)) return;

        last.events.set(event);
        // The warmup is not judged.
        if (report.isOpen(time)) report.getEvents().arrive(System.nanoTime() - time);
    }

    /**
     * @param source A session.
     * @return The other player who has it.
     * @throws IOException If nobody has.
     */

    private LoadStream getPlayer(int source) throws IOException {
        LoadStream from = room.get(source);

        LoadBot.require(from != null && from != owner, "Something from nobody in the room");

        return from;
    }

    /**
     * @return The newest sample of everybody whose movement came.
     */

    List<Ack> getAcks() {
        // Some were only heard over TCP so far.
        return heard.entrySet().stream().filter(entry -> entry.getValue().sequence > 0)
                .map(entry -> new Ack(entry.getKey(), entry.getValue().generation, entry.getValue().sequence)).toList();
    }

    /**
     * @param room Everybody in the room, by session.
     */

    void setRoom(Map<Integer, LoadStream> room) {
        this.room = room;
    }

    /**
     * What a player heard of another.
     */

    private static final class Heard {
        private int generation;
        private int sequence; // The newest sample, zero for none.
        private int tick = -1; // The newest tick.
        private int reliable; // Events that came over TCP.
        private final BitSet events = new BitSet();
    }

    /**
     * @param source The player's session.
     * @param generation The sample's generation.
     * @param sequence Its number.
     */

    record Ack(int source, int generation, int sequence) {}
}
