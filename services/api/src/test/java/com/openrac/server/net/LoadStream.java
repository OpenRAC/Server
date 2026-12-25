package com.openrac.server.net;

import com.openrac.common.net.packets.Opcodes.Datagram;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.relay.RelayKind;
import com.openrac.common.net.packets.model.relay.RoomChannel;
import com.openrac.common.net.packets.out.RelayPacket;
import com.openrac.common.system.constants.NetworkConstants;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Sends one player's script as the game does and judges what it hears of the others: movement over
 * UDP, repeated until the server confirms it, and events over TCP with a copy beside the movement.
 * All of it happens on the player's lane, only the TCP reader is a thread of its own.
 */

final class LoadStream {
    private static final long MILLI = 1_000_000L;
    private static final long OLDEST = 500 * MILLI; // The game repeats nothing older.
    private static final long UNANSWERED = 250 * MILLI; // This long without a new ack, TCP carries movement too.
    private static final long SUBSCRIBE = 400 * MILLI;
    private static final long SPEAK = 40 * MILLI;
    private static final int MOVEMENT_FLAGS = 0x80; // What the game asks its network library for.
    private static final int EVENT_FLAGS = 0x40;
    private static final int GAME_CLASS = 2;
    private static final int PREFIX = 4; // The kind, the flags, the class and the channel.
    private static final int NUMBER = 0x16; // In a movement message.

    private final LoadBot bot;
    private final LoadLane lane;
    private final LoadReport report;
    private final LoadScript script;
    private final LoadLine line;
    private final Random random;
    private final int slot;
    private final boolean bad; // Whether its line is the bad one.
    private final LoadHearing hearing;
    private Map<Integer, LoadStream> room; // Everybody in it, by session.

    private final List<Sent> sent = new ArrayList<>(); // By sequence, from one.
    private final List<Long> tickTimes = new ArrayList<>(); // When each tick was played.
    private final List<Long> eventTimes = new ArrayList<>();
    private final Deque<Sent> unconfirmed = new ArrayDeque<>();
    private long start; // When the script began for the first time.
    private int next; // The next step, counted over all rounds.
    private int acked; // The last sequence the server confirmed.
    private long answered; // When that last moved.
    private long uplink; // When the last TCP frame reaches the other end.
    private long downlink;
    private int generation;
    private long spoken; // Voice frames, for each listener.
    private volatile boolean closing;

    /**
     * @param bot The connection.
     * @param lane Its lane.
     * @param report Where it counts.
     * @param plan The run.
     * @param script What it sends.
     * @param slot Its place in the room.
     * @param random Its random numbers.
     */

    LoadStream(LoadBot bot, LoadLane lane, LoadReport report, LoadPlan plan, LoadScript script, int slot, Random random) {
        this.bot = bot;
        this.lane = lane;
        this.report = report;
        this.script = script;
        this.slot = slot;
        this.random = random;
        this.line = plan.getLine(slot);
        this.bad = plan.bad() != null && slot == 1;
        this.hearing = new LoadHearing(this, report);
    }

    /**
     * Starts to play.
     * @param room Everybody in the room, by session.
     * @param start When the script begins.
     */

    void play(Map<Integer, LoadStream> room, long start) {
        this.room = room;
        this.start = start;
        generation = bot.getGeneration();
        hearing.setRoom(room);
        answered = start;

        lane.schedule(start - 1000 * MILLI, this::subscribe);
        lane.schedule(start, this::step);
        // Only some of them talk.
        if (bot.speaker) lane.schedule(start, this::speak);

        Thread.ofVirtual().start(this::readFrames);
    }

    /**
     * Keeps the way over UDP open.
     * @throws Exception If the socket is gone.
     */

    private void subscribe() throws Exception {
        bot.subscribe();
        lane.schedule(System.nanoTime() + SUBSCRIBE, this::subscribe);
    }

    /**
     * Says one voice frame.
     * @throws Exception If the socket is gone.
     */

    private void speak() throws Exception {
        report.count(true, true, bot.speak());
        spoken += room.size() - 1;
        lane.schedule(System.nanoTime() + SPEAK, this::speak);
    }

    /**
     * Sends the next message of the script.
     * @throws Exception If the connection is gone.
     */

    private void step() throws Exception {
        int round = next / script.steps().size();
        LoadStep step = script.steps().get(next++ % script.steps().size());
        long now = System.nanoTime();
        byte[] data = write(step, round);

        // An event goes over TCP, and beside the movement.
        if (!step.isMovement()) {
            eventTimes.add(now);
            // Everybody else should see it.
            if (report.isOpen(now)) report.getEvents().expect(room.size() - 1);
            sendFrame(new RelayPacket(NetworkConstants.BROADCAST, data));
        }

        Sent sample = new Sent(sent.size() + 1, now, stamp(sent.size() + 1, data), step, step.tick() + round * script.ticks(), eventTimes.size() - 1);

        sent.add(sample);
        // Parts and the whole packet have the same ticks.
        if (step.isMovement()) noteTicks(sample);
        send(sample, now);

        LoadStep following = script.steps().get(next % script.steps().size());

        lane.schedule(start + next / script.steps().size() * script.length() + following.time(), this::step);
    }

