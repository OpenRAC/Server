package com.openrac.common.database.staff;

import com.openrac.common.database.Sql;

import java.util.List;

/**
 * The admin_totp and admin_recovery_codes tables: an operator's second factor.
 */

public final class TwoFactorDao {
    private final Sql sql;

    /**
     * @param sql The transaction.
     */

    public TwoFactorDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @param account An operator without an authenticator.
     * @param sealedSeed Its encrypted seed.
     * @param step The step its first code proved.
     */

    public void insert(long account, String sealedSeed, long step) {
        sql.update("INSERT INTO admin_totp VALUES (?, ?, ?)", account, sealedSeed, step);
    }

    /**
     * Keeps a code from working twice.
     * @param account The operator.
     * @param step The step its last code proved.
     */

    public void updateStep(long account, long step) {
        sql.update("UPDATE admin_totp SET last_step = ? WHERE account_id = ?", step, account);
    }

    /**
     * Removes an authenticator and its recovery codes.
     * @param account The operator, who enrolls again at the next sign-in.
     */

    public void delete(long account) {
        sql.update("DELETE FROM admin_totp WHERE account_id = ?", account);
    }

    /**
     * @param account An enrolled operator.
     * @param codeHash The hash of a new recovery code.
     */

    public void insertRecoveryCode(long account, String codeHash) {
        sql.update("INSERT INTO admin_recovery_codes VALUES (?, ?)", account, codeHash);
    }

    /**
     * Locks the codes, so none can be spent twice at once.
     * @param account An enrolled operator.
     * @return The hashes of its unspent recovery codes.
     */

    public List<String> findRecoveryCodes(long account) {
        return sql.queryAll("SELECT code_hash FROM admin_recovery_codes WHERE account_id = ? FOR UPDATE", row -> row.getString(1), account);
    }

    /**
     * @param account An enrolled operator.
     * @param codeHash The hash of the code it spent.
     */

    public void deleteRecoveryCode(long account, String codeHash) {
        sql.update("DELETE FROM admin_recovery_codes WHERE account_id = ? AND code_hash = ?", account, codeHash);
    }
}
