package com.openrac.hub.directory;

/**
 * Which account a signed change belongs to.
 * @param account The numeric account, 0 while the identity has no name.
 * @param credential The website password hash a first binding relies on, or null.
 */

record AccountBinding(long account, String credential) {
    /**
     * @param account A numeric account, or 0.
     */

    AccountBinding(long account) {
        this(account, null);
    }
}
