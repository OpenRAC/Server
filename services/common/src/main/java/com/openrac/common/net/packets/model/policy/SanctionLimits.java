package com.openrac.common.net.packets.model.policy;

/**
 * Until when a client may not play, chat or speak. Deadlines in Unix milliseconds allow enforcement
 * during a hub outage.
 * @param ban The end of its ban, zero for none.
 * @param chat The end of its chat mute, zero for none.
 * @param voice The end of its voice mute, zero for none.
 */

public record SanctionLimits(long ban, long chat, long voice) {
    public static final SanctionLimits none = new SanctionLimits(0, 0, 0);

    /**
     * Keeps the longer restriction on each channel.
     * @param rule Another rule about the same client.
     * @return Both together.
     */

    SanctionLimits with(PolicyRule rule) {
        // A rule only restricts the channels it names.
        return new SanctionLimits(rule.ban() ? Math.max(ban, rule.expires()) : ban, rule.chat() ? Math.max(chat, rule.expires()) : chat,
                rule.voice() ? Math.max(voice, rule.expires()) : voice);
    }

    /**
     * @return Whether a ban still applies.
     */

    public boolean banned() {
        return ban > System.currentTimeMillis();
    }
}
