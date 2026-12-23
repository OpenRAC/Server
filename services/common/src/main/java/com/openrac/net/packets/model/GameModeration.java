package com.openrac.net.packets.model;

/** Append-only game protocol ordinals. The first nine actions also fit legacy PARTY requests. */

public final class GameModeration {
    private GameModeration() {}

    /** Requests and replies on GAME_ADMIN. */

    public enum Command {
        PLAYER, REPORTS, GAMES, BANS, REVIEW, CLOSE, BROADCAST, EDIT, LIFT, TEAM, DETAIL, VOICE_MUTE
    }

    /** Permission bit positions and SANCTION kinds. CLOSE is a notice only. */

    public enum Action {
        KICK, CHAT, VOICE, KEY, DEVICE, NETWORK, REPORT, GRANT, REVOKE, RENAME, TEAM, IP, CLOSE
    }

    /** Only MANUAL may create a pending report. */

    public enum Submission {
        MANUAL, SAMPLE, RELAY
    }

    /** Ready reasons, in the same order as the game's menu. */

    public enum Reason {
        CHEATING, HARASSMENT, NAME, SPAM, IDLE, OTHER
    }
}
