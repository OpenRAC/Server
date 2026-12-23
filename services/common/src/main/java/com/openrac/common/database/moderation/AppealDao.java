package com.openrac.common.database.moderation;

import com.openrac.common.database.Sql;

import java.util.List;

/**
 * The ban_appeals table, which operators fill for players who cannot sign in, and player_appeals, which
 * players fill on the website. Staff read and decide both the same way.
 */

public final class AppealDao {
    private static final String STAFF_TABLE = "ban_appeals";
    private static final String PLAYER_TABLE = "player_appeals";

    private final Sql sql;

    /**
     * @param sql The transaction, or the pool for reads.
     */

    public AppealDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @param limit The most rows.
     * @param offset How many rows to skip.
     * @return Every appeal, newest first.
     */

    public List<AppealRow> findAll(int limit, int offset) {
        return sql.queryAll("""
                SELECT * FROM ban_appeals UNION ALL SELECT * FROM player_appeals ORDER BY issued DESC, id LIMIT ? OFFSET ?
                """, row -> new AppealRow(row.getString("id"), row.getString("ban_id"), row.getLong("actor"), row.getLong("issued"),
                        row.getString("message"), row.getString("decision")), limit, offset);
    }

    /**
     * @param id An appeal's number.
     * @return The ban or mute it contests, or null once it is decided.
     */

    public String findUndecided(String id) {
        return sql.queryOne("SELECT ban_id FROM " + getTable(id) + " WHERE id = ? AND decided IS NULL", row -> row.getString(1), id);
    }

    /**
     * @param appeal A new appeal, transcribed by an operator.
     */

    public void insert(AppealRow appeal) {
        sql.update("INSERT INTO ban_appeals VALUES (?, ?, ?, ?, ?, NULL, NULL, NULL)", appeal.id(), appeal.sanction(), appeal.actor(),
                appeal.issued(), appeal.message());
    }

    /**
     * @param id The appeal's number.
     * @param decision ACCEPT or DENY with the reason.
     * @param reviewer The operator's account.
     * @param now When it was decided.
     */

    public void updateDecision(String id, String decision, long reviewer, long now) {
        sql.update("UPDATE " + getTable(id) + " SET decision = ?, decided = ?, reviewer = ? WHERE id = ?", decision, now, reviewer, id);
    }

    /**
     * @param id An appeal's number.
     * @return The table that holds it.
     */

    private String getTable(String id) {
        return sql.exists("SELECT id FROM player_appeals WHERE id = ?", id) ? PLAYER_TABLE : STAFF_TABLE;
    }
}
