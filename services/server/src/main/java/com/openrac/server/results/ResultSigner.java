package com.openrac.server.results;

import com.openrac.identity.ServerKey;
import com.openrac.results.SignedResult;
import com.openrac.results.SignedResult.Match;

/** Uses the game listener's existing application key, including the configured override. */
public record ResultSigner(ServerKey key) {
    public SignedResult sign(Match match) {
        if (!key.publicKey().equals(match.issuer()) || !match.plausible(System.currentTimeMillis()))
            throw new IllegalArgumentException("invalid match");
        return new SignedResult(match, key.sign(match.body()));
    }
}
