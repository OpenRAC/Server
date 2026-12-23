package com.openrac.hub.ranking;

import com.openrac.common.model.results.Match;
import com.openrac.common.utils.auth.PlayerKeys;

import java.util.ArrayList;
import java.util.List;

/**
 * The keys an operator pinned for signed results, independent of registration, directory membership
 * and uploader identity.
 */

public final class TrustPolicy {
    private final List<TrustedIssuer> issuers = new ArrayList<>();

    /**
     * Reads the operator's setting.
     * @param history Comma-separated raw public keys, each optionally followed by @fromMillis@untilMillis.
     */

    public TrustPolicy(String history) {
        // Without a pin nothing is ranked.
        if (history.isBlank()) return;

        for (String item : history.split(",", -1)) issuers.add(read(item.strip()));
    }

    /**
     * @param item One key and its optional window.
     * @return The key.
     */

    private static TrustedIssuer read(String item) {
        String[] fields = item.split("@", -1);
        boolean limited = fields.length == 3;

        // A typing error must not leave a server unranked in silence.
        if (!PlayerKeys.isValid(fields[0]) || fields.length != 1 && !limited) throw new IllegalArgumentException("Invalid RESULT_ISSUERS");

        long from = limited ? Long.parseLong(fields[1]) : 0;
        long until = limited ? Long.parseLong(fields[2]) : Long.MAX_VALUE;

        // An empty window would trust nothing.
        if (from < 0 || from >= until) throw new IllegalArgumentException("Invalid result key window");

        return new TrustedIssuer(fields[0], from, until);
    }

    /**
     * @param match A signed match.
     * @return Whether its key was trusted for all of it.
     */

    boolean isTrusted(Match match) {
        return issuers.stream().anyMatch(issuer -> issuer.key.equals(match.issuer()) && issuer.from <= match.start() && match.end() < issuer.until);
    }

    /**
     * The interval during which an issuer is trusted.
     * @param key The issuer's public key.
     * @param from The first moment, in Unix milliseconds.
     * @param until The first moment after it.
     */

    private record TrustedIssuer(String key, long from, long until) {}
}
