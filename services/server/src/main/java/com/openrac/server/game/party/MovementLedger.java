package com.openrac.server.game.party;

import com.openrac.common.net.limits.RateLimit;
import com.openrac.server.game.relay.RepeatQueue;
import com.openrac.server.game.relay.StateBundle;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.datagrams.SecureLink;
import com.openrac.server.system.constants.RepeatConstants;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What a match knows about each member's movement: what was handled of it, and what each recipient
 * has yet to confirm. A join, a leave, a return or a new host starts a new generation, and samples
 * already on their way in an older one still count until their source moves on to the new one. Only
 * used under the party's own lock.
 */

final class MovementLedger {
    private final Map<Session, StateWindow> windows = new HashMap<>(); // By source.
    private final Map<Session, Integer> since = new HashMap<>(); // The first generation each member was told.
    private final Map<Session, Downlink> downlinks = new HashMap<>(); // By recipient.
    private int generation; // Zero while no match runs.

    /**
     * Starts a new generation, or ends the match's movement.
     * @param generation The new generation, zero for none.
     * @param members The members told about it.
     */

    void begin(int generation, List<Session> members) {
        this.generation = generation;

        // Nothing of a finished match may reach the next one.
        if (generation == 0) {
            windows.clear();
            since.clear();
            downlinks.clear();
        }
        else for (Session member : members) since.putIfAbsent(member, generation);
    }

    /**
     * Forgets a member that leaves, as a source and as a recipient.
     * @param session The session leaving.
     */

    void remove(Session session) {
        windows.remove(session);
        since.remove(session);
        downlinks.remove(session);

        for (Downlink downlink : downlinks.values()) downlink.queues().remove(session.getId());
    }

    /**
     * Forgets what a member had yet to confirm on a connection it lost.
     * @param session The session that resumed.
     */

    void resume(Session session) {
        downlinks.remove(session);
    }

    /**
     * Takes a sample from a source that repeats them, before anything is checked or counted.
     * @param source The member that sent it.
     * @param generation The sample's generation.
     * @param sequence The sample's sequence.
     * @param repeated Whether a newer sample came along with it.
     * @return Whether to go on with it: false for one already handled.
     */

    boolean claim(Session source, int generation, int sequence, boolean repeated) {
        // A bad stamp is refused once, not with every repeat.
        if (!isKnown(source, generation)) return !repeated;

        return windows.computeIfAbsent(source, key -> new StateWindow()).claim(generation, sequence);
    }

    /**
     * Commits a sample that passed every check.
     * @param source The member that sent it.
     * @param generation The sample's generation.
     * @param sequence The sample's sequence.
     * @param local The local player index, 0 or 1.
     * @return Whether it is newer than that player's last one.
     */

    boolean accept(Session source, int generation, int sequence, int local) {
        return windows.computeIfAbsent(source, key -> new StateWindow()).accept(generation, sequence, local);
    }

    /**
     * Forgets the samples a recipient has handled.
     * @param recipient The member that confirms them.
     * @param acks What it handled, by source.
     * @param now The receive time in nanoseconds.
     */

    void confirm(Session recipient, List<StateBundle.Ack> acks, long now) {
        Downlink downlink = downlinks.get(recipient);

        // An ack of an older connection confirms nothing.
        if (downlink == null || downlink.link() != recipient.getDatagrams().getSecure()) return;

        for (StateBundle.Ack ack : acks) {
            RepeatQueue queue = downlink.queues().get(ack.source());

            // The source may have left meanwhile.
            if (queue != null) queue.confirm(ack.generation(), ack.sequence(), now);
        }
    }

    /**
     * @param source A member.
     * @param generation A sample's generation.
     * @return Whether the sample may still count: of this match, or since the source joined it.
     */

    boolean isAccepted(Session source, int generation) {
        // Only sources that repeat can have older samples worth waiting for.
        return hasRepeats(source) ? isKnown(source, generation) : isCurrent(generation);
    }

    /**
     * @param recipient A member.
     * @param generation A sample's generation.
     * @return Whether the recipient can place the sample.
     */

    boolean isReadable(Session recipient, int generation) {
        return isCurrent(generation) || hasRepeats(recipient) && isKnown(recipient, generation);
    }

    /**
     * @param generation A sample's generation.
     * @return Whether it is the one running now.
     */

    private boolean isCurrent(int generation) {
        return generation != 0 && generation == this.generation;
    }

    /**
     * @param member A member.
     * @param generation A sample's generation.
     * @return Whether the member was told that generation in this match.
     */

    private boolean isKnown(Session member, int generation) {
        Integer first = since.get(member);

        // The counter wraps, so only differences can be compared.
        return first != null && generation != 0 && generation - first >= 0 && this.generation - generation >= 0;
    }

    /**
     * @param member A member.
     * @return Whether its secure link carries repeats.
     */

    private static boolean hasRepeats(Session member) {
        SecureLink link = member.getDatagrams().getSecure();

        return link != null && link.hasRepeats();
    }

    /**
     * @param recipient A member whose link carries repeats.
     * @param source The member whose movement goes to it.
     * @return What the recipient has yet to confirm of that source.
     */

    RepeatQueue getQueue(Session recipient, Session source) {
        SecureLink link = recipient.getDatagrams().getSecure();
        Downlink downlink = downlinks.get(recipient);

        // Acks never cross from one link to the next.
        if (downlink == null || downlink.link() != link) {
            downlink = new Downlink(link, new HashMap<>(), new RateLimit(RepeatConstants.LATE_REPEAT_BURST, RepeatConstants.LATE_REPEAT_PER_SECOND));
            downlinks.put(recipient, downlink);
        }

        RateLimit late = downlink.late();

        return downlink.queues().computeIfAbsent(source.getId(), key -> new RepeatQueue(late));
    }

    /**
     * @param recipient A member whose link carries repeats.
     * @param source The member whose movement goes to it.
     * @param now The time in nanoseconds.
     * @return Whether the recipient's line has room for samples that only save a tick of waiting.
     */

    boolean hasRoom(Session recipient, Session source, long now) {
        return since.size() <= RepeatConstants.SPARE_MEMBERS && !getQueue(recipient, source).isCrowded(now);
    }

    /**
     * @param member A member.
     * @return The ack of its own movement, or null when none was handled yet.
     */

    StateBundle.Ack getReceipt(Session member) {
        StateWindow window = windows.get(member);

        return window == null ? null : window.getReceipt();
    }

    /**
     * @param members Members of the match.
     * @return The newest ack of each, named by its session, leaving out those that never moved.
     */

    List<StateBundle.Ack> getReceipts(Collection<Session> members) {
        List<StateBundle.Ack> receipts = new ArrayList<>();

        for (Session member : members) {
            StateBundle.Ack receipt = getReceipt(member);

            if (receipt != null) receipts.add(new StateBundle.Ack(member.getId(), receipt.generation(), receipt.sequence()));
        }

        return receipts;
    }

    /**
     * What one recipient has yet to confirm over one link.
     * @param link The secure link.
     * @param queues The samples by the source's session id.
     * @param late The bytes of late repeats it may still get, of all sources together.
     */

    private record Downlink(SecureLink link, Map<Integer, RepeatQueue> queues, RateLimit late) {}
}
