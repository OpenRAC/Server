package com.openrac.server.net.hub;

import io.netty.channel.Channel;
import io.netty.util.AttributeKey;

import com.openrac.common.net.packets.model.policy.TrustScores;
import com.openrac.common.system.constants.AdminConstants;
import com.openrac.server.controllers.HubController;
import com.openrac.server.system.constants.ModerationConstants;

/**
 * How far the hub trusts the accounts playing here. The scores belong to one registration: they go
 * with the link they came on, so none survives a reconnect.
 */

public final class HubTrust {
    private static final AttributeKey<TrustScores> scores = AttributeKey.valueOf(HubTrust.class, "scores");

    private HubTrust() {}

    /**
     * Keeps the scores the hub worked out for this registration.
     * @param link The link they came on.
     * @param snapshot The scores.
     */

    public static void receive(Channel link, TrustScores snapshot) {
        // A late reply cannot survive reconnecting on a different channel.
        if (HubController.isManaging(link) && HubController.hasExtension(AdminConstants.TRUST_SCORES)) link.attr(scores).set(snapshot);
    }

    /**
     * Tells whether the hub vouches for an account.
     * @param account The account the player logged in with.
     * @return Whether it may enter rooms for trusted players.
     */

    public static boolean isTrusted(long account) {
        TrustScores snapshot = getScores();

        // Missing hub state keeps private rooms closed.
        return snapshot != null && snapshot.permits(account, ModerationConstants.TRUSTED_MIN_SCORE, System.currentTimeMillis());
    }

    /**
     * Tells whether the hub distrusts an account. Unknown or stale scores leave matchmaking to
     * local reviews.
     * @param account The account the player logged in with.
     * @return Whether its score is below that of a new account.
     */

    public static boolean isLowTrust(long account) {
        TrustScores snapshot = getScores();
        long now = System.currentTimeMillis();

        // An expiry too far ahead comes from a wrong clock.
        if (snapshot == null || snapshot.expires() <= now || snapshot.expires() > now + AdminConstants.SCORE_LIFETIME_MS) return false;

        return snapshot.values().getOrDefault(account, ModerationConstants.REVIEWED_MIN_SCORE) < ModerationConstants.REVIEWED_MIN_SCORE;
    }

    /**
     * @return The scores of the current registration, or null.
     */

    private static TrustScores getScores() {
        Channel link = HubController.getLink();

        return link == null || !HubController.isManaging(link) ? null : link.attr(scores).get();
    }
}
