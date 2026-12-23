package com.openrac.api.service.staff;

import com.openrac.api.database.Storage;
import com.openrac.api.model.auth.Role;
import com.openrac.api.model.auth.StaffAppointment;
import com.openrac.api.model.auth.StaffPrincipal;
import com.openrac.api.model.message.staff.StaffHistoryResponse;
import com.openrac.api.model.message.staff.StaffMemberResponse;
import com.openrac.api.net.http.ApiException;
import com.openrac.api.net.http.PageRequest;
import com.openrac.api.net.http.RequestBody;
import com.openrac.api.utils.TimeUtils;
import com.openrac.common.database.Sql;
import com.openrac.common.database.players.PlayerDao;
import com.openrac.common.database.staff.StaffDao;
import com.openrac.common.database.staff.StaffHistoryDao;
import com.openrac.common.database.staff.StaffHistoryRow;
import com.openrac.common.database.staff.StaffPolicyDao;
import com.openrac.common.database.staff.StaffPolicyRow;
import com.openrac.common.database.staff.StaffRow;
import com.openrac.common.database.staff.StaffSessionDao;
import com.openrac.common.database.staff.TwoFactorDao;

import java.util.List;

/**
 * Decides who the operators are. Someone who can never lose the owner role always remains.
 */

public final class StaffService {
    public static final String HOST = "HOST"; // Whoever has a shell on the machine.

    private static final String ACCOUNT_PATTERN = "[1-9][0-9]{0,17}";

    private final Storage storage;
    private final AuthorityService authority;

    /**
     * @param storage Keeps the names of operators reserved.
     * @param authority Knows which servers a role covers.
     */

    public StaffService(Storage storage, AuthorityService authority) {
        this.storage = storage;
        this.authority = authority;
    }

    /**
     * @param sql The request's transaction.
     * @return Every operator whose role still counts.
     */

    public List<StaffMemberResponse> getMembers(Sql sql) {
        return new StaffDao(sql).findAll(System.currentTimeMillis()).stream().map(StaffService::describe).toList();
    }

    /**
     * @param sql The request's transaction.
     * @param account An account, which may be gone by now.
     * @param page Which part of the list.
     * @return Every change of its role, the latest first, and one more when there are.
     */

    public List<StaffHistoryResponse> getHistory(Sql sql, long account, PageRequest page) {
        return new StaffHistoryDao(sql).findByAccount(account, page.getProbe(), page.offset()).stream().map(StaffService::describe).toList();
    }

    /**
     * Gives or takes a role on an operator's word.
     * @param sql The request's transaction, holding the staff lock.
     * @param actor The operator who changes it.
     * @param account Whose role.
     * @param role The new role, or null to take it away.
     * @param appointment The servers it covers.
     */

    public void change(Sql sql, StaffPrincipal actor, long account, Role role, StaffAppointment appointment) {
        requireAuthorityToChange(sql, actor, account, role);
        apply(sql, Long.toString(actor.id()), account, role, appointment);
    }

    /**
     * Makes the first owner, from the machine itself. Later owners come from an owner.
     * @param sql The transaction, holding the staff lock.
     * @param name An account's name or number.
     * @return The account.
     */

    public long appointFirstOwner(Sql sql, String name) {
        if (new StaffDao(sql).hasOwner()) throw ApiException.forbidden();

        long account = findAccount(sql, name);
        apply(sql, HOST, account, Role.OWNER, StaffAppointment.UNLIMITED);
        return account;
    }

    /**
     * Has an operator set up a new authenticator at the next sign-in.
     * @param sql The request's transaction.
     * @param actor The operator who asks.
     * @param account Whose authenticator.
     */

    public void resetTwoFactor(Sql sql, StaffPrincipal actor, long account) {
        // A stolen session must not replace its own second factor.
        if (actor.id() == account) throw ApiException.forbidden();

        StaffDao staff = new StaffDao(sql);
        if (staff.findRole(account) == null) throw ApiException.missing();

        new StaffSessionDao(sql).deleteByAccount(account);
        new TwoFactorDao(sql).delete(account);
        staff.updateGranted(account, System.currentTimeMillis());
    }

