package com.openrac.common.database.web;

import com.openrac.common.database.Sql;

import java.util.List;

/**
 * Digests of the single-use codes that reset a website password.
 */

public final class WebRecoveryCodeDao {
    private final Sql sql;

    /**
     * @param sql The runner on the pool or inside a transaction.
     */

    public WebRecoveryCodeDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @param accountId The account.
     * @param codeHash The digest of a submitted code.
     * @return Whether the code is still unused.
     */

    public boolean contains(long accountId, String codeHash) {
        return sql.queryOne("SELECT code_hash FROM web_codes WHERE account_id = ? AND code_hash = ?",
                row -> row.getString(1), accountId, codeHash) != null;
    }

    /**
     * Consumes one code.
     * @param accountId The account.
     * @param codeHash The digest of the used code.
     */

    public void delete(long accountId, String codeHash) {
        sql.update("DELETE FROM web_codes WHERE account_id = ? AND code_hash = ?", accountId, codeHash);
    }

    /**
     * Replaces every code of an account.
     * @param accountId The account.
     * @param codeHashes The digests of its new codes.
     */

    public void replace(long accountId, List<String> codeHashes) {
        sql.update("DELETE FROM web_codes WHERE account_id = ?", accountId);
        for (String codeHash : codeHashes) sql.update("INSERT INTO web_codes (account_id, code_hash) VALUES (?, ?)", accountId, codeHash);
    }
}
