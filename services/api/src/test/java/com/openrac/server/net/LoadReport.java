package com.openrac.server.net;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

/**
 * What all players of a run count, only between the end of the warmup and the end of the run.
 */

final class LoadReport {
    private final LoadTally ticks = new LoadTally();
    private final LoadTally farTicks = new LoadTally(); // Of players who do not matter to the one who hears them.
    private final LoadTally badTicks = new LoadTally(); // To or from a player on the bad line.
    private final LoadTally events = new LoadTally();
    private final LoadTally lateness = new LoadTally(); // Of the players themselves.

    private final Traffic up = new Traffic();
    private final Traffic down = new Traffic();
    private final AtomicLong repeats = new AtomicLong(); // Samples that had come before.
    private final AtomicLong fallbacks = new AtomicLong(); // Movement that came over TCP.
    private final AtomicLong disconnects = new AtomicLong();

    private volatile long from;
    private volatile long to;
    private volatile boolean open;

    /**
     * Sets the time that counts.
     * @param from When it begins, as {@link System#nanoTime} counts.
     * @param to When it ends.
     */

    void open(long from, long to) {
        this.from = from;
        this.to = to;
        open = true;
    }

    /**
     * @param due When a player should have done something.
     * @param late How much later it did.
     */

    void noteLate(long due, long late) {
        // The warmup is always slow.
        if (isOpen(due)) lateness.arrive(late);
    }

    /**
     * Notes a sample that had come before.
     */

    void noteRepeat() {
        // It counts like the traffic it is part of.
        if (isOpen(System.nanoTime())) repeats.incrementAndGet();
    }

    /**
     * Notes movement that came over TCP.
     */

    void noteFallback() {
        // It counts like the traffic it is part of.
        if (isOpen(System.nanoTime())) fallbacks.incrementAndGet();
    }

    /**
     * Notes that a player lost its connection.
     */

    void noteDisconnect() {
        disconnects.incrementAndGet();
    }

    /**
     * @param sent Whether a player sent it.
     * @param udp Whether it is a datagram.
     * @param bytes Its size with all headers, or a frame's own size on TCP.
     */

    void count(boolean sent, boolean udp, int bytes) {
        // The warmup is not part of the averages.
        if (isOpen(System.nanoTime())) (sent ? up : down).count(udp, bytes);
    }

    /**
     * @param time A time.
     * @return Whether it counts.
     */

    boolean isOpen(long time) {
        return open && time - from >= 0 && time - to < 0;
    }

    /**
     * @param bad Whether one of the two players has the bad line.
     * @param near Whether the one matters to the other.
     * @return Where a tick of one for the other counts.
     */

    LoadTally getTicks(boolean bad, boolean near) {
        // The bad line says nothing about the good ones.
        if (bad) return badTicks;

        return near ? ticks : farTicks;
    }

    /**
     * @return Where events count.
     */

    LoadTally getEvents() {
        return events;
    }

    /**
     * Sums the run up.
     * @param plan What was played.
     * @param cpu The seconds of processor time the server took, or -1 when it is not ours.
     * @param memory The server's memory in megabytes, or -1.
     * @param voices How many voice frames arrived.
     * @return The results.
     */

    Result getResult(LoadPlan plan, double cpu, long memory, long voices) {
        double seconds = (to - from) / 1e9;
        double players = plan.rooms() * plan.players() * seconds;

        return new Result(plan.rooms(), plan.players(), plan.width(), plan.speakers(), seconds, plan.compact(), plan.near(), String.valueOf(plan.line()), String.valueOf(plan.bad()),
                String.valueOf(plan.hitch()), plan.kilobits(), plan.seed(), String.valueOf(plan.movement()), cpu < 0 ? cpu : 100 * cpu / seconds, memory, up.getRates(players), down.getRates(players),
                ticks.getResult(), farTicks.getResult(), badTicks.getResult(), events.getResult(), repeats.get() / players, fallbacks.get() / players, voices,
                disconnects.get(), lateness.getAge(0.99));
    }

    /**
     * What went one way.
     */

    private static final class Traffic {
        private final AtomicLong datagrams = new AtomicLong();
        private final AtomicLong bytes = new AtomicLong();
        private final AtomicLong frames = new AtomicLong();
        private final AtomicLong frameBytes = new AtomicLong();

        /**
         * @param udp Whether it is a datagram.
         * @param size Its bytes.
         */

        void count(boolean udp, int size) {
            (udp ? datagrams : frames).incrementAndGet();
            (udp ? bytes : frameBytes).addAndGet(size);
        }

        /**
         * @param players Players times seconds.
         * @return The averages for one player.
         */

        Rates getRates(double players) {
            return new Rates(datagrams.get() / players, bytes.get() * 8e-3 / players, frames.get() / players, frameBytes.get() * 8e-3 / players);
        }
    }

    /**
     * What one player has each second.
     * @param datagrams UDP datagrams.
     * @param udp Kilobits in them, with the headers of UDP and IPv4.
     * @param frames Frames on TCP.
     * @param tcp Kilobits in them, without the headers.
     */

    record Rates(double datagrams, double udp, double frames, double tcp) {}

    /**
     * The numbers of a run.
     * @param rooms Rooms at once.
     * @param players Players in each.
     * @param width Slots of each.
     * @param speakers Players of each who talked.
     * @param seconds How long was measured.
     * @param compact Whether movement had its short form.
     * @param near How many others matter to a player.
     * @param line The players' line.
     * @param bad The bad line, or null.
     * @param seed The seed.
     * @param movement The recording, or null.
     * @param cpu The server's whole process, in percent of a processor, or -1.
     * @param memory The server's memory in megabytes, or -1.
     * @param up What a player sends.
     * @param down What a player gets.
     * @param ticks Ticks of movement, for each player they are for.
     * @param farTicks Those of players who do not matter, which may come at the lower rate.
     * @param badTicks Those with a player on the bad line.
     * @param events Shots and hits, on the way that was faster.
     * @param repeats Samples a second and player that had come before.
     * @param fallbacks Samples a second and player that came over TCP.
     * @param voices Voice frames that arrived.
     * @param disconnects Players who lost their connection.
     * @param late The players' own lateness in milliseconds, for 99 of 100 tasks. Much of it spoils a run.
     */

    record Result(int rooms, int players, int width, int speakers, double seconds, boolean compact, int near, String line, String bad, String hitch, int kilobits, long seed, String movement, double cpu,
            long memory, Rates up, Rates down, LoadTally.Result ticks, LoadTally.Result farTicks, LoadTally.Result badTicks, LoadTally.Result events, double repeats,
            double fallbacks, long voices, long disconnects, double late) {
        /**
         * @return The numbers in one table row: server, one player's traffic, movement and events.
         */

        @Override
        public String toString() {
            return String.format(Locale.ROOT, "| %d x %d | %.1f | %d | %.0f | %.0f | %.0f | %.0f | %.3f | %.1f / %.1f / %.1f | %.3f | %.1f / %.1f | %.1f |",
                    rooms, players, cpu, memory, up.datagrams, up.udp, down.datagrams, down.udp, 100.0 * ticks.arrived() / Math.max(1, ticks.expected()),
                    ticks.p50(), ticks.p95(), ticks.p99(), 100.0 * events.arrived() / Math.max(1, events.expected()), events.p50(), events.p99(), late);
        }
    }
}
