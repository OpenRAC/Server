package com.openrac.server.game.party;

import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.server.game.relay.CompactBundle;
import com.openrac.server.game.relay.Downlink;
import com.openrac.server.game.relay.RelayFrame;
import com.openrac.server.game.relay.StateBundle;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.datagrams.SecureLink;
import com.openrac.server.system.constants.RepeatConstants;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;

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
    private int players; // Everybody told of it, second local players included.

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

        countPlayers();
    }

    /**
     * Forgets a member that leaves, as a source and as a recipient.
     * @param session The session leaving.
     */

    void remove(Session session) {
        windows.remove(session);
        since.remove(session);
        countPlayers();
        downlinks.remove(session);

        for (Downlink downlink : downlinks.values()) downlink.remove(session.getId());
    }

    /**
     * Counts who plays, which decides how much each line is asked to carry.
     */

    private void countPlayers() {
        players = since.keySet().stream().mapToInt(Session::getPlayers).sum();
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
        if (downlink == null || downlink.getLink() != recipient.getDatagrams().getSecure()) return;

        downlink.confirm(acks, now);
    }

    /**
     * Writes a short bundle's numbers out, which takes knowing what came before.
     * @param sender The member that sent it.
     * @param bundle The bundle.
     * @param members Every member by its seat, null for an empty one.
     * @return The same bundle in the longer form.
     */

    StateBundle expand(Session sender, CompactBundle bundle, IntFunction<Session> members) {
        int current = CompactBundle.resolve(generation, bundle.generation(), Byte.SIZE);
        List<StateBundle.Ack> acks = new ArrayList<>();
        List<StateBundle.Sample> samples = new ArrayList<>();

        for (CompactBundle.Ack ack : bundle.acks()) {
            Session source = members.apply(ack.seat());

            // A player who left has nothing to confirm.
            if (source != null) acks.add(new StateBundle.Ack(source.getId(), current, resolve(source, current, ack.sequence())));
        }

        for (CompactBundle.Sample sample : bundle.samples()) {
            int stamp = CompactBundle.resolve(generation, sample.generation(), Byte.SIZE);
            // An empty seat must never turn into a broadcast.
            boolean broadcast = sample.seat() == NetworkConstants.COMPACT_EVERYBODY;
            Session target = broadcast ? null : members.apply(sample.seat());
            // An empty seat is nobody, which is not the same as everybody.
            int address = broadcast ? NetworkConstants.BROADCAST : target == null ? -1 : target.getId();

            samples.add(new StateBundle.Sample(ByteBuffer.allocate(NetworkConstants.STATE_HEADER + sample.data().length).putInt(stamp)
                    .putInt(resolve(sender, stamp, sample.sequence())).putInt(address).put(sample.data()).array()));
        }

        return new StateBundle(acks, samples);
    }

    /**
     * @param source The member a sample came from.
     * @param generation The sample's generation.
     * @param low The low bits of its sequence.
     * @return The sequence nearest to that member's last one.
     */

    private int resolve(Session source, int generation, int low) {
        StateWindow window = windows.get(source);

        // Everybody starts counting from zero.
        return CompactBundle.resolve(window == null ? 0 : window.getHandled(generation), low, Short.SIZE);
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
     * @param link The link that negotiated repeats.
     * @return What it has yet to confirm.
     */

    Downlink getDownlink(Session recipient, SecureLink link) {
        Downlink downlink = downlinks.get(recipient);

        // Acks never cross from one link to the next.
        if (downlink == null || downlink.getLink() != link) {
            downlink = new Downlink(recipient, link);
            downlinks.put(recipient, downlink);
        }

        return downlink;
    }

    /**
     * @return The recipients with something new.
     */

    List<Downlink> getDue() {
        return downlinks.values().stream().filter(Downlink::isDue).toList();
    }

    /**
     * @return Whether a datagram should wait for more, as only a larger party's have enough in common.
     */

    boolean isJoined() {
        return players > RepeatConstants.SPARE_PLAYERS;
    }

    /**
     * Decides whether a part of a movement packet is worth sending, as the whole packet follows.
     * @param downlink The recipient's queue.
     * @param seat The sender's seat.
     * @param frame The part.
     * @param now The time in nanoseconds.
     * @return Whether the recipient wants it and its line has room for it.
     */

    boolean isPartDue(Downlink downlink, int seat, RelayFrame frame, long now) {
        // Only games that say whom they want can do without the rest.
        boolean wanted = downlink.getLink().isCompact() ? downlink.isWanted(seat, now) : !frame.isSpare() || players <= RepeatConstants.SPARE_PLAYERS;

        // No other packet has the place some parts end with.
        if (frame.hasPlace()) return true;

        // A crowded line loses the spare parts first, then all of them.
        return wanted && !(frame.isSpare() ? downlink.isCrowded(now) : downlink.isFull(now));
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
}
