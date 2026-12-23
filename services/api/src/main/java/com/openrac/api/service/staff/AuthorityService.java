package com.openrac.api.service.staff;

import com.openrac.api.model.auth.Role;
import com.openrac.api.model.auth.StaffAppointment;
import com.openrac.api.model.auth.StaffPrincipal;
import com.openrac.api.net.http.ApiException;
import com.openrac.common.database.Sql;
import com.openrac.common.database.moderation.ServerRoleDao;
import com.openrac.common.database.players.PlayerDao;
import com.openrac.common.database.staff.StaffAppointmentRow;
import com.openrac.common.database.staff.StaffDao;
import com.openrac.common.database.staff.StaffPolicyDao;
import com.openrac.common.database.staff.StaffPolicyRow;
import com.openrac.common.net.packets.model.moderation.Roles;

/**
 * Decides who may act on whom, and on which servers.
 */

public final class AuthorityService {
    /**
     * @param sql The request's transaction.
     * @param account An operator.
     * @return The servers its role covers. Older grants cover them all.
     */

    public StaffAppointment getAppointment(Sql sql, long account) {
        StaffPolicyRow policy = new StaffPolicyDao(sql).find(account);
        return policy == null ? StaffAppointment.UNLIMITED : StaffAppointment.parse(policy.scopes(), policy.expires());
    }

    /**
     * Refuses the request when the player does not exist.
     * @param sql The request's transaction.
     * @param account An account.
     */

    public void requirePlayer(Sql sql, long account) {
        if (!new PlayerDao(sql).exists(account)) throw ApiException.missing();
    }

    /**
     * Refuses a decision that reaches every server when the player outranks the operator on any of them.
     * @param sql The request's transaction.
     * @param actor The operator.
     * @param target The player.
     */

    public void requireAuthorityOver(Sql sql, StaffPrincipal actor, long target) {
        requireAuthorityOver(sql, actor, target, null);
    }

    /**
     * Refuses a decision about oneself, a peer or a superior.
     * @param sql The request's transaction.
     * @param actor The operator.
     * @param target The player. Guests have no rank.
     * @param scope The only server it reaches, or null for all of them.
     */

    public void requireAuthorityOver(Sql sql, StaffPrincipal actor, long target, String scope) {
        if (target <= 0) return;

        Role role = findStaffRole(sql, target);
        if (target == actor.id() || role != null && role.compareTo(actor.role()) >= 0) throw ApiException.forbidden();

        Roles gameRole = scope == null ? findStrongestServerRole(sql, target) : findGameRole(sql, scope, target);
        // Every role above player has a staff role of the same name.
        if (gameRole != Roles.PLAYER && Role.valueOf(gameRole.name()).compareTo(actor.role()) >= 0) throw ApiException.forbidden();
    }

    /**
     * @param sql The request's transaction.
     * @param account An account.
     * @return Its staff role, or null without one that still counts.
     */

    public Role findStaffRole(Sql sql, long account) {
        String role = new StaffDao(sql).findActiveRole(account, System.currentTimeMillis());
        return role == null ? null : Role.valueOf(role);
    }

    /**
     * @param sql The request's transaction.
     * @param scope A server's registration.
     * @param account An account.
     * @return Its role there, from the server or from the website, whichever is stronger.
     */

    public Roles findGameRole(Sql sql, String scope, long account) {
        Roles granted = new ServerRoleDao(sql).find(scope, account);
        Roles serverRole = granted == null ? Roles.PLAYER : granted;
        StaffAppointmentRow appointment = new StaffPolicyDao(sql).findAppointment(account, System.currentTimeMillis());
        if (appointment == null) return serverRole;

        StaffAppointment servers = StaffAppointment.parse(appointment.scopes(), 0);
        // An appointment to other servers means nothing here.
        if (!servers.isNetworkWide() && !servers.scopes().contains(scope)) return serverRole;

        return serverRole.strongest(Roles.valueOf(appointment.role()));
    }

    /**
     * @param sql The request's transaction.
     * @param account An account.
     * @return Its strongest role on any one server.
     */

    private Roles findStrongestServerRole(Sql sql, long account) {
        return new ServerRoleDao(sql).findByAccount(account).stream().reduce(Roles.PLAYER, Roles::strongest);
    }
}
