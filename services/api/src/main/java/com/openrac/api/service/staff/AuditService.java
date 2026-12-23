package com.openrac.api.service.staff;

import com.openrac.api.model.message.PageResponse;
import com.openrac.api.model.message.staff.AuditResponse;
import com.openrac.api.model.request.AuditQuery;
import com.openrac.api.utils.TimeUtils;
import com.openrac.common.database.Sql;
import com.openrac.common.database.audit.AuditDao;
import com.openrac.common.database.audit.AuditRow;

import java.util.List;

/**
 * Shows who did what. Nothing here can change an entry.
 */

public final class AuditService {
    /**
     * @param sql The request's transaction.
     * @param query Which entries to show.
     * @return They, the latest first.
     */

    public PageResponse<AuditResponse> getEntries(Sql sql, AuditQuery query) {
        List<AuditResponse> entries = new AuditDao(sql).findAll(query.actor(), query.action(), query.target(), query.since(), query.before(),
                query.limit() + 1).stream().map(AuditService::describe).toList();
        if (entries.size() <= query.limit()) return new PageResponse<>(entries, null);

        // New entries keep arriving, so an offset would repeat some.
        return new PageResponse<>(entries.subList(0, query.limit()), Long.toString(entries.get(query.limit() - 1).id()));
    }

    /**
     * @param entry An audit entry.
     * @return It as staff see it.
     */

    public static AuditResponse describe(AuditRow entry) {
        return new AuditResponse(entry.id(), entry.actor(), entry.action(), entry.target(), entry.reason(), entry.result(), entry.ip(),
                TimeUtils.toIso(entry.time()));
    }
}
