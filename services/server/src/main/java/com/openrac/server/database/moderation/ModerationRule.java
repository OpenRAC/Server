package com.openrac.server.database.moderation;

import com.openrac.common.net.packets.model.moderation.GameModeration.Action;
import com.openrac.server.system.constants.ModerationConstants;

/**
 * One sanction. The original name binds a rename order only until the player picks a new name.
 * Never send a subject digest to players.
 * @param id The rule's number, 0 for one of another operator's list.
 * @param kind The action's ordinal, as the file stores it.
 * @param subject Whom it applies to, as a subject key.
 * @param key The player's verified key, empty for a guest.
 * @param player The name the player had.
 * @param author Who decided it.
 * @param reason The reason shown to the player.
 * @param until Its end in UTC milliseconds, or FOREVER.
 * @param appeal Where to appeal, empty for nowhere.
 */

public record ModerationRule(int id, int kind, String subject, String key, String player, String author, String reason, long until, String appeal) {
    /**
     * Works out when a sanction ends.
     * @param minutes How long it lasts, 0 for good.
     * @return Its end in UTC milliseconds.
     */

    public static long getDeadline(int minutes) {
        // The menus send zero for a permanent sanction.
        return minutes == 0 ? ModerationConstants.FOREVER : System.currentTimeMillis() + 60_000L * minutes;
    }

    /**
     * @return What the rule does.
     */

    public Action getAction() {
        return Action.values()[kind];
    }

    /**
     * @param now The time in UTC milliseconds.
     * @return Whether the rule still applies.
     */

    public boolean isActive(long now) {
        return until > now;
    }

    /**
     * @return Whether the rule keeps the player out, rather than only quiet.
     */

    public boolean isBan() {
        return getAction() != Action.CHAT && getAction() != Action.VOICE;
    }

    /**
     * @return Whether it only lasts until the player picks a new name.
     */

    public boolean isRename() {
        return getAction() == Action.RENAME;
    }

    /**
     * @return Whether the rule covers an address, which only an owner may decide.
     */

    public boolean isAddress() {
        return getAction() == Action.NETWORK || getAction() == Action.IP;
    }
}
