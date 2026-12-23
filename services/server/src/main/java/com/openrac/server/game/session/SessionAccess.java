package com.openrac.server.game.session;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.moderation.GameModeration;
import com.openrac.common.net.packets.model.policy.SanctionLimits;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.controllers.RegionController;
import com.openrac.server.controllers.SanctionController;
import com.openrac.server.game.party.Party;

/**
 * What the operator, the hub and the party let one player do: whether it passed the server's
 * password, and until when its text and voice are muted. Any thread may read it, so its fields are
 * volatile.
 */

public final class SessionAccess {
    private final Session session;

    private volatile SanctionLimits limits = SanctionLimits.none;
    private volatile boolean voiceMuted; // Muted by the operator's own list.
    private volatile boolean unlocked; // It gave a locked server's password.

    /**
     * Starts without any sanction.
     * @param session The session these rules apply to.
     */

    SessionAccess(Session session) {
        this.session = session;
    }

    /**
     * Applies the sanctions as they stand now, telling the player what changed.
     * @return Whether this session may remain after a policy change.
     */

    public boolean refresh() {
        SanctionLimits before = limits;
        SanctionLimits managed = RegionController.getPolicy().limits(session.getAccountId(), session.getPlayerKey(), session.getInstallId(),
                session.getChannel().remoteAddress());

        limits = SanctionController.refresh(session, before, managed);

        // The client counts the mute down itself.
        if (limits.voice() != before.voice()) publishVoiceMute();

        // An unchanged policy refresh has no new sanctions to report.
        if (!before.equals(limits))
            Log.info("Sanctions session=" + session.getId() + " banned=" + limits.banned() + " chatMuted=" + isChatMuted() + " voiceMuted=" + isVoiceMuted() + ".");

        return !limits.banned();
    }

    /**
     * Sends the effective voice deadline on the reliable channel, including early lifts.
     */

    public void publishVoiceMute() {
        // Only clients that negotiated the notice can read it.
        if (!session.hasAdminProtocol() || !session.getClient().hasExtension(CapabilityConstants.EXT_VOICE_MUTE)) return;

        long until = limits.voice();
        // Neither the operator's nor the party's mute has an end.
        boolean indefinite = voiceMuted || until == Long.MAX_VALUE || isMutedInParty(true);
        int seconds = indefinite ? -1 : (int) Math.clamp((until - System.currentTimeMillis() + 999) / 1000, 0, Integer.MAX_VALUE);

        OutgoingPacket state = new OutgoingPacket(Packets.GAME_ADMIN.ordinal(), GameModeration.Command.VOICE_MUTE.ordinal());

        state.writeInt(seconds);
        session.send(state);
    }

    /**
     * @param voice True for voice, false for text.
     * @return Whether the player's own party muted it.
     */

    private boolean isMutedInParty(boolean voice) {
        Party party = session.getParty();

        return party != null && party.getSanctions().isMuted(session, voice);
    }

    /**
     * @return Whether the current mute covers both chat formats.
     */

    public boolean isChatMuted() {
        return limits.chat() > System.currentTimeMillis() || isMutedInParty(false);
    }

    /**
     * @return Whether the server should discard this member's microphone packets.
     */

    public boolean isVoiceMuted() {
        return voiceMuted || limits.voice() > System.currentTimeMillis() || isMutedInParty(true);
    }

    /**
     * @return Whether the player gave a locked server's password.
     */

    public boolean isUnlocked() {
        return unlocked;
    }

    /**
     * @param muted Whether the operator disabled this sender, independent of text chat.
     */

    public void setVoiceMuted(boolean muted) {
        voiceMuted = muted;
        publishVoiceMute();
    }

    /**
     * @param unlocked Whether the player gave a locked server's password.
     */

    public void setUnlocked(boolean unlocked) {
        this.unlocked = unlocked;
    }
}
