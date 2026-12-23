package com.openrac.server.net.discovery;

import com.openrac.common.utils.HashUtils;
import com.openrac.server.system.constants.DiscoveryConstants;
import com.openrac.server.system.constants.HttpConstants;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

/**
 * What the operator asks of players before they log in. A hidden server can still be typed in
 * directly.
 * @param hidden Whether the launcher leaves the server out of its lists.
 * @param locked Whether a password is needed.
 * @param rules The house rules.
 * @param privacy What the operator sees and keeps.
 * @param recommendations Other servers' addresses.
 */

public record OperatorPolicy(boolean hidden, boolean locked, String rules, String privacy, List<String> recommendations) {
    /**
     * Checks both texts, which the launcher shows as plain lines.
     */

    public OperatorPolicy {
        for (String text : List.of(rules, privacy))
            // Control characters would break the launcher's plain lines.
            if (text.isBlank() || text.getBytes(StandardCharsets.UTF_8).length > DiscoveryConstants.MAX_POLICY_BYTES || text.chars().anyMatch(Character::isISOControl))
                throw new IllegalArgumentException("Rules and privacy must each contain 1 to 1024 printable UTF-8 bytes");

        // A hidden server does not recommend others.
        recommendations = hidden ? List.of() : List.copyOf(recommendations);
    }

    /**
     * Reads the recommended servers from the settings. No lookups take place here.
     * @param text The addresses, separated by commas.
     * @return The distinct addresses.
     */

    static List<String> parseRecommendations(String text) {
        // An unset list advertises nothing.
        if (text.isBlank()) return List.of();

        List<String> entries = Arrays.stream(text.split(",", -1)).map(String::strip).distinct().toList();

        // Browsers only have room for a short list.
        if (entries.size() > DiscoveryConstants.MAX_RECOMMENDATIONS) throw new IllegalArgumentException("At most eight SERVER_RECOMMENDS addresses");

        for (String entry : entries)
            // The launcher connects to it as written.
            if (!isEndpoint(entry)) throw new IllegalArgumentException("Invalid SERVER_RECOMMENDS address");

        return entries;
    }

    /**
     * @param entry An address from the settings.
     * @return Whether it is a bare host and port.
     */

    private static boolean isEndpoint(String entry) {
        URI uri = URI.create("tcp://" + entry);
        boolean bounded = entry.length() <= DiscoveryConstants.MAX_ENDPOINT_LENGTH && uri.getPort() >= 1 && uri.getPort() <= HttpConstants.MAX_PORT;

        return bounded && uri.getHost() != null && entry.equals(uri.getHost() + ":" + uri.getPort());
    }

    /**
     * Shortens both texts to what a client signs, so nobody can show it others than the operator's.
     * @return Their digest.
     */

    public String getHash() {
        return HashUtils.toHex(rules + "\0" + privacy);
    }
}
