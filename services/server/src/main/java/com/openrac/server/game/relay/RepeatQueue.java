package com.openrac.server.game.relay;

import com.openrac.common.net.limits.RateLimit;
import com.openrac.server.system.constants.RepeatConstants;

import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.List;
import java.util.function.Function;

/**
 * One source's movement that one recipient has not confirmed. Each new sample takes the older ones
 * along, so the next datagram repairs what a lost one carried. On a long round trip most of that is
 * waste, so repeats past the first few draw from a budget. Only used under the party's lock.
 */

public final class RepeatQueue {
    private final ArrayDeque<RelayState.Delivery> samples = new ArrayDeque<>(); // Oldest first.
    private final RateLimit late; // The recipient's bytes for late repeats.
    private int overTcp; // How many of the oldest went over TCP too.
    private RelayState.Delivery copy; // The last one with a datagram of its own.
    private int ackGeneration; // The newest ack's stamp.
    private int ackSequence;
    private boolean answered; // Whether an ack moved on since the last sample.
    private long answerTime; // The first sample after that.
    private long bestAnswer = Long.MAX_VALUE; // The least time an ack took, in nanoseconds.
    private long lateFrom; // The first of the late acks.
    private boolean isLate; // Whether the last ack was late.
    private long crowdedFrom; // When the line last filled up.
    private long crowdedFor; // How long it gets fewer samples since then, zero for never.

    /**
     * Starts with nothing to repeat.
     * @param late The bytes of late repeats the recipient may still get, of all sources together.
     */

    public RepeatQueue(RateLimit late) {
        this.late = late;
    }

    /**
     * Adds a new sample and gives up on those too old to repeat.
     * @param sample The sample.
     */

    void add(RelayState.Delivery sample) {
        // With nothing to confirm the recipient has no answer to give.
        if (answered || samples.isEmpty()) answerTime = sample.getTime();

        answered = false;
        removeParts(sample);
        samples.add(sample);

        // The count bounds what a silent recipient costs.
        while (samples.size() > RepeatConstants.MAX_REPEATS
                || sample.getTime() - samples.getFirst().getTime() > RepeatConstants.REPEAT_NANOS) removeOldest();
    }

    /**
     * Drops the parts of a movement packet that a new sample has all ticks of.
     * @param sample The new sample.
     */

    private void removeParts(RelayState.Delivery sample) {
        int index = samples.size();

        for (Iterator<RelayState.Delivery> newest = samples.descendingIterator(); newest.hasNext();) {
            RelayState.Delivery old = newest.next();

            index--;

            // Events and the other local player lie between.
            if (!old.isSamePlayer(sample)) continue;

            // Before the packet's own parts lies the packet before.
            if (!old.isReplacedBy(sample)) return;

            newest.remove();

            if (index < overTcp) overTcp--;
        }
    }

    /**
     * Forgets the samples a recipient has handled.
     * @param generation The newest one's generation.
     * @param sequence The newest one's sequence.
     * @param now The receive time in nanoseconds.
     */

    public void confirm(int generation, int sequence, long now) {
        // On a long way the sample it names can be gone already.
        answered |= generation != ackGeneration || sequence != ackSequence;
        ackGeneration = generation;
        ackSequence = sequence;

        // Nobody can have handled what was never sent.
        if (samples.isEmpty() || samples.getLast().getAge(generation, sequence) > 0) return;

        int handled = samples.size();

        for (Iterator<RelayState.Delivery> newest = samples.descendingIterator(); newest.hasNext(); handled--) {
            RelayState.Delivery sample = newest.next();
            int age = sample.getAge(generation, sequence);

            // This one has not arrived.
            if (age < 0) continue;

            if (age == 0) noteAnswer(now - sample.getTime(), now);

            // All before it have, also when it is gone itself.
            while (handled-- > 0) removeOldest();

            return;
        }
    }

    /**
     * Notes how long an ack took. One much later than the best tells that the line fills up.
     * @param took The time since the sample went out, in nanoseconds.
     * @param now The receive time in nanoseconds.
     */

