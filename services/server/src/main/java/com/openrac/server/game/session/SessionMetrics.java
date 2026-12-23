package com.openrac.server.game.session;

import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;

/**
 * What the operator's panel shows about one session. The counters run for its whole life, whatever
 * the relay's own log resets.
 */

public final class SessionMetrics {
    private final long since = System.currentTimeMillis();
    private final Map<Counter, LongAdder> counters = new EnumMap<>(Counter.class);

    private volatile long roomSince;
    private volatile String version = "";
    private volatile String mods = "UNKNOWN";
    private volatile String integrity = "UNKNOWN";
    private volatile String disconnect = "CONNECTION_CLOSED";
    private volatile int rtt = -1; // In milliseconds, -1 before the first measurement.
    private volatile int jitter = -1;

    private int lastEcho = -1;

    /**
     * What is counted.
     */

    public enum Counter {
        DATAGRAMS, FALLBACKS, VOICE, CHAT, PINGS
    }

    /**
     * Starts every counter at zero.
     */

    public SessionMetrics() {
        for (Counter counter : Counter.values()) counters.put(counter, new LongAdder());
    }

    /**
     * Counts one more.
     * @param counter Of what.
     */

    public void count(Counter counter) {
        counters.get(counter).increment();
    }

    /**
     * Takes a measurement of the datagram path.
     * @param sample The milliseconds between a challenge and its authenticated echo.
     */

    public void echo(int sample) {
        // Jitter needs at least two observations.
        if (lastEcho >= 0) jitter = Math.abs(sample - lastEcho);

        lastEcho = sample;

        // Delayed echoes include client scheduling. Prefer the initial TLS measurement.
        if (rtt < 0) rtt = sample;
    }

    /**
     * Notes that the player entered a room or left one.
     */

    public void changeRoom() {
        roomSince = System.currentTimeMillis();
    }

    /**
     * @param counter Something counted.
     * @return How often it happened in this session.
     */

    public long getCount(Counter counter) {
        return counters.get(counter).sum();
    }

    /**
     * @return When the session started, in UTC milliseconds.
     */

    public long getSince() {
        return since;
    }

    /**
     * @return When the player last entered or left a room, in UTC milliseconds.
     */

    public long getRoomSince() {
        return roomSince;
    }

    /**
     * @return The client's version.
     */

    public String getVersion() {
        return version;
    }

    /**
     * @return Whether the client declared that it runs without mods.
     */

    public String getMods() {
        return mods;
    }

    /**
     * @return The outcome of the last integrity round.
     */

    public String getIntegrity() {
        return integrity;
    }

    /**
     * @return Why the connection closed, or will be said to have.
     */

    public String getDisconnect() {
        return disconnect;
    }

    /**
     * @return The round trip in milliseconds, -1 when unknown.
     */

    public int getRtt() {
        return rtt;
    }

    /**
     * @return The change between the last two round trips in milliseconds, -1 when unknown.
     */

    public int getJitter() {
        return jitter;
    }

    /**
     * @param version The client's version.
     */

    public void setVersion(String version) {
        this.version = version;
    }

    /**
     * @param mods What the client declared about mods.
     */

    public void setMods(String mods) {
        this.mods = mods;
    }

    /**
     * @param integrity The outcome of an integrity round.
     */

    public void setIntegrity(String integrity) {
        this.integrity = integrity;
    }

    /**
     * @param disconnect Why the server is about to close the connection.
     */

    public void setDisconnect(String disconnect) {
        this.disconnect = disconnect;
    }

    /**
     * @param rtt The round trip in milliseconds, measured on the handshake.
     */

    public void setRtt(int rtt) {
        this.rtt = rtt;
    }
}
