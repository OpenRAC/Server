package com.openrac.common.net.packets.model.policy;

import com.openrac.common.net.packets.model.moderation.Roles;

import java.net.SocketAddress;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Everything a server enforces for the hub. Full replacement permits expiry, revocation and
 * reconnect without replaying commands.
 * @param settings The lobby settings.
 * @param rules The restrictions in force.
 * @param grants Roles given to accounts, or null from an older hub.
 * @param protections The staff rank behind an account's digest, or null from an older hub.
 * @param retained Accounts a memory hub may not delete, or null from an older API.
 */

public record ServerPolicy(ServerSettings settings, List<PolicyRule> rules, List<RoleGrant> grants, Map<String, Roles> protections, Set<Long> retained) {
    public static final ServerPolicy open = new ServerPolicy(ServerSettings.defaults, List.of());

    /**
     * Only a memory hub needs the API's reservation exceptions.
     * @param settings The lobby settings.
     * @param rules The restrictions in force.
     * @param grants Roles given to accounts.
     * @param protections The staff rank behind an account's digest.
     */

    public ServerPolicy(ServerSettings settings, List<PolicyRule> rules, List<RoleGrant> grants, Map<String, Roles> protections) {
        this(settings, rules, grants, protections, Set.of());
    }

    /**
     * Creates a region policy without protected operator accounts.
     * @param settings The lobby settings.
     * @param rules The restrictions in force.
     * @param grants Roles given to accounts.
     */

    public ServerPolicy(ServerSettings settings, List<PolicyRule> rules, List<RoleGrant> grants) {
        this(settings, rules, grants, Map.of());
    }

    /**
     * Creates a policy without scoped roles.
     * @param settings The lobby settings.
     * @param rules The restrictions in force.
     */

    public ServerPolicy(ServerSettings settings, List<PolicyRule> rules) {
        this(settings, rules, List.of());
    }

    /**
     * @param scope Verified region scope, empty for global rules only.
     * @return The rules and grants available to one region.
     */

    public ServerPolicy forScope(String scope) {
        return forScope(scope, false);
    }

    /**
     * @param scope Registration digest, empty for global rules only.
     * @param official Hub-verified status.
     * @return Applicable policy only.
     */

    public ServerPolicy forScope(String scope, boolean official) {
        List<PolicyRule> applied = rules.stream().filter(rule -> rule.isUnscoped() || scope.equals(rule.scope())).map(PolicyRule::withoutScope).toList();

        // A server the hub cannot tell apart gets no staff.
        if (scope.isEmpty()) return new ServerPolicy(settings, applied);

        // An older sender's policy may name no grants or protections.
        return new ServerPolicy(settings, applied, grants == null ? List.of() : grants.stream().filter(grant -> grant.isFor(scope, official)).toList(),
                protections == null ? Map.of() : protections);
    }

    /**
     * @param account Hub account, or zero.
     * @param root Verified public player key, or empty.
     * @param peer Client socket.
     * @return Applicable restrictions with the longest expiry for each channel.
     */

    public SanctionLimits limits(long account, String root, SocketAddress peer) {
        return limits(account, root, "", peer);
    }

    /**
     * @param account Hub account or zero.
     * @param root Verified public player key.
     * @param device Installation identifier, if available.
     * @param peer Client socket.
     * @return The longest active restriction for each channel.
     */

    public SanctionLimits limits(long account, String root, String device, SocketAddress peer) {
        // Most servers never install a restriction.
        if (rules.isEmpty()) return SanctionLimits.none;

        PolicySubject subject = new PolicySubject(account, root, device, peer);
        SanctionLimits limits = SanctionLimits.none;

        for (PolicyRule rule : rules) {
            // Only the hub's own copy still holds rules for single servers.
            if (rule.isUnscoped() && subject.matches(rule)) limits = limits.with(rule);
        }

        return limits;
    }

    /**
     * @param account Authenticated hub account.
     * @return The explicit role or the ordinary player default.
     */

    public Roles role(long account) {
        // Guests hold no grants, and older hubs send none.
        if (account <= 0 || grants == null) return Roles.PLAYER;

        long now = System.currentTimeMillis();

        return grants.stream().filter(grant -> grant.isHeldBy(account, now)).map(RoleGrant::role).reduce(Roles.PLAYER, Roles::strongest);
    }

    /**
     * A web role limits sanctions without granting game authority.
     * @param account Authenticated hub account.
     * @return The staff rank that shields the account from lower staff.
     */

    public Roles protection(long account) {
        // Guests are nobody's staff, and older hubs send no ranks.
        if (account <= 0 || protections == null || protections.isEmpty()) return Roles.PLAYER;

        return protections.getOrDefault(SubjectKind.ACCOUNT.digest(account), Roles.PLAYER);
    }

    /**
     * @param account Website reservation.
     * @return Whether staff or sanctions protect it.
     */

    public boolean retains(long account) {
        return retained != null && retained.contains(account);
    }
}
