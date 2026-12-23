package com.openrac.server.game.moderation;

import com.openrac.common.moderation.BanList;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.server.system.constants.HttpConstants;

import java.net.URI;

/**
 * One ban list the settings pin, by its key.
 * @param issuer The list's name.
 * @param key The public key its releases are signed with.
 * @param url Where they are.
 * @param reports Where its operator takes reports, empty for nowhere.
 */

public record BanListSource(String issuer, String key, String url, String reports) {
    /**
     * Checks an entry of the settings.
     */

    public BanListSource {
        // A mistyped list must stop the start, not be skipped.
        if (!BanList.isValidIssuer(issuer) || !PlayerKeys.isValid(key) || !isSecure(url) || !reports.isEmpty() && !isSecure(reports))
            throw new IllegalArgumentException("Bad BAN_LISTS entry");
    }

    /**
     * Reads one entry of the settings.
     * @param entry The name, the key, the address and optionally the report address, separated by |.
     * @return The list.
     */

    public static BanListSource parse(String entry) {
        String[] fields = entry.strip().split("[|]", -1);

        // The address for reports is optional, the rest is not.
        if (fields.length < 3 || fields.length > 4) throw new IllegalArgumentException("Bad BAN_LISTS");

        return new BanListSource(fields[0], fields[1], fields[2], fields.length == 4 ? fields[3] : "");
    }

    /**
     * Checks a release before it replaces the one in use.
     * @param body The signed release.
     * @param previous The one in use, or null.
     * @param now The time in UTC seconds.
     * @return The release.
     */

    public BanList verify(String body, BanList previous, long now) {
        BanList list = BanList.verify(body, issuer, key);
        boolean current = list.issuedAt() <= now && list.expiresAt() > now;

        // An older or altered release could bring back a lifted ban.
        if (!current || previous != null && !isSuccessor(previous, list)) throw new IllegalArgumentException();

        return list;
    }

    /**
     * @param previous The release in use.
     * @param next Another one.
     * @return Whether it may replace the first: a later one, or the very same.
     */

    private static boolean isSuccessor(BanList previous, BanList next) {
        return previous.serial() < next.serial() || previous.serial() == next.serial() && previous.equals(next);
    }

    /**
     * @param address An address from the settings.
     * @return Whether it is a plain https one, without a login or a query.
     */

    private static boolean isSecure(String address) {
        URI uri = URI.create(address);

        return "https".equals(uri.getScheme()) && uri.getHost() != null && uri.getRawUserInfo() == null
                && uri.getRawQuery() == null && uri.getRawFragment() == null && uri.getPort() != 0 && uri.getPort() <= HttpConstants.MAX_PORT;
    }
}
