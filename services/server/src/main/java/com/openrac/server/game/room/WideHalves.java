package com.openrac.server.game.room;

/**
 * The halves a wide party's host sends ahead of its settings and its final scores. Each one waits
 * for the very next send from the host, to the same recipient.
 * @param settings The settings of the slots past the game's own, or null.
 * @param settingsTarget The session id those went to.
 * @param scores The scores of the players past them, or null.
 * @param scoresTarget The session id those went to, or -1.
 */

record WideHalves(GameMessage settings, int settingsTarget, GameMessage scores, int scoresTarget) {
    static final WideHalves NONE = new WideHalves(null, 0, null, -1);

    /**
     * @param message The settings half.
     * @param target The session id it went to.
     * @return These halves with the settings half waiting.
     */

    WideHalves withSettings(GameMessage message, int target) {
        return new WideHalves(message, target, scores, scoresTarget);
    }

    /**
     * @param message The scores half.
     * @param target The session id it went to.
     * @return These halves with the scores half waiting.
     */

    WideHalves withScores(GameMessage message, int target) {
        return new WideHalves(settings, settingsTarget, message, target);
    }

    /**
     * @param message A settings object.
     * @param target The session id it is addressed to.
     * @return Whether the settings half that waits went to the same recipient with the same id.
     */

    boolean isFor(GameMessage message, int target) {
        return settings != null && target == settingsTarget && settings.getNetworkInt(0) == message.getNetworkInt(0);
    }

    /**
     * @return Whether a half still waits for its other one.
     */

    boolean isWaiting() {
        return settings != null || scoresTarget >= 0;
    }
}
