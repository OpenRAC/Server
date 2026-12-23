package com.openrac.common.database.banlists;

import com.openrac.common.database.Sql;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

/**
 * The ban_list_subscriptions table, with its exceptions and the withdrawn signing keys. A removed subscription
 * keeps a row without an address, which protects against replaying an old revision.
 */

public final class SubscriptionDao {
    private final Sql sql;

    /**
     * @param sql The transaction, or the pool for reads.
     */

    public SubscriptionDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @return Every configured subscription by issuer, including those with a withdrawn key.
     */

    public List<SubscriptionRow> findAll() {
        return sql.queryAll("SELECT * FROM ban_list_subscriptions WHERE source_url IS NOT NULL ORDER BY issuer", SubscriptionDao::read);
    }

    /**
     * @param issuer A publisher.
     * @return Its subscription, or null when it is unknown or removed.
     */

    public SubscriptionRow find(String issuer) {
        return sql.queryOne("SELECT * FROM ban_list_subscriptions WHERE issuer = ? AND source_url IS NOT NULL", SubscriptionDao::read, issuer);
    }

    /**
     * @param fetchedBefore The newest last download that is due again.
     * @return The issuers to ask now, without loading their documents.
     */

    public List<String> findDue(long fetchedBefore) {
        return sql.queryAll("""
                SELECT issuer FROM ban_list_subscriptions WHERE source_url IS NOT NULL AND outcome <> 'REVOKED'
                AND (last_fetch IS NULL OR last_fetch <= ?)
                """, row -> row.getString(1), fetchedBefore);
    }

    /**
     * @param issuer A publisher.
     * @return The account roots its list does not apply to.
     */

    public List<String> findExceptions(String issuer) {
        return sql.queryAll("SELECT account_root FROM ban_list_exceptions WHERE issuer = ? ORDER BY account_root", row -> row.getString(1), issuer);
    }

    /**
     * @return How many subscriptions are configured.
     */

    public int count() {
        return sql.queryOne("SELECT count(*) FROM ban_list_subscriptions WHERE source_url IS NOT NULL", row -> row.getInt(1));
    }

    /**
     * @param issuer A publisher without a row.
     * @param url Where its list is.
     * @param key Its signing key.
     */

    public void insert(String issuer, String url, String key) {
        sql.update("INSERT INTO ban_list_subscriptions(issuer, source_url, signing_key) VALUES (?, ?, ?)", issuer, url, key);
    }

    /**
     * Subscribes again to a removed publisher.
     * @param issuer The publisher.
     * @param url Where its list is.
     * @param key Its signing key.
     */

    public void restore(String issuer, String url, String key) {
        sql.update("UPDATE ban_list_subscriptions SET source_url = ?, signing_key = ?, outcome = 'PENDING' WHERE issuer = ?", url, key, issuer);
    }

    /**
     * Notes a failed download. The last good copy and what the publisher called it stay together.
     * @param issuer The publisher.
     * @param outcome Why it failed.
     * @param now When it was asked.
     */

    public void updateOutcome(String issuer, String outcome, long now) {
        sql.update("UPDATE ban_list_subscriptions SET generation = generation + 1, last_fetch = ?, outcome = ? WHERE issuer = ?", now, outcome, issuer);
    }

    /**
     * Keeps an accepted revision.
     * @param subscription The subscription with its new serial, document, etag, times and outcome.
     */

    public void updateDocument(SubscriptionRow subscription) {
        sql.update("""
                UPDATE ban_list_subscriptions SET generation = generation + 1, last_fetch = ?, last_success = ?, outcome = ?,
                    serial = ?, document = ?, etag = ? WHERE issuer = ?
                """, subscription.lastFetch(), subscription.lastSuccess(), subscription.outcome(), subscription.serial(), subscription.document(),
                subscription.etag(), subscription.issuer());
    }

    /**
     * Pins another key. The previous signature has no standing under it.
     * @param issuer The publisher.
     * @param key The next key.
     */

    public void updateKey(String issuer, String key) {
        sql.update("""
                UPDATE ban_list_subscriptions SET signing_key = ?, generation = generation + 1, document = NULL, etag = NULL,
                    last_success = NULL, last_fetch = NULL, outcome = 'PENDING' WHERE issuer = ?
                """, key, issuer);
    }

    /**
     * Withdraws a signing key for every issuer that uses it.
     * @param key The key.
     * @param now When it was withdrawn.
     */

    public void revoke(String key, long now) {
        sql.update("INSERT INTO ban_list_revocations(signing_key, revoked) VALUES (?, ?)", key, now);
        sql.update("""
                UPDATE ban_list_subscriptions SET generation = generation + 1, document = NULL, etag = NULL,
                    last_success = NULL, outcome = 'REVOKED' WHERE signing_key = ?
                """, key);
    }

    /**
     * Forgets a subscription and its exceptions, keeping the serial against replays.
     * @param issuer The publisher.
     */

    public void remove(String issuer) {
        sql.update("DELETE FROM ban_list_exceptions WHERE issuer = ?", issuer);
        sql.update("""
                UPDATE ban_list_subscriptions SET source_url = NULL, signing_key = NULL, generation = generation + 1,
                    document = NULL, etag = NULL, last_success = NULL, last_fetch = NULL, outcome = 'REMOVED' WHERE issuer = ?
                """, issuer);
    }

    /**
     * @param issuer A publisher.
     * @param account The account root its list no longer applies to.
     */

    public void insertException(String issuer, String account) {
        sql.update("INSERT INTO ban_list_exceptions(issuer, account_root) VALUES (?, ?)", issuer, account);
    }

    /**
     * @param issuer A publisher.
     * @param account The account root its list applies to again.
     */

    public void deleteException(String issuer, String account) {
        sql.update("DELETE FROM ban_list_exceptions WHERE issuer = ? AND account_root = ?", issuer, account);
    }

    /**
     * @param row The result, at the row.
     * @return The subscription. A pending one reads its missing times as zero.
     */

    private static SubscriptionRow read(ResultSet row) throws SQLException {
        return new SubscriptionRow(row.getString("issuer"), row.getString("source_url"), row.getString("signing_key"), row.getLong("generation"),
                row.getLong("serial"), row.getString("document"), row.getString("etag"), row.getLong("last_fetch"), row.getLong("last_success"),
                row.getString("outcome"));
    }

    /**
     * @param issuer A publisher.
     * @return Whether it has a row, configured or removed.
     */

    public boolean isKnown(String issuer) {
        return sql.exists("SELECT issuer FROM ban_list_subscriptions WHERE issuer = ?", issuer);
    }

    /**
     * @param key A signing key.
     * @return Whether it was withdrawn for every issuer.
     */

    public boolean isRevoked(String key) {
        return sql.exists("SELECT revoked FROM ban_list_revocations WHERE signing_key = ?", key);
    }

    /**
     * @param issuer A publisher.
     * @param account An account root.
     * @return Whether its list does not apply to the account.
     */

    public boolean hasException(String issuer, String account) {
        return sql.exists("SELECT account_root FROM ban_list_exceptions WHERE issuer = ? AND account_root = ?", issuer, account);
    }
}
