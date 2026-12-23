package com.openrac.api.tools;

import com.openrac.api.database.Storage;
import com.openrac.api.model.message.staff.StaffMemberResponse;
import com.openrac.api.net.http.ApiException;
import com.openrac.api.service.staff.StaffService;
import com.openrac.common.database.audit.AuditDao;
import com.openrac.common.database.audit.AuditRow;
import com.openrac.common.database.staff.StaffDao;

/**
 * Carries out what the host asks of the staff list, and records it like any other change.
 */

public final class RoleManager {
    private static final String HEADER = "ACCOUNT USERNAME ROLE";
    private static final String ACTION = "GRANT";
    private static final String REASON = "owner";
    private static final String ADDRESS = "LOCAL"; // Stands in for the address of a remote operator.

    private final Storage storage;
    private final StaffService staff;

    /**
     * @param storage The administrative database.
     * @param staff Changes the roles.
     */

    public RoleManager(Storage storage, StaffService staff) {
        this.storage = storage;
        this.staff = staff;
    }

    /**
     * @param answer What this class answered.
     * @return Whether the command worked.
     */

    static boolean isSuccess(String answer) {
        return answer.equals(AuditRow.OK) || answer.startsWith(HEADER);
    }

    /**
     * @param command What the host asks.
     * @return A table of operators, OK, or why it was refused.
     */

    String run(RoleCommand command) {
        storage.refresh();
        return command.isList() ? list() : grant(command.account());
    }

    /**
     * @return Every operator, one per line.
     */

    private String list() {
        StringBuilder lines = new StringBuilder(HEADER);
        for (StaffMemberResponse member : staff.getMembers(storage.getSql())) {
            lines.append(System.lineSeparator());
            lines.append(member.account()).append(' ').append(member.username()).append(' ').append(member.role());
        }
        return lines.toString();
    }

    /**
     * @param name An account's name or number.
     * @return OK, or why it was refused.
     */

    private String grant(String name) {
        try {
            storage.getSql().transaction(sql -> {
                new StaffDao(sql).lock();
                long account = staff.appointFirstOwner(sql, name);
                new AuditDao(sql).insert(new AuditRow(StaffService.HOST, ACTION, Long.toString(account), REASON, AuditRow.OK, ADDRESS));
            });
            return AuditRow.OK;
        } catch (ApiException refused) {
            new AuditDao(storage.getSql()).insert(new AuditRow(StaffService.HOST, ACTION, name, REASON, refused.code, ADDRESS));
            return refused.code;
        }
    }
}
