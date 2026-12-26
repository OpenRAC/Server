package com.openrac.server.game.relay;

import com.openrac.common.utils.logger.Log;
import com.openrac.common.utils.logger.LogThrottle;
import com.openrac.server.controllers.TelemetryController;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.ConnectionConstants;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.atomic.LongAdder;

/**
 * One session's relay counters: what it sent and received, what was dropped on its way and why,
 * and how deep its queue got. The sender's thread counts what it sends and what was refused; the
 * receiver's counts what it got. {@link #take()} empties them for the party's periodic line.
 */

public class RelayStats {
    // Kept for the session's whole life, for the hub.
    private final LongAdder totalIn = new LongAdder();
    private final LongAdder totalOut = new LongAdder();
    private final AtomicLongArray lifetime = new AtomicLongArray(DropReason.values().length);
    private final Map<String, LongAdder> refusals = new ConcurrentHashMap<>(); // What other subsystems refused.

    // Emptied by each periodic line.
    private final AtomicLong framesIn = new AtomicLong();
    private final AtomicLong bytesIn = new AtomicLong();
    private final AtomicLong framesOut = new AtomicLong();
    private final AtomicLong bytesOut = new AtomicLong();
    private final AtomicLongArray drops = new AtomicLongArray(DropReason.values().length);
    private final AtomicLong repeats = new AtomicLong(); // Movement that came again after it was handled.
    private final AtomicLong repairs = new AtomicLong(); // Movement a later datagram brought.
    private final AtomicLong deepestFrames = new AtomicLong(); // Most replaceable frames held at once.
    private final AtomicLong deepestBytes = new AtomicLong(); // Most bytes queued while not writable.

    private final LogThrottle dropLines = new LogThrottle(ConnectionConstants.DROP_LOG_SECONDS);

    /**
     * Counts a frame the session sent.
     * @param frame The frame.
     */

    public void received(RelayFrame frame) {
        totalIn.increment();
        framesIn.incrementAndGet();
        bytesIn.addAndGet(frame.getLength());
    }

    /**
     * Counts a frame written to the session.
     * @param frame The frame.
     */

    public void sent(RelayFrame frame) {
        totalOut.increment();
        framesOut.incrementAndGet();
        bytesOut.addAndGet(frame.getLength());
    }

    /**
     * Counts movement the session sent again after it was handled.
     */

    public void repeated() {
        repeats.incrementAndGet();
    }

    /**
     * Counts movement of a lost datagram that a later one brought.
     */

    public void repaired() {
        repairs.incrementAndGet();
    }

    /**
     * Notes how much waits for the session while it does not read.
     * @param frames The replaceable frames held.
     * @param bytes The bytes queued since it stopped reading.
     */

    public void queued(int frames, long bytes) {
        deepestFrames.accumulateAndGet(frames, Math::max);
        deepestBytes.accumulateAndGet(bytes, Math::max);
    }

    /**
     * Counts a dropped frame and logs it, one line per interval with the count held back.
     * @param reason Why it was dropped.
     * @param frame The frame.
     * @param receiver The member it did not reach, or null when it reached nobody.
     */

    public void drop(DropReason reason, RelayFrame frame, Session receiver) {
        lifetime.incrementAndGet(reason.ordinal());
        TelemetryController.logRefusal(frame.getSender(), reason.name(), frame.getChannelName() == null ? "OTHER" : frame.getChannelName());
        drops.incrementAndGet(reason.ordinal());

        long held = dropLines.pass();

        // Only one line per interval is logged.
        if (held < 0) return;

        Session sender = frame.getSender();
        Party party = sender.getParty();

        // A drop may not belong to any one receiver.
        String to = receiver == null ? "" : " for session " + receiver.getId() + " (" + receiver.getName() + ")";

        // A sender outside a party has no slot to name.
        String where = party == null ? "outside a party" : "in party " + party.getCode() + " client=" + party.getSlot(sender);

        Log.warning("Relay drop (" + reason.name().toLowerCase(Locale.ROOT) + "): from session " + sender.getId() + " (" + sender.getName() + ")" + to + " "
                + where + ", " + frame.describe() + "; " + held + " more drops since the last line.");
    }

    /**
     * Counts a packet another subsystem refused.
     * @param sender Authenticated sender.
     * @param channel Source subsystem.
     * @param reason Internal reason, independent of client input.
     */

    public void reject(Session sender, String channel, String reason) {
        String code = channel + "_" + reason.toUpperCase(Locale.ROOT).replace('-', '_');
        refusals.computeIfAbsent(code, ignored -> new LongAdder()).increment();
        TelemetryController.logRefusal(sender, code, channel);
    }

