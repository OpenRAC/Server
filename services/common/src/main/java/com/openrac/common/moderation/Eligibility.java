package com.openrac.common.moderation;

import com.openrac.common.database.banlists.SubscriptionRow;
import com.openrac.common.system.constants.SubscriptionConstants;
import com.openrac.common.utils.auth.PlayerKeys;

import java.net.URI;
import java.util.Arrays;

/**
 * Which regions the official network lists. Its hub decides on its own which publishers and keys qualify, whatever
 * the API subscribes to.
 */

public final class Eligibility {
    private static final String CLAIM_SEPARATORS = "[=@]";
    private static final String DEADLINE_PATTERN = "[1-9][0-9]{0,14}";

    /** Holds static checks only. */

    private Eligibility() {}

    /**
     * Reads what the API said about its subscriptions. A private hub or an older API leaves it empty.
     * @param message Comma separated issuer=key@deadline records, from the same snapshot as the rules.
     * @param now The time, in milliseconds since 1970.
     * @return The latest deadline of an approved list, or zero when there is none or the message is invalid.
     */

    public static long getDeadline(String message, long now) {
        // Only an API that follows lists sends a claim.
        if (message == null || message.isEmpty() || message.length() > SubscriptionConstants.MAX_CLAIM_LENGTH) return 0;

        long until = 0;

        for (String claim : message.split(",", -1)) {
            String[] fields = claim.split(CLAIM_SEPARATORS, -1);

            // One broken record spoils the message.
            if (fields.length != SubscriptionConstants.CLAIM_FIELDS || !BanList.isValidIssuer(fields[0]) || !PlayerKeys.isValid(fields[1])
                    || !fields[2].matches(DEADLINE_PATTERN)) return 0;

            long deadline = Long.parseLong(fields[2]);

            // Without the API, regions must not stay listed forever.
            if (deadline > now && isApproved(fields[0], fields[1]))
                until = Math.max(until, Math.min(deadline, now + SubscriptionConstants.FRESH_WINDOW));
        }

        return until;
    }

    /**
     * @param source A subscription.
     * @param list Its verified list.
     * @param hasExceptions Whether the list does not apply to some account here.
     * @return Until when the subscription could qualify, or zero for one that is not followed completely.
     */

    public static long getCandidateDeadline(SubscriptionRow source, BanList list, boolean hasExceptions) {
        return hasExceptions ? 0 : BanListSubscriptions.getFreshDeadline(source, list);
    }

    /**
     * @return Whether a region needs a current, approved ban list to be listed here.
     */

    public static boolean isRequired() {
        return SubscriptionConstants.isOfficialHub();
    }

    /**
     * @param host A region's advertised host.
     * @param port Its port.
     * @return Whether its operator published a deletion policy, where one is needed.
     */

    public static boolean hasDeletionPolicy(String host, int port) {
        return !isRequired() || hasDeletionPolicy(SubscriptionConstants.getDeletionPolicies(), host, port);
    }

    /**
     * @param policies Comma separated host:port=url pairs.
     * @param host A region's advertised host.
     * @param port Its port.
     * @return Whether one of them gives this exact address a public HTTPS page.
     */

    static boolean hasDeletionPolicy(String policies, String host, int port) {
        String endpoint = host + ":" + port;

        for (String entry : policies.split(",")) {
            String[] pair = entry.strip().split("=", 2);

            // Another region's, or not a usable address.
            if (pair.length != 2 || !pair[0].equalsIgnoreCase(endpoint) || pair[1].length() > SubscriptionConstants.MAX_POLICY_URL_LENGTH) continue;

            try {
                URI url = URI.create(pair[1]);

                // Players must be able to open it safely.
                if ("https".equals(url.getScheme()) && url.getHost() != null && url.getRawUserInfo() == null) return true;
            } catch (IllegalArgumentException invalid) {
                return false;
            }
        }

        return false;
    }

    /**
     * @param issuer A publisher.
     * @param publicKey Its signing key.
     * @return Whether the operator approved exactly this pair.
     */

    public static boolean isApproved(String issuer, String publicKey) {
        String pin = issuer + "=" + publicKey;
        return Arrays.stream(SubscriptionConstants.getAuthorities().split(",")).map(String::strip).anyMatch(pin::equals);
    }
}
