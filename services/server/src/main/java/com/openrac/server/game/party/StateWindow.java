package com.openrac.server.game.party;

import com.openrac.common.system.constants.StreamConstants;
import com.openrac.server.game.relay.StateBundle;

import java.util.Arrays;

/**
 * Sorts out one sender's movement: what is new, what came twice and what
 * a newer frame has overtaken. Its sequence wraps at 32 bits, independently of the game's byte
 * counter and of the encrypted link's own counter. Only used under the party's own lock.
 */

final class StateWindow {
    private int generation; // Zero before the first sample.
    private int handled; // The last sequence claimed.
    private boolean claimed;

    private final int[] latest = new int[StreamConstants.LOCAL_PLAYERS]; // Each local player's newest sequence.
    private int locals; // A bit for each local player seen.
    private int highest;
    private long seen; // A bit per sequence up to the highest, itself first.

    /**
     * Takes a sample its source may repeat. Samples of one source come in order, so everything up
     * to the last one is done with, whatever the rules said about it.
     * @param generation The sample's movement generation.
     * @param sequence The sample's wrapping sequence number.
     * @return Whether it was not handled before.
     */

    boolean claim(int generation, int sequence) {
        // Its source has moved on to a newer generation.
        if (!advance(generation)) return false;

        // Repeats are the usual case, not an error.
        if (claimed && sequence - handled <= 0) return false;

        handled = sequence;
        claimed = true;

        return true;
    }

    /**
     * Starts over when the source's first sample of a newer generation arrives.
     * @param next A sample's generation.
     * @return Whether the sample is of the source's newest generation.
     */

    private boolean advance(int next) {
        // The counter wraps, so only the difference can be compared.
        if (generation != 0 && next - generation <= 0) return next == generation;

        generation = next;
        claimed = false;
        Arrays.fill(latest, 0);
        locals = 0;
        highest = 0;
        seen = 0;

        return true;
    }

    /**
     * Decides whether a state frame is new for its source.
     * @param generation The frame's movement generation.
     * @param sequence The frame's wrapping sequence number.
     * @param local The local player index, 0 or 1.
     * @return Whether the frame is fresh and not a replay.
     */

    boolean accept(int generation, int sequence, int local) {
        // Its source has moved on to a newer generation.
        if (!advance(generation)) return false;

        int delta = sequence - highest;

        // Never replace newer movement in a legacy TCP outbox.
        if ((locals & 1 << local) != 0 && sequence - latest[local] <= 0) return false;

        // A first or newer frame slides the replay window forward.
        if (seen == 0 || delta > 0) {
            // A jump past the window width discards the old history.
            seen = seen == 0 || delta >= Long.SIZE ? 1 : seen << delta | 1;
            highest = sequence;
        } else {
            // Frames older than the window or already seen are replays.
            if (delta <= -Long.SIZE || (seen & 1L << -delta) != 0) return false;

            seen |= 1L << -delta;
        }

        locals |= 1 << local;
        latest[local] = sequence;

        return true;
    }

    /**
     * @return The ack for the last sample claimed, or null when there was none.
     */

    StateBundle.Ack getReceipt() {
        return claimed ? new StateBundle.Ack(0, generation, handled) : null;
    }

    /**
     * @param generation A generation.
     * @return The last sequence claimed in it, or zero.
     */

    int getHandled(int generation) {
        // A new generation has no sequence to extend yet.
        return claimed && generation == this.generation ? handled : 0;
    }
}
