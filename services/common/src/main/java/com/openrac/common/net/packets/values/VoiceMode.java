package com.openrac.common.net.packets.values;

/**
 * Who hears whom, as a VOICE_ROSTER says it.
 */

public enum VoiceMode {
    STAGING, // Everybody hears everybody.
    INDIVIDUAL, // A match without teams, where everybody still hears everybody.
    TEAM // Each team hears itself.
}
