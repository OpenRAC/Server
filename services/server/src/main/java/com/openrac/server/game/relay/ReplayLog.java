package com.openrac.server.game.relay;

import com.openrac.common.net.packets.model.relay.RoomChannel;
import com.openrac.common.utils.Clock;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.RelayConstants;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Set;

/**
 * The relayed frames one session's connection may still lose. A connection that breaks takes with
 * it what it had on the way, so both ends number the RELAY packets they send and count those they
 * receive. A client that comes back says how many it got, and gets the rest again. A lost event
 * would never come otherwise: a unit made then would stay unseen for the whole match. Its lock also
 * guards which connection the session's relay is on, so that each frame counts for one of them. No
 * other lock is taken while it is held.
 */

public final class ReplayLog {
    /* What is of no use later: movement and what goes with a moment of it. The next one replaces
       it, or a late one would only surprise the player. The game picks the same frames. A request
       to replay the objects is no such moment, as the game makes some of them only once. */
    private static final Set<RoomChannel> momentary = Set.of(RoomChannel.PLAYER_STATE_CHANGE, RoomChannel.VEHICLE_UPDATE, RoomChannel.PLAYER_STATE_STREAM,
            RoomChannel.HIT_CLAIM, RoomChannel.WEAPON_FIRE, RoomChannel.KNOCKBACK, RoomChannel.TALKING_FLAG);

    private final ArrayDeque<Entry> entries = new ArrayDeque<>(); // Oldest first.
    private final Session session; // Whose connection may break.
    private int bytes;
    private int sent; // RELAY packets written to the client, over all its connections.
    private int received; // RELAY packets it sent, likewise.

    /**
     * Starts with nothing to send again.
     * @param session The session whose connection may break.
     */

    ReplayLog(Session session) {
        this.session = session;
    }

    /**
     * Notes a frame the moment it is written to the connection.
     * @param frame The frame.
     */

    synchronized void addSent(RelayFrame frame) {
        // Movement with a stamp of its own is not a RELAY packet.
        if (!frame.isStamped()) sent++;

        // The others are counted but never sent again.
        if (isLasting(frame)) add(new Entry(frame, sent, Clock.now()));
    }

    /**
     * Keeps a frame that found no connection.
     * @param frame The frame.
     */

    synchronized void addMissed(RelayFrame frame) {
        // Every written frame has a lower number.
        if (isLasting(frame)) add(new Entry(frame, Integer.MAX_VALUE, Clock.now()));
    }

    /**
     * Adds a frame and gives up on the oldest past the limits.
     * @param entry The frame with its number.
     */

    private void add(Entry entry) {
        entries.add(entry);
        bytes += entry.getCost();

        trim(entry.time());
    }

    /**
     * Applies both limits even when no new frame has arrived.
     * @param now The time in milliseconds since startup.
     */

    private void trim(long now) {
        int limit = getLimit();

        while (!entries.isEmpty() && (bytes > limit || now - entries.getFirst().time() > RelayConstants.REPLAY_MILLIS))
            bytes -= entries.removeFirst().getCost();
    }

    /**
     * Takes out everything the client did not get. The numbers go on from what it has.
     * @param count How many RELAY packets it says it received.
     * @param now The time of the resume in milliseconds since startup.
     * @return The frames to send again, oldest first.
     */

    synchronized List<RelayFrame> take(int count, long now) {
        trim(now);

        List<RelayFrame> lost = entries.stream().filter(entry -> entry.number() > count).map(Entry::frame).toList();

        forget();
        sent = count;

        return lost;
    }

    /**
     * Gives up on what is kept, as the player left its party. The numbers go on.
     */

    public synchronized void forget() {
        entries.clear();
        bytes = 0;
    }

    /**
     * Counts a RELAY packet the client sent.
     */

    synchronized void countReceived() {
        received++;
    }

    /**
     * @return The bytes to keep, more when more players send some.
     */

    private int getLimit() {
        Party party = session.getParty();
        // Outside a party only a little can come.
        int players = party == null ? 0 : party.getPlayers();

        return RelayConstants.REPLAY_PLAYER_BYTES * Math.max(players, RelayConstants.REPLAY_LEAST_PLAYERS);
    }

    /**
     * @return How many RELAY packets came from the client.
     */

    public synchronized int getReceived() {
        return received;
    }

    /**
     * @param frame A frame.
     * @return Whether it still matters after a while.
     */

    private static boolean isLasting(RelayFrame frame) {
        return !frame.isStamped() && !frame.isReplaceable() && (frame.getChannel() == null || !momentary.contains(frame.getChannel()));
    }

    /**
     * A frame on its way to the client.
     * @param frame The frame.
     * @param number Which RELAY packet it was, counted from 1.
     * @param time When it was sent, as Clock.now().
     */

    private record Entry(RelayFrame frame, int number, long time) {
        /**
         * @return What it takes of the log's room. The smallest frames cost far more than they carry.
         */

        int getCost() {
            return RelayConstants.REPLAY_FRAME_BYTES + frame.getLength();
        }
    }
}
