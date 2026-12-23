package com.openrac.common.moderation;

import com.openrac.common.database.Sql;
import com.openrac.common.database.banlists.SubscriptionDao;
import com.openrac.common.database.banlists.SubscriptionRow;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.common.system.constants.SubscriptionConstants;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.logger.Log;

import java.net.URI;
import java.util.List;

/**
 * The ban lists this network follows. Changes run in the caller's administrative transaction and audit. Every
 * change counts a generation, so a download that began before it cannot win, even when the same address and key
 * were removed and added again in between.
 */

public final class BanListSubscriptions {
    private static final String REVOKED = "REVOKED";
    private static final String UPDATED = "UPDATED";
    private static final String UNCHANGED = "UNCHANGED";

    private final SubscriptionDao subscriptions;

    /**
     * @param sql The administrative transaction, or the pool for reads.
     */

    public BanListSubscriptions(Sql sql) {
        this.subscriptions = new SubscriptionDao(sql);
    }

    /**
     * Subscribes to a publisher.
     * @param issuer Its stable name.
     * @param url Where its list is.
     * @param key Its signing key.
     * @return False on a duplicate, a withdrawn key or too many subscriptions.
     */

    public boolean add(String issuer, String url, String key) {
        // Staff typed these.
        if (!BanList.isValidIssuer(issuer) || !PlayerKeys.isValid(key) || !isValidAddress(url)) throw new IllegalArgumentException();

        // Neither a withdrawn key nor one list too many gets in.
        if (subscriptions.isRevoked(key) || subscriptions.count() >= SubscriptionConstants.MAX_SUBSCRIPTIONS) return false;

        // One key per publisher at a time.
        if (subscriptions.find(issuer) != null) return false;

        // A removed publisher keeps its serial.
        if (subscriptions.isKnown(issuer)) subscriptions.restore(issuer, url, key);
        else subscriptions.insert(issuer, url, key);

        return true;
    }

    /**
     * Ends a download, under the administrative write lock. A change made meanwhile wins.
     * @param started The subscription the download began with.
     * @param response What the publisher answered, not trusted yet.
     * @param now The time, in milliseconds since 1970.
     * @return How it ended for the audit, or null when a change came first.
     */

    public String finish(SubscriptionRow started, BanListFetcher.Response response, long now) {
        SubscriptionRow source = subscriptions.find(started.issuer());

        // The answer belongs to a subscription that is gone or changed.
        if (source == null || source.generation() != started.generation() || source.outcome().equals(REVOKED)) return null;

        BanList list;

        try {
            list = response.verify(source, now);
        } catch (IllegalArgumentException rejected) {
            subscriptions.updateOutcome(source.issuer(), rejected.getMessage(), now);
            return rejected.getMessage();
        }

        String outcome = list.serial() == source.serial() ? UNCHANGED : UPDATED;
        String document = response.isCached() ? source.document() : response.body();
        String etag = response.isCached() ? source.etag() : response.getValidator();

        subscriptions.updateDocument(new SubscriptionRow(source.issuer(), source.url(), source.publicKey(), source.generation(), list.serial(), document,
                etag, now, now, outcome));
        return outcome;
    }

    /**
     * Pins another signing key.
     * @param current The subscription.
     * @param key The next key.
     * @return False when it is invalid, the same or withdrawn.
     */

    public boolean rotate(SubscriptionRow current, String key) {
        // A withdrawn key never comes back.
        if (!PlayerKeys.isValid(key) || key.equals(current.publicKey()) || subscriptions.isRevoked(key)) return false;

        subscriptions.updateKey(current.issuer(), key);
        return true;
    }

    /**
     * Withdraws a signing key for good, whichever publisher uses it.
     * @param key The key.
     * @param now The time, in milliseconds since 1970.
     * @return Whether it was still trusted.
     */

    public boolean revoke(String key, long now) {
        // A key is withdrawn once.
        if (!PlayerKeys.isValid(key) || subscriptions.isRevoked(key)) return false;

        subscriptions.revoke(key, now);
        return true;
    }

    /**
     * @param issuer The publisher to forget, with its exceptions.
     */

    public void remove(String issuer) {
        subscriptions.remove(issuer);
    }

    /**
     * @param url An address someone entered.
     * @return Whether it is public HTTPS, without credentials, a query or a fragment.
     */

    private static boolean isValidAddress(String url) {
        URI address = URI.create(url);

        // Logs and staff see the address, so it can carry no secret.
        return address.isAbsolute() && "https".equals(address.getScheme()) && address.getHost() != null && address.getRawUserInfo() == null
                && address.getRawFragment() == null && address.getRawQuery() == null && address.getPort() != 0
                && address.getPort() <= NetworkConstants.MAX_PORT && url.length() <= SubscriptionConstants.MAX_URL_LENGTH;
    }

    /**
     * @return Every subscription by issuer, including those with a withdrawn key.
     */

    public List<SubscriptionRow> findAll() {
        return subscriptions.findAll();
    }

    /**
     * @param issuer A publisher.
     * @return Its subscription, or null when it is unknown or removed.
     */

    public SubscriptionRow find(String issuer) {
        return subscriptions.find(issuer);
    }

    /**
     * @param now The time, in milliseconds since 1970.
     * @return The issuers to ask now.
     */

    public List<String> findDue(long now) {
        return subscriptions.findDue(now - SubscriptionConstants.REFRESH_INTERVAL);
    }

    /**
     * @param issuer A publisher.
     * @return The account roots its list does not apply to.
     */

    public List<String> findExceptions(String issuer) {
        return subscriptions.findExceptions(issuer);
    }

    /**
     * Checks the last good copy again, since a stored one can be damaged.
     * @param source A subscription.
     * @return The verified list, or null without a usable copy.
     */

    public static BanList readCached(SubscriptionRow source) {
        // Nothing was downloaded yet, or its key no longer counts.
        if (source.document() == null || source.outcome().equals(REVOKED)) return null;

        try {
            BanList list = BanList.verify(source.document(), source.issuer(), source.publicKey());

            // The table names another revision than its document.
            if (list.serial() == source.serial()) return list;
        } catch (IllegalArgumentException invalid) {
            // One damaged copy must never stop local enforcement.
        }

        Log.warning("BAN_LIST_CACHE_INVALID issuer=" + source.issuer() + " serial=" + source.serial() + ".");
        return null;
    }

    /**
     * Says how long the official network counts a copy as fresh. Its bans still apply after that.
     * @param source A subscription.
     * @param list Its verified list, or null.
     * @return The deadline in milliseconds since 1970, or zero.
     */

    public static long getFreshDeadline(SubscriptionRow source, BanList list) {
        // The last download failed, or nothing was downloaded.
        if (list == null || !source.outcome().equals(UPDATED) && !source.outcome().equals(UNCHANGED)) return 0;

        return Math.min(list.getExpiry(), source.lastSuccess() + SubscriptionConstants.FRESH_WINDOW);
    }

    /**
     * @param issuer A publisher.
     * @param account An account root.
     * @param excepted Whether its list stops applying to the account.
     * @return Whether that changed anything.
     */

    public boolean setException(String issuer, String account, boolean excepted) {
        // Staff typed this.
        if (!PlayerKeys.isValid(account)) throw new IllegalArgumentException();

        // Staff asked for what already holds.
        if (subscriptions.hasException(issuer, account) == excepted) return false;

        if (excepted) subscriptions.insertException(issuer, account);
        else subscriptions.deleteException(issuer, account);

        return true;
    }
}
