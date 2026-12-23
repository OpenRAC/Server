package com.openrac.hub.moderation.banlist;

import com.openrac.hub.moderation.banlist.SubscriptionStore.Subscription;
import com.openrac.identity.PlayerKeys;
import com.openrac.system.Environment;

import java.net.URI;
import java.util.Arrays;

/** The official hub chooses which issuer and key pairs qualify, independently of the API's subscription pins. */

public final class Eligibility {
    /** @return Whether this hub requires an acknowledgement before listing any region. */

    public static boolean required() {
        return Environment.getBoolean("OFFICIAL_HUB", false);
    }

    /** @return Whether the publisher lists a public deletion policy for this exact region. */
    public static boolean published(String host, int port) {
        return !required() || policy(Environment.getString("OFFICIAL_DELETION_POLICIES", ""), host, port);
    }

    static boolean policy(String policies, String host, int port) {
        String endpoint = host + ":" + port;
        for (String entry : policies.split(",")) {
            String[] pair = entry.strip().split("=", 2);
            if (pair.length != 2 || !pair[0].equalsIgnoreCase(endpoint) || pair[1].length() > 512) continue;
            try {
                URI url = URI.create(pair[1]);
                if ("https".equals(url.getScheme()) && url.getHost() != null && url.getRawUserInfo() == null) return true;
            } catch (IllegalArgumentException invalid) {
                return false;
            }
        }
        return false;
    }

    /** @return Whether a particular pin appears in the operator's approved set. */

    public static boolean approved(String issuer, String publicKey) {
        String pin = issuer + "=" + publicKey;
        return Arrays.stream(Environment.getString("BAN_LIST_AUTHORITIES", "").split(",")).map(String::strip).anyMatch(pin::equals);
    }

    /** @return The approved publication window before the hub checks its own pins, or zero for a partial subscription. */

    public static long candidate(Subscription source, BanList list, boolean exceptions) {
        return exceptions ? 0 : source.freshUntil(list);
    }

    /**
     * Read only authenticated API policy messages. Private hubs and old APIs can leave this field empty.
     * @param message Comma-separated issuer=key@deadline records from the same snapshot as the rules.
     * @param now Current Unix milliseconds.
     * @return The latest qualifying deadline or zero for a missing or invalid claim.
     */

    public static long until(String message, long now) {
        if (message == null || message.isEmpty() || message.length() > 2048) return 0;

        long until = 0;
        for (String part : message.split(",", -1)) {
            String[] fields = part.split("[=@]", -1);
            if (fields.length != 3 || !BanList.validIssuer(fields[0]) || !PlayerKeys.valid(fields[1]) || !fields[2].matches("[1-9][0-9]{0,14}")) return 0;

            long deadline = Long.parseLong(fields[2]);
            // An API outage cannot keep stale registrations visible indefinitely.
            if (deadline > now && approved(fields[0], fields[1])) until = Math.max(until, Math.min(deadline, now + 2 * SubscriptionStore.INTERVAL));
        }
        return until;
    }
}
