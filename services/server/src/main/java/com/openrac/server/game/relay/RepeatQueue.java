package com.openrac.server.game.relay;

import com.openrac.common.system.constants.NetworkConstants;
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
    private final LineLoad line; // The recipient's, for all sources together.
    private int overTcp; // How many of the oldest went over TCP too.
    private RelayState.Delivery sent; // Newer samples still await the next flush.
    private RelayState.Delivery copy; // The last one with a datagram of its own.
    private int ackGeneration; // The newest ack's stamp.
    private int ackSequence;
    private boolean answered; // Whether an ack moved on since the last sample.
    private long answerTime; // The first sample after that.

    /**
     * Starts with nothing to repeat.
     * @param line How well the recipient's line carries what it gets.
     */

    public RepeatQueue(LineLoad line) {
        this.line = line;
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
        while (samples.size() > NetworkConstants.MAX_BUNDLE_SAMPLES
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
        boolean moved = generation != ackGeneration || sequence != ackSequence;

        answered |= moved;
        ackGeneration = generation;
        ackSequence = sequence;

        // Nobody can have handled what was never sent.
        if (samples.isEmpty() || samples.getLast().getAge(generation, sequence) > 0) return;

        int handled = samples.size();
        long after = now;

        for (Iterator<RelayState.Delivery> newest = samples.descendingIterator(); newest.hasNext(); handled--) {
            RelayState.Delivery sample = newest.next();
            int age = sample.getAge(generation, sequence);

            // This one has not arrived.
            if (age < 0) {
                after = sample.getTime();
                continue;
            }

            // Only its own ack tells how long the way was.
            if (age == 0) line.note(now - sample.getTime(), now);
            // The one it names went out before the next.
            else if (moved) line.noteAtLeast(now - after, now);

            // All before it have, also when it is gone itself.
            while (handled-- > 0) removeOldest();

            return;
        }

        // A full line answers after the sample was given up.
        if (moved) line.noteAtLeast(now - after, now);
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

        sent = getNewest();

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

            // A repeat would only keep it full.
            if (count == RepeatConstants.FULL_LINE_SAMPLES && line.isFull(now)) break;

            // Until now it is on its way.
            if (now - sample.getTime() < RepeatConstants.FREE_REPEAT_NANOS) continue;

            // By now it is confirmed, lost or on a long way.
            if (!line.takeLate(Short.BYTES + form.apply(sample).length, now)) break;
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
        sent = samples.peekLast();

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
     * @param ack What the recipient says it handled.
     * @return Whether the stamp could have reached it before the pending flush.
     */

    boolean canConfirm(StateBundle.Ack ack) {
        return sent != null && sent.covers(ack);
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
