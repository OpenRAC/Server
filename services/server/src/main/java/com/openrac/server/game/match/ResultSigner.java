package com.openrac.server.game.match;

import com.openrac.common.model.results.Match;
import com.openrac.common.model.results.SignedResult;
import com.openrac.common.utils.auth.ServerKey;

/**
 * Signs results with the key the game port already proves itself with.
 * @param key The server's key.
 */

record ResultSigner(ServerKey key) {
    /**
     * Signs a match of this server.
     * @param match The match.
     * @return The match with its signature.
     */

    SignedResult sign(Match match) {
        // Other servers would refuse it, and blame the key.
        if (!getIssuer().equals(match.issuer()) || !match.isPlausible(System.currentTimeMillis())) throw new IllegalArgumentException("invalid match");

        return new SignedResult(match, key.sign(SignedResult.createBody(match)));
    }

    /**
     * @return The public key results carry.
     */

    String getIssuer() {
        return key.publicKey();
    }
}
