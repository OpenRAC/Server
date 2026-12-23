package com.openrac.api.service.web;

import com.openrac.api.system.constants.WebAuthConstants;
import com.openrac.api.utils.auth.Secrets;
import com.openrac.common.database.Sql;
import com.openrac.common.database.web.WebRecoveryCodeDao;
import com.openrac.common.utils.auth.PlayerKeys;

import java.util.List;
import java.util.stream.Stream;

/**
 * Makes and consumes the codes that replace a forgotten password. Only their digests are stored.
 */

public final class WebRecoveryCodeService {

    /**
     * Replaces every code of an account.
     * @param sql The request's transaction.
     * @param accountId The account.
     * @return The new codes, which cannot be read again.
     */

    List<String> replace(Sql sql, long accountId) {
        List<String> codes = Stream.generate(() -> Secrets.toBase32(Secrets.createBytes(WebAuthConstants.RECOVERY_CODE_BYTES)))
                .limit(WebAuthConstants.RECOVERY_CODES).toList();

        new WebRecoveryCodeDao(sql).replace(accountId, codes.stream().map(PlayerKeys::hash).toList());
        return codes;
    }

    /**
     * @param sql The runner to read with.
     * @param accountId The account.
     * @param code A submitted code.
     * @return Whether it is still unused.
     */

    boolean isValid(Sql sql, long accountId, String code) {
        return new WebRecoveryCodeDao(sql).contains(accountId, PlayerKeys.hash(code));
    }

    /**
     * Uses a code up.
     * @param sql The request's transaction.
     * @param accountId The account.
     * @param code The accepted code.
     */

    void consume(Sql sql, long accountId, String code) {
        new WebRecoveryCodeDao(sql).delete(accountId, PlayerKeys.hash(code));
    }
}
