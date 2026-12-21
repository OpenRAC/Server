package com.openrac.hub.moderation.banlist;

import com.openrac.hub.database.Sql;
import com.openrac.identity.PlayerKeys;
import com.openrac.utils.logger.Log;

import java.net.URI;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;

/**
 * Mutations use the caller's administrative transaction and audit. A generation invalidates in-flight fetches
 * even when the same endpoint and key are removed and re-added before the response arrives.
 */

public final class SubscriptionStore {
    public static final long INTERVAL = 600_000L;
    private final Sql sql;

    /** @param sql Administrative transaction, or a pool for read-only queries. */

    public SubscriptionStore(Sql sql) {
        this.sql = sql;
    }

    /** @return All configured issuers, including disabled signers, in a stable order. */

    public List<Subscription> all() {
        return sql.queryAll("SELECT * FROM ban_list_subscriptions WHERE source_url IS NOT NULL ORDER BY issuer", SubscriptionStore::read);
    }

    /** @return A configured source or null for a removed or unknown issuer. */

    public Subscription find(String issuer) {
        return sql.queryOne("SELECT * FROM ban_list_subscriptions WHERE issuer = ? AND source_url IS NOT NULL", SubscriptionStore::read, issuer);
    }

    /** @return One feed. Null fetch times read as zero for pending subscriptions. */

    private static Subscription read(ResultSet row) throws SQLException {
        return new Subscription(row.getString("issuer"), row.getString("source_url"), row.getString("signing_key"), row.getLong("generation"),
                row.getLong("serial"), row.getString("document"), row.getString("etag"), row.getLong("last_fetch"), row.getLong("last_success"),
                row.getString("outcome"));
    }

    /** @return Only the issuer names due this cycle, without loading every document. */

    public List<String> due(long now) {
        return sql.queryAll("""
                SELECT issuer FROM ban_list_subscriptions WHERE source_url IS NOT NULL AND outcome <> 'REVOKED'
                AND (last_fetch IS NULL OR last_fetch <= ?)
                """, row -> row.getString(1), now - INTERVAL);
    }

    /**
     * Called under the administrative write lock after transport completes. A concurrent edit wins.
     * @param started Source state used for the request.
     * @param response Untrusted HTTP result.
     * @param now Current Unix milliseconds.
     * @return The audit result, or null if the request has already been superseded.
     */

    public String finish(Subscription started, ListFetcher.Response response, long now) {
        Subscription source = find(started.issuer);
        if (source == null || source.generation != started.generation || source.outcome.equals("REVOKED")) return null;

        BanList list;
        try {
            list = response.verify(source, now);
        } catch (IllegalArgumentException rejected) {
            String code = rejected.getMessage();
            // Leave the signed bytes and their validator together on failure.
            sql.update("""
                    UPDATE ban_list_subscriptions SET generation = generation + 1, last_fetch = ?, outcome = ? WHERE issuer = ?
                    """, now, code, source.issuer);
            return code;
        }

        String result = list.serial() == source.serial ? "UNCHANGED" : "UPDATED";
        boolean cached = response.status() == 304;
        sql.update("""
                UPDATE ban_list_subscriptions SET generation = generation + 1, last_fetch = ?, last_success = ?, outcome = ?,
                    serial = ?, document = ?, etag = ? WHERE issuer = ?
                """, now, now, result, list.serial(), cached ? source.document : response.body(), cached ? source.etag : response.validator(), source.issuer);
        return result;
    }

    /** @return Whether the pin has been permanently withdrawn across all issuers. */

    public boolean revoked(String key) {
        return sql.queryOne("SELECT revoked FROM ban_list_revocations WHERE signing_key = ?", row -> row.getLong(1), key) != null;
    }

    /** @return False on a duplicate, revoked key or exhausted policy budget. */

