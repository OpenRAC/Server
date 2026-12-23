package com.openrac.common.net.packets.model.policy;

import com.openrac.common.net.packets.model.moderation.Roles;

/**
 * An explicit account role on one authenticated region.
 * @param scope The server it holds on, empty for every official one.
 * @param account The account it is given to.
 * @param role The role.
 * @param expires When it ends, in Unix milliseconds, zero for never.
 */

public record RoleGrant(String scope, long account, Roles role, long expires) {
    /**
     * An existing region-specific grant has no deadline.
     * @param scope The server it holds on, empty for every official one.
     * @param account The account it is given to.
     * @param role The role.
     */

    public RoleGrant(String scope, long account, Roles role) {
        this(scope, account, role, 0);
    }

    /**
     * @param scope A server's own scope, never empty.
     * @param official Whether the hub verified that server as official.
     * @return Whether the grant holds there.
     */

    boolean isFor(String scope, boolean official) {
        return scope.equals(this.scope) || official && this.scope.isEmpty();
    }

    /**
     * @param account The account asking.
     * @param now Unix milliseconds.
     * @return Whether the grant is its own and has not ended.
     */

    boolean isHeldBy(long account, long now) {
        return this.account == account && (expires == 0 || expires > now);
    }
}
