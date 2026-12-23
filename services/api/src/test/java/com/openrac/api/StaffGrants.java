package com.openrac.api;

import com.openrac.api.database.Storage;
import com.openrac.api.model.auth.Role;
import com.openrac.common.database.staff.StaffDao;
import com.openrac.common.database.staff.StaffPolicyDao;
import com.openrac.common.database.staff.StaffPolicyRow;

/**
 * Gives and takes staff roles without an operator, as a test's starting point.
 */

public final class StaffGrants {
    private static final long FOREVER = 0;

    /** Nothing to construct. */

    private StaffGrants() {}

    /**
     * Gives a role for the website alone, as grants from before staff had powers in the game.
     * @param storage The API's database.
     * @param account Whose role.
     * @param role The new role.
     */

    public static void grant(Storage storage, long account, Role role) {
        StaffDao staff = new StaffDao(storage.getSql());
        long now = System.currentTimeMillis();
        new StaffPolicyDao(storage.getSql()).delete(account);

        if (staff.findRole(account) == null) staff.insert(account, role.name(), now);
        else staff.update(account, role.name(), now);
    }

    /**
     * Gives a role that also counts in the game.
     * @param storage The API's database.
     * @param account Whose role.
     * @param role The new role.
     * @param scopes The servers it covers, empty for all of them.
     */

    public static void grant(Storage storage, long account, Role role, String scopes) {
        grant(storage, account, role);
        new StaffPolicyDao(storage.getSql()).insert(account, new StaffPolicyRow(scopes, FOREVER));
    }

    /**
     * @param storage The API's database.
     * @param account Whose role to take.
     */

    public static void revoke(Storage storage, long account) {
        new StaffPolicyDao(storage.getSql()).delete(account);
        new StaffDao(storage.getSql()).delete(account);
    }
}
