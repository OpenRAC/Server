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
    private final RateLimit late = new RateLimit(RepeatConstants.LATE_REPEAT_BURST, RepeatConstants.LATE_REPEAT_PER_SECOND);

    private final Map<Integer, RepeatQueue> queues = new HashMap<>(); // By the source's session id.
    private final List<RelayState.Delivery> fresh = new ArrayList<>(); // New since the last datagram.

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
            if (queue != null) queue.confirm(ack.generation(), ack.sequence(), now);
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
        List<byte[]> bodies = open ? pack(sources, receipt) : List.of();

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
        List<byte[]> bodies = new ArrayList<>();
        List<byte[]> samples = new ArrayList<>();
        int room = NetworkConstants.MAX_BUNDLE_BYTES - StateBundle.getOverhead(receipt != null);
        int left = room;

        for (int source : sources) {
            List<byte[]> next = queues.get(source).take(room).stream().map(RelayState.Delivery::getBody).toList();
            int length = next.stream().mapToInt(sample -> Short.BYTES + sample.length).sum();

            // Every reader of bundles also reads a single sample.
            if (length > room) {
                bodies.add(next.getFirst());
                continue;
            }

            // Splitting a source's samples would make the older ones useless.
            if (length > left) {
                bodies.add(StateBundle.serialize(receipt, samples));
                samples.clear();
                left = room;
            }

            samples.addAll(next);
            left -= length;
        }

        // The last one is seldom full.
        if (!samples.isEmpty()) bodies.add(StateBundle.serialize(receipt, samples));

        return bodies;
    }

    /**
     * @param source The source's session id.
     * @return What the recipient has yet to confirm of it.
     */

    private RepeatQueue getQueue(int source) {
        return queues.computeIfAbsent(source, key -> new RepeatQueue(late));
    }

    /**
     * @param source The source's session id.
     * @param now The time in nanoseconds.
     * @return Whether the line fills up with what that source sends.
     */

    public boolean isCrowded(int source, long now) {
        return getQueue(source).isCrowded(now);
    }

    /**
     * @return Whether anything came since the last datagram.
     */

    public boolean isDue() {
        return !fresh.isEmpty();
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
}
