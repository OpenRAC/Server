package com.openrac.common.net.packets.model.moderation;

/**
 * Enums of the game's administration screens. The ordinals are wire bytes, so values are only ever
 * appended.
 */

public final class GameModeration {

    private GameModeration() {}

    /**
     * Requests and replies on GAME_ADMIN. The first nine also fit legacy PARTY requests.
     */

    public enum Command {
        PLAYER, REPORTS, GAMES, BANS, REVIEW, CLOSE, BROADCAST, EDIT, LIFT, TEAM, DETAIL, VOICE_MUTE
    }

    /**
     * Permission bit positions and SANCTION kinds. CLOSE is a notice only.
     */

    public enum Action {
        KICK, CHAT, VOICE, KEY, DEVICE, NETWORK, REPORT, GRANT, REVOKE, RENAME, TEAM, IP, CLOSE
    }

    /**
     * Where a report came from. Only MANUAL may create a pending one.
     */

    public enum Submission {
        MANUAL, SAMPLE, RELAY
    }

    /**
     * Ready reasons, in the same order as the game's menu.
     */

    public enum Reason {
        CHEATING, HARASSMENT, NAME, SPAM, IDLE, OTHER
    }
}
