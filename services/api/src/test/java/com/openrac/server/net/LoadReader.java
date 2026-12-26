package com.openrac.server.net;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.relay.RelayKind;

import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * Reads what comes over one player's TCP connection, on a thread of its own, and hands it to the
 * player's lane once its line has carried it.
 */

final class LoadReader {
    private final LoadBot bot;
    private final LoadLane lane;
    private final LoadWire wire;
    private final LoadReport report;
    private final LoadHearing hearing;
    private volatile boolean closing;

    /**
     * @param bot The connection.
     * @param lane The player's lane.
     * @param wire Its line.
     * @param report Where it counts.
     * @param hearing What the player makes of it.
     */

    LoadReader(LoadBot bot, LoadLane lane, LoadWire wire, LoadReport report, LoadHearing hearing) {
        this.bot = bot;
        this.lane = lane;
        this.wire = wire;
        this.report = report;
        this.hearing = hearing;
    }

    /**
     * Reads the TCP connection until it closes.
     */

    void run() {
        try {
            while (true) {
                InputBuffer frame = bot.next();

                report.count(false, false, frame.size() + Integer.BYTES);
                lane.schedule(wire.passFrame(false, frame.size() + Integer.BYTES), () -> handle(frame));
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
}
