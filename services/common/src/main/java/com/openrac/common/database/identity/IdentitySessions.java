package com.openrac.common.database.identity;

import com.openrac.common.database.Sql;
import com.openrac.common.database.staff.StaffSessionDao;
import com.openrac.common.database.web.WebSessionDao;
import com.openrac.common.system.constants.IdentityLogConstants;

import java.util.Set;

/**
 * Ends the website and staff sessions of an account that lost a device, since that device may have opened them.
 */

public final class IdentitySessions {
    private static final Set<String> removals = Set.of("revoke", "recover", "replace"); // Actions that take a device away.

    private final Sql sql;

    /**
     * @param sql The transaction that stores the entry, or the pool.
     */

    public IdentitySessions(Sql sql) {
        this.sql = sql;
    }

    /**
     * Ends what a new entry of the identity log ends.
     * @param entry The signed entry.
     */

    public void follow(String entry) {
        String[] fields = entry.split(IdentityLogConstants.SEPARATOR);

        if (fields.length < IdentityLogConstants.FIELDS || !removals.contains(fields[IdentityLogConstants.ACTION_FIELD])) return;

        long account = Long.parseLong(fields[IdentityLogConstants.ACCOUNT_FIELD]);

        new WebSessionDao(sql).deleteByAccount(account);
        new StaffSessionDao(sql).deleteByAccount(account);
    }
}