    /**
     * Empties the counters.
     * @return What they held since the last call.
     */

    public Counts take() {
        long[] dropped = new long[DropReason.values().length];

        for (int i = 0; i < dropped.length; i++) dropped[i] = drops.getAndSet(i, 0);

        return new Counts(framesIn.getAndSet(0), bytesIn.getAndSet(0), framesOut.getAndSet(0), bytesOut.getAndSet(0), dropped,
                repeats.getAndSet(0), repairs.getAndSet(0), deepestFrames.getAndSet(0), deepestBytes.getAndSet(0));
    }

    /**
     * @param reason A reason.
     * @return The frames dropped for it since the last {@link #take()}.
     */

    public long getDrops(DropReason reason) {
        return drops.get(reason.ordinal());
    }

    /**
     * @return The samples that came again since the last {@link #take()}.
     */

    public long getRepeats() {
        return repeats.get();
    }

    /**
     * @return The samples a later datagram repaired since the last {@link #take()}.
     */

    public long getRepairs() {
        return repairs.get();
    }

    /**
     * @return The frames the session sent since the last {@link #take()}.
     */

    public long getFramesIn() {
        return framesIn.get();
    }

    /**
     * @return The frames written to the session since the last {@link #take()}.
     */

    public long getFramesOut() {
        return framesOut.get();
    }

    /**
     * @return Every frame the session ever sent.
     */

    public long getTotalIn() {
        return totalIn.sum();
    }

    /**
     * @return Every frame ever written to the session.
     */

    public long getTotalOut() {
        return totalOut.sum();
    }

    /**
     * @return Nonzero lifetime drops, unaffected by the statistics logger.
     */

    public Map<String, Long> getLosses() {
        Map<String, Long> losses = new HashMap<>();

        for (DropReason reason : DropReason.values()) {
            long count = lifetime.get(reason.ordinal());

            // The hub is told only what went wrong.
            if (count > 0) losses.put(reason.name(), count);
        }

        refusals.forEach((code, count) -> losses.put(code, count.sum()));

        return losses;
    }

    /**
     * What one or more sessions' counters held over an interval.
     * @param framesIn Frames sent by the sessions.
     * @param bytesIn Their payload bytes.
     * @param framesOut Frames written to the sessions.
     * @param bytesOut Their payload bytes.
     * @param drops Frames dropped, by {@link DropReason} ordinal.
     * @param repeats Movement samples that came again after they were handled.
     * @param repairs Movement samples a later datagram brought.
     * @param deepestFrames The most replaceable frames one session held.
     * @param deepestBytes The most bytes queued for one session that did not read.
     */

    public record Counts(long framesIn, long bytesIn, long framesOut, long bytesOut, long[] drops, long repeats, long repairs,
                         long deepestFrames, long deepestBytes) {
        /**
         * Adds another session's counts.
         * @param other The other counts.
         * @return The sum, with the deeper queue.
         */

        public Counts plus(Counts other) {
            long[] sum = drops.clone();

            for (int i = 0; i < sum.length; i++) sum[i] += other.drops[i];

            return new Counts(framesIn + other.framesIn, bytesIn + other.bytesIn, framesOut + other.framesOut, bytesOut + other.bytesOut, sum,
                    repeats + other.repeats, repairs + other.repairs, Math.max(deepestFrames, other.deepestFrames), Math.max(deepestBytes, other.deepestBytes));
        }

        /**
         * @return Whether anything happened at all.
         */

        public boolean isEmpty() {
            return framesIn == 0 && framesOut == 0 && getDropped() == 0;
        }

        /**
         * @return Every dropped frame, whatever the reason.
         */

        public long getDropped() {
            long total = 0;

            for (long count : drops) total += count;

            return total;
        }

        /**
         * Describes the counts for a log line.
         * @return Frames and bytes each way, drops by reason, and the deepest queue.
         */

        public String describe() {
            StringBuilder line = new StringBuilder("in " + framesIn + " frames (" + bytesIn + " bytes), out "
                    + framesOut + " frames (" + bytesOut + " bytes); dropped");

            for (DropReason reason : DropReason.values())
                line.append(" ").append(reason.name().toLowerCase(Locale.ROOT)).append(" ").append(drops[reason.ordinal()]);

            return line + "; " + repeats + " repeats, " + repairs + " repaired; deepest queue " + deepestFrames + " frames held, " + deepestBytes + " bytes";
        }
    }
}