    /**
     * Writes a message of the script with this player's own slot and packet number.
     * @param step The message.
     * @param round How often the script began again.
     * @return The relay payload.
     */

    private byte[] write(LoadStep step, int round) {
        byte[] data = new byte[PREFIX + step.body().length];

        data[0] = (byte) RelayKind.TYPED.ordinal();
        data[1] = (byte) (step.isMovement() ? MOVEMENT_FLAGS : EVENT_FLAGS);
        data[2] = GAME_CLASS;
        data[3] = (byte) step.channel();
        System.arraycopy(step.body(), 0, data, PREFIX, step.body().length);

        // The server refuses events of a slot that is not the sender's.
        switch (RoomChannel.get(step.channel())) {
            case PLAYER_STATE_STREAM -> data[PREFIX + NUMBER] = (byte) ((step.tick() + round * script.ticks()) / 4);
            case PLAYER_STATE_CHANGE -> data[PREFIX] = (byte) slot;
            case WEAPON_FIRE -> data[PREFIX + 2] = (byte) (data[PREFIX + 2] & 0xC0 | slot);
            default -> {}
        }

        return data;
    }

    /**
     * Notes when the ticks of a sample were played and that everybody should hear of them.
     * @param sample The sample, whose last tick is the present one.
     */

    private void noteTicks(Sent sample) {
        int last = sample.tick() + sample.step().ticks() - 1;

        for (int tick = tickTimes.size(); tick <= last; tick++) {
            long time = sample.time() - (last - tick) * LoadScript.TICK;

            tickTimes.add(time);

            // The warmup is not judged.
            if (!report.isOpen(time)) continue;

            for (LoadStream other : room.values()) if (other != this) report.getTicks(bad || other.bad).expect(1);
        }
    }

    /**
     * Sends a sample with all before it that the server has not confirmed.
     * @param sample The new sample.
     * @param now The time.
     * @throws Exception If the connection is gone.
     */

    private void send(Sent sample, long now) throws Exception {
        // With nothing to confirm the server has no answer to give.
        if (unconfirmed.isEmpty()) answered = now;

        unconfirmed.removeIf(old -> old.isReplacedBy(sample) || now - old.time() > OLDEST);
        unconfirmed.add(sample);

        byte[] bundle = pack();
        long time = line.travel(random);

        report.count(true, true, bundle.length + NetworkConstants.SECURE_DATAGRAM_OVERHEAD + 28);
        // A lost one costs the player all the same.
        if (time >= 0) deliver(time, () -> bot.datagram(Datagram.STATE, bundle));

        // The way over UDP may be gone.
        if (now - answered < UNANSWERED || !sample.step().isMovement()) return;

        OutgoingPacket packet = new OutgoingPacket(Packets.RELAY_STATE.ordinal());

        packet.writeBytes(sample.body());
        sendFrame(packet);
    }

    /**
     * Joins the acks for everybody heard and the unconfirmed samples, the newest first in the room
     * there is.
     * @return The bundle.
     */

    private byte[] pack() {
        List<LoadHearing.Ack> acks = hearing.getAcks();
        int length = NetworkConstants.BUNDLE_HEADER + acks.size() * NetworkConstants.ACK_LENGTH;

        for (Sent sample : unconfirmed) length += Short.BYTES + sample.body().length;
        // The oldest is the one the others miss least.
        while (length > NetworkConstants.MAX_BUNDLE_BYTES) length -= Short.BYTES + unconfirmed.removeFirst().body().length;

        ByteBuffer bundle = ByteBuffer.allocate(length).putInt(0).put((byte) acks.size());

        for (LoadHearing.Ack ack : acks) bundle.putInt(ack.source()).putInt(ack.generation()).putInt(ack.sequence());
        for (Sent sample : unconfirmed) bundle.putShort((short) sample.body().length).put(sample.body());

        return bundle.array();
    }

    /**
     * @param sequence The sample's number.
     * @param data The relay payload.
     * @return Both with the generation and the target ahead.
     */

    private byte[] stamp(int sequence, byte[] data) {
        return ByteBuffer.allocate(NetworkConstants.STATE_HEADER + data.length).putInt(generation).putInt(sequence)
                .putInt(NetworkConstants.BROADCAST).put(data).array();
    }

    /**
     * Sends a frame over TCP, which keeps the order whatever the line does.
     * @param packet The packet.
     * @throws Exception If the connection is gone.
     */