    /**
     * Refuses changes to oneself, and to administrators unless the operator manages those.
     * @param sql The request's transaction.
     * @param actor The operator who changes a role.
     * @param account Whose role.
     * @param role The new role, or null to take it away.
     */

    private void requireAuthorityToChange(Sql sql, StaffPrincipal actor, long account, Role role) {
        // The machine's owner names the first owner, nobody else does.
        if (new StaffDao(sql).countPermanentOwners() == 0 || actor.id() == account) throw ApiException.forbidden();

        if (isSenior(findRole(sql, account)) || isSenior(role)) actor.role().require(Role.Permission.MANAGE_ADMINS);
    }

    /**
     * @param sql The transaction.
     * @param actor Who the history names.
     * @param account Whose role.
     * @param role The new role, or null to take it away.
     * @param appointment The servers it covers.
     */

    private void apply(Sql sql, String actor, long account, Role role, StaffAppointment appointment) {
        StaffDao staff = new StaffDao(sql);
        Role current = findRole(sql, account);
        StaffAppointment currentAppointment = authority.getAppointment(sql, account);
        boolean permanentOwner = current == Role.OWNER && currentAppointment.isUnlimited();
        boolean staysOwner = role == Role.OWNER && appointment.isUnlimited();
        // A temporary or regional owner cannot replace the last one.
        if (permanentOwner && !staysOwner && staff.countPermanentOwners() == 1)
            throw new ApiException(409, "LAST_OWNER", "Grant another permanent owner first.");

        if (role == null && current == null) throw ApiException.missing();

        authority.requirePlayer(sql, account);
        long now = System.currentTimeMillis();
        StaffPolicyDao policies = new StaffPolicyDao(sql);
        policies.delete(account);
        // Open sessions still carry the old role.
        new StaffSessionDao(sql).deleteByAccount(account);

        if (role == null) staff.delete(account);
        else if (current == null) staff.insert(account, role.name(), now);
        else staff.update(account, role.name(), now);

        if (role != null) {
            policies.insert(account, appointment.toRow());
            // An operator's name must not become free for someone else.
            storage.retainAccount(sql, account);
        }

        StaffPolicyRow recorded = (role == null ? currentAppointment : appointment).toRow();
        new StaffHistoryDao(sql).insert(new StaffHistoryRow(account, actor, role == null ? null : role.name(), recorded.scopes(), recorded.expires(), now));
    }

    /**
     * @param sql The transaction.
     * @param name What was typed on the machine.
     * @return The account of that name, else the account of that number.
     */

    private static long findAccount(Sql sql, String name) {
        Long account = new PlayerDao(sql).findId(name);
        if (account != null) return account;
        // A name may be all digits, so the number comes second.
        if (!name.matches(ACCOUNT_PATTERN)) throw ApiException.missing();

        return RequestBody.parseId(name);
    }

    /**
     * @param sql The transaction.
     * @param account An account.
     * @return Its role, even one that has ended, or null.
     */

    private static Role findRole(Sql sql, long account) {
        String role = new StaffDao(sql).findRole(account);
        return role == null ? null : Role.valueOf(role);
    }

    /**
     * @param role A role, or null.
     * @return Whether only an owner may give or take it.
     */

    private static boolean isSenior(Role role) {
        return role == Role.ADMIN || role == Role.OWNER;
    }

    /**
     * @param member An operator.
     * @return It as staff see it.
     */

    private static StaffMemberResponse describe(StaffRow member) {
        return new StaffMemberResponse(member.account(), member.name(), Role.valueOf(member.role()).getWireName(),
                StaffAppointment.parse(member.scopes(), member.expires()).toResponse());
    }

    /**
     * @param change One change of a role.
     * @return It as staff see it.
     */

    private static StaffHistoryResponse describe(StaffHistoryRow change) {
        boolean revoked = change.role() == null;
        return new StaffHistoryResponse(change.account(), change.actor(), TimeUtils.toIso(change.time()), revoked ? "revoke" : "grant",
                revoked ? null : Role.valueOf(change.role()).getWireName(), StaffAppointment.parse(change.scopes(), change.expires()).toResponse());
    }
}
