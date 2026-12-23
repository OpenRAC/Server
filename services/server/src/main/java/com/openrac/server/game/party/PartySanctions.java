package com.openrac.server.game.party;

import com.openrac.common.net.packets.model.events.EventKind;
import com.openrac.server.controllers.TelemetryController;
import com.openrac.server.game.session.Session;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Whom a party silenced or removed. Each player is known by its subject, so leaving and coming
 * back undoes nothing. The mutes are read from any thread; the removed players are only touched
 * under the membership lock.
 */

public final class PartySanctions {
    private final Party party;

    private final Set<String> textMutes = ConcurrentHashMap.newKeySet();
    private final Set<String> voiceMutes = ConcurrentHashMap.newKeySet();
    private final Set<String> kicked = new HashSet<>();

    /**
     * @param party The party that hands these out.
     */

    PartySanctions(Party party) {
        this.party = party;
    }

    /**
     * Silences a member for as long as the party lasts.
     * @param target The member.
     * @param voice True for voice, false for text.
     */

    public void mute(Session target, boolean voice) {
        getMutes(voice).add(target.getSubject());

        // Only the microphone has a light to change.
        if (voice) target.getAccess().publishVoiceMute();
    }

    /**
     * Keeps a removed member out of match finding.
     * @param session The session the host removed.
     */

    public void noteKick(Session session) {
        // Count a kick once per identity in this room.
        if (kicked.add(session.getSubject())) TelemetryController.logEvent(EventKind.ROOM, session, party, "KICK", 0);
    }

    /**
     * @param target A member.
     * @param voice True for voice, false for text.
     * @return Whether this party silenced it.
     */

    public boolean isMuted(Session target, boolean voice) {
        Set<String> muted = getMutes(voice);

        // Naming the player costs more than the usual empty set.
        return !muted.isEmpty() && muted.contains(target.getSubject());
    }

    /**
     * @param session A session.
     * @return Whether this party removed it.
     */

    public boolean isKicked(Session session) {
        return kicked.contains(session.getSubject());
    }

    /**
     * @param voice True for voice, false for text.
     * @return The players silenced that way.
     */

    private Set<String> getMutes(boolean voice) {
        return voice ? voiceMutes : textMutes;
    }
}
