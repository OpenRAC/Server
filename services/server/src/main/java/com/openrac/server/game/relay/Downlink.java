package com.openrac.server.game.relay;

import com.openrac.common.net.limits.RateLimit;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.datagrams.SecureLink;
import com.openrac.server.system.constants.RepeatConstants;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What one recipient has yet to confirm over one link, and what came for it since its last
 * datagram. Samples of several players share a datagram, which costs one header and one write.
 * Only used under the party's own lock.
 */

public final class Downlink {
    private final Session recipient;
    private final SecureLink link;
    private final LineLoad line = new LineLoad(new RateLimit(RepeatConstants.LATE_REPEAT_BURST, RepeatConstants.LATE_REPEAT_PER_SECOND));

    private final Map<Integer, RepeatQueue> queues = new HashMap<>(); // By the source's session id.
    private final List<RelayState.Delivery> fresh = new ArrayList<>(); // New since the last datagram.

    private int wanted = -1; // A bit for each seat.
    private long wantedAt; // When the recipient last said so.

    /**
     * @param recipient The member it leads to.
     * @param link Its secure link, whose client reads repeats.
     */

    public Downlink(Session recipient, SecureLink link) {
        this.recipient = recipient;
        this.link = link;
    }

    /**
     * Keeps a sample for the next datagram and until it is confirmed.
     * @param sample The newest sample of its source.
     */

    public void add(RelayState.Delivery sample) {
        // An away receiver's connection dropped and its slot waits.
        if (recipient.isAway()) {
            sample.drop(recipient);
            return;
        }

        RepeatQueue queue = getQueue(sample.getSource());

        queue.add(sample);
        // Every datagram takes the repeats along, which is much for one copy.
        if (!sample.isCopy() || queue.takeCopy(sample)) fresh.add(sample);
    }

    /**
     * Forgets the samples the recipient has handled.
     * @param acks What it handled, by source.
     * @param now The receive time in nanoseconds.
     */

    public void confirm(List<StateBundle.Ack> acks, long now) {
        for (StateBundle.Ack ack : acks) {
            RepeatQueue queue = queues.get(ack.source());

            // The source may have left meanwhile.
            if (queue == null) continue;

            // Acknowledgments cannot cover samples still waiting for their first flush.
            if (queue.canConfirm(ack)) queue.confirm(ack.generation(), ack.sequence(), now);
        }
    }

    /**
     * Forgets a source that left.
     * @param source Its session id.
     */

    public void remove(int source) {
        queues.remove(source);
        fresh.removeIf(sample -> sample.getSource() == source);
    }

    /**
     * Takes what is due: the datagrams with everything new and the repeats of its sources. What the
     * path over UDP cannot take goes over TCP at once.
     * @param receipt The recipient's own ack, or null for none.
     * @param now The time in nanoseconds.
     * @return The bodies to send, none without a proven path.
     */

    public List<byte[]> take(StateBundle.Ack receipt, long now) {
        // The samples of one source go together.
        Set<Integer> sources = new LinkedHashSet<>();

        for (RelayState.Delivery sample : fresh) sources.add(sample.getSource());

        // Without a proven path no datagram has to be built.
        boolean open = link.canSendState(now);
        // An unproven path needs TCP alone.
        List<byte[]> bodies = open ? pack(sources, receipt) : List.of();

        // What TCP takes is counted there.
        for (RelayState.Delivery sample : fresh) if (open) sample.noteSent(recipient);

        fresh.clear();

        for (int source : sources) {
            RepeatQueue queue = queues.get(source);

            // The path may be gone, which probes notice only after two seconds.
            if (!open || queue.isUnanswered()) for (RelayState.Delivery sample : queue.takeForTcp(!open)) sample.sendFallback(recipient);
        }

        return bodies;
    }

    /**
     * Fills as few datagrams as the samples need.
     * @param sources The sources with something new.
     * @param receipt The recipient's own ack, or null for none.
     * @return The bodies.
     */

    private List<byte[]> pack(Set<Integer> sources, StateBundle.Ack receipt) {
        boolean compact = link.isCompact();
        List<byte[]> bodies = new ArrayList<>();
        List<byte[]> samples = new ArrayList<>();
        // An older game knows only the longer form.
        int room = NetworkConstants.MAX_BUNDLE_BYTES - (compact ? NetworkConstants.COMPACT_DOWN_HEADER : StateBundle.getOverhead(receipt != null));
        int left = room;

        for (int source : sources) {
            RepeatQueue queue = queues.get(source);
            // Each link negotiates its own sample format.
            List<byte[]> next = queue.take(room, compact ? RelayState.Delivery::getCompact : RelayState.Delivery::getBody);
            int length = next.stream().mapToInt(sample -> Short.BYTES + sample.length).sum();

            // Every reader of bundles also reads a single sample.
            if (length > room) {
                bodies.add(queue.getNewest().getBody());
                continue;
            }

            // Splitting a source's samples would make the older ones useless.
            if (length > left || samples.size() + next.size() > NetworkConstants.MAX_BUNDLE_SAMPLES) {
                bodies.add(serialize(receipt, samples));
                samples.clear();
                left = room;
            }

            samples.addAll(next);
            left -= length;
        }

        // The last one is seldom full.
        if (!samples.isEmpty()) bodies.add(serialize(receipt, samples));

        return bodies;
    }

    /**
     * @param source The source's session id.
     * @return What the recipient has yet to confirm of it.
     */

    private RepeatQueue getQueue(int source) {
        return queues.computeIfAbsent(source, key -> new RepeatQueue(line));
    }

    /**
     * @param seat Another player's seat.
     * @param now The time in nanoseconds.
     * @return Whether the recipient wants that player's movement at the full rate.
     */

    public boolean isWanted(int seat, long now) {
        // A list that stopped coming says nothing about now.
        return now - wantedAt >= RepeatConstants.WANTED_NANOS || (wanted & 1 << seat) != 0;
    }

    /**
     * @param now The time in nanoseconds.
     * @return Whether the line should get only the samples it needs.
     */

    public boolean isCrowded(long now) {
        return line.isCrowded(now);
    }

    /**
     * @param now The time in nanoseconds.
     * @return Whether the line should get whole packets alone.
     */

    public boolean isFull(long now) {
        return line.isFull(now);
    }

    /**
     * @return Whether the connection still uses this link.
     */

    public boolean isCurrent() {
        return link == recipient.getDatagrams().getSecure();
    }

    /**
     * @return Whether anything came since the last datagram on the current link.
     */

    public boolean isDue() {
        return !fresh.isEmpty() && isCurrent();
    }

    /**
     * @return The link it was made for.
     */

    public SecureLink getLink() {
        return link;
    }

    /**
     * @return The member it leads to.
     */

    public Session getRecipient() {
        return recipient;
    }

    /**
     * @param wanted A bit for each seat whose movement is to come at the full rate.
     * @param now The time in nanoseconds.
     */

    public void setWanted(int wanted, long now) {
        this.wanted = wanted;
        wantedAt = now;
    }

    /**
     * @param receipt The recipient's own ack, or null for none.
     * @param samples The samples as the recipient reads them.
     * @return The body of a datagram.
     */

    private byte[] serialize(StateBundle.Ack receipt, List<byte[]> samples) {
        // Older games cannot read the short form.
        return link.isCompact() ? CompactBundle.serialize(receipt, samples) : StateBundle.serialize(receipt, samples);
    }
}
