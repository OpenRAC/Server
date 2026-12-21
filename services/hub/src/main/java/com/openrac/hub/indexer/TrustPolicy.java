package com.openrac.hub.indexer;

import com.openrac.identity.PlayerKeys;
import com.openrac.results.SignedResult.Match;

import java.util.ArrayList;
import java.util.List;

/** Operator pins, independent of registration, directory membership and uploader identity. */
public final class TrustPolicy {
    /** The interval during which an issuer was trusted. */

    private record Window(String issuer, long from, long until) {}
    private final List<Window> windows = new ArrayList<>();

    /** Comma separated raw public keys, optionally followed by @fromMillis@untilMillis. */
    public TrustPolicy(String history) {
        if (history.isBlank()) return;
        for (String item : history.split(",", -1)) {
            String[] fields = item.strip().split("@", -1);
            if (!PlayerKeys.valid(fields[0]) || fields.length != 1 && fields.length != 3)
                throw new IllegalArgumentException("Invalid RESULT_ISSUERS");
            long from = fields.length == 1 ? 0 : Long.parseLong(fields[1]);
            long until = fields.length == 1 ? Long.MAX_VALUE : Long.parseLong(fields[2]);
            if (from < 0 || from >= until) throw new IllegalArgumentException("Invalid result key window");
            windows.add(new Window(fields[0], from, until));
        }
    }

    /**
     * @param match Signed match metadata.
     * @return Whether the signing key was trusted for this match.
     */

    public boolean permits(Match match) {
        return windows.stream().anyMatch(w -> w.issuer.equals(match.issuer()) && w.from <= match.start() && match.end() < w.until);
    }
}