    public boolean add(String issuer, String url, String key) {
        URI uri = URI.create(url);
        // Never accept credentials, redirects or query secrets in a subscription.
        if (!BanList.validIssuer(issuer) || !PlayerKeys.valid(key) || !uri.isAbsolute() || !"https".equals(uri.getScheme())
                || uri.getHost() == null || uri.getRawUserInfo() != null || uri.getRawFragment() != null || uri.getRawQuery() != null
                || uri.getPort() == 0 || uri.getPort() > 65535 || url.length() > 1024) throw new IllegalArgumentException();

        // At most 2,048 decisions, each with root and numeric projections.
        if (revoked(key) || sql.queryOne("SELECT count(*) FROM ban_list_subscriptions WHERE source_url IS NOT NULL", row -> row.getInt(1)) >= 8) return false;

        Boolean active = sql.queryOne("SELECT source_url IS NOT NULL FROM ban_list_subscriptions WHERE issuer = ?", row -> row.getBoolean(1), issuer);
        if (Boolean.TRUE.equals(active)) return false;

        if (active == null) sql.update("INSERT INTO ban_list_subscriptions(issuer, source_url, signing_key) VALUES (?, ?, ?)", issuer, url, key);
        else sql.update("UPDATE ban_list_subscriptions SET source_url = ?, signing_key = ?, outcome = 'PENDING' WHERE issuer = ?", url, key, issuer);
        return true;
    }

    /** Forget the source and all exceptions, keeping only the issuer's replay protection. */

    public void remove(String issuer) {
        sql.update("DELETE FROM ban_list_exceptions WHERE issuer = ?", issuer);
        sql.update("""
                UPDATE ban_list_subscriptions SET source_url = NULL, signing_key = NULL, generation = generation + 1,
                    document = NULL, etag = NULL, last_success = NULL, last_fetch = NULL, outcome = 'REMOVED' WHERE issuer = ?
                """, issuer);
    }

    /** @return Whether a distinct, unrevoked pin replaced the previous one. */

    public boolean rotate(Subscription current, String key) {
        if (!PlayerKeys.valid(key) || key.equals(current.publicKey) || revoked(key)) return false;

        // The previous signature has no standing under the new pin.
        sql.update("""
                UPDATE ban_list_subscriptions SET signing_key = ?, generation = generation + 1, document = NULL, etag = NULL,
                    last_success = NULL, last_fetch = NULL, outcome = 'PENDING' WHERE issuer = ?
                """, key, current.issuer);
        return true;
    }

    /** @return Whether this host revoked the authority for the first time. */

    public boolean revoke(String key, long now) {
        if (!PlayerKeys.valid(key) || revoked(key)) return false;

        sql.update("INSERT INTO ban_list_revocations(signing_key, revoked) VALUES (?, ?)", key, now);
        sql.update("""
                UPDATE ban_list_subscriptions SET generation = generation + 1, document = NULL, etag = NULL,
                    last_success = NULL, outcome = 'REVOKED' WHERE signing_key = ?
                """, key);
        return true;
    }

    /** @return Account roots exempted from this issuer only. */

    public List<String> exceptions(String issuer) {
        return sql.queryAll("SELECT account_root FROM ban_list_exceptions WHERE issuer = ? ORDER BY account_root", row -> row.getString(1), issuer);
    }

    /** @return Whether an exception was added or removed. */

    public boolean exception(String issuer, String account, boolean add) {
        if (!PlayerKeys.valid(account)) throw new IllegalArgumentException();

        boolean present = sql.queryOne("SELECT account_root FROM ban_list_exceptions WHERE issuer = ? AND account_root = ?",
                row -> row.getString(1), issuer, account) != null;
        if (present == add) return false;

        if (add) sql.update("INSERT INTO ban_list_exceptions(issuer, account_root) VALUES (?, ?)", issuer, account);
        else sql.update("DELETE FROM ban_list_exceptions WHERE issuer = ? AND account_root = ?", issuer, account);
        return true;
    }

    /** A signed cache and its HTTP metadata. Only the serial survives removal and pin changes. */

    public record Subscription(String issuer, String url, String publicKey, long generation, long serial, String document, String etag,
                               long lastFetch, long lastSuccess, String outcome) {
        /** @return Reverified content or null if absent or corrupt, including on process restart. */

        public BanList cached() {
            if (document == null || outcome.equals("REVOKED")) return null;

            try {
                BanList list = BanList.verify(document, issuer, publicKey);
                if (list.serial() == serial) return list;
            } catch (IllegalArgumentException invalid) {
                // One corrupt snapshot must never block local enforcement.
            }
            Log.warning("BAN_LIST_CACHE_INVALID issuer=" + issuer + " serial=" + serial + ".");
            return null;
        }

        /** @return Deadline for official publication, independent of enforcement during an outage. */

        public long freshUntil(BanList list) {
            if (list == null || !Set.of("UPDATED", "UNCHANGED").contains(outcome)) return 0;

            return Math.min(list.expiresAt() * 1000, lastSuccess + 2 * INTERVAL);
        }
    }
}
