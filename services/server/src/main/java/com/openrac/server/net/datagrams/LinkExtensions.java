package com.openrac.server.net.datagrams;

import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.server.game.session.Session;

/**
 * What a session's datagrams may carry: what its client asked for, as far as the operator and the
 * session itself allow it.
 */

final class LinkExtensions {
    private LinkExtensions() {}

    /**
     * Finds out what a client's datagrams may carry.
     * @param client A session that wants secure UDP.
     * @param repeats Whether the operator allows repeats.
     * @param compact Whether the operator allows their short form.
     * @return The extensions both sides agree on.
     */

    static int negotiate(Session client, boolean repeats, boolean compact) {
        int allowed = CapabilityConstants.EXT_SECURE_UDP | CapabilityConstants.EXT_RELAY_STATE;

        // Voice is for players others can chat with.
        if (client.canChat()) allowed |= CapabilityConstants.EXT_VOICE;

        // Its input needs a path that the probes of movement prove.
        if (client.getClient().getGame() == OnlineGame.DEADLOCKED && client.getClient().hasExtension(CapabilityConstants.EXT_RELAY_STATE))
            allowed |= CapabilityConstants.EXT_CAMPAIGN;

        // Each one builds on the one before.
        if (repeats && client.getClient().hasExtension(CapabilityConstants.EXT_RELAY_STATE)) allowed |= CapabilityConstants.EXT_STATE_REPEAT;
        // Its bundles only differ in how they are written.
        if (compact && (allowed & CapabilityConstants.EXT_STATE_REPEAT) != 0 && client.getClient().hasExtension(CapabilityConstants.EXT_STATE_REPEAT))
            allowed |= CapabilityConstants.EXT_STATE_COMPACT;

        return allowed & client.getClient().getExtensions();
    }

    /**
     * @param extensions What both sides agreed on.
     * @param kind A datagram's kind.
     * @return Whether the client may send it. Each kind past the bind was agreed on by itself.
     */

    static boolean allow(int extensions, Opcodes.Datagram kind) {
        int needed = switch (kind) {
            case VOICE -> CapabilityConstants.EXT_VOICE;
            case STATE -> CapabilityConstants.EXT_RELAY_STATE;
            case INPUT -> CapabilityConstants.EXT_CAMPAIGN;
            case BIND, STATUS -> 0;
        };

        return (extensions & needed) == needed;
    }
}
