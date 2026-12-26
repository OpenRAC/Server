package com.openrac.server.net;

import com.openrac.common.system.constants.StreamConstants;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * What one player sent and when, so that the others can judge what they hear of him. It keeps
 * everything until the run ends, so a long run needs more memory.
 */

final class LoadHistory {
    private final List<Sent> sent = new ArrayList<>(); // By sequence, from one.
    private final List<Long> tickTimes = new ArrayList<>(); // When each tick was played.
    private final List<Long> eventTimes = new ArrayList<>();

    /**
     * @param sample The next sample.
     */

    void add(Sent sample) {
        sent.add(sample);
    }

    /**
     * @param time When the next tick was played.
     */

    void addTick(long time) {
        tickTimes.add(time);
    }

    /**
     * @param time When the next event happened.
     */

    void addEvent(long time) {
        eventTimes.add(time);
    }

    /**
     * @return The number of the sample that comes next.
     */

    int getNextSequence() {
        return sent.size() + 1;
    }

    /**
     * @return How many ticks were played.
     */

    int getTicks() {
        return tickTimes.size();
    }

    /**
     * @return The newest event's number, or -1 before the first.
     */

    int getLastEvent() {
        return eventTimes.size() - 1;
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
            return step.isMovement() && newer.step.isMovement() && tick == newer.tick && (step.body()[StreamConstants.ORDINAL_OFFSET] & StreamConstants.FULL) == 0;
        }
    }
}
