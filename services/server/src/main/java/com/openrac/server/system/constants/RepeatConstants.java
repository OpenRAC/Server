package com.openrac.server.system.constants;

import com.openrac.common.system.Environment;

/**
 * Movement over UDP repeated until it is confirmed: how long and how often, what a full line gets
 * and the copies of events that travel along.
 */

public final class RepeatConstants {
    public static final boolean STATE_REPEATS = Environment.getBoolean("STATE_REPEATS", true);
    public static final boolean STATE_COMPACT = Environment.getBoolean("STATE_COMPACT", true); // In the short form.
    public static final long WANTED_NANOS = 1_000_000_000L; // Without a newer list everybody is wanted.
    public static final long REPEAT_NANOS = 500_000_000L; // Older input is no use to the game.
    public static final int MAX_REPEATS = 32; // The new sample included. Half a second of movement and events.
    public static final long UNANSWERED_NANOS = 250_000_000L; // This long without a newer ack: use TCP too.
    public static final int SPARE_PLAYERS = 8; // In a larger party a sample per tick costs too much.

    // A line whose answers all stay late fills up and gets less.
    public static final long CROWDED_NANOS = 100_000_000L; // This much later than the best answer is late.
    public static final long CROWDED_LATE_NANOS = 1_000_000_000L; // Late for this long means a full line.
    public static final long CROWDED_FIRST_NANOS = 10_000_000_000L; // How long it gets less before it gets more again.
    public static final long CROWDED_MOST_NANOS = 160_000_000_000L; // The longest, after doubling each time it fills up soon.
    public static final int CROWDED_CALM = 2; // Soon is within this many times the last wait.
    public static final long CROWDED_SETTLE_NANOS = 1_000_000_000L; // What was on its way has arrived by then.
    public static final int CROWDED_LEVELS = 2; // First no spares and late repeats, then whole packets alone.
    public static final int FULL_LINE_SAMPLES = 1; // Of each source in a datagram then, the new one included.

    public static final long FREE_REPEAT_NANOS = 160_000_000L; // Nine datagrams of 60 a second. Later repeats draw from a budget.
    public static final int LATE_REPEAT_BURST = 65_536; // Bytes per recipient: 300 ms without an ack from 24 players.
    public static final int LATE_REPEAT_PER_SECOND = 163_840; // Room for 8 players 600 ms away.

    public static final long JOIN_NANOS = 4_000_000L; // Samples of a larger party wait for each other.

    /* Copies of events beside the movement. Each can cost every recipient a full datagram, and a
       refused one is no loss, as the event itself comes over TCP. */
    public static final int COPY_BURST = 200;
    public static final int COPIES_PER_SECOND = 100; // Two busy players send fewer.
    public static final long COPY_GAP_NANOS = 5_000_000L; // Between the datagrams they cost one recipient.
}
