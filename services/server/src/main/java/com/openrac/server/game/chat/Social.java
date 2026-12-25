package com.openrac.server.game.chat;

import com.openrac.common.net.limits.RateLimit;
import com.openrac.hub.controllers.DirectoryController;
import com.openrac.hub.directory.Directory;
import com.openrac.server.game.session.Session;
import com.openrac.server.game.voice.VoiceRouter;
import com.openrac.server.system.constants.ChatConstants;
import com.openrac.server.system.constants.InviteConstants;

import java.util.Set;

/**
 * What a player keeps while it moves between public rooms, parties and connections: whom it has
 * blocked, the room it was last in and what its invitations, room changes and clock samples may
 * cost. Everything is touched under the membership lock, apart from the blocks and the voice
 * audience, which the datagram loop reads.
 */

public final class Social {
    private final RateLimit inviteLimit = new RateLimit(InviteConstants.INVITE_BURST, InviteConstants.INVITES_PER_SECOND);
    private final RateLimit switchLimit = new RateLimit(ChatConstants.SWITCH_BURST, ChatConstants.SWITCHES_PER_SECOND);
    private final RateLimit probeLimit = new RateLimit(ChatConstants.PROBE_BURST, ChatConstants.PROBES_PER_SECOND);

    private volatile Set<Long> blocks = Set.of(); // Positive for accounts, negative for guests' session ids.
    private volatile VoiceRouter voice; // The public room's audience, null outside one.

    private int lastRoom;
    private long probeMark; // The clock sample on its way through the host, 0 for none.
    private int probeHost;
    private boolean hinted; // It was told why its typed chat is refused.

    /**
     * @param session A player's session id.
     * @param account Its account, 0 for a guest.
     * @return Whether this player has blocked it.
     */

    boolean blocks(int session, long account) {
        return blocks.contains(account) || blocks.contains(-(long) session);
    }

    /**
     * Notes a clock sample sent to the party's host.
     * @param mark The sample.
     * @param host The host's session id.
     */

    public void startProbe(long mark, int host) {
        probeMark = mark;
        probeHost = host;
    }

    /**
     * Takes back a clock sample, once.
     * @param mark The sample as the host returned it.
     * @param host The session id of who returned it.
     * @return Whether that host was sent that sample.
     */

    public boolean finishProbe(long mark, int host) {
        // Anybody else's answer, or an old one, measures nothing.
        if (probeHost != host || probeMark != mark) return false;

        probeMark = 0;

        return true;
    }

    /**
     * @return Whether the player may send another invitation now.
     */

    public boolean takeInvite() {
        return inviteLimit.take();
    }

    /**
     * @return Whether the player may change rooms again now.
     */

    public boolean takeSwitch() {
        return switchLimit.take();
    }

    /**
     * @return Whether the player may send another clock sample now.
     */

    public boolean takeProbe() {
        return probeLimit.take();
    }

    /**
     * @return Whether the player has yet to hear why its typed chat is refused, true once.
     */

    public boolean takeChatHint() {
        boolean first = !hinted;

        hinted = true;

        return first;
    }

    /**
     * @param first A player.
     * @param second Another player.
     * @return Whether either has blocked contact with the other.
     */

    public static boolean isBlocked(Session first, Session second) {
        return first.getSocial().blocks(second.getId(), second.getAccountId()) || second.getSocial().blocks(first.getId(), first.getAccountId())
                || isBlocked(first.getContactKey(), second.getContactKey());
    }

    /**
     * @param first A player's contact key.
     * @param second Another player's contact key.
     * @return Whether the directory has a block between the two.
     */

    static boolean isBlocked(String first, String second) {
        Directory directory = DirectoryController.getDirectory();

        // Only a hub in this process keeps a directory.
        return directory != null && directory.isBlocked(first, second);
    }

    /**
     * @return A snapshot of the blocks, for lines that outlive their sender.
     */

    public Set<Long> getBlocks() {
        return blocks;
    }

    /**
     * @return The audience of the public room the player is in, or null.
     */

    public VoiceRouter getVoice() {
        return voice;
    }

    /**
     * @return The room the player was last in.
     */

    public int getLastRoom() {
        return lastRoom;
    }

    /**
     * @param blocks The players blocked: accounts positive, guests' session ids negative.
     */

    public void setBlocks(Set<Long> blocks) {
        this.blocks = Set.copyOf(blocks);
    }

    /**
     * @param voice The audience of the player's public room, or null outside one.
     */

    public void setVoice(VoiceRouter voice) {
        this.voice = voice;
    }

    /**
     * @param room The room the player is in.
     */

    public void setLastRoom(int room) {
        lastRoom = room;
    }
}
