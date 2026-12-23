package com.openrac.common.net.packets.values;

import com.openrac.common.utils.EnumUtils;

/**
 * What a host allows on voice, as CREATE2 asks for it.
 */

public enum VoicePolicy {
    OFF, // Nobody speaks.
    NORMAL, // The game's own mode decides.
    TEAM; // Teams keep to themselves even in a mode without them.

    /**
     * Resolves a voice policy from its byte.
     * @param id The policy byte read from the wire.
     * @return The matching policy, or null if the byte is out of range.
     */

    public static VoicePolicy get(int id) {
        return EnumUtils.get(values(), id);
    }
}
