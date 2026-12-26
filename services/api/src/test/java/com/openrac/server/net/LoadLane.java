package com.openrac.server.net;

import java.io.IOException;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The one thread that plays a few whole rooms. Everything their players do and hear happens on it,
 * at its time.
 */

final class LoadLane extends Thread {
    private static final int LONGEST_WAIT = 5; // Milliseconds.
    private static final int TURN = 64; // Datagrams one player reads before the next.

    private final PriorityBlockingQueue<Task> tasks = new PriorityBlockingQueue<>();
    private final AtomicLong order = new AtomicLong();
    private final Selector selector = Selector.open();
    private final RelayLoad.Sample voices = new RelayLoad.Sample();
    private final LoadReport report;
    private volatile boolean stopped;
    private volatile Exception failure; // What ended it early.

    /**
     * @param report Where its players count.
     * @throws IOException If the system has no selector left.
     */

    LoadLane(LoadReport report) throws IOException {
        super("lane");

        this.report = report;
    }

    /**
     * Plays until it is stopped.
     */

    @Override
    public void run() {
        try {
            while (!stopped) {
                runDue();
                read();
            }
        } catch (Exception exception) {
            failure = exception;
        }
    }

    /**
     * Runs every task that is due by now.
     * @throws Exception If a player cannot go on.
     */

    private void runDue() throws Exception {
        long now = System.nanoTime();

        // Another thread can add an earlier one, which is as due.
        while (!tasks.isEmpty() && tasks.peek().time() - now <= 0) {
            Task task = tasks.poll();

            report.noteLate(task.time(), System.nanoTime() - task.time());
            task.action().run();
        }
    }

    /**
     * Reads what arrived until the next task is due, taking turns between the players.
     * @throws Exception If a datagram is not what the server should send.
     */

    private void read() throws Exception {
        Task next = tasks.peek();
        long wait = next == null ? LONGEST_WAIT * 1_000_000L : next.time() - System.nanoTime();

        // A selector takes zero for no limit at all.
        if (wait <= 0) selector.selectNow();
        else selector.select(Math.clamp(wait / 1_000_000, 1, LONGEST_WAIT));

        List<SelectionKey> ready = new ArrayList<>(selector.selectedKeys());

        selector.selectedKeys().clear();

        for (SelectionKey key : ready) {
            LoadBot bot = (LoadBot) key.attachment();

            // A busy player must not hold up the others.
            for (int i = 0; i < TURN; i++) if (!bot.read(voices)) break;
        }
    }

    /**
     * Does something later, from any thread. Tasks of one moment run in the order they came.
     * @param time When, as {@link System#nanoTime} counts.
     * @param action What to do.
     */

    void schedule(long time, Action action) {
        tasks.add(new Task(time, order.incrementAndGet(), action));

        // The lane may be asleep until a later one.
        if (Thread.currentThread() != this) selector.wakeup();
    }

    /**
     * Ends it and waits for that.
     * @throws Exception If a player had to stop before.
     */

    void end() throws Exception {
        stopped = true;
        selector.wakeup();
        join();
        selector.close();

        // A run that broke has no numbers.
        if (failure != null) throw failure;
    }

    /**
     * @return Whether its players still play.
     */

    boolean isPlaying() {
        return failure == null;
    }

    /**
     * @return The selector its players' sockets belong to.
     */

    Selector getSelector() {
        return selector;
    }

    /**
     * @return How many voice frames its players heard.
     */

    long getVoices() {
        return voices.voices;
    }

    /**
     * Something a player does.
     */

    interface Action {
        /**
         * Does it.
         * @throws Exception If the player cannot go on.
         */

        void run() throws Exception;
    }

    /**
     * @param time When it is due.
     * @param order Which of two of the same time came first.
     * @param action What to do.
     */

    private record Task(long time, long order, Action action) implements Comparable<Task> {
        /**
         * @param other Another task.
         * @return Which comes first. The clock can wrap, so only differences count.
         */

        @Override
        public int compareTo(Task other) {
            return time == other.time ? Long.compare(order, other.order) : Long.signum(time - other.time);
        }
    }
}
