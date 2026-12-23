package com.openrac.common.database.identity;

/**
 * What the accounts table shows of a signed identity.
 * @param accountId Its numeric id, 0 while the identity has no name yet.
 * @param playerKey Its public key.
 * @param name The name it plays under.
 * @param deleted Whether its owner deleted it.
 */

public record IdentityRow(long accountId, String playerKey, String name, boolean deleted) {
    /**
     * @return Whether the identity has a row in the accounts table.
     */

    boolean hasAccount() {
        return accountId > 0 && !deleted;
    }
}
