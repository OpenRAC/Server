package com.openrac.server.game.chat;

import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.moderation.ReportEvidence;
import com.openrac.server.game.session.Session;

import java.util.Set;

/**
 * One line said in a public room, kept for those who come in later. It holds no session, card or
 * connection, so it says the same after its sender has left.
 * @param sender The sender's session id.
 * @param account The sender's account, 0 for a guest.
 * @param contactKey The sender's contact key.
 * @param blocks Whom the sender had blocked.
 * @param message The sender's number for the line.
 * @param packet The line as a room replays it.
 * @param evidence The receipt a reader can report it with.
 */

public record LobbyLine(int sender, long account, String contactKey, Set<Long> blocks, int message, OutgoingPacket packet, ReportEvidence evidence) {
    /**
     * @param viewer A player who came in.
     * @param author The line's sender if it is still here, else null.
     * @return Whether either has blocked the other, then or now.
     */

    public boolean isHiddenFrom(Session viewer, Session author) {
        // The sender may have blocked the viewer after it spoke.
        if (author != null && Social.isBlocked(author, viewer)) return true;

        return Social.isBlocked(contactKey, viewer.getContactKey()) || viewer.getSocial().blocks(sender, account)
                || blocks.contains(viewer.getAccountId()) || blocks.contains(-(long) viewer.getId());
    }
}