    private void noteAnswer(long took, long now) {
        bestAnswer = Math.min(bestAnswer, took);

        boolean wasLate = isLate;

        // Once told, it gets its time.
        isLate = took > bestAnswer + RepeatConstants.CROWDED_NANOS && !isCrowded(now);

        if (isLate && !wasLate) lateFrom = now;

        // A single late ack is only a spike.
        if (!isLate || now - lateFrom < RepeatConstants.CROWDED_LATE_NANOS) return;

        isLate = false;
        crowdedFor = Math.clamp(RepeatConstants.CROWDED_GROWTH * crowdedFor, RepeatConstants.CROWDED_FIRST_NANOS, RepeatConstants.CROWDED_MOST_NANOS);
        crowdedFrom = now;

        // The line may have become longer for good.
        bestAnswer = Long.MAX_VALUE;
    }

    /**
     * Decides whether a copy is worth a datagram, which takes all the repeats along.
     * @param sample The copy, which was just added.
     * @return Whether to send it now, or false to let the next datagram take it along.
     */

    boolean takeCopy(RelayState.Delivery sample) {
        // Several events of one moment need one datagram.
        if (copy != null && sample.getTime() - copy.getTime() < RepeatConstants.COPY_GAP_NANOS) return false;

        copy = sample;

        return true;
    }

    /**
     * Takes what is worth a place in the next datagram, giving up on the oldest until it fits.
     * @param room The bytes there are for samples and their lengths.
     * @param form Writes a sample as its reader wants it.
     * @return The samples, oldest first. The newest always comes, even when it does not fit.
     */

    List<byte[]> take(int room, Function<RelayState.Delivery, byte[]> form) {
        int length = 0;

        for (RelayState.Delivery sample : samples) length += Short.BYTES + form.apply(sample).length;

        // The newest sample matters most.
        while (length > room && samples.size() > 1) length -= Short.BYTES + form.apply(removeOldest()).length;

        return samples.stream().skip(samples.size() - countAffordable(form)).map(form).toList();
    }

    /**
     * Counts the samples for the next datagram and pays for the late repeats among them. Its reader
     * takes every sample before the ones it gets for handled, so there must be no gaps: only the
     * oldest can stay out.
     * @param form Writes a sample as its reader wants it.
     * @return How many of the newest go.
     */

    private int countAffordable(Function<RelayState.Delivery, byte[]> form) {
        long now = samples.getLast().getTime();
        int count = 0;

        for (Iterator<RelayState.Delivery> newest = samples.descendingIterator(); newest.hasNext(); count++) {
            RelayState.Delivery sample = newest.next();

            // Until now it is on its way.
            if (now - sample.getTime() < RepeatConstants.FREE_REPEAT_NANOS) continue;

            // By now it is confirmed, lost or on a long way.
            if (isCrowded(now) || !late.take(Short.BYTES + form.apply(sample).length, now)) break;
        }

        return count;
    }

    /**
     * Hands out the movement TCP has not had, as events go over TCP anyway. The samples stay for the
     * next bundle: when UDP is back, that overtakes what TCP still holds up. What a spare part has,
     * the next sample brings too, so it is not worth both ways.
     * @param only Whether the samples go over TCP alone.
     * @return The samples, oldest first.
     */

    List<RelayState.Delivery> takeForTcp(boolean only) {
        List<RelayState.Delivery> taken = samples.stream().skip(overTcp).filter(sample -> !sample.isCopy() && (only || !sample.isSpare())).toList();
        overTcp = samples.size();
        return taken;
    }

    /**
     * Gives up on the oldest sample, or sees it confirmed.
     * @return The sample.
     */

    private RelayState.Delivery removeOldest() {
        overTcp = Math.max(0, overTcp - 1);
        return samples.removeFirst();
    }

    /**
     * Tells whether the recipient's line should get only the samples it needs.
     * @param now The time in nanoseconds.
     * @return Whether it filled up a short while ago.
     */

    public boolean isCrowded(long now) {
        return crowdedFor > 0 && now - crowdedFrom < crowdedFor;
    }

    /**
     * Tells a UDP path that may just have died, long before its probes do.
     * @return Whether no ack has moved on for a while, so that the samples should go over TCP too.
     */

    boolean isUnanswered() {
        return samples.getLast().getTime() - answerTime >= RepeatConstants.UNANSWERED_NANOS;
    }

    /**
     * @return The newest sample.
     */

    RelayState.Delivery getNewest() {
        return samples.getLast();
    }

    /**
     * @return How many samples wait for a confirmation.
     */

    public int getSize() {
        return samples.size();
    }
}