    private void sendFrame(OutgoingPacket packet) throws Exception {
        long now = System.nanoTime();

        report.count(true, false, packet.size() + Integer.BYTES);
        uplink = Math.max(uplink, now + line.resend(random));
        deliver(uplink - now, () -> bot.send(packet));
    }

    /**
     * Does something after a time on the line.
     * @param time How long it takes.
     * @param action What to do.
     * @throws Exception If it fails.
     */

    private void deliver(long time, LoadLane.Action action) throws Exception {
        // On a perfect line nothing has to wait for a turn.
        if (time <= 0) action.run();
        else lane.schedule(System.nanoTime() + time, action);
    }

    /**
     * Handles a decrypted datagram of movement.
     * @param body The bundle.
     * @param size The datagram's size with all headers.
     * @throws Exception If it is not what the others sent.
     */

    void receive(byte[] body, int size) throws Exception {
        report.count(false, true, size);

        long time = line.travel(random);

        // A lost one costs the server all the same.
        if (time >= 0) deliver(time, () -> open(ByteBuffer.wrap(body)));
    }

    /**
     * Reads a bundle, or a single sample.
     * @param body The body.
     * @throws IOException If it is not what the others sent.
     */

    private void open(ByteBuffer body) throws IOException {
        // No generation is zero, so a zero starts a bundle.
        if (body.getInt(0) != 0) {
            hearing.take(body);
            return;
        }

        body.position(Integer.BYTES);

        for (int acks = body.get(); acks > 0; acks--) {
            LoadBot.require(body.getInt() == 0, "Ack for somebody else");
            confirm(body.getInt(), body.getInt());
        }

        while (body.hasRemaining()) {
            int length = Short.toUnsignedInt(body.getShort());

            hearing.take(body.slice(body.position(), length));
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
     * Reads the TCP connection until it closes.
     */

    private void readFrames() {
        try {
            while (true) {
                InputBuffer frame = bot.next();
                long now = System.nanoTime();

                report.count(false, false, frame.size() + Integer.BYTES);
                downlink = Math.max(downlink, now + line.resend(random));
                lane.schedule(downlink, () -> handle(frame));
            }
        } catch (IOException exception) {
            // The run closes them itself at its end.
            if (!closing) report.noteDisconnect();
        }
    }

    /**
     * Handles a frame from TCP.
     * @param frame The frame.
     * @throws IOException If it is not what the others sent.
     */

    private void handle(InputBuffer frame) throws IOException {
        int packet = frame.readUnsignedByte();

        // An error means the run is not what it should be.
        LoadBot.require(packet != Packets.ERROR.ordinal(), "The server refused something");

        // Movement comes here when the way over UDP is gone.
        if (packet == Packets.RELAY_STATE.ordinal()) {
            report.noteFallback();
            hearing.take(ByteBuffer.wrap(frame.readRemainingBytes()));
        }

        // Everybody else, menus and chat included, is of no interest.
        if (packet != Packets.RELAY.ordinal()) return;

        int source = frame.readInt();
        byte[] data = frame.readRemainingBytes();

        // The host's settings are no event.
        if (data[0] == RelayKind.TYPED.ordinal()) hearing.takeEvent(source);
    }

    /**
     * Lets the connection end without a complaint.
     */

    void close() {
        closing = true;
    }

    /**
     * @param sequence A sample's number.
     * @return The sample.
     * @throws IOException If it was never sent.
     */

    Sent getSent(int sequence) throws IOException {
        LoadBot.require(sequence > 0 && sequence <= sent.size(), "Movement nobody sent");

        return sent.get(sequence - 1);
    }

    /**
     * @param tick A tick since the first round began.
     * @return When it was played.
     */

    long getTickTime(int tick) {
        return tickTimes.get(tick);
    }

    /**
     * @param event An event's number.
     * @return When it happened.
     */

    long getEventTime(int event) {
        return eventTimes.get(event);
    }

    /**
     * @return Whether its line is the bad one.
     */

    boolean isBad() {
        return bad;
    }

    /**
     * @return How many voice frames the others should have heard.
     */

    long getSpoken() {
        return spoken;
    }

    /**
     * @param sequence The sample's number.
     * @param time When it was sent.
     * @param body The stamped sample.
     * @param step What it is.
     * @param tick Its first tick since the first round began.
     * @param event An event's number.
     */

    record Sent(int sequence, long time, byte[] body, LoadStep step, int tick, int event) {
        /**
         * @param newer A later sample.
         * @return Whether that one has all ticks of this one. One that ends with a state is needed.
         */

        boolean isReplacedBy(Sent newer) {
            return step.isMovement() && newer.step.isMovement() && tick == newer.tick && (step.body()[NUMBER + 1] & 1) == 0;
        }
    }
}
