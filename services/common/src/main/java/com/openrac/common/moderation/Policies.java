package com.openrac.common.moderation;

import com.openrac.common.database.Sql;
import com.openrac.common.database.moderation.PolicyDao;
import com.openrac.common.database.moderation.RestrictionRow;
import com.openrac.common.database.moderation.ServerRoleDao;
import com.openrac.common.database.moderation.ServerRoleRow;
import com.openrac.common.database.settings.SettingsDao;
import com.openrac.common.database.staff.StaffDao;
import com.openrac.common.database.staff.StaffRow;
import com.openrac.common.net.packets.model.admin.AdminAction;
import com.openrac.common.net.packets.model.admin.AdminCommand;
import com.openrac.common.net.packets.model.moderation.Roles;
import com.openrac.common.net.packets.model.policy.PolicyRule;
import com.openrac.common.net.packets.model.policy.RoleGrant;
import com.openrac.common.net.packets.model.policy.ServerPolicy;
import com.openrac.common.net.packets.model.policy.ServerSettings;
import com.openrac.common.utils.auth.PlayerKeys;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Puts together what every region enforces, when the hub starts and after each administrative change.
 */

public final class Policies {
    private static final String VIEWER = "VIEWER"; // Reads the panel and has no power in the game.
    private static final String NETWORK_PREFIX = "IP_PREFIX:";

    /** Holds static loaders only. */

    private Policies() {}

    /**
     * @param sql The administration database.
     * @return The current restrictions, roles and settings.
     */

    public static ServerPolicy load(Sql sql) {
        return createCommand(sql).policy();
    }

    /**
     * @param sql The administration database.
     * @return The whole policy, as the hub installs it.
     */

    public static AdminCommand createCommand(Sql sql) {
        return createCommand(sql, false);
    }

    /**
     * @param sql The administration database.
     * @param isMemory Whether the hub keeps its accounts in memory, so it has to be told which numbers are taken.
     * @return The whole policy with the ban lists behind it, all from the same moment.
     */

    public static AdminCommand createCommand(Sql sql, boolean isMemory) {
        long now = System.currentTimeMillis();
        List<PolicyRule> rules = new ArrayList<>(new PolicyDao(sql).findRestrictions(now).stream().map(Policies::createRule).toList());
        BanListPolicy lists = BanListPolicy.load(sql, now);

        rules.addAll(lists.rules());

        ServerSettings settings = new SettingsDao(sql).find();
        Map<String, Roles> protections = new HashMap<>();
        List<RoleGrant> grants = loadGrants(sql, now, protections);
        Set<Long> retained = isMemory ? Set.copyOf(new PolicyDao(sql).findRetained()) : Set.of();
        ServerPolicy policy = new ServerPolicy(settings, rules, List.copyOf(grants), Map.copyOf(protections), retained);

        return new AdminCommand(0, AdminAction.POLICY, 0, "", 0, lists.candidates(), policy);
    }

    /**
     * @param sql The administration database.
     * @param now The time, in milliseconds since 1970.
     * @param protections Collects the staff no region may punish, by account digest.
     * @return Who moderates which server.
     */

    private static List<RoleGrant> loadGrants(Sql sql, long now, Map<String, Roles> protections) {
        List<RoleGrant> grants = new ArrayList<>();

        for (ServerRoleRow role : new ServerRoleDao(sql).findAll()) grants.add(new RoleGrant(role.scope(), role.account(), role.role()));

        for (StaffRow staff : new StaffDao(sql).findAll(now)) {
            // Viewers can do nothing in a game.
            if (staff.role().equals(VIEWER)) continue;

            Roles role = Roles.valueOf(staff.role());

            // Staff from before appointments run the panel, not the game.
            if (staff.scopes() == null) protections.put(PlayerKeys.hash("ACCOUNT:" + staff.account()), role);
            else for (String scope : staff.scopes().split(",", -1)) grants.add(new RoleGrant(scope, staff.account(), role, staff.expires()));
        }

        return grants;
    }

    /**
     * @param restriction A ban or mute.
     * @return It as a region enforces it, without the player's name or address.
     */

    private static PolicyRule createRule(RestrictionRow restriction) {
        String subject = restriction.subject();
        int prefix = subject.startsWith(NETWORK_PREFIX) ? Integer.parseInt(subject.split("/")[1]) : 0;

        return new PolicyRule(PlayerKeys.hash(subject), restriction.expires(), restriction.ban(), restriction.chat(), restriction.voice(),
                restriction.scope(), prefix, "Admin #" + restriction.actor(), restriction.reason(), "");
    }
}
