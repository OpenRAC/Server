package com.openrac.common.database.web;

import com.openrac.common.database.Sql;
import com.openrac.common.model.web.Visibility;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Accounts joined with their website settings and staff role.
 */

public final class WebPlayerDao {
    private static final String PLAYERS = """
            SELECT a.id, a.name, a.player_key, a.last_login, p.profile, p.last_seen, p.matches, p.leaderboards, p.bio,
                w.account_id AS password_id, r.role_name, g.expires
            FROM accounts a LEFT JOIN web_profiles p ON p.account_id = a.id
            LEFT JOIN web_credentials w ON w.account_id = a.id LEFT JOIN admin_roles r ON r.account_id = a.id
            LEFT JOIN staff_policy g ON g.account_id = a.id
            """;
    private final Sql sql;

    /**
     * @param sql The runner on the pool or inside a transaction.
     */

    public WebPlayerDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @param name An account name, in any case.
     * @return The player, or null when the name is unknown.
     */

    public WebPlayerRow findByName(String name) {
        return sql.queryOne(PLAYERS + " WHERE lower(a.name) = lower(?)", this::read, name);
    }

    /**
     * @param accountId The account.
     * @return The player, or null once deleted.
     */

    public WebPlayerRow findById(long accountId) {
        return sql.queryOne(PLAYERS + " WHERE a.id = ?", this::read, accountId);
    }

    /**
     * @param accountIds The accounts, at least one.
     * @return The players that still exist, in no particular order.
     */

    public List<WebPlayerRow> findByIds(List<Long> accountIds) {
        String markers = String.join(",", Collections.nCopies(accountIds.size(), "?"));
        return sql.queryAll(PLAYERS + " WHERE a.id IN (" + markers + ")", this::read, accountIds.toArray());
    }

    /**
     * @return Every player with a public profile who appears on the boards.
     */

    public List<WebPlayerRow> findRanked() {
        return sql.queryAll(PLAYERS + " WHERE p.account_id IS NULL OR (p.profile = 'public' AND p.leaderboards)", this::read);
    }

    /**
     * @param accountId The account.
     * @return When its name reservation started, or null once a key or game password holds the name.
     */

    public Instant findReservationStart(long accountId) {
        return sql.queryOne("""
                SELECT COALESCE(last_login, created_at) FROM accounts
                WHERE id = ? AND player_key IS NULL AND password_hash IS NULL
                """, row -> row.getTimestamp(1).toInstant(), accountId);
    }

    /**
     * Starts a new reservation period for an account without a key.
     * @param accountId The account that signed in.
     */

    public void renewReservation(long accountId) {
        sql.update("""
                UPDATE accounts SET last_login = CURRENT_TIMESTAMP
                WHERE id = ? AND player_key IS NULL AND password_hash IS NULL
                """, accountId);
    }

    /**
     * Saves a player's website settings.
     * @param accountId The account.
     * @param privacy The complete new settings.
     */

    public void savePrivacy(long accountId, WebPrivacyRow privacy) {
        sql.update("DELETE FROM web_profiles WHERE account_id = ?", accountId);
        sql.update("INSERT INTO web_profiles (account_id, profile, last_seen, matches, leaderboards, bio) VALUES (?, ?, ?, ?, ?, ?)", accountId,
                privacy.profile().getLabel(), privacy.lastSeen().getLabel(), privacy.matches().getLabel(), privacy.leaderboards(), privacy.bio());
    }

    /**
     * @param row A result at a player.
     * @return The player.
     * @throws SQLException When a column cannot be read.
     */

    private WebPlayerRow read(ResultSet row) throws SQLException {
        String playerKey = row.getString("player_key");
        Timestamp lastLogin = row.getTimestamp("last_login");

        // An account without a key has no tag either.
        return new WebPlayerRow(row.getLong("id"), row.getString("name"), playerKey == null ? "" : playerKey, row.getObject("password_id") != null,
                readRole(row), lastLogin == null ? null : lastLogin.toInstant(), readPrivacy(row));
    }

    /**
     * @param row A result at a player.
     * @return The staff role in force, or "player".
     * @throws SQLException When a column cannot be read.
     */

    private String readRole(ResultSet row) throws SQLException {
        String role = row.getString("role_name");
        long expires = row.getLong("expires");
        boolean expired = expires > 0 && expires <= System.currentTimeMillis();

        // An expired appointment shows as an ordinary player.
        return role == null || expired ? WebPlayerRow.PLAYER_ROLE : role.toLowerCase(Locale.ROOT);
    }

    /**
     * @param row A result at a player.
     * @return The player's website settings.
     * @throws SQLException When a column cannot be read.
     */

    private WebPrivacyRow readPrivacy(ResultSet row) throws SQLException {
        String profile = row.getString("profile");

        // No profile row means the published initial settings.
        if (profile == null) return WebPrivacyRow.initial();

        return new WebPrivacyRow(Visibility.find(profile), Visibility.find(row.getString("last_seen")), Visibility.find(row.getString("matches")),
                row.getBoolean("leaderboards"), row.getString("bio"));
    }
}
